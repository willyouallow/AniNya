package com.aninya.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.model.Anime
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.CatalogSort
import com.aninya.core.model.CatalogSourceMode
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.catalog.ContinueWatchingItem
import com.aninya.data.catalog.PersonalRecommendations
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class HomeUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isPickingRandom: Boolean = false,
    val error: String? = null,
    val snackbarMessage: String? = null,
    val heroItems: List<Anime> = emptyList(),
    val continueWatching: List<ContinueWatchingItem> = emptyList(),
    val offlineCached: List<Anime> = emptyList(),
    val airingToday: List<Anime> = emptyList(),
    val recommendations: PersonalRecommendations = PersonalRecommendations(null, emptyList()),
    val popularOngoing: List<Anime> = emptyList(),
    val topRated: List<Anime> = emptyList(),
    val popularMovies: List<Anime> = emptyList(),
    val latestReleases: List<Anime> = emptyList(),
)

private data class HomeFeedData(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isPickingRandom: Boolean = false,
    val error: String? = null,
    val snackbarMessage: String? = null,
    val offlineCached: List<Anime> = emptyList(),
    val airingToday: List<Anime> = emptyList(),
    val recommendations: PersonalRecommendations = PersonalRecommendations(null, emptyList()),
    val popularOngoing: List<Anime> = emptyList(),
    val topRated: List<Anime> = emptyList(),
    val popularMovies: List<Anime> = emptyList(),
    val latestReleases: List<Anime> = emptyList(),
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
) : ViewModel() {

    private val feedState = MutableStateFlow(HomeFeedData())
    private var refreshJob: Job? = null

    val uiState: StateFlow<HomeUiState> = combine(
        feedState,
        catalogRepository.observeContinueWatching(12),
    ) { feed, continueList ->
        val heroes = (feed.popularOngoing.filter { it.posterUrl != null }.take(5) +
            feed.latestReleases.filter { it.posterUrl != null }.take(3))
            .distinctBy { it.id }
            .take(6)

        HomeUiState(
            isLoading = feed.isLoading,
            isRefreshing = feed.isRefreshing,
            isPickingRandom = feed.isPickingRandom,
            error = feed.error,
            snackbarMessage = feed.snackbarMessage,
            heroItems = heroes,
            continueWatching = continueList,
            offlineCached = feed.offlineCached,
            airingToday = feed.airingToday,
            recommendations = feed.recommendations,
            popularOngoing = feed.popularOngoing,
            topRated = feed.topRated,
            popularMovies = feed.popularMovies,
            latestReleases = feed.latestReleases,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    init {
        refresh(isPullRefresh = false)
    }

    fun refresh(isPullRefresh: Boolean = true) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            feedState.update {
                it.copy(
                    isLoading = !isPullRefresh && it.popularOngoing.isEmpty() && it.latestReleases.isEmpty(),
                    isRefreshing = isPullRefresh,
                    error = null,
                )
            }

            val todayDay = LocalDate.now().dayOfWeek.value
            coroutineScope {
                val cachedDeferred = async {
                    runCatching { catalogRepository.loadOfflineCachedAnimes(limit = 20) }.getOrDefault(emptyList())
                }
                val ongoingDeferred = async {
                    catalogRepository.loadCatalog(
                        filter = CatalogFilter(
                            sourceMode = CatalogSourceMode.SHIKIMORI,
                            sort = CatalogSort.POPULARITY,
                            status = AnimeStatus.ONGOING,
                        ),
                        page = 1,
                        limit = 16,
                    )
                }
                val topRatedDeferred = async {
                    catalogRepository.loadCatalog(
                        filter = CatalogFilter(
                            sourceMode = CatalogSourceMode.SHIKIMORI,
                            sort = CatalogSort.RATING,
                            minScore = 8,
                        ),
                        page = 1,
                        limit = 16,
                    )
                }
                val moviesDeferred = async {
                    catalogRepository.loadCatalog(
                        filter = CatalogFilter(
                            sourceMode = CatalogSourceMode.SHIKIMORI,
                            sort = CatalogSort.POPULARITY,
                            kind = AnimeKind.MOVIE,
                        ),
                        page = 1,
                        limit = 14,
                    )
                }
                val latestDeferred = async { catalogRepository.loadLatestReleases(limit = 16) }
                val scheduleDeferred = async { catalogRepository.loadWeeklySchedule() }
                val recsDeferred = async {
                    runCatching { catalogRepository.loadPersonalRecommendations(limit = 14) }
                        .getOrDefault(PersonalRecommendations(null, emptyList()))
                }

                val cachedList = cachedDeferred.await()
                val ongoingRes = ongoingDeferred.await()
                val topRes = topRatedDeferred.await()
                val moviesRes = moviesDeferred.await()
                val latestRes = latestDeferred.await()
                val scheduleRes = scheduleDeferred.await()
                val recs = recsDeferred.await()

                val ongoingList = (ongoingRes as? AppResult.Success)?.data.orEmpty()
                val topList = (topRes as? AppResult.Success)?.data.orEmpty()
                val moviesList = (moviesRes as? AppResult.Success)?.data.orEmpty()
                val latestList = (latestRes as? AppResult.Success)?.data.orEmpty()
                val todayList = (scheduleRes as? AppResult.Success)?.data?.get(todayDay).orEmpty()

                val firstError = if (ongoingList.isEmpty() && latestList.isEmpty() && topList.isEmpty()) {
                    (ongoingRes as? AppResult.Error)?.error?.message
                        ?: (latestRes as? AppResult.Error)?.error?.message
                        ?: "Не удалось загрузить ленту"
                } else null

                feedState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        error = firstError,
                        offlineCached = cachedList,
                        airingToday = todayList,
                        recommendations = recs,
                        popularOngoing = ongoingList.ifEmpty { it.popularOngoing },
                        topRated = topList.ifEmpty { it.topRated },
                        popularMovies = moviesList.ifEmpty { it.popularMovies },
                        latestReleases = latestList.ifEmpty { it.latestReleases },
                    )
                }
            }
        }
    }

    fun pickRandomAnime(onFound: (String) -> Unit) {
        if (feedState.value.isPickingRandom) return
        viewModelScope.launch {
            feedState.update { it.copy(isPickingRandom = true) }
            when (val res = catalogRepository.loadRandomReleases(limit = 1)) {
                is AppResult.Success -> {
                    feedState.update { it.copy(isPickingRandom = false) }
                    val hit = res.data.firstOrNull()
                    if (hit != null) {
                        onFound(hit.id)
                    } else {
                        feedState.update { it.copy(snackbarMessage = "Не удалось подобрать случайное аниме") }
                    }
                }
                is AppResult.Error -> {
                    feedState.update {
                        it.copy(
                            isPickingRandom = false,
                            snackbarMessage = res.error.message.ifBlank { "Ошибка выбора случайного аниме" },
                        )
                    }
                }
            }
        }
    }

    fun quickSetWatchStatus(anime: Anime, status: WatchStatus) {
        viewModelScope.launch {
            catalogRepository.setWatchStatus(anime = anime, status = status)
            val label = when (status) {
                WatchStatus.PLANNED -> "В планах"
                WatchStatus.WATCHING -> "Смотрю"
                WatchStatus.COMPLETED -> "Просмотрено"
                WatchStatus.ON_HOLD -> "Отложено"
                WatchStatus.DROPPED -> "Брошено"
            }
            feedState.update { it.copy(snackbarMessage = "«${anime.titleRu}» → $label") }
        }
    }

    fun consumeSnackbar() {
        feedState.update { it.copy(snackbarMessage = null) }
    }
}
