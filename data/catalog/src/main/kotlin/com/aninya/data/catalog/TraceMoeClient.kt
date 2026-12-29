package com.aninya.data.catalog

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.model.Anime
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import kotlin.math.roundToInt

data class TraceMoeMatch(
    val anilistId: Long,
    val malId: Long?,
    val animeId: String?,
    val title: String,
    val titleNative: String?,
    val posterUrl: String?,
    val episode: Int?,
    val fromSec: Double,
    val toSec: Double,
    val similarity: Float,
    val previewImageUrl: String?,
    val isAdult: Boolean = false,
) {
    val similarityPercent: Int get() = (similarity * 100f).roundToInt().coerceIn(0, 100)
    val timecodeFormatted: String get() = TraceMoeClient.formatTimecode(fromSec)
}

@Serializable
internal data class TraceMoeResponseDto(
    val frameCount: Long = 0L,
    val error: String = "",
    val result: List<TraceMoeResultDto> = emptyList(),
)

@Serializable
internal data class TraceMoeResultDto(
    val anilist: TraceMoeAnilistDto? = null,
    val filename: String = "",
    val episode: JsonElement? = null,
    val from: Double = 0.0,
    val to: Double = 0.0,
    val similarity: Double = 0.0,
    val image: String? = null,
    val video: String? = null,
)

@Serializable
internal data class TraceMoeAnilistDto(
    val id: Long = 0L,
    val idMal: Long? = null,
    val title: TraceMoeTitleDto? = null,
    val isAdult: Boolean = false,
)

@Serializable
internal data class TraceMoeTitleDto(
    val native: String? = null,
    val romaji: String? = null,
    val english: String? = null,
)

/**
 * Клиент открытого сервиса распознавания аниме по кадру / скриншоту **trace.moe**
 * с автоматическим обогащением русских названий и постеров через [ShikimoriCatalogClient].
 */
class TraceMoeClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val shikimoriCatalogClient: ShikimoriCatalogClient,
    private val catalogRepository: CatalogRepository,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    suspend fun searchByImage(
        imageBytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): AppResult<List<TraceMoeMatch>> = withContext(ioDispatcher) {
        if (imageBytes.isEmpty()) {
            return@withContext AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_empty_image)))
        }
        runCatching {
            val request = Request.Builder()
                .url("https://api.trace.moe/search?anilistInfo&cutBorders")
                .header("Accept", "application/json")
                .post(imageBytes.toRequestBody(mimeType.toMediaType()))
                .build()

            val bodyStr = okHttpClient.newCall(request).execute().use { resp ->
                val text = resp.body.string()
                if (!resp.isSuccessful) {
                    error("trace.moe HTTP ${resp.code}: ${text.take(180)}")
                }
                text
            }

            val rawMatches = parseSearchResponse(bodyStr, json)
            if (rawMatches.isEmpty()) return@runCatching emptyList()

            // Обогащаем русские названия и постеры через Shikimori GraphQL пакетно (1 запрос)
            val malIds = rawMatches.mapNotNull { it.malId }.distinct()
            val shikiByMalId: Map<Long, Anime> = if (malIds.isNotEmpty()) {
                when (val res = shikimoriCatalogClient.fetchByIds(malIds)) {
                    is AppResult.Success -> res.data.mapNotNull { item -> item.malId?.let { it to item } }.toMap()
                    is AppResult.Error -> emptyMap()
                }
            } else {
                emptyMap()
            }

            // The numeric namespaces can overlap. Only use a Shikimori result with a confirmed MAL link.
            val titles = rawMatches.map { match ->
                val verified = match.malId?.let { shikiByMalId[it] }
                    ?.takeIf { it.anilistId == null || it.anilistId == match.anilistId }
                verified?.copy(anilistId = match.anilistId) ?: Anime(
                    id = requireNotNull(match.animeId), anilistId = match.anilistId, malId = match.malId,
                    titleRu = match.title, posterUrl = match.posterUrl,
                )
            }
            val cached = catalogRepository.cacheAnimeList(titles, metadataOnly = true)
            rawMatches.mapIndexed { i, match ->
                val anime = cached[i]
                match.copy(
                    animeId = anime.id,
                    title = anime.titleRu.ifBlank { match.title },
                    posterUrl = anime.posterUrl ?: match.posterUrl,
                )
            }
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                AppResult.Error(AppError.Network(appText(TextRes.string.aninya_screenshot_search_failed, e.message), e))
            },
        )
    }

    companion object {
        internal fun parseSearchResponse(rawJson: String, json: Json): List<TraceMoeMatch> {
            val parsed = json.decodeFromString<TraceMoeResponseDto>(rawJson)
            if (parsed.error.isNotBlank()) {
                error("trace.moe: ${parsed.error}")
            }
            val seenKeys = HashSet<String>()
            val matches = mutableListOf<TraceMoeMatch>()
            for (dto in parsed.result.sortedByDescending { it.similarity }) {
                val ani = dto.anilist ?: continue
                if (ani.id <= 0L) continue
                val episodeNum = parseEpisodeElement(dto.episode)
                val dedupKey = "${ani.id}:${episodeNum ?: -1}"
                if (!seenKeys.add(dedupKey)) continue

                val fallbackTitle = ani.title?.english?.takeIf { it.isNotBlank() }
                    ?: ani.title?.romaji?.takeIf { it.isNotBlank() }
                    ?: ani.title?.native?.takeIf { it.isNotBlank() }
                    ?: dto.filename.ifBlank { "AniList #${ani.id}" }

                matches += TraceMoeMatch(
                    anilistId = ani.id,
                    malId = ani.idMal?.takeIf { it > 0 },
                    animeId = ani.idMal?.takeIf { it > 0 }?.let { "mal:$it" } ?: "anilist:${ani.id}",
                    title = fallbackTitle,
                    titleNative = ani.title?.native,
                    posterUrl = null,
                    episode = episodeNum,
                    fromSec = dto.from.coerceAtLeast(0.0),
                    toSec = dto.to.coerceAtLeast(dto.from),
                    similarity = dto.similarity.toFloat().coerceIn(0f, 1f),
                    previewImageUrl = dto.image,
                    isAdult = ani.isAdult,
                )
                if (matches.size >= 8) break
            }
            return matches
        }

        internal fun parseEpisodeElement(element: JsonElement?): Int? {
            val prim = element as? JsonPrimitive ?: return null
            val raw = prim.content.trim()
            if (raw.isEmpty() || raw.equals("null", ignoreCase = true)) return null
            raw.toIntOrNull()?.let { return it }
            raw.toDoubleOrNull()?.let { return it.toInt() }
            // Например "1-2" или "05v2"
            return Regex("""\d+""").find(raw)?.value?.toIntOrNull()
        }

        fun formatTimecode(seconds: Double): String {
            val totalSec = seconds.roundToInt().coerceAtLeast(0)
            val h = totalSec / 3600
            val m = (totalSec % 3600) / 60
            val s = totalSec % 60
            return if (h > 0) {
                "%d:%02d:%02d".format(h, m, s)
            } else {
                "%02d:%02d".format(m, s)
            }
        }
    }
}
