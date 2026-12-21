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
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.random.Random

@Serializable
enum class SyncPlayEventType {
    JOIN,
    LEAVE,
    STATE,
    REACTION,
    CHAT,
    HEARTBEAT,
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
    val isHost: Boolean = false,
    val hostOnlyControl: Boolean? = null,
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
    val isHost: Boolean = false,
    val hostId: String? = null,
    val hostOnlyControl: Boolean = false,
    val peers: Set<String> = emptySet(),
    val peerCount: Int = 0,
    val messages: List<WatchTogetherChatMessage> = emptyList(),
    val lastStatusText: String? = null,
) {
    companion object {
        const val DEFAULT_RELAY_URL = "https://ntfy.sh"
    }
}

private data class PeerEntry(
    val nickname: String,
    val lastSeenMs: Long,
)

/**
 * Клиент совместного просмотра **Watch Together v2 (SyncPlay)** без своего сервера:
 * использует HTTPS pub/sub релей (`ntfy.sh` или пользовательский HTTPS ntfy-сервер) поверх `OkHttp`
 * со сквозным шифрованием комнаты **AES-256-GCM** (`enc2:<iv>:<ciphertext>`),
 * компенсацией сетевой задержки по `sentAtMs`, режимом `hostOnlyControl`,
 * TTL-очисткой отключившихся участников (> 45 сек) и экспоненциальным backoff при переподключении.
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
    private var heartbeatJob: Job? = null

    @Volatile
    private var activeStreamCall: Call? = null

    private val roomGeneration = AtomicLong(0L)
    private val peersById = ConcurrentHashMap<String, PeerEntry>()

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
        isHost: Boolean = false,
        hostOnlyControl: Boolean = false,
    ) {
        val code = normalizeRoomCode(rawCode)
        val cleanNick = sanitizeNickname(nickname, fallback = "Отаку-${clientId.take(3)}")
        val cleanRelay = relayBaseUrl.trim().trimEnd('/').ifBlank { WatchTogetherState.DEFAULT_RELAY_URL }

        if (!cleanRelay.startsWith("https://", ignoreCase = true)) {
            _state.update {
                it.copy(
                    isConnecting = false,
                    isConnected = false,
                    lastStatusText = "Разрешены только HTTPS-релеи: $cleanRelay",
                )
            }
            return
        }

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
        val now = System.currentTimeMillis()
        peersById[clientId] = PeerEntry(cleanNick, now)

        _state.update {
            it.copy(
                isConnecting = true,
                isConnected = false,
                roomCode = code,
                nickname = cleanNick,
                relayBaseUrl = cleanRelay,
                isHost = isHost,
                hostId = if (isHost) clientId else null,
                hostOnlyControl = hostOnlyControl,
                peers = snapshotPeerNames(now),
                peerCount = peersById.size,
                messages = emptyList(),
                lastStatusText = "Подключение к комнате $code...",
            )
        }

        // Периодический heartbeat + очистка неактивных участников (> 45 сек).
        heartbeatJob = scope.launch {
            while (isActive && roomGeneration.get() == myGeneration) {
                delay(HEARTBEAT_INTERVAL_MS)
                if (roomGeneration.get() != myGeneration) break
                val st = _state.value
                val ts = System.currentTimeMillis()
                peersById[clientId] = PeerEntry(st.nickname, ts)
                val pruned = pruneExpiredPeers(ts)
                if (pruned) {
                    _state.update {
                        it.copy(
                            peers = snapshotPeerNames(ts),
                            peerCount = peersById.size,
                        )
                    }
                }
                if (st.isConnected && st.roomCode == code) {
                    sendEventDirect(
                        roomCode = code,
                        relayUrl = cleanRelay,
                        event = SyncPlayEvent(
                            type = SyncPlayEventType.HEARTBEAT,
                            senderId = clientId,
                            nickname = st.nickname,
                            isHost = st.isHost,
                            hostOnlyControl = if (st.isHost) st.hostOnlyControl else null,
                        ),
                    )
                }
            }
        }

        listenJob = scope.launch {
            var reconnectAttempt = 0
            while (isActive && roomGeneration.get() == myGeneration) {
                var connectedAtMs = 0L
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
                            return@use
                        }
                        connectedAtMs = System.currentTimeMillis()
                        _state.update {
                            it.copy(
                                isConnecting = false,
                                isConnected = true,
                                lastStatusText = "В комнате $code (E2E)",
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
                                isHost = isHost,
                                hostOnlyControl = if (isHost) hostOnlyControl else null,
                            ),
                        )

                        val reader = BufferedReader(InputStreamReader(resp.body.byteStream()))
                        while (isActive && roomGeneration.get() == myGeneration) {
                            val line = reader.readLine() ?: break
                            if (line.isBlank()) continue
                            handleIncomingLine(code, line, myGeneration)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    // Обработка задержки переподключения происходит ниже с экспоненциальным backoff.
                } finally {
                    if (roomGeneration.get() == myGeneration) {
                        activeStreamCall = null
                    }
                }

                if (!isActive || roomGeneration.get() != myGeneration) break

                // Если соединение держалось стабильно >= 15 сек, сбрасываем счётчик backoff.
                if (connectedAtMs > 0L && System.currentTimeMillis() - connectedAtMs >= STABLE_SESSION_RESET_MS) {
                    reconnectAttempt = 0
                }
                val backoffMs = computeBackoffDelayMs(reconnectAttempt)
                reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(10)

                _state.update {
                    it.copy(
                        isConnected = false,
                        isConnecting = true,
                        lastStatusText = "Переподключение к $code (${backoffMs / 1000}с)...",
                    )
                }
                delay(backoffMs)
            }
        }
    }

    fun setHostOnlyControl(enabled: Boolean) {
        val st = _state.value
        if (!st.isHost) return
        _state.update { it.copy(hostOnlyControl = enabled) }
        val code = st.roomCode ?: return
        if (!st.isConnected) return
        val relay = st.relayBaseUrl
        scope.launch {
            sendEventDirect(
                roomCode = code,
                relayUrl = relay,
                event = SyncPlayEvent(
                    type = SyncPlayEventType.HEARTBEAT,
                    senderId = clientId,
                    nickname = st.nickname,
                    isHost = true,
                    hostOnlyControl = enabled,
                ),
            )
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
        heartbeatJob?.cancel()
        heartbeatJob = null
        peersById.clear()

        _state.update {
            it.copy(
                isConnected = false,
                isConnecting = false,
                roomCode = null,
                isHost = false,
                hostId = null,
                hostOnlyControl = false,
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
                    isHost = current.isHost,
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
        if (st.hostOnlyControl && !st.isHost) return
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
                    sentAtMs = System.currentTimeMillis(),
                    isHost = st.isHost,
                    hostOnlyControl = if (st.isHost) st.hostOnlyControl else null,
                ),
            )
        }
    }

    fun sendReaction(emoji: String) {
        val st = _state.value
        val code = st.roomCode ?: return
        if (!st.isConnected) return
        val cleanEmoji = emoji.trim().take(8)
        if (cleanEmoji.isEmpty()) return
        val relay = st.relayBaseUrl
        _reactions.tryEmit(WatchTogetherReaction(emoji = cleanEmoji, sender = st.nickname))
        scope.launch {
            sendEventDirect(
                roomCode = code,
                relayUrl = relay,
                event = SyncPlayEvent(
                    type = SyncPlayEventType.REACTION,
                    senderId = clientId,
                    nickname = st.nickname,
                    emoji = cleanEmoji,
                    isHost = st.isHost,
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
        scope.launch {
            sendEventDirect(
                roomCode = code,
                relayUrl = relay,
                event = SyncPlayEvent(
                    type = SyncPlayEventType.CHAT,
                    senderId = clientId,
                    nickname = st.nickname,
                    text = trimmed,
                    isHost = st.isHost,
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

    private fun handleIncomingLine(roomCode: String, rawLine: String, expectedGeneration: Long) {
        if (roomGeneration.get() != expectedGeneration) return
        val ntfy = runCatching { json.decodeFromString<NtfyStreamLine>(rawLine) }.getOrNull() ?: return
        if (ntfy.event != "message") return
        val payload = ntfy.message ?: return
        val decrypted = decryptPayload(roomCode, payload) ?: return
        val rawEvent = runCatching { json.decodeFromString<SyncPlayEvent>(decrypted) }.getOrNull() ?: return
        if (rawEvent.senderId == clientId) return

        val now = System.currentTimeMillis()
        val safeNick = sanitizeNickname(rawEvent.nickname, fallback = "Гость")
        val event = rawEvent.copy(
            nickname = safeNick,
            text = rawEvent.text?.let(::sanitizeChatText),
        )

        pruneExpiredPeers(now)

        // Синхронизируем информацию о хосте и режиме hostOnlyControl.
        if (event.isHost) {
            _state.update { st ->
                st.copy(
                    hostId = event.senderId,
                    hostOnlyControl = event.hostOnlyControl ?: st.hostOnlyControl,
                )
            }
        }

        when (event.type) {
            SyncPlayEventType.JOIN -> {
                peersById[event.senderId] = PeerEntry(safeNick, now)
                _state.update {
                    it.copy(
                        peers = snapshotPeerNames(now),
                        peerCount = peersById.size,
                        lastStatusText = "$safeNick подключился(ась)",
                    )
                }
                _remoteEvents.tryEmit(event)
            }
            SyncPlayEventType.LEAVE -> {
                peersById.remove(event.senderId)
                _state.update {
                    it.copy(
                        peers = snapshotPeerNames(now),
                        peerCount = peersById.size,
                        lastStatusText = "$safeNick вышел(а)",
                    )
                }
            }
            SyncPlayEventType.HEARTBEAT -> {
                peersById[event.senderId] = PeerEntry(safeNick, now)
                _state.update {
                    it.copy(
                        peers = snapshotPeerNames(now),
                        peerCount = peersById.size,
                    )
                }
            }
            SyncPlayEventType.STATE -> {
                peersById[event.senderId] = PeerEntry(safeNick, now)
                val currentState = _state.value
                _state.update { it.copy(peers = snapshotPeerNames(now), peerCount = peersById.size) }

                // Если активен режим «Только хост управляет», игнорируем STATE от не-хостов.
                if (currentState.hostOnlyControl) {
                    val allowed = event.isHost || (currentState.hostId != null && event.senderId == currentState.hostId)
                    if (!allowed) return
                }

                val compensatedPos = compensatePositionMs(event, now)
                _remoteEvents.tryEmit(event.copy(positionMs = compensatedPos))
            }
            SyncPlayEventType.REACTION -> {
                val em = event.emoji?.take(8)?.takeIf { it.isNotBlank() } ?: return
                peersById[event.senderId] = PeerEntry(safeNick, now)
                _state.update { it.copy(peers = snapshotPeerNames(now), peerCount = peersById.size) }
                _reactions.tryEmit(WatchTogetherReaction(emoji = em, sender = safeNick))
            }
            SyncPlayEventType.CHAT -> {
                val msg = event.text?.takeIf { it.isNotBlank() } ?: return
                peersById[event.senderId] = PeerEntry(safeNick, now)
                _state.update { it.copy(peers = snapshotPeerNames(now), peerCount = peersById.size) }
                appendChat(safeNick, msg)
            }
        }
    }

    private fun pruneExpiredPeers(nowMs: Long): Boolean {
        var removed = false
        val iterator = peersById.entries.iterator()
        while (iterator.hasNext()) {
            val (id, entry) = iterator.next()
            if (id != clientId && nowMs - entry.lastSeenMs > PEER_TTL_MS) {
                iterator.remove()
                removed = true
            }
        }
        return removed
    }

    private fun snapshotPeerNames(nowMs: Long): Set<String> {
        pruneExpiredPeers(nowMs)
        val counts = mutableMapOf<String, Int>()
        return peersById.entries.map { (_, entry) ->
            val nick = entry.nickname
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
        if (!relayUrl.startsWith("https://", ignoreCase = true)) return null
        val topic = topicForRoomCode(roomCode)
        val url = "$relayUrl/$topic"
        if (url.toHttpUrlOrNull() == null) return null
        val plaintext = json.encodeToString(event)
        val encrypted = encryptPayload(roomCode, plaintext)
        val body = encrypted.toRequestBody("text/plain; charset=utf-8".toMediaType())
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
        private val SECURE_RANDOM = SecureRandom()
        private const val ENC_PREFIX = "enc2:"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128

        const val MAX_CHAT_LENGTH = 240
        const val MAX_NICKNAME_LENGTH = 32
        const val PEER_TTL_MS = 45_000L
        private const val HEARTBEAT_INTERVAL_MS = 15_000L
        private const val STABLE_SESSION_RESET_MS = 15_000L
        private const val MAX_TRANSIT_COMPENSATION_MS = 5_000L

        fun generateRoomCode(): String {
            val suffix = (1..4).map { CODE_CHARS[SECURE_RANDOM.nextInt(CODE_CHARS.length)] }.joinToString("")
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

        fun sanitizeNickname(raw: String, fallback: String = "Отаку"): String =
            raw.replace("\r", " ").replace("\n", " ").trim().take(MAX_NICKNAME_LENGTH).ifBlank { fallback }

        fun sanitizeChatText(raw: String): String =
            raw.replace("\r", " ").replace("\n", " ").trim().take(MAX_CHAT_LENGTH)

        internal fun computeBackoffDelayMs(attempt: Int, jitterFraction: Double = Random.nextDouble()): Long {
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

        private fun deriveRoomKey(roomCode: String): SecretKeySpec {
            val material = "aninya-wt-v2:${roomCode.trim().uppercase()}"
            val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
            return SecretKeySpec(digest, "AES")
        }

        /**
         * Шифрует payload комнаты алгоритмом AES-256-GCM в формат `"enc2:<iv_b64>:<ciphertext_b64>"`.
         */
        fun encryptPayload(roomCode: String, plaintext: String): String {
            val iv = ByteArray(GCM_IV_LENGTH).also { SECURE_RANDOM.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, deriveRoomKey(roomCode), GCMParameterSpec(GCM_TAG_BITS, iv))
            val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val enc = Base64.getEncoder()
            return "$ENC_PREFIX${enc.encodeToString(iv)}:${enc.encodeToString(ciphertext)}"
        }

        /**
         * Расшифровывает конверт `"enc2:<iv_b64>:<ciphertext_b64>"` с проверкой GCM auth tag.
         * Возвращает `null`, если формат неверный, ключ не подходит или данные подделаны.
         */
        fun decryptPayload(roomCode: String, payload: String): String? {
            if (!payload.startsWith(ENC_PREFIX)) return null
            val rest = payload.removePrefix(ENC_PREFIX)
            val colonIdx = rest.indexOf(':')
            if (colonIdx <= 0 || colonIdx >= rest.lastIndex) return null
            return runCatching {
                val dec = Base64.getDecoder()
                val iv = dec.decode(rest.substring(0, colonIdx))
                if (iv.size != GCM_IV_LENGTH) return null
                val ciphertext = dec.decode(rest.substring(colonIdx + 1))
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, deriveRoomKey(roomCode), GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            }.getOrNull()
        }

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
