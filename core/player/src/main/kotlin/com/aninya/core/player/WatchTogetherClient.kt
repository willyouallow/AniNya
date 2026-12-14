package com.aninya.core.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

@Serializable
enum class SyncPlayEventType {
    JOIN,
    LEAVE,
    STATE,
    REACTION,
    CHAT,
}

@Serializable
data class SyncPlayEvent(
    val type: SyncPlayEventType,
    val senderId: String,
    val nickname: String,
    val animeId: String? = null,
    val episodeNumber: Int? = null,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val emoji: String? = null,
    val text: String? = null,
    val sentAtMs: Long = System.currentTimeMillis(),
)

@Serializable
private data class NtfyStreamLine(
    val event: String = "",
    val message: String? = null,
)

data class WatchTogetherReaction(
    val id: Long = System.nanoTime(),
    val emoji: String,
    val sender: String,
)

data class WatchTogetherChatMessage(
    val id: Long = System.nanoTime(),
    val sender: String,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class WatchTogetherState(
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val roomCode: String? = null,
    val nickname: String = "Отаку",
    val relayBaseUrl: String = DEFAULT_RELAY_URL,
    val peers: Set<String> = emptySet(),
    val peerCount: Int = 0,
    val messages: List<WatchTogetherChatMessage> = emptyList(),
    val lastStatusText: String? = null,
) {
    companion object {
        const val DEFAULT_RELAY_URL = "https://ntfy.sh"
    }
}

/**
 * Клиент совместного просмотра **Watch Together (SyncPlay)** без необходимости поднимать свой сервер:
 * использует открытый HTTPS pub/sub релей (`ntfy.sh` или любой пользовательский ntfy-сервер) поверх `OkHttp`.
 * Синхронизирует Play / Pause / Перемотку / Смену серии + летающие эмодзи-реакции и мини-чат.
 */
class WatchTogetherClient(
    baseOkHttpClient: OkHttpClient? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val ownsFallbackClient = baseOkHttpClient == null
    private val rootClient: OkHttpClient = baseOkHttpClient ?: OkHttpClient()

    private val streamClient: OkHttpClient = rootClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val postClient: OkHttpClient = rootClient.newBuilder()
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    val clientId: String = UUID.randomUUID().toString().take(12)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listenJob: Job? = null

    @Volatile
    private var activeStreamCall: Call? = null

    private val roomGeneration = AtomicLong(0L)
    private val peersById = ConcurrentHashMap<String, String>()

    private val _state = MutableStateFlow(WatchTogetherState())
    val state: StateFlow<WatchTogetherState> = _state.asStateFlow()

    private val _remoteEvents = MutableSharedFlow<SyncPlayEvent>(extraBufferCapacity = 32)
    val remoteEvents: SharedFlow<SyncPlayEvent> = _remoteEvents.asSharedFlow()

    private val _reactions = MutableSharedFlow<WatchTogetherReaction>(extraBufferCapacity = 32)
    val reactions: SharedFlow<WatchTogetherReaction> = _reactions.asSharedFlow()

    fun joinRoom(
        rawCode: String,
        nickname: String,
        animeId: String? = null,
        episodeNumber: Int? = null,
        relayBaseUrl: String = WatchTogetherState.DEFAULT_RELAY_URL,
    ) {
        val code = normalizeRoomCode(rawCode)
        val cleanNick = nickname.trim().ifBlank { "Отаку-${clientId.take(3)}" }
        val cleanRelay = relayBaseUrl.trim().trimEnd('/').ifBlank { WatchTogetherState.DEFAULT_RELAY_URL }

        val topic = topicForRoomCode(code)
        val streamUrl = "$cleanRelay/$topic/json?since=now"
        if (streamUrl.toHttpUrlOrNull() == null) {
            _state.update {
                it.copy(
                    isConnecting = false,
                    isConnected = false,
                    lastStatusText = "Некорректный адрес релея: $cleanRelay",
                )
            }
            return
        }

        leaveRoom(sendNotice = false)
        val myGeneration = roomGeneration.incrementAndGet()
        peersById.clear()
        peersById[clientId] = cleanNick

        _state.update {
            it.copy(
                isConnecting = true,
                isConnected = false,
                roomCode = code,
                nickname = cleanNick,
                relayBaseUrl = cleanRelay,
                peers = snapshotPeerNames(),
                peerCount = peersById.size,
                messages = emptyList(),
                lastStatusText = "Подключение к комнате $code...",
            )
        }

        listenJob = scope.launch {
            while (isActive && roomGeneration.get() == myGeneration) {
                try {
                    val req = Request.Builder()
                        .url(streamUrl)
                        .header("Accept", "application/x-ndjson")
                        .get()
                        .build()

                    val call = streamClient.newCall(req)
                    activeStreamCall = call
                    call.execute().use { resp ->
                        if (roomGeneration.get() != myGeneration) return@use
                        if (!resp.isSuccessful) {
                            _state.update {
                                it.copy(
                                    isConnecting = false,
                                    isConnected = false,
                                    lastStatusText = "Ошибка релея HTTP ${resp.code}",
                                )
                            }
                            delay(3_000L)
                            return@use
                        }
                        _state.update {
                            it.copy(
                                isConnecting = false,
                                isConnected = true,
                                lastStatusText = "В комнате $code",
                            )
                        }
                        sendEventDirect(
                            roomCode = code,
                            relayUrl = cleanRelay,
                            event = SyncPlayEvent(
                                type = SyncPlayEventType.JOIN,
                                senderId = clientId,
                                nickname = cleanNick,
                                animeId = animeId,
                                episodeNumber = episodeNumber,
                            ),
                        )

                        val reader = BufferedReader(InputStreamReader(resp.body.byteStream()))
                        while (isActive && roomGeneration.get() == myGeneration) {
                            val line = reader.readLine() ?: break
                            if (line.isBlank()) continue
                            handleIncomingLine(line, myGeneration)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    if (isActive && roomGeneration.get() == myGeneration) {
                        _state.update {
                            it.copy(
                                isConnected = false,
                                isConnecting = true,
                                lastStatusText = "Переподключение к $code...",
                            )
                        }
                        delay(2_500L)
                    }
                } finally {
                    if (roomGeneration.get() == myGeneration) {
                        activeStreamCall = null
                    }
                }
            }
        }
    }

    fun leaveRoom(sendNotice: Boolean = true) {
        val current = _state.value
        val prevCode = current.roomCode
        val prevRelay = current.relayBaseUrl
        val prevNick = current.nickname
        val wasConnected = current.isConnected

        roomGeneration.incrementAndGet()
        activeStreamCall?.cancel()
        activeStreamCall = null
        listenJob?.cancel()
        listenJob = null
        peersById.clear()

        _state.update {
            it.copy(
                isConnected = false,
                isConnecting = false,
                roomCode = null,
                peers = emptySet(),
                peerCount = 0,
                lastStatusText = null,
            )
        }

        // Отправляем LEAVE асинхронно поверх OkHttp enqueue, чтобы он дошёл даже после release()/scope.cancel().
        if (sendNotice && prevCode != null && wasConnected) {
            enqueueEventAsync(
                roomCode = prevCode,
                relayUrl = prevRelay,
                event = SyncPlayEvent(
                    type = SyncPlayEventType.LEAVE,
                    senderId = clientId,
                    nickname = prevNick,
                ),
            )
        }
    }

    fun broadcastPlaybackState(
        animeId: String?,
        episodeNumber: Int?,
        positionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float = 1.0f,
    ) {
        val st = _state.value
        val code = st.roomCode ?: return
        if (!st.isConnected) return
        val relay = st.relayBaseUrl
        scope.launch {
            sendEventDirect(
                roomCode = code,
                relayUrl = relay,
                event = SyncPlayEvent(
                    type = SyncPlayEventType.STATE,
                    senderId = clientId,
                    nickname = st.nickname,
                    animeId = animeId,
                    episodeNumber = episodeNumber,
                    positionMs = positionMs,
                    isPlaying = isPlaying,
                    playbackSpeed = playbackSpeed,
                ),
            )
        }
    }

    fun sendReaction(emoji: String) {
        val st = _state.value
        val code = st.roomCode ?: return
        if (!st.isConnected) return
        val relay = st.relayBaseUrl
        _reactions.tryEmit(WatchTogetherReaction(emoji = emoji, sender = st.nickname))
        scope.launch {
            sendEventDirect(
                roomCode = code,
                relayUrl = relay,
                event = SyncPlayEvent(
                    type = SyncPlayEventType.REACTION,
                    senderId = clientId,
                    nickname = st.nickname,
                    emoji = emoji,
                ),
            )
        }
    }

    fun sendChatMessage(text: String) {
        val trimmed = text.trim()
        val st = _state.value
        val code = st.roomCode ?: return
        if (trimmed.isEmpty() || !st.isConnected) return
        val relay = st.relayBaseUrl
        appendChat(st.nickname, trimmed)
        scope.launch {
            sendEventDirect(
                roomCode = code,
                relayUrl = relay,
                event = SyncPlayEvent(
                    type = SyncPlayEventType.CHAT,
                    senderId = clientId,
                    nickname = st.nickname,
                    text = trimmed,
                ),
            )
        }
    }

    fun release() {
        leaveRoom(sendNotice = true)
        scope.cancel()
        if (ownsFallbackClient) {
            runCatching {
                rootClient.dispatcher.executorService.shutdown()
                rootClient.connectionPool.evictAll()
            }
        }
    }

    private fun handleIncomingLine(rawLine: String, expectedGeneration: Long) {
        if (roomGeneration.get() != expectedGeneration) return
        val ntfy = runCatching { json.decodeFromString<NtfyStreamLine>(rawLine) }.getOrNull() ?: return
        if (ntfy.event != "message") return
        val payload = ntfy.message ?: return
        val event = runCatching { json.decodeFromString<SyncPlayEvent>(payload) }.getOrNull() ?: return
        if (event.senderId == clientId) return

        when (event.type) {
            SyncPlayEventType.JOIN -> {
                peersById[event.senderId] = event.nickname
                _state.update {
                    it.copy(
                        peers = snapshotPeerNames(),
                        peerCount = peersById.size,
                        lastStatusText = "${event.nickname} подключился(ась)",
                    )
                }
                _remoteEvents.tryEmit(event)
            }
            SyncPlayEventType.LEAVE -> {
                peersById.remove(event.senderId)
                _state.update {
                    it.copy(
                        peers = snapshotPeerNames(),
                        peerCount = peersById.size,
                        lastStatusText = "${event.nickname} вышел(а)",
                    )
                }
            }
            SyncPlayEventType.STATE -> {
                peersById[event.senderId] = event.nickname
                _state.update { it.copy(peers = snapshotPeerNames(), peerCount = peersById.size) }
                _remoteEvents.tryEmit(event)
            }
            SyncPlayEventType.REACTION -> {
                val em = event.emoji ?: return
                peersById[event.senderId] = event.nickname
                _state.update { it.copy(peers = snapshotPeerNames(), peerCount = peersById.size) }
                _reactions.tryEmit(WatchTogetherReaction(emoji = em, sender = event.nickname))
            }
            SyncPlayEventType.CHAT -> {
                val msg = event.text?.takeIf { it.isNotBlank() } ?: return
                peersById[event.senderId] = event.nickname
                _state.update { it.copy(peers = snapshotPeerNames(), peerCount = peersById.size) }
                appendChat(event.nickname, msg)
            }
        }
    }

    private fun snapshotPeerNames(): Set<String> {
        val counts = mutableMapOf<String, Int>()
        return peersById.entries.map { (_, nick) ->
            val n = (counts[nick] ?: 0) + 1
            counts[nick] = n
            if (n == 1) nick else "$nick #$n"
        }.toSet()
    }

    private fun appendChat(sender: String, text: String) {
        _state.update { st ->
            val updated = (st.messages + WatchTogetherChatMessage(sender = sender, text = text)).takeLast(25)
            st.copy(messages = updated)
        }
    }

    private fun buildEventRequest(roomCode: String, relayUrl: String, event: SyncPlayEvent): Request? {
        val topic = topicForRoomCode(roomCode)
        val url = "$relayUrl/$topic"
        if (url.toHttpUrlOrNull() == null) return null
        val body = json.encodeToString(event).toRequestBody("text/plain; charset=utf-8".toMediaType())
        return runCatching {
            Request.Builder()
                .url(url)
                .header("X-Cache", "no")
                .post(body)
                .build()
        }.getOrNull()
    }

    private fun sendEventDirect(roomCode: String, relayUrl: String, event: SyncPlayEvent) {
        val req = buildEventRequest(roomCode, relayUrl, event) ?: return
        runCatching { postClient.newCall(req).execute().close() }
    }

    private fun enqueueEventAsync(roomCode: String, relayUrl: String, event: SyncPlayEvent) {
        val req = buildEventRequest(roomCode, relayUrl, event) ?: return
        runCatching {
            postClient.newCall(req).enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) = Unit
                    override fun onResponse(call: Call, response: Response) {
                        response.close()
                    }
                },
            )
        }
    }

    companion object {
        private val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        fun generateRoomCode(): String {
            val suffix = (1..4).map { CODE_CHARS.random() }.joinToString("")
            return "NYA-$suffix"
        }

        fun normalizeRoomCode(raw: String): String {
            val clean = raw.uppercase().replace(Regex("""[^A-Z0-9]"""), "")
            return when {
                clean.startsWith("NYA") && clean.length > 3 -> "NYA-${clean.drop(3).take(6)}"
                clean.isBlank() -> generateRoomCode()
                else -> "NYA-${clean.take(6)}"
            }
        }

        fun topicForRoomCode(roomCode: String): String =
            "aninya-sync-v1-${normalizeRoomCode(roomCode).lowercase()}"

        private fun encodeQueryValue(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("%3A", ":")

        fun buildInviteLink(
            roomCode: String,
            animeId: String?,
            episodeNumber: Int?,
            providerId: String? = null,
            voiceover: String? = null,
        ): String {
            val code = normalizeRoomCode(roomCode)
            val params = buildList {
                if (!animeId.isNullOrBlank()) add("animeId=${encodeQueryValue(animeId)}")
                if (episodeNumber != null && episodeNumber > 0) add("ep=$episodeNumber")
                if (!providerId.isNullOrBlank()) add("provider=${encodeQueryValue(providerId)}")
                if (!voiceover.isNullOrBlank()) add("voice=${encodeQueryValue(voiceover)}")
            }
            return if (params.isEmpty()) "aninya://room/$code" else "aninya://room/$code?${params.joinToString("&")}"
        }

        fun shouldCorrectDrift(
            localPositionMs: Long,
            remotePositionMs: Long,
            thresholdMs: Long = 2_000L,
        ): Boolean = abs(localPositionMs - remotePositionMs) >= thresholdMs
    }
}
