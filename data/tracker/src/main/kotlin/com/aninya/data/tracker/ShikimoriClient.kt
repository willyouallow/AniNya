package com.aninya.data.tracker

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.datastore.SecureTokenStore
import com.aninya.core.network.MirrorConfigManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * REST-клиент Shikimori API v1/v2 с автоматическим перебором зеркал (`.one`/`.io`/`.rip`),
 * OAuth 2.0 с CSRF `state` nonce (шифрование токенов в Android Keystore AES-256-GCM) и загрузкой комментариев.
 */
@Singleton
class ShikimoriClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val mirrorConfigManager: MirrorConfigManager,
    private val secureTokenStore: SecureTokenStore,
    private val oauthConfig: ShikimoriOAuthConfig,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    @Volatile
    private var pendingOAuthState: String? = null

    val hasBuiltInCredentials: Boolean
        get() = oauthConfig.isConfigured

    fun getSavedAccount(): ShikimoriAccount? {
        val uid = secureTokenStore.getSecret(KEY_USER_ID)?.toLongOrNull() ?: return null
        val nick = secureTokenStore.getSecret(KEY_NICKNAME) ?: return null
        val avatar = secureTokenStore.getSecret(KEY_AVATAR)
        return ShikimoriAccount(userId = uid, nickname = nick, avatarUrl = avatar)
    }

    /**
     * Возвращает только пользовательские (кастомные) OAuth-ключи, НЕ раскрывая встроенные `BuildConfig`-секреты.
     */
    fun getCustomClientCredentials(): Pair<String, String> {
        val savedId = secureTokenStore.getSecret(KEY_CLIENT_ID).orEmpty().trim()
        val savedSecret = secureTokenStore.getSecret(KEY_CLIENT_SECRET).orEmpty().trim()
        return savedId to savedSecret
    }

    fun getClientCredentials(): Pair<String, String> {
        val (savedId, savedSecret) = getCustomClientCredentials()
        return if (savedId.isNotBlank() && savedSecret.isNotBlank()) {
            savedId to savedSecret
        } else {
            oauthConfig.defaultClientId.trim() to oauthConfig.defaultClientSecret.trim()
        }
    }

    fun saveClientCredentials(clientId: String, clientSecret: String) {
        val cleanId = clientId.trim()
        val cleanSecret = clientSecret.trim()
        // Не дублируем встроенные ключи в пользовательское хранилище, если они совпадают с дефолтными или пусты
        if (
            (cleanId.isBlank() && cleanSecret.isBlank()) ||
            (cleanId == oauthConfig.defaultClientId.trim() && cleanSecret == oauthConfig.defaultClientSecret.trim())
        ) {
            secureTokenStore.removeSecret(KEY_CLIENT_ID)
            secureTokenStore.removeSecret(KEY_CLIENT_SECRET)
        } else {
            secureTokenStore.putSecret(KEY_CLIENT_ID, cleanId)
            secureTokenStore.putSecret(KEY_CLIENT_SECRET, cleanSecret)
        }
    }

    suspend fun buildAuthorizeUrl(
        clientId: String,
        redirectUri: String = DEFAULT_REDIRECT_URI,
    ): String {
        val base = getMirrors().first().trimEnd('/')
        val state = generateOAuthState()
        pendingOAuthState = state
        secureTokenStore.putSecret(KEY_OAUTH_STATE, state)
        val encodedRedirect = URLEncoder.encode(redirectUri, "UTF-8")
        val encodedScope = URLEncoder.encode("user_rates comments", "UTF-8")
        return "$base/oauth/authorize?client_id=${clientId.trim()}&redirect_uri=$encodedRedirect&response_type=code&scope=$encodedScope&state=$state"
    }

    fun verifyAndConsumeOAuthState(receivedState: String?): Boolean {
        val expected = pendingOAuthState ?: secureTokenStore.getSecret(KEY_OAUTH_STATE)
        if (receivedState.isNullOrBlank()) {
            // Совместимость со старым deep-link без state или ручным OOB-кодом
            return true
        }
        val matches = !expected.isNullOrBlank() && expected == receivedState.trim()
        if (matches) {
            pendingOAuthState = null
            secureTokenStore.removeSecret(KEY_OAUTH_STATE)
        }
        return matches
    }

    suspend fun exchangeAuthorizationCode(
        code: String,
        clientId: String,
        clientSecret: String,
        redirectUri: String = DEFAULT_REDIRECT_URI,
        state: String? = null,
    ): AppResult<ShikimoriAccount> = withContext(ioDispatcher) {
        extractOAuthError(code)?.let { err ->
            return@withContext AppResult.Error(AppError.Unauthorized("Авторизация Shikimori отклонена: $err"))
        }
        val parsedState = state?.takeIf { it.isNotBlank() } ?: extractQueryParam(code, "state")
        if (!verifyAndConsumeOAuthState(parsedState)) {
            return@withContext AppResult.Error(AppError.Unauthorized("Ошибка проверки OAuth state (CSRF). Попробуйте войти снова."))
        }
        val cleanCode = extractQueryParam(code, "code") ?: code.trim()
        if (cleanCode.isBlank() || clientId.isBlank() || clientSecret.isBlank()) {
            return@withContext AppResult.Error(AppError.Unauthorized("Укажите Client ID, Client Secret и код авторизации"))
        }
        saveClientCredentials(clientId, clientSecret)

        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", clientId.trim())
            .add("client_secret", clientSecret.trim())
            .add("code", cleanCode)
            .add("redirect_uri", redirectUri)
            .build()

        val tokenRes = executeAcrossMirrors(allowMirrorFailoverOnHttpError = false) { base ->
            Request.Builder()
                .url("$base/oauth/token")
                .header("User-Agent", USER_AGENT)
                .post(form)
                .build()
        }
        when (tokenRes) {
            is AppResult.Error -> tokenRes
            is AppResult.Success -> {
                val dto = runCatching { json.decodeFromString<ShikimoriTokenDto>(tokenRes.data) }.getOrNull()
                    ?: return@withContext AppResult.Error(AppError.Parsing("Некорректный ответ OAuth от Shikimori"))
                if (dto.accessToken.isBlank()) {
                    return@withContext AppResult.Error(AppError.Unauthorized("Shikimori не вернул access_token"))
                }
                pendingOAuthState = null
                secureTokenStore.removeSecret(KEY_OAUTH_STATE)
                saveTokens(dto)
                fetchAndSaveWhoAmI()
            }
        }
    }

    fun logout() {
        pendingOAuthState = null
        listOf(
            KEY_ACCESS_TOKEN,
            KEY_REFRESH_TOKEN,
            KEY_EXPIRES_AT,
            KEY_USER_ID,
            KEY_NICKNAME,
            KEY_AVATAR,
            KEY_OAUTH_STATE,
        ).forEach { secureTokenStore.removeSecret(it) }
    }

    internal suspend fun fetchUserRates(userId: Long): AppResult<List<ShikimoriUserRateDto>> = withContext(ioDispatcher) {
        val res = executeAuthenticatedAcrossMirrors { base, token ->
            Request.Builder()
                .url("$base/api/v2/user_rates?user_id=$userId&target_type=Anime")
                .header("User-Agent", USER_AGENT)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
        }
        when (res) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                AppResult.Success(json.decodeFromString<List<ShikimoriUserRateDto>>(res.data))
            }.getOrElse { AppResult.Error(AppError.Parsing("Ошибка разбора user_rates", it)) }
        }
    }

    suspend fun upsertUserRate(
        userId: Long,
        payload: SyncRatePayload,
    ): AppResult<Unit> = withContext(ioDispatcher) {
        val jsonBody = buildJsonObject {
            putJsonObject("user_rate") {
                put("user_id", userId)
                put("target_id", payload.shikimoriId)
                put("target_type", "Anime")
                put("status", payload.status.toShikimoriStatus())
                put("episodes", payload.episodes.coerceAtLeast(0))
                // Не перетираем оценку на трекере нулём, если локальная оценка не выставлена.
                if (payload.score in 1..10) {
                    put("score", payload.score)
                }
                if (payload.rewatchCount > 0) {
                    put("rewatches", payload.rewatchCount)
                }
                payload.userNote?.let { note ->
                    put("text", note)
                }
            }
        }.toString()

        val res = executeAuthenticatedAcrossMirrors(allowMirrorFailoverOnHttpError = false) { base, token ->
            Request.Builder()
                .url("$base/api/v2/user_rates")
                .header("User-Agent", USER_AGENT)
                .header("Authorization", "Bearer $token")
                .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        }
        when (res) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(Unit)
        }
    }

    /**
     * Загружает топик и комментарии аниме с Shikimori (работает даже без авторизации).
     */
    suspend fun fetchAnimeComments(
        shikimoriId: Long,
        page: Int = 1,
        limit: Int = 20,
    ): AppResult<ShikimoriCommentsPage> = withContext(ioDispatcher) {
        if (shikimoriId <= 0L) {
            return@withContext AppResult.Success(ShikimoriCommentsPage(topicId = null, comments = emptyList(), hasMore = false))
        }
        val animeRes = executeAcrossMirrors { base ->
            Request.Builder()
                .url("$base/api/animes/$shikimoriId")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
        }
        val topicId = when (animeRes) {
            is AppResult.Error -> return@withContext animeRes
            is AppResult.Success -> runCatching {
                json.decodeFromString<ShikimoriAnimeTopicDto>(animeRes.data).topicId
            }.getOrNull()
        }
        if (topicId == null || topicId <= 0L) {
            return@withContext AppResult.Success(ShikimoriCommentsPage(topicId = null, comments = emptyList(), hasMore = false))
        }

        val commentsRes = executeAcrossMirrors { base ->
            Request.Builder()
                .url("$base/api/comments?commentable_id=$topicId&commentable_type=Topic&page=$page&limit=$limit&desc=1")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
        }
        when (commentsRes) {
            is AppResult.Error -> commentsRes
            is AppResult.Success -> runCatching {
                val rawList = json.decodeFromString<List<ShikimoriCommentDto>>(commentsRes.data)
                val mapped = rawList.map { dto ->
                    ShikimoriComment(
                        id = dto.id,
                        authorNickname = dto.user?.nickname?.ifBlank { "Аноним" } ?: "Аноним",
                        authorAvatarUrl = dto.user?.avatar,
                        createdAt = dto.createdAt.take(10),
                        rawBody = dto.body,
                        nodes = BbCodeParser.parse(dto.body),
                    )
                }
                AppResult.Success(
                    ShikimoriCommentsPage(
                        topicId = topicId,
                        comments = mapped,
                        hasMore = mapped.size >= limit,
                    ),
                )
            }.getOrElse { AppResult.Error(AppError.Parsing("Ошибка разбора комментариев Shikimori", it)) }
        }
    }

    suspend fun postComment(
        topicId: Long,
        body: String,
    ): AppResult<Unit> = withContext(ioDispatcher) {
        val payload = buildJsonObject {
            putJsonObject("comment") {
                put("commentable_id", topicId)
                put("commentable_type", "Topic")
                put("body", body.trim())
            }
        }.toString()

        val res = executeAuthenticatedAcrossMirrors(allowMirrorFailoverOnHttpError = false) { base, token ->
            Request.Builder()
                .url("$base/api/comments")
                .header("User-Agent", USER_AGENT)
                .header("Authorization", "Bearer $token")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        }
        when (res) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(Unit)
        }
    }

    private suspend fun fetchAndSaveWhoAmI(): AppResult<ShikimoriAccount> {
        val token = secureTokenStore.getSecret(KEY_ACCESS_TOKEN)
            ?: return AppResult.Error(AppError.Unauthorized("Токен отсутствует"))
        val res = executeAcrossMirrors { base ->
            Request.Builder()
                .url("$base/api/users/whoami")
                .header("User-Agent", USER_AGENT)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
        }
        return when (res) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                val dto = json.decodeFromString<ShikimoriWhoAmIDto>(res.data)
                if (dto.id <= 0L) error("Пустой user id")
                secureTokenStore.putSecret(KEY_USER_ID, dto.id.toString())
                secureTokenStore.putSecret(KEY_NICKNAME, dto.nickname)
                dto.avatar?.let { secureTokenStore.putSecret(KEY_AVATAR, it) }
                AppResult.Success(ShikimoriAccount(dto.id, dto.nickname, dto.avatar))
            }.getOrElse { AppResult.Error(AppError.Parsing("Не удалось получить профиль Shikimori", it)) }
        }
    }

    private val refreshMutex = kotlinx.coroutines.sync.Mutex()

    private suspend fun executeAuthenticatedAcrossMirrors(
        allowMirrorFailoverOnHttpError: Boolean = true,
        buildRequest: (baseUrl: String, accessToken: String) -> Request,
    ): AppResult<String> {
        val token = ensureValidAccessToken(forceRefresh = false)
            ?: return AppResult.Error(AppError.Unauthorized("Войдите в Shikimori"))
        val firstRes = executeAcrossMirrors(allowMirrorFailoverOnHttpError) { base ->
            buildRequest(base, token)
        }
        if (firstRes is AppResult.Error && firstRes.error is AppError.Unauthorized) {
            val refreshed = ensureValidAccessToken(forceRefresh = true, failedAccessToken = token) ?: return firstRes
            if (refreshed != token) {
                return executeAcrossMirrors(allowMirrorFailoverOnHttpError) { base ->
                    buildRequest(base, refreshed)
                }
            }
        }
        return firstRes
    }

    private suspend fun ensureValidAccessToken(
        forceRefresh: Boolean = false,
        failedAccessToken: String? = null,
    ): String? = refreshMutex.withLock {
        val current = secureTokenStore.getSecret(KEY_ACCESS_TOKEN) ?: return@withLock null
        // Если другая корутина уже обновила токен после 401 — сразу возвращаем свежий, не сжигая одноразовый refresh_token!
        if (forceRefresh && failedAccessToken != null && current != failedAccessToken) {
            return@withLock current
        }
        val expiresAt = secureTokenStore.getSecret(KEY_EXPIRES_AT)?.toLongOrNull() ?: 0L
        val now = System.currentTimeMillis()
        if (!forceRefresh && now < expiresAt - 60_000L) return@withLock current

        val refresh = secureTokenStore.getSecret(KEY_REFRESH_TOKEN)
        val (clientId, clientSecret) = getClientCredentials()
        if (refresh.isNullOrBlank() || clientId.isBlank() || clientSecret.isBlank()) {
            return@withLock if (!forceRefresh && now < expiresAt) current else null
        }

        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", clientId)
            .add("client_secret", clientSecret)
            .add("refresh_token", refresh)
            .build()

        // Одноразовый refresh_token не ретраим по зеркалам при HTTP-ответе (только при сетевой ошибке).
        val res = executeAcrossMirrors(allowMirrorFailoverOnHttpError = false) { base ->
            Request.Builder()
                .url("$base/oauth/token")
                .header("User-Agent", USER_AGENT)
                .post(form)
                .build()
        }
        if (res is AppResult.Success) {
            runCatching { json.decodeFromString<ShikimoriTokenDto>(res.data) }.getOrNull()?.let { dto ->
                if (dto.accessToken.isNotBlank()) {
                    saveTokens(dto)
                    return@withLock dto.accessToken
                }
            }
        }
        if (!forceRefresh && now < expiresAt) current else null
    }

    private fun saveTokens(dto: ShikimoriTokenDto) {
        secureTokenStore.putSecret(KEY_ACCESS_TOKEN, dto.accessToken)
        if (dto.refreshToken.isNotBlank()) {
            secureTokenStore.putSecret(KEY_REFRESH_TOKEN, dto.refreshToken)
        }
        val expMs = System.currentTimeMillis() + (dto.expiresIn.coerceAtLeast(300L) * 1000L)
        secureTokenStore.putSecret(KEY_EXPIRES_AT, expMs.toString())
    }

    private suspend fun getMirrors(): List<String> =
        mirrorConfigManager.getCurrentMirrors().shikimoriMirrors
            .ifEmpty { listOf("https://shikimori.one", "https://shikimori.io", "https://shikimori.rip") }

    private suspend fun executeAcrossMirrors(
        allowMirrorFailoverOnHttpError: Boolean = true,
        buildRequest: (baseUrl: String) -> Request,
    ): AppResult<String> {
        val mirrors = getMirrors()
        var lastError: AppError? = null

        for (mirror in mirrors) {
            val cleanBase = mirror.trimEnd('/')
            var attempt = 0
            while (attempt < 2) {
                attempt++
                val request = buildRequest(cleanBase)
                try {
                    val outcome = okHttpClient.newCall(request).execute().use { response ->
                        val body = response.body.string()
                        when {
                            response.isSuccessful -> return AppResult.Success(body)
                            response.code == 401 -> return AppResult.Error(AppError.Unauthorized("Сессия Shikimori истекла (HTTP 401)"))
                            response.code == 429 && attempt == 1 -> {
                                val waitSec = response.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 5L) ?: 2L
                                waitSec * 1000L
                            }
                            response.code == 429 -> {
                                return AppResult.Error(AppError.Network("Shikimori временно ограничил запросы (HTTP 429)"))
                            }
                            response.code == 451 || response.code >= 500 -> {
                                lastError = AppError.BlockedOrMirrorRequired(cleanBase)
                                if (!allowMirrorFailoverOnHttpError) return AppResult.Error(lastError!!)
                                -1L
                            }
                            else -> {
                                lastError = AppError.Network("Shikimori HTTP ${response.code}")
                                if (!allowMirrorFailoverOnHttpError || response.code in 400..499) {
                                    return AppResult.Error(lastError!!)
                                }
                                -1L
                            }
                        }
                    }
                    if (outcome > 0L) {
                        kotlinx.coroutines.delay(outcome)
                        continue
                    }
                    break
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    lastError = AppError.BlockedOrMirrorRequired(
                        host = cleanBase,
                        message = e.message ?: "Ошибка соединения с $cleanBase",
                        cause = e,
                    )
                    break
                }
            }
        }
        return AppResult.Error(lastError ?: AppError.Network("Все зеркала Shikimori недоступны"))
    }

    companion object {
        const val DEFAULT_REDIRECT_URI = "aninya://auth/shikimori"
        const val OOB_REDIRECT_URI = "urn:ietf:wg:oauth:2.0:oob"
        private const val USER_AGENT = "AniNya"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val STATE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        private val ERROR_PARAM_REGEX = Regex("(?:^|[?&#])error=([^&#\\s]+)", RegexOption.IGNORE_CASE)

        private const val KEY_CLIENT_ID = "shiki_client_id"
        private const val KEY_CLIENT_SECRET = "shiki_client_secret"
        private const val KEY_ACCESS_TOKEN = "shiki_access_token"
        private const val KEY_REFRESH_TOKEN = "shiki_refresh_token"
        private const val KEY_EXPIRES_AT = "shiki_expires_at"
        private const val KEY_USER_ID = "shiki_user_id"
        private const val KEY_NICKNAME = "shiki_nickname"
        private const val KEY_AVATAR = "shiki_avatar"
        private const val KEY_OAUTH_STATE = "shiki_oauth_state"

        internal fun generateOAuthState(length: Int = 32): String {
            val rnd = SecureRandom()
            return buildString(length) {
                repeat(length) {
                    append(STATE_CHARS[rnd.nextInt(STATE_CHARS.length)])
                }
            }
        }

        internal fun extractOAuthError(raw: String): String? =
            ERROR_PARAM_REGEX.find(raw.trim())?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

        internal fun extractQueryParam(raw: String, param: String): String? {
            val trimmed = raw.trim()
            if (!trimmed.contains('=')) return null
            val regex = Regex("(?:^|[?&#])${Regex.escape(param)}=([^&#\\s]+)")
            return regex.find(trimmed)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
        }
    }
}

