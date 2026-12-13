package com.aninya.data.catalog

import com.aninya.core.common.IoDispatcher
import com.aninya.core.network.MirrorConfigManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

data class AniListMediaEnrichment(
    val anilistId: Long,
    val bannerUrl: String?,
    val coverExtraLarge: String?,
    val averageScore: Float?,
)

@Serializable
private data class AniListGraphQlRequest(
    val query: String,
    val variables: Map<String, Long>,
)

@Serializable
private data class AniListGraphQlResponse(
    val data: AniListData? = null,
)

@Serializable
private data class AniListData(
    val Media: AniListMediaDto? = null,
)

@Serializable
private data class AniListMediaDto(
    val id: Long = 0L,
    val bannerImage: String? = null,
    val coverImage: AniListCoverDto? = null,
    val averageScore: Int? = null,
)

@Serializable
private data class AniListCoverDto(
    val extraLarge: String? = null,
)

/**
 * Клиент AniList GraphQL: обогащает карточки панорамными HD-баннерами для Hero/Details
 * и служит международным fallback-каталогом при блокировках в РФ.
 */
@Singleton
class AniListClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val mirrorConfigManager: MirrorConfigManager,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun fetchByMalId(malId: Long): AniListMediaEnrichment? = withContext(ioDispatcher) {
        val url = mirrorConfigManager.getCurrentMirrors().anilistGraphQlUrl
        val query = """
            query (${'$'}malId: Int) {
              Media(idMal: ${'$'}malId, type: ANIME) {
                id
                bannerImage
                averageScore
                coverImage { extraLarge }
              }
            }
        """.trimIndent()
        val payload = json.encodeToString(
            AniListGraphQlRequest(query = query, variables = mapOf("malId" to malId)),
        )
        runCatching {
            val request = Request.Builder()
                .url(url)
                .post(payload.toRequestBody(jsonMediaType))
                .header("Accept", "application/json")
                .build()
            okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val media = json.decodeFromString<AniListGraphQlResponse>(resp.body.string())
                    .data?.Media ?: return@runCatching null
                AniListMediaEnrichment(
                    anilistId = media.id,
                    bannerUrl = media.bannerImage,
                    coverExtraLarge = media.coverImage?.extraLarge,
                    averageScore = media.averageScore?.let { it / 10f },
                )
            }
        }.getOrNull()
    }
}
