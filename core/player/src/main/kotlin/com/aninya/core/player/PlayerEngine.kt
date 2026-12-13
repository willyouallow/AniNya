package com.aninya.core.player

import com.aninya.core.model.VideoStream
import kotlinx.coroutines.flow.StateFlow

data class PlayerState(
    val isReady: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isEnded: Boolean = false,
    val error: String? = null,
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
    fun release()
}
