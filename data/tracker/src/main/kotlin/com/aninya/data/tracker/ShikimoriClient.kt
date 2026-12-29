package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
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
import javax.inject.Inject

/**
 * REST-клиент Shikimori API v1/v2 с автоматическим перебором зеркал (`.one`/`.io`/`.rip`),
 * OAuth 2.0 (шифрование токенов в Android Keystore AES-256-GCM) и загрузкой комментариев.
 */
class ShikimoriClient @Inject constructor(
    okHttpClient: OkHttpClient,
    private val mirrorConfigManager: MirrorConfigManager,
    private val secureTokenStore: SecureTokenStore,
    private val oauthConfig: ShikimoriOAuthConfig,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val okHttpClient = okHttpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()

    val hasBuiltInCredentials: Boolean
        get() = oauthConfig.isConfigured

    fun getSavedAccount(): ShikimoriAccount? {
        val uid = secureTokenStore.getSecret(KEY_USER_ID)?.toLongOrNull() ?: return null
        val nick = secureTokenStore.getSecret(KEY_NICKNAME) ?: return null
        val avatar = secureTokenStore.getSecret(KEY_AVATAR)
        return ShikimoriAccount(userId = uid, nickname = nick, avatarUrl = avatar)
    }

    fun getClientCredentials(): Pair<String, String> {
        val savedId = secureTokenStore.getSecret(KEY_CLIENT_ID).orEmpty().trim()
        val savedSecret = secureTokenStore.getSecret(KEY_CLIENT_SECRET).orEmpty().trim()
        return if (savedId.isNotBlank() && savedSecret.isNotBlank()) {
            savedId to savedSecret
        } else {
            oauthConfig.defaultClientId.trim() to oauthConfig.defaultClientSecret.trim()
        }
    }

    suspend fun buildAuthorizeUrl(
        clientId: String,
        redirectUri: String = DEFAULT_REDIRECT_URI,
    ): String {
        val base = getMirrors().first().trimEnd('/')
        val encodedRedirect = URLEncoder.encode(redirectUri, "UTF-8")
        val encodedScope = URLEncoder.encode("user_rates comments", "UTF-8")
        return "$base/oauth/authorize?client_id=${URLEncoder.encode(clientId.trim(), "UTF-8")}&redirect_uri=$encodedRedirect&response_type=code&scope=$encodedScope"
    }

    suspend fun exchangeAuthorizationCode(
        code: String,
        clientId: String,
        clientSecret: String,
        redirectUri: String = DEFAULT_REDIRECT_URI,
    ): AppResult<ShikimoriAccount> = withContext(ioDispatcher) {
        if (code.isBlank() || clientId.isBlank() || clientSecret.isBlank()) {
            return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_enter_client_id_client_secret_and_authorization)))
        }

        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", clientId.trim())
            .add("client_secret", clientSecret.trim())
            .add("code", code.trim())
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
                    ?: return@withContext AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_invalid_shikimori_oauth_response)))
                if (dto.accessToken.isBlank()) {
                    return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_shikimori_returned_no_access_token)))
                }
                fetchAndSaveWhoAmI(dto, clientId, clientSecret)
            }
        }
    }

    fun logout(): Boolean {
        val keys = listOf(KEY_ACCESS_TOKEN, KEY_REFRESH_TOKEN, KEY_EXPIRES_AT, KEY_USER_ID, KEY_NICKNAME, KEY_AVATAR)
        return secureTokenStore.putSecrets(keys.associateWith { null } + OAuthSessions.cleared("shikimori"))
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
            }.getOrElse { AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_user_rates), it)) }
        }
    }

    internal suspend fun deleteUserRate(userId: Long, animeId: Long): AppResult<Unit> = withContext(ioDispatcher) {
        val lookup = executeAuthenticatedAcrossMirrors { base, token ->
            Request.Builder().url("$base/api/v2/user_rates?user_id=$userId&target_type=Anime&target_id=$animeId")
                .header("User-Agent", USER_AGENT).header("Authorization", "Bearer $token").get().build()
        }
        if (lookup is AppResult.Error) return@withContext lookup
        val rates = json.decodeFromString<List<ShikimoriUserRateDto>>((lookup as AppResult.Success).data)
        val rate = rates.firstOrNull { it.targetId == animeId && it.userId == userId && it.targetType == "Anime" }
            ?: return@withContext if (rates.isEmpty()) AppResult.Success(Unit)
            else AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_verify_shikimori_entry)))
        require(rate.id > 0)
        when (val result = executeAuthenticatedAcrossMirrors(false) { base, token ->
            Request.Builder().url("$base/api/v2/user_rates/${rate.id}")
                .header("User-Agent", USER_AGENT).header("Authorization", "Bearer $token").delete().build()
        }) {
            is AppResult.Success -> AppResult.Success(Unit)
            is AppResult.Error -> result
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
                put("score", payload.score.coerceIn(0, 10))
                if (payload.rewatchCount > 0) put("rewatches", payload.rewatchCount)
                payload.userNote?.let { put("text", it) }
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
                        authorNickname = dto.user?.nickname?.ifBlank { appText(TextRes.string.aninya_anonymous) } ?: appText(TextRes.string.aninya_anonymous),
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
            }.getOrElse { AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_shikimori_comments), it)) }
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

    private suspend fun fetchAndSaveWhoAmI(
        tokens: ShikimoriTokenDto, clientId: String, clientSecret: String,
    ): AppResult<ShikimoriAccount> {
        val token = tokens.accessToken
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
                if (dto.id <= 0L) error(appText(TextRes.string.aninya_missing_user_id))
                val useDefaults = clientId.trim() == oauthConfig.defaultClientId.trim() &&
                    clientSecret.trim() == oauthConfig.defaultClientSecret.trim()
                val saved = secureTokenStore.putSecrets(
                    mapOf(
                        KEY_USER_ID to dto.id.toString(), KEY_NICKNAME to dto.nickname, KEY_AVATAR to dto.avatar,
                        KEY_CLIENT_ID to clientId.trim().takeUnless { useDefaults },
                        KEY_CLIENT_SECRET to clientSecret.trim().takeUnless { useDefaults },
                        KEY_ACCESS_TOKEN to token, KEY_REFRESH_TOKEN to tokens.refreshToken.takeIf { it.isNotBlank() },
                        KEY_EXPIRES_AT to (System.currentTimeMillis() + tokens.expiresIn * 1000L).toString(),
                    ),
                )
                if (!saved) return AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_could_not_save_shikimori_account)))
                AppResult.Success(ShikimoriAccount(dto.id, dto.nickname, dto.avatar))
            }.getOrElse { AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_load_shikimori_profile), it)) }
        }
    }

    private class RefreshLock { val mutex = kotlinx.coroutines.sync.Mutex() }
    private val refreshMutex = secureTokenStore.profile.shared(RefreshLock::class.java) { RefreshLock() }.mutex

    private suspend fun executeAuthenticatedAcrossMirrors(
        allowMirrorFailoverOnHttpError: Boolean = true,
        buildRequest: (baseUrl: String, accessToken: String) -> Request,
    ): AppResult<String> {
        val token = ensureValidAccessToken(forceRefresh = false)
            ?: return AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_sign_in_to_shikimori)))
        val firstRes = executeAcrossMirrors(allowMirrorFailoverOnHttpError) { base ->
            buildRequest(base, token)
        }
        if (firstRes is AppResult.Error && firstRes.error is AppError.Unauthorized) {
            val refreshed = ensureValidAccessToken(forceRefresh = true) ?: return firstRes
            if (refreshed != token) {
                return executeAcrossMirrors(allowMirrorFailoverOnHttpError) { base ->
                    buildRequest(base, refreshed)
                }
            }
        }
        return firstRes
    }

    private suspend fun ensureValidAccessToken(forceRefresh: Boolean = false): String? = refreshMutex.withLock {
        val current = secureTokenStore.getSecret(KEY_ACCESS_TOKEN) ?: return@withLock null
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
                    if (!saveTokens(dto)) return@withLock null
                    return@withLock dto.accessToken
                }
            }
        }
        if (!forceRefresh && now < expiresAt) current else null
    }

    private fun saveTokens(dto: ShikimoriTokenDto): Boolean = secureTokenStore.putSecrets(
        buildMap {
            put(KEY_ACCESS_TOKEN, dto.accessToken)
            if (dto.refreshToken.isNotBlank()) put(KEY_REFRESH_TOKEN, dto.refreshToken)
            put(KEY_EXPIRES_AT, (System.currentTimeMillis() + dto.expiresIn * 1000L).toString())
        },
    )

    private suspend fun getMirrors(): List<String> =
        accountMirrors(mirrorConfigManager.getCurrentMirrors().shikimoriMirrors)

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
                            response.code == 401 -> return AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_shikimori_session_expired_http_401)))
                            response.code == 429 && attempt == 1 -> {
                                val waitSec = response.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 5L) ?: 2L
                                waitSec * 1000L
                            }
                            response.code == 451 || response.code >= 500 -> {
                                lastError = AppError.BlockedOrMirrorRequired(cleanBase)
                                if (!allowMirrorFailoverOnHttpError) return AppResult.Error(lastError)
                                -1L
                            }
                            else -> {
                                lastError = AppError.Network("Shikimori HTTP ${response.code}")
                                if (!allowMirrorFailoverOnHttpError || response.code in 400..499) {
                                    return AppResult.Error(lastError)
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
                        message = e.message ?: appText(TextRes.string.aninya_could_not_connect_to_293, cleanBase),
                        cause = e,
                    )
                    break
                }
            }
        }
        return AppResult.Error(lastError ?: AppError.Network(appText(TextRes.string.aninya_all_shikimori_mirrors_are_unavailable)))
    }

    companion object {
        // Remote catalogue configuration can reorder known API origins, never add a token recipient.
        internal fun accountMirrors(configured: List<String>): List<String> {
            val trusted = com.aninya.core.model.MirrorConfig().shikimoriMirrors
            return configured.map { it.trimEnd('/') }.filter { it in trusted }.distinct().ifEmpty { trusted }
        }

        const val DEFAULT_REDIRECT_URI = "aninya://auth/shikimori"
        const val OOB_REDIRECT_URI = "urn:ietf:wg:oauth:2.0:oob"
        private const val USER_AGENT = "AniNya"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private const val KEY_CLIENT_ID = "shiki_client_id"
        private const val KEY_CLIENT_SECRET = "shiki_client_secret"
        private const val KEY_ACCESS_TOKEN = "shiki_access_token"
        private const val KEY_REFRESH_TOKEN = "shiki_refresh_token"
        private const val KEY_EXPIRES_AT = "shiki_expires_at"
        private const val KEY_USER_ID = "shiki_user_id"
        private const val KEY_NICKNAME = "shiki_nickname"
        private const val KEY_AVATAR = "shiki_avatar"
    }
}
