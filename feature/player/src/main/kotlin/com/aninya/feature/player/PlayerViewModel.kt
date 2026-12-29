package com.aninya.feature.player

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.episodeOrder
import com.aninya.core.model.episodeLabel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.common.ApplicationScope
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.DownloadDao
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.Episode
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.VideoStream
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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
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
    val seekStepSeconds: Int = 10,
    val controlsTimeoutSeconds: Int = 4,
    val autoplayNextEpisode: Boolean = false,
) {
    internal fun roomTarget(event: com.aninya.core.player.SyncPlayEvent): Episode? {
        val title = anime ?: return null
        val matches = when (val id = event.animeId) {
            null -> false
            title.id -> true
            else -> id == title.shikimoriId?.let { "shiki:$it" } ||
                id == title.anilibertyId?.let { "libria:$it" } ||
                id == title.malId?.let { "mal:$it" } ||
                id == title.anilistId?.let { "anilist:$it" }
        }
        return if (matches) episodes.firstOrNull { it.number == event.episodeNumber } else null
    }

    internal fun adjacent(number: Int, forward: Boolean): Episode? = if (forward) {
        episodes.filter { it.number.episodeOrder() > number.episodeOrder() }.minByOrNull { it.number.episodeOrder() }
    } else {
        episodes.filter { it.number.episodeOrder() < number.episodeOrder() }.maxByOrNull { it.number.episodeOrder() }
    }

    val hasNextEpisode: Boolean
        get() {
            val cur = currentEpisode ?: return false
            return episodes.any { it.number.episodeOrder() > cur.number.episodeOrder() }
        }

    val hasPreviousEpisode: Boolean
        get() {
            val cur = currentEpisode ?: return false
            return episodes.any { it.number.episodeOrder() < cur.number.episodeOrder() }
        }
}

internal fun List<Int>.nextAfter(number: Int): Int? =
    asSequence().filter { it.episodeOrder() > number.episodeOrder() }.minByOrNull { it.episodeOrder() }

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val settingsRepository: SettingsRepository,
    private val skipRepository: SkipRepository,
    private val downloadRepository: DownloadRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
    private val animeDao: AnimeDao,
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
    private var loadedKey: LoadArgs? = null
    private var playbackJob: Job? = null
    private var saveJob: Deferred<Boolean>? = null
    internal val playbackFiles = PlaybackFiles { file, saved ->
        applicationScope.launch {
            if (saved.await()) downloadRepository.deleteWatchedFile(file.animeId, file.episode, file.stream)
        }
    }
    private var lastLoadArgs: LoadArgs? = null
    private var skipLoadJob: Job? = null
    private var smartDownloadTriggeredForEp: Int? = null
    private var canStartRepeat = false

    private data class LoadArgs(
        val animeId: String,
        val episodeNumber: Int,
        val providerId: String,
        val voiceover: String?,
        val offlineQuality: String? = null,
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
                        seekStepSeconds = prefs.seekStepSeconds.coerceIn(5, 60),
                        controlsTimeoutSeconds = prefs.controlsTimeoutSeconds.coerceIn(2, 20),
                        autoplayNextEpisode = prefs.autoplayNextEpisode,
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    fun retryLoad() {
        val args = lastLoadArgs ?: return
        loadedKey = null
        load(args.animeId, args.episodeNumber, args.providerId, args.voiceover, args.offlineQuality)
    }

    fun load(
        animeId: String,
        episodeNumber: Int,
        providerId: String = "aniliberty",
        voiceover: String? = null,
        offlineQuality: String? = null,
    ) {
        val args = LoadArgs(animeId, episodeNumber, providerId.ifBlank { "aniliberty" }, voiceover, offlineQuality)
        if (loadedKey == args && _uiState.value.activeStream != null) return
        resolvePlayback(args)
    }

    private fun resolvePlayback(args: LoadArgs, previous: PlayerScreenUiState? = null) {
        playbackJob?.cancel()
        skipLoadJob?.cancel()
        lastLoadArgs = args
        playbackJob = viewModelScope.launch {
            val (animeId, number, provider, voice, quality) = args
            _uiState.update { it.copy(isLoading = true, error = null) }
            saveJob?.join()
            val saved = episodeProgressDao.getForEpisode(animeId, number)
            val resume = saved?.takeUnless { it.isWatched && !it.rewatching }?.positionMs ?: 0L
            val offline = downloadRepository.findOfflineEpisodeStream(animeId, number, provider, voice, quality)
            ensureActive()

            fun fail(message: String) {
                ensureActive()
                if (offline == null) _uiState.update { it.copy(isLoading = false, error = message) }
            }

            fun publish(
                anime: Anime, episodes: List<Episode>, episode: Episode,
                selected: VideoStream, streams: List<VideoStream>,
            ) {
                ensureActive()
                smartDownloadTriggeredForEp = null
                canStartRepeat = saved?.isWatched == true
                loadedKey = args
                _uiState.update {
                    it.copy(
                        isLoading = false, error = null, anime = anime, providerId = selected.providerId,
                        voiceover = voice ?: selected.voiceover, episodes = episodes,
                        currentEpisode = episode, availableStreams = streams, activeStream = selected,
                        resumePositionMs = resume, skipTimes = EpisodeSkipTimes(),
                    )
                }
            }

            // Render a playable local file before any metadata or stream requests.
            if (offline != null) {
                val anime = previous?.anime ?: animeDao.getById(animeId)?.toFullAnime()
                    ?: Anime(id = animeId, titleRu = animeId)
                val episodes = previous?.episodes ?: downloadDao.observeForAnime(animeId).first()
                    .filter { it.status == DownloadStatus.COMPLETED && it.providerId == provider &&
                        it.voiceover.equals(offline.voiceover, ignoreCase = true) }
                    .map { it.episodeNumber }.distinct().sortedBy { it.episodeOrder() }
                    .map { Episode(animeId, it, title = appText(TextRes.string.aninya_episode_offline, it.episodeLabel())) }
                val ep = episodes.firstOrNull { it.number == number } ?: Episode(animeId, number)
                publish(anime, episodes, ep, offline, listOf(offline))
                loadSkipTimes(ep, anime.malId)
            } else if (quality != null) {
                fail(appText(TextRes.string.aninya_downloaded_file_unavailable_download_this_episode_again))
                return@launch
            }

            val anime: Anime
            val episodes: List<Episode>
            if (previous?.anime != null) {
                anime = previous.anime
                episodes = previous.episodes
            } else {
                val details = catalogRepository.loadAnimeDetails(animeId)
                ensureActive()
                if (details is AppResult.Error) {
                    fail(details.error.message)
                    return@launch
                }
                val bundle = (details as AppResult.Success).data
                anime = bundle.anime
                builtInStreamsByEpisode = bundle.streamsByEpisode
                episodes = if (provider == "aniliberty") bundle.episodes else {
                    when (val source = catalogRepository.loadProviderSource(anime, provider, voice)) {
                        is AppResult.Error -> {
                            fail(source.error.message)
                            return@launch
                        }
                        is AppResult.Success -> EpisodeMetadataEnricher.enrich(
                            source.data.episodes, bundle.episodes.associateBy { it.number },
                        )
                    }
                }
            }
            ensureActive()
            val target = episodes.firstOrNull { it.number == number }
            if (target == null) {
                fail(appText(TextRes.string.aninya_episode_not_found_at_the_selected_source, number.episodeLabel()))
                return@launch
            }
            if (offline != null) {
                _uiState.update { it.copy(anime = anime, episodes = episodes, currentEpisode = target) }
                loadSkipTimes(target, anime.malId)
            }
            val result = catalogRepository.loadStreamsForEpisode(anime, provider, number, voice, builtInStreamsByEpisode)
            ensureActive()
            val online = (result as? AppResult.Success)?.data.orEmpty()
            if (offline != null) {
                _uiState.update { it.copy(availableStreams = listOf(offline) + online) }
            } else {
                val selected = online.firstOrNull { it.quality == previous?.activeStream?.quality } ?: online.firstOrNull()
                if (selected == null) {
                    fail((result as? AppResult.Error)?.error?.message ?: appText(TextRes.string.aninya_no_streams_available_for_episode, number.episodeLabel()))
                    return@launch
                }
                publish(anime, episodes, target, selected, online)
                loadSkipTimes(target, anime.malId)
            }
        }
    }

    override fun onCleared() {
        playbackFiles.clear()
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
        val next = st.adjacent(cur.number, forward = true) ?: return
        switchToEpisode(next)
    }

    fun playPreviousEpisode() {
        val st = _uiState.value
        val cur = st.currentEpisode ?: return
        val prev = st.adjacent(cur.number, forward = false) ?: return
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
        val file = PlaybackFile(anime.id, epNumber, stream)
        if (durationMs <= 0L || !playbackFiles.isPlaying(file)) return

        val ratio = (positionMs * 100L) / durationMs
        val isWatched = ratio >= st.watchedThresholdPercent
        val repeatAllowed = canStartRepeat
        if (isWatched) canStartRepeat = false
        val shouldTriggerWatched = isWatched && epNumber > 0 && smartDownloadTriggeredForEp != epNumber
        if (shouldTriggerWatched) {
            smartDownloadTriggeredForEp = epNumber
        }
        val availableEpisodeNumbers = st.episodes.map { it.number }
        val providerId = st.providerId
        val voiceover = st.voiceover ?: stream.voiceover
        val watchedThreshold = st.watchedThresholdPercent

        // Используем applicationScope + NonCancellable, чтобы выход из плеера (popBackStack)
        // никогда не обрывал запись последнего прогресса и авто-скробблинг трекеров.
        val priorSave = saveJob
        val saving = applicationScope.async {
            priorSave?.join()
            try {
                withContext(NonCancellable) {
                    multiTrackerSyncCoordinator.recordPlayback(
                        anime, epNumber, positionMs, durationMs, stream.providerId, stream.voiceover,
                        watchedThreshold, availableEpisodeNumbers.nextAfter(epNumber), shouldTriggerWatched, repeatAllowed,
                    )
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Exception) {
                viewModelScope.launch {
                    if (_uiState.value.activeStream == stream) {
                        smartDownloadTriggeredForEp = null
                        _uiState.update { it.copy(error = appText(TextRes.string.save_progress_failed)) }
                    }
                }
                return@async false
            }
            if (shouldTriggerWatched) {
                applicationScope.launch {
                    downloadRepository.onEpisodeWatched(
                        anime = anime,
                        watchedEpisodeNumber = epNumber,
                        availableEpisodeNumbers = availableEpisodeNumbers,
                        providerId = providerId,
                        voiceover = voiceover,
                    )
                }
            }
            true
        }
        saveJob = saving
        playbackFiles.saving(file, isWatched, saving)
    }

    private fun switchToEpisode(target: Episode) {
        val st = _uiState.value
        val anime = st.anime ?: return
        resolvePlayback(LoadArgs(anime.id, target.number, st.providerId, st.voiceover), previous = st)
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
                if (state.anime?.id == episode.animeId && state.currentEpisode?.number == episode.number) {
                    state.copy(skipTimes = skipTimes)
                } else {
                    state
                }
            }
        }
    }
}
