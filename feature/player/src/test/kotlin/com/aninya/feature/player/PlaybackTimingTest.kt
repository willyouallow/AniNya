package com.aninya.feature.player

import com.aninya.core.model.Episode
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTimingTest {
    @Test
    fun sleepAndRoomHavePriorityOverAutoplay() {
        val episodes = listOf(Episode("A", 1), Episode("A", 3))
        val ready = PlayerScreenUiState(
            episodes = episodes, currentEpisode = episodes.first(), isLoading = false, autoplayNextEpisode = true,
        )
        assertEquals(EpisodeEndAction.PLAY_NEXT, ready.endAction(false, false))
        assertEquals(EpisodeEndAction.STOP_TIMER, ready.endAction(true, false))
        assertEquals(EpisodeEndAction.STOP_TIMER, ready.endAction(true, true))
        assertEquals(EpisodeEndAction.STAY, ready.endAction(false, true))
        for (blocked in listOf(
            ready.copy(autoplayNextEpisode = false), ready.copy(isLoading = true),
            ready.copy(error = "missing"), ready.copy(currentEpisode = episodes.last()),
        )) assertEquals(EpisodeEndAction.STAY, blocked.endAction(false, false))
    }

    @Test
    fun countdownHonoursDeadlineEvenWhenCallbacksAreDelayed() = runTest {
        val ticks = mutableListOf<Int>()
        var now = 100L
        val job = launch { countDownTo(60_100L, { now }, ticks::add) }
        testScheduler.runCurrent()
        assertFalse(job.isCompleted)
        now = 58_850
        testScheduler.advanceTimeBy(1_001)
        assertEquals(listOf(60, 2), ticks)
        now = 60_150
        testScheduler.advanceUntilIdle()
        assertTrue(job.isCompleted)
        assertEquals(listOf(60, 2), ticks)
    }
}
