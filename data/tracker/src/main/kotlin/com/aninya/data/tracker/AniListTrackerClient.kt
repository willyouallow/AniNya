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
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject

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
    val updatedAt: Long = 0L,
    val repeat: Int = 0,
    val notes: String? = null,
    val media: AniListMediaRefDto? = null,
)

@Serializable
private data class AniListTitleDto(val romaji: String? = null, val english: String? = null)

@Serializable
private data class AniListMediaRefDto(
    val id: Long = 0L,
    val idMal: Long? = null,
    val title: AniListTitleDto? = null,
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
 * Клиент трекера **AniList** (OAuth 2.0 Implicit Grant + GraphQL API v2).
 * Токен хранится в зашифрованном `SecureTokenStore` (Android Keystore AES-256-GCM).
 */
class AniListTrackerClient @Inject constructor(
    okHttpClient: OkHttpClient,
    private val secureTokenStore: SecureTokenStore,
    private val oauthConfig: AniListOAuthConfig,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val okHttpClient = okHttpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()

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

    fun buildAuthorizeUrl(clientId: String): String {
        val effective = clientId.trim().ifBlank { getClientId() }
        return "https://anilist.co/api/v2/oauth/authorize?client_id=${java.net.URLEncoder.encode(effective, "UTF-8")}&response_type=token"
    }

    suspend fun completeTokenLogin(rawTokenOrUri: String, clientId: String = ""): AppResult<TrackerAccount> = withContext(ioDispatcher) {
        val token = extractAccessToken(rawTokenOrUri)
            ?: return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_invalid_anilist_access_token)))
        when (val viewer = fetchViewer(token)) {
            is AppResult.Error -> viewer
            is AppResult.Success -> {
                val acc = viewer.data
                val saved = secureTokenStore.putSecrets(
                    mapOf(
                        KEY_CLIENT_ID to clientId.trim().ifBlank { getClientId() }.takeUnless {
                            it == oauthConfig.defaultClientId.trim()
                        },
                        KEY_ACCESS_TOKEN to token, KEY_USER_ID to acc.userId.toString(),
                        KEY_USERNAME to acc.username, KEY_AVATAR to acc.avatarUrl,
                    ),
                )
                if (saved) viewer else AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_could_not_save_anilist_account)))
            }
        }
    }

    fun logout(): Boolean {
        val keys = listOf(KEY_ACCESS_TOKEN, KEY_USER_ID, KEY_USERNAME, KEY_AVATAR)
        return secureTokenStore.putSecrets(keys.associateWith { null } + OAuthSessions.cleared("anilist"))
    }

    suspend fun fetchUserAnimeList(userId: Long): AppResult<List<RemoteAnimeRate>> = withContext(ioDispatcher) {
        val token = secureTokenStore.getSecret(KEY_ACCESS_TOKEN)
            ?: return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_sign_in_to_anilist)))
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
                    media { id idMal title { romaji english } }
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
                            title = media.title?.romaji ?: media.title?.english,
                            status = entry.status.fromAniListStatus(),
                            episodes = entry.progress.coerceAtLeast(0),
                            score = entry.score.toInt().coerceIn(0, 10),
                            rewatchCount = entry.repeat.coerceAtLeast(0), userNote = entry.notes,
                            updatedAtMs = entry.updatedAt * 1000L,
                        )
                    }
                    .distinctBy { it.anilistId ?: it.malId }
                AppResult.Success(entries)
            }.getOrElse { e ->
                AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_anilist_entries, e.message), e))
            }
        }
    }

    internal suspend fun deleteAnimeEntry(malId: Long?, anilistId: Long?): AppResult<Unit> = withContext(ioDispatcher) {
        val token = secureTokenStore.getSecret(KEY_ACCESS_TOKEN)
            ?: return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_sign_in_to_anilist)))
        val mediaId = anilistId?.takeIf { it > 0 } ?: malId?.let { resolveMediaIdByMalId(it, token) }
            ?: return@withContext AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_anilist_id_not_found)))
        val lookup = executeGraphQl("query { Media(id: $mediaId) { mediaListEntry { id } } }", null, token)
        if (lookup is AppResult.Error) return@withContext lookup
        val entry = json.parseToJsonElement((lookup as AppResult.Success).data).jsonObject
            .getValue("data").jsonObject.getValue("Media").jsonObject.getValue("mediaListEntry")
        if (entry == JsonNull) return@withContext AppResult.Success(Unit)
        val entryId = entry.jsonObject.getValue("id").jsonPrimitive.content.toLong()
        require(entryId > 0)
        val result = executeGraphQl("mutation { DeleteMediaListEntry(id: $entryId) { deleted } }", null, token)
        if (result is AppResult.Error) return@withContext result
        val deleted = json.parseToJsonElement((result as AppResult.Success).data).jsonObject
            .getValue("data").jsonObject.getValue("DeleteMediaListEntry").jsonObject.getValue("deleted")
        if (deleted.jsonPrimitive.content == "true") AppResult.Success(Unit)
        else AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_anilist_did_not_confirm_removal)))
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
            ?: return@withContext AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_sign_in_to_anilist)))
        val targetMediaId = anilistId?.takeIf { it > 0L }
            ?: malId?.takeIf { it > 0L }?.let { resolveMediaIdByMalId(it, token) }
            ?: return@withContext AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_anilist_id_required_for_sync)))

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
                    ?: error(appText(TextRes.string.aninya_anilist_returned_no_viewer_profile))
                if (viewer.id <= 0L) error(appText(TextRes.string.aninya_missing_anilist_user_id))
                TrackerAccount(
                    trackerId = TRACKER_ID,
                    userId = viewer.id,
                    username = viewer.name.ifBlank { "AniList #${viewer.id}" },
                    avatarUrl = viewer.avatar?.large ?: viewer.avatar?.medium,
                )
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_could_not_verify_anilist_token, it.message), it)) },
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
                                    AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_invalid_anilist_token, graphQlError)))
                                } else {
                                    AppResult.Error(AppError.Network("AniList GraphQL: $graphQlError"))
                                }
                            }
                            return AppResult.Success(body)
                        }
                        resp.code == 401 -> return AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_anilist_token_has_expired_or_is_invalid)))
                        resp.code == 429 && attempt == 1 -> {
                            val waitSec = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 5L) ?: 2L
                            waitSec * 1000L
                        }
                        resp.code == 429 -> return AppResult.Error(AppError.Network(appText(TextRes.string.aninya_anilist_rate_limit_reached_http_429)))
                        else -> return AppResult.Error(AppError.Network("AniList HTTP ${resp.code}"))
                    }
                }
                kotlinx.coroutines.delay(retryAfterMs)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                return AppResult.Error(AppError.Network(appText(TextRes.string.aninya_anilist_network_error, t.message), t))
            }
        }
        return AppResult.Error(AppError.Network(appText(TextRes.string.aninya_anilist_rate_limit_reached_http_429)))
    }

    private fun extractGraphQlError(body: String): String? = runCatching {
        val root = json.parseToJsonElement(body) as? JsonObject ?: return null
        val errors = root["errors"] as? kotlinx.serialization.json.JsonArray ?: return null
        if (errors.isEmpty()) return null
        val first = errors.firstOrNull() as? JsonObject
        val msg = (first?.get("message") as? kotlinx.serialization.json.JsonPrimitive)?.content
        msg?.takeIf { it.isNotBlank() } ?: appText(TextRes.string.aninya_invalid_graphql_response)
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

        internal fun extractAccessToken(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return null
            val regex = Regex("access_token=([^&\\s]+)")
            val fromUri = regex.find(trimmed)?.groupValues?.getOrNull(1)
            return (fromUri ?: trimmed).takeIf { it.length >= 12 && !it.contains(' ') }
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
