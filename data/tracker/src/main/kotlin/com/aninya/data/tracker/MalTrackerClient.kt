package com.aninya.data.tracker

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.datastore.SecureTokenStore
import com.aninya.core.model.WatchStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class MalTokenDto(
    @SerialName("access_token") val accessToken: String = "",
    @SerialName("refresh_token") val refreshToken: String = "",
    @SerialName("expires_in") val expiresIn: Long = 0L,
)

@Serializable
private data class MalUserDto(
    val id: Long = 0L,
    val name: String = "",
    val picture: String? = null,
)

@Serializable
private data class MalAnimeListResponseDto(
    val data: List<MalAnimeListItemDto> = emptyList(),
    val paging: MalPagingDto? = null,
)

@Serializable
private data class MalPagingDto(
    val next: String? = null,
)

@Serializable
private data class MalAnimeListItemDto(
    val node: MalNodeDto = MalNodeDto(),
    @SerialName("list_status") val listStatus: MalListStatusDto? = null,
)

@Serializable
private data class MalNodeDto(
    val id: Long = 0L,
    val title: String = "",
)

@Serializable
private data class MalListStatusDto(
    val status: String? = null,
    val score: Int = 0,
    @SerialName("num_episodes_watched") val numEpisodesWatched: Int = 0,
    @SerialName("num_times_rewatched") val numTimesRewatched: Int = 0,
    val comments: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

/**
 * Клиент трекера **MyAnimeList** (официальный API v2, OAuth 2.0 PKCE `plain` с CSRF `state`, без Client Secret).
 * Токены и PKCE verifier шифруются в `SecureTokenStore` (Android Keystore AES-256-GCM).
 */
@Singleton
class MalTrackerClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val secureTokenStore: SecureTokenStore,
    private val oauthConfig: MalOAuthConfig,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val refreshMutex = kotlinx.coroutines.sync.Mutex()

    @Volatile
    private var pendingOAuthState: String? = null

    val hasBuiltInClientId: Boolean
        get() = oauthConfig.isConfigured

    fun getCustomClientId(): String =
        secureTokenStore.getSecret(KEY_CLIENT_ID).orEmpty().trim()

    fun getClientId(): String =
        getCustomClientId().takeIf { it.isNotBlank() }
            ?: oauthConfig.defaultClientId.trim()

    fun saveClientId(clientId: String) {
        val clean = clientId.trim()
        if (clean.isBlank() || clean == oauthConfig.defaultClientId.trim()) {
            secureTokenStore.removeSecret(KEY_CLIENT_ID)
        } else {
            secureTokenStore.putSecret(KEY_CLIENT_ID, clean)
        }
    }

    fun getSavedAccount(): TrackerAccount? {
        val uid = secureTokenStore.getSecret(KEY_USER_ID)?.toLongOrNull() ?: return null
        val name = secureTokenStore.getSecret(KEY_USERNAME) ?: return null
        val avatar = secureTokenStore.getSecret(KEY_AVATAR)
        return TrackerAccount(TRACKER_ID, uid, name, avatar)
    }

    fun buildAuthorizeUrl(
        clientId: String,
        redirectUri: String = DEFAULT_REDIRECT_URI,
    ): String {
        val effectiveId = clientId.trim().ifBlank { getClientId() }
        saveClientId(effectiveId)
        val verifier = generatePkceVerifier()
        val state = ShikimoriClient.generateOAuthState()
        pendingOAuthState = state
        secureTokenStore.putSecret(KEY_PKCE_VERIFIER, verifier)
        secureTokenStore.putSecret(KEY_OAUTH_STATE, state)
        val encodedRedirect = URLEncoder.encode(redirectUri, "UTF-8")
        return "https://myanimelist.net/v1/oauth2/authorize" +
            "?response_type=code" +
            "&client_id=$effectiveId" +
            "&code_challenge=$verifier" +
            "&code_challenge_method=plain" +
            "&state=$state" +
            "&redirect_uri=$encodedRedirect"
    }

    suspend fun exchangeAuthorizationCode(
        code: String,
        clientId: String = "",
        redirectUri: String = DEFAULT_REDIRECT_URI,
        state: String? = null,
    ): AppResult<TrackerAccount> = withContext(ioDispatcher) {
        ShikimoriClient.extractOAuthError(code)?.let { err ->
            return@withContext AppResult.Error(AppError.Unauthorized("Авторизация MyAnimeList отклонена: $err"))
        }
        val receivedState = state?.takeIf { it.isNotBlank() }
            ?: ShikimoriClient.extractQueryParam(code, "state")
        if (!receivedState.isNullOrBlank()) {
            val expected = pendingOAuthState ?: secureTokenStore.getSecret(KEY_OAUTH_STATE)
            if (expected.isNullOrBlank() || expected != receivedState.trim()) {
                return@withContext AppResult.Error(AppError.Unauthorized("Ошибка проверки OAuth state MAL (CSRF). Начните вход заново."))
            }
        }
        val cleanCode = ShikimoriClient.extractQueryParam(code, "code") ?: code.trim()
        val effectiveId = clientId.trim().ifBlank { getClientId() }
        val verifier = secureTokenStore.getSecret(KEY_PKCE_VERIFIER)
            ?: return@withContext AppResult.Error(AppError.Unauthorized("PKCE-сессия MAL не найдена. Начните вход заново."))
        if (cleanCode.isBlank() || effectiveId.isBlank()) {
            return@withContext AppResult.Error(AppError.Unauthorized("Укажите MAL Client ID и код авторизации"))
        }

        val form = FormBody.Builder()
            .add("client_id", effectiveId)
            .add("grant_type", "authorization_code")
            .add("code", cleanCode)
            .add("code_verifier", verifier)
            .add("redirect_uri", redirectUri)
            .build()

        val req = Request.Builder()
            .url(TOKEN_URL)
            .post(form)
            .build()

        try {
            okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Error(AppError.Unauthorized("MAL OAuth HTTP ${resp.code}"))
                }
                val dto = json.decodeFromString<MalTokenDto>(body)
                if (dto.accessToken.isBlank()) {
                    return@withContext AppResult.Error(AppError.Unauthorized("MAL не вернул access_token"))
                }
                saveTokens(dto)
                pendingOAuthState = null
                secureTokenStore.removeSecret(KEY_PKCE_VERIFIER)
                secureTokenStore.removeSecret(KEY_OAUTH_STATE)
                fetchAndSaveMe()
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Network("Ошибка входа MAL: ${t.message}", t))
        }
    }

    fun logout() {
        pendingOAuthState = null
        listOf(
            KEY_ACCESS_TOKEN,
            KEY_REFRESH_TOKEN,
            KEY_EXPIRES_AT,
            KEY_USER_ID,
            KEY_USERNAME,
            KEY_AVATAR,
            KEY_PKCE_VERIFIER,
            KEY_OAUTH_STATE,
        ).forEach { secureTokenStore.removeSecret(it) }
    }

    suspend fun fetchUserAnimeList(): AppResult<List<RemoteAnimeRate>> = withContext(ioDispatcher) {
        var token = ensureValidAccessToken()
            ?: return@withContext AppResult.Error(AppError.Unauthorized("Войдите в MyAnimeList"))
        var refreshedOn401 = false

        val collected = mutableListOf<RemoteAnimeRate>()
        var nextUrl: String? = "$API_BASE/users/@me/animelist".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "list_status{status,score,num_episodes_watched,num_times_rewatched,comments,updated_at}")
            .addQueryParameter("limit", "1000")
            .addQueryParameter("nsfw", "true")
            .build()
            .toString()
        var guardPages = 0
        var rateLimitRetries = 0

        while (nextUrl != null && guardPages < 20) {
            guardPages++
            val req = Request.Builder()
                .url(nextUrl)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            try {
                var retryPage = false
                var retryDelayMs = 0L
                okHttpClient.newCall(req).execute().use { resp ->
                    val body = resp.body.string()
                    when {
                        resp.code == 401 -> {
                            if (!refreshedOn401) {
                                val newToken = ensureValidAccessToken(forceRefresh = true, failedAccessToken = token)
                                if (newToken != null) {
                                    token = newToken
                                    refreshedOn401 = true
                                    retryPage = true
                                    return@use
                                }
                            }
                            return@withContext AppResult.Error(AppError.Unauthorized("Сессия MyAnimeList истекла (HTTP 401)"))
                        }
                        resp.code == 429 && rateLimitRetries < 2 -> {
                            rateLimitRetries++
                            val waitSec = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 10L) ?: (2L * rateLimitRetries)
                            retryDelayMs = waitSec * 1000L
                            retryPage = true
                            return@use
                        }
                        resp.code == 429 -> {
                            return@withContext AppResult.Error(AppError.Network("MyAnimeList временно ограничил запросы (HTTP 429)"))
                        }
                        !resp.isSuccessful -> {
                            return@withContext AppResult.Error(AppError.Network("MAL API HTTP ${resp.code}"))
                        }
                        else -> {
                            rateLimitRetries = 0
                            val parsed = json.decodeFromString<MalAnimeListResponseDto>(body)
                            parsed.data.forEach { item ->
                                val st = item.listStatus ?: return@forEach
                                if (item.node.id > 0L) {
                                    collected += RemoteAnimeRate(
                                        malId = item.node.id,
                                        status = st.status.fromMalStatus(),
                                        episodes = st.numEpisodesWatched.coerceAtLeast(0),
                                        score = st.score.coerceIn(0, 10),
                                        updatedAtMs = st.updatedAt?.let(::parseMalTimestampMs) ?: 0L,
                                        rewatchCount = st.numTimesRewatched.coerceAtLeast(0),
                                        userNote = st.comments?.takeIf { it.isNotBlank() },
                                    )
                                }
                            }
                            nextUrl = parsed.paging?.next
                        }
                    }
                }
                if (retryPage) {
                    if (retryDelayMs > 0L) kotlinx.coroutines.delay(retryDelayMs)
                    guardPages--
                    continue
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                return@withContext AppResult.Error(AppError.Network("Ошибка сети MyAnimeList: ${t.message}", t))
            }
        }
        AppResult.Success(collected)
    }

    suspend fun upsertAnimeStatus(
        malId: Long,
        status: WatchStatus,
        episodes: Int,
        score: Int,
        rewatchCount: Int = 0,
        userNote: String? = null,
    ): AppResult<Unit> = withContext(ioDispatcher) {
        if (malId <= 0L) return@withContext AppResult.Error(AppError.Unknown("Некорректный MAL ID"))
        var token = ensureValidAccessToken()
            ?: return@withContext AppResult.Error(AppError.Unauthorized("Войдите в MyAnimeList"))

        val form = FormBody.Builder()
            .add("status", status.toMalStatus())
            .add("num_watched_episodes", episodes.coerceAtLeast(0).toString())
            .apply {
                // Не перетираем удалённую оценку нулём, если локальная оценка не задана.
                if (score in 1..10) add("score", score.toString())
                if (rewatchCount > 0) add("num_times_rewatched", rewatchCount.toString())
                if (userNote != null) add("comments", userNote)
            }
            .build()

        var refreshedOn401 = false
        var rateLimitRetries = 0

        repeat(4) {
            val req = Request.Builder()
                .url("$API_BASE/anime/$malId/my_list_status")
                .header("Authorization", "Bearer $token")
                .put(form)
                .build()

            try {
                var retry = false
                var retryDelayMs = 0L
                okHttpClient.newCall(req).execute().use { resp ->
                    when {
                        resp.code == 401 && !refreshedOn401 -> {
                            val newToken = ensureValidAccessToken(forceRefresh = true, failedAccessToken = token)
                            if (newToken != null) {
                                token = newToken
                                refreshedOn401 = true
                                retry = true
                            } else {
                                return@withContext AppResult.Error(AppError.Unauthorized("Сессия MyAnimeList истекла"))
                            }
                        }
                        resp.code == 401 -> return@withContext AppResult.Error(AppError.Unauthorized("Сессия MyAnimeList истекла"))
                        resp.code == 429 && rateLimitRetries < 2 -> {
                            rateLimitRetries++
                            val waitSec = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 10L) ?: (2L * rateLimitRetries)
                            retryDelayMs = waitSec * 1000L
                            retry = true
                        }
                        resp.code == 429 -> return@withContext AppResult.Error(AppError.Network("MyAnimeList временно ограничил запросы (HTTP 429)"))
                        !resp.isSuccessful -> return@withContext AppResult.Error(AppError.Network("MAL обновление HTTP ${resp.code}"))
                        else -> return@withContext AppResult.Success(Unit)
                    }
                }
                if (!retry) return@withContext AppResult.Error(AppError.Unauthorized("Сессия MyAnimeList истекла"))
                if (retryDelayMs > 0L) kotlinx.coroutines.delay(retryDelayMs)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                return@withContext AppResult.Error(AppError.Network("Ошибка отправки в MAL: ${t.message}", t))
            }
        }
        AppResult.Error(AppError.Network("MyAnimeList временно ограничил запросы (HTTP 429)"))
    }

    private suspend fun fetchAndSaveMe(): AppResult<TrackerAccount> {
        val token = secureTokenStore.getSecret(KEY_ACCESS_TOKEN)
            ?: return AppResult.Error(AppError.Unauthorized("Токен MAL отсутствует"))
        val req = Request.Builder()
            .url("$API_BASE/users/@me")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return try {
            okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    return AppResult.Error(AppError.Unauthorized("MAL /users/@me HTTP ${resp.code}"))
                }
                val dto = json.decodeFromString<MalUserDto>(body)
                if (dto.id <= 0L) return AppResult.Error(AppError.Parsing("Пустой ID профиля MAL"))
                secureTokenStore.putSecret(KEY_USER_ID, dto.id.toString())
                secureTokenStore.putSecret(KEY_USERNAME, dto.name)
                dto.picture?.let { secureTokenStore.putSecret(KEY_AVATAR, it) }
                AppResult.Success(TrackerAccount(TRACKER_ID, dto.id, dto.name, dto.picture))
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Network("Ошибка профиля MAL: ${t.message}", t))
        }
    }

    private suspend fun ensureValidAccessToken(
        forceRefresh: Boolean = false,
        failedAccessToken: String? = null,
    ): String? = refreshMutex.withLock {
        val freshNow = System.currentTimeMillis()
        val current = secureTokenStore.getSecret(KEY_ACCESS_TOKEN) ?: return@withLock null
        // Если другая корутина уже обновила токен после 401 — сразу возвращаем свежий, не сжигая refresh_token!
        if (forceRefresh && failedAccessToken != null && current != failedAccessToken) {
            return@withLock current
        }
        val currentExp = secureTokenStore.getSecret(KEY_EXPIRES_AT)?.toLongOrNull() ?: 0L
        if (!forceRefresh && freshNow < currentExp - 60_000L) return@withLock current

        val refresh = secureTokenStore.getSecret(KEY_REFRESH_TOKEN)
        val clientId = getClientId().takeIf { it.isNotBlank() }
        if (refresh.isNullOrBlank() || clientId == null) {
            return@withLock if (!forceRefresh && freshNow < currentExp) current else null
        }
        val form = FormBody.Builder()
            .add("client_id", clientId)
            .add("grant_type", "refresh_token")
            .add("refresh_token", refresh)
            .build()
        val req = Request.Builder().url(TOKEN_URL).post(form).build()
        val refreshed = try {
            okHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val dto = json.decodeFromString<MalTokenDto>(resp.body.string())
                    if (dto.accessToken.isNotBlank()) {
                        saveTokens(dto)
                        dto.accessToken
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        refreshed ?: if (!forceRefresh && freshNow < currentExp) current else null
    }

    private fun parseMalTimestampMs(raw: String): Long? =
        runCatching { java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()

    private fun saveTokens(dto: MalTokenDto) {
        secureTokenStore.putSecret(KEY_ACCESS_TOKEN, dto.accessToken)
        if (dto.refreshToken.isNotBlank()) {
            secureTokenStore.putSecret(KEY_REFRESH_TOKEN, dto.refreshToken)
        }
        val expMs = System.currentTimeMillis() + (dto.expiresIn.coerceAtLeast(300L) * 1000L)
        secureTokenStore.putSecret(KEY_EXPIRES_AT, expMs.toString())
    }

    companion object {
        const val TRACKER_ID = "MAL"
        const val DEFAULT_REDIRECT_URI = "aninya://auth/mal"
        private const val TOKEN_URL = "https://myanimelist.net/v1/oauth2/token"
        private const val API_BASE = "https://api.myanimelist.net/v2"

        private const val PKCE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        private const val KEY_CLIENT_ID = "mal_client_id"
        private const val KEY_ACCESS_TOKEN = "mal_access_token"
        private const val KEY_REFRESH_TOKEN = "mal_refresh_token"
        private const val KEY_EXPIRES_AT = "mal_expires_at"
        private const val KEY_USER_ID = "mal_user_id"
        private const val KEY_USERNAME = "mal_username"
        private const val KEY_AVATAR = "mal_avatar"
        private const val KEY_PKCE_VERIFIER = "mal_pkce_verifier"
        private const val KEY_OAUTH_STATE = "mal_oauth_state"

        internal fun generatePkceVerifier(length: Int = 64): String {
            val rnd = SecureRandom()
            val safeLen = length.coerceIn(43, 128)
            return buildString(safeLen) {
                repeat(safeLen) {
                    append(PKCE_CHARS[rnd.nextInt(PKCE_CHARS.length)])
                }
            }
        }

        internal fun WatchStatus.toMalStatus(): String = when (this) {
            WatchStatus.WATCHING -> "watching"
            WatchStatus.COMPLETED -> "completed"
            WatchStatus.PLANNED -> "plan_to_watch"
            WatchStatus.ON_HOLD -> "on_hold"
            WatchStatus.DROPPED -> "dropped"
        }

        internal fun String?.fromMalStatus(): WatchStatus = when (this?.lowercase()) {
            "watching" -> WatchStatus.WATCHING
            "completed" -> WatchStatus.COMPLETED
            "plan_to_watch" -> WatchStatus.PLANNED
            "on_hold" -> WatchStatus.ON_HOLD
            "dropped" -> WatchStatus.DROPPED
            else -> WatchStatus.PLANNED
        }
    }
}

