package com.aninya.data.download

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.LocalProfile
import com.aninya.core.model.episodeLabel
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.aninya.core.database.dao.DownloadDao
import android.os.SystemClock
import com.aninya.core.model.DownloadStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.security.MessageDigest
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Фоновый воркер офлайн-загрузки серий (`WorkManager` + `ForegroundService`, 100% 16 KB page-size safe):
 * - Для прямых MP4/MKV: докачка через HTTP `Range` + `If-Range` в `.part` файл с проверкой `Content-Length` и атомарным rename.
 * - Для HLS (`.m3u8`):
 *   - MPEG-TS и fMP4 → локальный плейлист с исходными диапазонами байтов.
 *   - fMP4 или AES-128 HLS → атомарное скачивание init/ключей/сегментов и автономный локальный `playlist.m3u8` для `libmpv`.
 */
@HiltWorker
class DownloadEpisodeWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val okHttpClient: OkHttpClient,
    private val profile: LocalProfile,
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

        val safeBase = downloadKey(animeId, episodeNumber, providerId, voiceover, quality)
        DownloadLocks.writer(safeBase).withLock {
            val entry = downloadDao.getEntry(animeId, episodeNumber, providerId, voiceover, quality)
                ?: return@withLock Result.success()
            if (entry.workId != null && entry.workId != id.toString()) return@withLock Result.success()
            if (entry.status == DownloadStatus.PAUSED || entry.status == DownloadStatus.COMPLETED) return@withLock Result.success()
            val notifId = profile.scopedName(safeBase).hashCode()
            val notifTitle = appText(TextRes.string.aninya_episode, animeTitle, episodeNumber.episodeLabel())

            runCatching {
                setForeground(createForegroundInfo(notifId, notifTitle, appText(TextRes.string.aninya_preparing, voiceover), 0, indeterminate = true))
            }

            val downloadsRoot = profile.downloadDirectory(applicationContext.filesDir).apply { mkdirs() }
            val workDir = File(downloadsRoot, ".tmp_$safeBase").apply { mkdirs() }

            var totalBytes = 0L
            var lastProgressUpdate: Long? = null

            suspend fun updateDb(
                status: DownloadStatus,
                progress: Float,
                localPath: String? = null,
                bytes: Long = totalBytes,
            ) {
                val now = SystemClock.elapsedRealtime()
                if (!shouldWriteProgress(status, lastProgressUpdate, now)) return
                lastProgressUpdate = now
                val updated = downloadDao.updateWork(
                    animeId, episodeNumber, providerId, voiceover, quality, entry.workId, status,
                    progress.coerceIn(0f, 1f), localPath, bytes, System.currentTimeMillis(),
                )
                if (updated == 0) throw CancellationException(appText(TextRes.string.aninya_download_canceled_or_replaced))
                if (status == DownloadStatus.DOWNLOADING || status == DownloadStatus.MUXING) {
                    val pct = (progress * 100f).toInt().coerceIn(0, 100)
                    val sub = when (status) {
                        DownloadStatus.MUXING -> appText(TextRes.string.aninya_preparing_offline_file)
                        else -> appText(TextRes.string.aninya_downloading_208, pct, voiceover, quality)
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
                // A user pause has already changed the row. WorkManager may reschedule a system stop.
                withContext(NonCancellable) {
                    runCatching { updateDb(DownloadStatus.QUEUED, entry.progress) }
                }
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "Download failed: ${t.javaClass.simpleName}")
                withContext(NonCancellable) {
                    updateDb(DownloadStatus.FAILED, 0f)
                }
                Result.failure()
            }
        }
    }

    private suspend fun downloadHlsOffline(
        streamUrl: String,
        headers: Map<String, String>,
        downloadsRoot: File,
        safeBase: String,
        subtitleUrl: String?,
        audioUrl: String?,
        onProgress: suspend (fraction: Float, totalBytes: Long) -> Unit,
        onAssemblyStart: suspend () -> Unit,
    ): Pair<File, Long> {
        val root = File(downloadsRoot, safeBase).apply { mkdirs() }
        val initial = fetchText(streamUrl, headers)
        val variant = if (HlsPlaylistParser.isMasterPlaylist(initial)) {
            HlsPlaylistParser.parseMasterVariants(initial, streamUrl).firstOrNull()
                ?: error(appText(TextRes.string.aninya_empty_hls_master_playlist))
        } else null
        val videoUrl = variant?.url ?: streamUrl
        val video = if (variant == null) initial else fetchText(videoUrl, headers)
        val audio = audioUrl ?: variant?.audioPlaylistUrl
        val separateAudio = audio != null && (audio == variant?.audioPlaylistUrl || audio.contains(".m3u8", true))
        var bytes = 0L
        val referenced = mutableSetOf<String>()

        suspend fun bundle(text: String, url: String, name: String, from: Float, to: Float) {
            require(text.trimStart().startsWith("#EXTM3U") && !HlsPlaylistParser.isMasterPlaylist(text))
            val media = HlsPlaylistParser.parseMediaPlaylist(text, url)
            require(media.segmentUrls.isNotEmpty()) { appText(TextRes.string.aninya_hls_playlist_contains_no_segments) }
            // Keep each complete backing resource once. EXT-X-BYTERANGE offsets stay relative
            // to the same file, even when a server uses one MP4 for both map and media.
            val resources = (media.initSegmentUrls + media.keyUrls + media.segmentUrls).distinct()
            val playlistId = playlistFingerprint(text, url)
            val local = mutableMapOf<String, String>()
            for ((index, remote) in resources.withIndex()) {
                val ext = when {
                    remote in media.keyUrls -> "bin"
                    remote in media.initSegmentUrls -> "mp4"
                    media.initSegmentUrl != null -> "m4s"
                    else -> "ts"
                }
                val digest = MessageDigest.getInstance("SHA-256").digest("$playlistId:$remote".toByteArray())
                    .joinToString("") { "%02x".format(it) }
                val file = File(root, "$digest.$ext")
                if (referenced.add(file.name)) {
                    downloadDirectWithResume(remote, headers, file) { _, _ -> }
                    bytes += file.length()
                }
                local[remote] = file.name
                onProgress(from + (to - from) * (index + 1) / resources.size, bytes)
            }
            val rewritten = HlsPlaylistParser.rewriteForOffline(
                content = text, baseUrl = url, initLocalName = null, keyUrlToLocalName = local,
                segmentLocalNames = media.segmentUrls.map(local::getValue), initNames = local,
            )
            val temp = File(root, "$name.part")
            temp.writeText(rewritten)
            atomicReplaceFile(temp, File(root, name))
            referenced += name
        }

        bundle(video, videoUrl, "playlist.m3u8", 0f, if (separateAudio) 0.8f else 1f)
        if (separateAudio) {
            bundle(fetchText(audio, headers), audio, "audio.m3u8", 0.8f, 1f)
        }
        onAssemblyStart()
        root.listFiles()?.filter { it.name !in referenced }?.forEach { it.delete() }
        downloadCompanionSidecars(root, "", headers, subtitleUrl, audio.takeUnless { separateAudio })
        return File(root, "playlist.m3u8") to root.listFiles().orEmpty().sumOf { it.length() }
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

    private suspend fun fetchText(url: String, headers: Map<String, String>): String {
        val builder = Request.Builder().url(url).get()
        applyHeaders(builder, headers)
        okHttpClient.newCall(builder.build()).awaitResponse().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException(appText(TextRes.string.aninya_http_for, resp.code, url))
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
        val partLength = if (allowRange && partFile.exists()) partFile.length() else 0L
        val savedValidator = if (partLength > 0L && etagFile.exists()) {
            runCatching { etagFile.readText().trim().takeIf { it.isNotBlank() } }.getOrNull()
        } else {
            null
        }
        val builder = Request.Builder().url(url).get()
        applyHeaders(builder, headers)
        builder.removeHeader("Range").removeHeader("If-Range").header("Accept-Encoding", "identity")
        val existingBytes = if (savedValidator != null) partLength else 0L
        if (savedValidator != null) {
            builder.header("Range", "bytes=$existingBytes-")
            builder.header("If-Range", savedValidator)
        }

        val retryFull = okHttpClient.newCall(builder.build()).awaitResponse().use { resp ->
            if (resp.code == 416 && allowRange) {
                // Диапазон устарел или не совпадает с сервером — НЕ считаем файл готовым, качаем заново.
                partFile.delete()
                etagFile.delete()
                return@use true
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException(appText(TextRes.string.aninya_http_while_downloading, resp.code, url))
            }
            val validator = resp.header("ETag")?.takeUnless { it.startsWith("W/") } ?: resp.header("Last-Modified")
            val isPartial = resp.code == 206
            val contentLength = resp.body.contentLength()
            val expectedTotal = if (isPartial) {
                val total = validatedRangeTotal(resp.header("Content-Range"), existingBytes, contentLength)
                if (total == null || existingBytes == 0L || (validator != null && validator != savedValidator)) {
                    if (allowRange) return@use true
                    throw IOException(appText(TextRes.string.aninya_invalid_response_range))
                }
                total
            } else contentLength

            var written = if (isPartial) existingBytes else 0L
            FileOutputStream(partFile, isPartial).use { out ->
                // Truncate before recording a new validator, so a crash cannot mix two versions.
                if (!validator.isNullOrBlank()) etagFile.writeText(validator)
                else if (!isPartial) etagFile.delete()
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
                throw IOException(appText(TextRes.string.aninya_incomplete_download_received_of_bytes, written, expectedTotal))
            }
            if (written <= 0L) {
                throw IOException(appText(TextRes.string.aninya_server_returned_an_empty_file_for, url))
            }
            onProgress(1f, written)
            false
        }
        if (retryFull) {
            downloadIntoPart(url, headers, partFile, etagFile, allowRange = false, onProgress = onProgress)
        }
    }

    private fun atomicReplaceFile(source: File, destination: File) {
        java.nio.file.Files.move(
            source.toPath(), destination.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        )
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
        internal fun playlistFingerprint(text: String, url: String): String =
            MessageDigest.getInstance("SHA-256").digest("$url\n$text".toByteArray())
                .joinToString("") { "%02x".format(it) }

        internal fun validatedRangeTotal(header: String?, offset: Long, length: Long): Long? {
            val parts = Regex("""bytes (\d+)-(\d+)/(\d+)""").matchEntire(header.orEmpty())?.groupValues
                ?: return null
            val start = parts[1].toLongOrNull() ?: return null
            val end = parts[2].toLongOrNull() ?: return null
            val total = parts[3].toLongOrNull() ?: return null
            return total.takeIf {
                start == offset && start <= end && end < total && (length < 0 || length == end - start + 1)
            }
        }

        internal fun shouldWriteProgress(status: DownloadStatus, previous: Long?, now: Long): Boolean =
            status != DownloadStatus.DOWNLOADING || previous == null || now - previous >= 750L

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
