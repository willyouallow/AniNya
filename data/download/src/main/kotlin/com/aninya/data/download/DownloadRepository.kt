package com.aninya.data.download

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.work.BackoffPolicy
import com.aninya.core.database.dao.EpisodeProgressDao
import java.util.concurrent.TimeUnit
import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.LocalProfile
import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.DownloadDao
import com.aninya.core.database.entity.DownloadEntryEntity
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.episodeLabel
import com.aninya.core.model.episodeOrder
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.VideoStream
import com.aninya.data.catalog.CatalogRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject

internal fun upcomingEpisodes(numbers: List<Int>, watched: Int, count: Int): List<Int> =
    numbers.asSequence().distinct().filter { it.episodeOrder() > watched.episodeOrder() }
        .sortedBy { it.episodeOrder() }.take(count.coerceIn(0, 5)).toList()

fun downloadKey(
    animeId: String, episode: Int, provider: String, voice: String, quality: String,
): String {
    val components = listOf(animeId, episode.toString(), provider, voice, quality)
    val raw = components.joinToString("") { "${it.length}:$it" }
    return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
}

// Serialize commands separately from network I/O so pause and cancel never wait for a download.
// Bounded stripes avoid retaining a mutex for every episode the user has ever downloaded.
internal object DownloadLocks {
    private val commands = Array(128) { Mutex() }
    private val writers = Array(128) { Mutex() }
    fun commands(key: String) = commands[key.hashCode() and 127]
    fun writer(key: String) = writers[key.hashCode() and 127]
}

data class AnimeStorageSummary(
    val animeId: String,
    val animeTitle: String,
    val posterUrl: String?,
    val episodesCount: Int,
    val totalBytes: Long,
)

data class DownloadEntryUi(
    val animeId: String,
    val animeTitle: String,
    val posterUrl: String?,
    val episodeNumber: Int,
    val providerId: String,
    val voiceover: String,
    val quality: String,
    val localFilePath: String?,
    val status: DownloadStatus,
    val progress: Float,
    val totalBytes: Long,
    val updatedAt: Long,
    val workId: String?,
)

/**
 * Управляет очередью офлайн-загрузок, паузой/возобновлением, локальным офлайн-фоллбэком
 * и Smart Auto-Download (фоновая подкачка следующих N серий + автоудаление просмотренных).
 */
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profile: LocalProfile,
    private val episodeProgressDao: EpisodeProgressDao,
    private val downloadDao: DownloadDao,
    private val animeDao: AnimeDao,
    private val catalogRepository: CatalogRepository,
    private val settingsRepository: SettingsRepository,
    private val json: Json,
) {
    private val workManager: WorkManager
        get() = WorkManager.getInstance(context)

    fun observeAllDownloads(): Flow<List<DownloadEntryUi>> =
        downloadDao.observeAll().map { entries ->
            val animeById = if (entries.isEmpty()) {
                emptyMap()
            } else {
                entries.map { it.animeId }.distinct().chunked(500).flatMap { animeDao.getByIds(it) }.associateBy { it.id }
            }
            entries.map { entry ->
                val anime = animeById[entry.animeId]
                DownloadEntryUi(
                    animeId = entry.animeId,
                    animeTitle = anime?.titleRu ?: entry.animeId,
                    posterUrl = anime?.posterUrl,
                    episodeNumber = entry.episodeNumber,
                    providerId = entry.providerId,
                    voiceover = entry.voiceover,
                    quality = entry.quality,
                    localFilePath = entry.localFilePath,
                    status = entry.status,
                    progress = entry.progress,
                    totalBytes = entry.totalBytes,
                    updatedAt = entry.updatedAt,
                    workId = entry.workId,
                )
            }
        }

    fun observeDownloadsForAnime(animeId: String): Flow<List<DownloadEntryEntity>> =
        downloadDao.observeForAnime(animeId)

    /**
     * Возвращает готовый локальный видеофайл или офлайн-плейлист `.m3u8`, если серия уже скачана
     * (для мгновенного воспроизведения в авиарежиме, включая локальные субтитры и аудиодорожку).
     */
    suspend fun findOfflineEpisodeStream(
        animeId: String,
        episodeNumber: Int,
        providerId: String,
        preferredVoiceover: String? = null,
        quality: String? = null,
    ): VideoStream? {
        val entry = downloadDao.getEntry(animeId, episodeNumber, providerId, preferredVoiceover, quality)
            ?.takeIf { it.status == DownloadStatus.COMPLETED } ?: return null
        val path = entry.localFilePath ?: return null
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) return null

        val parentDir = file.parentFile
        val sidecarPrefix = if (file.name == "playlist.m3u8") "" else "${file.nameWithoutExtension}."
        val subTrack = listOf("ass", "srt", "vtt")
            .mapNotNull { ext -> parentDir?.let { File(it, "${sidecarPrefix}sub.$ext") } }
            .firstOrNull { it.exists() && it.length() > 0L }
            ?.let { com.aninya.core.model.MediaTrack(url = it.absolutePath, label = appText(TextRes.string.aninya_subtitles_offline)) }
        val audioTrack = listOf("m3u8", "m4a")
            .mapNotNull { ext -> parentDir?.let { File(it, "${sidecarPrefix}audio.$ext") } }
            .firstOrNull { it.isFile && it.length() > 0L }
            ?.let { com.aninya.core.model.MediaTrack(url = it.absolutePath, label = appText(TextRes.string.aninya_audio_offline)) }

        return VideoStream(
            url = file.absolutePath,
            quality = appText(TextRes.string.aninya_offline, entry.quality),
            offlineQuality = entry.quality,
            offlineWorkId = entry.workId,
            providerId = entry.providerId,
            voiceover = entry.voiceover,
            subtitleTrackUrls = listOfNotNull(subTrack),
            audioTrackUrls = listOfNotNull(audioTrack),
        )
    }

    suspend fun enqueueEpisodeDownload(
        anime: Anime,
        episodeNumber: Int,
        providerId: String,
        voiceover: String,
        wifiOnly: Boolean? = null,
        quality: String? = null,
        preferredQuality: Int? = null,
    ): AppResult<Unit> {
        val streamsRes = catalogRepository.loadStreamsForEpisode(
            anime = anime,
            providerId = providerId,
            episodeNumber = episodeNumber,
            voiceover = voiceover,
        )
        if (streamsRes is AppResult.Error) return streamsRes
        val streams = (streamsRes as AppResult.Success).data
        val height = preferredQuality ?: quality?.let(::parseQualityHeight)
        val stream = (if (quality == null) selectStreamForQuality(streams, height)
            else streams.firstOrNull { it.quality == quality } ?: streams.firstOrNull { height != null && it.quality.equals("Auto", true) })
            ?: return AppResult.Error(AppError.ProviderUnavailable(providerId, appText(TextRes.string.aninya_no_downloadable_streams_for_episode, episodeNumber.episodeLabel())))

        return enqueueStreamDownload(
            animeId = anime.id,
            animeTitle = anime.titleRu,
            episodeNumber = episodeNumber,
            stream = if (height != null && stream.quality.equals("Auto", true)) stream.copy(quality = "${height}p") else stream,
            wifiOnly = wifiOnly ?: settingsRepository.userPreferences.first().autoDownloadWifiOnly,
        )
    }

    suspend fun enqueueAllEpisodes(
        anime: Anime,
        episodeNumbers: List<Int>,
        providerId: String,
        voiceover: String,
        wifiOnly: Boolean? = null,
        preferredQuality: Int? = null,
    ): Int {
        val effectiveWifiOnly = wifiOnly ?: settingsRepository.userPreferences.first().autoDownloadWifiOnly
        var queued = 0
        for (epNumber in episodeNumbers.distinct().sorted()) {
            val existing = downloadDao.getEntry(anime.id, epNumber, providerId, voiceover, preferredQuality?.let { "${it}p" })
            if (
                existing != null &&
                (
                    existing.status == DownloadStatus.COMPLETED ||
                        existing.status == DownloadStatus.DOWNLOADING ||
                        existing.status == DownloadStatus.MUXING ||
                        existing.status == DownloadStatus.QUEUED
                    )
            ) {
                continue
            }
            val res = enqueueEpisodeDownload(
                anime = anime,
                episodeNumber = epNumber,
                providerId = providerId,
                voiceover = voiceover,
                wifiOnly = effectiveWifiOnly,
                preferredQuality = preferredQuality,
            )
            if (res is AppResult.Success) {
                queued++
            }
        }
        return queued
    }

    suspend fun enqueueStreamDownload(
        animeId: String,
        animeTitle: String,
        episodeNumber: Int,
        stream: VideoStream,
        wifiOnly: Boolean = false,
    ): AppResult<Unit> {
        val voiceover = stream.voiceover.ifBlank { "AniLiberty" }
        val key = downloadKey(animeId, episodeNumber, stream.providerId, voiceover, stream.quality)
        return DownloadLocks.commands(key).withLock {
            try {
                val current = downloadDao.getEntry(animeId, episodeNumber, stream.providerId, voiceover, stream.quality)
                if (current?.status == DownloadStatus.COMPLETED && current.localFilePath?.let { File(it).isFile } == true) {
                    return@withLock AppResult.Success(Unit)
                }
                val input = Data.Builder()
                    .putString(LocalProfile.WORK_KEY, profile.id)
                    .putString(DownloadEpisodeWorker.KEY_ANIME_ID, animeId)
                    .putString(DownloadEpisodeWorker.KEY_ANIME_TITLE, animeTitle)
                    .putInt(DownloadEpisodeWorker.KEY_EPISODE_NUMBER, episodeNumber)
                    .putString(DownloadEpisodeWorker.KEY_PROVIDER_ID, stream.providerId)
                    .putString(DownloadEpisodeWorker.KEY_VOICEOVER, voiceover)
                    .putString(DownloadEpisodeWorker.KEY_QUALITY, stream.quality)
                    .putString(DownloadEpisodeWorker.KEY_STREAM_URL, stream.url)
                    .putString(DownloadEpisodeWorker.KEY_HEADERS_JSON, json.encodeToString(stream.headers))
                    .putString(DownloadEpisodeWorker.KEY_SUBTITLE_URL, stream.subtitleTrackUrls.firstOrNull()?.url)
                    .putString(DownloadEpisodeWorker.KEY_AUDIO_URL, stream.audioTrackUrls.firstOrNull()?.url)
                    .build()

                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .build()

                val workName = profile.scopedName("aninya_dl_$key")
                val request = OneTimeWorkRequestBuilder<DownloadEpisodeWorker>()
                    .setInputData(input)
                    .setConstraints(constraints)
                    .addTag("download:$animeId")
                    .build()

                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                    downloadDao.upsert(
                        DownloadEntryEntity(
                            animeId = animeId,
                            episodeNumber = episodeNumber,
                            providerId = stream.providerId,
                            voiceover = voiceover,
                            quality = stream.quality,
                            localFilePath = null,
                            status = DownloadStatus.QUEUED,
                            progress = 0f,
                            totalBytes = 0L,
                            workId = request.id.toString(),
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                    try {
                        workManager.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, request).result.get()
                    } catch (e: Exception) {
                        downloadDao.updateWork(
                            animeId, episodeNumber, stream.providerId, voiceover, stream.quality,
                            request.id.toString(), DownloadStatus.FAILED, 0f, null, 0, System.currentTimeMillis(),
                        )
                        throw e
                    }
                }
                AppResult.Success(Unit)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                AppResult.Error(AppError.Unknown(appText(TextRes.string.enqueue_failed), e))
            }
        }
    }

    suspend fun pauseDownload(item: DownloadEntryUi) {
        val entry = downloadDao.getEntry(
            item.animeId, item.episodeNumber, item.providerId, item.voiceover, item.quality,
        ) ?: return
        if (entry.workId != item.workId) return
        val changed = downloadDao.pause(
            entry.animeId, entry.episodeNumber, entry.providerId, entry.voiceover, entry.quality,
            entry.workId, System.currentTimeMillis(),
        )
        if (changed > 0) cancelWork(entry)
    }

    private fun cancelWork(entry: DownloadEntryEntity) {
        if (entry.workId != null) {
            workManager.cancelWorkById(java.util.UUID.fromString(entry.workId))
        } else {
            // Jobs created before schema 4 used a shorter unique name.
            workManager.cancelUniqueWork("aninya_dl_${entry.animeId}_${entry.episodeNumber}_${entry.voiceover}")
        }
    }

    suspend fun resumeDownload(animeId: String, episodeNumber: Int, providerId: String, voiceover: String, quality: String? = null): AppResult<Unit> {
        val details = catalogRepository.loadAnimeDetails(animeId)
        val anime = when (details) {
            is AppResult.Success -> details.data.anime
            is AppResult.Error -> return details
        }
        return enqueueEpisodeDownload(
            anime = anime,
            episodeNumber = episodeNumber,
            providerId = providerId,
            voiceover = voiceover,
            wifiOnly = false,
            quality = quality,
        )
    }

    suspend fun deleteDownload(item: DownloadEntryUi) {
        val entry = downloadDao.getEntry(
            item.animeId, item.episodeNumber, item.providerId, item.voiceover, item.quality,
        ) ?: return
        if (entry.workId == item.workId) deleteEntry(entry)
    }

    suspend fun deleteWatchedFile(animeId: String, episode: Int, stream: VideoStream) {
        val quality = stream.offlineQuality ?: return
        if (!settingsRepository.userPreferences.first().autoDeleteWatchedDownloads) return
        val entry = downloadDao.getEntry(animeId, episode, stream.providerId, stream.voiceover, quality) ?: return
        if (entry.status == DownloadStatus.COMPLETED && entry.localFilePath == stream.url &&
            entry.workId == stream.offlineWorkId
        ) deleteEntry(entry)
    }

    private suspend fun deleteEntry(entry: DownloadEntryEntity) = withContext(Dispatchers.IO) {
        val key = downloadKey(entry.animeId, entry.episodeNumber, entry.providerId, entry.voiceover, entry.quality)
        DownloadLocks.commands(key).withLock {
            removeOwnedFiles(entry, key)
        }
    }

    private suspend fun removeOwnedFiles(entry: DownloadEntryEntity, key: String) {
        val removed = downloadDao.delete(
            entry.animeId, entry.episodeNumber, entry.providerId, entry.voiceover, entry.quality,
            entry.workId, entry.localFilePath,
        )
        if (removed == 0) return
        cancelWork(entry)
        DownloadLocks.writer(key).withLock {
            val root = profile.downloadDirectory(context.filesDir)
            File(root, ".tmp_$key").deleteRecursively()
            // Older database rows may refer to a single file or HLS directory. The generic
            // key-based cleanup below must not bypass the last-reference check.
            entry.localFilePath?.let { path ->
                if (downloadDao.usesFile(path)) return@withLock
                val file = File(path)
                if (file.name == "playlist.m3u8" && file.parentFile?.parentFile == root) {
                    file.parentFile?.deleteRecursively()
                } else if (file.parentFile == root) {
                    listOf("sub.ass", "sub.srt", "sub.vtt", "audio.m4a").forEach { suffix ->
                        File(root, "${file.nameWithoutExtension}.$suffix").delete()
                    }
                    file.delete()
                }
            }
            val playlist = File(root, "$key/playlist.m3u8")
            if (!playlist.exists() || !downloadDao.usesFile(playlist.absolutePath)) {
                File(root, key).deleteRecursively()
            }
            File(root, "$key.ts.part").delete()
            val videos = listOf(File(root, "$key.mp4"), File(root, "$key.mkv"))
            if (videos.none { it.exists() && downloadDao.usesFile(it.absolutePath) }) {
                videos.forEach { it.delete() }
                listOf("sub.ass", "sub.srt", "sub.vtt", "audio.m4a").forEach {
                    File(root, "$key.$it").delete()
                }
            }
        }
    }

    suspend fun computeStorageBreakdown(): List<AnimeStorageSummary> = withContext(Dispatchers.IO) {
        val all = downloadDao.observeAll().first()
        if (all.isEmpty()) return@withContext emptyList()
        val animeById = all.map { it.animeId }.distinct().chunked(500).flatMap { animeDao.getByIds(it) }.associateBy { it.id }
        all.groupBy { it.animeId }.map { (animeId, entries) ->
            val diskBytes = entries.sumOf { entry ->
                val path = entry.localFilePath
                if (!path.isNullOrBlank()) {
                    val f = File(path)
                    when {
                        f.name == "playlist.m3u8" && f.parentFile?.parentFile == profile.downloadDirectory(context.filesDir) ->
                            computeDirectorySize(f.parentFile)
                        f.exists() -> f.length()
                        else -> entry.totalBytes.coerceAtLeast(0L)
                    }
                } else {
                    entry.totalBytes.coerceAtLeast(0L)
                }
            }
            val anime = animeById[animeId]
            AnimeStorageSummary(
                animeId = animeId,
                animeTitle = anime?.titleRu ?: animeId,
                posterUrl = anime?.posterUrl,
                episodesCount = entries.size,
                totalBytes = diskBytes,
            )
        }.sortedByDescending { it.totalBytes }
    }

    suspend fun deleteAllForAnime(animeId: String): Int {
        val entries = downloadDao.observeForAnime(animeId).first()
        entries.forEach { entry ->
            deleteEntry(entry)
        }
        return entries.size
    }

    suspend fun deleteAllWatchedDownloads(): Int {
        val all = downloadDao.observeAll().first()
            .filter { it.status == DownloadStatus.COMPLETED }
        if (all.isEmpty()) return 0
        var deleted = 0
        val byAnime = all.groupBy { it.animeId }
        for ((animeId, entries) in byAnime) {
            val watchedNums = episodeProgressDao.observeForAnime(animeId).first()
                .filter { it.isWatched }
                .map { it.episodeNumber }
                .toSet()
            for (entry in entries) {
                if (entry.episodeNumber in watchedNums) {
                    deleteEntry(entry)
                    deleted++
                }
            }
        }
        return deleted
    }

    /**
     * Экспортирует завершённую офлайн-серию (MP4/MKV/TS) в системную папку `Movies/AniNya` через MediaStore.
     */
    suspend fun exportEpisodeToDevice(entry: DownloadEntryUi): AppResult<String> = withContext(Dispatchers.IO) {
        val rawPath = entry.localFilePath
            ?: return@withContext AppResult.Error(AppError.Unknown("Файл серии ещё не скачан"))
        val srcFile = File(rawPath)
        if (!srcFile.exists() || !srcFile.isFile) {
            return@withContext AppResult.Error(AppError.Unknown("Локальный файл не найден на диске"))
        }
        if (srcFile.extension.equals("m3u8", ignoreCase = true)) {
            return@withContext AppResult.Error(
                AppError.Unknown("HLS-бандл (m3u8) с сегментами воспроизводится только внутри AniNya — экспорт доступен для MP4/MKV/TS файлов."),
            )
        }
        val ext = srcFile.extension.lowercase().ifBlank { "mp4" }
        val mime = when (ext) {
            "mkv" -> "video/x-matroska"
            "ts" -> "video/mp2t"
            "webm" -> "video/webm"
            else -> "video/mp4"
        }
        val safeTitle = entry.animeTitle.replace(Regex("[^a-zA-Z0-9а-яА-ЯёЁ _-]"), "_").trim().take(48).ifBlank { "AniNya" }
        val safeVoice = entry.voiceover.replace(Regex("[^a-zA-Z0-9а-яА-ЯёЁ _-]"), "_").trim().take(24)
        val displayName = "${safeTitle}_ep${entry.episodeNumber}_${safeVoice}.$ext"

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Video.Media.MIME_TYPE, mime)
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/AniNya")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext AppResult.Error(AppError.Unknown("Не удалось создать файл в Movies/AniNya"))
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        srcFile.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                    } ?: error("Не удалось открыть поток записи")
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (e: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
                AppResult.Success("Movies/AniNya/$displayName")
            } else {
                @Suppress("DEPRECATION")
                val outDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "AniNya").apply {
                    mkdirs()
                }
                val outFile = File(outDir, displayName)
                srcFile.copyTo(outFile, overwrite = true)
                AppResult.Success(outFile.absolutePath)
            }
        } catch (e: Throwable) {
            AppResult.Error(AppError.Unknown("Ошибка экспорта: ${e.message}", e))
        }
    }

    private fun computeDirectorySize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    // Deletion is deferred until the player releases the file, including the final HLS segments.
    suspend fun onEpisodeWatched(
        anime: Anime,
        watchedEpisodeNumber: Int,
        availableEpisodeNumbers: List<Int>,
        providerId: String,
        voiceover: String,
    ) {
        val prefs = settingsRepository.userPreferences.first()
        if (prefs.autoDownloadNextCount > 0) {
            val upcoming = upcomingEpisodes(availableEpisodeNumbers, watchedEpisodeNumber, prefs.autoDownloadNextCount)
            for (nextEp in upcoming) {
                val already = downloadDao.getEntry(anime.id, nextEp, providerId, voiceover)
                if (already == null || already.status == DownloadStatus.FAILED) {
                    enqueueEpisodeDownload(
                        anime = anime,
                        episodeNumber = nextEp,
                        providerId = providerId,
                        voiceover = voiceover,
                        wifiOnly = prefs.autoDownloadWifiOnly,
                    )
                }
            }
        }
    }

    companion object {
        private val QUALITY_HEIGHT_REGEX = Regex("(\\d{3,4})")

        internal fun parseQualityHeight(quality: String): Int? =
            QUALITY_HEIGHT_REGEX.find(quality)?.groupValues?.getOrNull(1)?.toIntOrNull()

        internal fun selectStreamForQuality(
            streams: List<VideoStream>,
            preferredQuality: Int?,
        ): VideoStream? {
            if (streams.isEmpty()) return null
            if (preferredQuality == null || preferredQuality <= 0) return streams.first()
            val rated = streams.map { it to parseQualityHeight(it.quality) }
            rated.firstOrNull { it.second == preferredQuality }?.first?.let { return it }
            rated.filter { it.second != null && it.second!! <= preferredQuality }
                .maxByOrNull { it.second!! }
                ?.first
                ?.let { return it }
            rated.filter { it.second != null }
                .minByOrNull { it.second!! }
                ?.first
                ?.let { return it }
            return streams.first()
        }

        internal fun selectBestDownloadEntry(
            entries: List<DownloadEntryEntity>,
            preferredVoiceover: String? = null,
        ): DownloadEntryEntity {
            fun statusRank(status: DownloadStatus): Int = when (status) {
                DownloadStatus.COMPLETED -> 0
                DownloadStatus.MUXING -> 1
                DownloadStatus.DOWNLOADING -> 2
                DownloadStatus.QUEUED -> 3
                DownloadStatus.PAUSED -> 4
                DownloadStatus.FAILED -> 5
            }
            return entries.minWith(
                compareBy<DownloadEntryEntity> { statusRank(it.status) }
                    .thenBy { entry ->
                        if (!preferredVoiceover.isNullOrBlank() && entry.voiceover.equals(preferredVoiceover, ignoreCase = true)) {
                            0
                        } else {
                            1
                        }
                    }
                    .thenByDescending { it.updatedAt },
            )
        }
    }
}

