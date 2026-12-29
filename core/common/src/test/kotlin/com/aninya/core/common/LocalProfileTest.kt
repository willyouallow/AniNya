package com.aninya.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LocalProfileTest {
    @Test
    fun originalProfileKeepsStorageAndOthersCannotShareInstancesOrPaths() {
        val original = LocalProfile("main", "A")
        val second = LocalProfile(UUID.randomUUID().toString(), "B")
        for (base in listOf("aninya.db", "downloads", "tokens", "work")) {
            assertEquals(base, original.scopedName(base))
            assertTrue(original.scopedName(base) != second.scopedName(base))
        }
        val files = java.io.File("testFiles")
        assertEquals(java.io.File(files, "downloads"), original.downloadDirectory(files))
        assertEquals(java.io.File(files, "downloads/profiles/${second.id}"), second.downloadDirectory(files))
        val state = original.shared(Any::class.java) { Any() }
        assertSame(state, original.shared(Any::class.java) { Any() })
        assertNotSame(state, second.shared(Any::class.java) { Any() })
        assertTrue(runCatching { LocalProfile("../test", "C") }.isFailure)
    }
}
