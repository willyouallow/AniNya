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
import com.aninya.data.catalog.ProviderSummary
import com.aninya.provider.api.ProviderSearchHit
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
    val isSwitchingSource: Boolean = false,
    val error: String? = null,
    val sourceError: String? = null,
    val anime: Anime? = null,
    val availableProviders: List<ProviderSummary> = emptyList(),
    val selectedProviderId: String = "aniliberty",
    val matchedRemoteTitle: String? = null,
    val isManualMapping: Boolean = false,
    val episodes: List<Episode> = emptyList(),
    val voiceovers: List<VoiceoverOption> = emptyList(),
    val selectedVoiceover: String = "AniLiberty",
    val progressByEpisode: Map<Int, EpisodeProgress> = emptyMap(),
    val libraryEntry: LibraryEntry? = null,
    val selectedTab: DetailsTab = DetailsTab.EPISODES,
    val dynamicPosterThemeEnabled: Boolean = true,
    val oledDarkMode: Boolean = true,
    val seedColorArgb: Int? = null,
    // Состояние диалога «Привязать вручную»
    val manualBindSearching: Boolean = false,
    val manualBindHits: List<ProviderSearchHit> = emptyList(),
    val manualBindError: String? = null,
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

    val isExternalProviderSelected: Boolean
        get() = selectedProviderId != "aniliberty"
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
    private var sourceJob: Job? = null

    fun load(animeId: String) {
        if (loadedAnimeId == animeId && _uiState.value.anime != null) return
        loadedAnimeId = animeId

        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            combine(
                catalogRepository.observeEpisodeProgress(animeId),
                catalogRepository.observeLibraryEntry(animeId),
                settingsRepository.userPreferences,
                catalogRepository.observeAvailableProviders(),
            ) { progress, libEntry, prefs, providers ->
                Quad(progress, libEntry, prefs, providers)
            }.collect { (progress, libEntry, prefs, providers) ->
                _uiState.update {
                    it.copy(
                        progressByEpisode = progress,
                        libraryEntry = libEntry,
                        dynamicPosterThemeEnabled = prefs.dynamicPosterTheme,
                        oledDarkMode = prefs.oledDarkMode,
                        availableProviders = providers,
                    )
                }
            }
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null, sourceError = null) }
            when (val res = catalogRepository.loadAnimeDetails(animeId)) {
                is AppResult.Success -> {
                    val bundle = res.data
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            anime = bundle.anime,
                            selectedProviderId = "aniliberty",
                            matchedRemoteTitle = bundle.anime.titleRu,
                            isManualMapping = false,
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

    fun selectProvider(providerId: String) {
        val anime = _uiState.value.anime ?: return
        if (providerId == _uiState.value.selectedProviderId && _uiState.value.sourceError == null) return

        sourceJob?.cancel()
        sourceJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    selectedProviderId = providerId,
                    isSwitchingSource = true,
                    sourceError = null,
                )
            }
            when (val res = catalogRepository.loadProviderSource(anime, providerId)) {
                is AppResult.Success -> {
                    val src = res.data
                    _uiState.update {
                        it.copy(
                            isSwitchingSource = false,
                            sourceError = null,
                            matchedRemoteTitle = src.matchedRemoteTitle,
                            isManualMapping = src.isManualMapping,
                            episodes = src.episodes,
                            voiceovers = src.voiceovers,
                            selectedVoiceover = src.voiceovers.firstOrNull()?.studioName ?: src.providerName,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isSwitchingSource = false,
                            sourceError = res.error.message,
                            episodes = emptyList(),
                            voiceovers = emptyList(),
                            matchedRemoteTitle = null,
                        )
                    }
                }
            }
        }
    }

    fun selectVoiceover(studio: String) {
        val st = _uiState.value
        val anime = st.anime ?: return
        _uiState.update { it.copy(selectedVoiceover = studio) }
        if (st.selectedProviderId != "aniliberty") {
            sourceJob?.cancel()
            sourceJob = viewModelScope.launch {
                val res = catalogRepository.loadProviderSource(anime, st.selectedProviderId, preferredVoiceover = studio)
                if (res is AppResult.Success) {
                    _uiState.update { it.copy(episodes = res.data.episodes) }
                }
            }
        }
    }

    fun searchManualBind(query: String) {
        val providerId = _uiState.value.selectedProviderId
        if (query.isBlank() || providerId == "aniliberty") return
        viewModelScope.launch {
            _uiState.update { it.copy(manualBindSearching = true, manualBindError = null) }
            when (val res = catalogRepository.searchProviderCandidates(providerId, query)) {
                is AppResult.Success -> {
                    _uiState.update {
                        it.copy(
                            manualBindSearching = false,
                            manualBindHits = res.data,
                            manualBindError = if (res.data.isEmpty()) "Ничего не найдено" else null,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(
                            manualBindSearching = false,
                            manualBindHits = emptyList(),
                            manualBindError = res.error.message,
                        )
                    }
                }
            }
        }
    }

    fun bindManualMatch(hit: ProviderSearchHit) {
        val anime = _uiState.value.anime ?: return
        val providerId = _uiState.value.selectedProviderId
        viewModelScope.launch {
            catalogRepository.saveManualSourceMapping(anime.id, providerId, hit)
            _uiState.update { it.copy(manualBindHits = emptyList(), manualBindError = null, sourceError = null) }
            selectProvider(providerId)
        }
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
        val st = _uiState.value
        val anime = st.anime ?: return
        viewModelScope.launch {
            catalogRepository.setWatchStatus(
                anime = anime,
                status = status,
                preferredProviderId = st.selectedProviderId,
                preferredVoiceover = st.selectedVoiceover,
            )
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
