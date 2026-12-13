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

@Serializable
private data class AniListCharsResponse(
    val data: AniListCharsData? = null,
)

@Serializable
private data class AniListCharsData(
    val Media: AniListCharsMedia? = null,
)

@Serializable
private data class AniListCharsMedia(
    val characters: AniListCharConnection? = null,
)

@Serializable
private data class AniListCharConnection(
    val edges: List<AniListCharEdge> = emptyList(),
)

@Serializable
private data class AniListCharEdge(
    val role: String? = null,
    val node: AniListCharNode? = null,
    val voiceActors: List<AniListVoiceActorNode> = emptyList(),
)

@Serializable
private data class AniListCharNode(
    val id: Long = 0L,
    val name: AniListNameNode? = null,
    val image: AniListImageNode? = null,
)

@Serializable
private data class AniListVoiceActorNode(
    val id: Long = 0L,
    val name: AniListNameNode? = null,
    val image: AniListImageNode? = null,
)

@Serializable
private data class AniListNameNode(
    val full: String? = null,
)

@Serializable
private data class AniListImageNode(
    val medium: String? = null,
)

data class AniListCharacterSeiyuu(
    val characterName: String,
    val characterImageUrl: String?,
    val isMain: Boolean,
    val seiyuuName: String?,
    val seiyuuImageUrl: String?,
)

/**
 * Клиент AniList GraphQL: обогащает карточки панорамными HD-баннерами для Hero/Details,
 * подтягивает японских сэйю для персонажей и служит международным fallback-каталогом.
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

    suspend fun fetchCharactersWithSeiyuu(malId: Long): List<AniListCharacterSeiyuu> = withContext(ioDispatcher) {
        val url = mirrorConfigManager.getCurrentMirrors().anilistGraphQlUrl
        val query = """
            query (${'$'}malId: Int) {
              Media(idMal: ${'$'}malId, type: ANIME) {
                characters(sort: [ROLE, RELEVANCE], perPage: 16) {
                  edges {
                    role
                    node {
                      id
                      name { full }
                      image { medium }
                    }
                    voiceActors(language: JAPANESE, sort: RELEVANCE) {
                      id
                      name { full }
                      image { medium }
                    }
                  }
                }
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
                if (!resp.isSuccessful) return@runCatching emptyList()
                val edges = json.decodeFromString<AniListCharsResponse>(resp.body.string())
                    .data?.Media?.characters?.edges.orEmpty()
                edges.mapNotNull { edge ->
                    val charName = edge.node?.name?.full?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val va = edge.voiceActors.firstOrNull()
                    AniListCharacterSeiyuu(
                        characterName = charName,
                        characterImageUrl = edge.node.image?.medium,
                        isMain = edge.role.equals("MAIN", ignoreCase = true),
                        seiyuuName = va?.name?.full?.takeIf { it.isNotBlank() },
                        seiyuuImageUrl = va?.image?.medium,
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
