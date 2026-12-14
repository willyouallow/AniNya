package com.aninya.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.common.ApplicationScope
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.DownloadDao
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.Episode
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.VideoStream
import com.aninya.core.model.WatchStatus
import com.aninya.core.network.DynamicProxySelector
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.catalog.EpisodeMetadataEnricher
import com.aninya.data.download.DownloadRepository
import com.aninya.data.skip.EpisodeSkipTimes
import com.aninya.data.skip.SkipRepository
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import javax.inject.Inject

data class PlayerScreenUiState(
    val isLoading: Boolean = true,
    val error: String? = null,
    val anime: Anime? = null,
    val providerId: String = "aniliberty",
    val voiceover: String? = null,
    val episodes: List<Episode> = emptyList(),
    val currentEpisode: Episode? = null,
    val availableStreams: List<VideoStream> = emptyList(),
    val activeStream: VideoStream? = null,
    val resumePositionMs: Long = 0L,
    val watchedThresholdPercent: Int = 85,
    val skipTimes: EpisodeSkipTimes = EpisodeSkipTimes(),
    val preferredAnime4kPreset: Anime4kPreset = Anime4kPreset.OFF,
    val autoSkipOpening: Boolean = false,
    val autoSkipEnding: Boolean = false,
) {
    val hasNextEpisode: Boolean
        get() {
            val cur = currentEpisode ?: return false
            return episodes.any { it.number > cur.number }
        }

    val hasPreviousEpisode: Boolean
        get() {
            val cur = currentEpisode ?: return false
            return episodes.any { it.number < cur.number }
        }
}

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val settingsRepository: SettingsRepository,
    private val skipRepository: SkipRepository,
    private val downloadRepository: DownloadRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
    private val animeDao: AnimeDao,
    private val libraryDao: LibraryDao,
    private val episodeProgressDao: EpisodeProgressDao,
    private val downloadDao: DownloadDao,
    private val json: Json,
    private val dynamicProxySelector: DynamicProxySelector,
    val sharedOkHttpClient: OkHttpClient,
    @ApplicationScope private val applicationScope: CoroutineScope,
) : ViewModel() {

    val currentProxyConfig: ProxyConfig
        get() = dynamicProxySelector.current()

    private val _uiState = MutableStateFlow(PlayerScreenUiState())
    val uiState: StateFlow<PlayerScreenUiState> = _uiState.asStateFlow()

    private var builtInStreamsByEpisode: Map<Int, List<VideoStream>> = emptyMap()
    private var loadedKey: String? = null
    private var lastLoadArgs: LoadArgs? = null
    private var skipLoadJob: Job? = null
    private var smartDownloadTriggeredForEp: Int? = null

    private data class LoadArgs(
        val animeId: String,
        val episodeNumber: Int,
        val providerId: String,
        val voiceover: String?,
    )

    init {
        settingsRepository.userPreferences
            .onEach { prefs ->
                _uiState.update {
                    it.copy(
                        watchedThresholdPercent = prefs.markWatchedThresholdPercent,
                        preferredAnime4kPreset = prefs.anime4kPreset,
                        autoSkipOpening = prefs.autoSkipOpening,
                        autoSkipEnding = prefs.autoSkipEnding,
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    fun retryLoad() {
        val args = lastLoadArgs ?: return
        loadedKey = null
        load(args.animeId, args.episodeNumber, args.providerId, args.voiceover)
    }

    fun load(
        animeId: String,
        episodeNumber: Int,
        providerId: String = "aniliberty",
        voiceover: String? = null,
    ) {
        val normalizedProvider = providerId.ifBlank { "aniliberty" }
        lastLoadArgs = LoadArgs(animeId, episodeNumber, normalizedProvider, voiceover)
        val key = "$animeId:$episodeNumber:$normalizedProvider:${voiceover.orEmpty()}"
        if (loadedKey == key && _uiState.value.activeStream != null) return
        loadedKey = key
        smartDownloadTriggeredForEp = null

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val prefs = settingsRepository.userPreferences.first()
            val savedProgress = catalogRepository.observeEpisodeProgress(animeId).first()
            val epProgress = savedProgress[episodeNumber]
            val startMs = if (epProgress != null && !epProgress.isWatched) epProgress.positionMs else 0L

            // 1. Проверяем наличие скачанного локального файла/HLS (работает даже в авиарежиме для shiki:* и libria:*!).
            val offlineStream = downloadRepository.findOfflineEpisodeStream(animeId, episodeNumber, voiceover)
            val detailsRes = catalogRepository.loadAnimeDetails(animeId)

            suspend fun applyOfflineFallback(fallbackAnime: Anime?) {
                val resolvedAnime = fallbackAnime
                    ?: animeDao.getById(animeId)?.toFullAnime()
                    ?: Anime(id = animeId, titleRu = animeId)
                val downloadedEpisodes = downloadDao.observeForAnime(animeId).first()
                    .filter { it.status == DownloadStatus.COMPLETED }
                    .map { it.episodeNumber }
                    .distinct()
                    .sorted()
                    .map { num -> Episode(animeId = animeId, number = num, title = "Серия $num (Офлайн)") }
                    .ifEmpty { listOf(Episode(animeId = animeId, number = episodeNumber, title = "Серия $episodeNumber (Офлайн)")) }
                val targetEp = downloadedEpisodes.firstOrNull { it.number == episodeNumber }
                    ?: Episode(animeId = animeId, number = episodeNumber, title = "Серия $episodeNumber (Офлайн)")
                val stream = offlineStream ?: return
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = null,
                        anime = resolvedAnime,
                        providerId = stream.providerId,
                        voiceover = voiceover ?: stream.voiceover,
                        episodes = downloadedEpisodes,
                        currentEpisode = targetEp,
                        availableStreams = listOf(stream),
                        activeStream = stream,
                        resumePositionMs = startMs,
                        watchedThresholdPercent = prefs.markWatchedThresholdPercent,
                        preferredAnime4kPreset = prefs.anime4kPreset,
                        autoSkipOpening = prefs.autoSkipOpening,
                        autoSkipEnding = prefs.autoSkipEnding,
                        skipTimes = EpisodeSkipTimes(),
                    )
                }
            }

            if (detailsRes is AppResult.Error) {
                if (offlineStream != null) {
                    applyOfflineFallback(fallbackAnime = null)
                    return@launch
                }
                _uiState.update { it.copy(isLoading = false, error = detailsRes.error.message) }
                return@launch
            }
            val bundle = (detailsRes as AppResult.Success).data
            builtInStreamsByEpisode = bundle.streamsByEpisode

            val sourceEpisodes: List<Episode>
            if (normalizedProvider == "aniliberty") {
                sourceEpisodes = bundle.episodes
            } else {
                when (val srcRes = catalogRepository.loadProviderSource(bundle.anime, normalizedProvider, voiceover)) {
                    is AppResult.Error -> {
                        if (offlineStream != null) {
                            applyOfflineFallback(fallbackAnime = bundle.anime)
                            return@launch
                        } else {
                            _uiState.update { it.copy(isLoading = false, error = srcRes.error.message) }
                            return@launch
                        }
                    }
                    is AppResult.Success -> {
                        sourceEpisodes = EpisodeMetadataEnricher.enrich(
                            episodes = srcRes.data.episodes,
                            builtInByNumber = bundle.episodes.associateBy { it.number },
                        )
                    }
                }
            }

            val targetEpisode = sourceEpisodes.firstOrNull { it.number == episodeNumber }
                ?: sourceEpisodes.firstOrNull()
            if (targetEpisode == null) {
                // В авиарежиме для кешированных shiki:* loadAnimeDetails возвращает Success с пустым списком серий —
                // при наличии скачанной серии всё равно запускаем офлайн-воспроизведение!
                if (offlineStream != null) {
                    applyOfflineFallback(fallbackAnime = bundle.anime)
                    return@launch
                }
                _uiState.update { it.copy(isLoading = false, error = "Серия #$episodeNumber не найдена") }
                return@launch
            }

            val onlineStreams = (
                catalogRepository.loadStreamsForEpisode(
                    anime = bundle.anime,
                    providerId = normalizedProvider,
                    episodeNumber = targetEpisode.number,
                    voiceover = voiceover,
                    builtInStreamsCache = builtInStreamsByEpisode,
                ) as? AppResult.Success
                )?.data.orEmpty()

            val combinedStreams = buildList {
                if (offlineStream != null) add(offlineStream)
                addAll(onlineStreams)
            }
            val selected = combinedStreams.firstOrNull()
            if (selected == null) {
                _uiState.update { it.copy(isLoading = false, error = "Нет доступных потоков для серии #${targetEpisode.number}") }
                return@launch
            }

            val skipEpisode = bundle.episodes.firstOrNull { it.number == targetEpisode.number } ?: targetEpisode

            _uiState.update {
                it.copy(
                    isLoading = false,
                    anime = bundle.anime,
                    providerId = normalizedProvider,
                    voiceover = voiceover ?: selected.voiceover,
                    episodes = sourceEpisodes,
                    currentEpisode = targetEpisode,
                    availableStreams = combinedStreams,
                    activeStream = selected,
                    resumePositionMs = startMs,
                    watchedThresholdPercent = prefs.markWatchedThresholdPercent,
                    preferredAnime4kPreset = prefs.anime4kPreset,
                    autoSkipOpening = prefs.autoSkipOpening,
                    autoSkipEnding = prefs.autoSkipEnding,
                    skipTimes = EpisodeSkipTimes(),
                )
            }
            loadSkipTimes(skipEpisode, bundle.anime.malId)
        }
    }

    fun selectQuality(stream: VideoStream, currentPosMs: Long) {
        _uiState.update {
            it.copy(
                activeStream = stream,
                resumePositionMs = currentPosMs,
            )
        }
    }

    fun playNextEpisode() {
        val st = _uiState.value
        val cur = st.currentEpisode ?: return
        val next = st.episodes.firstOrNull { it.number > cur.number } ?: return
        switchToEpisode(next)
    }

    fun playPreviousEpisode() {
        val st = _uiState.value
        val cur = st.currentEpisode ?: return
        val prev = st.episodes.lastOrNull { it.number < cur.number } ?: return
        switchToEpisode(prev)
    }

    fun playEpisode(episode: Episode) {
        if (_uiState.value.currentEpisode?.number == episode.number) return
        switchToEpisode(episode)
    }

    fun selectAnime4kPreset(preset: Anime4kPreset) {
        viewModelScope.launch {
            settingsRepository.setAnime4kPreset(preset)
        }
    }

    fun toggleAutoSkipOpening(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoSkipOpening(enabled)
        }
    }

    fun toggleAutoSkipEnding(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoSkipEnding(enabled)
        }
    }

    fun refreshSkipTimesWithDuration(durationMs: Long) {
        val st = _uiState.value
        val ep = st.currentEpisode ?: return
        val malId = st.anime?.malId ?: return
        if (durationMs <= 0L || (st.skipTimes.opening != null && st.skipTimes.ending != null)) return
        loadSkipTimes(ep, malId, episodeLengthSec = durationMs / 1000.0)
    }

    fun saveProgress(positionMs: Long, durationMs: Long) {
        val st = _uiState.value
        val anime = st.anime ?: return
        val epNumber = st.currentEpisode?.number ?: return
        val stream = st.activeStream ?: return
        if (durationMs <= 0L) return

        val ratio = (positionMs * 100L) / durationMs
        val isWatched = ratio >= st.watchedThresholdPercent
        val shouldTriggerWatched = isWatched && smartDownloadTriggeredForEp != epNumber
        if (shouldTriggerWatched) {
            smartDownloadTriggeredForEp = epNumber
        }
        val availableEpisodeNumbers = st.episodes.map { it.number }
        val providerId = st.providerId
        val voiceover = st.voiceover ?: stream.voiceover
        val watchedThreshold = st.watchedThresholdPercent

        // Используем applicationScope + NonCancellable, чтобы выход из плеера (popBackStack)
        // никогда не обрывал запись последнего прогресса и авто-скробблинг трекеров.
        applicationScope.launch {
            withContext(NonCancellable) {
                catalogRepository.saveEpisodeProgress(
                    animeId = anime.id,
                    episodeNumber = epNumber,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    providerId = stream.providerId,
                    voiceover = stream.voiceover,
                    watchedThresholdPercent = watchedThreshold,
                )
                if (shouldTriggerWatched) {
                    val existing = libraryDao.getEntry(anime.id)
                    val nextWatched = maxOf(existing?.watchedEpisodesCount ?: 0, epNumber)
                    val totalEpisodes = anime.episodesTotal
                    val nextStatus = when {
                        totalEpisodes != null && nextWatched >= totalEpisodes -> WatchStatus.COMPLETED
                        existing == null || existing.status == WatchStatus.PLANNED -> WatchStatus.WATCHING
                        else -> existing.status
                    }
                    val score = existing?.score ?: 0
                    catalogRepository.updateLibraryEntryDetails(
                        anime = anime,
                        status = nextStatus,
                        score = score,
                        watchedEpisodes = nextWatched,
                        preferredProviderId = stream.providerId,
                        preferredVoiceover = stream.voiceover,
                    )
                    multiTrackerSyncCoordinator.enqueueRateUpsertAll(
                        animeId = anime.id,
                        shikimoriId = anime.shikimoriId,
                        malId = anime.malId,
                        anilistId = anime.anilistId,
                        status = nextStatus,
                        episodes = nextWatched,
                        score = score,
                    )
                    downloadRepository.onEpisodeWatched(
                        anime = anime,
                        watchedEpisodeNumber = epNumber,
                        availableEpisodeNumbers = availableEpisodeNumbers,
                        providerId = providerId,
                        voiceover = voiceover,
                    )
                }
            }
        }
    }

    private fun switchToEpisode(target: Episode) {
        val st = _uiState.value
        val anime = st.anime ?: return
        val preferredQuality = st.activeStream?.quality
        smartDownloadTriggeredForEp = null
        lastLoadArgs = LoadArgs(anime.id, target.number, st.providerId, st.voiceover)

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val epProgress = episodeProgressDao.getForEpisode(anime.id, target.number)
            val resumeMs = if (epProgress != null && !epProgress.isWatched) epProgress.positionMs else 0L
            val offlineStream = downloadRepository.findOfflineEpisodeStream(anime.id, target.number, st.voiceover)
            val onlineStreams = (
                catalogRepository.loadStreamsForEpisode(
                    anime = anime,
                    providerId = st.providerId,
                    episodeNumber = target.number,
                    voiceover = st.voiceover,
                    builtInStreamsCache = builtInStreamsByEpisode,
                ) as? AppResult.Success
                )?.data.orEmpty()

            val streams = buildList {
                if (offlineStream != null) add(offlineStream)
                addAll(onlineStreams)
            }
            val nextStream = streams.firstOrNull { it.quality == preferredQuality } ?: streams.firstOrNull()
            if (nextStream == null) {
                _uiState.update { it.copy(isLoading = false, error = "Нет потоков для серии #${target.number}") }
                return@launch
            }
            loadedKey = "${anime.id}:${target.number}:${st.providerId}:${st.voiceover.orEmpty()}"
            _uiState.update {
                it.copy(
                    isLoading = false,
                    currentEpisode = target,
                    availableStreams = streams,
                    activeStream = nextStream,
                    resumePositionMs = resumeMs,
                    skipTimes = EpisodeSkipTimes(),
                )
            }
            loadSkipTimes(target, anime.malId)
        }
    }

    private fun AnimeEntity.toFullAnime(): Anime = Anime(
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

    private fun loadSkipTimes(
        episode: Episode,
        malId: Long?,
        episodeLengthSec: Double = 0.0,
    ) {
        skipLoadJob?.cancel()
        skipLoadJob = viewModelScope.launch {
            val skipTimes = skipRepository.getSkipTimes(
                episode = episode,
                malId = malId,
                episodeLengthSec = episodeLengthSec,
            )
            _uiState.update { state ->
                if (state.currentEpisode?.number == episode.number) {
                    state.copy(skipTimes = skipTimes)
                } else {
                    state
                }
            }
        }
    }
}
