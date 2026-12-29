package com.aninya.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamHeadersTest {
    @Test
    fun onlySafeHeaderPairsReachTheNativePlayer() {
        assertTrue(validStreamHeader("user-agent", "AniNya/1.0"))
        assertTrue(validStreamHeader("Accept", "audio/mp4, video/mp4"))
        assertFalse(validStreamHeader("Bad: Key", "text"))
        assertFalse(validStreamHeader("Cookie\r\nX", "text"))
        assertFalse(validStreamHeader("User-Agent", "first\nsecond"))
        assertFalse(validStreamHeader("Referer", "test\u0000more"))
    }

    @Test
    fun onlyStatusSurvivesNativeHttpErrors() {
        assertEquals("HTTP 403", httpFailureCode("HTTP error 403 Forbidden https://example.invalid/?access=private"))
        assertEquals("HTTP 500", httpFailureCode("request failed HTTP/1.1 500 - token"))
        assertNull(httpFailureCode("failed /data/user/path/404"))
        assertNull(httpFailureCode("HTTP 200"))
    }
}
