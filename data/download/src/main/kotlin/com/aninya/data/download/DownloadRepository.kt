package com.aninya.data.download

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.work.BackoffPolicy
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
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.entity.DownloadEntryEntity
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.VideoStream
import com.aninya.data.catalog.CatalogRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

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
)

data class AnimeStorageSummary(
    val animeId: String,
    val animeTitle: String,
    val posterUrl: String?,
    val episodesCount: Int,
    val totalBytes: Long,
)

/**
 * Управляет очередью офлайн-загрузок (независимые unique-задачи с лимитом 2 параллельных потока),
 * паузой/возобновлением, менеджером хранилища, экспортом видео, локальным офлайн-фоллбэком и Smart Auto-Download.
 */
@Singleton
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val animeDao: AnimeDao,
    private val episodeProgressDao: EpisodeProgressDao,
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
                animeDao.getByIds(entries.map { it.animeId }.distinct()).associateBy { it.id }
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
                )
            }
        }

    /**
     * Наблюдает статусы загрузок по сериям для указанного аниме.
     * Если для серии существует несколько озвучек, приоритет отдаётся `COMPLETED`,
     * затем активным загрузкам (`DOWNLOADING`/`MUXING`/`QUEUED`) и совпадению `preferredVoiceover`.
     */
    fun observeDownloadsForAnime(
        animeId: String,
        preferredVoiceover: String? = null,
    ): Flow<Map<Int, DownloadEntryEntity>> =
        downloadDao.observeForAnime(animeId).map { list ->
            list.groupBy { it.episodeNumber }
                .mapValues { (_, candidates) ->
                    selectBestDownloadEntry(candidates, preferredVoiceover)
                }
        }

    /**
     * Возвращает готовый локальный видеофайл или офлайн-плейлист `.m3u8`, если серия уже скачана
     * (для мгновенного воспроизведения в авиарежиме, включая локальные субтитры и аудиодорожку).
     */
    suspend fun findOfflineEpisodeStream(
        animeId: String,
        episodeNumber: Int,
        preferredVoiceover: String? = null,
    ): VideoStream? {
        val entry = downloadDao.getCompletedForEpisode(animeId, episodeNumber, preferredVoiceover) ?: return null
        val path = entry.localFilePath ?: return null
        val file = File(path)
        if (!file.exists() || file.length() <= 0L) return null

        val parentDir = file.parentFile
        val sidecarPrefix = if (file.name == "playlist.m3u8") "" else "${file.nameWithoutExtension}."
        val subTrack = listOf("ass", "srt", "vtt")
            .mapNotNull { ext -> parentDir?.let { File(it, "${sidecarPrefix}sub.$ext") } }
            .firstOrNull { it.exists() && it.length() > 0L }
            ?.let { com.aninya.core.model.MediaTrack(url = it.absolutePath, label = "Субтитры (Офлайн)") }
        val audioTrack = parentDir?.let { File(it, "${sidecarPrefix}audio.m4a") }
            ?.takeIf { it.exists() && it.length() > 0L }
            ?.let { com.aninya.core.model.MediaTrack(url = it.absolutePath, label = "Аудио (Офлайн)") }

        return VideoStream(
            url = file.absolutePath,
            quality = "${entry.quality} • Офлайн",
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
        preferredQuality: Int? = null,
    ): AppResult<Unit> {
        val streamsRes = catalogRepository.loadStreamsForEpisode(
            anime = anime,
            providerId = providerId,
            episodeNumber = episodeNumber,
            voiceover = voiceover,
        )
        if (streamsRes is AppResult.Error) return streamsRes
        val stream = selectStreamForQuality((streamsRes as AppResult.Success).data, preferredQuality)
            ?: return AppResult.Error(AppError.ProviderUnavailable(providerId, "Нет доступных потоков для скачивания серии #$episodeNumber"))

        return enqueueStreamDownload(
            animeId = anime.id,
            animeTitle = anime.titleRu,
            episodeNumber = episodeNumber,
            stream = stream,
            wifiOnly = wifiOnly ?: settingsRepository.userPreferences.first().autoDownloadWifiOnly,
            preferredQuality = preferredQuality,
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
            val existing = downloadDao.getEntry(anime.id, epNumber, voiceover)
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
        preferredQuality: Int? = null,
    ): AppResult<Unit> {
        val voiceover = stream.voiceover.ifBlank { "AniLiberty" }
        val displayQuality = if (preferredQuality != null && stream.quality.equals("Auto", ignoreCase = true)) {
            "${preferredQuality}p"
        } else {
            stream.quality
        }
        val prev = downloadDao.getEntry(animeId, episodeNumber, voiceover)
        val initialProgress = if (prev != null && prev.status == DownloadStatus.PAUSED && prev.quality == displayQuality) {
            prev.progress
        } else {
            0f
        }

        downloadDao.upsert(
            DownloadEntryEntity(
                animeId = animeId,
                episodeNumber = episodeNumber,
                providerId = stream.providerId,
                voiceover = voiceover,
                quality = displayQuality,
                localFilePath = null,
                status = DownloadStatus.QUEUED,
                progress = initialProgress,
                totalBytes = prev?.totalBytes ?: 0L,
                updatedAt = System.currentTimeMillis(),
            ),
        )

        val input = Data.Builder()
            .putString(DownloadEpisodeWorker.KEY_ANIME_ID, animeId)
            .putString(DownloadEpisodeWorker.KEY_ANIME_TITLE, animeTitle)
            .putInt(DownloadEpisodeWorker.KEY_EPISODE_NUMBER, episodeNumber)
            .putString(DownloadEpisodeWorker.KEY_PROVIDER_ID, stream.providerId)
            .putString(DownloadEpisodeWorker.KEY_VOICEOVER, voiceover)
            .putString(DownloadEpisodeWorker.KEY_QUALITY, displayQuality)
            .putString(DownloadEpisodeWorker.KEY_STREAM_URL, stream.url)
            .putString(DownloadEpisodeWorker.KEY_HEADERS_JSON, json.encodeToString(stream.headers))
            .putString(DownloadEpisodeWorker.KEY_SUBTITLE_URL, stream.subtitleTrackUrls.firstOrNull()?.url)
            .putString(DownloadEpisodeWorker.KEY_AUDIO_URL, stream.audioTrackUrls.firstOrNull()?.url)
            .putInt(DownloadEpisodeWorker.KEY_PREFERRED_QUALITY, preferredQuality ?: 0)
            .build()

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresStorageNotLow(true)
            .build()

        val workName = uniqueWorkName(animeId, episodeNumber, voiceover)
        val request = OneTimeWorkRequestBuilder<DownloadEpisodeWorker>()
            .setInputData(input)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.SECONDS)
            .addTag("download:$animeId")
            .addTag(workName)
            .build()

        // Независимая unique-задача на каждый эпизод: пауза/удаление отменяют строго её,
        // а ошибка одного эпизода больше не ломает всю остальную очередь (ограничение до 2 потоков — через Semaphore).
        workManager.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, request)
        return AppResult.Success(Unit)
    }

    suspend fun pauseDownload(animeId: String, episodeNumber: Int, voiceover: String) {
        val existing = downloadDao.getEntry(animeId, episodeNumber, voiceover)
        if (existing != null && existing.status != DownloadStatus.COMPLETED) {
            downloadDao.upsert(
                existing.copy(status = DownloadStatus.PAUSED, updatedAt = System.currentTimeMillis()),
            )
        }
        DownloadCancelRegistry.cancel(DownloadCancelRegistry.key(animeId, episodeNumber, voiceover))
        workManager.cancelUniqueWork(uniqueWorkName(animeId, episodeNumber, voiceover))
    }

    suspend fun resumeDownload(animeId: String, episodeNumber: Int, providerId: String, voiceover: String): AppResult<Unit> {
        val existing = downloadDao.getEntry(animeId, episodeNumber, voiceover)
        val savedQuality = existing?.quality?.let(::parseQualityHeight)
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
            preferredQuality = savedQuality,
        )
    }

    suspend fun deleteDownload(animeId: String, episodeNumber: Int, voiceover: String) {
        val existing = downloadDao.getEntry(animeId, episodeNumber, voiceover)
        // Удаляем запись из БД ДО отмены воркера, чтобы catch/finally никогда не воскресил строку.
        downloadDao.delete(animeId, episodeNumber, voiceover)
        DownloadCancelRegistry.cancel(DownloadCancelRegistry.key(animeId, episodeNumber, voiceover))
        workManager.cancelUniqueWork(uniqueWorkName(animeId, episodeNumber, voiceover))

        existing?.localFilePath?.let { path ->
            runCatching {
                val f = File(path)
                if (f.name == "playlist.m3u8" && f.parentFile?.parentFile?.name == "downloads") {
                    f.parentFile?.deleteRecursively()
                } else {
                    val parent = f.parentFile
                    val prefix = "${f.nameWithoutExtension}."
                    listOf("sub.ass", "sub.srt", "sub.vtt", "audio.m4a").forEach { suffix ->
                        parent?.let { File(it, "$prefix$suffix").delete() }
                    }
                    f.delete()
                }
            }
        }

        val basePrefix = DownloadEpisodeWorker.safeBasePrefix(animeId, episodeNumber, voiceover)
        val downloadsRoot = File(context.filesDir, "downloads")
        downloadsRoot.listFiles()?.forEach { file ->
            if (DownloadEpisodeWorker.matchesPrefixSafely(file.name, basePrefix)) {
                runCatching {
                    if (file.isDirectory) file.deleteRecursively() else file.delete()
                }
            }
        }
    }

    suspend fun computeStorageBreakdown(): List<AnimeStorageSummary> = withContext(Dispatchers.IO) {
        val all = downloadDao.observeAll().first()
        if (all.isEmpty()) return@withContext emptyList()
        val animeById = animeDao.getByIds(all.map { it.animeId }.distinct()).associateBy { it.id }
        all.groupBy { it.animeId }.map { (animeId, entries) ->
            val diskBytes = entries.sumOf { entry ->
                val path = entry.localFilePath
                if (!path.isNullOrBlank()) {
                    val f = File(path)
                    when {
                        f.name == "playlist.m3u8" && f.parentFile?.parentFile?.name == "downloads" ->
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
            deleteDownload(entry.animeId, entry.episodeNumber, entry.voiceover)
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
                    deleteDownload(entry.animeId, entry.episodeNumber, entry.voiceover)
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

    /**
     * Удаляет завершённую офлайн-загрузку просмотренной серии, если включена настройка `autoDeleteWatchedDownloads`.
     * Если [voiceover] задан — удаляется только совпавшая озвучка (без учёта регистра);
     * если `null` — удаляются все завершённые загрузки этой серии.
     */
    suspend fun deleteWatchedDownloadIfEnabled(
        animeId: String,
        episodeNumber: Int,
        voiceover: String?,
    ) {
        val prefs = settingsRepository.userPreferences.first()
        if (!prefs.autoDeleteWatchedDownloads) return

        val completedForEpisode = downloadDao.observeForAnime(animeId)
            .first()
            .filter { it.episodeNumber == episodeNumber && it.status == DownloadStatus.COMPLETED }

        val targets = if (voiceover.isNullOrBlank()) {
            completedForEpisode
        } else {
            completedForEpisode.filter { it.voiceover.equals(voiceover, ignoreCase = true) }
        }
        for (item in targets) {
            deleteDownload(item.animeId, item.episodeNumber, item.voiceover)
        }
    }

    /**
     * Вызывается плеером при отметке серии просмотренной (≥85%):
     * 1) Если [deleteWatchedNow] == `true` и включено `autoDeleteWatchedDownloads` — удаляет скачанный файл
     *    только совпадающей озвучки (по умолчанию `false`, чтобы не удалять файл во время активного воспроизведения;
     *    отложенное удаление выполняется через [deleteWatchedDownloadIfEnabled]).
     * 2) Если `autoDownloadNextCount > 0` — ставит в очередь следующие N серий (учитывая `autoDownloadWifiOnly`).
     */
    suspend fun onEpisodeWatched(
        anime: Anime,
        watchedEpisodeNumber: Int,
        availableEpisodeNumbers: List<Int>,
        providerId: String,
        voiceover: String,
        deleteWatchedNow: Boolean = false,
    ) {
        val prefs = settingsRepository.userPreferences.first()
        if (deleteWatchedNow) {
            deleteWatchedDownloadIfEnabled(
                animeId = anime.id,
                episodeNumber = watchedEpisodeNumber,
                voiceover = voiceover,
            )
        }
        if (prefs.autoDownloadNextCount > 0) {
            val upcoming = availableEpisodeNumbers
                .filter { it > watchedEpisodeNumber }
                .sorted()
                .take(prefs.autoDownloadNextCount)
            for (nextEp in upcoming) {
                val already = downloadDao.getEntry(anime.id, nextEp, voiceover)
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

    private fun uniqueWorkName(animeId: String, episodeNumber: Int, voiceover: String): String =
        "aninya_dl_${animeId}_${episodeNumber}_${voiceover}"

    companion object {
        internal val DOWNLOAD_LANES = listOf("aninya_dl_lane_0", "aninya_dl_lane_1")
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

