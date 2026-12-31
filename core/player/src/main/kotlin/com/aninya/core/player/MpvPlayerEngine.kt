package com.aninya.core.player

import android.content.Context
import android.util.Log
import com.aninya.core.common.AppDiagnosticsLog
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.HwDecMode
import com.aninya.core.model.MediaTrack as StreamMediaTrack
import com.aninya.core.model.NetworkSettings
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ProxyType
import com.aninya.core.model.SubAssOverrideMode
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
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.math.roundToInt

internal fun hardwareDecodeAllowed(surfaceReady: Boolean, height: Int): Boolean =
    surfaceReady && height >= 240

internal fun VideoStream.declaredHeight(): Int =
    (offlineQuality ?: quality).trim().lowercase().removeSuffix("p").substringAfterLast('x').toIntOrNull() ?: 0

/**
 * Реализация PlayerEngine поверх нативного libmpv (io.github.secozzi:mpv-android-lib).
 * Поддерживает аппаратное/программное декодирование (hwdec), GPU-рендер, выбор аудио/ASS/двойных субтитров,
 * Player Pro (Audio Boost, Night Audio, Deband, Color EQ, A-B Loop, Stats for Nerds, покадровый шаг, MKV-главы),
 * live-переключение GLSL-шейдеров Anime4K v4 и безопасное завершение без гонок с native close().
 */
class MpvPlayerEngine(
    context: Context,
) : PlayerEngine {

    private val appContext = context.applicationContext
    private val shaderManager = Anime4kShaderManager(appContext)
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mpvLock = ReentrantReadWriteLock()
    private val released = AtomicBoolean(false)
    private val loadGeneration = AtomicLong(0L)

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
    private var eofReachedForCurrentFile: Boolean = false

    @Volatile
    private var replacingFile: Boolean = false

    @Volatile
    private var activeGeneration: Long = 0L

    @Volatile
    private var lastStreamErrorLog: String? = null

    @Volatile
    private var lastProxyConfig: ProxyConfig? = null

    @Volatile
    private var lastStreamUrl: String? = null
    private var loadedStreamUrl: String? = null

    @Volatile
    private var baseAudioBoostPercent: Int = 100

    @Volatile
    private var audioDucked: Boolean = false

    @Volatile
    private var checkDecoderAfterStart = false
    private var attachedView: BaseMPVView? = null

    @Volatile
    private var appliedMpvArgKeys: Set<String> = emptySet()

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
            instance.setOptionString("volume-max", "200")
            instance.setOptionString("cache", "yes")
            instance.setOptionString("demuxer-max-bytes", "67108864")
            instance.setOptionString("demuxer-max-back-bytes", "33554432")
            instance.setOptionString("save-position-on-quit", "no")
            instance.setOptionString("keep-open", "yes")
            instance.setOptionString("sub-auto", "fuzzy")
            instance.setOptionString("embeddedfonts", "yes")
            instance.setOptionString("sub-ass-override", "no")
            instance.setOptionString("ytdl", "no")
        },
    )

    private inline fun <T> withMpv(block: () -> T): T? {
        if (released.get()) return null
        val readLock = mpvLock.readLock()
        readLock.lock()
        return try {
            if (released.get() || !mpv.isInitialized) null else block()
        } finally {
            readLock.unlock()
        }
    }

    private val logObserver = object : MPV.LogObserver {
        override fun logMessage(prefix: String, level: Int, text: String) {
            if (released.get()) return
            if (level <= MPV.mpvLogLevel.MPV_LOG_LEVEL_ERROR) {
                val lowerPrefix = prefix.lowercase()
                val lowerText = text.lowercase()
                if (lowerPrefix in STREAM_ERROR_PREFIXES && text.isNotBlank()) {
                    lastStreamErrorLog = httpFailureCode(text) ?: "Stream error"
                    AppDiagnosticsLog.warn("libmpv/$prefix", lastStreamErrorLog ?: "Stream error")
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
                    AppDiagnosticsLog.error("Anime4K", "GPU shader failure for $activePreset — reverting to OFF")
                    pendingPreset = Anime4kPreset.OFF
                    _state.update {
                        it.copy(
                            anime4kPreset = Anime4kPreset.OFF,
                            shaderFallbackMessage = "GPU не поддержал пресет ${activePreset.displayName} — Anime4K отключён",
                        )
                    }
                    // Не вызываем mpv.command синхронно внутри logObserver (защита от deadlock с nativeDestroy).
                    bgScope.launch {
                        withMpv {
                            runCatching { mpv.command("change-list", "glsl-shaders", "clr", "") }
                        }
                    }
                }
            }
        }
    }

    // Never call synchronous libmpv APIs on the JNI event loop. Keep property
    // notifications ordered, and discard work queued for a previous file.
    private val playerEvents = Dispatchers.IO.limitedParallelism(1)

    private fun onPlayerEvent(action: () -> Unit) {
        val expected = loadGeneration.get()
        if (released.get()) return
        bgScope.launch(playerEvents) {
            if (!released.get() && expected == loadGeneration.get()) action()
        }
    }

    private val observer = object : MPV.EventObserver {
        override fun eventProperty(property: String) = Unit

        override fun eventProperty(property: String, value: Long) = onPlayerEvent {
            when (property) {
                "track-list/count" -> refreshTracks()
                "chapter-list/count" -> refreshChapters()
                "dwidth" -> _state.update { it.copy(videoWidth = value.toInt().coerceAtLeast(0)) }
                "dheight" -> _state.update { it.copy(videoHeight = value.toInt().coerceAtLeast(0)) }
            }
        }

        override fun eventProperty(property: String, value: Boolean) = onPlayerEvent {
            when (property) {
                "pause" -> _state.update { it.copy(isPlaying = !value) }
                "paused-for-cache" -> _state.update { it.copy(isBuffering = value) }
                "eof-reached" -> {
                    if (value) eofReachedForCurrentFile = true
                    _state.update { it.copy(isEnded = value, isPlaying = if (value) false else it.isPlaying) }
                }
            }
        }

        override fun eventProperty(property: String, value: String) = onPlayerEvent {
            when (property) {
                "aid", "sid", "secondary-sid" -> refreshTracks()
            }
        }

        override fun eventProperty(property: String, value: Double) = onPlayerEvent {
            when (property) {
                "time-pos" -> _state.update { it.copy(positionMs = (value * 1000.0).toLong().coerceAtLeast(0L)) }
                "duration" -> _state.update { it.copy(durationMs = (value * 1000.0).toLong().coerceAtLeast(0L)) }
                "speed" -> _state.update { it.copy(playbackSpeed = value.toFloat()) }
                "sub-scale" -> _state.update { it.copy(subtitleScale = value.toFloat()) }
                "sub-delay" -> _state.update { it.copy(subtitleDelaySec = value) }
                "audio-delay" -> _state.update { it.copy(audioDelayMs = (value * 1000.0).roundToInt()) }
            }
        }

        override fun eventProperty(property: String, value: MPVNode) = Unit

        override fun event(eventId: Int, data: MPVNode) = onPlayerEvent {
            when (eventId) {
                MPV.mpvEvent.MPV_EVENT_START_FILE -> {
                    activeGeneration = loadGeneration.get()
                    replacingFile = false
                    currentFileLoaded = false
                    eofReachedForCurrentFile = false
                    lastStreamErrorLog = null
                    _state.update { it.copy(isBuffering = true, isEnded = false, error = null) }
                }
                MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> {
                    if (replacingFile) return@onPlayerEvent
                    val myGen = loadGeneration.get()
                    if (activeGeneration != myGen) {
                        activeGeneration = myGen
                    }
                    currentFileLoaded = true
                    eofReachedForCurrentFile = false
                    val seekTarget = pendingSeekSec
                    pendingSeekSec = null
                    withMpv {
                        if (seekTarget != null && seekTarget > 0.0) {
                            runCatching { mpv.setPropertyDouble("time-pos", seekTarget) }
                        }
                        // Подключаем внешние аудиодорожки и субтитры только после FILE_LOADED,
                        // иначе libmpv отбрасывает их во время инициализации потока.
                        val audioToAdd = pendingAudioTracks
                        val subsToAdd = pendingSubtitleTracks
                        pendingAudioTracks = emptyList()
                        pendingSubtitleTracks = emptyList()
                        // "auto" attaches audio without selecting it for video-only HLS renditions.
                        val needsAudio = audioToAdd.isNotEmpty() && (mpv.getPropertyInt("aid") ?: 0) <= 0
                        audioToAdd.forEachIndexed { index, track ->
                            val mode = if (index == 0 && needsAudio) "select" else "auto"
                            runCatching {
                                val lang = track.language?.trim()?.takeIf { it.isNotBlank() }
                                if (lang != null) {
                                    mpv.command("audio-add", track.url, mode, track.label, lang)
                                } else {
                                    mpv.command("audio-add", track.url, mode, track.label)
                                }
                            }
                        }
                        subsToAdd.forEach { track ->
                            runCatching {
                                val lang = track.language?.trim()?.takeIf { it.isNotBlank() }
                                if (lang != null) {
                                    mpv.command("sub-add", track.url, "auto", track.label, lang)
                                } else {
                                    mpv.command("sub-add", track.url, "auto", track.label)
                                }
                            }
                        }

                        val shouldPause = userRequestedPause
                        runCatching { mpv.setPropertyBoolean("pause", shouldPause) }
                    }
                    applyAnime4kShadersAsync(pendingPreset)
                    refreshTracks()
                    refreshChapters()
                    refreshVideoDimensions()
                    val shouldPause = userRequestedPause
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
                    if (checkDecoderAfterStart && _state.value.hwDecMode == HwDecMode.AUTO &&
                        hardwareDecodeAllowed(attachedView?.holder?.surface?.isValid == true, _state.value.videoHeight)
                    ) {
                        checkDecoderAfterStart = false
                        withMpv { runCatching { mpv.setPropertyString("hwdec", "auto-safe") } }
                    }
                }
                MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                    val currentGen = loadGeneration.get()
                    val isStale = replacingFile || activeGeneration != currentGen
                    Log.d(
                        TAG,
                        "MPV_EVENT_END_FILE loaded=$currentFileLoaded eof=$eofReachedForCurrentFile replacing=$replacingFile gen=$activeGeneration/$currentGen",
                    )
                    if (released.get() || isStale) return@onPlayerEvent

                    if (!currentFileLoaded) {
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
                    } else if (!eofReachedForCurrentFile) {
                        val cur = _state.value
                        val droppedMidStream = lastStreamErrorLog != null ||
                            (cur.durationMs > 0L && cur.positionMs < cur.durationMs - 3_000L)
                        if (droppedMidStream) {
                            val reason = lastStreamErrorLog?.takeIf { it.isNotBlank() }
                                ?: "Соединение с потоком прервано — нажмите «Повторить»"
                            _state.update {
                                it.copy(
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
        mpv.observeProperty("chapter-list/count", MPV.mpvFormat.MPV_FORMAT_INT64)
        mpv.observeProperty("aid", MPV.mpvFormat.MPV_FORMAT_STRING)
        mpv.observeProperty("sid", MPV.mpvFormat.MPV_FORMAT_STRING)
        mpv.observeProperty("secondary-sid", MPV.mpvFormat.MPV_FORMAT_STRING)
        mpv.observeProperty("dwidth", MPV.mpvFormat.MPV_FORMAT_INT64)
        mpv.observeProperty("dheight", MPV.mpvFormat.MPV_FORMAT_INT64)
        mpv.observeProperty("sub-scale", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("sub-delay", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("audio-delay", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        // Фоновая распаковка GLSL-шейдеров, чтобы не блокировать Main Thread при выборе пресета.
        bgScope.launch { shaderManager.ensureExtracted() }
    }

    fun attachToView(view: BaseMPVView) {
        if (released.get()) return
        attachedView = view
        view.mpv = mpv
    }

    fun detachFromView(view: BaseMPVView) {
        if (attachedView === view) {
            attachedView = null
        }
        runCatching { view.mpv = null }
    }

    fun setProxyConfig(settings: NetworkSettings?, streamUrl: String? = null) {
        setProxyConfig(settings?.proxy, streamUrl)
    }

    fun setProxyConfig(proxy: ProxyConfig?, streamUrl: String? = null) {
        lastProxyConfig = proxy
        if (streamUrl != null) {
            lastStreamUrl = streamUrl
        }
        val effectiveUrl = streamUrl ?: lastStreamUrl
        withMpv {
            runCatching {
                val proxyUrl = resolveMpvProxyUrl(proxy, effectiveUrl)
                mpv.setOptionString("http-proxy", proxyUrl)
            }.onFailure { err ->
                Log.w(TAG, "Failed to apply http-proxy to libmpv", err)
            }
        }
    }

    fun setAudioDucking(ducked: Boolean) {
        audioDucked = ducked
        withMpv {
            val targetVolume = if (ducked) 25.0 else baseAudioBoostPercent.toDouble()
            runCatching { mpv.setPropertyDouble("volume", targetVolume) }
        }
    }

    override fun loadStream(stream: VideoStream, startPositionMs: Long) {
        if (released.get()) return
        val gen = loadGeneration.incrementAndGet()
        activeGeneration = gen
        replacingFile = true
        currentFileLoaded = false
        eofReachedForCurrentFile = false
        lastStreamErrorLog = null
        lastStreamUrl = stream.url
        // A pause belongs to the current file. Proxy settings may already point to the next URL.
        if (loadedStreamUrl != stream.url) userRequestedPause = false
        loadedStreamUrl = stream.url
        pendingSeekSec = if (startPositionMs > 0L) startPositionMs / 1000.0 else null
        pendingAudioTracks = stream.audioTrackUrls
        pendingSubtitleTracks = stream.subtitleTrackUrls
        _state.update {
            it.copy(
                isBuffering = true,
                isReady = false,
                isPlaying = false,
                positionMs = 0L,
                durationMs = 0L,
                videoWidth = 0,
                videoHeight = 0,
                audioTracks = emptyList(),
                subtitleTracks = emptyList(),
                selectedAudioId = null,
                selectedSubtitleId = null,
                secondarySubtitleId = null,
                isEnded = false,
                error = null,
                chapters = emptyList(),
                abLoopStartMs = null,
                abLoopEndMs = null,
            )
        }

        val executed = withMpv {
            runCatching {
                runCatching {
                    mpv.setPropertyString("ab-loop-a", "no")
                    mpv.setPropertyString("ab-loop-b", "no")
                }

                // Разрешаем allowed_extensions=ALL ТОЛЬКО для локальных файлов (офлайн HLS AES-128 .bin/.key),
                // НИКОГДА для удалённых HTTP/HTTPS потоков (безопасность FFmpeg/libmpv).
                val isLocal = isLocalStreamUrl(stream.url)
                mpv.setOptionString("demuxer-lavf-o", if (isLocal) "allowed_extensions=ALL" else "")

                // Применяем прокси с учётом splitRoutingEnabled + proxiedDomains для конкретного хоста потока.
                val proxyUrl = resolveMpvProxyUrl(lastProxyConfig, stream.url)
                mpv.setOptionString("http-proxy", proxyUrl)

                // Ищем User-Agent регистронезависимо (Headers.toMultimap в Aniyomi возвращает "user-agent").
                val headers = stream.headers.filter { (k, v) -> validStreamHeader(k, v) }
                val userAgent = headers.entries
                    .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                    ?.value
                    ?.takeIf { it.isNotBlank() }
                    ?: "AniNya-Android/0.6"
                mpv.setOptionString("user-agent", userAgent)

                // Всегда сбрасываем прошлые заголовки, чтобы Referer/Cookie не утекали между потоками,
                // и добавляем элементы по одному через change-list (защита от запятых в Accept/Cookie).
                val extraHeaders = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
                val cleared = runCatching {
                    mpv.command("change-list", "http-header-fields", "clr", "")
                    extraHeaders.forEach { (k, v) ->
                        val sanitizedKey = k.replace("\r", "").replace("\n", "")
                        val sanitizedValue = v.replace("\r", "").replace("\n", "")
                        mpv.command("change-list", "http-header-fields", "append", "$sanitizedKey: $sanitizedValue")
                    }
                }.isSuccess
                if (!cleared) {
                    mpv.setOptionString("http-header-fields", "")
                }

                // Сбрасываем ранее применённые mpvArgs к дефолтам, чтобы параметры одного потока не утекали в следующий.
                val safeArgs = filterSafeMpvArgs(stream.mpvArgs)
                val toReset = appliedMpvArgKeys - safeArgs.keys
                toReset.forEach { key ->
                    val defaultVal = DEFAULT_MPV_OPTION_VALUES[key]
                    if (defaultVal != null) {
                        runCatching { mpv.setOptionString(key, defaultVal) }
                    }
                }
                safeArgs.forEach { (key, value) ->
                    runCatching { mpv.setOptionString(key, value) }
                }
                appliedMpvArgKeys = safeArgs.keys

                checkDecoderAfterStart = stream.declaredHeight() == 0 || attachedView?.holder?.surface?.isValid != true
                val decoder = when (val mode = _state.value.hwDecMode) {
                    HwDecMode.AUTO -> if (hardwareDecodeAllowed(
                            attachedView?.holder?.surface?.isValid == true, stream.declaredHeight(),
                        )) "auto-safe" else "no"
                    else -> mode.mpvValue
                }
                mpv.command("loadfile", stream.url, "replace", "-1", "hwdec=$decoder")
            }.onFailure { err ->
                replacingFile = false
                Log.e(TAG, "Failed to load stream", err)
                AppDiagnosticsLog.error("libmpv", "Failed to load stream", err)
                _state.update { it.copy(isBuffering = false, error = err.message ?: "Ошибка загрузки потока") }
            }
        }
        if (executed == null) {
            replacingFile = false
        }
    }

    override fun setPaused(paused: Boolean) {
        userRequestedPause = paused
        withMpv {
            runCatching { mpv.setPropertyBoolean("pause", paused) }
        }
    }

    override fun togglePlayPause() {
        setPaused(state.value.isPlaying)
    }

    override fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        val sec = clamped / 1000.0
        if (!currentFileLoaded) {
            // Сохраняем seek, запрошенный до FILE_LOADED — он применится автоматически после загрузки.
            pendingSeekSec = sec
        } else {
            withMpv {
                runCatching { mpv.setPropertyDouble("time-pos", sec) }
            }
        }
        _state.update { it.copy(positionMs = clamped) }
    }

    override fun seekBy(deltaMs: Long) {
        val target = (state.value.positionMs + deltaMs)
            .coerceIn(0L, state.value.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
        seekTo(target)
    }

    override fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3.0f)
        withMpv {
            runCatching { mpv.setPropertyDouble("speed", clamped.toDouble()) }
        }
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    override fun selectAudioTrack(trackId: Int) {
        withMpv {
            runCatching {
                mpv.setPropertyString("aid", trackId.toString())
            }
        }
        refreshTracks()
    }

    override fun selectSubtitleTrack(trackId: Int?) {
        withMpv {
            runCatching {
                mpv.setPropertyString("sid", trackId?.toString() ?: "no")
            }
        }
        refreshTracks()
    }

    override fun setSecondarySubTrack(sid: Int?) {
        _state.update { it.copy(secondarySubtitleId = sid) }
        withMpv {
            runCatching {
                mpv.setPropertyString("secondary-sid", sid?.toString() ?: "no")
            }
        }
        refreshTracks()
    }

    override fun addExternalAudio(filePath: String, title: String?, lang: String?) {
        if (filePath.isBlank()) return
        withMpv {
            runCatching {
                val label = title?.takeIf { it.isNotBlank() } ?: "Внешняя озвучка"
                val cleanLang = lang?.trim()?.takeIf { it.isNotBlank() }
                if (cleanLang != null) {
                    mpv.command("audio-add", filePath, "select", label, cleanLang)
                } else {
                    mpv.command("audio-add", filePath, "select", label)
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed to add external audio: $filePath", err)
            }
        }
        refreshTracks()
    }

    override fun addExternalSubtitle(filePath: String, title: String?, lang: String?) {
        if (filePath.isBlank()) return
        withMpv {
            runCatching {
                val label = title?.takeIf { it.isNotBlank() } ?: "Внешние"
                val cleanLang = lang?.trim()?.takeIf { it.isNotBlank() }
                if (cleanLang != null) {
                    mpv.command("sub-add", filePath, "select", label, cleanLang)
                } else {
                    mpv.command("sub-add", filePath, "select", label)
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed to add external subtitle: $filePath", err)
            }
        }
        refreshTracks()
    }

    override fun setSubtitleScale(scale: Float) {
        val clamped = scale.coerceIn(0.6f, 2.0f)
        withMpv {
            runCatching { mpv.setPropertyDouble("sub-scale", clamped.toDouble()) }
        }
        _state.update { it.copy(subtitleScale = clamped) }
    }

    override fun setSubFontScale(scale: Float) {
        setSubtitleScale(scale.coerceIn(0.6f, 2.0f))
    }

    override fun setSubPosPercent(percent: Int) {
        val clamped = percent.coerceIn(50, 100)
        _state.update { it.copy(subPosPercent = clamped) }
        withMpv {
            runCatching { mpv.setPropertyInt("sub-pos", clamped) }
        }
    }

    override fun setSubAssOverride(mode: SubAssOverrideMode) {
        _state.update { it.copy(subAssOverride = mode) }
        withMpv {
            runCatching { mpv.setPropertyString("sub-ass-override", mode.mpvValue) }
        }
    }

    override fun setSubBackgroundBox(enabled: Boolean) {
        _state.update { it.copy(subBackgroundBox = enabled) }
        withMpv {
            runCatching {
                mpv.setPropertyString("sub-back-color", if (enabled) "#99000000" else "#00000000")
            }
        }
    }

    override fun setSubtitleDelay(delaySec: Double) {
        val clamped = delaySec.coerceIn(-10.0, 10.0)
        withMpv {
            runCatching { mpv.setPropertyDouble("sub-delay", clamped) }
        }
        _state.update { it.copy(subtitleDelaySec = clamped) }
    }

    override fun setSubDelayMs(delayMs: Int) {
        val clamped = delayMs.coerceIn(-10_000, 10_000)
        setSubtitleDelay(clamped / 1000.0)
    }

    override fun setAudioDelayMs(delayMs: Int) {
        val clamped = delayMs.coerceIn(-10_000, 10_000)
        withMpv {
            runCatching { mpv.setPropertyDouble("audio-delay", clamped / 1000.0) }
        }
        _state.update { it.copy(audioDelayMs = clamped) }
    }

    override fun setAudioBoost(percent: Int) {
        val clamped = percent.coerceIn(100, 200)
        baseAudioBoostPercent = clamped
        _state.update { it.copy(audioBoostPercent = clamped) }
        withMpv {
            runCatching {
                mpv.setPropertyDouble("volume-max", 200.0)
                if (!audioDucked) {
                    mpv.setPropertyDouble("volume", clamped.toDouble())
                }
            }
        }
    }

    override fun setNightAudioMode(enabled: Boolean) {
        _state.update { it.copy(nightAudioMode = enabled) }
        withMpv {
            runCatching {
                val filter = if (enabled) NIGHT_AUDIO_FILTER else ""
                mpv.setPropertyString("af", filter)
            }.onFailure { err ->
                Log.w(TAG, "Failed to toggle night audio filter", err)
            }
        }
    }

    override fun setDeband(enabled: Boolean) {
        _state.update { it.copy(debandEnabled = enabled) }
        withMpv {
            runCatching {
                mpv.setPropertyString("deband", if (enabled) "yes" else "no")
            }
        }
    }

    override fun setHwDecMode(mode: HwDecMode) {
        _state.update { it.copy(hwDecMode = mode) }
        withMpv {
            runCatching {
                mpv.setPropertyString("hwdec", mode.mpvValue)
            }.onFailure { err ->
                Log.w(TAG, "Failed to switch hwdec to ${mode.mpvValue}", err)
            }
        }
    }

    override fun setColorEq(brightness: Int, contrast: Int, saturation: Int, gamma: Int) {
        val b = brightness.coerceIn(-50, 50)
        val c = contrast.coerceIn(-50, 50)
        val s = saturation.coerceIn(-50, 50)
        val g = gamma.coerceIn(-50, 50)
        _state.update {
            it.copy(
                brightness = b,
                contrast = c,
                saturation = s,
                gamma = g,
            )
        }
        withMpv {
            runCatching {
                mpv.setPropertyDouble("brightness", b.toDouble())
                mpv.setPropertyDouble("contrast", c.toDouble())
                mpv.setPropertyDouble("saturation", s.toDouble())
                mpv.setPropertyDouble("gamma", g.toDouble())
            }
        }
    }

    override fun setAbLoopA(positionMs: Long) {
        val pos = positionMs.coerceAtLeast(0L)
        withMpv {
            runCatching { mpv.setPropertyDouble("ab-loop-a", pos / 1000.0) }
        }
        _state.update { cur ->
            val clearedEnd = cur.abLoopEndMs?.takeIf { it > pos }
            if (clearedEnd == null) {
                withMpv { runCatching { mpv.setPropertyString("ab-loop-b", "no") } }
            }
            cur.copy(abLoopStartMs = pos, abLoopEndMs = clearedEnd)
        }
    }

    override fun setAbLoopB(positionMs: Long) {
        val curA = _state.value.abLoopStartMs ?: 0L
        val pos = positionMs.coerceAtLeast(curA + 500L)
        withMpv {
            runCatching {
                if (_state.value.abLoopStartMs == null) {
                    mpv.setPropertyDouble("ab-loop-a", curA / 1000.0)
                }
                mpv.setPropertyDouble("ab-loop-b", pos / 1000.0)
            }
        }
        _state.update { it.copy(abLoopStartMs = curA, abLoopEndMs = pos) }
    }

    override fun clearAbLoop() {
        withMpv {
            runCatching {
                mpv.setPropertyString("ab-loop-a", "no")
                mpv.setPropertyString("ab-loop-b", "no")
            }
        }
        _state.update { it.copy(abLoopStartMs = null, abLoopEndMs = null) }
    }

    override fun refreshDiagnostics() {
        withMpv {
            runCatching {
                val vCodec = mpv.getPropertyString("video-codec")?.takeIf { it.isNotBlank() }
                    ?: mpv.getPropertyString("video-format").orEmpty()
                val aCodec = mpv.getPropertyString("audio-codec-name").orEmpty()
                val hwdec = mpv.getPropertyString("hwdec-current")?.takeIf { it.isNotBlank() } ?: "software"
                val fps = mpv.getPropertyDouble("estimated-vf-fps")
                    ?: mpv.getPropertyDouble("container-fps")
                    ?: 0.0
                val dropped = mpv.getPropertyInt("frame-drop-count") ?: 0
                val cacheSpeed = mpv.getPropertyDouble("cache-speed")?.toLong()?.coerceAtLeast(0L) ?: 0L
                val cacheDur = mpv.getPropertyDouble("demuxer-cache-duration")?.coerceAtLeast(0.0) ?: 0.0
                _state.update {
                    it.copy(
                        diagnostics = PlayerDiagnostics(
                            videoCodec = vCodec,
                            audioCodec = aCodec,
                            hwdecCurrent = hwdec,
                            fps = fps,
                            droppedFrames = dropped,
                            cacheSpeedBytesPerSec = cacheSpeed,
                            cacheDurationSec = cacheDur,
                        ),
                    )
                }
            }
        }
    }

    override fun frameStep(forward: Boolean) {
        userRequestedPause = true
        withMpv {
            runCatching {
                mpv.command(if (forward) "frame-step" else "frame-back-step")
            }
        }
    }

    override fun seekToChapter(index: Int) {
        val chapter = _state.value.chapters.firstOrNull { it.index == index } ?: return
        withMpv {
            runCatching {
                mpv.setPropertyString("chapter", index.toString())
            }
        }
        _state.update { it.copy(positionMs = (chapter.startSec * 1000.0).toLong().coerceAtLeast(0L)) }
    }

    override fun refreshChapters() {
        withMpv {
            runCatching {
                val count = (mpv.getPropertyInt("chapter-list/count") ?: 0).coerceIn(0, 200)
                val parsed = buildList(count) {
                    for (i in 0 until count) {
                        val startSec = mpv.getPropertyString("chapter-list/$i/time")?.toDoubleOrNull() ?: continue
                        val rawTitle = mpv.getPropertyString("chapter-list/$i/title")?.trim()
                        val title = rawTitle?.takeIf { it.isNotBlank() } ?: "Глава ${i + 1}"
                        add(PlayerChapter(index = i, title = title, startSec = startSec.coerceAtLeast(0.0)))
                    }
                }
                _state.update { it.copy(chapters = parsed) }
            }
        }
    }

    override fun setAspectMode(mode: VideoAspectMode) {
        _state.update { it.copy(aspectMode = mode) }
        withMpv {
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
    }

    override fun captureScreenshot(outputFile: java.io.File, includeSubtitles: Boolean): Boolean {
        return withMpv {
            runCatching {
                outputFile.parentFile?.mkdirs()
                val flags = if (includeSubtitles) "subtitles" else "video"
                mpv.command("screenshot-to-file", outputFile.absolutePath, flags)
                outputFile.exists() && outputFile.length() > 0L
            }.getOrElse { err ->
                Log.w(TAG, "Failed to capture libmpv screenshot", err)
                false
            }
        } ?: false
    }

    override fun setAnime4kPreset(preset: Anime4kPreset) {
        pendingPreset = preset
        _state.update { it.copy(anime4kPreset = preset, shaderFallbackMessage = null) }
        if (released.get()) return
        applyAnime4kShadersAsync(preset)
    }

    override fun clearShaderFallbackMessage() {
        _state.update { it.copy(shaderFallbackMessage = null) }
    }

    override fun refreshTracks() {
        withMpv {
            runCatching {
                val count = mpv.getPropertyInt("track-list/count") ?: 0
                val audio = mutableListOf<MediaTrack>()
                val subs = mutableListOf<MediaTrack>()
                var selectedAid: Int? = null
                var selectedSid: Int? = null
                val secondarySidRaw = mpv.getPropertyString("secondary-sid")
                val secondarySid = secondarySidRaw?.toIntOrNull()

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
                            // При включённых двойных субтитрах selected=true у обоих, поэтому не путаем secondary с primary.
                            if (selected && id != secondarySid) selectedSid = id
                            subs += MediaTrack(id, TrackType.SUBTITLE, title, lang, selected && id != secondarySid, external)
                        }
                    }
                }

                // На случай если sid и secondary-sid не совпали, проверяем явное свойство sid.
                if (selectedSid == null) {
                    selectedSid = mpv.getPropertyString("sid")?.toIntOrNull()
                }

                _state.update {
                    it.copy(
                        audioTracks = audio,
                        subtitleTracks = subs,
                        selectedAudioId = selectedAid,
                        selectedSubtitleId = selectedSid,
                        secondarySubtitleId = secondarySid,
                    )
                }
            }
        }
    }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        bgScope.cancel()
        runCatching {
            attachedView?.mpv = null
            attachedView = null
        }
        runCatching {
            mpv.removeLogObserver(logObserver)
            mpv.removeObserver(observer)
        }
        val writeLock = mpvLock.writeLock()
        writeLock.lock()
        try {
            runCatching {
                if (mpv.isInitialized) {
                    mpv.setPropertyString("vo", "null")
                    mpv.setPropertyString("force-window", "no")
                    runCatching { mpv.detachSurface() }
                }
            }
            runCatching {
                mpv.close()
            }
        } finally {
            writeLock.unlock()
        }
    }

    private fun applyAnime4kShadersAsync(preset: Anime4kPreset) {
        bgScope.launch {
            if (released.get()) return@launch
            val chain = if (preset == Anime4kPreset.OFF) {
                ""
            } else {
                runCatching { shaderManager.shaderChainArgument(preset) }.getOrElse { err ->
                    Log.e(TAG, "Failed to extract Anime4K preset $preset", err)
                    pendingPreset = Anime4kPreset.OFF
                    _state.update {
                        it.copy(
                            anime4kPreset = Anime4kPreset.OFF,
                            shaderFallbackMessage = "Не удалось включить Anime4K — шейдеры отключены",
                        )
                    }
                    return@launch
                }
            }
            if (pendingPreset != preset) return@launch
            withMpv {
                if (pendingPreset != preset) return@withMpv
                runCatching {
                    if (preset == Anime4kPreset.OFF) {
                        mpv.command("change-list", "glsl-shaders", "clr", "")
                    } else if (chain.isNotBlank()) {
                        mpv.command("change-list", "glsl-shaders", "set", chain)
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
    }

    private fun refreshVideoDimensions() {
        withMpv {
            runCatching {
                val w = mpv.getPropertyInt("dwidth") ?: 0
                val h = mpv.getPropertyInt("dheight") ?: 0
                if (w > 0 && h > 0) {
                    _state.update { it.copy(videoWidth = w, videoHeight = h) }
                }
            }
        }
    }

    companion object {
        private const val TAG = "AniNyaMpv"
        private const val NIGHT_AUDIO_FILTER = "lavfi=[dynaudnorm=f=75:g=25:p=0.55]"
        private val STREAM_ERROR_PREFIXES = setOf("ffmpeg", "stream", "lavf", "demuxer", "http", "tls", "file", "cplayer")
        private val HEX_CHARS = "0123456789ABCDEF".toCharArray()

        internal val SAFE_MPV_OPTIONS = setOf(
            "referrer",
            "hls-bitrate",
            "force-seekable",
            "demuxer-readahead-secs",
            "network-timeout",
            "cache-secs",
            "audio-channels",
            "sub-codepage",
            "deinterlace",
            "hwdec",
            "video-sync",
            "stream-lavf-o",
        )

        private val DEFAULT_MPV_OPTION_VALUES = mapOf(
            "referrer" to "",
            "hls-bitrate" to "max",
            "force-seekable" to "no",
            "demuxer-readahead-secs" to "20",
            "network-timeout" to "60",
            "cache-secs" to "3600000",
            "audio-channels" to "auto-safe",
            "sub-codepage" to "auto",
            "deinterlace" to "no",
            "hwdec" to "mediacodec",
            "video-sync" to "audio",
            "stream-lavf-o" to "",
        )

        internal fun isLocalStreamUrl(url: String): Boolean {
            val trimmed = url.trim()
            return trimmed.startsWith("file://", ignoreCase = true) ||
                trimmed.startsWith("/") ||
                trimmed.startsWith("fd://", ignoreCase = true) ||
                trimmed.startsWith("fdclose://", ignoreCase = true)
        }

        internal fun filterSafeMpvArgs(args: Map<String, String>): Map<String, String> {
            if (args.isEmpty()) return emptyMap()
            val out = linkedMapOf<String, String>()
            for ((rawKey, rawVal) in args) {
                val key = rawKey.trim().lowercase()
                if (key !in SAFE_MPV_OPTIONS) continue
                if (rawVal.contains('\r') || rawVal.contains('\n') || rawVal.contains('\u0000')) continue
                if (key == "stream-lavf-o" && rawVal.contains("allowed_extensions", ignoreCase = true)) continue
                out[key] = rawVal.trim()
            }
            return out
        }

        internal fun percentEncodeUserInfo(value: String): String {
            val bytes = value.toByteArray(Charsets.UTF_8)
            val sb = StringBuilder(bytes.size)
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                val isUnreserved = (c in 'A'.code..'Z'.code) ||
                    (c in 'a'.code..'z'.code) ||
                    (c in '0'.code..'9'.code) ||
                    c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code
                if (isUnreserved) {
                    sb.append(c.toChar())
                } else {
                    sb.append('%')
                    sb.append(HEX_CHARS[c ushr 4])
                    sb.append(HEX_CHARS[c and 0x0F])
                }
            }
            return sb.toString()
        }

        internal fun resolveMpvProxyUrl(proxy: ProxyConfig?, streamUrl: String?): String {
            if (proxy == null || !proxy.isActive) return ""
            if (streamUrl != null && isLocalStreamUrl(streamUrl)) return ""

            if (proxy.splitRoutingEnabled) {
                val host = streamUrl?.let { runCatching { URI(it).host }.getOrNull() }
                if (host.isNullOrBlank()) return ""
                val normalizedHost = host.lowercase().trimEnd('.')
                val matched = proxy.proxiedDomains.any { rule ->
                    val cleanRule = rule.lowercase().trim().trimStart('.')
                    cleanRule.isNotEmpty() && (normalizedHost == cleanRule || normalizedHost.endsWith(".$cleanRule"))
                }
                if (!matched) return ""
            }

            val scheme = when (proxy.type) {
                ProxyType.HTTP -> "http"
                ProxyType.SOCKS5 -> "socks5"
                ProxyType.DIRECT -> return ""
            }
            val auth = if (proxy.username.isNotBlank() || proxy.password.isNotBlank()) {
                val u = percentEncodeUserInfo(proxy.username)
                val p = percentEncodeUserInfo(proxy.password)
                "$u:$p@"
            } else {
                ""
            }
            return "$scheme://$auth${proxy.host.trim()}:${proxy.port}"
        }
    }
}
