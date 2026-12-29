package com.aninya.core.player

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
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
import java.io.IOException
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
    val isHost: Boolean = false,
    val hostOnlyControl: Boolean? = null,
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
    val isHost: Boolean = false,
    val hostId: String? = null,
    val hostOnlyControl: Boolean = false,
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val roomCode: String? = null,
    val nickname: String = appText(TextRes.string.aninya_otaku),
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
        .followRedirects(false)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val postClient: OkHttpClient = rootClient.newBuilder()
        .followRedirects(false)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    val clientId: String = UUID.randomUUID().toString().take(12)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val outgoing = Dispatchers.IO.limitedParallelism(1)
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

    @Synchronized
    fun joinRoom(
        rawCode: String,
        nickname: String,
        animeId: String? = null,
        episodeNumber: Int? = null,
        relayBaseUrl: String = WatchTogetherState.DEFAULT_RELAY_URL,
        isHost: Boolean = false,
        hostOnlyControl: Boolean = false,
    ) {
        val code = normalizeRoomCode(rawCode)
        val cleanNick = sanitizeNickname(nickname, appText(TextRes.string.aninya_otaku_156, clientId.take(3)))
        val cleanRelay = relayBaseUrl.trim().trimEnd('/').ifBlank { WatchTogetherState.DEFAULT_RELAY_URL }

        if (!isValidRoomCode(code)) {
            _state.update { it.copy(lastStatusText = appText(TextRes.string.aninya_a_new_private_room_code_is_required)) }
            return
        }
        val roomCipher = RoomCipher(code)
        val topic = roomCipher.topic
        val streamUrl = "$cleanRelay/$topic/json?since=now"
        val relay = cleanRelay.toHttpUrlOrNull()
        if (relay == null || !relay.isHttps || relay.username.isNotEmpty() || relay.password.isNotEmpty() ||
            relay.query != null || relay.fragment != null
        ) {
            _state.update { it.copy(lastStatusText = appText(TextRes.string.aninya_invalid_relay_address)) }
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
                isHost = isHost,
                hostId = if (isHost) clientId else null,
                hostOnlyControl = isHost && hostOnlyControl,
                nickname = cleanNick,
                relayBaseUrl = cleanRelay,
                peers = snapshotPeerNames(),
                peerCount = peersById.size,
                messages = emptyList(),
                lastStatusText = appText(TextRes.string.aninya_connecting_to_room),
            )
        }

        listenJob = scope.launch {
            var attempt = 0
            while (isActive && roomGeneration.get() == myGeneration) {
                try {
                    val req = Request.Builder()
                        .url(streamUrl)
                        .header("Accept", "application/x-ndjson")
                        .get()
                        .build()

                    val call = streamClient.newCall(req)
                    synchronized(this@WatchTogetherClient) {
                        if (roomGeneration.get() != myGeneration) return@launch
                        activeStreamCall = call
                    }
                    call.execute().use { resp ->
                        if (roomGeneration.get() != myGeneration) return@use
                        if (!resp.isSuccessful) {
                            _state.update {
                                it.copy(
                                    isConnecting = false,
                                    isConnected = false,
                                    lastStatusText = appText(TextRes.string.aninya_relay_returned_http, resp.code),
                                )
                            }
                            delay(computeBackoffDelayMs(attempt++))
                            return@use
                        }
                        _state.update {
                            it.copy(
                                isConnecting = false,
                                isConnected = true,
                                lastStatusText = appText(TextRes.string.aninya_connected_to_private_room),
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

                        val reader = resp.body.source()
                        while (isActive && roomGeneration.get() == myGeneration) {
                            // Bound allocation and route both EOF and truncated lines through reconnect backoff.
                            val line = reader.readUtf8LineStrict(limit = 16_384L)
                            if (line.isBlank()) continue
                            attempt = 0
                            handleIncomingLine(line, myGeneration, roomCipher)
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
                                lastStatusText = appText(TextRes.string.aninya_reconnecting_to),
                            )
                        }
                        delay(computeBackoffDelayMs(attempt++))
                    }
                } finally {
                    synchronized(this@WatchTogetherClient) {
                        if (roomGeneration.get() == myGeneration) activeStreamCall = null
                    }
                }
            }
        }
    }

    @Synchronized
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
                roomCode = null, isHost = false, hostId = null, hostOnlyControl = false, messages = emptyList(),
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

    fun setHostOnlyControl(enabled: Boolean) {
        val current = _state.value
        val code = current.roomCode ?: return
        if (!current.isHost) return
        _state.update { it.copy(hostOnlyControl = enabled) }
        enqueueEventAsync(code, current.relayBaseUrl, SyncPlayEvent(
            type = SyncPlayEventType.JOIN, senderId = clientId, nickname = current.nickname,
            isHost = true, hostOnlyControl = enabled,
        ))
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
        if (!st.isConnected || (st.hostOnlyControl && !st.isHost)) return
        val relay = st.relayBaseUrl
        val generation = roomGeneration.get()
        scope.launch(outgoing) {
            if (roomGeneration.get() != generation || _state.value.roomCode != code) return@launch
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
        val generation = roomGeneration.get()
        scope.launch(outgoing) {
            if (roomGeneration.get() != generation || _state.value.roomCode != code) return@launch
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
        val trimmed = sanitizeChatText(text)
        val st = _state.value
        val code = st.roomCode ?: return
        if (trimmed.isEmpty() || !st.isConnected) return
        val relay = st.relayBaseUrl
        appendChat(st.nickname, trimmed)
        val generation = roomGeneration.get()
        scope.launch(outgoing) {
            if (roomGeneration.get() != generation || _state.value.roomCode != code) return@launch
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

    @Synchronized
    private fun handleIncomingLine(rawLine: String, expectedGeneration: Long, cipher: RoomCipher) {
        if (roomGeneration.get() != expectedGeneration) return
        val ntfy = runCatching { json.decodeFromString<NtfyStreamLine>(rawLine) }.getOrNull() ?: return
        if (ntfy.event != "message") return
        val payload = cipher.open(ntfy.message ?: return) ?: return
        val event = runCatching { json.decodeFromString<SyncPlayEvent>(payload) }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        if (event.senderId == clientId || event.sentAtMs !in (now - 120_000L)..(now + 120_000L)) return
        if (event.senderId.length !in 1..64 || event.nickname.length > 48 || event.positionMs < 0 ||
            event.playbackSpeed !in 0.1f..5f || (event.text?.length ?: 0) > 480) return

        val current = _state.value
        if (event.isHost && !current.isHost && (current.hostId == null || current.hostId == event.senderId)) {
            _state.update { it.copy(hostId = event.senderId, hostOnlyControl = event.hostOnlyControl ?: it.hostOnlyControl) }
        }
        if (event.type == SyncPlayEventType.STATE && _state.value.hostOnlyControl &&
            event.senderId != _state.value.hostId) return
        if (event.type == SyncPlayEventType.LEAVE && current.hostId == event.senderId) {
            _state.update { it.copy(hostId = null, hostOnlyControl = false) }
        }

        when (event.type) {
            SyncPlayEventType.JOIN -> {
                peersById[event.senderId] = event.nickname
                _state.update {
                    it.copy(
                        peers = snapshotPeerNames(),
                        peerCount = peersById.size,
                        lastStatusText = appText(TextRes.string.aninya_joined, event.nickname),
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
                        lastStatusText = appText(TextRes.string.aninya_left, event.nickname),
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
        if (url.toHttpUrlOrNull()?.isHttps != true) return null
        val current = _state.value
        val outgoingEvent = if (current.isHost && roomCode == current.roomCode) {
            event.copy(isHost = true, hostOnlyControl = current.hostOnlyControl)
        } else event
        val body = RoomCipher(roomCode).seal(json.encodeToString(outgoingEvent)).toRequestBody("text/plain; charset=utf-8".toMediaType())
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
        const val MAX_CHAT_LENGTH = 240
        const val MAX_NICKNAME_LENGTH = 32
        private const val MAX_TRANSIT_COMPENSATION_MS = 5_000L
        fun sanitizeNickname(raw: String, fallback: String = "Отаку"): String =
            raw.replace("\r", " ").replace("\n", " ").trim().take(MAX_NICKNAME_LENGTH).ifBlank { fallback }

        fun sanitizeChatText(raw: String): String =
            raw.replace("\r", " ").replace("\n", " ").trim().take(MAX_CHAT_LENGTH)

        internal fun computeBackoffDelayMs(attempt: Int, jitterFraction: Double = kotlin.random.Random.nextDouble()): Long {
            val expMs = (1_000L shl attempt.coerceIn(0, 5)).coerceAtMost(30_000L)
            val maxJitter = (expMs / 4L).coerceAtLeast(250L)
            val jitter = (maxJitter * jitterFraction.coerceIn(0.0, 1.0)).toLong()
            return (expMs + jitter).coerceAtMost(30_000L)
        }

        fun compensatePositionMs(
            event: SyncPlayEvent,
            nowMs: Long = System.currentTimeMillis(),
        ): Long {
            if (!event.isPlaying) return event.positionMs.coerceAtLeast(0L)
            val transitMs = (nowMs - event.sentAtMs).coerceIn(0L, MAX_TRANSIT_COMPENSATION_MS)
            val speed = event.playbackSpeed.coerceIn(0.25f, 3.0f)
            return (event.positionMs + (transitMs * speed).toLong()).coerceAtLeast(0L)
        }

        private val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

        private val random = java.security.SecureRandom()

        fun generateRoomCode(): String = "NYA-" + buildString {
            repeat(26) { append(CODE_CHARS[random.nextInt(CODE_CHARS.length)]) }
        }

        fun normalizeRoomCode(raw: String): String {
            val clean = raw.trim().uppercase().replace("-", "").replace(" ", "")
            return "NYA-" + if (clean.length == 26) clean else clean.removePrefix("NYA")
        }

        fun isValidRoomCode(raw: String): Boolean {
            val key = normalizeRoomCode(raw).removePrefix("NYA-")
            return key.length == 26 && key.all { it in CODE_CHARS }
        }

        fun topicForRoomCode(roomCode: String): String = RoomCipher(roomCode).topic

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
                if (episodeNumber != null) add("ep=$episodeNumber")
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
