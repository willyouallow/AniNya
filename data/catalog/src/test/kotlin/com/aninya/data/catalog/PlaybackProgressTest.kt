package com.aninya.data.catalog

import com.aninya.core.database.entity.EpisodeProgressEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProgressTest {
    private fun save(old: EpisodeProgressEntity?, position: Long, repeat: Boolean = false) =
        playbackProgress(old, "title", 1, position, 60_000, "p", "v", position >= 51_000, 3, repeat, 123)

    @Test
    fun crossingThresholdAgainAfterSeekingDoesNotCountAsAnotherSession() {
        val watched = save(null, 52_000)
        val seek = save(watched, 49_000)
        assertTrue(seek.isWatched)
        assertFalse(seek.rewatching)
        assertEquals(0, save(seek, 59_000).repeatCount)
    }

    @Test
    fun completedRepeatCountsOnlyOnceAndKeepsTheNextAvailableNumber() {
        val watching = save(save(null, 60_000), 10_000, repeat = true)
        assertTrue(watching.rewatching)
        val complete = save(watching, 55_000, repeat = true)
        assertFalse(complete.rewatching)
        assertEquals(1, save(complete, 60_000).repeatCount)
        assertEquals(3, complete.nextEpisodeNumber)
    }

    @Test
    fun bulkMarkPreservesHistoryAndKnownDuration() {
        val finished = save(null, 59_000).copy(showInHistory = false, repeatCount = 2)
        assertNull(markEpisodeWatched(finished, "title", 1, "other", "other", 456))
        val partial = save(null, 4_000).copy(showInHistory = false)
        val marked = requireNotNull(markEpisodeWatched(partial, "title", 1, "other", "other", 456))
        assertTrue(marked.isWatched)
        assertFalse(marked.showInHistory)
        assertEquals(60_000L, marked.positionMs)
        assertEquals("v", marked.lastVoiceover)
        assertEquals(0L, markEpisodeWatched(null, "title", 1, "other", "other", 456)?.durationMs)
    }
}
