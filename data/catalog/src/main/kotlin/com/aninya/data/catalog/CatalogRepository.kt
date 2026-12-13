package com.aninya.data.catalog

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.ContinueWatchingRow
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.database.entity.EpisodeProgressEntity
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.model.Anime
import com.aninya.core.model.Episode
import com.aninya.core.model.EpisodeProgress
import com.aninya.core.model.LibraryEntry
import com.aninya.core.model.VideoStream
import com.aninya.core.model.VoiceoverOption
import com.aninya.core.model.WatchStatus
import com.aninya.provider.aniliberty.AniLibertyApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class ContinueWatchingItem(
    val anime: Anime,
    val progress: EpisodeProgress,
)

data class AnimeDetailsBundle(
    val anime: Anime,
    val episodes: List<Episode>,
    val voiceovers: List<VoiceoverOption>,
    val streamsByEpisode: Map<Int, List<VideoStream>>,
)

@Singleton
class CatalogRepository @Inject constructor(
    private val aniLibertyApi: AniLibertyApi,
    private val aniListClient: AniListClient,
    private val animeDao: AnimeDao,
    private val libraryDao: LibraryDao,
    private val episodeProgressDao: EpisodeProgressDao,
    private val json: Json,
) {
    suspend fun loadLatestReleases(limit: Int = 20): AppResult<List<Anime>> {
        val result = aniLibertyApi.getLatestReleases(limit)
        if (result is AppResult.Success) {
            cacheAnimeList(result.data)
        }
        return result
    }

    suspend fun loadCatalog(
        page: Int = 1,
        limit: Int = 24,
        onlyOngoing: Boolean = false,
        year: Int? = null,
    ): AppResult<List<Anime>> {
        val result = aniLibertyApi.getCatalogReleases(page = page, limit = limit, onlyOngoing = onlyOngoing, year = year)
        if (result is AppResult.Success) {
            cacheAnimeList(result.data)
        }
        return result
    }

    suspend fun search(query: String): AppResult<List<Anime>> {
        val result = aniLibertyApi.searchReleases(query)
        if (result is AppResult.Success) {
            cacheAnimeList(result.data)
        }
        return result
    }

    suspend fun loadWeeklySchedule(): AppResult<Map<Int, List<Anime>>> {
        val result = aniLibertyApi.getWeeklySchedule()
        if (result is AppResult.Success) {
            cacheAnimeList(result.data.values.flatten())
        }
        return result
    }

    suspend fun loadAnimeDetails(animeId: String): AppResult<AnimeDetailsBundle> {
        val libriaId = animeId.removePrefix("libria:").toLongOrNull()
            ?: animeDao.getById(animeId)?.anilibertyId
            ?: return AppResult.Error(AppError.Parsing("Не удалось определить ID релиза для $animeId"))

        return when (val res = aniLibertyApi.getReleaseDetails(libriaId)) {
            is AppResult.Error -> res
            is AppResult.Success -> {
                val cached = animeDao.getById(res.data.anime.id)
                var enriched = res.data.anime.copy(
                    bannerUrl = res.data.anime.bannerUrl ?: cached?.bannerUrl,
                    anilistId = res.data.anime.anilistId ?: cached?.anilistId,
                    seedColorArgb = cached?.seedColorArgb,
                )

                // Подтягиваем панорамный HD-баннер с AniList, если у AniLiberty нет background_covers.
                if (enriched.bannerUrl == null && enriched.malId != null) {
                    aniListClient.fetchByMalId(enriched.malId!!)?.let { extra ->
                        enriched = enriched.copy(
                            anilistId = extra.anilistId,
                            bannerUrl = extra.bannerUrl ?: enriched.posterUrl,
                            score = enriched.score ?: extra.averageScore,
                        )
                    }
                }

                animeDao.upsert(enriched.toEntity())
                val voiceovers = listOf(
                    VoiceoverOption(
                        providerId = AniLibertyApi.PROVIDER_ID,
                        studioName = AniLibertyApi.STUDIO_NAME,
                        rawLabel = AniLibertyApi.STUDIO_NAME,
                        isSubtitles = false,
                        episodesCount = res.data.episodes.size,
                    ),
                )
                AppResult.Success(
                    AnimeDetailsBundle(
                        anime = enriched,
                        episodes = res.data.episodes,
                        voiceovers = voiceovers,
                        streamsByEpisode = res.data.streamsByEpisode,
                    ),
                )
            }
        }
    }

    suspend fun updateSeedColor(animeId: String, seedColorArgb: Int) {
        val existing = animeDao.getById(animeId) ?: return
        if (existing.seedColorArgb != seedColorArgb) {
            animeDao.upsert(existing.copy(seedColorArgb = seedColorArgb))
        }
    }

    fun observeContinueWatching(limit: Int = 15): Flow<List<ContinueWatchingItem>> =
        episodeProgressDao.observeContinueWatching(limit).map { rows ->
            rows.map { it.toContinueWatchingItem() }
        }

    fun observeEpisodeProgress(animeId: String): Flow<Map<Int, EpisodeProgress>> =
        episodeProgressDao.observeForAnime(animeId).map { list ->
            list.associate { it.episodeNumber to it.toDomain() }
        }

    fun observeLibraryEntry(animeId: String): Flow<LibraryEntry?> =
        libraryDao.observeEntry(animeId).map { it?.toDomain() }

    fun observeLibraryByStatus(status: WatchStatus): Flow<List<Pair<LibraryEntry, Anime?>>> =
        libraryDao.observeByStatus(status).map { entries ->
            entries.map { entry ->
                entry.toDomain() to animeDao.getById(entry.animeId)?.toDomain()
            }
        }

    suspend fun setWatchStatus(anime: Anime, status: WatchStatus?) {
        animeDao.upsert(anime.toEntity())
        if (status == null) {
            libraryDao.delete(anime.id)
        } else {
            val now = System.currentTimeMillis()
            libraryDao.upsert(
                LibraryEntryEntity(
                    animeId = anime.id,
                    status = status,
                    preferredProviderId = AniLibertyApi.PROVIDER_ID,
                    preferredVoiceover = AniLibertyApi.STUDIO_NAME,
                    updatedAt = now,
                ),
            )
        }
    }

    suspend fun saveEpisodeProgress(
        animeId: String,
        episodeNumber: Int,
        positionMs: Long,
        durationMs: Long,
        providerId: String,
        voiceover: String,
        watchedThresholdPercent: Int = 85,
    ) {
        val ratio = if (durationMs > 0L) (positionMs * 100L) / durationMs else 0L
        val isWatched = ratio >= watchedThresholdPercent
        val now = System.currentTimeMillis()
        episodeProgressDao.upsert(
            EpisodeProgressEntity(
                animeId = animeId,
                episodeNumber = episodeNumber,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                isWatched = isWatched,
                lastProviderId = providerId,
                lastVoiceover = voiceover,
                watchedAt = now,
            ),
        )
    }

    private suspend fun cacheAnimeList(list: List<Anime>) {
        if (list.isEmpty()) return
        val entities = list.map { anime ->
            val existing = animeDao.getById(anime.id)
            anime.copy(
                bannerUrl = anime.bannerUrl ?: existing?.bannerUrl,
                anilistId = anime.anilistId ?: existing?.anilistId,
                seedColorArgb = existing?.seedColorArgb,
            ).toEntity()
        }
        animeDao.upsertAll(entities)
    }

    private fun Anime.toEntity(): AnimeEntity = AnimeEntity(
        id = id,
        shikimoriId = shikimoriId,
        malId = malId,
        anilistId = anilistId,
        anilibertyId = anilibertyId,
        titleRu = titleRu,
        titleEn = titleEn,
        titleRomaji = titleRomaji,
        synonymsJson = json.encodeToString(synonyms),
        description = description,
        posterUrl = posterUrl,
        bannerUrl = bannerUrl,
        episodesTotal = episodesTotal,
        episodesAired = episodesAired,
        status = status,
        kind = kind,
        year = year,
        score = score,
        genresJson = json.encodeToString(genres),
        seedColorArgb = seedColorArgb,
        updatedAt = System.currentTimeMillis(),
    )

    private fun AnimeEntity.toDomain(): Anime = Anime(
        id = id,
        shikimoriId = shikimoriId,
        malId = malId,
        anilistId = anilistId,
        anilibertyId = anilibertyId,
        titleRu = titleRu,
        titleEn = titleEn,
        titleRomaji = titleRomaji,
        synonyms = runCatching { json.decodeFromString<List<String>>(synonymsJson) }.getOrDefault(emptyList()),
        description = description,
        posterUrl = posterUrl,
        bannerUrl = bannerUrl,
        episodesTotal = episodesTotal,
        episodesAired = episodesAired,
        status = status,
        kind = kind,
        year = year,
        score = score,
        genres = runCatching { json.decodeFromString<List<String>>(genresJson) }.getOrDefault(emptyList()),
        seedColorArgb = seedColorArgb,
    )

    private fun EpisodeProgressEntity.toDomain(): EpisodeProgress = EpisodeProgress(
        animeId = animeId,
        episodeNumber = episodeNumber,
        positionMs = positionMs,
        durationMs = durationMs,
        isWatched = isWatched,
        lastProviderId = lastProviderId,
        lastVoiceover = lastVoiceover,
        watchedAt = watchedAt,
    )

    private fun LibraryEntryEntity.toDomain(): LibraryEntry = LibraryEntry(
        animeId = animeId,
        status = status,
        score = score,
        watchedEpisodesCount = watchedEpisodesCount,
        preferredProviderId = preferredProviderId,
        preferredVoiceover = preferredVoiceover,
        notifyNewEpisodes = notifyNewEpisodes,
        lastNotifiedEpisode = lastNotifiedEpisode,
        updatedAt = updatedAt,
    )

    private fun ContinueWatchingRow.toContinueWatchingItem(): ContinueWatchingItem =
        ContinueWatchingItem(anime = anime.toDomain(), progress = progress.toDomain())
}
