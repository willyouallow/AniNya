package com.aninya.data.catalog

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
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

@Serializable
private data class ShikiRichGraphQlResponse(
    val data: ShikiRichGraphQlData? = null,
)

@Serializable
private data class ShikiRichGraphQlData(
    val animes: List<ShikiRichAnimeDto> = emptyList(),
)

@Serializable
private data class ShikiRichAnimeDto(
    val id: String = "",
    val rating: String? = null,
    val duration: Int? = null,
    val nextEpisodeAt: String? = null,
    val studios: List<ShikiStudioDto> = emptyList(),
    val videos: List<ShikiVideoDto> = emptyList(),
    val screenshots: List<ShikiScreenshotDto> = emptyList(),
    val related: List<ShikiRelatedDto> = emptyList(),
    val characterRoles: List<ShikiCharacterRoleDto> = emptyList(),
)

@Serializable
private data class ShikiScreenshotDto(
    val x332Url: String? = null,
    val originalUrl: String? = null,
)

@Serializable
private data class ShikiCharacterRoleDto(
    val rolesRu: List<String> = emptyList(),
    val rolesEn: List<String> = emptyList(),
    val character: ShikiCharacterDto? = null,
)

@Serializable
private data class ShikiCharacterDto(
    val id: String = "",
    val name: String = "",
    val russian: String? = null,
    val poster: ShikiGraphQlPosterDto? = null,
)

@Serializable
private data class ShikiStudioDto(
    val name: String = "",
)

@Serializable
private data class ShikiVideoDto(
    val name: String? = null,
    val url: String = "",
    val kind: String? = null,
)

@Serializable
private data class ShikiRelatedDto(
    val relationKind: String? = null,
    val relationText: String? = null,
    val anime: ShikiGraphQlAnimeDto? = null,
)

@Serializable
private data class ShikiRestImageDto(
    val original: String? = null,
    val preview: String? = null,
)

@Serializable
private data class ShikiRestSimilarAnimeDto(
    val id: Long = 0L,
    val name: String = "",
    val russian: String? = null,
    val image: ShikiRestImageDto? = null,
    val kind: String? = null,
    val score: String? = null,
    val status: String? = null,
    @kotlinx.serialization.SerialName("aired_on") val airedOn: String? = null,
    val episodes: Int? = null,
    @kotlinx.serialization.SerialName("episodes_aired") val episodesAired: Int? = null,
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
                    ?: return@withContext AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_shikimori_anime_not_found, shikimoriId)))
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

    suspend fun fetchAnimeRichExtras(shikimoriId: Long): AppResult<AnimeRichExtras> = withContext(ioDispatcher) {
        val gql = "{ animes(ids: \"$shikimoriId\", limit: 1) { id rating duration nextEpisodeAt studios { name } videos { name url kind } screenshots { x332Url originalUrl } related { relationKind relationText anime { $ANIME_FIELDS } } characterRoles { rolesRu rolesEn character { id name russian poster { mainUrl originalUrl } } } } }"
        val baseExtras = when (val res = executeRawGraphQl(gql)) {
            is AppResult.Error -> return@withContext res
            is AppResult.Success -> runCatching { parseRichExtras(json, res.data) }.getOrDefault(AnimeRichExtras())
        }
        val similar = (fetchSimilarAnimes(shikimoriId) as? AppResult.Success)?.data.orEmpty()
        AppResult.Success(baseExtras.copy(similar = similar))
    }

    suspend fun fetchSimilarAnimes(shikimoriId: Long, limit: Int = 12): AppResult<List<Anime>> = withContext(ioDispatcher) {
        val mirrors = mirrorConfigManager.getCurrentMirrors().shikimoriMirrors
            .ifEmpty { listOf("https://shikimori.io", "https://shikimori.rip", "https://shikimori.one") }
        var lastError: AppError? = null
        for (mirror in mirrors) {
            val base = mirror.trimEnd('/')
            val request = Request.Builder()
                .url("$base/api/animes/$shikimoriId/similar")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .get()
                .build()
            try {
                okHttpClient.newCall(request).execute().use { resp ->
                    val body = resp.body.string()
                    if (resp.isSuccessful) {
                        return@withContext runCatching {
                            AppResult.Success(parseSimilarAnimes(json, body, base).take(limit))
                        }.getOrElse { e ->
                            AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_similar_titles, e.message), e))
                        }
                    }
                    lastError = AppError.Network("Shikimori similar HTTP ${resp.code}")
                }
            } catch (t: Throwable) {
                lastError = AppError.BlockedOrMirrorRequired(base, cause = t)
            }
        }
        AppResult.Error(lastError ?: AppError.Network(appText(TextRes.string.aninya_could_not_load_similar_titles)))
    }

    private suspend fun <T> executeGraphQl(
        query: String,
        parse: (ShikiGraphQlResponse) -> T,
    ): AppResult<T> = when (val raw = executeRawGraphQl(query)) {
        is AppResult.Error -> raw
        is AppResult.Success -> runCatching {
            val parsed = json.decodeFromString<ShikiGraphQlResponse>(raw.data)
            AppResult.Success(parse(parsed))
        }.getOrElse { e ->
            AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_shikimori_graphql_response, e.message), e))
        }
    }

    private suspend fun executeRawGraphQl(query: String): AppResult<String> {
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
                        resp.isSuccessful -> return AppResult.Success(body)
                        resp.code == 429 -> {
                            lastError = AppError.Network(appText(TextRes.string.aninya_shikimori_rate_limit_reached_http_429))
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
                    message = appText(TextRes.string.aninya_could_not_connect_to, base, t.javaClass.simpleName),
                    cause = t,
                )
            }
        }
        return AppResult.Error(lastError ?: AppError.Network(appText(TextRes.string.aninya_all_shikimori_mirrors_are_unavailable)))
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

        internal fun parseRichExtrasForTest(json: Json, raw: String): AnimeRichExtras =
            parseRichExtras(json, raw)

        internal fun parseSimilarAnimesForTest(json: Json, raw: String, origin: String): List<Anime> =
            parseSimilarAnimes(json, raw, origin)

        private fun parseRichExtras(json: Json, raw: String): AnimeRichExtras {
            val dto = json.decodeFromString<ShikiRichGraphQlResponse>(raw)
                .data?.animes?.firstOrNull() ?: return AnimeRichExtras()

            val ageRating = when (dto.rating?.lowercase()) {
                "g" -> "0+"
                "pg" -> "6+"
                "pg_13" -> "13+"
                "r" -> "17+"
                "r_plus" -> "18+"
                "rx" -> "18+"
                else -> null
            }
            val trailers = dto.videos
                .filter { v ->
                    v.url.startsWith("http") &&
                        (v.kind.equals("pv", ignoreCase = true) || v.kind.equals("promo", ignoreCase = true))
                }
                .distinctBy { it.url }
                .take(4)
                .map { AnimeTrailer(name = it.name?.takeIf { n -> n.isNotBlank() } ?: appText(TextRes.string.aninya_trailer), url = it.url) }

            val related = dto.related.mapNotNull { rel ->
                val relAnime = rel.anime?.toDomainAnime() ?: return@mapNotNull null
                val label = rel.relationText?.takeIf { it.isNotBlank() }
                    ?: when (rel.relationKind?.lowercase()) {
                        "sequel" -> appText(TextRes.string.aninya_sequel)
                        "prequel" -> appText(TextRes.string.aninya_prequel)
                        "side_story" -> appText(TextRes.string.aninya_side_story)
                        "spin_off" -> appText(TextRes.string.aninya_spin_off)
                        "alternative_version" -> appText(TextRes.string.aninya_alternative_version)
                        "alternative_setting" -> appText(TextRes.string.aninya_alternative_setting)
                        "summary" -> appText(TextRes.string.aninya_recap)
                        "parent_story" -> appText(TextRes.string.aninya_main_story)
                        else -> appText(TextRes.string.aninya_related)
                    }
                RelatedAnimeItem(relationLabel = label, anime = relAnime)
            }.distinctBy { it.anime.id }

            val characters = dto.characterRoles
                .mapNotNull { role ->
                    val ch = role.character ?: return@mapNotNull null
                    if (ch.id.isBlank()) return@mapNotNull null
                    val isMain = role.rolesEn.any { it.equals("Main", ignoreCase = true) } ||
                        role.rolesRu.any { it.equals("Main", ignoreCase = true) || it.contains("Главн", ignoreCase = true) }
                    val roleRu = if (isMain) appText(TextRes.string.aninya_main_174) else appText(TextRes.string.aninya_supporting)
                    val nameRu = ch.russian?.takeIf { it.isNotBlank() } ?: ch.name.ifBlank { return@mapNotNull null }
                    val img = ch.poster?.mainUrl?.takeIf { it.isNotBlank() } ?: ch.poster?.originalUrl?.takeIf { it.isNotBlank() }
                    AnimeCharacterItem(
                        id = ch.id,
                        nameRu = nameRu,
                        nameOriginal = ch.name.takeIf { it.isNotBlank() },
                        roleRu = roleRu,
                        isMain = isMain,
                        imageUrl = img,
                    )
                }
                .distinctBy { it.id }
                .sortedByDescending { it.isMain }
                .take(16)

            val screenshots = dto.screenshots
                .mapNotNull { shot ->
                    val rawUrl = shot.x332Url?.takeIf { it.isNotBlank() }
                        ?: shot.originalUrl?.takeIf { it.isNotBlank() }
                        ?: return@mapNotNull null
                    rawUrl.trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }
                }
                .distinct()

            return AnimeRichExtras(
                studios = dto.studios.mapNotNull { it.name.takeIf(String::isNotBlank) }.distinct(),
                ageRating = ageRating,
                episodeDurationMin = dto.duration?.takeIf { it > 0 },
                nextEpisodeAtIso = dto.nextEpisodeAt?.takeIf { it.isNotBlank() },
                trailers = trailers,
                related = related,
                characters = characters,
                screenshots = screenshots,
            )
        }

        private fun parseSimilarAnimes(json: Json, raw: String, origin: String): List<Anime> {
            val cleanOrigin = origin.trimEnd('/')
            return json.decodeFromString<List<ShikiRestSimilarAnimeDto>>(raw)
                .filter { it.id > 0L }
                .map { dto ->
                    val img = dto.image?.original ?: dto.image?.preview
                    val posterUrl = img?.takeIf { it.isNotBlank() }?.let {
                        if (it.startsWith("http")) it else "$cleanOrigin/${it.trimStart('/')}"
                    }
                    Anime(
                        id = "shiki:${dto.id}",
                        shikimoriId = dto.id,
                        malId = null,
                        titleRu = dto.russian?.takeIf { it.isNotBlank() } ?: dto.name.ifBlank { appText(TextRes.string.aninya_anime, dto.id) },
                        titleRomaji = dto.name.takeIf { it.isNotBlank() },
                        posterUrl = posterUrl,
                        episodesTotal = dto.episodes?.takeIf { it > 0 },
                        episodesAired = dto.episodesAired?.takeIf { it > 0 } ?: dto.episodes?.takeIf { it > 0 },
                        status = when (dto.status?.lowercase()) {
                            "ongoing" -> AnimeStatus.ONGOING
                            "released" -> AnimeStatus.RELEASED
                            "anons" -> AnimeStatus.ANONS
                            else -> AnimeStatus.UNKNOWN
                        },
                        kind = when (dto.kind?.lowercase()) {
                            "tv" -> AnimeKind.TV
                            "movie" -> AnimeKind.MOVIE
                            "ova" -> AnimeKind.OVA
                            "ona" -> AnimeKind.ONA
                            "special" -> AnimeKind.SPECIAL
                            else -> AnimeKind.UNKNOWN
                        },
                        year = dto.airedOn?.take(4)?.toIntOrNull(),
                        score = dto.score?.toFloatOrNull()?.takeIf { it > 0f },
                    )
                }
        }

        private fun ShikiGraphQlAnimeDto.toDomainAnime(): Anime? {
            val shikiId = id.toLongOrNull() ?: return null
            val mal = malId?.toLongOrNull()?.takeIf { it > 0L }
            val titleRuClean = russian?.takeIf { it.isNotBlank() }
                ?: english?.takeIf { it.isNotBlank() }
                ?: name.ifBlank { appText(TextRes.string.aninya_anime, shikiId) }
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
