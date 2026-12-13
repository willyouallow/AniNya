package com.aninya.core.player

import android.content.Context
import android.util.Log
import com.aninya.core.model.VideoStream
import `is`.xyz.mpv.BaseMPVView
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Реализация PlayerEngine поверх нативного libmpv (io.github.secozzi:mpv-android-lib).
 * Инициализирует аппаратное декодирование (hwdec=auto-safe), GPU-рендер и буфер кэша 64 MiB.
 */
class MpvPlayerEngine(
    context: Context,
) : PlayerEngine {

    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()

    @Volatile
    private var pendingSeekSec: Double? = null

    @Volatile
    private var released = false

    val mpv: MPV = MPV(
        context = context.applicationContext,
        preInit = { instance ->
            instance.setOptionString("vo", "gpu")
            instance.setOptionString("gpu-context", "android")
            instance.setOptionString("opengl-es", "yes")
            instance.setOptionString("hwdec", "auto-safe")
            instance.setOptionString("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1")
            instance.setOptionString("ao", "audiotrack,opensles")
            instance.setOptionString("cache", "yes")
            instance.setOptionString("demuxer-max-bytes", "67108864")
            instance.setOptionString("demuxer-max-back-bytes", "33554432")
            instance.setOptionString("save-position-on-quit", "no")
            instance.setOptionString("keep-open", "yes")
            instance.setOptionString("sub-auto", "fuzzy")
            instance.setOptionString("ytdl", "no")
        },
    )

    private val observer = object : MPV.EventObserver {
        override fun eventProperty(property: String) = Unit

        override fun eventProperty(property: String, value: Long) = Unit

        override fun eventProperty(property: String, value: Boolean) {
            when (property) {
                "pause" -> _state.update { it.copy(isPlaying = !value) }
                "paused-for-cache" -> _state.update { it.copy(isBuffering = value) }
                "eof-reached" -> _state.update { it.copy(isEnded = value, isPlaying = if (value) false else it.isPlaying) }
            }
        }

        override fun eventProperty(property: String, value: String) = Unit

        override fun eventProperty(property: String, value: Double) {
            when (property) {
                "time-pos" -> _state.update { it.copy(positionMs = (value * 1000.0).toLong().coerceAtLeast(0L)) }
                "duration" -> _state.update { it.copy(durationMs = (value * 1000.0).toLong().coerceAtLeast(0L)) }
                "speed" -> _state.update { it.copy(playbackSpeed = value.toFloat()) }
            }
        }

        override fun eventProperty(property: String, value: MPVNode) = Unit

        override fun event(eventId: Int, data: MPVNode) {
            when (eventId) {
                MPV.mpvEvent.MPV_EVENT_START_FILE -> {
                    _state.update { it.copy(isBuffering = true, isEnded = false, error = null) }
                }
                MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> {
                    val seekTarget = pendingSeekSec
                    pendingSeekSec = null
                    if (seekTarget != null && seekTarget > 1.0) {
                        runCatching { mpv.setPropertyDouble("time-pos", seekTarget) }
                    }
                    runCatching { mpv.setPropertyBoolean("pause", false) }
                    _state.update { it.copy(isReady = true, isBuffering = false, isPlaying = true, error = null) }
                }
                MPV.mpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                    _state.update { it.copy(isBuffering = false) }
                }
                MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                    Log.d(TAG, "MPV_EVENT_END_FILE")
                }
            }
        }
    }

    init {
        mpv.addObserver(observer)
        mpv.observeProperty("time-pos", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("duration", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
        mpv.observeProperty("pause", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("paused-for-cache", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("eof-reached", MPV.mpvFormat.MPV_FORMAT_FLAG)
        mpv.observeProperty("speed", MPV.mpvFormat.MPV_FORMAT_DOUBLE)
    }

    fun attachToView(view: BaseMPVView) {
        view.mpv = mpv
        view.setVo("gpu")
    }

    override fun loadStream(stream: VideoStream, startPositionMs: Long) {
        if (released || !mpv.isInitialized) return
        _state.update { it.copy(isBuffering = true, isEnded = false, error = null) }
        pendingSeekSec = if (startPositionMs > 1_000L) startPositionMs / 1000.0 else null

        runCatching {
            val userAgent = stream.headers["User-Agent"] ?: "AniNya-Android/0.1"
            mpv.setOptionString("user-agent", userAgent)
            val extraHeaders = stream.headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
            if (extraHeaders.isNotEmpty()) {
                val formatted = extraHeaders.entries.joinToString(",") { (k, v) -> "$k: $v" }
                mpv.setOptionString("http-header-fields", formatted)
            }
            mpv.command("loadfile", stream.url, "replace")
            stream.audioTrackUrls.forEach { track ->
                mpv.command("audio-add", track.url, "auto", track.label)
            }
            stream.subtitleTrackUrls.forEach { track ->
                mpv.command("sub-add", track.url, "auto", track.label)
            }
        }.onFailure { err ->
            Log.e(TAG, "Failed to load stream", err)
            _state.update { it.copy(isBuffering = false, error = err.message ?: "Ошибка загрузки потока") }
        }
    }

    override fun setPaused(paused: Boolean) {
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

    override fun release() {
        if (released) return
        released = true
        runCatching {
            mpv.removeObserver(observer)
            mpv.close()
        }
    }

    companion object {
        private const val TAG = "AniNyaMpv"
    }
}
