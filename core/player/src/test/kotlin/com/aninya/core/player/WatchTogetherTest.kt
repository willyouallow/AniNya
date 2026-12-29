package com.aninya.core.player

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
            isHost = true,
            hostOnlyControl = true,
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<SyncPlayEvent>(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun `AES-256-GCM room payload encryption round-trips and rejects wrong key or tampering`() {
        val plain = """{"type":"CHAT","senderId":"u1","nickname":"Fern","text":"Привет!"}"""
        val code = WatchTogetherClient.generateRoomCode()
        val sender = RoomCipher(code)
        val receiver = RoomCipher(code.lowercase())
        val first = sender.seal(plain)
        val second = sender.seal(plain)
        assertNotEquals(first, second)
        assertEquals(plain, receiver.open(first))
        assertEquals(plain, receiver.open(second))
        assertNull(RoomCipher(WatchTogetherClient.generateRoomCode()).open(first))
        assertNull(receiver.open(first))
    }

    @Test
    fun `transit latency compensation, backoff and input length caps work properly`() {
        val playingEv = SyncPlayEvent(
            type = SyncPlayEventType.STATE,
            senderId = "u1",
            nickname = "Host",
            positionMs = 60_000L,
            isPlaying = true,
            playbackSpeed = 1.5f,
            sentAtMs = 1_000_000L,
        )
        // Задержка доставки 1000ms при скорости 1.5x => +1500ms
        assertEquals(61_500L, WatchTogetherClient.compensatePositionMs(playingEv, nowMs = 1_001_000L))
        // При паузе позиция не сдвигается
        assertEquals(60_000L, WatchTogetherClient.compensatePositionMs(playingEv.copy(isPlaying = false), nowMs = 1_002_000L))

        assertEquals(1_000L, WatchTogetherClient.computeBackoffDelayMs(attempt = 0, jitterFraction = 0.0))
        assertEquals(2_000L, WatchTogetherClient.computeBackoffDelayMs(attempt = 1, jitterFraction = 0.0))
        assertEquals(4_000L, WatchTogetherClient.computeBackoffDelayMs(attempt = 2, jitterFraction = 0.0))
        assertEquals(30_000L, WatchTogetherClient.computeBackoffDelayMs(attempt = 6, jitterFraction = 0.5))

        assertEquals(32, WatchTogetherClient.sanitizeNickname("a".repeat(60)).length)
        assertEquals(240, WatchTogetherClient.sanitizeChatText("x".repeat(400)).length)
    }
}
