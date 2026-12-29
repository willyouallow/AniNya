package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.datastore.SecureTokenStore
import com.aninya.core.model.WatchStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Instant
import javax.inject.Inject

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
    @SerialName("num_times_rewatched") val numTimesRewatched: Int = 0,
    val comments: String? = null,
    @SerialName("num_episodes_watched") val numEpisodesWatched: Int = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
)

/**
 * Клиент трекера **MyAnimeList** (официальный API v2, OAuth 2.0 PKCE `plain`, без Client Secret).
 * Токены и PKCE verifier шифруются в `SecureTokenStore` (Android Keystore AES-256-GCM).
 */
class MalTrackerClient @Inject constructor(
    okHttpClient: OkHttpClient,
    private val secureTokenStore: SecureTokenStore,
    private val oauthConfig: MalOAuthConfig,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val okHttpClient = okHttpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private class RefreshLock { val mutex = kotlinx.coroutines.sync.Mutex() }
    private val refreshMutex = secureTokenStore.profile.shared(RefreshLock::class.java) { RefreshLock() }.mutex

    val hasBuiltInClientId: Boolean
        get() = oauthConfig.isConfigured

    fun getClientId(): String =
        secureTokenStore.getSecret(KEY_CLIENT_ID)?.takeIf { it.isNotBlank() }
            ?: oauthConfig.defaultClientId.trim()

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
        val verifier = generatePkceVerifier()
        if (!secureTokenStore.putSecrets(mapOf(KEY_PKCE_VERIFIER to verifier, KEY_PENDING_ID to effectiveId))) return ""
        val encodedRedirect = URLEncoder.encode(redirectUri, "UTF-8")
        return "https://myanimelist.net/v1/oauth2/authorize" +
            "?response_type=code" +
            "&client_id=${URLEncoder.encode(effectiveId, "UTF-8")}" +
            "&code_challenge=$verifier" +
            "&code_challenge_method=plain" +
            "&redirect_uri=$encodedRedirect"
    }

    suspend fun exchangeAuthorizationCode(
        code: String,
        clientId: String = "",
        redirectUri: String = DEFAULT_REDIRECT_URI,
    ): AppResult<TrackerAccount> = withContext(ioDispatcher) {
        val effectiveId = secureTokenStore.getSecret(KEY_PENDING_ID) ?: clientId.trim().ifBlank { getClientId() }
        val verifier = secureTokenStore.getSecret(KEY_PKCE_VERIFIER)
            ?: return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_mal_pkce_session_not_found_sign_in)))
        if (code.isBlank() || effectiveId.isBlank()) {
            return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_enter_mal_client_id_and_authorization_code)))
        }

        val form = FormBody.Builder()
            .add("client_id", effectiveId)
            .add("grant_type", "authorization_code")
            .add("code", code.trim())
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
                    return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_mal_returned_no_access_token)))
                }
                fetchAndSaveMe(dto, effectiveId)
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Network(appText(TextRes.string.aninya_could_not_sign_in_to_mal, t.message), t))
        }
    }

    fun logout(): Boolean {
        val keys = listOf(
            KEY_ACCESS_TOKEN,
            KEY_REFRESH_TOKEN,
            KEY_EXPIRES_AT,
            KEY_USER_ID,
            KEY_USERNAME,
            KEY_AVATAR,
            KEY_PKCE_VERIFIER, KEY_PENDING_ID,
        )
        return secureTokenStore.putSecrets(keys.associateWith { null } + OAuthSessions.cleared("mal"))
    }

    suspend fun fetchUserAnimeList(): AppResult<List<RemoteAnimeRate>> = withContext(ioDispatcher) {
        var token = ensureValidAccessToken()
            ?: return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_sign_in_to_myanimelist)))
        var refreshedOn401 = false

        val collected = mutableListOf<RemoteAnimeRate>()
        var nextUrl: String? = "$API_BASE/users/@me/animelist?fields=list_status%7Bstatus,score,num_episodes_watched,num_times_rewatched,comments,updated_at%7D&limit=100&nsfw=true"
        var guardPages = 0

        while (nextUrl != null && guardPages < 20) {
            guardPages++
            val req = Request.Builder()
                .url(nextUrl)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            try {
                var retryPage = false
                okHttpClient.newCall(req).execute().use { resp ->
                    val body = resp.body.string()
                    if (resp.code == 401) {
                        if (!refreshedOn401) {
                            val newToken = ensureValidAccessToken(forceRefresh = true)
                            if (newToken != null) {
                                token = newToken
                                refreshedOn401 = true
                                retryPage = true
                                return@use
                            }
                        }
                        return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_myanimelist_session_expired_http_401)))
                    }
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Error(AppError.Network("MAL API HTTP ${resp.code}"))
                    }
                    val parsed = json.decodeFromString<MalAnimeListResponseDto>(body)
                    parsed.data.forEach { item ->
                        val st = item.listStatus ?: return@forEach
                        if (item.node.id > 0L) {
                            collected += RemoteAnimeRate(
                                malId = item.node.id,
                                title = item.node.title,
                                status = st.status.fromMalStatus(),
                                episodes = st.numEpisodesWatched.coerceAtLeast(0),
                                rewatchCount = st.numTimesRewatched.coerceAtLeast(0), userNote = st.comments,
                                score = st.score.coerceIn(0, 10),
                                updatedAtMs = st.updatedAt?.let(::parseMalTimestampMs) ?: 0L,
                            )
                        }
                    }
                    nextUrl = parsed.paging?.next
                }
                if (retryPage) {
                    guardPages--
                    continue
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                return@withContext AppResult.Error(AppError.Network(appText(TextRes.string.aninya_myanimelist_network_error, t.message), t))
            }
        }
        AppResult.Success(collected)
    }

    suspend fun upsertAnimeStatus(
        malId: Long,
        status: WatchStatus,
        episodes: Int,
        score: Int,
        delete: Boolean = false,
        rewatchCount: Int = 0,
        userNote: String? = null,
    ): AppResult<Unit> = withContext(ioDispatcher) {
        if (malId <= 0L) return@withContext AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_invalid_mal_id)))
        var token = ensureValidAccessToken()
            ?: return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_sign_in_to_myanimelist)))

        val form = FormBody.Builder()
            .add("status", status.toMalStatus())
            .add("num_watched_episodes", episodes.coerceAtLeast(0).toString())
            .apply {
                if (rewatchCount > 0) add("num_times_rewatched", rewatchCount.toString())
                if (userNote != null) add("comments", userNote)
                if (score in 0..10) add("score", score.toString())
            }
            .build()

        repeat(2) { attempt ->
            val req = Request.Builder()
                .url("$API_BASE/anime/$malId/my_list_status")
                .header("Authorization", "Bearer $token")
                .apply { if (delete) delete() else put(form) }
                .build()

            try {
                var retry = false
                okHttpClient.newCall(req).execute().use { resp ->
                    when {
                        resp.code == 401 && attempt == 0 -> {
                            val newToken = ensureValidAccessToken(forceRefresh = true)
                            if (newToken != null) {
                                token = newToken
                                retry = true
                            } else {
                                return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_myanimelist_session_expired)))
                            }
                        }
                        resp.code == 401 -> return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_myanimelist_session_expired)))
                        delete && resp.code == 404 -> return@withContext AppResult.Success(Unit)
                        !resp.isSuccessful -> return@withContext AppResult.Error(AppError.Network(appText(TextRes.string.aninya_mal_update_returned_http, resp.code)))
                        else -> return@withContext AppResult.Success(Unit)
                    }
                }
                if (!retry) return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_myanimelist_session_expired)))
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                return@withContext AppResult.Error(AppError.Network(appText(TextRes.string.aninya_failed_to_send_to_mal, t.message), t))
            }
        }
        AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_myanimelist_session_expired)))
    }

    private suspend fun fetchAndSaveMe(tokens: MalTokenDto, clientId: String): AppResult<TrackerAccount> {
        val token = tokens.accessToken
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
                if (dto.id <= 0L) return AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_missing_mal_profile_id)))
                val saved = secureTokenStore.putSecrets(
                    mapOf(
                        KEY_USER_ID to dto.id.toString(), KEY_USERNAME to dto.name, KEY_AVATAR to dto.picture,
                        KEY_CLIENT_ID to clientId, KEY_PKCE_VERIFIER to null, KEY_PENDING_ID to null,
                        KEY_ACCESS_TOKEN to token, KEY_REFRESH_TOKEN to tokens.refreshToken.takeIf { it.isNotBlank() },
                        KEY_EXPIRES_AT to (System.currentTimeMillis() + tokens.expiresIn * 1000L).toString(),
                    ),
                )
                if (!saved) return AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_could_not_save_myanimelist_account)))
                AppResult.Success(TrackerAccount(TRACKER_ID, dto.id, dto.name, dto.picture))
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Error(AppError.Network(appText(TextRes.string.aninya_mal_profile_error, t.message), t))
        }
    }

    private suspend fun ensureValidAccessToken(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        val cached = secureTokenStore.getSecret(KEY_ACCESS_TOKEN) ?: return null
        val expiresAt = secureTokenStore.getSecret(KEY_EXPIRES_AT)?.toLongOrNull() ?: 0L
        if (!forceRefresh && now < expiresAt - 60_000L) return cached

        refreshMutex.lock()
        return try {
            val freshNow = System.currentTimeMillis()
            val current = secureTokenStore.getSecret(KEY_ACCESS_TOKEN) ?: return null
            val currentExp = secureTokenStore.getSecret(KEY_EXPIRES_AT)?.toLongOrNull() ?: 0L
            if (!forceRefresh && freshNow < currentExp - 60_000L) return current
            if (forceRefresh && current != cached) return current

            val refresh = secureTokenStore.getSecret(KEY_REFRESH_TOKEN)
            val clientId = getClientId().takeIf { it.isNotBlank() }
            if (refresh.isNullOrBlank() || clientId == null) {
                return if (!forceRefresh && freshNow < currentExp) current else null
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
                            dto.accessToken.takeIf { saveTokens(dto) }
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
        } finally {
            refreshMutex.unlock()
        }
    }

    private fun parseMalTimestampMs(raw: String): Long? =
        runCatching { java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()

    private fun saveTokens(dto: MalTokenDto): Boolean = secureTokenStore.putSecrets(
        buildMap {
            put(KEY_ACCESS_TOKEN, dto.accessToken)
            if (dto.refreshToken.isNotBlank()) put(KEY_REFRESH_TOKEN, dto.refreshToken)
            put(KEY_EXPIRES_AT, (System.currentTimeMillis() + dto.expiresIn * 1000L).toString())
        },
    )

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
        private const val KEY_PENDING_ID = "mal_pending_client_id"
        private const val KEY_PKCE_VERIFIER = "mal_pkce_verifier"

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
