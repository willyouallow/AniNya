package com.aninya.provider.aniliberty

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.IoDispatcher
import com.aninya.core.model.Anime
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.Episode
import com.aninya.core.model.VideoStream
import com.aninya.core.model.VoiceoverOption
import com.aninya.core.network.MirrorConfigManager
import com.aninya.provider.aniliberty.dto.AniLibertyCatalogResponseDto
import com.aninya.provider.aniliberty.dto.AniLibertyEpisodeDto
import com.aninya.provider.aniliberty.dto.AniLibertyReleaseDto
import com.aninya.provider.aniliberty.dto.AniLibertyScheduleItemDto
import com.aninya.provider.api.AnimeProvider
import com.aninya.provider.api.ProviderSearchHit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.roundToInt

data class AniLibertyReleaseBundle(
    val anime: Anime,
    val episodes: List<Episode>,
    val streamsByEpisode: Map<Int, List<VideoStream>>,
    val publishDay: Int? = null,
)

@Singleton
class AniLibertyApi @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val mirrorConfigManager: MirrorConfigManager,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private suspend fun apiBase(): String =
        mirrorConfigManager.getCurrentMirrors().anilibertyBaseUrl.trimEnd('/')

    private fun originFromApiBase(apiBase: String): String {
        val parsed = apiBase.toHttpUrlOrNull() ?: return "https://aniliberty.top"
        val portSuffix = if (parsed.port != HttpUrl.defaultPort(parsed.scheme)) ":${parsed.port}" else ""
        return "${parsed.scheme}://${parsed.host}$portSuffix"
    }

    private fun resolveMediaUrl(origin: String, relativeOrAbsolute: String?): String? {
        val raw = relativeOrAbsolute?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.startsWith("//") -> "https:$raw"
            else -> "$origin/${raw.trimStart('/')}"
        }
    }

    private suspend fun getJsonBody(url: String): AppResult<String> = withContext(ioDispatcher) {
        try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "AniNya-Android/0.4")
                .build()
            okHttpClient.newCall(request).awaitResponse().use { resp ->
                if (resp.code == 451 || resp.code == 403) {
                    return@withContext AppResult.Error(AppError.BlockedOrMirrorRequired(request.url.host))
                }
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Error(AppError.Network("AniLiberty HTTP ${resp.code}"))
                }
                AppResult.Success(resp.body.string())
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppResult.Error(AppError.Network(e.message ?: appText(TextRes.string.aninya_aniliberty_network_error), e))
        }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response) { _, value, _ ->
                            runCatching { value.close() }
                        }
                    } else {
                        runCatching { response.close() }
                    }
                }
            },
        )
    }

    suspend fun getLatestReleases(limit: Int = 20): AppResult<List<Anime>> {
        val base = apiBase()
        val origin = originFromApiBase(base)
        return when (val res = getJsonBody("$base/anime/releases/latest?limit=$limit")) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                json.decodeFromString<List<AniLibertyReleaseDto>>(res.data).map { it.toDomainAnime(origin) }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_latest_aniliberty_releases, it.message), it)) },
            )
        }
    }

    @Volatile
    private var cachedGenres: List<com.aninya.core.model.CatalogGenre>? = null

    suspend fun getGenres(): AppResult<List<com.aninya.core.model.CatalogGenre>> {
        cachedGenres?.let { return AppResult.Success(it) }
        val base = apiBase()
        return when (val res = getJsonBody("$base/anime/catalog/references/genres")) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                json.decodeFromString<List<com.aninya.provider.aniliberty.dto.AniLibertyGenreDto>>(res.data)
                    .filter { it.id > 0 && it.name.isNotBlank() }
                    .map { com.aninya.core.model.CatalogGenre(id = it.id.toString(), nameRu = it.name) }
                    .sortedBy { it.nameRu }
                    .also { cachedGenres = it }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_aniliberty_genres, it.message), it)) },
            )
        }
    }

    suspend fun getRandomReleases(limit: Int = 5): AppResult<List<Anime>> {
        val base = apiBase()
        val origin = originFromApiBase(base)
        return when (val res = getJsonBody("$base/anime/releases/random?limit=${limit.coerceIn(1, 20)}")) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                json.decodeFromString<List<AniLibertyReleaseDto>>(res.data).map { it.toDomainAnime(origin) }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_random_aniliberty_releases, it.message), it)) },
            )
        }
    }

    suspend fun getCatalogReleases(
        page: Int = 1,
        limit: Int = 24,
        onlyOngoing: Boolean = false,
        year: Int? = null,
    ): AppResult<List<Anime>> = getCatalogReleases(
        filter = com.aninya.core.model.CatalogFilter(
            sourceMode = com.aninya.core.model.CatalogSourceMode.ANILIBERTY,
            status = if (onlyOngoing) AnimeStatus.ONGOING else null,
            year = year,
        ),
        page = page,
        limit = limit,
    )

    suspend fun getCatalogReleases(
        filter: com.aninya.core.model.CatalogFilter,
        page: Int = 1,
        limit: Int = 24,
    ): AppResult<List<Anime>> {
        val base = apiBase()
        val origin = originFromApiBase(base)
        val sorting = when (filter.sort) {
            com.aninya.core.model.CatalogSort.POPULARITY,
            com.aninya.core.model.CatalogSort.RATING,
            -> "RATING_DESC"
            com.aninya.core.model.CatalogSort.FRESH -> "FRESH_AT_DESC"
            com.aninya.core.model.CatalogSort.YEAR_DESC -> "YEAR_DESC"
            com.aninya.core.model.CatalogSort.NAME -> "FRESH_AT_DESC"
        }
        val params = buildList {
            add("page=${page.coerceAtLeast(1)}")
            add("limit=${limit.coerceIn(1, 50)}")
            add("f[sorting]=$sorting")
            when (filter.status) {
                AnimeStatus.ONGOING -> add("f[publish_statuses]=IS_ONGOING")
                AnimeStatus.RELEASED -> add("f[publish_statuses]=IS_NOT_ONGOING")
                else -> Unit
            }
            when (filter.kind) {
                AnimeKind.TV -> add("f[types]=TV")
                AnimeKind.MOVIE -> add("f[types]=MOVIE")
                AnimeKind.OVA -> add("f[types]=OVA")
                AnimeKind.ONA -> add("f[types]=ONA")
                AnimeKind.SPECIAL -> add("f[types]=SPECIAL")
                else -> Unit
            }
            filter.year?.let { y ->
                add("f[years][from_year]=$y")
                add("f[years][to_year]=$y")
            }
            filter.season?.let { s ->
                add("f[seasons]=${s.apiValue}")
            }
            if (filter.genreIds.isNotEmpty()) {
                add("f[genres]=${filter.genreIds.joinToString(",")}")
            }
            filter.query.trim().takeIf { it.isNotEmpty() }?.let { q ->
                add("f[search]=${URLEncoder.encode(q, Charsets.UTF_8.name())}")
            }
        }.joinToString("&")

        return when (val res = getJsonBody("$base/anime/catalog/releases?$params")) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                val list = json.decodeFromString<AniLibertyCatalogResponseDto>(res.data)
                    .data.map { it.toDomainAnime(origin) }
                val filteredByScore = filter.minScore?.let { min ->
                    list.filter { (it.score ?: 0f) >= min.toFloat() }
                } ?: list
                if (filter.sort == com.aninya.core.model.CatalogSort.NAME) {
                    filteredByScore.sortedBy { it.titleRu.lowercase() }
                } else {
                    filteredByScore
                }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_aniliberty_catalog, it.message), it)) },
            )
        }
    }

    suspend fun searchReleases(query: String): AppResult<List<Anime>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return AppResult.Success(emptyList())
        val base = apiBase()
        val origin = originFromApiBase(base)
        val encoded = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
        return when (val res = getJsonBody("$base/app/search/releases?query=$encoded")) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                json.decodeFromString<List<AniLibertyReleaseDto>>(res.data).map { it.toDomainAnime(origin) }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_aniliberty_search_results, it.message), it)) },
            )
        }
    }

    suspend fun getWeeklySchedule(): AppResult<Map<Int, List<Anime>>> {
        val base = apiBase()
        val origin = originFromApiBase(base)
        return when (val res = getJsonBody("$base/anime/schedule/week")) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                val items = json.decodeFromString<List<AniLibertyScheduleItemDto>>(res.data)
                items.groupBy(
                    keySelector = { it.release.publishDay?.value ?: 0 },
                    valueTransform = { it.release.toDomainAnime(origin) },
                )
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_aniliberty_schedule, it.message), it)) },
            )
        }
    }

    suspend fun getReleaseDetails(releaseId: Long): AppResult<AniLibertyReleaseBundle> {
        val base = apiBase()
        val origin = originFromApiBase(base)
        return when (val res = getJsonBody("$base/anime/releases/$releaseId")) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                val dto = json.decodeFromString<AniLibertyReleaseDto>(res.data)
                val anime = dto.toDomainAnime(origin)
                // Пропускаем дробные спецвыпуски/рекапы (например 6.5), чтобы они не подменяли обычные серии (6 или 7).
                val integerDtos = dto.episodes
                    .filter { isIntegerOrdinal(it.ordinal) }
                    .sortedBy { it.ordinal }
                    .distinctBy { it.ordinal.roundToInt() }

                val episodes: List<Episode>
                val streamsByEpisode: Map<Int, List<VideoStream>>
                if (integerDtos.isNotEmpty()) {
                    episodes = integerDtos.map { ep ->
                        ep.toDomainEpisode(anime.id, origin, ep.ordinal.roundToInt(), isRecap = false)
                    }
                    streamsByEpisode = integerDtos.associate { ep ->
                        ep.ordinal.roundToInt() to ep.toVideoStreams(origin)
                    }
                } else {
                    val sortedSpecials = dto.episodes.sortedBy { it.ordinal }
                    episodes = sortedSpecials.mapIndexed { index, ep ->
                        ep.toDomainEpisode(anime.id, origin, index + 1, isRecap = true)
                    }
                    streamsByEpisode = sortedSpecials.mapIndexed { index, ep ->
                        (index + 1) to ep.toVideoStreams(origin)
                    }.toMap()
                }
                AniLibertyReleaseBundle(
                    anime = anime,
                    episodes = episodes,
                    streamsByEpisode = streamsByEpisode,
                    publishDay = dto.publishDay?.value,
                )
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_parse_aniliberty_release, releaseId, it.message), it)) },
            )
        }
    }

    private fun isIntegerOrdinal(ordinal: Double): Boolean =
        abs(ordinal - ordinal.roundToInt().toDouble()) < 1e-6

    private fun AniLibertyReleaseDto.toDomainAnime(origin: String): Anime {
        val canonicalId = "libria:$id"
        val bestScore = shikimori?.rating ?: mal?.rating ?: rating?.average
        val airedCount = episodes.count { isIntegerOrdinal(it.ordinal) }.takeIf { it > 0 }
            ?: latestEpisode?.ordinal?.toInt()
        return Anime(
            id = canonicalId,
            shikimoriId = shikimori?.id,
            malId = mal?.id,
            anilistId = null,
            anilibertyId = id,
            titleRu = name.main.ifBlank { name.english ?: appText(TextRes.string.aninya_untitled) },
            titleEn = name.english,
            titleRomaji = name.alternative,
            synonyms = listOfNotNull(name.english, name.alternative).distinct(),
            description = description?.trim(),
            posterUrl = resolveMediaUrl(origin, poster?.bestPath()),
            bannerUrl = resolveMediaUrl(origin, backgroundCovers.firstOrNull()?.bestPath()),
            episodesTotal = episodesTotal,
            episodesAired = airedCount,
            status = if (isOngoing) AnimeStatus.ONGOING else AnimeStatus.RELEASED,
            kind = when (type?.value?.uppercase()) {
                "TV" -> AnimeKind.TV
                "MOVIE" -> AnimeKind.MOVIE
                "OVA" -> AnimeKind.OVA
                "ONA" -> AnimeKind.ONA
                "SPECIAL" -> AnimeKind.SPECIAL
                else -> AnimeKind.UNKNOWN
            },
            year = year,
            score = bestScore,
            genres = genres.mapNotNull { it.name.takeIf(String::isNotBlank) },
        )
    }

    private fun AniLibertyEpisodeDto.toDomainEpisode(
        animeId: String,
        origin: String,
        episodeNumber: Int,
        isRecap: Boolean = false,
    ): Episode = Episode(
        animeId = animeId,
        number = episodeNumber,
        title = name?.takeIf { it.isNotBlank() },
        previewUrl = resolveMediaUrl(origin, preview?.bestPath()),
        durationSeconds = duration,
        openingStartSec = opening?.start,
        openingEndSec = opening?.stop,
        endingStartSec = ending?.start,
        endingEndSec = ending?.stop,
        isRecap = isRecap,
    )

    private fun AniLibertyEpisodeDto.toVideoStreams(origin: String): List<VideoStream> = buildList {
        resolveMediaUrl(origin, hls1080)?.let {
            add(VideoStream(url = it, quality = "1080p", providerId = PROVIDER_ID, voiceover = STUDIO_NAME))
        }
        resolveMediaUrl(origin, hls720)?.let {
            add(VideoStream(url = it, quality = "720p", providerId = PROVIDER_ID, voiceover = STUDIO_NAME))
        }
        resolveMediaUrl(origin, hls480)?.let {
            add(VideoStream(url = it, quality = "480p", providerId = PROVIDER_ID, voiceover = STUDIO_NAME))
        }
    }

    companion object {
        const val PROVIDER_ID = "aniliberty"
        const val STUDIO_NAME = "AniLiberty"
    }
}

@Singleton
class AniLibertyProvider @Inject constructor(
    private val api: AniLibertyApi,
) : AnimeProvider {
    override val id: String = AniLibertyApi.PROVIDER_ID
    override val displayName: String = AniLibertyApi.STUDIO_NAME
    override val isBuiltIn: Boolean = true

    private data class CachedRelease(
        val bundle: AniLibertyReleaseBundle,
        val cachedAtMs: Long,
    )

    private val releaseCache = java.util.concurrent.ConcurrentHashMap<Long, CachedRelease>()

    private suspend fun getReleaseCached(releaseId: Long): AppResult<AniLibertyReleaseBundle> {
        val now = System.currentTimeMillis()
        releaseCache[releaseId]?.let { entry ->
            if (now - entry.cachedAtMs <= RELEASE_CACHE_TTL_MS) {
                return AppResult.Success(entry.bundle)
            }
            releaseCache.remove(releaseId)
        }
        return when (val res = api.getReleaseDetails(releaseId)) {
            is AppResult.Error -> res
            is AppResult.Success -> {
                if (releaseCache.size >= MAX_CACHE_ENTRIES) {
                    val expiredKeys = releaseCache.entries
                        .filter { now - it.value.cachedAtMs > RELEASE_CACHE_TTL_MS }
                        .map { it.key }
                    if (expiredKeys.isNotEmpty()) {
                        expiredKeys.forEach { releaseCache.remove(it) }
                    } else {
                        releaseCache.clear()
                    }
                }
                releaseCache[releaseId] = CachedRelease(res.data, now)
                res
            }
        }
    }

    override suspend fun search(query: String): AppResult<List<ProviderSearchHit>> =
        when (val res = api.searchReleases(query)) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(
                res.data.map { anime ->
                    ProviderSearchHit(
                        providerId = id,
                        remoteIdOrUrl = anime.anilibertyId.toString(),
                        title = anime.titleRu,
                        year = anime.year,
                        posterUrl = anime.posterUrl,
                    )
                },
            )
        }

    override suspend fun getVoiceovers(remoteIdOrUrl: String): AppResult<List<VoiceoverOption>> {
        val releaseId = remoteIdOrUrl.toLongOrNull()
            ?: return AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_invalid_aniliberty_release_id, remoteIdOrUrl)))
        return when (val res = api.getReleaseDetails(releaseId)) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(
                listOf(
                    VoiceoverOption(
                        providerId = id,
                        studioName = AniLibertyApi.STUDIO_NAME,
                        rawLabel = AniLibertyApi.STUDIO_NAME,
                        isSubtitles = false,
                        episodesCount = res.data.episodes.size,
                        maxEpisodeNumber = res.data.episodes.maxOfOrNull { it.number } ?: 0,
                    ),
                ),
            )
        }
    }

    override suspend fun getEpisodes(
        animeId: String,
        remoteIdOrUrl: String,
        voiceover: String?,
    ): AppResult<List<Episode>> {
        val releaseId = remoteIdOrUrl.toLongOrNull()
            ?: return AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_invalid_aniliberty_release_id, remoteIdOrUrl)))
        return when (val res = api.getReleaseDetails(releaseId)) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(res.data.episodes.map { it.copy(animeId = animeId) })
        }
    }

    override suspend fun getStreams(
        remoteIdOrUrl: String,
        episodeNumber: Int,
        voiceover: String?,
    ): AppResult<List<VideoStream>> {
        val releaseId = remoteIdOrUrl.toLongOrNull()
            ?: return AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_invalid_aniliberty_release_id, remoteIdOrUrl)))
        return when (val res = api.getReleaseDetails(releaseId)) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(res.data.streamsByEpisode[episodeNumber].orEmpty())
        }
    }

    companion object {
        private const val RELEASE_CACHE_TTL_MS = 2 * 60_000L
        private const val MAX_CACHE_ENTRIES = 40
    }
}
