package com.aninya.core.player

import com.aninya.core.model.VideoStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoderSelectionTest {
    @Test
    fun requireSurfaceAndSufficientResolutionForMediaCodec() {
        val stream = VideoStream("local", "720p", "test", "v")
        assertTrue(hardwareDecodeAllowed(true, stream.declaredHeight()))
        assertFalse(hardwareDecodeAllowed(false, stream.declaredHeight()))
        assertEquals(720, stream.copy(quality = "1280x720").declaredHeight())
        assertEquals(0, stream.copy(quality = "Auto").declaredHeight())
        for (height in listOf(0, 64, 144)) {
            val saved = stream.copy(quality = "Офлайн", offlineQuality = "${height}p")
            assertEquals(height, saved.declaredHeight())
            assertFalse(hardwareDecodeAllowed(true, saved.declaredHeight()))
        }
        assertTrue(hardwareDecodeAllowed(true, 240))
    }
}
