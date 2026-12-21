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
    val streamingEpisodes: List<AniListStreamingEpisodeDto> = emptyList(),
)

@Serializable
private data class AniListStreamingEpisodeDto(
    val title: String? = null,
    val thumbnail: String? = null,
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

data class AniListRichExtras(
    val characters: List<AniListCharacterSeiyuu> = emptyList(),
    val episodePreviews: List<EpisodePreviewInfo> = emptyList(),
)

/**
 * Клиент AniList GraphQL: обогащает карточки панорамными HD-баннерами для Hero/Details,
 * подтягивает японских сэйю для персонажей и превью-кадры серий (`streamingEpisodes`).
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

    suspend fun fetchCharactersWithSeiyuu(malId: Long): List<AniListCharacterSeiyuu> =
        fetchRichExtras(malId = malId, anilistId = null).characters

    suspend fun fetchRichExtras(
        malId: Long?,
        anilistId: Long? = null,
    ): AniListRichExtras = withContext(ioDispatcher) {
        val (argDecl, argUse, idValue) = when {
            malId != null && malId > 0L -> Triple("\$id: Int", "idMal: \$id", malId)
            anilistId != null && anilistId > 0L -> Triple("\$id: Int", "id: \$id", anilistId)
            else -> return@withContext AniListRichExtras()
        }
        val url = mirrorConfigManager.getCurrentMirrors().anilistGraphQlUrl
        val query = """
            query ($argDecl) {
              Media($argUse, type: ANIME) {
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
                streamingEpisodes {
                  title
                  thumbnail
                }
              }
            }
        """.trimIndent()
        val payload = json.encodeToString(
            AniListGraphQlRequest(query = query, variables = mapOf("id" to idValue)),
        )
        runCatching {
            val request = Request.Builder()
                .url(url)
                .post(payload.toRequestBody(jsonMediaType))
                .header("Accept", "application/json")
                .build()
            okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching AniListRichExtras()
                val media = json.decodeFromString<AniListCharsResponse>(resp.body.string())
                    .data?.Media ?: return@runCatching AniListRichExtras()
                val characters = media.characters?.edges.orEmpty().mapNotNull { edge ->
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
                val previews = parseStreamingEpisodes(
                    media.streamingEpisodes.map { it.title to it.thumbnail },
                )
                AniListRichExtras(
                    characters = characters,
                    episodePreviews = previews,
                )
            }
        }.getOrDefault(AniListRichExtras())
    }

    companion object {
        private val EPISODE_NUM_REGEX = Regex("""(?i)\b(?:episode|ep\.?|серия)\s*(\d+(?:\.\d+)?)""")
        private val LEADING_NUM_REGEX = Regex("""^\s*(\d+(?:\.\d+)?)\s*[-:.–—]""")
        private val EPISODE_PREFIX_REGEX = Regex("""(?i)^\s*(?:(?:episode|ep\.?|серия)\s*)?\d+\s*[-:.–—]?\s*""")

        internal fun parseStreamingEpisodes(
            rawEntries: List<Pair<String?, String?>>,
        ): List<EpisodePreviewInfo> {
            val byNumber = LinkedHashMap<Int, EpisodePreviewInfo>()
            for ((rawTitle, rawThumb) in rawEntries) {
                val thumb = rawThumb?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    ?: continue
                val title = rawTitle?.trim().orEmpty()
                val rawNum = EPISODE_NUM_REGEX.find(title)?.groupValues?.getOrNull(1)
                    ?: LEADING_NUM_REGEX.find(title)?.groupValues?.getOrNull(1)
                    ?: continue
                // Пропускаем дробные спецвыпуски/рекапы (например, "Episode 12.5"), чтобы не перезаписывать целые серии
                if (rawNum.contains('.')) continue
                val epNum = rawNum.toIntOrNull() ?: continue
                if (epNum <= 0) continue
                val cleanTitle = EPISODE_PREFIX_REGEX.replace(title, "").trim().takeIf { it.isNotBlank() }
                byNumber.putIfAbsent(
                    epNum,
                    EpisodePreviewInfo(
                        episodeNumber = epNum,
                        thumbnailUrl = thumb,
                        title = cleanTitle,
                    ),
                )
            }
            return byNumber.values.sortedBy { it.episodeNumber }
        }
    }
}
