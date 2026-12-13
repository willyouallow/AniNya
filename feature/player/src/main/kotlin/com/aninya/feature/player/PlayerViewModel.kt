package com.aninya.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.Episode
import com.aninya.core.model.VideoStream
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.skip.EpisodeSkipTimes
import com.aninya.data.skip.SkipRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
) : ViewModel() {

    private val _uiState = MutableStateFlow(PlayerScreenUiState())
    val uiState: StateFlow<PlayerScreenUiState> = _uiState.asStateFlow()

    private var builtInStreamsByEpisode: Map<Int, List<VideoStream>> = emptyMap()
    private var loadedKey: String? = null
    private var skipLoadJob: Job? = null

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

    fun load(
        animeId: String,
        episodeNumber: Int,
        providerId: String = "aniliberty",
        voiceover: String? = null,
    ) {
        val normalizedProvider = providerId.ifBlank { "aniliberty" }
        val key = "$animeId:$episodeNumber:$normalizedProvider:${voiceover.orEmpty()}"
        if (loadedKey == key && _uiState.value.activeStream != null) return
        loadedKey = key

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val prefs = settingsRepository.userPreferences.first()
            val savedProgress = catalogRepository.observeEpisodeProgress(animeId).first()

            val detailsRes = catalogRepository.loadAnimeDetails(animeId)
            if (detailsRes is AppResult.Error) {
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
                        _uiState.update { it.copy(isLoading = false, error = srcRes.error.message) }
                        return@launch
                    }
                    is AppResult.Success -> {
                        sourceEpisodes = srcRes.data.episodes
                    }
                }
            }

            val targetEpisode = sourceEpisodes.firstOrNull { it.number == episodeNumber }
                ?: sourceEpisodes.firstOrNull()
            if (targetEpisode == null) {
                _uiState.update { it.copy(isLoading = false, error = "Серия #$episodeNumber не найдена") }
                return@launch
            }

            val streamsRes = catalogRepository.loadStreamsForEpisode(
                anime = bundle.anime,
                providerId = normalizedProvider,
                episodeNumber = targetEpisode.number,
                voiceover = voiceover,
                builtInStreamsCache = builtInStreamsByEpisode,
            )
            if (streamsRes is AppResult.Error) {
                _uiState.update { it.copy(isLoading = false, error = streamsRes.error.message) }
                return@launch
            }
            val streams = (streamsRes as AppResult.Success).data
            val selected = streams.firstOrNull()
            if (selected == null) {
                _uiState.update { it.copy(isLoading = false, error = "Нет доступных потоков для серии #${targetEpisode.number}") }
                return@launch
            }

            val epProgress = savedProgress[targetEpisode.number]
            val startMs = if (epProgress != null && !epProgress.isWatched) epProgress.positionMs else 0L

            // Подхватываем таймкоды OP/ED из AniLiberty даже если смотрим через стороннее расширение!
            val skipEpisode = bundle.episodes.firstOrNull { it.number == targetEpisode.number } ?: targetEpisode

            _uiState.update {
                it.copy(
                    isLoading = false,
                    anime = bundle.anime,
                    providerId = normalizedProvider,
                    voiceover = voiceover ?: selected.voiceover,
                    episodes = sourceEpisodes,
                    currentEpisode = targetEpisode,
                    availableStreams = streams,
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
        val animeId = st.anime?.id ?: return
        val epNumber = st.currentEpisode?.number ?: return
        val stream = st.activeStream ?: return
        if (durationMs <= 0L) return

        viewModelScope.launch {
            catalogRepository.saveEpisodeProgress(
                animeId = animeId,
                episodeNumber = epNumber,
                positionMs = positionMs,
                durationMs = durationMs,
                providerId = stream.providerId,
                voiceover = stream.voiceover,
                watchedThresholdPercent = st.watchedThresholdPercent,
            )
        }
    }

    private fun switchToEpisode(target: Episode) {
        val st = _uiState.value
        val anime = st.anime ?: return
        val preferredQuality = st.activeStream?.quality

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            when (
                val streamsRes = catalogRepository.loadStreamsForEpisode(
                    anime = anime,
                    providerId = st.providerId,
                    episodeNumber = target.number,
                    voiceover = st.voiceover,
                    builtInStreamsCache = builtInStreamsByEpisode,
                )
            ) {
                is AppResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, error = streamsRes.error.message) }
                }
                is AppResult.Success -> {
                    val streams = streamsRes.data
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
                            resumePositionMs = 0L,
                            skipTimes = EpisodeSkipTimes(),
                        )
                    }
                    loadSkipTimes(target, anime.malId)
                }
            }
        }
    }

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
