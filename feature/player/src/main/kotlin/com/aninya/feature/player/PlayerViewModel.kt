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

    private var streamsByEpisode: Map<Int, List<VideoStream>> = emptyMap()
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

    fun load(animeId: String, episodeNumber: Int) {
        val key = "$animeId:$episodeNumber"
        if (loadedKey == key && _uiState.value.activeStream != null) return
        loadedKey = key

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val prefs = settingsRepository.userPreferences.first()
            val savedProgress = catalogRepository.observeEpisodeProgress(animeId).first()

            when (val res = catalogRepository.loadAnimeDetails(animeId)) {
                is AppResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, error = res.error.message) }
                }
                is AppResult.Success -> {
                    val bundle = res.data
                    streamsByEpisode = bundle.streamsByEpisode
                    val targetEpisode = bundle.episodes.firstOrNull { it.number == episodeNumber }
                        ?: bundle.episodes.firstOrNull()
                    if (targetEpisode == null) {
                        _uiState.update { it.copy(isLoading = false, error = "Серия #$episodeNumber не найдена") }
                        return@launch
                    }
                    val streams = streamsByEpisode[targetEpisode.number].orEmpty()
                    val selected = streams.firstOrNull()
                    if (selected == null) {
                        _uiState.update { it.copy(isLoading = false, error = "Нет доступных HLS-потоков для серии #${targetEpisode.number}") }
                        return@launch
                    }
                    val epProgress = savedProgress[targetEpisode.number]
                    val startMs = if (epProgress != null && !epProgress.isWatched) epProgress.positionMs else 0L

                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            anime = bundle.anime,
                            episodes = bundle.episodes,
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
                    loadSkipTimes(targetEpisode, bundle.anime.malId)
                }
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
        val streams = streamsByEpisode[target.number].orEmpty()
        val preferredQuality = st.activeStream?.quality
        val nextStream = streams.firstOrNull { it.quality == preferredQuality } ?: streams.firstOrNull() ?: return

        loadedKey = "${st.anime?.id}:${target.number}"
        _uiState.update {
            it.copy(
                currentEpisode = target,
                availableStreams = streams,
                activeStream = nextStream,
                resumePositionMs = 0L,
                skipTimes = EpisodeSkipTimes(),
            )
        }
        loadSkipTimes(target, st.anime?.malId)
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
