package com.aninya.core.player

import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.VideoStream
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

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
                ?: if (type == TrackType.AUDIO) "Дорожка #$id" else "Субтитры #$id"
            append(main)
            if (!title.isNullOrBlank() && !lang.isNullOrBlank() && !title.contains(lang, ignoreCase = true)) {
                append(" (${lang.uppercase()})")
            }
        }
}

data class PlayerChapter(
    val index: Int,
    val title: String,
    val startSec: Double,
)

enum class VideoAspectMode(
    val label: String,
    val shortBadge: String,
) {
    FIT("Вместить", "Fit"),
    FILL("Заполнить (Zoom)", "Fill"),
    STRETCH("Растянуть", "Stretch"),
    WIDE_16_9("16:9", "16:9"),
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
    val secondarySubtitleId: Int? = null,
    val subtitleScale: Float = 1.0f,
    val subtitleDelaySec: Double = 0.0,
    val audioDelayMs: Int = 0,
    val audioBoostPercent: Int = 100,
    val nightAudioMode: Boolean = false,
    val debandEnabled: Boolean = false,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val gamma: Int = 0,
    val chapters: List<PlayerChapter> = emptyList(),
    val anime4kPreset: Anime4kPreset = Anime4kPreset.OFF,
    val aspectMode: VideoAspectMode = VideoAspectMode.FIT,
    val shaderFallbackMessage: String? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
) {
    val subDelayMs: Int
        get() = (subtitleDelaySec * 1000.0).roundToInt()
}

typealias PlayerEngineState = PlayerState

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
    fun setSecondarySubTrack(sid: Int?)
    fun addExternalAudio(filePath: String, title: String? = null, lang: String? = null)
    fun addExternalSubtitle(filePath: String, title: String? = null, lang: String? = null)
    fun setSubtitleScale(scale: Float)
    fun setSubFontScale(scale: Float)
    fun setSubtitleDelay(delaySec: Double)
    fun setSubDelayMs(delayMs: Int)
    fun setAudioDelayMs(delayMs: Int)
    fun setAudioBoost(percent: Int)
    fun setNightAudioMode(enabled: Boolean)
    fun setDeband(enabled: Boolean)
    fun setColorEq(brightness: Int, contrast: Int, saturation: Int, gamma: Int)
    fun frameStep(forward: Boolean)
    fun seekToChapter(index: Int)
    fun refreshChapters()
    fun setAspectMode(mode: VideoAspectMode)
    fun captureScreenshot(outputFile: java.io.File, includeSubtitles: Boolean = false): Boolean
    fun setAnime4kPreset(preset: Anime4kPreset)
    fun clearShaderFallbackMessage()
    fun refreshTracks()
    fun release()
}
