package com.aninya.core.player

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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.TimeUnit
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

    private val streamClient: OkHttpClient = (baseOkHttpClient ?: OkHttpClient()).newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val postClient: OkHttpClient = (baseOkHttpClient ?: OkHttpClient()).newBuilder()
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    val clientId: String = UUID.randomUUID().toString().take(12)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listenJob: Job? = null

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

        leaveRoom(sendNotice = false)
        _state.update {
            it.copy(
                isConnecting = true,
                isConnected = false,
                roomCode = code,
                nickname = cleanNick,
                relayBaseUrl = cleanRelay,
                peers = setOf(cleanNick),
                messages = emptyList(),
                lastStatusText = "Подключение к комнате $code...",
            )
        }

        val topic = topicForRoomCode(code)
        val streamUrl = "$cleanRelay/$topic/json?since=now"

        listenJob = scope.launch {
            while (isActive) {
                try {
                    val req = Request.Builder()
                        .url(streamUrl)
                        .header("Accept", "application/x-ndjson")
                        .get()
                        .build()

                    streamClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            _state.update { it.copy(isConnecting = false, isConnected = false, lastStatusText = "Ошибка релея HTTP ${resp.code}") }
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
                        sendEventInternal(
                            SyncPlayEvent(
                                type = SyncPlayEventType.JOIN,
                                senderId = clientId,
                                nickname = cleanNick,
                                animeId = animeId,
                                episodeNumber = episodeNumber,
                            ),
                        )

                        val reader = BufferedReader(InputStreamReader(resp.body.byteStream()))
                        while (isActive) {
                            val line = reader.readLine() ?: break
                            if (line.isBlank()) continue
                            handleIncomingLine(line)
                        }
                    }
                } catch (_: Throwable) {
                    if (isActive) {
                        _state.update { it.copy(isConnected = false, isConnecting = true, lastStatusText = "Переподключение к $code...") }
                        delay(2_500L)
                    }
                }
            }
        }
    }

    fun leaveRoom(sendNotice: Boolean = true) {
        val current = _state.value
        if (sendNotice && current.roomCode != null && current.isConnected) {
            scope.launch {
                sendEventInternal(
                    SyncPlayEvent(
                        type = SyncPlayEventType.LEAVE,
                        senderId = clientId,
                        nickname = current.nickname,
                    ),
                )
            }
        }
        listenJob?.cancel()
        listenJob = null
        _state.update {
            it.copy(
                isConnected = false,
                isConnecting = false,
                roomCode = null,
                peers = emptySet(),
                lastStatusText = null,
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
        if (!st.isConnected || st.roomCode == null) return
        scope.launch {
            sendEventInternal(
                SyncPlayEvent(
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
        if (!st.isConnected || st.roomCode == null) return
        _reactions.tryEmit(WatchTogetherReaction(emoji = emoji, sender = st.nickname))
        scope.launch {
            sendEventInternal(
                SyncPlayEvent(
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
        if (trimmed.isEmpty() || !st.isConnected || st.roomCode == null) return
        appendChat(st.nickname, trimmed)
        scope.launch {
            sendEventInternal(
                SyncPlayEvent(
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
    }

    private fun handleIncomingLine(rawLine: String) {
        val ntfy = runCatching { json.decodeFromString<NtfyStreamLine>(rawLine) }.getOrNull() ?: return
        if (ntfy.event != "message") return
        val payload = ntfy.message ?: return
        val event = runCatching { json.decodeFromString<SyncPlayEvent>(payload) }.getOrNull() ?: return
        if (event.senderId == clientId) return

        when (event.type) {
            SyncPlayEventType.JOIN -> {
                _state.update {
                    it.copy(
                        peers = it.peers + event.nickname,
                        lastStatusText = "${event.nickname} подключился(ась)",
                    )
                }
                _remoteEvents.tryEmit(event)
            }
            SyncPlayEventType.LEAVE -> {
                _state.update {
                    it.copy(
                        peers = it.peers - event.nickname,
                        lastStatusText = "${event.nickname} вышел(а)",
                    )
                }
            }
            SyncPlayEventType.STATE -> {
                _state.update { it.copy(peers = it.peers + event.nickname) }
                _remoteEvents.tryEmit(event)
            }
            SyncPlayEventType.REACTION -> {
                val em = event.emoji ?: return
                _state.update { it.copy(peers = it.peers + event.nickname) }
                _reactions.tryEmit(WatchTogetherReaction(emoji = em, sender = event.nickname))
            }
            SyncPlayEventType.CHAT -> {
                val msg = event.text?.takeIf { it.isNotBlank() } ?: return
                _state.update { it.copy(peers = it.peers + event.nickname) }
                appendChat(event.nickname, msg)
            }
        }
    }

    private fun appendChat(sender: String, text: String) {
        _state.update { st ->
            val updated = (st.messages + WatchTogetherChatMessage(sender = sender, text = text)).takeLast(25)
            st.copy(messages = updated)
        }
    }

    private fun sendEventInternal(event: SyncPlayEvent) {
        val st = _state.value
        val code = st.roomCode ?: return
        val topic = topicForRoomCode(code)
        val url = "${st.relayBaseUrl}/$topic"
        val body = json.encodeToString(event).toRequestBody("text/plain; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url(url)
            .header("X-Cache", "no")
            .post(body)
            .build()
        runCatching { postClient.newCall(req).execute().close() }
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

        fun buildInviteLink(
            roomCode: String,
            animeId: String?,
            episodeNumber: Int?,
        ): String {
            val code = normalizeRoomCode(roomCode)
            val params = buildList {
                if (!animeId.isNullOrBlank()) add("animeId=$animeId")
                if (episodeNumber != null && episodeNumber > 0) add("ep=$episodeNumber")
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
