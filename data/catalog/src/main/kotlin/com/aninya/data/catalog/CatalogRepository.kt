package com.aninya.data.catalog

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.room.withTransaction
import com.aninya.core.database.AniNyaDatabase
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
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject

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
    val refreshError: String? = null,
)

class CatalogRepository @Inject constructor(
    private val aniLibertyApi: AniLibertyApi,
    private val shikimoriCatalogClient: ShikimoriCatalogClient,
    private val aniListClient: AniListClient,
    private val jikanEpisodeClient: JikanEpisodeClient,
    private val localFolderMediaManager: LocalFolderMediaManager,
    private val extensionManager: ExtensionManager,
    private val settingsRepository: SettingsRepository,
    private val database: AniNyaDatabase,
    private val animeDao: AnimeDao,
    private val libraryDao: LibraryDao,
    private val episodeProgressDao: EpisodeProgressDao,
    private val sourceMappingDao: SourceMappingDao,
    private val json: Json,
) : HomeCatalog {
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

    override suspend fun loadLatestReleases(limit: Int): AppResult<List<Anime>> {
        val result = aniLibertyApi.getLatestReleases(limit)
        return when (result) {
            is AppResult.Success -> AppResult.Success(cacheAnimeList(result.data).distinctBy { it.id })
            is AppResult.Error -> result
        }
    }

    override suspend fun loadRandomReleases(limit: Int): AppResult<List<Anime>> {
        val result = aniLibertyApi.getRandomReleases(limit)
        return when (result) {
            is AppResult.Success -> AppResult.Success(cacheAnimeList(result.data).distinctBy { it.id })
            is AppResult.Error -> result
        }
    }

    suspend fun loadCatalog(
        page: Int = 1,
        limit: Int = 24,
        onlyOngoing: Boolean = false,
        year: Int? = null,
    ): AppResult<List<Anime>> = loadCatalog(
        filter = com.aninya.core.model.CatalogFilter(
            sourceMode = com.aninya.core.model.CatalogSourceMode.ANILIBERTY,
            status = if (onlyOngoing) com.aninya.core.model.AnimeStatus.ONGOING else null,
            year = year,
        ),
        page = page,
        limit = limit,
    )

    override suspend fun loadCatalog(
        filter: com.aninya.core.model.CatalogFilter,
        page: Int,
        limit: Int,
    ): AppResult<List<Anime>> {
        val result = when (filter.sourceMode) {
            com.aninya.core.model.CatalogSourceMode.SHIKIMORI ->
                shikimoriCatalogClient.fetchCatalog(filter = filter, page = page, limit = limit)
            com.aninya.core.model.CatalogSourceMode.ANILIBERTY ->
                aniLibertyApi.getCatalogReleases(filter = filter, page = page, limit = limit)
        }
        return when (result) {
            is AppResult.Success -> AppResult.Success(cacheAnimeList(result.data).distinctBy { it.id })
            is AppResult.Error -> result
        }
    }

    suspend fun loadGenres(
        sourceMode: com.aninya.core.model.CatalogSourceMode,
    ): List<com.aninya.core.model.CatalogGenre> {
        val res = when (sourceMode) {
            com.aninya.core.model.CatalogSourceMode.SHIKIMORI -> shikimoriCatalogClient.fetchGenres()
            com.aninya.core.model.CatalogSourceMode.ANILIBERTY -> aniLibertyApi.getGenres()
        }
        return (res as? AppResult.Success)?.data.orEmpty()
    }

    suspend fun search(query: String): AppResult<List<Anime>> {
        val result = aniLibertyApi.searchReleases(query)
        return when (result) {
            is AppResult.Success -> AppResult.Success(cacheAnimeList(result.data).distinctBy { it.id })
            is AppResult.Error -> result
        }
    }

    override suspend fun loadWeeklySchedule(): AppResult<Map<Int, List<Anime>>> {
        val result = aniLibertyApi.getWeeklySchedule()
        if (result is AppResult.Success) {
            val all = result.data.values.flatten()
            val resolved = all.map { it.id }.zip(cacheAnimeList(all)).toMap()
            return AppResult.Success(result.data.mapValues { (_, entries) ->
                entries.map { resolved.getValue(it.id) }.distinctBy { it.id }
            })
        }
        return result
    }

    /**
     * Гарантирует, что все указанные `shikimoriIds` присутствуют в локальном кэше `anime_cache` Room
     * (пакетно догружает отсутствующие через Shikimori GraphQL по 50 шт. за запрос).
     * Возвращает карту `shikimoriId -> локальный animeId`.
     */
    suspend fun ensureShikimoriAnimesCached(shikimoriIds: List<Long>): Map<Long, String> {
        val unique = shikimoriIds.filter { it > 0L }.distinct()
        if (unique.isEmpty()) return emptyMap()

        val resolved = LinkedHashMap<Long, String>(unique.size)
        for (batch in unique.chunked(500)) {
            for (record in animeDao.getByShikimoriIds(batch)) {
                record.shikimoriId?.let { resolved.putIfAbsent(it, record.id) }
            }
        }
        val missing = unique.filterNot(resolved::containsKey)
        if (missing.isNotEmpty()) {
            val fetched = (shikimoriCatalogClient.fetchByIds(missing) as? AppResult.Success)?.data.orEmpty()
            if (fetched.isNotEmpty()) {
                cacheAnimeList(fetched).forEach { anime ->
                    anime.shikimoriId?.let { sid -> resolved[sid] = anime.id }
                }
            }
        }
        return resolved
    }

    private suspend fun resolveCached(id: String): AnimeEntity? {
        animeDao.getById(id)?.let { return it }
        val external = id.substringAfter(':', "").toLongOrNull()?.takeIf { it > 0 } ?: return null
        return when (id.substringBefore(':')) {
            "shiki" -> animeDao.getByShikimoriId(external)
            "libria" -> animeDao.getByAnilibertyId(external)
            "mal" -> animeDao.getByMalId(external)
            "anilist" -> animeDao.getByAnilistId(external)
            else -> null
        }
    }

    suspend fun cachedAnime(animeId: String): Anime? = resolveCached(animeId)?.toDomain()

    suspend fun loadAnimeDetails(animeId: String): AppResult<AnimeDetailsBundle> {
        val cachedEntity = resolveCached(animeId)
        val localId = cachedEntity?.id ?: animeId

        // Локальный сериал из папки SAF (`local_folder:<hash>`)
        if (animeId.startsWith(LocalFolderMediaManager.LOCAL_FOLDER_PREFIX)) {
            val cached = cachedEntity?.toDomain()
                ?: return AppResult.Error(AppError.Unknown("Локальный сериал не найден в кэше ($animeId)"))
            return when (val scanRes = localFolderMediaManager.loadLocalFolderBundle(animeId)) {
                is AppResult.Error -> scanRes
                is AppResult.Success -> {
                    val scan = scanRes.data
                    AppResult.Success(
                        AnimeDetailsBundle(
                            anime = cached.copy(
                                episodesTotal = scan.episodes.size,
                                episodesAired = scan.episodes.size,
                            ),
                            episodes = scan.episodes,
                            voiceovers = listOf(
                                VoiceoverOption(
                                    providerId = LocalFolderMediaManager.LOCAL_FOLDER_PROVIDER_ID,
                                    studioName = LocalFolderMediaManager.LOCAL_VOICEOVER_LABEL,
                                    rawLabel = LocalFolderMediaManager.LOCAL_VOICEOVER_LABEL,
                                    episodesCount = scan.episodes.size,
                                ),
                            ),
                            streamsByEpisode = scan.streamsByEpisode,
                        ),
                    )
                }
            }
        }

        // Внешний тайтл, открытый напрямую из Direct Extension Browser (`ext:<pkgHash>:<urlHash>`)
        if (animeId.startsWith("ext:")) {
            val cached = cachedEntity?.toDomain()
                ?: return AppResult.Error(AppError.Unknown("Тайтл расширения не найден в кэше ($animeId)"))
            return AppResult.Success(
                AnimeDetailsBundle(
                    anime = cached,
                    episodes = emptyList(),
                    voiceovers = emptyList(),
                    streamsByEpisode = emptyMap(),
                ),
            )
        }

        // AniList-only тайтл без MAL/Shikimori ID (`anilist:<id>`)
        if (animeId.startsWith("anilist:")) {
            val cached = cachedEntity?.toDomain()
                ?: return AppResult.Error(AppError.Unknown("Тайтл AniList не найден в кэше ($animeId)"))
            return AppResult.Success(
                AnimeDetailsBundle(
                    anime = cached,
                    episodes = emptyList(),
                    voiceovers = emptyList(),
                    streamsByEpisode = emptyMap(),
                ),
            )
        }

        // Canonical ID unification (C2): если открывается `libria:<id>`, проверяем наличие канонического `shiki:<id>` в Room
        if (animeId.startsWith("libria:")) {
            val rawLibriaId = animeId.removePrefix("libria:").toLongOrNull()
            if (rawLibriaId != null) {
                val canonicalShiki = animeDao.getByAnilibertyId(rawLibriaId)
                    ?.takeIf { it.id.startsWith("shiki:") }
                    ?: cachedEntity?.shikimoriId?.let { animeDao.getByShikimoriId(it) }
                        ?.takeIf { it.id.startsWith("shiki:") }
                val resolvedId = canonicalShiki?.id ?: animeId
                val resolvedCached = canonicalShiki ?: cachedEntity
                return loadAniLibertyDetailsInternal(
                    canonicalId = resolvedId,
                    libriaId = rawLibriaId,
                    existingCached = resolvedCached,
                )
            }
        }

        val aniLibertyManualMapping = sourceMappingDao.getMapping(animeId, AniLibertyApi.PROVIDER_ID)
        val isAniLibertyManuallyUnbound = aniLibertyManualMapping?.isManualOverride == true &&
            aniLibertyManualMapping.remoteUrl.isBlank()

        val directLibriaId = if (isAniLibertyManuallyUnbound) null else cachedEntity?.anilibertyId
        if (directLibriaId != null) {
            val loaded = loadAniLibertyDetailsInternal(
                canonicalId = localId,
                libriaId = directLibriaId,
                existingCached = cachedEntity,
            )
            // Самоисцеление без повторного HTTP-запроса: сверяем уже полученный ответ AniLiberty с кэшем Shikimori.
            if (loaded is AppResult.Success &&
                animeId.startsWith("shiki:") &&
                cachedEntity != null &&
                aniLibertyManualMapping?.isManualOverride != true
            ) {
                val cachedDomain = cachedEntity.toDomain()
                if (!isCompatibleAniLibertyMatch(cachedDomain, loaded.data.anime)) {
                    animeDao.upsert(cachedEntity.copy(anilibertyId = null))
                } else {
                    return loaded
                }
            } else {
                return loaded
            }
        }

        // Гибридный путь для любого тайтла из полной базы Shikimori (`shiki:<id>`)
        val shikiId = animeId.removePrefix("shiki:").toLongOrNull()
            ?: cachedEntity?.shikimoriId
            ?: return cachedEntity?.let {
                AppResult.Success(AnimeDetailsBundle(it.toDomain(), emptyList(), emptyList(), emptyMap()))
            } ?: AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_could_not_resolve_anime_id_for, animeId)))

        var baseAnime = when (val fetched = shikimoriCatalogClient.fetchAnimeById(shikiId)) {
            is AppResult.Success -> fetched.data.copy(
                id = localId,
                bannerUrl = fetched.data.bannerUrl ?: cachedEntity?.bannerUrl,
                anilistId = fetched.data.anilistId ?: cachedEntity?.anilistId,
                seedColorArgb = cachedEntity?.seedColorArgb,
            )
            is AppResult.Error -> cachedEntity?.toDomain()
                ?: return fetched
        }

        // Подтягиваем панорамный HD-баннер с AniList (без подмены вертикальным постером!)
        if (baseAnime.bannerUrl == null) {
            val malLookup = baseAnime.malId ?: shikiId
            aniListClient.fetchByMalId(malLookup)?.let { extra ->
                baseAnime = baseAnime.copy(
                    anilistId = extra.anilistId,
                    bannerUrl = extra.bannerUrl ?: baseAnime.bannerUrl,
                    score = baseAnime.score ?: extra.averageScore,
                )
            }
        }

        // Автоматически пытаемся сматчить тайтл с AniLiberty (если пользователь явно не отвязал источник)
        val matchedLibriaId = if (isAniLibertyManuallyUnbound) null else findMatchingAniLibertyReleaseId(baseAnime)
        if (matchedLibriaId != null) {
            val libriaRes = aniLibertyApi.getReleaseDetails(matchedLibriaId)
            if (libriaRes is AppResult.Success && isCompatibleAniLibertyMatch(baseAnime, libriaRes.data.anime)) {
                val libria = libriaRes.data
                val mergedEpisodesAired = when {
                    baseAnime.status == AnimeStatus.RELEASED && (baseAnime.episodesAired ?: 0) > 0 ->
                        maxOf(baseAnime.episodesAired ?: 0, libria.episodes.size)
                    else -> libria.episodes.size.takeIf { it > 0 } ?: baseAnime.episodesAired
                }
                val merged = baseAnime.copy(
                    anilibertyId = matchedLibriaId,
                    bannerUrl = baseAnime.bannerUrl ?: libria.anime.bannerUrl,
                    description = baseAnime.description ?: libria.anime.description,
                    episodesTotal = baseAnime.episodesTotal ?: libria.anime.episodesTotal,
                    episodesAired = mergedEpisodesAired,
                    genres = baseAnime.genres.ifEmpty { libria.anime.genres },
                )
                val canonical = cacheAnimeList(listOf(merged)).single()
                val maxEp = libria.episodes.maxOfOrNull { it.number } ?: libria.episodes.size
                val voiceovers = listOf(
                    VoiceoverOption(
                        providerId = AniLibertyApi.PROVIDER_ID,
                        studioName = AniLibertyApi.STUDIO_NAME,
                        rawLabel = AniLibertyApi.STUDIO_NAME,
                        isSubtitles = false,
                        episodesCount = libria.episodes.size,
                        maxEpisodeNumber = maxEp,
                    ),
                )
                return AppResult.Success(
                    AnimeDetailsBundle(
                        anime = canonical,
                        episodes = libria.episodes.map { it.copy(animeId = canonical.id) },
                        voiceovers = voiceovers,
                        streamsByEpisode = libria.streamsByEpisode,
                    ),
                )
            }
        }

        // Даже если AniLiberty не озвучивала тайтл — карточка открывается полностью (для списков, комментариев и Aniyomi!)
        baseAnime = cacheAnimeList(listOf(baseAnime)).single()
        return AppResult.Success(
            AnimeDetailsBundle(
                anime = baseAnime,
                episodes = emptyList(),
                voiceovers = emptyList(),
                streamsByEpisode = emptyMap(),
            ),
        )
    }

    private suspend fun loadAniLibertyDetailsInternal(
        canonicalId: String,
        libriaId: Long,
        existingCached: AnimeEntity?,
    ): AppResult<AnimeDetailsBundle> {
        return when (val res = aniLibertyApi.getReleaseDetails(libriaId)) {
            is AppResult.Error -> {
                if (existingCached != null) {
                    AppResult.Success(
                        AnimeDetailsBundle(
                            anime = existingCached.toDomain(),
                            episodes = emptyList(),
                            voiceovers = emptyList(),
                            streamsByEpisode = emptyMap(),
                            refreshError = res.error.message,
                        ),
                    )
                } else {
                    res
                }
            }
            is AppResult.Success -> {
                val remoteShikiId = res.data.anime.shikimoriId
                val unifiedShiki = if (canonicalId.startsWith("libria:") && remoteShikiId != null) {
                    animeDao.getByShikimoriId(remoteShikiId)?.takeIf { it.id.startsWith("shiki:") }
                } else {
                    null
                }
                val resolvedId = unifiedShiki?.id ?: canonicalId
                val mergeBase = unifiedShiki ?: existingCached

                // Сохраняем приоритет качественных метаданных Shikimori (постер, синонимы, рейтинг),
                // не затирая их полями из AniLiberty.
                var enriched = res.data.anime.copy(
                    id = resolvedId,
                    anilibertyId = libriaId,
                    shikimoriId = mergeBase?.shikimoriId ?: res.data.anime.shikimoriId,
                    malId = mergeBase?.malId ?: res.data.anime.malId,
                    posterUrl = mergeBase?.posterUrl?.takeIf { it.isNotBlank() } ?: res.data.anime.posterUrl,
                    bannerUrl = mergeBase?.bannerUrl?.takeIf { it.isNotBlank() } ?: res.data.anime.bannerUrl,
                    anilistId = mergeBase?.anilistId ?: res.data.anime.anilistId,
                    score = mergeBase?.score ?: res.data.anime.score,
                    seedColorArgb = mergeBase?.seedColorArgb,
                )

                if (enriched.bannerUrl == null && enriched.malId != null) {
                    aniListClient.fetchByMalId(enriched.malId!!)?.let { extra ->
                        enriched = enriched.copy(
                            anilistId = extra.anilistId,
                            bannerUrl = extra.bannerUrl ?: enriched.bannerUrl,
                            score = enriched.score ?: extra.averageScore,
                        )
                    }
                }

                val mergedEntity = mergeWithExisting(enriched, mergeBase)
                animeDao.upsert(mergedEntity)
                val maxEp = res.data.episodes.maxOfOrNull { it.number } ?: res.data.episodes.size
                val voiceovers = listOf(
                    VoiceoverOption(
                        providerId = AniLibertyApi.PROVIDER_ID,
                        studioName = AniLibertyApi.STUDIO_NAME,
                        rawLabel = AniLibertyApi.STUDIO_NAME,
                        isSubtitles = false,
                        episodesCount = res.data.episodes.size,
                        maxEpisodeNumber = maxEp,
                    ),
                )
                AppResult.Success(
                    AnimeDetailsBundle(
                        anime = mergedEntity.toDomain(),
                        episodes = res.data.episodes.map { it.copy(animeId = resolvedId) },
                        voiceovers = voiceovers,
                        streamsByEpisode = res.data.streamsByEpisode,
                    ),
                )
            }
        }
    }

    private fun isCompatibleAniLibertyMatch(target: Anime, candidate: Anime): Boolean {
        if (target.shikimoriId != null && (candidate.shikimoriId == target.shikimoriId || candidate.malId == target.shikimoriId)) {
            return true
        }
        if (target.malId != null && (candidate.malId == target.malId || candidate.shikimoriId == target.malId)) {
            return true
        }
        // Жёсткий барьер по году выхода (разница >= 3 лет — это разные релизы).
        if (target.year != null && candidate.year != null && kotlin.math.abs(target.year!! - candidate.year!!) >= 3) {
            return false
        }
        // Жёсткий барьер по числу серий для длинных завершённых тайтлов (например, 74 vs 12).
        val targetTotal = target.episodesTotal
        val candTotal = candidate.episodesTotal ?: candidate.episodesAired
        if (target.status == AnimeStatus.RELEASED &&
            targetTotal != null && targetTotal >= 24 &&
            candTotal != null && candTotal > 0 &&
            candTotal < targetTotal / 2
        ) {
            return false
        }
        val refTitles = listOfNotNull(target.titleRu, target.titleEn, target.titleRomaji) + target.synonyms
        val candidateTitles = listOfNotNull(candidate.titleRu, candidate.titleEn, candidate.titleRomaji)
            .filter { it.isNotBlank() }
        val bestTitleScore = candidateTitles.maxOfOrNull { candTitle ->
            SourceTitleMatcher.scoreCandidate(
                referenceTitles = refTitles,
                targetYear = target.year,
                candidate = ProviderSearchHit(
                    providerId = AniLibertyApi.PROVIDER_ID,
                    remoteIdOrUrl = candidate.anilibertyId?.toString().orEmpty(),
                    title = candTitle,
                    year = candidate.year,
                ),
            )
        } ?: 0.0
        return bestTitleScore >= 0.78
    }

    private suspend fun findMatchingAniLibertyReleaseId(anime: Anime): Long? {
        val queries = listOfNotNull(anime.titleRu, anime.titleEn, anime.titleRomaji)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()
            .take(2)
        val candidates = mutableListOf<Anime>()
        for (query in queries) {
            val candidates = (aniLibertyApi.searchReleases(query) as? AppResult.Success)?.data.orEmpty()
            if (candidates.isEmpty()) continue
            // 1. Точное совпадение по Shikimori ID / MAL ID
            anime.shikimoriId?.let { sid ->
                candidates.firstOrNull { it.shikimoriId == sid || it.malId == sid }?.anilibertyId?.let { return it }
            }
            // 2. Предварительный фильтр по году/сериям + fuzzy-матчинг по RU и EN названиям
            val compatible = candidates.filter { isCompatibleAniLibertyMatch(anime, it) }
            if (compatible.isEmpty()) continue
            val hits = compatible.flatMap { c ->
                val rid = c.anilibertyId ?: return@flatMap emptyList()
                listOfNotNull(c.titleRu, c.titleEn)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .map { title ->
                        ProviderSearchHit(
                            providerId = AniLibertyApi.PROVIDER_ID,
                            remoteIdOrUrl = rid.toString(),
                            title = title,
                            year = c.year,
                            posterUrl = c.posterUrl,
                        )
                    }
            }
            val best = SourceTitleMatcher.findBestMatch(anime, hits, minScore = 0.78)
            best?.remoteIdOrUrl?.toLongOrNull()?.let { return it }
        }
        return matchingReleaseId(anime, candidates)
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
        if (providerId == LocalFolderMediaManager.LOCAL_FOLDER_PROVIDER_ID ||
            anime.id.startsWith(LocalFolderMediaManager.LOCAL_FOLDER_PREFIX)
        ) {
            return when (val scanRes = localFolderMediaManager.loadLocalFolderBundle(anime.id)) {
                is AppResult.Error -> scanRes
                is AppResult.Success -> AppResult.Success(
                    ProviderSourceBundle(
                        providerId = LocalFolderMediaManager.LOCAL_FOLDER_PROVIDER_ID,
                        providerName = LocalFolderMediaManager.LOCAL_VOICEOVER_LABEL,
                        remoteUrl = anime.id,
                        matchedRemoteTitle = scanRes.data.folderName,
                        isManualMapping = true,
                        episodes = scanRes.data.episodes,
                        voiceovers = listOf(
                            VoiceoverOption(
                                providerId = LocalFolderMediaManager.LOCAL_FOLDER_PROVIDER_ID,
                                studioName = LocalFolderMediaManager.LOCAL_VOICEOVER_LABEL,
                                rawLabel = LocalFolderMediaManager.LOCAL_VOICEOVER_LABEL,
                                episodesCount = scanRes.data.episodes.size,
                            ),
                        ),
                        streamsByEpisode = scanRes.data.streamsByEpisode,
                    ),
                )
            }
        }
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
            ?: return AppResult.Error(AppError.ProviderUnavailable(providerId, appText(TextRes.string.aninya_extension_unavailable_or_unverified)))

        val priority = settingsRepository.userPreferences.first().voiceoverPriority

        suspend fun fetchForRemote(
            remoteUrl: String,
            remoteTitle: String,
            isManual: Boolean,
        ): AppResult<ProviderSourceBundle> {
            val rawVoiceovers = (provider.getVoiceovers(remoteUrl) as? AppResult.Success)?.data.orEmpty()
            val sortedVoiceovers = VoiceoverExtractor.sortByUserPriority(rawVoiceovers, priority)
            val activeVoice = preferredVoiceover?.takeIf { pref ->
                sortedVoiceovers.any { it.studioName.equals(pref, ignoreCase = true) }
            } ?: sortedVoiceovers.firstOrNull()?.studioName

            return when (val episodesRes = provider.getEpisodes(anime.id, remoteUrl, activeVoice)) {
                is AppResult.Error -> episodesRes
                is AppResult.Success -> AppResult.Success(
                    ProviderSourceBundle(
                        providerId = providerId,
                        providerName = provider.displayName,
                        remoteUrl = remoteUrl,
                        matchedRemoteTitle = remoteTitle,
                        isManualMapping = isManual,
                        episodes = episodesRes.data,
                        voiceovers = sortedVoiceovers,
                    ),
                )
            }
        }

        val existingMapping = sourceMappingDao.getMapping(anime.id, providerId)
        if (existingMapping != null) {
            val isAutoMappingStillValid = existingMapping.isManualOverride ||
                SourceTitleMatcher.findBestMatch(
                    anime = anime,
                    candidates = listOf(
                        ProviderSearchHit(
                            providerId = providerId,
                            remoteIdOrUrl = existingMapping.remoteUrl,
                            title = existingMapping.remoteTitle,
                        ),
                    ),
                    minScore = 0.72,
                ) != null
            if (!isAutoMappingStillValid) {
                // Самоисцеление: удаляем старую ошибочную авто-привязку (например, "Монстр" -> "Монстрик Карамелька").
                sourceMappingDao.deleteMapping(anime.id, providerId)
            } else {
                val existingRes = fetchForRemote(
                    remoteUrl = existingMapping.remoteUrl,
                    remoteTitle = existingMapping.remoteTitle,
                    isManual = existingMapping.isManualOverride,
                )
                // Если привязка ручная или реально отдала серии — сразу возвращаем; иначе пробуем переискать (например, если страница удалена на сайте).
                if (existingMapping.isManualOverride || (existingRes is AppResult.Success && existingRes.data.episodes.isNotEmpty())) {
                    return existingRes
                }
            }
        }

        val queries = listOfNotNull(anime.titleRu, anime.titleEn, anime.titleRomaji)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val rankedCandidates = linkedMapOf<String, ProviderSearchHit>()
        var lastSearchError: AppError? = null
        var hadAnySuccess = false
        for (query in queries) {
            when (val searchRes = provider.search(query)) {
                is AppResult.Success -> {
                    hadAnySuccess = true
                    SourceTitleMatcher.findRankedMatches(anime, searchRes.data, minScore = 0.72, maxCount = 4)
                        .forEach { hit -> rankedCandidates.putIfAbsent(hit.remoteIdOrUrl, hit) }
                    if (rankedCandidates.size >= 3) break
                }
                is AppResult.Error -> {
                    lastSearchError = searchRes.error
                }
            }
        }

        if (rankedCandidates.isEmpty()) {
            if (!hadAnySuccess && lastSearchError != null) {
                return AppResult.Error(lastSearchError)
            }
            return AppResult.Error(
                AppError.ProviderUnavailable(
                    providerId = providerId,
                    message = appText(TextRes.string.aninya_no_match_in_select_link_manually, provider.displayName),
                ),
            )
        }

        var lastCandidateError: AppError? = null
        var firstEmptyBundle: ProviderSourceBundle? = null
        for (candidate in rankedCandidates.values.take(3)) {
            when (val res = fetchForRemote(candidate.remoteIdOrUrl, candidate.title, isManual = false)) {
                is AppResult.Success -> {
                    if (res.data.episodes.isNotEmpty()) {
                        sourceMappingDao.upsert(
                            SourceTitleMappingEntity(
                                animeId = anime.id,
                                providerId = providerId,
                                remoteUrl = candidate.remoteIdOrUrl,
                                remoteTitle = candidate.title,
                                isManualOverride = false,
                                matchedAt = System.currentTimeMillis(),
                            ),
                        )
                        return res
                    } else if (firstEmptyBundle == null) {
                        firstEmptyBundle = res.data
                    }
                }
                is AppResult.Error -> {
                    lastCandidateError = res.error
                }
            }
        }

        if (lastCandidateError != null) {
            return AppResult.Error(lastCandidateError)
        }
        return if (firstEmptyBundle != null) {
            AppResult.Success(firstEmptyBundle)
        } else {
            AppResult.Error(
                AppError.ProviderUnavailable(
                    providerId = providerId,
                    message = appText(TextRes.string.aninya_the_release_is_empty_or_missing_from, provider.displayName),
                ),
            )
        }
    }

    suspend fun searchProviderCandidates(
        providerId: String,
        query: String,
    ): AppResult<List<ProviderSearchHit>> {
        val provider = getDynamicProvider(providerId)
            ?: return AppResult.Error(AppError.ProviderUnavailable(providerId, appText(TextRes.string.aninya_source_not_found)))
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

    suspend fun unbindProviderMapping(animeId: String, providerId: String) {
        if (providerId == AniLibertyApi.PROVIDER_ID && !animeId.startsWith("libria:")) {
            sourceMappingDao.upsert(
                SourceTitleMappingEntity(
                    animeId = animeId,
                    providerId = AniLibertyApi.PROVIDER_ID,
                    remoteUrl = "",
                    remoteTitle = "",
                    isManualOverride = true,
                    matchedAt = System.currentTimeMillis(),
                ),
            )
            val existing = animeDao.getById(animeId)
            if (existing != null && existing.anilibertyId != null) {
                animeDao.upsert(existing.copy(anilibertyId = null))
            }
        } else {
            sourceMappingDao.deleteMapping(animeId, providerId)
        }
    }

    suspend fun createOrOpenExternalAnime(
        sourcePackage: String,
        remoteUrl: String,
        title: String,
        posterUrl: String?,
    ): String {
        val cleanPkg = sourcePackage.trim()
        val cleanUrl = remoteUrl.trim()
        val cleanTitle = title.trim().ifBlank { cleanUrl }
        val animeId = "ext:${cleanPkg.hashCode().toUInt()}:${cleanUrl.hashCode().toUInt()}"
        val anime = Anime(
            id = animeId,
            titleRu = cleanTitle,
            posterUrl = posterUrl?.takeIf { it.isNotBlank() },
        )
        cacheAnimeList(listOf(anime))
        sourceMappingDao.upsert(
            SourceTitleMappingEntity(
                animeId = animeId,
                providerId = "aniyomi:$cleanPkg",
                remoteUrl = cleanUrl,
                remoteTitle = cleanTitle,
                isManualOverride = true,
                matchedAt = System.currentTimeMillis(),
            ),
        )
        return animeId
    }

    suspend fun fetchAnimeByStudio(studioName: String): AppResult<List<Anime>> {
        val res = shikimoriCatalogClient.fetchAnimeByStudio(studioName)
        if (res is AppResult.Success && res.data.isNotEmpty()) {
            cacheAnimeList(res.data)
        }
        return res
    }

    suspend fun fetchAnimeBySeiyuu(personId: Long): AppResult<List<Anime>> {
        val res = shikimoriCatalogClient.fetchAnimeBySeiyuu(personId)
        if (res is AppResult.Success && res.data.isNotEmpty()) {
            cacheAnimeList(res.data)
        }
        return res
    }

    suspend fun fetchAnimeBySeiyuuName(seiyuuName: String, personId: Long? = null): AppResult<List<Anime>> {
        val resolvedId = personId?.takeIf { it > 0L }
            ?: shikimoriCatalogClient.searchPersonIdByName(seiyuuName)
            ?: return AppResult.Error(AppError.Unknown("Сэйю «$seiyuuName» не найден на Shikimori"))
        return fetchAnimeBySeiyuu(resolvedId)
    }

    override suspend fun loadOfflineCachedAnimes(limit: Int): List<Anime> =
        animeDao.getAll()
            .sortedByDescending { it.updatedAt }
            .take(limit)
            .map { it.toDomain() }

    suspend fun loadStreamsForEpisode(
        anime: Anime,
        providerId: String,
        episodeNumber: Int,
        voiceover: String?,
        builtInStreamsCache: Map<Int, List<VideoStream>> = emptyMap(),
    ): AppResult<List<VideoStream>> {
        if (providerId == LocalFolderMediaManager.LOCAL_FOLDER_PROVIDER_ID ||
            anime.id.startsWith(LocalFolderMediaManager.LOCAL_FOLDER_PREFIX)
        ) {
            val cached = builtInStreamsCache[episodeNumber].orEmpty()
            if (cached.isNotEmpty()) return AppResult.Success(cached)
            return when (val scan = localFolderMediaManager.loadLocalFolderBundle(anime.id)) {
                is AppResult.Error -> scan
                is AppResult.Success -> AppResult.Success(scan.data.streamsByEpisode[episodeNumber].orEmpty())
            }
        }
        if (providerId == AniLibertyApi.PROVIDER_ID) {
            val cached = builtInStreamsCache[episodeNumber].orEmpty()
            if (cached.isNotEmpty()) return AppResult.Success(cached)
            return when (val details = loadAnimeDetails(anime.id)) {
                is AppResult.Error -> details
                is AppResult.Success -> AppResult.Success(details.data.streamsByEpisode[episodeNumber].orEmpty())
            }
        }
        val provider = getDynamicProvider(providerId)
            ?: return AppResult.Error(AppError.ProviderUnavailable(providerId, appText(TextRes.string.aninya_extension_unavailable)))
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

    override fun observeContinueWatching(limit: Int): Flow<List<ContinueWatchingItem>> =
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
        libraryDao.observeWithAnimeByStatus(status).map { rows ->
            rows.map { row ->
                row.entry.toDomain() to row.anime?.toDomain()
            }
        }

    suspend fun loadAnimeRichExtras(anime: Anime): AnimeRichExtras = coroutineScope {
        val shikiId = anime.shikimoriId
        val malLookup = anime.malId
        if (shikiId == null && anime.anilistId == null && malLookup == null) return@coroutineScope AnimeRichExtras()

        val extrasDeferred = async {
            if (shikiId != null) {
                (shikimoriCatalogClient.fetchAnimeRichExtras(shikiId) as? AppResult.Success)?.data
                    ?: AnimeRichExtras()
            } else {
                AnimeRichExtras()
            }
        }
        val aniListDeferred = async {
            aniListClient.fetchRichExtras(malId = malLookup, anilistId = anime.anilistId)
        }
        val jikanDeferred = async {
            if (malLookup != null && malLookup > 0L) {
                runCatching { jikanEpisodeClient.fetchEpisodes(malLookup) }.getOrDefault(emptyMap())
            } else {
                emptyMap()
            }
        }
        val themesDeferred = async {
            if (malLookup != null && malLookup > 0L) {
                runCatching { jikanEpisodeClient.fetchThemes(malLookup) }.getOrDefault(AnimeThemes())
            } else {
                AnimeThemes()
            }
        }
        val extras = extrasDeferred.await()
        val aniExtras = aniListDeferred.await()
        val jikanEpisodes = jikanDeferred.await()
        val themes = themesDeferred.await()
        val aniChars = aniExtras.characters

        val mergedCharacters = if (extras.characters.isNotEmpty()) {
            extras.characters.map { ch ->
                val normOrig = normalizeCharName(ch.nameOriginal ?: ch.nameRu)
                val matchedVa = aniChars.firstOrNull { ac ->
                    val normAc = normalizeCharName(ac.characterName)
                    normAc == normOrig ||
                        normAc.split(" ").toSet() == normOrig.split(" ").toSet() ||
                        (normOrig.length >= 4 && normAc.contains(normOrig)) ||
                        (normAc.length >= 4 && normOrig.contains(normAc))
                }
                if (matchedVa != null) {
                    ch.copy(
                        seiyuuName = matchedVa.seiyuuName,
                        seiyuuImageUrl = matchedVa.seiyuuImageUrl,
                    )
                } else {
                    ch
                }
            }
        } else {
            aniChars.mapIndexed { idx, ac ->
                AnimeCharacterItem(
                    id = "al_$idx",
                    nameRu = ac.characterName,
                    nameOriginal = ac.characterName,
                    roleRu = if (ac.isMain) appText(TextRes.string.aninya_main_174) else appText(TextRes.string.aninya_supporting),
                    isMain = ac.isMain,
                    imageUrl = ac.characterImageUrl,
                    seiyuuName = ac.seiyuuName,
                    seiyuuImageUrl = ac.seiyuuImageUrl,
                )
            }
        }

        val toCache = extras.related.map { it.anime } + extras.similar
        if (toCache.isNotEmpty()) {
            cacheAnimeList(toCache)
        }
        extras.copy(
            characters = mergedCharacters,
            episodePreviews = aniExtras.episodePreviews,
            jikanEpisodes = jikanEpisodes,
            themes = themes,
        )
    }

    private fun normalizeCharName(raw: String): String =
        raw.lowercase().replace('ё', 'е').replace(Regex("""[^a-zа-я0-9]+"""), " ").trim()

    suspend fun markEpisodesWatchedUpTo(
        animeId: String,
        upToEpisode: Int,
        providerId: String,
        voiceover: String,
    ) {
        if (upToEpisode < 1) return
        val existing = episodeProgressDao.getThrough(animeId, upToEpisode).associateBy { it.episodeNumber }
        val baseTime = System.currentTimeMillis() - upToEpisode
        (1..upToEpisode).asSequence().chunked(500).forEach { numbers ->
            val changes = numbers.mapNotNull { ep ->
                markEpisodeWatched(existing[ep], animeId, ep, providerId, voiceover, baseTime + ep)
            }
            if (changes.isNotEmpty()) episodeProgressDao.upsertAll(changes)
        }
    }

    suspend fun toggleSingleEpisodeWatched(
        animeId: String,
        episodeNumber: Int,
        providerId: String,
        voiceover: String,
    ): Boolean {
        val existing = episodeProgressDao.getForEpisode(animeId, episodeNumber)
        val nextWatched = !(existing?.isWatched == true)
        val duration = existing?.durationMs?.takeIf { it > 0L } ?: 1_440_000L
        episodeProgressDao.upsert(
            EpisodeProgressEntity(
                animeId = animeId,
                episodeNumber = episodeNumber,
                positionMs = if (nextWatched) duration else 0L,
                durationMs = duration,
                isWatched = nextWatched,
                lastProviderId = existing?.lastProviderId ?: providerId,
                lastVoiceover = existing?.lastVoiceover ?: voiceover,
                watchedAt = System.currentTimeMillis(),
            ),
        )
        return nextWatched
    }

    /**
     * Формирует персональные рекомендации на основе тайтлов пользователя в библиотеке (Смотрю / Просмотрено).
     */
    override suspend fun loadPersonalRecommendations(limit: Int): PersonalRecommendations {
        val watching = libraryDao.observeByStatus(WatchStatus.WATCHING).first()
        val completed = libraryDao.observeByStatus(WatchStatus.COMPLETED).first()
        val allOwnedIds = (watching + completed).mapTo(HashSet()) { it.animeId }

        val seedEntries = (watching.sortedByDescending { it.updatedAt }.take(2) +
            completed.sortedByDescending { it.score }.take(2)).distinctBy { it.animeId }
        if (seedEntries.isEmpty()) return PersonalRecommendations(null, emptyList())

        var primaryTitle: String? = null
        val collected = LinkedHashMap<String, Anime>()
        for (entry in seedEntries) {
            val cached = animeDao.getById(entry.animeId) ?: continue
            val shikiId = cached.shikimoriId ?: continue
            val similar = (shikimoriCatalogClient.fetchSimilarAnimes(shikiId, limit = 10) as? AppResult.Success)?.data
                .orEmpty()
            if (similar.isNotEmpty()) {
                if (primaryTitle == null) primaryTitle = cached.titleRu
                for (candidate in similar) {
                    if (candidate.id !in allOwnedIds && candidate.id !in collected) {
                        val existingByShiki = candidate.shikimoriId?.let { animeDao.getByShikimoriId(it) }
                        if (existingByShiki == null || existingByShiki.id !in allOwnedIds) {
                            collected[candidate.id] = candidate
                        }
                    }
                    if (collected.size >= limit) break
                }
            }
            if (collected.size >= limit) break
        }
        val list = collected.values.toList()
        return PersonalRecommendations(basedOnTitle = primaryTitle, items = cacheAnimeList(list).distinctBy { it.id })
    }

    suspend fun updateLibraryEntryDetails(
        anime: Anime,
        status: WatchStatus,
        score: Int,
        watchedEpisodes: Int,
        preferredProviderId: String? = null,
        preferredVoiceover: String? = null,
        rewatchCount: Int? = null,
        userNote: String? = null,
        notifyNewEpisodes: Boolean? = null,
    ) {
        val existing = libraryDao.getEntry(anime.id)
        val resolvedProvider = preferredProviderId?.takeIf { it.isNotBlank() }
            ?: existing?.preferredProviderId
            ?: AniLibertyApi.PROVIDER_ID
        val resolvedVoiceover = preferredVoiceover?.takeIf { it.isNotBlank() }
            ?: existing?.preferredVoiceover
            ?: AniLibertyApi.STUDIO_NAME
        val cleanedNote = if (userNote != null) userNote.trim().takeIf { it.isNotBlank() } else existing?.userNote
        libraryDao.upsert(
            LibraryEntryEntity(
                animeId = anime.id,
                status = status,
                score = score.coerceIn(0, 10),
                watchedEpisodesCount = watchedEpisodes.coerceAtLeast(0),
                preferredProviderId = resolvedProvider,
                preferredVoiceover = resolvedVoiceover,
                notifyNewEpisodes = notifyNewEpisodes ?: existing?.notifyNewEpisodes ?: true,
                lastNotifiedEpisode = existing?.lastNotifiedEpisode ?: 0,
                rewatchCount = (rewatchCount ?: existing?.rewatchCount ?: 0).coerceAtLeast(0),
                userNote = cleanedNote,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun updateLibraryNoteAndRewatch(
        animeId: String,
        score: Int,
        rewatchCount: Int,
        userNote: String?,
    ) {
        val existing = libraryDao.getEntry(animeId) ?: return
        libraryDao.upsert(
            existing.copy(
                score = score.coerceIn(0, 10),
                rewatchCount = rewatchCount.coerceAtLeast(0),
                userNote = userNote?.trim()?.takeIf { it.isNotBlank() },
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun updateNotifyNewEpisodes(animeId: String, enabled: Boolean) {
        libraryDao.updateNotifyNewEpisodes(animeId, enabled)
    }

    suspend fun saveEpisodeProgress(
        animeId: String,
        episodeNumber: Int,
        positionMs: Long,
        durationMs: Long,
        providerId: String,
        voiceover: String,
        watchedThresholdPercent: Int = 85,
        nextEpisodeNumber: Int? = null,
        canStartRepeat: Boolean = false,
    ) {
        val ratio = if (durationMs > 0L) (positionMs * 100L) / durationMs else 0L
        val previous = episodeProgressDao.getForEpisode(animeId, episodeNumber)
        val finished = ratio >= watchedThresholdPercent
        episodeProgressDao.upsert(
            playbackProgress(
                previous, animeId, episodeNumber, positionMs, durationMs, providerId, voiceover,
                finished, nextEpisodeNumber, canStartRepeat, System.currentTimeMillis(),
            ),
        )
    }

    suspend fun cacheAnimeList(list: List<Anime>, metadataOnly: Boolean = false): List<Anime> {
        if (list.isEmpty()) return emptyList()
        return database.withTransaction {
            val index = AnimeIdentityIndex()
            // Five IN lists, always below the historical SQLite limit of 999 parameters.
            list.chunked(180).forEach { batch ->
                animeDao.findIdentities(
                    batch.map { it.id }, batch.mapNotNull { it.shikimoriId },
                    batch.mapNotNull { it.anilibertyId }, batch.mapNotNull { it.malId },
                    batch.mapNotNull { it.anilistId },
                ).forEach { index.register(it.toDomain()) }
            }
            val changed = linkedMapOf<String, AnimeEntity>()
            val ids = list.map { item ->
                val previous = index.match(item)
                val incoming = when {
                    previous == null -> item
                    previous.conflictsWith(item) -> previous
                    else -> item.copy(id = previous.id, titleRu = if (metadataOnly) previous.titleRu else item.titleRu)
                }
                val entity = mergeWithExisting(incoming, previous?.toEntity())
                changed[entity.id] = entity
                index.register(entity.toDomain())
                entity.id
            }
            animeDao.upsertAll(changed.values.toList())
            ids.map { changed.getValue(it).toDomain() }
        }
    }

    private fun mergeWithExisting(anime: Anime, existing: AnimeEntity?): AnimeEntity {
        if (existing == null) return anime.toEntity()
        val existingGenres = runCatching { json.decodeFromString<List<String>>(existing.genresJson) }.getOrDefault(emptyList())
        val existingSynonyms = runCatching { json.decodeFromString<List<String>>(existing.synonymsJson) }.getOrDefault(emptyList())
        return anime.copy(
            shikimoriId = existing.shikimoriId?.takeIf { it > 0 } ?: anime.shikimoriId,
            malId = existing.malId?.takeIf { it > 0 } ?: anime.malId,
            anilistId = existing.anilistId?.takeIf { it > 0 } ?: anime.anilistId,
            anilibertyId = existing.anilibertyId?.takeIf { it > 0 } ?: anime.anilibertyId,
            titleRu = anime.titleRu.takeIf { it.isNotBlank() && it != anime.id } ?: existing.titleRu,
            titleEn = anime.titleEn ?: existing.titleEn,
            titleRomaji = anime.titleRomaji ?: existing.titleRomaji,
            synonyms = anime.synonyms.ifEmpty { existingSynonyms },
            description = anime.description?.takeIf { it.isNotBlank() } ?: existing.description,
            posterUrl = anime.posterUrl ?: existing.posterUrl,
            bannerUrl = anime.bannerUrl ?: existing.bannerUrl,
            episodesTotal = anime.episodesTotal ?: existing.episodesTotal,
            episodesAired = anime.episodesAired ?: existing.episodesAired,
            status = if (anime.status == AnimeStatus.UNKNOWN) existing.status else anime.status,
            kind = if (anime.kind == AnimeKind.UNKNOWN) existing.kind else anime.kind,
            year = anime.year ?: existing.year,
            score = anime.score ?: existing.score,
            genres = anime.genres.ifEmpty { existingGenres },
            seedColorArgb = anime.seedColorArgb ?: existing.seedColorArgb,
        ).toEntity()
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
        nextEpisodeNumber = nextEpisodeNumber,
        rewatching = rewatching,
        repeatCount = repeatCount,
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
        rewatchCount = rewatchCount,
        userNote = userNote,
        updatedAt = updatedAt,
    )

    private fun ContinueWatchingRow.toContinueWatchingItem(): ContinueWatchingItem =
        ContinueWatchingItem(
            anime = anime.toDomain(),
            progress = progress.toDomain().let { last ->
                if (!last.isWatched || last.rewatching) last else last.copy(
                    episodeNumber = last.nextEpisodeNumber ?: (last.episodeNumber + 1), positionMs = 0L, durationMs = 0L, isWatched = false,
                )
            },
        )
}
