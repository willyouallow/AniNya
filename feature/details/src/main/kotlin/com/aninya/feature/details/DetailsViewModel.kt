package com.aninya.feature.details

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.Episode
import com.aninya.core.model.EpisodeProgress
import com.aninya.core.model.LibraryEntry
import com.aninya.core.model.VoiceoverOption
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class DetailsTab(val title: String) {
    EPISODES("Серии"),
    OVERVIEW("Обзор"),
    REVIEWS("Отзывы"),
}

data class DetailsUiState(
    val isLoading: Boolean = true,
    val error: String? = null,
    val anime: Anime? = null,
    val episodes: List<Episode> = emptyList(),
    val voiceovers: List<VoiceoverOption> = emptyList(),
    val selectedVoiceover: String = "AniLiberty",
    val progressByEpisode: Map<Int, EpisodeProgress> = emptyMap(),
    val libraryEntry: LibraryEntry? = null,
    val selectedTab: DetailsTab = DetailsTab.EPISODES,
    val dynamicPosterThemeEnabled: Boolean = true,
    val oledDarkMode: Boolean = true,
    val seedColorArgb: Int? = null,
) {
    val nextEpisodeToWatch: Int
        get() {
            if (episodes.isEmpty()) return 1
            val inProgress = progressByEpisode.values
                .filter { !it.isWatched && it.positionMs > 0L }
                .maxByOrNull { it.watchedAt }
            if (inProgress != null) return inProgress.episodeNumber
            val lastWatched = progressByEpisode.values
                .filter { it.isWatched }
                .maxOfOrNull { it.episodeNumber }
            return if (lastWatched != null) {
                episodes.firstOrNull { it.number > lastWatched }?.number ?: episodes.last().number
            } else {
                episodes.first().number
            }
        }
}

@HiltViewModel
class DetailsViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailsUiState())
    val uiState: StateFlow<DetailsUiState> = _uiState.asStateFlow()

    private var loadedAnimeId: String? = null
    private var observeJob: Job? = null

    fun load(animeId: String) {
        if (loadedAnimeId == animeId && _uiState.value.anime != null) return
        loadedAnimeId = animeId

        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            combine(
                catalogRepository.observeEpisodeProgress(animeId),
                catalogRepository.observeLibraryEntry(animeId),
                settingsRepository.userPreferences,
            ) { progress, libEntry, prefs ->
                Triple(progress, libEntry, prefs)
            }.collect { (progress, libEntry, prefs) ->
                _uiState.update {
                    it.copy(
                        progressByEpisode = progress,
                        libraryEntry = libEntry,
                        dynamicPosterThemeEnabled = prefs.dynamicPosterTheme,
                        oledDarkMode = prefs.oledDarkMode,
                    )
                }
            }
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            when (val res = catalogRepository.loadAnimeDetails(animeId)) {
                is AppResult.Success -> {
                    val bundle = res.data
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            anime = bundle.anime,
                            episodes = bundle.episodes,
                            voiceovers = bundle.voiceovers,
                            selectedVoiceover = bundle.voiceovers.firstOrNull()?.studioName ?: "AniLiberty",
                            seedColorArgb = bundle.anime.seedColorArgb ?: it.seedColorArgb,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, error = res.error.message) }
                }
            }
        }
    }

    fun selectTab(tab: DetailsTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectVoiceover(studio: String) {
        _uiState.update { it.copy(selectedVoiceover = studio) }
    }

    fun onPosterColorExtracted(colorArgb: Int) {
        val animeId = _uiState.value.anime?.id ?: return
        if (_uiState.value.seedColorArgb == colorArgb) return
        _uiState.update { it.copy(seedColorArgb = colorArgb) }
        viewModelScope.launch {
            catalogRepository.updateSeedColor(animeId, colorArgb)
        }
    }

    fun setWatchStatus(status: WatchStatus?) {
        val anime = _uiState.value.anime ?: return
        viewModelScope.launch {
            catalogRepository.setWatchStatus(anime, status)
        }
    }
}
