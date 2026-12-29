package com.aninya.core.player

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Pipe
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomRelayTest {
    @Test
    fun twoClientsExchangePlaybackAndChatOverAnOpaqueRelay() = runBlocking {
        val code = WatchTogetherClient.generateRoomCode()
        val relay = "https://example.invalid/relay"
        val topic = WatchTogetherClient.topicForRoomCode(code)
        val streams = CopyOnWriteArrayList<Pipe>()
        val traffic = CopyOnWriteArrayList<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            if (request.method == "GET") {
                assertEquals("/relay/$topic/json", path)
                val pipe = Pipe(65_536L)
                streams += pipe
                response.body(pipe.source.buffer().asResponseBody())
            } else {
                assertEquals("POST", request.method)
                assertEquals("/relay/$topic", path)
                assertEquals("no", request.header("X-Cache"))
                val opaque = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                traffic += opaque
                val line = """{"event":"message","message":"$opaque"}""" + "\n"
                // A duplicated delivery must not cause two chat entries.
                synchronized(streams) {
                    for (stream in streams) {
                        val bytes = Buffer().writeUtf8(line).writeUtf8(line)
                        stream.sink.write(bytes, bytes.size)
                    }
                }
                response.body("".toResponseBody())
            }.build()
        }.build()
        val host = WatchTogetherClient(http)
        val guest = WatchTogetherClient(http)
        try {
            withTimeout(10_000) {
                host.joinRoom(code, "host", relayBaseUrl = relay)
                host.state.first { it.isConnected }
                guest.joinRoom(code, "guest", relayBaseUrl = relay)
                host.state.first { it.peerCount == 2 }
                val state = async(start = CoroutineStart.UNDISPATCHED) {
                    guest.remoteEvents.first { it.type == SyncPlayEventType.STATE }
                }
                host.broadcastPlaybackState("shiki:17", 3, 4250L, true, 1.25f)
                val received = state.await()
                assertEquals("shiki:17", received.animeId)
                assertEquals(3, received.episodeNumber)
                assertEquals(4250L, received.positionMs)
                assertTrue(received.isPlaying)
                assertEquals(1.25f, received.playbackSpeed, 0f)
                guest.sendChatMessage("fixture message")
                guest.sendChatMessage("next message")
                val messages = host.state.first { it.messages.lastOrNull()?.text == "next message" }.messages
                assertEquals(listOf("fixture message", "next message"), messages.map { it.text })
                assertTrue(traffic.size >= 5)
                for (line in traffic) {
                    assertFalse(line.contains("fixture message"))
                    assertFalse(line.contains(code))
                    assertFalse(line.contains("shiki:17"))
                }
                // Refuse credentials and plaintext endpoints without disrupting the active room.
                for (badRelay in listOf("http://example.invalid", "https://user:password@example.invalid")) {
                    guest.joinRoom(code, "guest", relayBaseUrl = badRelay)
                    assertTrue(guest.state.value.isConnected)
                    assertEquals(relay, guest.state.value.relayBaseUrl)
                    assertFalse(guest.state.value.lastStatusText.orEmpty().contains("password"))
                }
                guest.leaveRoom()
                host.state.first { it.peerCount == 1 }
            }
            Unit
        } finally {
            host.leaveRoom(sendNotice = false)
            guest.leaveRoom(sendNotice = false)
            streams.forEach { it.cancel() }
            host.release()
            guest.release()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }
}
