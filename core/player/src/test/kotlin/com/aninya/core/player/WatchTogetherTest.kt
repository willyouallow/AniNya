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
    fun `room invitations contain 130 bits and are separate from the public topic`() {
        val generated = WatchTogetherClient.generateRoomCode()
        assertTrue(generated.startsWith("NYA-"))
        assertEquals(30, generated.length)
        assertTrue(WatchTogetherClient.isValidRoomCode(generated))
        assertEquals(generated, WatchTogetherClient.normalizeRoomCode(generated.lowercase()))
        assertFalse(WatchTogetherClient.isValidRoomCode("NYA-4821"))
        assertFalse(WatchTogetherClient.topicForRoomCode(generated).contains(generated))
    }

    @Test
    fun `room rejects wrong keys tampered messages plaintext and replay`() {
        val code = WatchTogetherClient.generateRoomCode()
        val writer = RoomCipher(code)
        val reader = RoomCipher(code)
        val text = "Private chat 🔒"
        val first = writer.seal(text)
        assertFalse(first.contains(text))
        assertFalse(first == writer.seal(text))
        assertEquals(null, reader.open(text))
        assertEquals(null, RoomCipher(WatchTogetherClient.generateRoomCode()).open(first))
        val modified = first.replaceRange(20, 21, if (first[20] == 'A') "B" else "A")
        assertEquals(null, reader.open(modified))
        assertEquals(text, reader.open(first))
        assertEquals(null, reader.open(first))
    }

    @Test
    fun `invite link and drift correction work as expected`() {
        val code = WatchTogetherClient.generateRoomCode()
        val link = WatchTogetherClient.buildInviteLink(code, "shiki:52991", 3)
        assertEquals("aninya://room/$code?animeId=shiki:52991&ep=3", link)

        val fullLink = WatchTogetherClient.buildInviteLink(
            roomCode = code,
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
