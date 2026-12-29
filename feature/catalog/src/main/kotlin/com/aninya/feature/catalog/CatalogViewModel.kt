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
import com.aninya.core.model.CatalogSeason
import com.aninya.core.model.CatalogSort
import com.aninya.core.model.CatalogSourceMode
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
    val items: List<Anime> = emptyList(),
    val scheduleByDay: Map<Int, List<Anime>> = emptyMap(),
    val selectedScheduleDay: Int = LocalDate.now().dayOfWeek.value, // 1..7, 0 = вся неделя
    val isLoadingSchedule: Boolean = false,
    val isPickingRandom: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class CatalogViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CatalogUiState())
    val uiState: StateFlow<CatalogUiState> = _uiState.asStateFlow()

    private var catalogJob: Job? = null
    private var searchDebounceJob: Job? = null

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
        _uiState.update { it.copy(filter = it.filter.copy(query = clean)) }
        loadCatalog(reset = true, saveQueryToHistory = clean.length >= 2)
    }

    fun removeHistoryItem(query: String) {
        viewModelScope.launch { settingsRepository.removeSearchHistoryQuery(query) }
    }

    fun clearSearchHistory() {
        viewModelScope.launch { settingsRepository.clearSearchHistory() }
    }

    fun applyFilter(newFilter: CatalogFilter) {
        val sourceChanged = newFilter.sourceMode != _uiState.value.filter.sourceMode
        _uiState.update { it.copy(filter = newFilter) }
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

    fun loadNextPage() {
        val st = _uiState.value
        if (st.isLoading || st.isLoadingMore || !st.canLoadMore) return
        loadCatalog(reset = false)
    }

    fun pickRandomAnime(onFound: (String) -> Unit) {
        if (_uiState.value.isPickingRandom) return
        viewModelScope.launch {
            _uiState.update { it.copy(isPickingRandom = true) }
            val res = catalogRepository.loadRandomReleases(limit = 1)
            _uiState.update { it.copy(isPickingRandom = false) }
            if (res is AppResult.Success) {
                res.data.firstOrNull()?.let { onFound(it.id) }
            }
        }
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
            catalogJob?.cancel()
        }
        val targetPage = if (reset) 1 else _uiState.value.currentPage + 1
        val filterSnapshot = _uiState.value.filter

        catalogJob = viewModelScope.launch {
            _uiState.update {
                if (reset) {
                    it.copy(
                        isLoading = !isRefresh && it.items.isEmpty(),
                        isRefreshing = isRefresh,
                        isLoadingMore = false,
                        error = null,
                    )
                } else {
                    it.copy(isLoadingMore = true, error = null)
                }
            }

            when (val res = catalogRepository.loadCatalog(filter = filterSnapshot, page = targetPage, limit = PAGE_SIZE)) {
                is AppResult.Success -> {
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
                            error = null,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            error = res.error.message,
                        )
                    }
                }
            }
        }
    }

    private fun loadSchedule(isRefresh: Boolean = false) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingSchedule = !isRefresh && it.scheduleByDay.isEmpty(),
                    isRefreshing = isRefresh,
                )
            }
            when (val res = catalogRepository.loadWeeklySchedule()) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        isLoadingSchedule = false,
                        isRefreshing = false,
                        scheduleByDay = res.data,
                    )
                }
                is AppResult.Error -> _uiState.update {
                    it.copy(
                        isLoadingSchedule = false,
                        isRefreshing = false,
                        error = res.error.message,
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
