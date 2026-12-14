package com.aninya.data.download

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
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.VideoStream
import com.aninya.data.catalog.CatalogRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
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

/**
 * Управляет очередью офлайн-загрузок, паузой/возобновлением, локальным офлайн-фоллбэком
 * и Smart Auto-Download (фоновая подкачка следующих N серий + автоудаление просмотренных).
 */
@Singleton
class DownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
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

    fun observeDownloadsForAnime(animeId: String): Flow<Map<Int, DownloadEntryEntity>> =
        downloadDao.observeForAnime(animeId).map { list ->
            list.associateBy { it.episodeNumber }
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
    ): AppResult<Unit> {
        val streamsRes = catalogRepository.loadStreamsForEpisode(
            anime = anime,
            providerId = providerId,
            episodeNumber = episodeNumber,
            voiceover = voiceover,
        )
        if (streamsRes is AppResult.Error) return streamsRes
        val stream = (streamsRes as AppResult.Success).data.firstOrNull()
            ?: return AppResult.Error(AppError.ProviderUnavailable(providerId, "Нет доступных потоков для скачивания серии #$episodeNumber"))

        return enqueueStreamDownload(
            animeId = anime.id,
            animeTitle = anime.titleRu,
            episodeNumber = episodeNumber,
            stream = stream,
            wifiOnly = wifiOnly ?: settingsRepository.userPreferences.first().autoDownloadWifiOnly,
        )
    }

    suspend fun enqueueStreamDownload(
        animeId: String,
        animeTitle: String,
        episodeNumber: Int,
        stream: VideoStream,
        wifiOnly: Boolean = false,
    ): AppResult<Unit> {
        val voiceover = stream.voiceover.ifBlank { "AniLiberty" }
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
                updatedAt = System.currentTimeMillis(),
            ),
        )

        val input = Data.Builder()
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

        val workName = uniqueWorkName(animeId, episodeNumber, voiceover)
        val request = OneTimeWorkRequestBuilder<DownloadEpisodeWorker>()
            .setInputData(input)
            .setConstraints(constraints)
            .addTag("download:$animeId")
            .build()

        workManager.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, request)
        return AppResult.Success(Unit)
    }

    suspend fun pauseDownload(animeId: String, episodeNumber: Int, voiceover: String) {
        workManager.cancelUniqueWork(uniqueWorkName(animeId, episodeNumber, voiceover))
        val existing = downloadDao.getEntry(animeId, episodeNumber, voiceover) ?: return
        if (existing.status != DownloadStatus.COMPLETED) {
            downloadDao.upsert(
                existing.copy(status = DownloadStatus.PAUSED, updatedAt = System.currentTimeMillis()),
            )
        }
    }

    suspend fun resumeDownload(animeId: String, episodeNumber: Int, providerId: String, voiceover: String): AppResult<Unit> {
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
        )
    }

    suspend fun deleteDownload(animeId: String, episodeNumber: Int, voiceover: String) {
        workManager.cancelUniqueWork(uniqueWorkName(animeId, episodeNumber, voiceover))
        val existing = downloadDao.getEntry(animeId, episodeNumber, voiceover)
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
        val safeBase = "${animeId.replace(Regex("[^a-zA-Z0-9_-]"), "_")}_ep${episodeNumber}_${voiceover.replace(Regex("[^a-zA-Z0-9а-яА-Я_-]"), "_")}"
        val downloadsRoot = File(context.filesDir, "downloads")
        val tempDir = File(downloadsRoot, ".tmp_$safeBase")
        if (tempDir.exists()) runCatching { tempDir.deleteRecursively() }
        val bundleDir = File(downloadsRoot, safeBase)
        if (bundleDir.exists() && bundleDir.isDirectory) runCatching { bundleDir.deleteRecursively() }
        downloadDao.delete(animeId, episodeNumber, voiceover)
    }

    /**
     * Вызывается плеером при отметке серии просмотренной (≥85%):
     * 1) Если включено `autoDeleteWatchedDownloads` — удаляет скачанный файл этой серии.
     * 2) Если `autoDownloadNextCount > 0` — ставит в очередь следующие N серий (учитывая `autoDownloadWifiOnly`).
     */
    suspend fun onEpisodeWatched(
        anime: Anime,
        watchedEpisodeNumber: Int,
        availableEpisodeNumbers: List<Int>,
        providerId: String,
        voiceover: String,
    ) {
        val prefs = settingsRepository.userPreferences.first()
        if (prefs.autoDeleteWatchedDownloads) {
            val completed = downloadDao.getCompletedForEpisode(anime.id, watchedEpisodeNumber)
            if (completed != null) {
                deleteDownload(completed.animeId, completed.episodeNumber, completed.voiceover)
            }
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
}
