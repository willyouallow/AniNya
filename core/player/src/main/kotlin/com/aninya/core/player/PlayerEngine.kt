package com.aninya.core.player

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.VideoStream
import kotlinx.coroutines.flow.StateFlow

enum class TrackType {
    AUDIO,
    SUBTITLE,
}

data class MediaTrack(
    val id: Int,
    val type: TrackType,
    val title: String?,
    val lang: String?,
    val isSelected: Boolean = false,
    val isExternal: Boolean = false,
) {
    val displayLabel: String
        get() = buildString {
            val main = title?.takeIf { it.isNotBlank() }
                ?: lang?.uppercase()?.takeIf { it.isNotBlank() }
                ?: if (type == TrackType.AUDIO) appText(TextRes.string.aninya_track, id) else appText(TextRes.string.aninya_subtitles, id)
            append(main)
            if (!title.isNullOrBlank() && !lang.isNullOrBlank() && !title.contains(lang, ignoreCase = true)) {
                append(" (${lang.uppercase()})")
            }
        }
}

enum class VideoAspectMode(
    private val labelRes: Int,
    val shortBadge: String,
) {
    FIT(TextRes.string.aninya_fit, "Fit"),
    FILL(TextRes.string.aninya_fill_zoom, "Fill"),
    STRETCH(TextRes.string.aninya_stretch, "Stretch"),
    WIDE_16_9(TextRes.string.aninya_wide_aspect_ratio, "16:9");

    val label: String get() = appText(labelRes)
}

data class PlayerState(
    val isReady: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isEnded: Boolean = false,
    val error: String? = null,
    val audioTracks: List<MediaTrack> = emptyList(),
    val subtitleTracks: List<MediaTrack> = emptyList(),
    val selectedAudioId: Int? = null,
    val selectedSubtitleId: Int? = null,
    val subtitleScale: Float = 1.0f,
    val subtitleDelaySec: Double = 0.0,
    val anime4kPreset: Anime4kPreset = Anime4kPreset.OFF,
    val aspectMode: VideoAspectMode = VideoAspectMode.FIT,
    val shaderFallbackMessage: String? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
)

/**
 * Абстракция видеодвижка AniNya (реализация по умолчанию — libmpv).
 */
interface PlayerEngine {
    val state: StateFlow<PlayerState>

    fun loadStream(stream: VideoStream, startPositionMs: Long = 0L)
    fun setPaused(paused: Boolean)
    fun togglePlayPause()
    fun seekTo(positionMs: Long)
    fun seekBy(deltaMs: Long)
    fun setSpeed(speed: Float)
    fun selectAudioTrack(trackId: Int)
    fun selectSubtitleTrack(trackId: Int?)
    fun addExternalAudio(filePath: String, title: String? = null)
    fun addExternalSubtitle(filePath: String, title: String? = null)
    fun setSubtitleScale(scale: Float)
    fun setSubtitleDelay(delaySec: Double)
    fun setAspectMode(mode: VideoAspectMode)
    fun captureScreenshot(outputFile: java.io.File, includeSubtitles: Boolean = false): Boolean
    fun setAnime4kPreset(preset: Anime4kPreset)
    fun clearShaderFallbackMessage()
    fun refreshTracks()
    fun release()
}
