package com.aninya.data.download

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.StatFs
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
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
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/**
 * Внутренний реестр активных загрузок для мгновенной отмены/паузы конкретной серии
 * без срыва остальных задач в общей WorkManager-очереди (lane).
 */
internal object DownloadCancelRegistry {
    private val activeJobs = ConcurrentHashMap<String, Job>()

    fun key(animeId: String, episodeNumber: Int, voiceover: String): String =
        "$animeId:$episodeNumber:${voiceover.lowercase(Locale.ROOT)}"

    fun register(key: String, job: Job) {
        activeJobs[key] = job
    }

    fun unregister(key: String, job: Job) {
        activeJobs.remove(key, job)
    }

    fun cancel(key: String) {
        activeJobs.remove(key)?.cancel()
    }
}

private class TransientHttpException(
    val code: Int,
    message: String,
) : IOException(message)

private class PermanentDownloadException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

private class DownloadDeletedOrPausedException : CancellationException("Загрузка удалена или поставлена на паузу пользователем")

/**
 * Фоновый воркер офлайн-загрузки серий (`WorkManager` + `ForegroundService`, 100% 16 KB page-size safe):
 * - Preflight-проверка свободного места (`StatFs` ≥ 250 МБ).
 * - Троттлинг обновлений Room (не чаще 500 мс или при дельте ≥ 2%).
 * - Защита от «воскрешения» удалённой пользователем загрузки в `catch`/`finally`.
 * - Автоповтор (`Result.retry()`) до 3 попыток при транзиентных сетевых сбоях (`IOException`, HTTP 429/5xx).
 * - Полная поддержка HLS: `#EXT-X-MEDIA:TYPE=AUDIO`, `#EXT-X-BYTERANGE`, множественные `#EXT-X-MAP`,
 *   inline `data:` URI ключи AES-128 и сниффинг `#EXTM3U` независимо от расширения URL.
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
        DOWNLOAD_SEMAPHORE.acquire()
        try {
            doWorkInternal()
        } finally {
            DOWNLOAD_SEMAPHORE.release()
        }
    }

    private suspend fun doWorkInternal(): Result = withContext(Dispatchers.IO) {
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
        val preferredQuality = inputData.getInt(KEY_PREFERRED_QUALITY, 0).takeIf { it > 0 }

        // Если пользователь удалил или поставил на паузу запись, пока она ждала слот — завершаемся чисто.
        val initialEntry = runCatching { downloadDao.getEntry(animeId, episodeNumber, voiceover) }.getOrNull()
        if (
            initialEntry == null ||
            initialEntry.status == DownloadStatus.PAUSED ||
            initialEntry.status == DownloadStatus.COMPLETED
        ) {
            return@withContext Result.success()
        }

        val headers: Map<String, String> = runCatching {
            json.decodeFromString<Map<String, String>>(headersJson)
        }.getOrDefault(emptyMap())

        val notifId = ("dl:$animeId:$episodeNumber:$voiceover").hashCode()
        val notifTitle = "$animeTitle • Серия $episodeNumber"

        val downloadsRoot = File(applicationContext.filesDir, "downloads").apply { mkdirs() }
        val basePrefix = safeBasePrefix(animeId, episodeNumber, voiceover)
        val variantHash = shortHash("$quality|$streamUrl")
        val safeBase = "${basePrefix}_$variantHash"
        val workDir = File(downloadsRoot, ".tmp_$safeBase")

        // Preflight свободного места (требуем ≥ 250 МБ)
        val freeBytes = getAvailableBytes(downloadsRoot)
        if (freeBytes < MIN_FREE_STORAGE_BYTES) {
            Log.w(TAG, "Insufficient storage for $animeId ep $episodeNumber: ${freeBytes / (1024 * 1024)} MB free")
            withContext(NonCancellable) {
                val stillExists = runCatching { downloadDao.getEntry(animeId, episodeNumber, voiceover) }.getOrNull()
                if (stillExists != null && stillExists.status != DownloadStatus.COMPLETED) {
                    downloadDao.upsert(
                        stillExists.copy(
                            status = DownloadStatus.FAILED,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            return@withContext Result.failure()
        }

        // Очищаем чужие временные папки строго для той же серии/озвучки (без затрагивания соседних студий).
        downloadsRoot.listFiles()?.forEach { file ->
            if (file.name.startsWith(".tmp_") &&
                file.name != ".tmp_$safeBase" &&
                matchesPrefixSafely(file.name, basePrefix)
            ) {
                runCatching { file.deleteRecursively() }
            }
        }
        workDir.mkdirs()

        runCatching {
            setForeground(createForegroundInfo(notifId, notifTitle, "Подготовка ($voiceover)…", 0, indeterminate = true))
        }

        var totalBytes = 0L
        var lastProgressUpdate = 0L
        var lastDbWriteMs = 0L
        var lastDbProgress = -1f
        var lastDbStatus: DownloadStatus? = null

        suspend fun ensureStillActiveInDb(): DownloadEntryEntity {
            val existing = downloadDao.getEntry(animeId, episodeNumber, voiceover)
            if (existing == null || existing.status == DownloadStatus.PAUSED) {
                throw DownloadDeletedOrPausedException()
            }
            return existing
        }

        suspend fun updateDb(
            status: DownloadStatus,
            progress: Float,
            localPath: String? = null,
            bytes: Long = totalBytes,
            force: Boolean = false,
        ) {
            val clampedProgress = progress.coerceIn(0f, 1f)
            val now = System.currentTimeMillis()
            val statusChanged = status != lastDbStatus
            val shouldWriteDb = force ||
                statusChanged ||
                (now - lastDbWriteMs >= DB_THROTTLE_MS) ||
                (abs(clampedProgress - lastDbProgress) >= DB_PROGRESS_DELTA)

            if (!shouldWriteDb) return

            // Никогда не воскрешаем удалённую или поставленную на паузу загрузку.
            val currentRow = downloadDao.getEntry(animeId, episodeNumber, voiceover)
            if (currentRow == null) {
                throw DownloadDeletedOrPausedException()
            }
            if (currentRow.status == DownloadStatus.PAUSED && status != DownloadStatus.PAUSED) {
                throw DownloadDeletedOrPausedException()
            }

            lastDbWriteMs = now
            lastDbProgress = clampedProgress
            lastDbStatus = status

            downloadDao.upsert(
                DownloadEntryEntity(
                    animeId = animeId,
                    episodeNumber = episodeNumber,
                    providerId = providerId,
                    voiceover = voiceover,
                    quality = quality,
                    localFilePath = localPath ?: currentRow.localFilePath,
                    status = status,
                    progress = clampedProgress,
                    totalBytes = bytes,
                    updatedAt = now,
                ),
            )

            if (now - lastProgressUpdate > 700L || status == DownloadStatus.MUXING) {
                lastProgressUpdate = now
                val pct = (clampedProgress * 100f).toInt().coerceIn(0, 100)
                val sub = when (status) {
                    DownloadStatus.MUXING -> "Сборка офлайн-файла…"
                    else -> "Загрузка: $pct% ($voiceover • $quality)"
                }
                runCatching {
                    setForeground(createForegroundInfo(notifId, notifTitle, sub, pct, status == DownloadStatus.MUXING))
                }
            }
        }

        val cancelKey = DownloadCancelRegistry.key(animeId, episodeNumber, voiceover)

        try {
            coroutineScope {
                val downloadJob = launch {
                    ensureStillActiveInDb()
                    updateDb(DownloadStatus.DOWNLOADING, 0.01f, force = true)

                    val isHls = detectHlsStream(streamUrl, headers)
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
                            preferredQuality = preferredQuality,
                            onProgress = { frac, bytes ->
                                totalBytes = bytes
                                updateDb(DownloadStatus.DOWNLOADING, frac * 0.90f, bytes = bytes)
                            },
                            onAssemblyStart = {
                                updateDb(DownloadStatus.MUXING, 0.92f, bytes = totalBytes, force = true)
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
                        ensureStillActiveInDb()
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

                    ensureStillActiveInDb()
                    totalBytes = finalSizeBytes
                    workDir.deleteRecursively()
                    updateDb(
                        status = DownloadStatus.COMPLETED,
                        progress = 1.0f,
                        localPath = outputFile.absolutePath,
                        bytes = totalBytes,
                        force = true,
                    )
                }

                DownloadCancelRegistry.register(cancelKey, downloadJob)
                try {
                    downloadJob.join()
                    if (downloadJob.isCancelled) {
                        // Отменено через DownloadCancelRegistry (пауза или удаление пользователем)
                        val current = runCatching { downloadDao.getEntry(animeId, episodeNumber, voiceover) }.getOrNull()
                        if (current == null) {
                            runCatching { workDir.deleteRecursively() }
                        }
                        return@coroutineScope
                    }
                } finally {
                    DownloadCancelRegistry.unregister(cancelKey, downloadJob)
                }
            }
            Result.success()
        } catch (_: DownloadDeletedOrPausedException) {
            withContext(NonCancellable) {
                val current = runCatching { downloadDao.getEntry(animeId, episodeNumber, voiceover) }.getOrNull()
                if (current == null) {
                    runCatching { workDir.deleteRecursively() }
                }
            }
            // Возвращаем success(), чтобы следующие задачи в lane продолжили выполняться.
            Result.success()
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                val prev = runCatching { downloadDao.getEntry(animeId, episodeNumber, voiceover) }.getOrNull()
                if (prev == null) {
                    runCatching { workDir.deleteRecursively() }
                } else if (prev.status != DownloadStatus.COMPLETED && prev.status != DownloadStatus.PAUSED) {
                    downloadDao.upsert(
                        prev.copy(
                            status = DownloadStatus.PAUSED,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            throw ce
        } catch (t: Throwable) {
            val existingRow = withContext(NonCancellable) {
                runCatching { downloadDao.getEntry(animeId, episodeNumber, voiceover) }.getOrNull()
            }
            if (existingRow == null) {
                runCatching { workDir.deleteRecursively() }
                return@withContext Result.success()
            }
            if (existingRow.status == DownloadStatus.PAUSED || existingRow.status == DownloadStatus.COMPLETED) {
                return@withContext Result.success()
            }

            if (isTransientError(t) && runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Log.w(
                    TAG,
                    "Transient download error for $animeId ep $episodeNumber (attempt ${runAttemptCount + 1}/$MAX_RETRY_ATTEMPTS): ${t.message}",
                )
                withContext(NonCancellable) {
                    val fresh = runCatching { downloadDao.getEntry(animeId, episodeNumber, voiceover) }.getOrNull()
                    if (fresh != null && fresh.status != DownloadStatus.COMPLETED && fresh.status != DownloadStatus.PAUSED) {
                        downloadDao.upsert(
                            fresh.copy(
                                status = DownloadStatus.QUEUED,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                }
                return@withContext Result.retry()
            }

            Log.e(TAG, "Download failed permanently for $animeId ep $episodeNumber", t)
            withContext(NonCancellable) {
                val fresh = runCatching { downloadDao.getEntry(animeId, episodeNumber, voiceover) }.getOrNull()
                if (fresh != null && fresh.status != DownloadStatus.COMPLETED && fresh.status != DownloadStatus.PAUSED) {
                    downloadDao.upsert(
                        fresh.copy(
                            status = DownloadStatus.FAILED,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            Result.failure()
        }
    }

    private suspend fun detectHlsStream(url: String, headers: Map<String, String>): Boolean {
        if (HlsPlaylistParser.isHlsContent(url, contentType = null, bodyPrefix = null)) {
            return true
        }
        val cleanPath = url.substringBefore('#').substringBefore('?').lowercase(Locale.ROOT)
        if (
            cleanPath.endsWith(".mp4") ||
            cleanPath.endsWith(".mkv") ||
            cleanPath.endsWith(".webm") ||
            cleanPath.endsWith(".ts")
        ) {
            return false
        }
        // Сниффим первые байты и Content-Type для URL без расширения `.m3u8`.
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("Range", "bytes=0-511")
                .also { applyHeaders(it, headers) }
                .build()
            okHttpClient.newCall(req).awaitResponse().use { resp ->
                if (!resp.isSuccessful) return@use false
                val ct = resp.header("Content-Type")
                val buf = ByteArray(256)
                val read = resp.body.byteStream().read(buf)
                val prefix = if (read > 0) String(buf, 0, read, Charsets.UTF_8) else null
                HlsPlaylistParser.isHlsContent(url, ct, prefix)
            }
        }.getOrDefault(false)
    }

    private suspend fun downloadHlsOffline(
        streamUrl: String,
        headers: Map<String, String>,
        downloadsRoot: File,
        safeBase: String,
        workDir: File,
        subtitleUrl: String?,
        audioUrl: String?,
        preferredQuality: Int?,
        onProgress: suspend (fraction: Float, totalBytes: Long) -> Unit,
        onAssemblyStart: suspend () -> Unit,
    ): Pair<File, Long> {
        var playlistUrl = streamUrl
        var playlistText = fetchText(playlistUrl, headers)
        var selectedAudioTrack: HlsAudioTrack? = null
        var chosenBandwidth = 2_000_000L

        if (HlsPlaylistParser.isMasterPlaylist(playlistText)) {
            val variants = HlsPlaylistParser.parseMasterVariants(playlistText, playlistUrl)
            val audioTracks = HlsPlaylistParser.parseMasterAudioTracks(playlistText, playlistUrl)
            val chosen = selectMasterVariant(variants, preferredQuality)
                ?: throw PermanentDownloadException("HLS master-плейлист пуст")
            chosenBandwidth = chosen.bandwidth.takeIf { it > 0L } ?: chosenBandwidth
            selectedAudioTrack = HlsPlaylistParser.selectAudioTrackForVariant(chosen, audioTracks)
            playlistUrl = chosen.url
            playlistText = fetchText(playlistUrl, headers)
        }

        val mediaPlaylist = HlsPlaylistParser.parseMediaPlaylist(playlistText, playlistUrl)
        if (mediaPlaylist.segments.isEmpty()) {
            throw PermanentDownloadException("HLS-плейлист не содержит сегментов")
        }

        val hasSeparateAudioPlaylist = selectedAudioTrack != null
        val needsPlaylistBundle = mediaPlaylist.hasEncryptionKey ||
            mediaPlaylist.initSegments.isNotEmpty() ||
            hasSeparateAudioPlaylist

        if (needsPlaylistBundle) {
            // Автономный локальный HLS-пакет (fMP4, AES-128 или отдельная аудиодорожка #EXT-X-MEDIA:TYPE=AUDIO).
            val bundleDir = File(downloadsRoot, safeBase).apply { mkdirs() }
            var downloadedBytes = 0L

            val audioPlaylistPair: Pair<String, HlsMediaPlaylist>? = selectedAudioTrack?.let { track ->
                val audioText = fetchText(track.uri, headers)
                val parsedAudio = HlsPlaylistParser.parseMediaPlaylist(audioText, track.uri)
                if (parsedAudio.segments.isNotEmpty()) {
                    audioText to parsedAudio
                } else {
                    null
                }
            }

            val totalSegmentSteps = (mediaPlaylist.segments.size + (audioPlaylistPair?.second?.segments?.size ?: 0))
                .coerceAtLeast(1)
            var completedSegmentSteps = 0

            suspend fun downloadMediaBundle(
                rawPlaylistText: String,
                mediaBaseUrl: String,
                parsed: HlsMediaPlaylist,
                filePrefix: String,
                playlistFileName: String,
            ): File {
                val mapKeyToLocalName = linkedMapOf<String, String>()
                parsed.initSegments.forEachIndexed { idx, mapSeg ->
                    val initName = "${filePrefix}init_$idx.mp4"
                    val initFile = File(bundleDir, initName)
                    if (!initFile.exists() || initFile.length() == 0L) {
                        downloadSegmentOrMap(mapSeg.url, mapSeg.byteRange, headers, initFile)
                    }
                    downloadedBytes += initFile.length()
                    mapKeyToLocalName[mapSeg.key] = initName
                }

                val keyUrlToLocalName = linkedMapOf<String, String>()
                parsed.keyUrls.forEachIndexed { idx, keyUrl ->
                    val keyName = "${filePrefix}key_$idx.bin"
                    val keyFile = File(bundleDir, keyName)
                    if (!keyFile.exists() || keyFile.length() == 0L) {
                        downloadKeyFile(keyUrl, headers, keyFile)
                    }
                    downloadedBytes += keyFile.length()
                    keyUrlToLocalName[keyUrl] = keyName
                }

                val segmentExt = if (parsed.initSegments.isNotEmpty()) "m4s" else "ts"
                val segmentLocalNames = mutableListOf<String>()
                parsed.segments.forEachIndexed { index, segment ->
                    val segName = String.format(Locale.ROOT, "%sseg_%05d.%s", filePrefix, index, segmentExt)
                    val segFile = File(bundleDir, segName)
                    if (!segFile.exists() || segFile.length() == 0L) {
                        downloadSegmentOrMap(segment.url, segment.byteRange, headers, segFile)
                    }
                    downloadedBytes += segFile.length()
                    segmentLocalNames += segName
                    completedSegmentSteps++
                    onProgress(completedSegmentSteps.toFloat() / totalSegmentSteps.toFloat(), downloadedBytes)
                }

                val offlineM3u8 = HlsPlaylistParser.rewriteForOffline(
                    content = rawPlaylistText,
                    baseUrl = mediaBaseUrl,
                    initLocalName = mapKeyToLocalName.values.firstOrNull(),
                    keyUrlToLocalName = keyUrlToLocalName,
                    segmentLocalNames = segmentLocalNames,
                    mapKeyToLocalName = mapKeyToLocalName,
                )
                val tmpPl = File(bundleDir, "$playlistFileName.part")
                val finalPl = File(bundleDir, playlistFileName)
                tmpPl.writeText(offlineM3u8)
                atomicReplaceFile(tmpPl, finalPl)
                downloadedBytes += finalPl.length()
                return finalPl
            }

            val videoPlaylistName = if (audioPlaylistPair != null) "video.m3u8" else "playlist.m3u8"
            val videoPlaylistFile = downloadMediaBundle(
                rawPlaylistText = playlistText,
                mediaBaseUrl = playlistUrl,
                parsed = mediaPlaylist,
                filePrefix = "",
                playlistFileName = videoPlaylistName,
            )

            val finalEntryPlaylist: File = if (audioPlaylistPair != null && selectedAudioTrack != null) {
                downloadMediaBundle(
                    rawPlaylistText = audioPlaylistPair.first,
                    mediaBaseUrl = selectedAudioTrack.uri,
                    parsed = audioPlaylistPair.second,
                    filePrefix = "aud_",
                    playlistFileName = "audio.m3u8",
                )
                onAssemblyStart()
                val masterText = HlsPlaylistParser.buildOfflineMasterPlaylist(
                    videoPlaylistName = videoPlaylistName,
                    audioPlaylistName = "audio.m3u8",
                    audioName = selectedAudioTrack.name,
                    audioLanguage = selectedAudioTrack.language,
                    bandwidth = chosenBandwidth,
                )
                val tmpMaster = File(bundleDir, "playlist.m3u8.part")
                val masterFile = File(bundleDir, "playlist.m3u8")
                tmpMaster.writeText(masterText)
                atomicReplaceFile(tmpMaster, masterFile)
                downloadedBytes += masterFile.length()
                masterFile
            } else {
                onAssemblyStart()
                videoPlaylistFile
            }

            val sidecarBytes = downloadCompanionSidecars(
                targetDir = bundleDir,
                sidecarPrefix = "",
                headers = headers,
                subtitleUrl = subtitleUrl,
                audioUrl = if (audioPlaylistPair != null) null else audioUrl,
            )
            downloadedBytes += sidecarBytes
            return finalEntryPlaylist to downloadedBytes
        }

        // Стандартный нешифрованный MPEG-TS HLS (включая поддержку #EXT-X-BYTERANGE):
        // атомарно скачиваем сегменты и склеиваем в .ts.part -> .ts.
        val segmentsDir = File(workDir, "seg").apply { mkdirs() }
        val localFiles = mutableListOf<File>()
        var downloadedBytes = 0L

        val totalCount = mediaPlaylist.segments.size
        mediaPlaylist.segments.forEachIndexed { index, segment ->
            val segFile = File(segmentsDir, String.format(Locale.ROOT, "seg_%05d.ts", index))
            if (!segFile.exists() || segFile.length() == 0L) {
                downloadSegmentOrMap(segment.url, segment.byteRange, headers, segFile)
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

    private suspend fun downloadKeyFile(
        keyUrl: String,
        headers: Map<String, String>,
        targetFile: File,
    ) {
        if (keyUrl.startsWith("data:", ignoreCase = true)) {
            val decoded = HlsPlaylistParser.decodeDataUri(keyUrl)
                ?: throw PermanentDownloadException("Не удалось декодировать data: URI ключа HLS")
            val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
            partFile.writeBytes(decoded)
            atomicReplaceFile(partFile, targetFile)
            return
        }
        downloadDirectWithResume(keyUrl, headers, targetFile) { _, _ -> }
    }

    private suspend fun downloadSegmentOrMap(
        url: String,
        byteRange: HlsByteRange?,
        headers: Map<String, String>,
        targetFile: File,
    ) {
        if (byteRange == null) {
            downloadDirectWithResume(url, headers, targetFile) { _, _ -> }
            return
        }
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        val builder = Request.Builder().url(url).get()
        applyHeaders(builder, headers)
        builder.header("Range", byteRange.toHttpRangeHeader())

        okHttpClient.newCall(builder.build()).awaitResponse().use { resp ->
            checkHttpResponse(resp, url)
            var written = 0L
            FileOutputStream(partFile, false).use { out ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                val input = resp.body.byteStream()
                while (true) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    written += read
                }
                out.flush()
            }
            if (written <= 0L) {
                throw IOException("Сервер вернул пустой байт-диапазон для $url")
            }
        }
        atomicReplaceFile(partFile, targetFile)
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
            throw PermanentDownloadException("Не удалось собрать итоговый видеофайл ${outputFile.name}")
        }
    }

    private suspend fun fetchText(url: String, headers: Map<String, String>): String {
        val builder = Request.Builder().url(url).get()
        applyHeaders(builder, headers)
        okHttpClient.newCall(builder.build()).awaitResponse().use { resp ->
            checkHttpResponse(resp, url)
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
                partFile.delete()
                etagFile.delete()
                return@use true
            }
            checkHttpResponse(resp, url)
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

    private fun checkHttpResponse(resp: Response, url: String) {
        if (resp.isSuccessful) return
        val msg = "HTTP ${resp.code} при скачивании $url"
        if (resp.code == 408 || resp.code == 429 || resp.code >= 500) {
            throw TransientHttpException(resp.code, msg)
        }
        throw PermanentDownloadException(msg)
    }

    private fun isTransientError(t: Throwable): Boolean {
        if (t is PermanentDownloadException) return false
        if (t is TransientHttpException || t is IOException) return true
        val cause = t.cause
        return cause is IOException || cause is TransientHttpException
    }

    private fun getAvailableBytes(dir: File): Long = runCatching {
        val stat = StatFs(dir.absolutePath)
        stat.availableBytes
    }.getOrDefault(Long.MAX_VALUE)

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
            builder.header("User-Agent", "AniNya-Android/0.5")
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
        private const val MIN_FREE_STORAGE_BYTES = 250L * 1024L * 1024L
        private const val DB_THROTTLE_MS = 500L
        private const val DB_PROGRESS_DELTA = 0.02f
        private const val MAX_RETRY_ATTEMPTS = 3
        private val DOWNLOAD_SEMAPHORE = kotlinx.coroutines.sync.Semaphore(permits = 2)
        private val HASH_SUFFIX_REGEX = Regex("^_[0-9a-f]{8}(_hls)?(\\..+)?$")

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
        const val KEY_PREFERRED_QUALITY = "preferred_quality"

        internal fun safeBasePrefix(animeId: String, episodeNumber: Int, voiceover: String): String {
            val safeAnime = animeId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val safeVoice = voiceover.replace(Regex("[^a-zA-Z0-9а-яА-ЯёЁ_-]"), "_")
            return "${safeAnime}_ep${episodeNumber}_$safeVoice"
        }

        /**
         * Безопасно проверяет, принадлежит ли файл/папка [fileName] именно [basePrefix],
         * не затрагивая другие студии с общим префиксом (например, `Studio` не матчит `Studio_Band`).
         */
        internal fun matchesPrefixSafely(fileName: String, basePrefix: String): Boolean {
            val stripped = fileName.removePrefix(".tmp_")
            if (stripped == basePrefix) return true
            if (!stripped.startsWith(basePrefix)) return false
            val tail = stripped.substring(basePrefix.length)
            return tail.startsWith(".") || tail == "_hls" || tail.startsWith("_hls.") || HASH_SUFFIX_REGEX.matches(tail)
        }

        internal fun shortHash(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return buildString(8) {
                for (i in 0 until 4) {
                    append(String.format(Locale.ROOT, "%02x", digest[i].toInt() and 0xFF))
                }
            }
        }

        internal fun selectMasterVariant(variants: List<HlsVariant>, preferredQuality: Int?): HlsVariant? {
            if (variants.isEmpty()) return null
            if (preferredQuality == null || preferredQuality <= 0) return variants.first()
            val withHeight = variants.filter { it.resolutionHeight != null }
            if (withHeight.isEmpty()) return variants.first()
            return withHeight.firstOrNull { it.resolutionHeight == preferredQuality }
                ?: withHeight.filter { (it.resolutionHeight ?: 0) <= preferredQuality }
                    .maxByOrNull { it.resolutionHeight ?: 0 }
                ?: withHeight.minByOrNull { it.resolutionHeight ?: Int.MAX_VALUE }
        }
    }
}

