package com.aninya.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class WatchStatus {
    WATCHING,
    PLANNED,
    COMPLETED,
    ON_HOLD,
    DROPPED,
}

@Serializable
data class LibraryEntry(
    val animeId: String,
    val status: WatchStatus,
    val score: Int = 0,
    val watchedEpisodesCount: Int = 0,
    val preferredProviderId: String? = null,
    val preferredVoiceover: String? = null,
    val notifyNewEpisodes: Boolean = true,
    val lastNotifiedEpisode: Int = 0,
    val rewatchCount: Int = 0,
    val userNote: String? = null,
    val updatedAt: Long = 0L,
)

@Serializable
data class EpisodeProgress(
    val animeId: String,
    val episodeNumber: Int,
    val positionMs: Long,
    val durationMs: Long,
    val isWatched: Boolean,
    val lastProviderId: String? = null,
    val lastVoiceover: String? = null,
    val watchedAt: Long = 0L,
    val nextEpisodeNumber: Int? = null,
    val rewatching: Boolean = false,
    val repeatCount: Int = 0,
) {
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

@Serializable
enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    MUXING,
    COMPLETED,
    FAILED,
    PAUSED,
}
