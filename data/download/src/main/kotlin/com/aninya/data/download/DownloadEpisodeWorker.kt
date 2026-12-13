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
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

/**
 * Фоновый воркер офлайн-загрузки серий (`WorkManager` + `ForegroundService`):
 * - Для прямых MP4/MKV: докачка через HTTP `Range` поверх единого OkHttpClient.
 * - Для HLS (`.m3u8`) и раздельных аудио/субтитров: скачивание сегментов с возобновлением
 *   и быстрый ремукс без перекодирования (`-c copy`) через `ffmpeg-kit` в `.mkv`.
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
                    DownloadStatus.MUXING -> "Ремукс в MKV (-c copy)…"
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

            if (isHls) {
                outputFile = File(downloadsRoot, "$safeBase.mkv")
                downloadHlsAndMux(
                    streamUrl = streamUrl,
                    headers = headers,
                    workDir = workDir,
                    outputFile = outputFile,
                    subtitleUrl = subtitleUrl,
                    audioUrl = audioUrl,
                    onProgress = { frac, bytes ->
                        totalBytes = bytes
                        updateDb(DownloadStatus.DOWNLOADING, frac * 0.90f, bytes = bytes)
                    },
                    onMuxStart = {
                        updateDb(DownloadStatus.MUXING, 0.92f, bytes = totalBytes)
                    },
                )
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
                if (!subtitleUrl.isNullOrBlank() || !audioUrl.isNullOrBlank()) {
                    outputFile = File(downloadsRoot, "$safeBase.mkv")
                    updateDb(DownloadStatus.MUXING, 0.94f, bytes = rawVideoFile.length())
                    val subFile = subtitleUrl?.let { url ->
                        File(workDir, "sub.ass").also { downloadDirectWithResume(url, headers, it) { _, _ -> } }
                    }
                    val audFile = audioUrl?.let { url ->
                        File(workDir, "audio.m4a").also { downloadDirectWithResume(url, headers, it) { _, _ -> } }
                    }
                    remuxWithFfmpeg(
                        inputArgs = buildList {
                            add("-i"); add(rawVideoFile.absolutePath)
                            if (audFile != null) { add("-i"); add(audFile.absolutePath) }
                            if (subFile != null) { add("-i"); add(subFile.absolutePath) }
                        },
                        outputFile = outputFile,
                    )
                } else {
                    outputFile = File(downloadsRoot, "$safeBase.$ext")
                    if (outputFile.exists()) outputFile.delete()
                    if (!rawVideoFile.renameTo(outputFile)) {
                        rawVideoFile.copyTo(outputFile, overwrite = true)
                    }
                }
            }

            totalBytes = outputFile.length()
            workDir.deleteRecursively()
            updateDb(
                status = DownloadStatus.COMPLETED,
                progress = 1.0f,
                localPath = outputFile.absolutePath,
                bytes = totalBytes,
            )
            Result.success()
        } catch (ce: CancellationException) {
            updateDb(DownloadStatus.PAUSED, downloadDao.getEntry(animeId, episodeNumber, voiceover)?.progress ?: 0f)
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Download failed for $animeId ep $episodeNumber", t)
            updateDb(DownloadStatus.FAILED, 0f)
            Result.failure()
        }
    }

    private suspend fun downloadHlsAndMux(
        streamUrl: String,
        headers: Map<String, String>,
        workDir: File,
        outputFile: File,
        subtitleUrl: String?,
        audioUrl: String?,
        onProgress: suspend (fraction: Float, totalBytes: Long) -> Unit,
        onMuxStart: suspend () -> Unit,
    ) {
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

        // Если поток шифрован AES-128, отдаём напрямую FFmpeg с заголовками; иначе скачиваем сегменты через наш OkHttpClient (с DoH/прокси + resume!).
        if (mediaPlaylist.hasEncryptionKey) {
            onMuxStart()
            val headerBlock = buildString {
                headers.forEach { (k, v) -> append("$k: $v\r\n") }
            }
            val args = buildList {
                if (headerBlock.isNotBlank()) {
                    add("-headers"); add(headerBlock)
                }
                add("-i"); add(playlistUrl)
            }
            remuxWithFfmpeg(args, outputFile)
            return
        }

        val segmentsDir = File(workDir, "seg").apply { mkdirs() }
        val localFiles = mutableListOf<File>()
        var downloadedBytes = 0L

        mediaPlaylist.initSegmentUrl?.let { initUrl ->
            val initFile = File(segmentsDir, "init.mp4")
            if (!initFile.exists() || initFile.length() == 0L) {
                downloadDirectWithResume(initUrl, headers, initFile) { _, _ -> }
            }
            downloadedBytes += initFile.length()
            localFiles += initFile
        }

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

        val subFile = subtitleUrl?.takeIf { it.isNotBlank() }?.let { url ->
            File(workDir, "sub.ass").also { downloadDirectWithResume(url, headers, it) { _, _ -> } }
        }
        val audFile = audioUrl?.takeIf { it.isNotBlank() }?.let { url ->
            File(workDir, "audio.m4a").also { downloadDirectWithResume(url, headers, it) { _, _ -> } }
        }

        onMuxStart()
        val concatListFile = File(workDir, "concat.txt")
        concatListFile.writeText(
            localFiles.joinToString("\n") { f ->
                val escaped = f.absolutePath.replace("'", "'\\''")
                "file '$escaped'"
            },
        )

        val inputArgs = buildList {
            add("-f"); add("concat")
            add("-safe"); add("0")
            add("-i"); add(concatListFile.absolutePath)
            if (audFile != null) { add("-i"); add(audFile.absolutePath) }
            if (subFile != null) { add("-i"); add(subFile.absolutePath) }
        }
        remuxWithFfmpeg(inputArgs, outputFile)
    }

    private fun remuxWithFfmpeg(
        inputArgs: List<String>,
        outputFile: File,
    ) {
        if (outputFile.exists()) outputFile.delete()
        val args = buildList {
            add("-y")
            addAll(inputArgs)
            add("-c"); add("copy")
            add(outputFile.absolutePath)
        }.toTypedArray()

        val session = FFmpegKit.executeWithArguments(args)
        if (!ReturnCode.isSuccess(session.returnCode) || !outputFile.exists() || outputFile.length() == 0L) {
            throw IllegalStateException("FFmpeg remux error (${session.returnCode}): ${session.failStackTrace ?: session.output?.takeLast(300)}")
        }
    }

    private fun fetchText(url: String, headers: Map<String, String>): String {
        val builder = Request.Builder().url(url).get()
        applyHeaders(builder, headers)
        okHttpClient.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} для $url")
            return resp.body.string()
        }
    }

    private suspend fun downloadDirectWithResume(
        url: String,
        headers: Map<String, String>,
        targetFile: File,
        onProgress: suspend (fraction: Float, totalBytes: Long) -> Unit,
    ) {
        val existingBytes = if (targetFile.exists()) targetFile.length() else 0L
        val builder = Request.Builder().url(url).get()
        applyHeaders(builder, headers)
        if (existingBytes > 0L) {
            builder.header("Range", "bytes=$existingBytes-")
        }

        okHttpClient.newCall(builder.build()).execute().use { resp ->
            if (resp.code == 416) {
                // Файл уже полностью скачан
                onProgress(1f, existingBytes)
                return
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} при скачивании $url")
            }
            val isPartial = resp.code == 206 && existingBytes > 0L
            val contentLength = resp.body.contentLength()
            val expectedTotal = if (contentLength > 0L) {
                if (isPartial) existingBytes + contentLength else contentLength
            } else {
                -1L
            }

            var written = if (isPartial) existingBytes else 0L
            FileOutputStream(targetFile, isPartial).use { out ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                val input = resp.body.byteStream()
                while (true) {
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
            onProgress(1f, written)
        }
    }

    private fun applyHeaders(builder: Request.Builder, headers: Map<String, String>) {
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            builder.header("User-Agent", "AniNya-Android/0.1")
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
