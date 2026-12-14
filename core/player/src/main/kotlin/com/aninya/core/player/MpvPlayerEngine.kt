package com.aninya.core.player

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

    @Volatile
    private var lastStreamErrorLog: String? = null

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
            instance.setOptionString("hwdec", "auto-safe")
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
                Log.w(TAG, "[$prefix] $text")
                val lowerPrefix = prefix.lowercase()
                val lowerText = text.lowercase()
                if (lowerPrefix in STREAM_ERROR_PREFIXES && text.isNotBlank()) {
                    lastStreamErrorLog = text.trim().take(160)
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
                            shaderFallbackMessage = "GPU не поддержал пресет ${activePreset.displayName} — Anime4K отключён",
                        )
                    }
                    // Не вызываем mpv.command синхронно внутри logObserver (защита от deadlock с nativeDestroy).
                    bgScope.launch {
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

        override fun eventProperty(property: String, value: Long) {
            when (property) {
                "track-list/count" -> refreshTracks()
                "dwidth" -> _state.update { it.copy(videoWidth = value.toInt().coerceAtLeast(0)) }
                "dheight" -> _state.update { it.copy(videoHeight = value.toInt().coerceAtLeast(0)) }
            }
        }

        override fun eventProperty(property: String, value: Boolean) {
            when (property) {
                "pause" -> _state.update { it.copy(isPlaying = !value) }
                "paused-for-cache" -> _state.update { it.copy(isBuffering = value) }
                "eof-reached" -> _state.update { it.copy(isEnded = value, isPlaying = if (value) false else it.isPlaying) }
            }
        }

        override fun eventProperty(property: String, value: String) {
            when (property) {
                "aid", "sid" -> refreshTracks()
            }
        }

        override fun eventProperty(property: String, value: Double) {
            when (property) {
                "time-pos" -> _state.update { it.copy(positionMs = (value * 1000.0).toLong().coerceAtLeast(0L)) }
                "duration" -> _state.update { it.copy(durationMs = (value * 1000.0).toLong().coerceAtLeast(0L)) }
                "speed" -> _state.update { it.copy(playbackSpeed = value.toFloat()) }
                "sub-scale" -> _state.update { it.copy(subtitleScale = value.toFloat()) }
                "sub-delay" -> _state.update { it.copy(subtitleDelaySec = value) }
            }
        }

        override fun eventProperty(property: String, value: MPVNode) = Unit

        override fun event(eventId: Int, data: MPVNode) {
            when (eventId) {
                MPV.mpvEvent.MPV_EVENT_START_FILE -> {
                    replacingFile = false
                    currentFileLoaded = false
                    lastStreamErrorLog = null
                    _state.update { it.copy(isBuffering = true, isEnded = false, error = null) }
                }
                MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> {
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
                    audioToAdd.forEach { track ->
                        runCatching { mpv.command("audio-add", track.url, "auto", track.label) }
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
                }
                MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                    Log.d(TAG, "MPV_EVENT_END_FILE loaded=$currentFileLoaded replacing=$replacingFile")
                    if (!currentFileLoaded && !replacingFile && !released) {
                        val reason = lastStreamErrorLog?.takeIf { it.isNotBlank() }
                            ?: "Не удалось воспроизвести поток (ошибка сети, 403/404 или неподдерживаемый формат)"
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
            Log.w(TAG, "Failed to apply http-proxy to libmpv", err)
        }
    }

    fun setAudioDucking(ducked: Boolean) {
        if (released || !mpv.isInitialized) return
        runCatching { mpv.setPropertyDouble("volume", if (ducked) 25.0 else 100.0) }
    }

    override fun loadStream(stream: VideoStream, startPositionMs: Long) {
        if (released || !mpv.isInitialized) return
        replacingFile = true
        currentFileLoaded = false
        userRequestedPause = false
        lastStreamErrorLog = null
        _state.update { it.copy(isBuffering = true, isEnded = false, error = null) }
        pendingSeekSec = if (startPositionMs > 1_000L) startPositionMs / 1000.0 else null
        pendingAudioTracks = stream.audioTrackUrls
        pendingSubtitleTracks = stream.subtitleTrackUrls

        runCatching {
            // Ищем User-Agent регистронезависимо (Headers.toMultimap в Aniyomi возвращает "user-agent").
            val userAgent = stream.headers.entries
                .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                ?.value
                ?.takeIf { it.isNotBlank() }
                ?: "AniNya-Android/0.4"
            mpv.setOptionString("user-agent", userAgent)

            // Всегда сбрасываем прошлые заголовки, чтобы Referer/Cookie не утекали между потоками,
            // и добавляем элементы по одному через change-list (защита от запятых в Accept/Cookie).
            val extraHeaders = stream.headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
            val cleared = runCatching {
                mpv.command("change-list", "http-header-fields", "clr", "")
                extraHeaders.forEach { (k, v) ->
                    val sanitizedValue = v.replace("\r", "").replace("\n", "")
                    mpv.command("change-list", "http-header-fields", "append", "$k: $sanitizedValue")
                }
            }.isSuccess
            if (!cleared) {
                mpv.setOptionString("http-header-fields", "")
            }

            mpv.command("loadfile", stream.url, "replace")
        }.onFailure { err ->
            replacingFile = false
            Log.e(TAG, "Failed to load stream", err)
            _state.update { it.copy(isBuffering = false, error = err.message ?: "Ошибка загрузки потока") }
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
            val label = title?.takeIf { it.isNotBlank() } ?: "Внешняя озвучка"
            mpv.command("audio-add", filePath, "select", label)
            refreshTracks()
        }.onFailure { err ->
            Log.w(TAG, "Failed to add external audio: $filePath", err)
        }
    }

    override fun addExternalSubtitle(filePath: String, title: String?) {
        if (released || !mpv.isInitialized || filePath.isBlank()) return
        runCatching {
            val label = title?.takeIf { it.isNotBlank() } ?: "Внешние"
            mpv.command("sub-add", filePath, "select", label)
            refreshTracks()
        }.onFailure { err ->
            Log.w(TAG, "Failed to add external subtitle: $filePath", err)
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
        bgScope.launch {
            if (released || !mpv.isInitialized) return@launch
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
                        shaderFallbackMessage = "Не удалось включить Anime4K — шейдеры отключены",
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
