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
import com.aninya.core.model.AnimePlayerOverride
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.Episode
import com.aninya.core.model.HwDecMode
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.SubAssOverrideMode
import com.aninya.core.model.VideoStream
import com.aninya.core.model.VoiceoverOption
import com.aninya.core.model.WatchStatus
import com.aninya.core.network.DynamicProxySelector
import com.aninya.core.player.PlayerChapter
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.catalog.EpisodeMetadataEnricher
import com.aninya.data.download.DownloadRepository
import com.aninya.data.skip.ChapterMarker
import com.aninya.data.skip.EpisodeSkipTimes
import com.aninya.data.skip.SkipRepository
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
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
    val availableVoiceovers: List<VoiceoverOption> = emptyList(),
    val isSwitchingVoiceover: Boolean = false,
    val episodes: List<Episode> = emptyList(),
    val currentEpisode: Episode? = null,
    val availableStreams: List<VideoStream> = emptyList(),
    val activeStream: VideoStream? = null,
    val resumePositionMs: Long = 0L,
    val watchedThresholdPercent: Int = 85,
    val skipTimes: EpisodeSkipTimes = EpisodeSkipTimes(),
    val preferredAnime4kPreset: Anime4kPreset = Anime4kPreset.OFF,
    val hwDecMode: HwDecMode = HwDecMode.AUTO,
    val autoSkipOpening: Boolean = false,
    val autoSkipEnding: Boolean = false,
    val autoNextEpisode: Boolean = true,
    val autoNextCountdownSec: Int = 5,
    val doubleTapSeekSec: Int = 10,
    val holdPlaybackSpeed: Float = 2.0f,
    val debandEnabled: Boolean = false,
    val audioBoostPercent: Int = 100,
    val nightAudioMode: Boolean = false,
    val subFontScale: Float = 1.0f,
    val subPosPercent: Int = 100,
    val subAssOverride: SubAssOverrideMode = SubAssOverrideMode.OFF,
    val subBackgroundBox: Boolean = false,
    val backgroundAudioEnabled: Boolean = false,
    val incognitoMode: Boolean = false,
    val activeAnimeOverride: AnimePlayerOverride? = null,
    val isLocalVideo: Boolean = false,
    val localVideoTitle: String? = null,
) {
    val hasNextEpisode: Boolean
        get() {
            if (isLocalVideo) return false
            val cur = currentEpisode ?: return false
            return episodes.any { it.number > cur.number }
        }

    val hasPreviousEpisode: Boolean
        get() {
            if (isLocalVideo) return false
            val cur = currentEpisode ?: return false
            return episodes.any { it.number < cur.number }
        }

    val hasAnimeOverride: Boolean
        get() = activeAnimeOverride != null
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
    private var loadJob: Job? = null
    private var skipLoadJob: Job? = null
    private var voiceoversLoadJob: Job? = null
    private var smartDownloadTriggeredForEp: Int? = null
    private val pendingDeleteLock = Any()
    private val pendingWatchedDeletes = mutableSetOf<WatchedDownloadKey>()

    private data class LoadArgs(
        val animeId: String,
        val episodeNumber: Int,
        val providerId: String,
        val voiceover: String?,
        val initialPositionMs: Long,
    )

    private data class WatchedDownloadKey(
        val animeId: String,
        val episodeNumber: Int,
        val voiceover: String?,
    )

    init {
        settingsRepository.userPreferences
            .onEach { prefs ->
                _uiState.update { state ->
                    val currentAnimeId = state.anime?.id ?: lastLoadArgs?.animeId
                    state.copy(
                        watchedThresholdPercent = prefs.markWatchedThresholdPercent,
                        preferredAnime4kPreset = prefs.anime4kPreset,
                        hwDecMode = prefs.hwDecMode,
                        autoSkipOpening = prefs.autoSkipOpening,
                        autoSkipEnding = prefs.autoSkipEnding,
                        autoNextEpisode = prefs.autoNextEpisode,
                        autoNextCountdownSec = prefs.autoNextCountdownSec,
                        doubleTapSeekSec = prefs.doubleTapSeekSec,
                        holdPlaybackSpeed = prefs.holdPlaybackSpeed,
                        debandEnabled = prefs.debandEnabled,
                        audioBoostPercent = prefs.audioBoostPercent,
                        nightAudioMode = prefs.nightAudioMode,
                        subFontScale = prefs.subFontScale,
                        subPosPercent = prefs.subPosPercent,
                        subAssOverride = prefs.subAssOverride,
                        subBackgroundBox = prefs.subBackgroundBox,
                        backgroundAudioEnabled = prefs.backgroundAudioEnabled,
                        incognitoMode = prefs.incognitoMode,
                        activeAnimeOverride = if (!state.isLocalVideo && currentAnimeId != null) {
                            prefs.perAnimeOverrides[currentAnimeId]
                        } else {
                            null
                        },
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    fun retryLoad(currentPositionMs: Long = 0L) {
        val args = lastLoadArgs ?: return
        loadedKey = null
        val preservedPos = maxOf(currentPositionMs, _uiState.value.resumePositionMs)
        load(
            animeId = args.animeId,
            episodeNumber = args.episodeNumber,
            providerId = args.providerId,
            voiceover = args.voiceover,
            initialPositionMs = preservedPos,
        )
    }

    fun loadLocalVideo(
        resolvedUrl: String,
        title: String?,
        initialPositionMs: Long = 0L,
        headers: Map<String, String> = emptyMap(),
    ) {
        loadJob?.cancel()
        skipLoadJob?.cancel()
        voiceoversLoadJob?.cancel()
        loadedKey = "local:$resolvedUrl"
        smartDownloadTriggeredForEp = null
        val isNetworkDirect = resolvedUrl.startsWith("http://", ignoreCase = true) ||
            resolvedUrl.startsWith("https://", ignoreCase = true)
        val displayTitle = title?.takeIf { it.isNotBlank() } ?: if (isNetworkDirect) "TorrServe" else "Локальное видео"
        val stream = VideoStream(
            url = resolvedUrl,
            quality = if (isNetworkDirect) "TorrServe" else "Локальный",
            providerId = if (isNetworkDirect) "torrserve" else "local",
            voiceover = if (isNetworkDirect) "TorrServe" else "Локальный файл",
            headers = headers,
        )
        _uiState.update {
            it.copy(
                isLoading = false,
                error = null,
                anime = null,
                providerId = stream.providerId,
                voiceover = stream.voiceover,
                availableVoiceovers = emptyList(),
                episodes = emptyList(),
                currentEpisode = null,
                availableStreams = listOf(stream),
                activeStream = stream,
                resumePositionMs = initialPositionMs.coerceAtLeast(0L),
                skipTimes = EpisodeSkipTimes(),
                activeAnimeOverride = null,
                isLocalVideo = true,
                localVideoTitle = displayTitle,
            )
        }
    }

    fun load(
        animeId: String,
        episodeNumber: Int,
        providerId: String = "aniliberty",
        voiceover: String? = null,
        initialPositionMs: Long = 0L,
    ) {
        val normalizedProvider = providerId.ifBlank { "aniliberty" }
        lastLoadArgs = LoadArgs(animeId, episodeNumber, normalizedProvider, voiceover, initialPositionMs)
        val key = "$animeId:$episodeNumber:$normalizedProvider:${voiceover.orEmpty()}"
        if (loadedKey == key && _uiState.value.activeStream != null) return
        loadedKey = key
        smartDownloadTriggeredForEp = null

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    error = null,
                    isLocalVideo = false,
                    localVideoTitle = null,
                )
            }
            val prefs = settingsRepository.userPreferences.first()
            val savedProgress = catalogRepository.observeEpisodeProgress(animeId).first()
            val epProgress = savedProgress[episodeNumber]
            val dbStartMs = if (epProgress != null && !epProgress.isWatched) epProgress.positionMs else 0L
            val startMs = if (initialPositionMs > 0L) initialPositionMs else dbStartMs
            val animeOverride = prefs.perAnimeOverrides[animeId]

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
                        debandEnabled = prefs.debandEnabled,
                        audioBoostPercent = prefs.audioBoostPercent,
                        nightAudioMode = prefs.nightAudioMode,
                        subFontScale = prefs.subFontScale,
                        backgroundAudioEnabled = prefs.backgroundAudioEnabled,
                        incognitoMode = prefs.incognitoMode,
                        activeAnimeOverride = animeOverride,
                        skipTimes = EpisodeSkipTimes(),
                        isLocalVideo = false,
                    )
                }
            }

            if (detailsRes is AppResult.Error) {
                if (offlineStream != null) {
                    applyOfflineFallback(fallbackAnime = null)
                    return@launch
                }
                _uiState.update { it.copy(isLoading = false, error = detailsRes.error.message, resumePositionMs = startMs) }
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
                            _uiState.update { it.copy(isLoading = false, error = srcRes.error.message, resumePositionMs = startMs) }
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
                if (offlineStream != null) {
                    applyOfflineFallback(fallbackAnime = bundle.anime)
                    return@launch
                }
                _uiState.update { it.copy(isLoading = false, error = "Серия #$episodeNumber не найдена", resumePositionMs = startMs) }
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
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = "Нет доступных потоков для серии #${targetEpisode.number}",
                        resumePositionMs = startMs,
                    )
                }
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
                    debandEnabled = prefs.debandEnabled,
                    audioBoostPercent = prefs.audioBoostPercent,
                    nightAudioMode = prefs.nightAudioMode,
                    subFontScale = prefs.subFontScale,
                    backgroundAudioEnabled = prefs.backgroundAudioEnabled,
                    incognitoMode = prefs.incognitoMode,
                    activeAnimeOverride = prefs.perAnimeOverrides[bundle.anime.id],
                    skipTimes = EpisodeSkipTimes(),
                    isLocalVideo = false,
                )
            }
            loadSkipTimes(skipEpisode, bundle.anime.malId)
            loadAvailableVoiceovers(bundle.anime, bundle.voiceovers)
        }
    }

    private fun loadAvailableVoiceovers(anime: Anime, builtInVoiceovers: List<VoiceoverOption>) {
        if (anime.id.startsWith("local_folder:")) {
            _uiState.update { it.copy(availableVoiceovers = builtInVoiceovers) }
            return
        }
        voiceoversLoadJob?.cancel()
        voiceoversLoadJob = viewModelScope.launch {
            val collected = mutableListOf<VoiceoverOption>()
            collected.addAll(builtInVoiceovers)
            val providers = runCatching { catalogRepository.observeAvailableProviders().first() }.getOrDefault(emptyList())
                .filterNot { it.isBuiltIn }
            if (providers.isNotEmpty()) {
                val extra = supervisorScope {
                    providers.map { prov ->
                        async {
                            runCatching {
                                (catalogRepository.loadProviderSource(anime, prov.id, null) as? AppResult.Success)
                                    ?.data
                                    ?.voiceovers
                                    .orEmpty()
                            }.getOrDefault(emptyList())
                        }
                    }.awaitAll().flatten()
                }
                collected.addAll(extra)
            }
            val unique = collected.distinctBy { "${it.providerId}:${it.studioName.lowercase()}" }
            _uiState.update { it.copy(availableVoiceovers = unique) }
        }
    }

    fun switchVoiceover(option: VoiceoverOption, currentPosMs: Long) {
        val st = _uiState.value
        val anime = st.anime ?: return
        val curEp = st.currentEpisode ?: return
        if (st.isLocalVideo || st.isSwitchingVoiceover) return
        if (option.providerId == st.providerId && option.studioName.equals(st.voiceover, ignoreCase = true)) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSwitchingVoiceover = true) }
            try {
                loadedKey = null
                load(
                    animeId = anime.id,
                    episodeNumber = curEp.number,
                    providerId = option.providerId,
                    voiceover = option.studioName,
                    initialPositionMs = currentPosMs.coerceAtLeast(0L),
                )
            } finally {
                _uiState.update { it.copy(isSwitchingVoiceover = false) }
            }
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
        if (st.isLocalVideo) return
        val cur = st.currentEpisode ?: return
        val next = st.episodes.firstOrNull { it.number > cur.number } ?: return
        switchToEpisode(next)
    }

    fun playPreviousEpisode() {
        val st = _uiState.value
        if (st.isLocalVideo) return
        val cur = st.currentEpisode ?: return
        val prev = st.episodes.lastOrNull { it.number < cur.number } ?: return
        switchToEpisode(prev)
    }

    fun playEpisode(episode: Episode) {
        if (_uiState.value.isLocalVideo) return
        if (_uiState.value.currentEpisode?.number == episode.number) return
        switchToEpisode(episode)
    }

    fun selectAnime4kPreset(preset: Anime4kPreset) {
        viewModelScope.launch {
            settingsRepository.setAnime4kPreset(preset)
        }
    }

    fun setHwDecMode(mode: HwDecMode) {
        viewModelScope.launch {
            settingsRepository.setHwDecMode(mode)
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

    fun setAutoNextEpisode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoNextEpisode(enabled)
        }
    }

    fun setDebandEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDebandEnabled(enabled)
        }
    }

    fun setAudioBoostPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setAudioBoostPercent(percent)
        }
    }

    fun setNightAudioMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setNightAudioMode(enabled)
        }
    }

    fun setSubFontScale(scale: Float) {
        viewModelScope.launch {
            settingsRepository.setSubFontScale(scale)
        }
    }

    fun setSubPosPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setSubPosPercent(percent)
        }
    }

    fun setSubAssOverride(mode: SubAssOverrideMode) {
        viewModelScope.launch {
            settingsRepository.setSubAssOverride(mode)
        }
    }

    fun setSubBackgroundBox(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSubBackgroundBox(enabled)
        }
    }

    fun setBackgroundAudioEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setBackgroundAudioEnabled(enabled)
        }
    }

    fun saveAnimeOverride(override: AnimePlayerOverride) {
        val animeId = _uiState.value.anime?.id ?: return
        if (_uiState.value.isLocalVideo) return
        viewModelScope.launch {
            settingsRepository.setAnimePlayerOverride(animeId, override)
        }
    }

    fun clearAnimeOverride() {
        val animeId = _uiState.value.anime?.id ?: return
        if (_uiState.value.isLocalVideo) return
        viewModelScope.launch {
            settingsRepository.clearAnimePlayerOverride(animeId)
        }
    }

    fun refreshSkipTimesWithDuration(durationMs: Long) {
        val st = _uiState.value
        if (st.isLocalVideo) return
        val ep = st.currentEpisode ?: return
        val malId = st.anime?.malId ?: return
        if (durationMs <= 0L || (st.skipTimes.opening != null && st.skipTimes.ending != null)) return
        loadSkipTimes(ep, malId, episodeLengthSec = durationMs / 1000.0)
    }

    fun applyChapterSkipFallback(chapters: List<PlayerChapter>, durationMs: Long) {
        val st = _uiState.value
        if (chapters.isEmpty() || st.skipTimes.segments.isNotEmpty()) return
        val markers = chapters.map { ChapterMarker(title = it.title, startSec = it.startSec) }
        val fallbackSegments = skipRepository.chaptersToSkipSegments(markers, durationMs / 1000.0)
        if (fallbackSegments.isEmpty()) return
        _uiState.update { current ->
            if (current.skipTimes.segments.isEmpty()) {
                current.copy(skipTimes = EpisodeSkipTimes(fallbackSegments))
            } else {
                current
            }
        }
    }

    fun saveProgress(positionMs: Long, durationMs: Long) {
        val st = _uiState.value
        // В режиме Инкогнито или при воспроизведении локального файла не пишем прогресс, библиотеку и трекеры!
        if (st.isLocalVideo || st.incognitoMode) return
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

        if (shouldTriggerWatched) {
            synchronized(pendingDeleteLock) {
                pendingWatchedDeletes += WatchedDownloadKey(anime.id, epNumber, voiceover)
            }
        }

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
                    // Отложенное удаление (C3): deleteWatchedNow = false — файл удалится только при смене серии или выходе.
                    downloadRepository.onEpisodeWatched(
                        anime = anime,
                        watchedEpisodeNumber = epNumber,
                        availableEpisodeNumbers = availableEpisodeNumbers,
                        providerId = providerId,
                        voiceover = voiceover,
                        deleteWatchedNow = false,
                    )
                }
            }
        }
    }

    /**
     * Выполняет отложенное авто-удаление скачанных просмотренных серий (при переключении серии или выходе из плеера).
     */
    fun flushPendingWatchedDownloadDeletes(excludeEpisodeNumber: Int? = null) {
        val toDelete = synchronized(pendingDeleteLock) {
            val matched = pendingWatchedDeletes.filter { excludeEpisodeNumber == null || it.episodeNumber != excludeEpisodeNumber }
            pendingWatchedDeletes.removeAll(matched.toSet())
            matched
        }
        if (toDelete.isEmpty()) return
        applicationScope.launch {
            withContext(NonCancellable) {
                for (item in toDelete) {
                    downloadRepository.deleteWatchedDownloadIfEnabled(
                        animeId = item.animeId,
                        episodeNumber = item.episodeNumber,
                        voiceover = item.voiceover,
                    )
                }
            }
        }
    }

    override fun onCleared() {
        flushPendingWatchedDownloadDeletes()
        super.onCleared()
    }

    private fun switchToEpisode(target: Episode) {
        val st = _uiState.value
        val anime = st.anime ?: return
        val preferredQuality = st.activeStream?.quality
        smartDownloadTriggeredForEp = null
        lastLoadArgs = LoadArgs(anime.id, target.number, st.providerId, st.voiceover, 0L)

        // Удаляем завершённые офлайн-загрузки предыдущей просмотренной серии при переключении.
        flushPendingWatchedDownloadDeletes(excludeEpisodeNumber = target.number)

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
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
                _uiState.update { it.copy(isLoading = false, error = "Нет потоков для серии #${target.number}", resumePositionMs = resumeMs) }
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
                    if (skipTimes.segments.isNotEmpty() || state.skipTimes.segments.isEmpty()) {
                        state.copy(skipTimes = skipTimes)
                    } else {
                        state
                    }
                } else {
                    state
                }
            }
        }
    }
}
