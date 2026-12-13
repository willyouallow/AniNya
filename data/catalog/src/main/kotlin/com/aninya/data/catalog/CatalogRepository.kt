package com.aninya.data.catalog

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.ContinueWatchingRow
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.dao.SourceMappingDao
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.database.entity.EpisodeProgressEntity
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.database.entity.SourceTitleMappingEntity
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.Episode
import com.aninya.core.model.EpisodeProgress
import com.aninya.core.model.LibraryEntry
import com.aninya.core.model.VideoStream
import com.aninya.core.model.VoiceoverOption
import com.aninya.core.model.WatchStatus
import com.aninya.provider.aniliberty.AniLibertyApi
import com.aninya.provider.api.AnimeProvider
import com.aninya.provider.api.ExtensionManager
import com.aninya.provider.api.ProviderSearchHit
import com.aninya.provider.api.SourceTitleMatcher
import com.aninya.provider.api.VoiceoverExtractor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class ContinueWatchingItem(
    val anime: Anime,
    val progress: EpisodeProgress,
)

data class ProviderSummary(
    val id: String,
    val displayName: String,
    val isBuiltIn: Boolean,
)

data class ProviderSourceBundle(
    val providerId: String,
    val providerName: String,
    val remoteUrl: String,
    val matchedRemoteTitle: String?,
    val isManualMapping: Boolean,
    val episodes: List<Episode>,
    val voiceovers: List<VoiceoverOption>,
    val streamsByEpisode: Map<Int, List<VideoStream>> = emptyMap(),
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
    private val extensionManager: ExtensionManager,
    private val settingsRepository: SettingsRepository,
    private val animeDao: AnimeDao,
    private val libraryDao: LibraryDao,
    private val episodeProgressDao: EpisodeProgressDao,
    private val sourceMappingDao: SourceMappingDao,
    private val json: Json,
) {
    fun observeAvailableProviders(): Flow<List<ProviderSummary>> =
        extensionManager.activeProviders.map { dynamic ->
            buildList {
                add(
                    ProviderSummary(
                        id = AniLibertyApi.PROVIDER_ID,
                        displayName = AniLibertyApi.STUDIO_NAME,
                        isBuiltIn = true,
                    ),
                )
                dynamic.forEach { p ->
                    add(ProviderSummary(id = p.id, displayName = p.displayName, isBuiltIn = p.isBuiltIn))
                }
            }
        }

    fun getDynamicProvider(providerId: String): AnimeProvider? =
        extensionManager.activeProviders.value.firstOrNull { it.id == providerId }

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

    /**
     * Загружает серии и список студий озвучки для выбранного источника (встроенный AniLiberty или Aniyomi-расширение).
     * Для сторонних расширений использует кэш `source_title_mapping` или авто-матчинг `SourceTitleMatcher`.
     */
    suspend fun loadProviderSource(
        anime: Anime,
        providerId: String,
        preferredVoiceover: String? = null,
    ): AppResult<ProviderSourceBundle> {
        if (providerId == AniLibertyApi.PROVIDER_ID) {
            return when (val details = loadAnimeDetails(anime.id)) {
                is AppResult.Error -> details
                is AppResult.Success -> AppResult.Success(
                    ProviderSourceBundle(
                        providerId = AniLibertyApi.PROVIDER_ID,
                        providerName = AniLibertyApi.STUDIO_NAME,
                        remoteUrl = anime.anilibertyId?.toString() ?: anime.id,
                        matchedRemoteTitle = anime.titleRu,
                        isManualMapping = false,
                        episodes = details.data.episodes,
                        voiceovers = details.data.voiceovers,
                        streamsByEpisode = details.data.streamsByEpisode,
                    ),
                )
            }
        }

        val provider = getDynamicProvider(providerId)
            ?: return AppResult.Error(AppError.ProviderUnavailable(providerId, "Расширение недоступно или не подтверждено"))

        val existingMapping = sourceMappingDao.getMapping(anime.id, providerId)
        val mapping = if (existingMapping != null) {
            existingMapping
        } else {
            val queries = listOfNotNull(anime.titleRu, anime.titleEn, anime.titleRomaji)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

            var bestHit: ProviderSearchHit? = null
            for (query in queries) {
                val hits = (provider.search(query) as? AppResult.Success)?.data.orEmpty()
                bestHit = SourceTitleMatcher.findBestMatch(anime, hits)
                if (bestHit != null) break
            }
            if (bestHit == null) {
                return AppResult.Error(
                    AppError.ProviderUnavailable(
                        providerId = providerId,
                        message = "Не найдено автосовпадение в ${provider.displayName}. Используй «Привязать вручную».",
                    ),
                )
            }
            SourceTitleMappingEntity(
                animeId = anime.id,
                providerId = providerId,
                remoteUrl = bestHit.remoteIdOrUrl,
                remoteTitle = bestHit.title,
                isManualOverride = false,
                matchedAt = System.currentTimeMillis(),
            ).also { sourceMappingDao.upsert(it) }
        }

        val priority = settingsRepository.userPreferences.first().voiceoverPriority
        val rawVoiceovers = (provider.getVoiceovers(mapping.remoteUrl) as? AppResult.Success)?.data.orEmpty()
        val sortedVoiceovers = VoiceoverExtractor.sortByUserPriority(rawVoiceovers, priority)
        val activeVoice = preferredVoiceover?.takeIf { pref ->
            sortedVoiceovers.any { it.studioName.equals(pref, ignoreCase = true) }
        } ?: sortedVoiceovers.firstOrNull()?.studioName

        return when (val episodesRes = provider.getEpisodes(anime.id, mapping.remoteUrl, activeVoice)) {
            is AppResult.Error -> episodesRes
            is AppResult.Success -> AppResult.Success(
                ProviderSourceBundle(
                    providerId = providerId,
                    providerName = provider.displayName,
                    remoteUrl = mapping.remoteUrl,
                    matchedRemoteTitle = mapping.remoteTitle,
                    isManualMapping = mapping.isManualOverride,
                    episodes = episodesRes.data,
                    voiceovers = sortedVoiceovers,
                ),
            )
        }
    }

    suspend fun searchProviderCandidates(
        providerId: String,
        query: String,
    ): AppResult<List<ProviderSearchHit>> {
        val provider = getDynamicProvider(providerId)
            ?: return AppResult.Error(AppError.ProviderUnavailable(providerId, "Источник не найден"))
        return provider.search(query)
    }

    suspend fun saveManualSourceMapping(
        animeId: String,
        providerId: String,
        hit: ProviderSearchHit,
    ) {
        sourceMappingDao.upsert(
            SourceTitleMappingEntity(
                animeId = animeId,
                providerId = providerId,
                remoteUrl = hit.remoteIdOrUrl,
                remoteTitle = hit.title,
                isManualOverride = true,
                matchedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun loadStreamsForEpisode(
        anime: Anime,
        providerId: String,
        episodeNumber: Int,
        voiceover: String?,
        builtInStreamsCache: Map<Int, List<VideoStream>> = emptyMap(),
    ): AppResult<List<VideoStream>> {
        if (providerId == AniLibertyApi.PROVIDER_ID) {
            val cached = builtInStreamsCache[episodeNumber].orEmpty()
            if (cached.isNotEmpty()) return AppResult.Success(cached)
            return when (val details = loadAnimeDetails(anime.id)) {
                is AppResult.Error -> details
                is AppResult.Success -> AppResult.Success(details.data.streamsByEpisode[episodeNumber].orEmpty())
            }
        }
        val provider = getDynamicProvider(providerId)
            ?: return AppResult.Error(AppError.ProviderUnavailable(providerId, "Расширение недоступно"))
        val mapping = sourceMappingDao.getMapping(anime.id, providerId)
            ?: return when (val bound = loadProviderSource(anime, providerId, voiceover)) {
                is AppResult.Error -> bound
                is AppResult.Success -> provider.getStreams(bound.data.remoteUrl, episodeNumber, voiceover)
            }
        return provider.getStreams(mapping.remoteUrl, episodeNumber, voiceover)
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

    suspend fun setWatchStatus(
        anime: Anime,
        status: WatchStatus?,
        preferredProviderId: String = AniLibertyApi.PROVIDER_ID,
        preferredVoiceover: String = AniLibertyApi.STUDIO_NAME,
    ) {
        animeDao.upsert(anime.toEntity())
        if (status == null) {
            libraryDao.delete(anime.id)
        } else {
            val now = System.currentTimeMillis()
            libraryDao.upsert(
                LibraryEntryEntity(
                    animeId = anime.id,
                    status = status,
                    preferredProviderId = preferredProviderId,
                    preferredVoiceover = preferredVoiceover,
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
