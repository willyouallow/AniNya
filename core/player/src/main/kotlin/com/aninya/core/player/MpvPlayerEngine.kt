package com.aninya.core.player

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import android.content.Context
import android.util.Log
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.MediaTrack as StreamMediaTrack
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ProxyType
import com.aninya.core.model.VideoStream
import `is`.xyz.mpv.BaseMPVView
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.URLEncoder

// A subset of MediaCodec implementations accept tiny AVC streams, then never deliver frames.
// Prefer software for low resolutions and defer the choice for an adaptive playlist.
internal fun hardwareDecodeAllowed(surfaceReady: Boolean, height: Int): Boolean =
    surfaceReady && height >= 240

internal fun VideoStream.declaredHeight(): Int =
    (offlineQuality ?: quality).trim().lowercase().removeSuffix("p").substringAfterLast('x').toIntOrNull() ?: 0

/**
 * Реализация PlayerEngine поверх нативного libmpv (io.github.secozzi:mpv-android-lib).
 * Поддерживает аппаратное декодирование (hwdec=auto-safe), GPU-рендер, выбор аудио/ASS-субтитров,
 * live-переключение GLSL-шейдеров Anime4K v4 и авто-фоллбэк при ошибках шейдеров.
 */
class MpvPlayerEngine(
    context: Context,
) : PlayerEngine {

    private val appContext = context.applicationContext
    private val shaderManager = Anime4kShaderManager(appContext)
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val events = Dispatchers.IO.limitedParallelism(1)

    @Volatile
    private var generation = 0L

    // The JNI event thread must return to mpv_wait_event before any synchronous player calls.
    // Keep callbacks ordered and discard queued events for a replaced file.
    private fun onPlayerEvent(action: () -> Unit) {
        val expected = generation
        bgScope.launch(events) {
            synchronized(this@MpvPlayerEngine) {
                if (!released && expected == generation) action()
            }
        }
    }

    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()

    @Volatile
    private var pendingSeekSec: Double? = null

    @Volatile
    private var pendingPreset: Anime4kPreset = Anime4kPreset.OFF

    @Volatile
    private var pendingAudioTracks: List<StreamMediaTrack> = emptyList()

    @Volatile
    private var pendingSubtitleTracks: List<StreamMediaTrack> = emptyList()

    @Volatile
    private var userRequestedPause: Boolean = false

    @Volatile
    private var currentFileLoaded: Boolean = false

    @Volatile
    private var replacingFile: Boolean = false

    private var checkDecoderAfterStart = false

    @Volatile
    private var lastHttpError: String? = null

    @Volatile
    private var attachedView: BaseMPVView? = null

    @Volatile
    private var released = false

    val mpv: MPV = MPV(
        context = appContext,
        preInit = { instance ->
            // Стартуем с vo=null, чтобы BaseMPVView.surfaceCreated безопасно переключил на vo=gpu
            // только после создания реального Surface.
            instance.setOptionString("vo", "null")
            instance.setOptionString("gpu-context", "android")
            instance.setOptionString("opengl-es", "yes")
            instance.setOptionString("hwdec", "no")
            instance.setOptionString("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1")
            instance.setOptionString("ao", "audiotrack,opensles")
            instance.setOptionString("cache", "yes")
            instance.setOptionString("demuxer-max-bytes", "67108864")
            instance.setOptionString("demuxer-max-back-bytes", "33554432")
            // Разрешаем локальные ключи .bin/.key в офлайн HLS-плейлистах (AES-128).
            instance.setOptionString("demuxer-lavf-o", "allowed_extensions=ALL")
            instance.setOptionString("save-position-on-quit", "no")
            instance.setOptionString("keep-open", "yes")
            instance.setOptionString("sub-auto", "fuzzy")
            instance.setOptionString("embeddedfonts", "yes")
            instance.setOptionString("sub-ass-override", "no")
            instance.setOptionString("ytdl", "no")
        },
    )

    private val logObserver = object : MPV.LogObserver {
        override fun logMessage(prefix: String, level: Int, text: String) {
            if (released) return
            if (level <= MPV.mpvLogLevel.MPV_LOG_LEVEL_ERROR) {
                val lowerPrefix = prefix.lowercase()
                val lowerText = text.lowercase()
                // Native diagnostics may include signed URLs, proxy credentials and local filenames.
                if (lowerPrefix in STREAM_ERROR_PREFIXES) {
                    httpFailureCode(text)?.let { lastHttpError = it }
                }
                val activePreset = _state.value.anime4kPreset
                val isShaderCompileFailure = activePreset != Anime4kPreset.OFF && (
                    lowerText.contains("shader") ||
                        lowerText.contains("glsl") ||
                        lowerText.contains("compile failed") ||
                        lowerText.contains("user shader")
                    )
                if (isShaderCompileFailure) {
                    Log.e(TAG, "GPU shader failure detected for $activePreset, reverting Anime4K to OFF")
                    pendingPreset = Anime4kPreset.OFF
                    _state.update {
                        it.copy(
                            anime4kPreset = Anime4kPreset.OFF,
                            shaderFallbackMessage = appText(TextRes.string.aninya_gpu_does_not_support_anime4k_was_disabled, activePreset.displayName),
                        )
                    }
                    // Не вызываем mpv.command синхронно внутри logObserver (защита от deadlock с nativeDestroy).
                    onPlayerEvent {
                        if (!released && mpv.isInitialized) {
                            runCatching { mpv.command("change-list", "glsl-shaders", "clr", "") }
                        }
                    }
                }
            }
        }
    }

    private val observer = object : MPV.EventObserver {
        override fun eventProperty(property: String) = Unit

        override fun eventProperty(property: String, value: Long) = onPlayerEvent {
            when (property) {
                "track-list/count" -> if (currentFileLoaded) refreshTracks()
                "dwidth" -> _state.update { it.copy(videoWidth = value.toInt().coerceAtLeast(0)) }
                "dheight" -> _state.update { it.copy(videoHeight = value.toInt().coerceAtLeast(0)) }
            }
        }

        override fun eventProperty(property: String, value: Boolean) = onPlayerEvent {
            when (property) {
                "pause" -> _state.update { it.copy(isPlaying = !value) }
                "paused-for-cache" -> _state.update { it.copy(isBuffering = value) }
                "eof-reached" -> if (currentFileLoaded) _state.update { it.copy(isEnded = value, isPlaying = if (value) false else it.isPlaying) }
            }
        }

        override fun eventProperty(property: String, value: String) = onPlayerEvent {
            when (property) {
                "aid", "sid" -> if (currentFileLoaded) refreshTracks()
            }
        }

        override fun eventProperty(property: String, value: Double) = onPlayerEvent {
            when (property) {
                "time-pos" -> _state.update { it.copy(positionMs = (value * 1000.0).toLong().coerceAtLeast(0L)) }
                "duration" -> _state.update { it.copy(durationMs = (value * 1000.0).toLong().coerceAtLeast(0L)) }
                "speed" -> _state.update { it.copy(playbackSpeed = value.toFloat()) }
                "sub-scale" -> _state.update { it.copy(subtitleScale = value.toFloat()) }
                "sub-delay" -> _state.update { it.copy(subtitleDelaySec = value) }
            }
        }

        override fun eventProperty(property: String, value: MPVNode) = Unit

        override fun event(eventId: Int, data: MPVNode) = onPlayerEvent {
            when (eventId) {
                MPV.mpvEvent.MPV_EVENT_START_FILE -> {
                    replacingFile = false
                    currentFileLoaded = false
                    lastHttpError = null
                    _state.update { it.copy(isBuffering = true, isEnded = false, error = null) }
                }
                MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> {
                    if (replacingFile) return@onPlayerEvent
                    currentFileLoaded = true
                    val seekTarget = pendingSeekSec
                    pendingSeekSec = null
                    if (seekTarget != null && seekTarget > 1.0) {
                        runCatching { mpv.setPropertyDouble("time-pos", seekTarget) }
                    }
                    // Подключаем внешние аудиодорожки и субтитры только после FILE_LOADED,
                    // иначе libmpv отбрасывает их во время инициализации потока.
                    val audioToAdd = pendingAudioTracks
                    val subsToAdd = pendingSubtitleTracks
                    pendingAudioTracks = emptyList()
                    pendingSubtitleTracks = emptyList()
                    // mpv's "auto" only attaches the track. A video-only rendition needs a selection.
                    val needsAudio = audioToAdd.isNotEmpty() && (mpv.getPropertyInt("aid") ?: 0) <= 0
                    audioToAdd.forEachIndexed { index, track ->
                        val mode = if (index == 0 && needsAudio) "select" else "auto"
                        runCatching { mpv.command("audio-add", track.url, mode, track.label) }
                    }
                    subsToAdd.forEach { track ->
                        runCatching { mpv.command("sub-add", track.url, "auto", track.label) }
                    }

                    val shouldPause = userRequestedPause
                    runCatching { mpv.setPropertyBoolean("pause", shouldPause) }
                    applyAnime4kShadersAsync(pendingPreset)
                    refreshTracks()
                    refreshVideoDimensions()
                    _state.update {
                        it.copy(
                            isReady = true,
                            isBuffering = false,
                            isPlaying = !shouldPause,
                            error = null,
                        )
                    }
                }
                MPV.mpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                    _state.update { it.copy(isBuffering = false) }
                    refreshVideoDimensions()
                    if (currentFileLoaded && checkDecoderAfterStart) {
                        checkDecoderAfterStart = false
                        val height = _state.value.videoHeight
                        if (hardwareDecodeAllowed(attachedView?.holder?.surface?.isValid == true, height)) {
                            runCatching { mpv.setPropertyString("hwdec", "auto-safe") }
                        }
                    }
                }
                MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                    Log.d(TAG, "MPV_EVENT_END_FILE loaded=$currentFileLoaded replacing=$replacingFile")
                    if (!currentFileLoaded && !replacingFile && !released) {
                        val reason = lastHttpError
                            ?: appText(TextRes.string.aninya_could_not_play_the_stream_check_the)
                        _state.update {
                            it.copy(
                                isReady = false,
                                isBuffering = false,
                                isPlaying = false,
                                error = reason,
                            )
                        }
                    }
                }
            }
        }
    }

    init {
        // Конструктор mpv-android-lib ставит idle=once после preInit — возвращаем idle=yes,
        // чтобы движок не завершал event loop при ошибке загрузки или стопе.
        runCatching { mpv.setPropertyString("idle", "yes") }
        mpv.addObserver(observer)
        mpv.addLogObserver(logObserver)
        mpv.observeProperty("time-pos", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("duration", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("pause", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("paused-for-cache", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("eof-reached", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("speed", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("track-list/count", MPV.mpvFormat.MPV_FORMAT_INT64)
        mpv.observeProperty("aid", MPV.mpvFormat.MPV_FORMAT_STRING)
        mpv.observeProperty("sid", MPV.mpvFormat.MPV_FORMAT_STRING)
        mpv.observeProperty("dwidth", MPV.mpvFormat.MPV_FORMAT_INT64)
        mpv.observeProperty("dheight", MPV.mpvFormat.MPV_FORMAT_INT64)
        mpv.observeProperty("sub-scale", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("sub-delay", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        // Фоновая распаковка GLSL-шейдеров, чтобы не блокировать Main Thread при выборе пресета.
        bgScope.launch { shaderManager.ensureExtracted() }
    }

    fun attachToView(view: BaseMPVView) {
        if (released) return
        attachedView = view
        view.mpv = mpv
    }

    fun detachFromView(view: BaseMPVView) {
        if (attachedView === view) {
            attachedView = null
        }
        runCatching { view.mpv = null }
    }

    fun setProxyConfig(proxy: ProxyConfig?) {
        if (released || !mpv.isInitialized) return
        runCatching {
            val proxyUrl = if (proxy != null && proxy.isActive && proxy.type == ProxyType.HTTP) {
                val auth = if (proxy.username.isNotBlank()) {
                    val u = URLEncoder.encode(proxy.username, "UTF-8")
                    val p = URLEncoder.encode(proxy.password, "UTF-8")
                    "$u:$p@"
                } else {
                    ""
                }
                "http://$auth${proxy.host.trim()}:${proxy.port}"
            } else {
                ""
            }
            mpv.setOptionString("http-proxy", proxyUrl)
        }.onFailure { err ->
            Log.w(TAG, "Failed to apply http-proxy to libmpv: ${err.javaClass.simpleName}")
        }
    }

    fun setAudioDucking(ducked: Boolean) {
        if (released || !mpv.isInitialized) return
        runCatching { mpv.setPropertyDouble("volume", if (ducked) 25.0 else 100.0) }
    }

    @Synchronized
    override fun loadStream(stream: VideoStream, startPositionMs: Long) {
        if (released || !mpv.isInitialized) return
        generation++
        replacingFile = true
        currentFileLoaded = false
        userRequestedPause = false
        lastHttpError = null
        _state.update { it.copy(isBuffering = true, isEnded = false, error = null, isReady = false,
            isPlaying = false, positionMs = 0L, durationMs = 0L, videoWidth = 0, videoHeight = 0,
            audioTracks = emptyList(), subtitleTracks = emptyList(), selectedAudioId = null, selectedSubtitleId = null) }
        pendingSeekSec = if (startPositionMs > 1_000L) startPositionMs / 1000.0 else null
        pendingAudioTracks = stream.audioTrackUrls
        pendingSubtitleTracks = stream.subtitleTrackUrls

        runCatching {
            val headers = stream.headers.filter { (name, value) -> validStreamHeader(name, value) }
            // Ищем User-Agent регистронезависимо (Headers.toMultimap в Aniyomi возвращает "user-agent").
            val userAgent = headers.entries
                .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                ?.value
                ?.takeIf { it.isNotBlank() }
                ?: "AniNya-Android/0.4"
            mpv.setOptionString("user-agent", userAgent)

            // Всегда сбрасываем прошлые заголовки, чтобы Referer/Cookie не утекали между потоками,
            // и добавляем элементы по одному через change-list (защита от запятых в Accept/Cookie).
            val extraHeaders = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
            val cleared = runCatching {
                mpv.command("change-list", "http-header-fields", "clr", "")
                extraHeaders.forEach { (k, v) ->
                    mpv.command("change-list", "http-header-fields", "append", "$k: $v")
                }
            }.isSuccess
            if (!cleared) {
                mpv.setOptionString("http-header-fields", "")
            }

            val surfaceReady = attachedView?.holder?.surface?.isValid == true
            val height = stream.declaredHeight()
            val hardware = hardwareDecodeAllowed(surfaceReady, height)
            checkDecoderAfterStart = !hardware && (height == 0 || !surfaceReady)
            // Set the option on the next file. A global hwdec change here would also
            // reconfigure the previous decoder when switching from a small file to HD.
            val decoder = if (hardware) "auto-safe" else "no"
            mpv.command("loadfile", stream.url, "replace", "-1", "hwdec=$decoder")
        }.onFailure { err ->
            replacingFile = false
            Log.e(TAG, "Failed to load stream: ${err.javaClass.simpleName}")
            _state.update { it.copy(isBuffering = false, error = appText(TextRes.string.aninya_could_not_load_stream)) }
        }
    }

    override fun setPaused(paused: Boolean) {
        userRequestedPause = paused
        if (released || !mpv.isInitialized) return
        runCatching { mpv.setPropertyBoolean("pause", paused) }
    }

    override fun togglePlayPause() {
        setPaused(state.value.isPlaying)
    }

    override fun seekTo(positionMs: Long) {
        if (released || !mpv.isInitialized) return
        val clamped = positionMs.coerceAtLeast(0L)
        runCatching { mpv.setPropertyDouble("time-pos", clamped / 1000.0) }
        _state.update { it.copy(positionMs = clamped) }
    }

    override fun seekBy(deltaMs: Long) {
        val target = (state.value.positionMs + deltaMs)
            .coerceIn(0L, state.value.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
        seekTo(target)
    }

    override fun setSpeed(speed: Float) {
        if (released || !mpv.isInitialized) return
        val clamped = speed.coerceIn(0.25f, 3.0f)
        runCatching { mpv.setPropertyDouble("speed", clamped.toDouble()) }
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    override fun selectAudioTrack(trackId: Int) {
        if (released || !mpv.isInitialized) return
        runCatching {
            mpv.setPropertyString("aid", trackId.toString())
            refreshTracks()
        }
    }

    override fun selectSubtitleTrack(trackId: Int?) {
        if (released || !mpv.isInitialized) return
        runCatching {
            mpv.setPropertyString("sid", trackId?.toString() ?: "no")
            refreshTracks()
        }
    }

    override fun addExternalAudio(filePath: String, title: String?) {
        if (released || !mpv.isInitialized || filePath.isBlank()) return
        runCatching {
            val label = title?.takeIf { it.isNotBlank() } ?: appText(TextRes.string.aninya_external_audio)
            mpv.command("audio-add", filePath, "select", label)
            refreshTracks()
        }.onFailure { err ->
            Log.w(TAG, "Failed to add external audio: ${err.javaClass.simpleName}")
        }
    }

    override fun addExternalSubtitle(filePath: String, title: String?) {
        if (released || !mpv.isInitialized || filePath.isBlank()) return
        runCatching {
            val label = title?.takeIf { it.isNotBlank() } ?: appText(TextRes.string.aninya_external)
            mpv.command("sub-add", filePath, "select", label)
            refreshTracks()
        }.onFailure { err ->
            Log.w(TAG, "Failed to add external subtitle: ${err.javaClass.simpleName}")
        }
    }

    override fun setSubtitleScale(scale: Float) {
        if (released || !mpv.isInitialized) return
        val clamped = scale.coerceIn(0.5f, 2.0f)
        runCatching { mpv.setPropertyDouble("sub-scale", clamped.toDouble()) }
        _state.update { it.copy(subtitleScale = clamped) }
    }

    override fun setSubtitleDelay(delaySec: Double) {
        if (released || !mpv.isInitialized) return
        val clamped = delaySec.coerceIn(-10.0, 10.0)
        runCatching { mpv.setPropertyDouble("sub-delay", clamped) }
        _state.update { it.copy(subtitleDelaySec = clamped) }
    }

    override fun setAspectMode(mode: VideoAspectMode) {
        _state.update { it.copy(aspectMode = mode) }
        if (released || !mpv.isInitialized) return
        runCatching {
            when (mode) {
                VideoAspectMode.FIT -> {
                    mpv.setPropertyDouble("panscan", 0.0)
                    mpv.setPropertyString("keepaspect", "yes")
                    mpv.setPropertyString("video-aspect-override", "-1")
                }
                VideoAspectMode.FILL -> {
                    mpv.setPropertyDouble("panscan", 1.0)
                    mpv.setPropertyString("keepaspect", "yes")
                    mpv.setPropertyString("video-aspect-override", "-1")
                }
                VideoAspectMode.STRETCH -> {
                    mpv.setPropertyDouble("panscan", 0.0)
                    mpv.setPropertyString("keepaspect", "no")
                    mpv.setPropertyString("video-aspect-override", "-1")
                }
                VideoAspectMode.WIDE_16_9 -> {
                    mpv.setPropertyDouble("panscan", 0.0)
                    mpv.setPropertyString("keepaspect", "yes")
                    mpv.setPropertyString("video-aspect-override", "16:9")
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to switch aspect mode $mode", err)
        }
    }

    override fun captureScreenshot(outputFile: java.io.File, includeSubtitles: Boolean): Boolean {
        if (released || !mpv.isInitialized) return false
        return runCatching {
            outputFile.parentFile?.mkdirs()
            val flags = if (includeSubtitles) "subtitles" else "video"
            mpv.command("screenshot-to-file", outputFile.absolutePath, flags)
            outputFile.exists() && outputFile.length() > 0L
        }.getOrElse { err ->
            Log.w(TAG, "Failed to capture libmpv screenshot", err)
            false
        }
    }

    override fun setAnime4kPreset(preset: Anime4kPreset) {
        pendingPreset = preset
        _state.update { it.copy(anime4kPreset = preset, shaderFallbackMessage = null) }
        if (released || !mpv.isInitialized) return
        applyAnime4kShadersAsync(preset)
    }

    override fun clearShaderFallbackMessage() {
        _state.update { it.copy(shaderFallbackMessage = null) }
    }

    override fun refreshTracks() {
        if (released || !mpv.isInitialized) return
        runCatching {
            val count = mpv.getPropertyInt("track-list/count") ?: 0
            val audio = mutableListOf<MediaTrack>()
            val subs = mutableListOf<MediaTrack>()
            var selectedAid: Int? = null
            var selectedSid: Int? = null

            for (i in 0 until count) {
                val typeRaw = mpv.getPropertyString("track-list/$i/type") ?: continue
                val id = mpv.getPropertyInt("track-list/$i/id") ?: continue
                val title = mpv.getPropertyString("track-list/$i/title")
                val lang = mpv.getPropertyString("track-list/$i/lang")
                val selected = mpv.getPropertyBoolean("track-list/$i/selected") == true
                val external = mpv.getPropertyBoolean("track-list/$i/external") == true

                when (typeRaw) {
                    "audio" -> {
                        if (selected) selectedAid = id
                        audio += MediaTrack(id, TrackType.AUDIO, title, lang, selected, external)
                    }
                    "sub" -> {
                        if (selected) selectedSid = id
                        subs += MediaTrack(id, TrackType.SUBTITLE, title, lang, selected, external)
                    }
                }
            }

            _state.update {
                it.copy(
                    audioTracks = audio,
                    subtitleTracks = subs,
                    selectedAudioId = selectedAid,
                    selectedSubtitleId = selectedSid,
                )
            }
        }
    }

    @Synchronized
    override fun release() {
        if (released) return
        released = true
        bgScope.cancel()
        runCatching {
            attachedView?.mpv = null
            attachedView = null
        }
        runCatching {
            if (mpv.isInitialized) {
                mpv.setPropertyString("vo", "null")
                mpv.setPropertyString("force-window", "no")
                runCatching { mpv.detachSurface() }
            }
        }
        runCatching {
            mpv.removeLogObserver(logObserver)
            mpv.removeObserver(observer)
            mpv.close()
        }
    }

    private fun applyAnime4kShadersAsync(preset: Anime4kPreset) {
        onPlayerEvent {
            if (!mpv.isInitialized) return@onPlayerEvent
            runCatching {
                if (preset == Anime4kPreset.OFF) {
                    mpv.command("change-list", "glsl-shaders", "clr", "")
                } else {
                    val chain = shaderManager.shaderChainArgument(preset)
                    if (!released && mpv.isInitialized && chain.isNotBlank()) {
                        mpv.command("change-list", "glsl-shaders", "set", chain)
                    }
                }
            }.onFailure { err ->
                Log.e(TAG, "Failed to apply Anime4K preset $preset", err)
                pendingPreset = Anime4kPreset.OFF
                _state.update {
                    it.copy(
                        anime4kPreset = Anime4kPreset.OFF,
                        shaderFallbackMessage = appText(TextRes.string.aninya_could_not_enable_anime4k_shaders_disabled),
                    )
                }
            }
        }
    }

    private fun refreshVideoDimensions() {
        runCatching {
            val w = mpv.getPropertyInt("dwidth") ?: 0
            val h = mpv.getPropertyInt("dheight") ?: 0
            if (w > 0 && h > 0) {
                _state.update { it.copy(videoWidth = w, videoHeight = h) }
            }
        }
    }

    companion object {
        private const val TAG = "AniNyaMpv"
        private val STREAM_ERROR_PREFIXES = setOf("ffmpeg", "stream", "lavf", "demuxer", "http", "tls", "file", "cplayer")
    }
}
