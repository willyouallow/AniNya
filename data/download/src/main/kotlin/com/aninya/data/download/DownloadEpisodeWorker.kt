package com.aninya.data.download

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.aninya.core.database.dao.DownloadDao
import com.aninya.core.database.entity.DownloadEntryEntity
import com.aninya.core.model.DownloadStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Фоновый воркер офлайн-загрузки серий (`WorkManager` + `ForegroundService`, 100% 16 KB page-size safe):
 * - Для прямых MP4/MKV: докачка через HTTP `Range` + `If-Range` в `.part` файл с проверкой `Content-Length` и атомарным rename.
 * - Для HLS (`.m3u8`):
 *   - Нешифрованный MPEG-TS → атомарное скачивание сегментов в `.part` и бинарная сборка в `.ts`.
 *   - fMP4 или AES-128 HLS → атомарное скачивание init/ключей/сегментов и автономный локальный `playlist.m3u8` для `libmpv`.
 */
@HiltWorker
class DownloadEpisodeWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val okHttpClient: OkHttpClient,
    private val downloadDao: DownloadDao,
    private val json: Json,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val animeId = inputData.getString(KEY_ANIME_ID) ?: return@withContext Result.failure()
        val animeTitle = inputData.getString(KEY_ANIME_TITLE) ?: animeId
        val episodeNumber = inputData.getInt(KEY_EPISODE_NUMBER, 1)
        val providerId = inputData.getString(KEY_PROVIDER_ID) ?: "aniliberty"
        val voiceover = inputData.getString(KEY_VOICEOVER) ?: "AniLiberty"
        val quality = inputData.getString(KEY_QUALITY) ?: "Auto"
        val streamUrl = inputData.getString(KEY_STREAM_URL) ?: return@withContext Result.failure()
        val headersJson = inputData.getString(KEY_HEADERS_JSON) ?: "{}"
        val subtitleUrl = inputData.getString(KEY_SUBTITLE_URL)
        val audioUrl = inputData.getString(KEY_AUDIO_URL)

        val headers: Map<String, String> = runCatching {
            json.decodeFromString<Map<String, String>>(headersJson)
        }.getOrDefault(emptyMap())

        val notifId = ("dl:$animeId:$episodeNumber:$voiceover").hashCode()
        val notifTitle = "$animeTitle • Серия $episodeNumber"

        runCatching {
            setForeground(createForegroundInfo(notifId, notifTitle, "Подготовка ($voiceover)…", 0, indeterminate = true))
        }

        val downloadsRoot = File(applicationContext.filesDir, "downloads").apply { mkdirs() }
        val safeBase = "${animeId.replace(Regex("[^a-zA-Z0-9_-]"), "_")}_ep${episodeNumber}_${voiceover.replace(Regex("[^a-zA-Z0-9а-яА-Я_-]"), "_")}"
        val workDir = File(downloadsRoot, ".tmp_$safeBase").apply { mkdirs() }

        var totalBytes = 0L
        var lastProgressUpdate = 0L

        suspend fun updateDb(
            status: DownloadStatus,
            progress: Float,
            localPath: String? = null,
            bytes: Long = totalBytes,
        ) {
            downloadDao.upsert(
                DownloadEntryEntity(
                    animeId = animeId,
                    episodeNumber = episodeNumber,
                    providerId = providerId,
                    voiceover = voiceover,
                    quality = quality,
                    localFilePath = localPath,
                    status = status,
                    progress = progress.coerceIn(0f, 1f),
                    totalBytes = bytes,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            val now = System.currentTimeMillis()
            if (now - lastProgressUpdate > 700L || status == DownloadStatus.MUXING) {
                lastProgressUpdate = now
                val pct = (progress * 100f).toInt().coerceIn(0, 100)
                val sub = when (status) {
                    DownloadStatus.MUXING -> "Сборка офлайн-файла…"
                    else -> "Загрузка: $pct% ($voiceover • $quality)"
                }
                runCatching {
                    setForeground(createForegroundInfo(notifId, notifTitle, sub, pct, status == DownloadStatus.MUXING))
                }
            }
        }

        try {
            updateDb(DownloadStatus.DOWNLOADING, 0.01f)

            val isHls = streamUrl.contains(".m3u8", ignoreCase = true)
            val outputFile: File
            val finalSizeBytes: Long

            if (isHls) {
                val hlsResult = downloadHlsOffline(
                    streamUrl = streamUrl,
                    headers = headers,
                    downloadsRoot = downloadsRoot,
                    safeBase = safeBase,
                    workDir = workDir,
                    subtitleUrl = subtitleUrl,
                    audioUrl = audioUrl,
                    onProgress = { frac, bytes ->
                        totalBytes = bytes
                        updateDb(DownloadStatus.DOWNLOADING, frac * 0.90f, bytes = bytes)
                    },
                    onAssemblyStart = {
                        updateDb(DownloadStatus.MUXING, 0.92f, bytes = totalBytes)
                    },
                )
                outputFile = hlsResult.first
                finalSizeBytes = hlsResult.second
            } else {
                val ext = if (streamUrl.contains(".mkv", ignoreCase = true)) "mkv" else "mp4"
                val rawVideoFile = File(workDir, "video.$ext")
                downloadDirectWithResume(
                    url = streamUrl,
                    headers = headers,
                    targetFile = rawVideoFile,
                    onProgress = { frac, bytes ->
                        totalBytes = bytes
                        updateDb(DownloadStatus.DOWNLOADING, frac * 0.92f, bytes = bytes)
                    },
                )
                outputFile = File(downloadsRoot, "$safeBase.$ext")
                atomicReplaceFile(rawVideoFile, outputFile)
                val sidecarBytes = downloadCompanionSidecars(
                    targetDir = downloadsRoot,
                    sidecarPrefix = "$safeBase.",
                    headers = headers,
                    subtitleUrl = subtitleUrl,
                    audioUrl = audioUrl,
                )
                finalSizeBytes = outputFile.length() + sidecarBytes
            }

            totalBytes = finalSizeBytes
            workDir.deleteRecursively()
            updateDb(
                status = DownloadStatus.COMPLETED,
                progress = 1.0f,
                localPath = outputFile.absolutePath,
                bytes = totalBytes,
            )
            Result.success()
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                val prev = runCatching { downloadDao.getEntry(animeId, episodeNumber, voiceover) }.getOrNull()
                if (prev != null && prev.status != DownloadStatus.COMPLETED) {
                    updateDb(DownloadStatus.PAUSED, prev.progress)
                }
            }
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Download failed for $animeId ep $episodeNumber", t)
            withContext(NonCancellable) {
                updateDb(DownloadStatus.FAILED, 0f)
            }
            Result.failure()
        }
    }

    private suspend fun downloadHlsOffline(
        streamUrl: String,
        headers: Map<String, String>,
        downloadsRoot: File,
        safeBase: String,
        workDir: File,
        subtitleUrl: String?,
        audioUrl: String?,
        onProgress: suspend (fraction: Float, totalBytes: Long) -> Unit,
        onAssemblyStart: suspend () -> Unit,
    ): Pair<File, Long> {
        var playlistUrl = streamUrl
        var playlistText = fetchText(playlistUrl, headers)

        if (HlsPlaylistParser.isMasterPlaylist(playlistText)) {
            val variants = HlsPlaylistParser.parseMasterVariants(playlistText, playlistUrl)
            val chosen = variants.firstOrNull() ?: throw IllegalStateException("HLS master-плейлист пуст")
            playlistUrl = chosen.url
            playlistText = fetchText(playlistUrl, headers)
        }

        val mediaPlaylist = HlsPlaylistParser.parseMediaPlaylist(playlistText, playlistUrl)
        if (mediaPlaylist.segmentUrls.isEmpty()) {
            throw IllegalStateException("HLS-плейлист не содержит сегментов")
        }

        val needsPlaylistBundle = mediaPlaylist.hasEncryptionKey || mediaPlaylist.initSegmentUrl != null

        if (needsPlaylistBundle) {
            // Автономный локальный HLS-пакет (fMP4 или AES-128): каждый файл пишется через .part -> rename,
            // поэтому существующий финальный файл гарантированно завершён целиком.
            val bundleDir = File(downloadsRoot, safeBase).apply { mkdirs() }
            var downloadedBytes = 0L

            val initLocalName = mediaPlaylist.initSegmentUrl?.let { initUrl ->
                val initFile = File(bundleDir, "init.mp4")
                if (!initFile.exists() || initFile.length() == 0L) {
                    downloadDirectWithResume(initUrl, headers, initFile) { _, _ -> }
                }
                downloadedBytes += initFile.length()
                initFile.name
            }

            val keyUrlToLocalName = linkedMapOf<String, String>()
            mediaPlaylist.keyUrls.forEachIndexed { idx, keyUrl ->
                val keyName = "key_$idx.bin"
                val keyFile = File(bundleDir, keyName)
                if (!keyFile.exists() || keyFile.length() == 0L) {
                    downloadDirectWithResume(keyUrl, headers, keyFile) { _, _ -> }
                }
                downloadedBytes += keyFile.length()
                keyUrlToLocalName[keyUrl] = keyName
            }

            val totalCount = mediaPlaylist.segmentUrls.size
            val segmentExt = if (mediaPlaylist.initSegmentUrl != null) "m4s" else "ts"
            val segmentLocalNames = mutableListOf<String>()
            mediaPlaylist.segmentUrls.forEachIndexed { index, segUrl ->
                val segName = String.format("seg_%05d.%s", index, segmentExt)
                val segFile = File(bundleDir, segName)
                if (!segFile.exists() || segFile.length() == 0L) {
                    downloadDirectWithResume(segUrl, headers, segFile) { _, _ -> }
                }
                downloadedBytes += segFile.length()
                segmentLocalNames += segName
                onProgress((index + 1).toFloat() / totalCount.toFloat(), downloadedBytes)
            }

            val sidecarBytes = downloadCompanionSidecars(
                targetDir = bundleDir,
                sidecarPrefix = "",
                headers = headers,
                subtitleUrl = subtitleUrl,
                audioUrl = audioUrl,
            )
            downloadedBytes += sidecarBytes

            onAssemblyStart()
            val offlineM3u8 = HlsPlaylistParser.rewriteForOffline(
                content = playlistText,
                baseUrl = playlistUrl,
                initLocalName = initLocalName,
                keyUrlToLocalName = keyUrlToLocalName,
                segmentLocalNames = segmentLocalNames,
            )
            val tmpPlaylist = File(bundleDir, "playlist.m3u8.part")
            val playlistFile = File(bundleDir, "playlist.m3u8")
            tmpPlaylist.writeText(offlineM3u8)
            atomicReplaceFile(tmpPlaylist, playlistFile)
            downloadedBytes += playlistFile.length()
            return playlistFile to downloadedBytes
        }

        // Стандартный нешифрованный MPEG-TS HLS: атомарно скачиваем сегменты и склеиваем в .ts.part -> .ts.
        val segmentsDir = File(workDir, "seg").apply { mkdirs() }
        val localFiles = mutableListOf<File>()
        var downloadedBytes = 0L

        val totalCount = mediaPlaylist.segmentUrls.size
        mediaPlaylist.segmentUrls.forEachIndexed { index, segUrl ->
            val segFile = File(segmentsDir, String.format("seg_%05d.ts", index))
            if (!segFile.exists() || segFile.length() == 0L) {
                downloadDirectWithResume(segUrl, headers, segFile) { _, _ -> }
            }
            downloadedBytes += segFile.length()
            localFiles += segFile
            onProgress((index + 1).toFloat() / totalCount.toFloat(), downloadedBytes)
        }

        onAssemblyStart()
        val tmpOutput = File(downloadsRoot, "$safeBase.ts.part")
        val outputFile = File(downloadsRoot, "$safeBase.ts")
        concatBinaryFiles(localFiles, tmpOutput)
        atomicReplaceFile(tmpOutput, outputFile)

        val sidecarBytes = downloadCompanionSidecars(
            targetDir = downloadsRoot,
            sidecarPrefix = "$safeBase.",
            headers = headers,
            subtitleUrl = subtitleUrl,
            audioUrl = audioUrl,
        )
        return outputFile to (outputFile.length() + sidecarBytes)
    }

    private suspend fun downloadCompanionSidecars(
        targetDir: File,
        sidecarPrefix: String,
        headers: Map<String, String>,
        subtitleUrl: String?,
        audioUrl: String?,
    ): Long {
        var bytes = 0L
        subtitleUrl?.takeIf { it.isNotBlank() }?.let { url ->
            val subExt = when {
                url.contains(".vtt", ignoreCase = true) -> "vtt"
                url.contains(".srt", ignoreCase = true) -> "srt"
                else -> "ass"
            }
            val subFile = File(targetDir, "${sidecarPrefix}sub.$subExt")
            runCatching {
                downloadDirectWithResume(url, headers, subFile) { _, _ -> }
                bytes += subFile.length()
            }
        }
        audioUrl?.takeIf { it.isNotBlank() }?.let { url ->
            val audFile = File(targetDir, "${sidecarPrefix}audio.m4a")
            runCatching {
                downloadDirectWithResume(url, headers, audFile) { _, _ -> }
                bytes += audFile.length()
            }
        }
        return bytes
    }

    private fun concatBinaryFiles(inputs: List<File>, outputFile: File) {
        if (outputFile.exists()) outputFile.delete()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 8)
        FileOutputStream(outputFile).use { out ->
            for (part in inputs) {
                FileInputStream(part).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
            out.flush()
        }
        if (!outputFile.exists() || outputFile.length() == 0L) {
            throw IllegalStateException("Не удалось собрать итоговый видеофайл ${outputFile.name}")
        }
    }

    private suspend fun fetchText(url: String, headers: Map<String, String>): String {
        val builder = Request.Builder().url(url).get()
        applyHeaders(builder, headers)
        okHttpClient.newCall(builder.build()).awaitResponse().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} для $url")
            return resp.body.string()
        }
    }

    /**
     * Атомарное скачивание в `<name>.part` с безопасным Range + If-Range resume,
     * обработкой 416 через полный перезапрос и проверкой `written == expectedTotal` перед переименованием.
     */
    private suspend fun downloadDirectWithResume(
        url: String,
        headers: Map<String, String>,
        targetFile: File,
        onProgress: suspend (fraction: Float, totalBytes: Long) -> Unit,
    ) {
        if (targetFile.exists() && targetFile.length() > 0L) {
            onProgress(1f, targetFile.length())
            return
        }
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        val etagFile = File(targetFile.parentFile, "${targetFile.name}.etag")

        downloadIntoPart(url, headers, partFile, etagFile, allowRange = true, onProgress = onProgress)
        atomicReplaceFile(partFile, targetFile)
        etagFile.delete()
    }

    private suspend fun downloadIntoPart(
        url: String,
        headers: Map<String, String>,
        partFile: File,
        etagFile: File,
        allowRange: Boolean,
        onProgress: suspend (fraction: Float, totalBytes: Long) -> Unit,
    ) {
        val existingBytes = if (allowRange && partFile.exists()) partFile.length() else 0L
        val savedValidator = if (existingBytes > 0L && etagFile.exists()) {
            runCatching { etagFile.readText().trim().takeIf { it.isNotBlank() } }.getOrNull()
        } else {
            null
        }
        val builder = Request.Builder().url(url).get()
        applyHeaders(builder, headers)
        if (existingBytes > 0L) {
            builder.header("Range", "bytes=$existingBytes-")
            if (savedValidator != null) {
                builder.header("If-Range", savedValidator)
            }
        }

        val retryFull = okHttpClient.newCall(builder.build()).awaitResponse().use { resp ->
            if (resp.code == 416 && allowRange) {
                // Диапазон устарел или не совпадает с сервером — НЕ считаем файл готовым, качаем заново.
                partFile.delete()
                etagFile.delete()
                return@use true
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} при скачивании $url")
            }
            val validator = resp.header("ETag") ?: resp.header("Last-Modified")
            if (!validator.isNullOrBlank()) {
                runCatching { etagFile.writeText(validator) }
            }
            val isPartial = resp.code == 206 && existingBytes > 0L
            val contentLength = resp.body.contentLength()
            val expectedTotal = if (contentLength > 0L) {
                if (isPartial) existingBytes + contentLength else contentLength
            } else {
                -1L
            }

            var written = if (isPartial) existingBytes else 0L
            FileOutputStream(partFile, isPartial).use { out ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                val input = resp.body.byteStream()
                while (true) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    written += read
                    if (expectedTotal > 0L) {
                        onProgress(written.toFloat() / expectedTotal.toFloat(), written)
                    }
                }
                out.flush()
            }
            if (expectedTotal > 0L && written != expectedTotal) {
                throw IOException("Неполная загрузка: получено $written из $expectedTotal байт")
            }
            if (written <= 0L) {
                throw IOException("Сервер вернул пустой файл для $url")
            }
            onProgress(1f, written)
            false
        }
        if (retryFull) {
            downloadIntoPart(url, headers, partFile, etagFile, allowRange = false, onProgress = onProgress)
        }
    }

    private fun atomicReplaceFile(source: File, destination: File) {
        if (destination.exists()) destination.delete()
        if (!source.renameTo(destination)) {
            source.copyTo(destination, overwrite = true)
            source.delete()
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) cont.resume(response) else response.close()
                }
            },
        )
    }

    private fun applyHeaders(builder: Request.Builder, headers: Map<String, String>) {
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            builder.header("User-Agent", "AniNya-Android/0.4")
        }
        headers.forEach { (k, v) -> builder.header(k, v) }
    }

    private fun createForegroundInfo(
        notifId: Int,
        title: String,
        subtitle: String,
        progress: Int,
        indeterminate: Boolean,
    ): ForegroundInfo {
        val notification = AniNyaNotificationHelper.buildDownloadNotification(
            context = applicationContext,
            title = title,
            subtitle = subtitle,
            progressPercent = progress,
            indeterminate = indeterminate,
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notifId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notifId, notification)
        }
    }

    companion object {
        private const val TAG = "AniNyaDownload"
        const val KEY_ANIME_ID = "anime_id"
        const val KEY_ANIME_TITLE = "anime_title"
        const val KEY_EPISODE_NUMBER = "episode_number"
        const val KEY_PROVIDER_ID = "provider_id"
        const val KEY_VOICEOVER = "voiceover"
        const val KEY_QUALITY = "quality"
        const val KEY_STREAM_URL = "stream_url"
        const val KEY_HEADERS_JSON = "headers_json"
        const val KEY_SUBTITLE_URL = "subtitle_url"
        const val KEY_AUDIO_URL = "audio_url"
    }
}
