package com.aninya.feature.catalog

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.CatalogGenre
import com.aninya.core.model.CatalogSort
import com.aninya.core.model.CatalogSourceMode
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

enum class CatalogTab(private val titleRes: Int) {
    CATALOG(TextRes.string.aninya_catalog),
    SCHEDULE(TextRes.string.aninya_schedule);

    val title: String get() = appText(titleRes)
}

data class CatalogUiState(
    val selectedTab: CatalogTab = CatalogTab.CATALOG,
    val filter: CatalogFilter = CatalogFilter(),
    val availableGenres: List<CatalogGenre> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val canLoadMore: Boolean = true,
    val currentPage: Int = 1,
    val scrollToTopSeq: Int = 0,
    val items: List<Anime> = emptyList(),
    val scheduleByDay: Map<Int, List<Anime>> = emptyMap(),
    val selectedScheduleDay: Int = LocalDate.now().dayOfWeek.value, // 1..7, 0 = вся неделя
    val isLoadingSchedule: Boolean = false,
    val catalogError: String? = null,
    val scheduleError: String? = null,
    val snackbarMessage: String? = null,
)

@HiltViewModel
class CatalogViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val sync: com.aninya.data.tracker.MultiTrackerSyncCoordinator,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CatalogUiState())
    val uiState: StateFlow<CatalogUiState> = _uiState.asStateFlow()

    private var catalogJob: Job? = null
    private var scheduleJob: Job? = null
    private var searchDebounceJob: Job? = null
    private var filterGeneration: Int = 0

    init {
        viewModelScope.launch {
            settingsRepository.userPreferences.collect { prefs ->
                _uiState.update { it.copy(searchHistory = prefs.searchHistory) }
            }
        }
        loadGenres(_uiState.value.filter.sourceMode)
        loadCatalog(reset = true)
        loadSchedule()
    }

    fun selectTab(tab: CatalogTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == CatalogTab.SCHEDULE && _uiState.value.scheduleByDay.isEmpty()) {
            loadSchedule()
        }
    }

    fun selectScheduleDay(day: Int) {
        _uiState.update { it.copy(selectedScheduleDay = day) }
    }

    fun selectSourceMode(mode: CatalogSourceMode) {
        if (_uiState.value.filter.sourceMode == mode) return
        // Сбрасываем выбранные жанры, т.к. ID жанров отличаются у Shikimori и AniLiberty
        _uiState.update {
            it.copy(
                filter = it.filter.copy(sourceMode = mode, genreIds = emptySet()),
                availableGenres = emptyList(),
                scrollToTopSeq = it.scrollToTopSeq + 1,
            )
        }
        loadGenres(mode)
        loadCatalog(reset = true)
    }

    fun onQueryChange(newQuery: String) {
        _uiState.update { it.copy(filter = it.filter.copy(query = newQuery)) }
        searchDebounceJob?.cancel()
        searchDebounceJob = viewModelScope.launch {
            delay(380)
            loadCatalog(reset = true, saveQueryToHistory = newQuery.trim().length >= 2)
        }
    }

    fun submitSearch(query: String = _uiState.value.filter.query) {
        searchDebounceJob?.cancel()
        val clean = query.trim()
        _uiState.update {
            it.copy(
                filter = it.filter.copy(query = clean),
                scrollToTopSeq = it.scrollToTopSeq + 1,
            )
        }
        loadCatalog(reset = true, saveQueryToHistory = clean.length >= 2)
    }

    fun removeHistoryItem(query: String) {
        viewModelScope.launch { settingsRepository.removeSearchHistoryQuery(query) }
    }

    fun clearSearchHistory() {
        viewModelScope.launch { settingsRepository.clearSearchHistory() }
    }

    fun applyFilter(newFilter: CatalogFilter) {
        searchDebounceJob?.cancel()
        val sourceChanged = newFilter.sourceMode != _uiState.value.filter.sourceMode
        _uiState.update {
            it.copy(
                selectedTab = CatalogTab.CATALOG,
                filter = newFilter,
                availableGenres = if (sourceChanged) emptyList() else it.availableGenres,
                scrollToTopSeq = it.scrollToTopSeq + 1,
            )
        }
        if (sourceChanged) {
            loadGenres(newFilter.sourceMode)
        }
        loadCatalog(reset = true)
    }

    fun toggleQuickOngoing() {
        val current = _uiState.value.filter
        val next = if (current.status == AnimeStatus.ONGOING) null else AnimeStatus.ONGOING
        applyFilter(current.copy(status = next))
    }

    fun toggleQuickTopRated() {
        val current = _uiState.value.filter
        val next = if (current.minScore == 8 && current.sort == CatalogSort.RATING) {
            current.copy(minScore = null, sort = CatalogSort.POPULARITY)
        } else {
            current.copy(minScore = 8, sort = CatalogSort.RATING)
        }
        applyFilter(next)
    }

    fun toggleQuickMovies() {
        val current = _uiState.value.filter
        val next = if (current.kind == AnimeKind.MOVIE) null else AnimeKind.MOVIE
        applyFilter(current.copy(kind = next))
    }

    fun toggleQuickYear(year: Int) {
        val current = _uiState.value.filter
        val next = if (current.year == year) null else year
        applyFilter(current.copy(year = next))
    }

    fun resetFilters() {
        applyFilter(_uiState.value.filter.resetFilters())
    }

    fun refresh() {
        if (_uiState.value.selectedTab == CatalogTab.SCHEDULE) {
            loadSchedule(isRefresh = true)
        } else {
            loadCatalog(reset = true, isRefresh = true)
        }
    }

    fun retrySchedule() {
        loadSchedule(isRefresh = false)
    }

    fun loadNextPage() {
        val st = _uiState.value
        if (st.isLoading || st.isLoadingMore || !st.canLoadMore) return
        loadCatalog(reset = false)
    }

    fun quickSetWatchStatus(anime: Anime, status: WatchStatus) {
        viewModelScope.launch {
            sync.updateLibrary(anime = anime, status = status)
            val label = when (status) {
                WatchStatus.PLANNED -> "В планах"
                WatchStatus.WATCHING -> "Смотрю"
                WatchStatus.COMPLETED -> "Просмотрено"
                WatchStatus.ON_HOLD -> "Отложено"
                WatchStatus.DROPPED -> "Брошено"
            }
            _uiState.update { it.copy(snackbarMessage = "«${anime.titleRu}» → $label") }
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun loadGenres(mode: CatalogSourceMode) {
        viewModelScope.launch {
            val genres = catalogRepository.loadGenres(mode)
            if (_uiState.value.filter.sourceMode == mode) {
                _uiState.update { it.copy(availableGenres = genres) }
            }
        }
    }

    private fun loadCatalog(
        reset: Boolean,
        isRefresh: Boolean = false,
        saveQueryToHistory: Boolean = false,
    ) {
        if (reset) {
            filterGeneration += 1
            catalogJob?.cancel()
        }
        val requestGeneration = filterGeneration
        val targetPage = if (reset) 1 else _uiState.value.currentPage + 1
        val filterSnapshot = _uiState.value.filter

        catalogJob = viewModelScope.launch {
            _uiState.update {
                if (reset) {
                    it.copy(
                        isLoading = !isRefresh && it.items.isEmpty(),
                        isRefreshing = isRefresh,
                        isLoadingMore = false,
                        catalogError = null,
                    )
                } else {
                    it.copy(isLoadingMore = true, catalogError = null)
                }
            }

            when (val res = catalogRepository.loadCatalog(filter = filterSnapshot, page = targetPage, limit = PAGE_SIZE)) {
                is AppResult.Success -> {
                    if (requestGeneration != filterGeneration) return@launch
                    if (saveQueryToHistory && filterSnapshot.query.trim().length >= 2) {
                        settingsRepository.addSearchHistoryQuery(filterSnapshot.query)
                    }
                    val pageData = res.data
                    _uiState.update { st ->
                        val merged = if (reset) {
                            pageData
                        } else {
                            val seen = st.items.mapTo(HashSet()) { it.id }
                            st.items + pageData.filter { seen.add(it.id) }
                        }
                        st.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            items = merged,
                            currentPage = targetPage,
                            canLoadMore = pageData.size >= PAGE_SIZE && targetPage < MAX_PAGES,
                            catalogError = null,
                        )
                    }
                }
                is AppResult.Error -> {
                    if (requestGeneration != filterGeneration) return@launch
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            catalogError = res.error.message,
                        )
                    }
                }
            }
        }
    }

    private fun loadSchedule(isRefresh: Boolean = false) {
        scheduleJob?.cancel()
        scheduleJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingSchedule = !isRefresh && it.scheduleByDay.isEmpty(),
                    isRefreshing = isRefresh,
                    scheduleError = null,
                )
            }
            when (val res = catalogRepository.loadWeeklySchedule()) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        isLoadingSchedule = false,
                        isRefreshing = false,
                        scheduleByDay = res.data,
                        scheduleError = null,
                    )
                }
                is AppResult.Error -> _uiState.update {
                    it.copy(
                        isLoadingSchedule = false,
                        isRefreshing = false,
                        scheduleError = res.error.message,
                    )
                }
            }
        }
    }

    companion object {
        private const val PAGE_SIZE = 24
        private const val MAX_PAGES = 40
    }
}
