package com.aninya.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.model.Anime
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.catalog.ContinueWatchingItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    val isLoading: Boolean = true,
    val error: String? = null,
    val heroAnime: Anime? = null,
    val continueWatching: List<ContinueWatchingItem> = emptyList(),
    val ongoingReleases: List<Anime> = emptyList(),
    val latestReleases: List<Anime> = emptyList(),
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
) : ViewModel() {

    private val loading = MutableStateFlow(true)
    private val error = MutableStateFlow<String?>(null)
    private val latest = MutableStateFlow<List<Anime>>(emptyList())
    private val ongoing = MutableStateFlow<List<Anime>>(emptyList())

    val uiState: StateFlow<HomeUiState> = combine(
        loading,
        error,
        latest,
        ongoing,
        catalogRepository.observeContinueWatching(12),
    ) { isLoading, err, latestList, ongoingList, continueList ->
        val hero = ongoingList.firstOrNull { it.posterUrl != null }
            ?: latestList.firstOrNull { it.posterUrl != null }
        HomeUiState(
            isLoading = isLoading,
            error = err,
            heroAnime = hero,
            continueWatching = continueList,
            ongoingReleases = ongoingList,
            latestReleases = latestList,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            loading.value = true
            error.value = null
            val latestRes = catalogRepository.loadLatestReleases(limit = 20)
            val ongoingRes = catalogRepository.loadCatalog(page = 1, limit = 18, onlyOngoing = true)

            when (latestRes) {
                is AppResult.Success -> latest.value = latestRes.data
                is AppResult.Error -> error.value = latestRes.error.message
            }
            if (ongoingRes is AppResult.Success) {
                ongoing.value = ongoingRes.data
            }
            loading.value = false
        }
    }
}
