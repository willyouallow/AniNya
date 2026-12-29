package com.aninya.core.player

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.HwDecMode
import com.aninya.core.model.SubAssOverrideMode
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
                ?: if (type == TrackType.AUDIO) appText(TextRes.string.aninya_track, id) else appText(TextRes.string.aninya_subtitles, id)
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

data class PlayerDiagnostics(
    val videoCodec: String = "",
    val audioCodec: String = "",
    val hwdecCurrent: String = "",
    val fps: Double = 0.0,
    val droppedFrames: Int = 0,
    val cacheSpeedBytesPerSec: Long = 0L,
    val cacheDurationSec: Double = 0.0,
)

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
    val secondarySubtitleId: Int? = null,
    val subtitleScale: Float = 1.0f,
    val subPosPercent: Int = 100,
    val subAssOverride: SubAssOverrideMode = SubAssOverrideMode.OFF,
    val subBackgroundBox: Boolean = false,
    val subtitleDelaySec: Double = 0.0,
    val audioDelayMs: Int = 0,
    val audioBoostPercent: Int = 100,
    val nightAudioMode: Boolean = false,
    val debandEnabled: Boolean = false,
    val hwDecMode: HwDecMode = HwDecMode.AUTO,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val gamma: Int = 0,
    val abLoopStartMs: Long? = null,
    val abLoopEndMs: Long? = null,
    val chapters: List<PlayerChapter> = emptyList(),
    val anime4kPreset: Anime4kPreset = Anime4kPreset.OFF,
    val aspectMode: VideoAspectMode = VideoAspectMode.FIT,
    val shaderFallbackMessage: String? = null,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val diagnostics: PlayerDiagnostics = PlayerDiagnostics(),
) {
    val subDelayMs: Int
        get() = (subtitleDelaySec * 1000.0).roundToInt()

    val isAbLoopActive: Boolean
        get() = abLoopStartMs != null && abLoopEndMs != null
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
    fun setSubPosPercent(percent: Int)
    fun setSubAssOverride(mode: SubAssOverrideMode)
    fun setSubBackgroundBox(enabled: Boolean)
    fun setSubtitleDelay(delaySec: Double)
    fun setSubDelayMs(delayMs: Int)
    fun setAudioDelayMs(delayMs: Int)
    fun setAudioBoost(percent: Int)
    fun setNightAudioMode(enabled: Boolean)
    fun setDeband(enabled: Boolean)
    fun setHwDecMode(mode: HwDecMode)
    fun setColorEq(brightness: Int, contrast: Int, saturation: Int, gamma: Int)
    fun setAbLoopA(positionMs: Long = state.value.positionMs)
    fun setAbLoopB(positionMs: Long = state.value.positionMs)
    fun clearAbLoop()
    fun refreshDiagnostics()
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
