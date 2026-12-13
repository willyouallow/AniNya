package com.aninya.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.Episode
import com.aninya.core.model.VideoStream
import com.aninya.data.catalog.CatalogRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
) {
    val hasNextEpisode: Boolean
        get() {
            val cur = currentEpisode ?: return false
            return episodes.any { it.number > cur.number }
        }
}

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PlayerScreenUiState())
    val uiState: StateFlow<PlayerScreenUiState> = _uiState.asStateFlow()

    private var streamsByEpisode: Map<Int, List<VideoStream>> = emptyMap()
    private var loadedKey: String? = null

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
                        )
                    }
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
        val streams = streamsByEpisode[next.number].orEmpty()
        val preferredQuality = st.activeStream?.quality
        val nextStream = streams.firstOrNull { it.quality == preferredQuality } ?: streams.firstOrNull() ?: return

        loadedKey = "${st.anime?.id}:${next.number}"
        _uiState.update {
            it.copy(
                currentEpisode = next,
                availableStreams = streams,
                activeStream = nextStream,
                resumePositionMs = 0L,
            )
        }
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
}
