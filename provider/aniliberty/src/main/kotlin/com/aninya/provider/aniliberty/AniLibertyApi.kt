package com.aninya.provider.aniliberty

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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton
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
        return "${parsed.scheme}://${parsed.host}"
    }

    private fun resolveMediaUrl(origin: String, relativeOrAbsolute: String?): String? {
        val raw = relativeOrAbsolute?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return if (raw.startsWith("http://") || raw.startsWith("https://")) raw
        else "$origin/${raw.trimStart('/')}"
    }

    private suspend fun getJsonBody(url: String): AppResult<String> = withContext(ioDispatcher) {
        try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "AniNya-Android/0.1")
                .build()
            okHttpClient.newCall(request).execute().use { resp ->
                if (resp.code == 451 || resp.code == 403) {
                    return@withContext AppResult.Error(AppError.BlockedOrMirrorRequired(request.url.host))
                }
                if (!resp.isSuccessful) {
                    return@withContext AppResult.Error(AppError.Network("AniLiberty HTTP ${resp.code}"))
                }
                AppResult.Success(resp.body.string())
            }
        } catch (t: Throwable) {
            AppResult.Error(AppError.Network(t.message ?: "Ошибка сети AniLiberty", t))
        }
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
                onFailure = { AppResult.Error(AppError.Parsing("Ошибка разбора AniLiberty latest: ${it.message}", it)) },
            )
        }
    }

    suspend fun getCatalogReleases(
        page: Int = 1,
        limit: Int = 24,
        onlyOngoing: Boolean = false,
        year: Int? = null,
    ): AppResult<List<Anime>> {
        val base = apiBase()
        val origin = originFromApiBase(base)
        val params = buildList {
            add("page=$page")
            add("limit=$limit")
            if (onlyOngoing) add("f[publish_statuses]=IS_ONGOING")
            if (year != null) add("f[years][from_year]=$year&f[years][to_year]=$year")
        }.joinToString("&")
        return when (val res = getJsonBody("$base/anime/catalog/releases?$params")) {
            is AppResult.Error -> res
            is AppResult.Success -> runCatching {
                json.decodeFromString<AniLibertyCatalogResponseDto>(res.data)
                    .data.map { it.toDomainAnime(origin) }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Parsing("Ошибка разбора каталога AniLiberty: ${it.message}", it)) },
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
                onFailure = { AppResult.Error(AppError.Parsing("Ошибка разбора поиска AniLiberty: ${it.message}", it)) },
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
                onFailure = { AppResult.Error(AppError.Parsing("Ошибка разбора расписания AniLiberty: ${it.message}", it)) },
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
                val episodes = dto.episodes
                    .sortedBy { it.ordinal }
                    .map { ep -> ep.toDomainEpisode(anime.id, origin) }
                val streamsByEpisode = dto.episodes.associate { ep ->
                    ep.ordinal.roundToInt() to ep.toVideoStreams()
                }
                AniLibertyReleaseBundle(
                    anime = anime,
                    episodes = episodes,
                    streamsByEpisode = streamsByEpisode,
                    publishDay = dto.publishDay?.value,
                )
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(AppError.Parsing("Ошибка разбора релиза AniLiberty #$releaseId: ${it.message}", it)) },
            )
        }
    }

    private fun AniLibertyReleaseDto.toDomainAnime(origin: String): Anime {
        val canonicalId = "libria:$id"
        val bestScore = shikimori?.rating ?: mal?.rating ?: rating?.average
        val airedCount = episodes.size.takeIf { it > 0 } ?: latestEpisode?.ordinal?.roundToInt()
        return Anime(
            id = canonicalId,
            shikimoriId = shikimori?.id,
            malId = mal?.id,
            anilistId = null,
            anilibertyId = id,
            titleRu = name.main.ifBlank { name.english ?: "Без названия" },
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

    private fun AniLibertyEpisodeDto.toDomainEpisode(animeId: String, origin: String): Episode = Episode(
        animeId = animeId,
        number = ordinal.roundToInt(),
        title = name?.takeIf { it.isNotBlank() },
        previewUrl = resolveMediaUrl(origin, preview?.bestPath()),
        durationSeconds = duration,
        openingStartSec = opening?.start,
        openingEndSec = opening?.stop,
        endingStartSec = ending?.start,
        endingEndSec = ending?.stop,
    )

    private fun AniLibertyEpisodeDto.toVideoStreams(): List<VideoStream> = buildList {
        hls1080?.takeIf { it.isNotBlank() }?.let {
            add(VideoStream(url = it, quality = "1080p", providerId = PROVIDER_ID, voiceover = STUDIO_NAME))
        }
        hls720?.takeIf { it.isNotBlank() }?.let {
            add(VideoStream(url = it, quality = "720p", providerId = PROVIDER_ID, voiceover = STUDIO_NAME))
        }
        hls480?.takeIf { it.isNotBlank() }?.let {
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
            ?: return AppResult.Error(AppError.Parsing("Некорректный ID релиза AniLiberty: $remoteIdOrUrl"))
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
            ?: return AppResult.Error(AppError.Parsing("Некорректный ID релиза AniLiberty: $remoteIdOrUrl"))
        return when (val res = api.getReleaseDetails(releaseId)) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(res.data.episodes)
        }
    }

    override suspend fun getStreams(
        remoteIdOrUrl: String,
        episodeNumber: Int,
        voiceover: String?,
    ): AppResult<List<VideoStream>> {
        val releaseId = remoteIdOrUrl.toLongOrNull()
            ?: return AppResult.Error(AppError.Parsing("Некорректный ID релиза AniLiberty: $remoteIdOrUrl"))
        return when (val res = api.getReleaseDetails(releaseId)) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(res.data.streamsByEpisode[episodeNumber].orEmpty())
        }
    }
}
