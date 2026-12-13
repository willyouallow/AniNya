package com.aninya.feature.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.model.Anime
import com.aninya.data.catalog.CatalogRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class CatalogTab(val title: String) {
    CATALOG("Каталог"),
    SCHEDULE("Календарь"),
}

data class CatalogUiState(
    val selectedTab: CatalogTab = CatalogTab.CATALOG,
    val query: String = "",
    val onlyOngoing: Boolean = false,
    val selectedYear: Int? = null,
    val isLoading: Boolean = true,
    val items: List<Anime> = emptyList(),
    val scheduleByDay: Map<Int, List<Anime>> = emptyMap(),
    val error: String? = null,
)

@HiltViewModel
class CatalogViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CatalogUiState())
    val uiState: StateFlow<CatalogUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    init {
        loadCatalog()
        loadSchedule()
    }

    fun selectTab(tab: CatalogTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == CatalogTab.SCHEDULE && _uiState.value.scheduleByDay.isEmpty()) {
            loadSchedule()
        }
    }

    fun onQueryChange(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(350)
            if (newQuery.isBlank()) {
                loadCatalog()
            } else {
                performSearch(newQuery)
            }
        }
    }

    fun toggleOngoingFilter() {
        _uiState.update { it.copy(onlyOngoing = !it.onlyOngoing) }
        if (_uiState.value.query.isBlank()) loadCatalog()
    }

    fun selectYear(year: Int?) {
        _uiState.update { it.copy(selectedYear = if (it.selectedYear == year) null else year) }
        if (_uiState.value.query.isBlank()) loadCatalog()
    }

    fun retry() {
        if (_uiState.value.selectedTab == CatalogTab.SCHEDULE) {
            loadSchedule()
        } else if (_uiState.value.query.isNotBlank()) {
            performSearch(_uiState.value.query)
        } else {
            loadCatalog()
        }
    }

    private fun loadCatalog() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val st = _uiState.value
            when (val res = catalogRepository.loadCatalog(page = 1, limit = 30, onlyOngoing = st.onlyOngoing, year = st.selectedYear)) {
                is AppResult.Success -> _uiState.update { it.copy(isLoading = false, items = res.data) }
                is AppResult.Error -> _uiState.update { it.copy(isLoading = false, error = res.error.message) }
            }
        }
    }

    private fun performSearch(query: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            when (val res = catalogRepository.search(query)) {
                is AppResult.Success -> _uiState.update { it.copy(isLoading = false, items = res.data) }
                is AppResult.Error -> _uiState.update { it.copy(isLoading = false, error = res.error.message) }
            }
        }
    }

    private fun loadSchedule() {
        viewModelScope.launch {
            when (val res = catalogRepository.loadWeeklySchedule()) {
                is AppResult.Success -> _uiState.update { it.copy(scheduleByDay = res.data) }
                is AppResult.Error -> _uiState.update { it.copy(error = res.error.message) }
            }
        }
    }
}
