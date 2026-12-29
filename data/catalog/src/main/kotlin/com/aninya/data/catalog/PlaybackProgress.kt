package com.aninya.data.catalog

import com.aninya.core.database.entity.EpisodeProgressEntity

/** A bulk mark must not restore cleared history, reset repeat counts or invent viewing time. */
internal fun markEpisodeWatched(
    previous: EpisodeProgressEntity?, animeId: String, episode: Int, provider: String, voice: String, now: Long,
): EpisodeProgressEntity? {
    if (previous?.isWatched == true) return null
    val duration = previous?.durationMs ?: 0L
    return previous?.copy(
        positionMs = duration.takeIf { it > 0 } ?: previous.positionMs,
        isWatched = true, watchedAt = now, rewatching = false,
    ) ?: EpisodeProgressEntity(animeId, episode, 0, 0, true, provider, voice, now)
}

internal fun playbackProgress(
    previous: EpisodeProgressEntity?, animeId: String, episode: Int, positionMs: Long, durationMs: Long,
    provider: String, voice: String, finished: Boolean, nextEpisode: Int?, canStartRepeat: Boolean, now: Long,
): EpisodeProgressEntity {
    val watched = finished || previous?.isWatched == true
    val repeating = previous?.rewatching == true || (canStartRepeat && positionMs >= 5_000L)
    return EpisodeProgressEntity(
        animeId = animeId, episodeNumber = episode,
        positionMs = positionMs.coerceAtLeast(0L), durationMs = durationMs.coerceAtLeast(0L),
        isWatched = watched, lastProviderId = provider, lastVoiceover = voice, watchedAt = now,
        nextEpisodeNumber = nextEpisode,
        rewatching = !finished && watched && repeating,
        repeatCount = (previous?.repeatCount ?: 0) + if (finished && previous?.rewatching == true) 1 else 0,
    )
}
