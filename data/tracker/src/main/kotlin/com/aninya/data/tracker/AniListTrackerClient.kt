package com.aninya.data.tracker

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.datastore.SecureTokenStore
import com.aninya.core.model.WatchStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

data class TrackerAccount(
    val trackerId: String,
    val userId: Long,
    val username: String,
    val avatarUrl: String? = null,
)

data class RemoteAnimeRate(
    val malId: Long?,
    val anilistId: Long? = null,
    val status: WatchStatus,
    val episodes: Int,
    val score: Int,
    val updatedAtMs: Long,
    val rewatchCount: Int = 0,
    val userNote: String? = null,
    val title: String? = null,
    val posterUrl: String? = null,
    val episodesTotal: Int? = null,
)

@Serializable
private data class AniListViewerResponse(
    val data: AniListViewerData? = null,
)

@Serializable
private data class AniListViewerData(
    val Viewer: AniListViewerDto? = null,
)

@Serializable
private data class AniListViewerDto(
    val id: Long = 0L,
    val name: String = "",
    val avatar: AniListAvatarDto? = null,
)

@Serializable
private data class AniListAvatarDto(
    val large: String? = null,
    val medium: String? = null,
)

@Serializable
private data class AniListCollectionResponse(
    val data: AniListCollectionData? = null,
)

@Serializable
private data class AniListCollectionData(
    val MediaListCollection: AniListMediaListCollectionDto? = null,
)

@Serializable
private data class AniListMediaListCollectionDto(
    val lists: List<AniListListGroupDto> = emptyList(),
)

@Serializable
private data class AniListListGroupDto(
    val entries: List<AniListEntryDto> = emptyList(),
)

@Serializable
private data class AniListEntryDto(
    val status: String? = null,
    val score: Double = 0.0,
    val progress: Int = 0,
    val repeat: Int = 0,
    val notes: String? = null,
    val updatedAt: Long = 0L,
    val media: AniListMediaRefDto? = null,
)

@Serializable
private data class AniListMediaRefDto(
    val id: Long = 0L,
    val idMal: Long? = null,
    val episodes: Int? = null,
    val title: AniListTitleDto? = null,
    val coverImage: AniListCoverImageDto? = null,
)

@Serializable
private data class AniListTitleDto(
    val romaji: String? = null,
    val english: String? = null,
)

@Serializable
private data class AniListCoverImageDto(
    val large: String? = null,
)

@Serializable
private data class AniListMediaResolveResponse(
    val data: AniListMediaResolveData? = null,
)

@Serializable
private data class AniListMediaResolveData(
    val Media: AniListMediaRefDto? = null,
)

/**
 * Клиент трекера **AniList** (OAuth 2.0 Implicit Grant с CSRF `state` + GraphQL API v2).
 * Токен хранится в зашифрованном `SecureTokenStore` (Android Keystore AES-256-GCM).
 */
@Singleton
class AniListTrackerClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val secureTokenStore: SecureTokenStore,
    private val oauthConfig: AniListOAuthConfig,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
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

    fun buildAuthorizeUrl(clientId: String): String {
        val effective = clientId.trim().ifBlank { getClientId() }
        val state = ShikimoriClient.generateOAuthState()
        pendingOAuthState = state
        secureTokenStore.putSecret(KEY_OAUTH_STATE, state)
        return "https://anilist.co/api/v2/oauth/authorize?client_id=$effective&response_type=token&state=$state"
    }

    suspend fun completeTokenLogin(
        rawTokenOrUri: String,
        state: String? = null,
    ): AppResult<TrackerAccount> = withContext(ioDispatcher) {
        val oauthError = ShikimoriClient.extractOAuthError(rawTokenOrUri)
        if (oauthError != null) {
            return@withContext AppResult.Error(AppError.Unauthorized("Авторизация AniList отклонена: $oauthError"))
        }
        val receivedState = state?.takeIf { it.isNotBlank() }
            ?: ShikimoriClient.extractQueryParam(rawTokenOrUri, "state")
        if (!receivedState.isNullOrBlank()) {
            val expected = pendingOAuthState ?: secureTokenStore.getSecret(KEY_OAUTH_STATE)
            if (expected.isNullOrBlank() || expected != receivedState.trim()) {
                return@withContext AppResult.Error(AppError.Unauthorized("Ошибка проверки OAuth state AniList (CSRF). Попробуйте снова."))
            }
        }
        val token = extractAccessToken(rawTokenOrUri)
            ?: return@withContext AppResult.Error(AppError.Unauthorized("Некорректный access_token AniList"))
        secureTokenStore.putSecret(KEY_ACCESS_TOKEN, token)
        when (val viewer = fetchViewer(token)) {
            is AppResult.Error -> {
                secureTokenStore.removeSecret(KEY_ACCESS_TOKEN)
                viewer
            }
            is AppResult.Success -> {
                pendingOAuthState = null
                secureTokenStore.removeSecret(KEY_OAUTH_STATE)
                val acc = viewer.data
                secureTokenStore.putSecret(KEY_USER_ID, acc.userId.toString())
                secureTokenStore.putSecret(KEY_USERNAME, acc.username)
                acc.avatarUrl?.let { secureTokenStore.putSecret(KEY_AVATAR, it) }
                AppResult.Success(acc)
            }
        }
    }

    fun logout() {
        pendingOAuthState = null
        listOf(KEY_ACCESS_TOKEN, KEY_USER_ID, KEY_USERNAME, KEY_AVATAR, KEY_OAUTH_STATE).forEach {
            secureTokenStore.removeSecret(it)
        }
    }

    suspend fun fetchUserAnimeList(userId: Long): AppResult<List<RemoteAnimeRate>> = withContext(ioDispatcher) {
        val token = secureTokenStore.getSecret(KEY_ACCESS_TOKEN)
            ?: return@withContext AppResult.Error(AppError.Unauthorized("Войдите в AniList"))
        val query = """
            query (${'$'}userId: Int) {
              MediaListCollection(userId: ${'$'}userId, type: ANIME) {
                lists {
                  entries {
                    status
                    score(format: POINT_10)
                    progress
                    repeat
                    notes
                    updatedAt
                    media {
                      id
                      idMal
                      episodes
                      title { romaji english }
                      coverImage { large }
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val vars = buildJsonObject { put("userId", userId) }
        when (val res = executeGraphQl(query, vars, token)) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                val parsed = json.decodeFromString<AniListCollectionResponse>(res.data)
                val entries = parsed.data?.MediaListCollection?.lists.orEmpty()
                    .flatMap { it.entries }
                    .mapNotNull { entry ->
                        val media = entry.media ?: return@mapNotNull null
                        RemoteAnimeRate(
                            malId = media.idMal,
                            anilistId = media.id,
                            status = entry.status.fromAniListStatus(),
                            episodes = entry.progress.coerceAtLeast(0),
                            score = entry.score.toInt().coerceIn(0, 10),
                            updatedAtMs = entry.updatedAt * 1000L,
                            rewatchCount = entry.repeat.coerceAtLeast(0),
                            userNote = entry.notes?.takeIf { it.isNotBlank() },
                            title = media.title?.english?.takeIf { it.isNotBlank() }
                                ?: media.title?.romaji?.takeIf { it.isNotBlank() },
                            posterUrl = media.coverImage?.large,
                            episodesTotal = media.episodes,
                        )
                    }
                    .distinctBy { it.anilistId ?: it.malId }
                AppResult.Success(entries)
            }.getOrElse { e ->
                AppResult.Error(AppError.Parsing("Ошибка разбора списка AniList: ${e.message}", e))
            }
        }
    }

    suspend fun upsertAnimeEntry(
        malId: Long?,
        anilistId: Long?,
        status: WatchStatus,
        episodes: Int,
        score: Int,
        rewatchCount: Int = 0,
        userNote: String? = null,
    ): AppResult<Unit> = withContext(ioDispatcher) {
        val token = secureTokenStore.getSecret(KEY_ACCESS_TOKEN)
            ?: return@withContext AppResult.Error(AppError.Unauthorized("Войдите в AniList"))
        val targetMediaId = anilistId?.takeIf { it > 0L }
            ?: malId?.takeIf { it > 0L }?.let { resolveMediaIdByMalId(it, token) }
            ?: return@withContext AppResult.Error(AppError.Unknown("Не найден AniList ID для синхронизации"))

        val varDecls = mutableListOf(
            "\$mediaId: Int",
            "\$status: MediaListStatus",
            "\$progress: Int",
        )
        val argAssigns = mutableListOf(
            "mediaId: \$mediaId",
            "status: \$status",
            "progress: \$progress",
        )
        val vars = buildJsonObject {
            put("mediaId", targetMediaId)
            put("status", status.toAniListStatus())
            put("progress", episodes.coerceAtLeast(0))
            // Не перетираем удалённую оценку нулём, если локальная оценка не задана.
            if (score in 1..10) {
                varDecls += "\$scoreRaw: Int"
                argAssigns += "scoreRaw: \$scoreRaw"
                put("scoreRaw", score * 10)
            }
            if (rewatchCount > 0) {
                varDecls += "\$repeat: Int"
                argAssigns += "repeat: \$repeat"
                put("repeat", rewatchCount)
            }
            if (userNote != null) {
                varDecls += "\$notes: String"
                argAssigns += "notes: \$notes"
                put("notes", userNote)
            }
        }

        val mutation = """
            mutation (${varDecls.joinToString(", ")}) {
              SaveMediaListEntry(${argAssigns.joinToString(", ")}) {
                id
              }
            }
        """.trimIndent()
        when (val res = executeGraphQl(mutation, vars, token)) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(Unit)
        }
    }

    private suspend fun fetchViewer(token: String): AppResult<TrackerAccount> {
        val query = "{ Viewer { id name avatar { large medium } } }"
        return when (val res = executeGraphQl(query, null, token)) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                val viewer = json.decodeFromString<AniListViewerResponse>(res.data).data?.Viewer
                    ?: error("AniList не вернул профиль Viewer")
                if (viewer.id <= 0L) error("Пустой ID пользователя AniList")
                TrackerAccount(
                    trackerId = TRACKER_ID,
                    userId = viewer.id,
                    username = viewer.name.ifBlank { "AniList #${viewer.id}" },
                    avatarUrl = viewer.avatar?.large ?: viewer.avatar?.medium,
                )
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Unauthorized("Не удалось проверить токен AniList: ${it.message}", it)) },
            )
        }
    }

    private suspend fun resolveMediaIdByMalId(malId: Long, token: String): Long? {
        val query = "query (${'$'}idMal: Int) { Media(idMal: ${'$'}idMal, type: ANIME) { id } }"
        val vars = buildJsonObject { put("idMal", malId) }
        val res = executeGraphQl(query, vars, token) as? AppResult.Success ?: return null
        return runCatching {
            json.decodeFromString<AniListMediaResolveResponse>(res.data).data?.Media?.id
        }.getOrNull()?.takeIf { it > 0L }
    }

    private suspend fun executeGraphQl(
        query: String,
        variables: JsonObject?,
        token: String,
    ): AppResult<String> {
        val bodyJson = buildJsonObject {
            put("query", query)
            if (variables != null) put("variables", variables)
        }
        val payload = json.encodeToString(bodyJson)
        var attempt = 0
        while (attempt < 2) {
            attempt++
            val req = Request.Builder()
                .url(ENDPOINT)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            try {
                val retryAfterMs = okHttpClient.newCall(req).execute().use { resp ->
                    val body = resp.body.string()
                    when {
                        resp.isSuccessful -> {
                            val graphQlError = extractGraphQlError(body)
                            if (graphQlError != null) {
                                val isAuthErr = graphQlError.contains("invalid token", ignoreCase = true) ||
                                    graphQlError.contains("unauthorized", ignoreCase = true)
                                return if (isAuthErr) {
                                    AppResult.Error(AppError.Unauthorized("Токен AniList недействителен: $graphQlError"))
                                } else {
                                    AppResult.Error(AppError.Network("AniList GraphQL: $graphQlError"))
                                }
                            }
                            return AppResult.Success(body)
                        }
                        resp.code == 401 -> return AppResult.Error(AppError.Unauthorized("Токен AniList истёк или недействителен"))
                        resp.code == 429 && attempt == 1 -> {
                            val waitSec = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 5L) ?: 2L
                            waitSec * 1000L
                        }
                        resp.code == 429 -> return AppResult.Error(AppError.Network("AniList временно ограничил запросы (HTTP 429)"))
                        else -> return AppResult.Error(AppError.Network("AniList HTTP ${resp.code}"))
                    }
                }
                kotlinx.coroutines.delay(retryAfterMs)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                return AppResult.Error(AppError.Network("Ошибка сети AniList: ${t.message}", t))
            }
        }
        return AppResult.Error(AppError.Network("AniList временно ограничил запросы (HTTP 429)"))
    }

    private fun extractGraphQlError(body: String): String? = runCatching {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return null
        val errors = root["errors"] as? kotlinx.serialization.json.JsonArray ?: return null
        if (errors.isEmpty()) return null
        val first = errors.firstOrNull() as? JsonObject
        val msg = (first?.get("message") as? kotlinx.serialization.json.JsonPrimitive)?.content
        msg?.takeIf { it.isNotBlank() } ?: "Ошибка ответа GraphQL"
    }.getOrNull()

    companion object {
        const val TRACKER_ID = "ANILIST"
        const val REDIRECT_URI = "aninya://auth/anilist"
        private const val ENDPOINT = "https://graphql.anilist.co"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private const val KEY_CLIENT_ID = "anilist_client_id"
        private const val KEY_ACCESS_TOKEN = "anilist_access_token"
        private const val KEY_USER_ID = "anilist_user_id"
        private const val KEY_USERNAME = "anilist_username"
        private const val KEY_AVATAR = "anilist_avatar"
        private const val KEY_OAUTH_STATE = "anilist_oauth_state"

        internal fun extractAccessToken(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return null
            // Отклоняем OAuth error-колбэки (?error=access_denied и т.п.)
            if (ShikimoriClient.extractOAuthError(trimmed) != null) return null
            val regex = Regex("(?:^|[?&#])access_token=([^&#\\s]+)")
            val fromUri = regex.find(trimmed)?.groupValues?.getOrNull(1)
            if (fromUri != null) {
                return fromUri.takeIf { it.length >= 12 && !it.contains(' ') }
            }
            // Если это URI или query/fragment-строка без access_token — НЕ принимаем её как сырой токен!
            if (trimmed.contains("://") || trimmed.contains('?') || trimmed.contains('#') || trimmed.contains('&') || trimmed.contains('=')) {
                return null
            }
            return trimmed.takeIf { it.length >= 12 && !it.contains(' ') }
        }

        internal fun WatchStatus.toAniListStatus(): String = when (this) {
            WatchStatus.WATCHING -> "CURRENT"
            WatchStatus.COMPLETED -> "COMPLETED"
            WatchStatus.PLANNED -> "PLANNING"
            WatchStatus.ON_HOLD -> "PAUSED"
            WatchStatus.DROPPED -> "DROPPED"
        }

        internal fun String?.fromAniListStatus(): WatchStatus = when (this?.uppercase()) {
            "CURRENT", "REPEATING" -> WatchStatus.WATCHING
            "COMPLETED" -> WatchStatus.COMPLETED
            "PLANNING" -> WatchStatus.PLANNED
            "PAUSED" -> WatchStatus.ON_HOLD
            "DROPPED" -> WatchStatus.DROPPED
            else -> WatchStatus.PLANNED
        }
    }
}

