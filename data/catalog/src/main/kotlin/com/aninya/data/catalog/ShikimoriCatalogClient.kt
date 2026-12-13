package com.aninya.data.catalog

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.model.Anime
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.CatalogGenre
import com.aninya.core.model.CatalogSort
import com.aninya.core.network.MirrorConfigManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class ShikiGraphQlResponse(
    val data: ShikiGraphQlData? = null,
)

@Serializable
private data class ShikiGraphQlData(
    val animes: List<ShikiGraphQlAnimeDto> = emptyList(),
    val genres: List<ShikiGraphQlGenreDto> = emptyList(),
)

@Serializable
private data class ShikiGraphQlAnimeDto(
    val id: String = "",
    val malId: String? = null,
    val name: String = "",
    val russian: String? = null,
    val english: String? = null,
    val synonyms: List<String> = emptyList(),
    val score: Double? = null,
    val status: String? = null,
    val kind: String? = null,
    val episodes: Int? = null,
    val episodesAired: Int? = null,
    val airedOn: ShikiGraphQlDateDto? = null,
    val poster: ShikiGraphQlPosterDto? = null,
    val genres: List<ShikiGraphQlGenreRefDto> = emptyList(),
    val description: String? = null,
)

@Serializable
private data class ShikiGraphQlDateDto(
    val year: Int? = null,
)

@Serializable
private data class ShikiGraphQlPosterDto(
    val mainUrl: String? = null,
    val originalUrl: String? = null,
)

@Serializable
private data class ShikiGraphQlGenreRefDto(
    val russian: String? = null,
    val name: String? = null,
)

@Serializable
private data class ShikiGraphQlGenreDto(
    val id: String = "",
    val russian: String? = null,
    val name: String? = null,
    val kind: String? = null,
)

/**
 * Полноценный клиент каталога **Shikimori GraphQL** (`/api/graphql`) поверх зеркал (`.io`/`.rip`/`.one`):
 * - 25 000+ аниме с сортировкой, фильтрами (жанры, тип, статус, год, сезон, оценка) и поиском.
 * - Батч-загрузка по `ids` (по 50 штук за запрос) для 100% синхронизации пользовательских списков Shikimori.
 * - Не требует OAuth-токена для чтения публичного каталога.
 */
@Singleton
class ShikimoriCatalogClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val mirrorConfigManager: MirrorConfigManager,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    @Volatile
    private var cachedGenres: List<CatalogGenre>? = null

    suspend fun fetchCatalog(
        filter: CatalogFilter,
        page: Int = 1,
        limit: Int = 24,
    ): AppResult<List<Anime>> = withContext(ioDispatcher) {
        val args = buildCatalogGraphQlArgs(filter, page, limit)
        val gql = "{ animes($args) { $ANIME_FIELDS } }"
        executeGraphQl(gql) { resp ->
            resp.data?.animes.orEmpty().mapNotNull { it.toDomainAnime() }
        }
    }

    suspend fun fetchByIds(ids: List<Long>): AppResult<List<Anime>> = withContext(ioDispatcher) {
        val unique = ids.filter { it > 0L }.distinct()
        if (unique.isEmpty()) return@withContext AppResult.Success(emptyList())

        val result = mutableListOf<Anime>()
        for (chunk in unique.chunked(50)) {
            val idsArg = chunk.joinToString(",")
            val gql = "{ animes(ids: \"$idsArg\", limit: ${chunk.size}) { $ANIME_FIELDS } }"
            when (val res = executeGraphQl(gql) { resp -> resp.data?.animes.orEmpty().mapNotNull { it.toDomainAnime() } }) {
                is AppResult.Success -> result += res.data
                is AppResult.Error -> {
                    if (result.isEmpty()) return@withContext res
                }
            }
        }
        AppResult.Success(result)
    }

    suspend fun fetchAnimeById(shikimoriId: Long): AppResult<Anime> = withContext(ioDispatcher) {
        when (val res = fetchByIds(listOf(shikimoriId))) {
            is AppResult.Error -> res
            is AppResult.Success -> {
                val found = res.data.firstOrNull()
                    ?: return@withContext AppResult.Error(AppError.Unknown("Аниме Shikimori #$shikimoriId не найдено"))
                AppResult.Success(found)
            }
        }
    }

    suspend fun fetchGenres(): AppResult<List<CatalogGenre>> = withContext(ioDispatcher) {
        cachedGenres?.let { return@withContext AppResult.Success(it) }
        val gql = "{ genres(entryType: Anime) { id russian name kind } }"
        executeGraphQl(gql) { resp ->
            resp.data?.genres.orEmpty()
                .filter { it.id.isNotBlank() && it.kind != "theme" }
                .mapNotNull { dto ->
                    val label = dto.russian?.takeIf { it.isNotBlank() } ?: dto.name?.takeIf { it.isNotBlank() }
                    label?.let { CatalogGenre(id = dto.id, nameRu = it) }
                }
                .distinctBy { it.nameRu.lowercase() }
                .sortedBy { it.nameRu }
                .also { cachedGenres = it }
        }
    }

    private suspend fun <T> executeGraphQl(
        query: String,
        parse: (ShikiGraphQlResponse) -> T,
    ): AppResult<T> {
        val mirrors = mirrorConfigManager.getCurrentMirrors().shikimoriMirrors
            .ifEmpty { listOf("https://shikimori.io", "https://shikimori.rip", "https://shikimori.one") }
        val payload = json.encodeToString(buildJsonObject { put("query", query) })
        var lastError: AppError? = null

        for (mirror in mirrors) {
            val base = mirror.trimEnd('/')
            val request = Request.Builder()
                .url("$base/api/graphql")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            try {
                okHttpClient.newCall(request).execute().use { resp ->
                    val body = resp.body.string()
                    when {
                        resp.isSuccessful -> {
                            return runCatching {
                                val parsed = json.decodeFromString<ShikiGraphQlResponse>(body)
                                AppResult.Success(parse(parsed))
                            }.getOrElse { e ->
                                AppResult.Error(AppError.Parsing("Ошибка разбора Shikimori GraphQL: ${e.message}", e))
                            }
                        }
                        resp.code == 429 -> {
                            lastError = AppError.Network("Shikimori временно ограничил частоту запросов (HTTP 429)")
                        }
                        resp.code == 451 || resp.code >= 500 -> {
                            lastError = AppError.BlockedOrMirrorRequired(base)
                        }
                        else -> {
                            lastError = AppError.Network("Shikimori GraphQL HTTP ${resp.code}")
                        }
                    }
                }
            } catch (t: Throwable) {
                lastError = AppError.BlockedOrMirrorRequired(
                    host = base,
                    message = "Не удалось подключиться к $base (${t.javaClass.simpleName})",
                    cause = t,
                )
            }
        }
        return AppResult.Error(lastError ?: AppError.Network("Все зеркала Shikimori недоступны"))
    }

    companion object {
        private const val USER_AGENT = "AniNya"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val BBCODE_TAG_REGEX = Regex("\\[/?[a-zA-Z]+(?:=[^\\]]*)?\\]")

        private const val ANIME_FIELDS =
            "id malId name russian english synonyms score status kind episodes episodesAired airedOn { year } poster { mainUrl originalUrl } genres { russian name } description"

        internal fun buildCatalogGraphQlArgs(
            filter: CatalogFilter,
            page: Int,
            limit: Int,
        ): String {
            val order = when (filter.sort) {
                CatalogSort.POPULARITY -> "popularity"
                CatalogSort.RATING -> "ranked"
                CatalogSort.FRESH, CatalogSort.YEAR_DESC -> "aired_on"
                CatalogSort.NAME -> "name"
            }
            val parts = mutableListOf(
                "page: ${page.coerceAtLeast(1)}",
                "limit: ${limit.coerceIn(1, 50)}",
                "order: $order",
            )
            filter.query.trim().takeIf { it.isNotEmpty() }?.let { q ->
                val escaped = q.replace("\\", "\\\\").replace("\"", "\\\"")
                parts += "search: \"$escaped\""
            }
            when (filter.status) {
                AnimeStatus.ONGOING -> parts += "status: \"ongoing\""
                AnimeStatus.RELEASED -> parts += "status: \"released\""
                AnimeStatus.ANONS -> parts += "status: \"anons\""
                else -> Unit
            }
            when (filter.kind) {
                AnimeKind.TV -> parts += "kind: \"tv\""
                AnimeKind.MOVIE -> parts += "kind: \"movie\""
                AnimeKind.OVA -> parts += "kind: \"ova\""
                AnimeKind.ONA -> parts += "kind: \"ona\""
                AnimeKind.SPECIAL -> parts += "kind: \"special\""
                else -> Unit
            }
            val season = filter.season
            val year = filter.year
            val seasonStr = when {
                season != null && year != null -> "${season.apiValue}_$year"
                year != null -> year.toString()
                season != null -> "${season.apiValue}_2026"
                else -> null
            }
            seasonStr?.let { parts += "season: \"$it\"" }
            filter.minScore?.let { s ->
                parts += "score: ${s.coerceIn(1, 9)}"
            }
            if (filter.genreIds.isNotEmpty()) {
                parts += "genre: \"${filter.genreIds.joinToString(",")}\""
            }
            return parts.joinToString(", ")
        }

        internal fun cleanShikimoriDescription(raw: String?): String? {
            val cleaned = raw
                ?.replace(BBCODE_TAG_REGEX, "")
                ?.replace(Regex("\\s+\\n"), "\n")
                ?.trim()
            return cleaned?.takeIf { it.isNotBlank() }
        }

        internal fun parseAnimesJsonForTest(json: Json, raw: String): List<Anime> =
            json.decodeFromString<ShikiGraphQlResponse>(raw)
                .data?.animes.orEmpty()
                .mapNotNull { it.toDomainAnime() }

        private fun ShikiGraphQlAnimeDto.toDomainAnime(): Anime? {
            val shikiId = id.toLongOrNull() ?: return null
            val mal = malId?.toLongOrNull() ?: shikiId
            val titleRuClean = russian?.takeIf { it.isNotBlank() }
                ?: english?.takeIf { it.isNotBlank() }
                ?: name.ifBlank { "Аниме #$shikiId" }
            val posterUrl = poster?.originalUrl?.takeIf { it.isNotBlank() }
                ?: poster?.mainUrl?.takeIf { it.isNotBlank() }
            return Anime(
                id = "shiki:$shikiId",
                shikimoriId = shikiId,
                malId = mal,
                anilistId = null,
                anilibertyId = null,
                titleRu = titleRuClean,
                titleEn = english?.takeIf { it.isNotBlank() },
                titleRomaji = name.takeIf { it.isNotBlank() },
                synonyms = synonyms.filter { it.isNotBlank() }.distinct(),
                description = cleanShikimoriDescription(description),
                posterUrl = posterUrl,
                bannerUrl = null,
                episodesTotal = episodes?.takeIf { it > 0 },
                episodesAired = episodesAired?.takeIf { it > 0 } ?: episodes?.takeIf { it > 0 },
                status = when (status?.lowercase()) {
                    "ongoing" -> AnimeStatus.ONGOING
                    "released" -> AnimeStatus.RELEASED
                    "anons" -> AnimeStatus.ANONS
                    else -> AnimeStatus.UNKNOWN
                },
                kind = when (kind?.lowercase()) {
                    "tv", "tv_13", "tv_24", "tv_48" -> AnimeKind.TV
                    "movie" -> AnimeKind.MOVIE
                    "ova" -> AnimeKind.OVA
                    "ona" -> AnimeKind.ONA
                    "special", "tv_special" -> AnimeKind.SPECIAL
                    else -> AnimeKind.UNKNOWN
                },
                year = airedOn?.year,
                score = score?.toFloat()?.takeIf { it > 0f },
                genres = genres.mapNotNull { g ->
                    g.russian?.takeIf { it.isNotBlank() } ?: g.name?.takeIf { it.isNotBlank() }
                }.distinct(),
            )
        }
    }
}
