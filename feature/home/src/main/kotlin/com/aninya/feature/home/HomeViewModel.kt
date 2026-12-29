package com.aninya.feature.home

import com.aninya.core.model.WatchStatus
import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.model.Anime
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.CatalogSort
import com.aninya.core.model.CatalogSourceMode
import com.aninya.data.catalog.HomeCatalog
import com.aninya.data.catalog.ContinueWatchingItem
import com.aninya.data.catalog.PersonalRecommendations
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
    val offlineCached: List<Anime> = emptyList(),
    val heroItems: List<Anime> = emptyList(),
    val continueWatching: List<ContinueWatchingItem> = emptyList(),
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
class HomeViewModel internal constructor(
    private val catalogRepository: HomeCatalog,
    private val updateStatus: suspend (Anime, WatchStatus) -> Unit = { _, _ -> },
) : ViewModel() {
    @Inject constructor(catalog: HomeCatalog, sync: com.aninya.data.tracker.MultiTrackerSyncCoordinator) :
        this(catalog, { anime, status -> sync.updateLibrary(anime, status) })


    private val feedState = MutableStateFlow(HomeFeedData())
    private var refreshJob: Job? = null
    private val requests = Semaphore(3)

    val uiState: StateFlow<HomeUiState> = combine(
        feedState,
        catalogRepository.observeContinueWatching(12),
    ) { feed, continueList ->
        val heroes = (feed.popularOngoing.filter { it.posterUrl != null }.take(5) +
            feed.latestReleases.filter { it.posterUrl != null }.take(3))
            .distinctBy { it.id }
            .take(6)

        HomeUiState(
            isLoading = feed.isLoading && continueList.isEmpty(),
            isRefreshing = feed.isRefreshing,
            isPickingRandom = feed.isPickingRandom,
            error = feed.error.takeIf { continueList.isEmpty() },
            heroItems = heroes,
            offlineCached = feed.offlineCached, snackbarMessage = feed.snackbarMessage,
            continueWatching = continueList,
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
            feedState.update { it.copy(isRefreshing = isPullRefresh, error = null) }
            val today = LocalDate.now().dayOfWeek.value
            var failure: String? = null

            // Each section can be displayed as soon as it arrives. Retain the last good data on failure.
            fun <T> CoroutineScope.section(
                load: suspend () -> AppResult<T>,
                publish: HomeFeedData.(T) -> HomeFeedData,
            ) = launch sectionJob@{
                val result = try {
                    requests.withPermit { load() }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    ensureActive()
                    if (failure == null) failure = appText(TextRes.string.aninya_could_not_load_feed)
                    return@sectionJob
                }
                ensureActive()
                when (result) {
                    is AppResult.Error -> if (failure == null) failure = result.error.message
                    is AppResult.Success -> feedState.update {
                        val updated = it.publish(result.data)
                        updated.copy(isLoading = it.isLoading && !updated.hasContent)
                    }
                }
            }

            val popular = CatalogFilter(sourceMode = CatalogSourceMode.SHIKIMORI, sort = CatalogSort.POPULARITY)
            coroutineScope {
                section({ AppResult.Success(catalogRepository.loadOfflineCachedAnimes()) }) { copy(offlineCached = it) }
                section({ catalogRepository.loadCatalog(popular.copy(status = AnimeStatus.ONGOING), limit = 16) }) {
                    copy(popularOngoing = it)
                }
                section({ catalogRepository.loadLatestReleases(limit = 16) }) { copy(latestReleases = it) }
                section({ catalogRepository.loadWeeklySchedule() }) { copy(airingToday = it[today].orEmpty()) }
                section({ catalogRepository.loadCatalog(popular.copy(sort = CatalogSort.RATING, minScore = 8), limit = 16) }) {
                    copy(topRated = it)
                }
                section({ catalogRepository.loadCatalog(popular.copy(kind = AnimeKind.MOVIE), limit = 14) }) {
                    copy(popularMovies = it)
                }
                section({ AppResult.Success(catalogRepository.loadPersonalRecommendations(limit = 14)) }) {
                    copy(recommendations = it)
                }
            }
            ensureActive()
            feedState.update {
                it.copy(
                    isLoading = false, isRefreshing = false,
                    error = if (it.hasContent) null else failure ?: appText(TextRes.string.aninya_could_not_load_feed),
                )
            }
        }
    }

    private val HomeFeedData.hasContent: Boolean
        get() = popularOngoing.isNotEmpty() || topRated.isNotEmpty() || latestReleases.isNotEmpty() ||
            airingToday.isNotEmpty() || popularMovies.isNotEmpty() || recommendations.items.isNotEmpty()

    fun pickRandomAnime(onFound: (String) -> Unit) {
        if (feedState.value.isPickingRandom) return
        viewModelScope.launch {
            feedState.update { it.copy(isPickingRandom = true) }
            val res = catalogRepository.loadRandomReleases(limit = 1)
            feedState.update { it.copy(isPickingRandom = false) }
            if (res is AppResult.Success) {
                res.data.firstOrNull()?.let { onFound(it.id) }
            }
        }
    }
    fun quickSetWatchStatus(anime: Anime, status: WatchStatus) {
        viewModelScope.launch {
            updateStatus(anime, status)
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
