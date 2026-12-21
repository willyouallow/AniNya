package com.aninya.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppDiagnosticsLogTest {

    @Before
    fun setUp() {
        AppDiagnosticsLog.clear()
    }

    @Test
    fun `ring buffer enforces 200 entry limit`() {
        repeat(240) { idx ->
            AppDiagnosticsLog.info("Test", "msg-$idx")
        }
        val entries = AppDiagnosticsLog.entries.value
        assertEquals(200, entries.size)
        assertEquals("msg-40", entries.first().message)
        assertEquals("msg-239", entries.last().message)
    }

    @Test
    fun `redacts bearer tokens, basic auth, passwords, cookies, and url credentials`() {
        val raw = "Authorization: Bearer super_secret_token_123 | Basic dXNlcjpwYXNz | " +
            "https://alice:hunter2@webdav.example.com/backup | password=mySecret99 | Cookie: sid=abc123"
        val sanitized = AppDiagnosticsLog.redactSecrets(raw)

        assertFalse(sanitized.contains("super_secret_token_123"))
        assertFalse(sanitized.contains("dXNlcjpwYXNz"))
        assertFalse(sanitized.contains("hunter2"))
        assertFalse(sanitized.contains("mySecret99"))
        assertFalse(sanitized.contains("sid=abc123"))
        assertTrue(sanitized.contains("<REDACTED>"))
    }
}
