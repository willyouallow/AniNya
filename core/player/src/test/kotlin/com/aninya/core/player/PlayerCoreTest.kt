package com.aninya.core.player

import com.aninya.core.model.Anime4kPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerCoreTest {

    @Test
    fun `anime4k shader chains match presets`() {
        assertTrue(Anime4kShaderManager.shaderFilesFor(Anime4kPreset.OFF).isEmpty())
        assertEquals(2, Anime4kShaderManager.shaderFilesFor(Anime4kPreset.FAST).size)
        assertEquals(6, Anime4kShaderManager.shaderFilesFor(Anime4kPreset.BALANCED).size)
        assertEquals(7, Anime4kShaderManager.shaderFilesFor(Anime4kPreset.HIGH).size)
    }

    @Test
    fun `media track formats label cleanly`() {
        val trackWithTitle = MediaTrack(1, TrackType.SUBTITLE, "Русские (ASS)", "rus", true)
        assertEquals("Русские (ASS) (RUS)", trackWithTitle.displayLabel)

        val fallbackAudio = MediaTrack(2, TrackType.AUDIO, null, "jpn", false)
        assertEquals("JPN", fallbackAudio.displayLabel)

        val bareTrack = MediaTrack(3, TrackType.AUDIO, null, null, false)
        assertEquals("Дорожка #3", bareTrack.displayLabel)
    }
}
