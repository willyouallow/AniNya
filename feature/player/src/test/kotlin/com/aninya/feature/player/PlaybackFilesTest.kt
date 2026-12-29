package com.aninya.feature.player

import com.aninya.core.model.VideoStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFilesTest {
    private val first = PlaybackFile("A", 1, VideoStream(
        "/a/playlist.m3u8", "720", "p", "v", offlineQuality = "720", offlineWorkId = "one",
    ))
    private val next = first.copy(episode = 2, stream = first.stream.copy(url = "/b/playlist.m3u8"))

    @Test
    fun selectionAloneDoesNotReleaseSegmentsOrAttributeProgressToTheNextEpisode() = runTest {
        val deleted = mutableListOf<PlaybackFile>()
        val files = PlaybackFiles { file, saved -> launch { if (saved.await()) deleted += file } }
        files.attach()
        files.ready(first)
        val saving = CompletableDeferred<Boolean>()
        files.saving(first, true, saving)
        assertFalse(files.isPlaying(next))
        files.saving(next, false, CompletableDeferred(true))
        assertTrue(deleted.isEmpty())
        files.ready(next)
        testScheduler.runCurrent()
        assertTrue(deleted.isEmpty())
        saving.complete(true)
        testScheduler.runCurrent()
        assertEquals(listOf(first), deleted)
        files.saving(next, true, CompletableDeferred(false))
        files.detach()
        files.clear()
        testScheduler.runCurrent()
        assertEquals(listOf(first), deleted)
    }

    @Test
    fun rotationKeepsTheFileUntilBothTheEngineAndViewModelAreReleased() {
        for (clearFirst in listOf(false, true)) {
            val removed = mutableListOf<PlaybackFile>()
            val files = PlaybackFiles { file, _ -> removed += file }
            files.attach()
            files.ready(first)
            files.saving(first, true, CompletableDeferred(true))
            files.detach()
            files.attach()
            files.ready(first)
            if (clearFirst) files.clear() else files.detach()
            assertTrue(removed.isEmpty())
            if (clearFirst) files.detach() else files.clear()
            assertEquals(listOf(first), removed)
        }
    }

    @Test
    fun rewindingBelowThresholdAndStreamingDoNotDeleteLocalCopies() {
        val files = PlaybackFiles { _, _ -> error("unexpected deletion") }
        files.attach()
        files.ready(first)
        files.saving(first, true, CompletableDeferred(true))
        files.saving(first, false, CompletableDeferred(true))
        val online = next.copy(stream = next.stream.copy(url = "https://example.invalid", offlineQuality = null))
        files.ready(online)
        files.saving(online, true, CompletableDeferred(true))
        files.detach()
        files.clear()
    }
}
