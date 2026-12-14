package com.aninya.core.player

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchTogetherTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `room code generation and normalization follow NYA-XXXX format`() {
        val generated = WatchTogetherClient.generateRoomCode()
        assertTrue(generated.startsWith("NYA-"))
        assertEquals(8, generated.length)

        assertEquals("NYA-4821", WatchTogetherClient.normalizeRoomCode("nya 4821"))
        assertEquals("NYA-ABCD", WatchTogetherClient.normalizeRoomCode("abcd"))
        assertEquals("aninya-sync-v1-nya-4821", WatchTogetherClient.topicForRoomCode("NYA-4821"))
    }

    @Test
    fun `invite link and drift correction work as expected`() {
        val link = WatchTogetherClient.buildInviteLink("nya-9912", "shiki:52991", 3)
        assertEquals("aninya://room/NYA-9912?animeId=shiki:52991&ep=3", link)

        val fullLink = WatchTogetherClient.buildInviteLink(
            roomCode = "nya-9912",
            animeId = "shiki:52991",
            episodeNumber = 3,
            providerId = "aniyomi:ru.kodik",
            voiceover = "Dream Cast",
        )
        assertTrue(fullLink.contains("provider=aniyomi:ru.kodik"))
        assertTrue(fullLink.contains("voice=Dream+Cast"))

        assertFalse(WatchTogetherClient.shouldCorrectDrift(10_000L, 11_200L))
        assertTrue(WatchTogetherClient.shouldCorrectDrift(10_000L, 12_500L))
    }

    @Test
    fun `SyncPlayEvent JSON round-trip preserves state and reaction fields`() {
        val original = SyncPlayEvent(
            type = SyncPlayEventType.STATE,
            senderId = "abc123",
            nickname = "Frieren",
            animeId = "shiki:52991",
            episodeNumber = 4,
            positionMs = 142_000L,
            isPlaying = true,
            playbackSpeed = 1.25f,
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<SyncPlayEvent>(encoded)
        assertEquals(original, decoded)
    }
}
