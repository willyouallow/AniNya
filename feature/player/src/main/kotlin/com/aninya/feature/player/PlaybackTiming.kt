package com.aninya.feature.player

import kotlinx.coroutines.delay

internal enum class EpisodeEndAction { STAY, STOP_TIMER, PLAY_NEXT }

internal fun PlayerScreenUiState.endAction(stopAfterEpisode: Boolean, inRoom: Boolean): EpisodeEndAction =
    when {
        stopAfterEpisode -> EpisodeEndAction.STOP_TIMER
        autoplayNextEpisode && !inRoom && !isLoading && error == null && hasNextEpisode -> EpisodeEndAction.PLAY_NEXT
        else -> EpisodeEndAction.STAY
    }

/** Count elapsed time, including late callbacks after the phone has been asleep. */
internal suspend fun countDownTo(deadlineMs: Long, now: () -> Long, onTick: (Int) -> Unit) {
    while (true) {
        val remaining = deadlineMs - now()
        if (remaining <= 0L) return
        onTick(((remaining + 999) / 1000).toInt())
        delay((remaining - 1) % 1000 + 1)
    }
}
