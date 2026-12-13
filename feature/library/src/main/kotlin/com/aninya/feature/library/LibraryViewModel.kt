package com.aninya.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.model.Anime
import com.aninya.core.model.LibraryEntry
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import com.aninya.data.tracker.ShikimoriAccount
import com.aninya.data.tracker.ShikimoriSyncRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class LibrarySort(val label: String) {
    RECENT("Недавние"),
    TITLE("По названию"),
    SCORE("По оценке"),
}

data class LibraryItemUi(
    val entry: LibraryEntry,
    val anime: Anime?,
)

data class LibraryUiState(
    val selectedStatus: WatchStatus = WatchStatus.WATCHING,
    val searchQuery: String = "",
    val sort: LibrarySort = LibrarySort.RECENT,
    val countsByStatus: Map<WatchStatus, Int> = emptyMap(),
    val items: List<LibraryItemUi> = emptyList(),
    val shikimoriAccount: ShikimoriAccount? = null,
    val pendingSyncCount: Int = 0,
    val isSyncing: Boolean = false,
    val syncMessage: String? = null,
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val libraryDao: LibraryDao,
    private val animeDao: AnimeDao,
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
) : ViewModel() {

    private val selectedStatus = MutableStateFlow(WatchStatus.WATCHING)
    private val searchQuery = MutableStateFlow("")
    private val sortOrder = MutableStateFlow(LibrarySort.RECENT)
    private val ftsMatchIds = MutableStateFlow<Set<String>?>(null)
    private val isSyncing = MutableStateFlow(false)
    private val syncMessage = MutableStateFlow<String?>(null)

    private val filterState = combine(
        selectedStatus,
        searchQuery,
        sortOrder,
        ftsMatchIds,
    ) { status, query, sort, ftsIds ->
        FilterSpec(status, query, sort, ftsIds)
    }

    private val syncState = combine(
        shikimoriSyncRepository.account,
        shikimoriSyncRepository.pendingSyncCount,
        isSyncing,
        syncMessage,
    ) { account, pending, syncing, msg ->
        SyncBannerState(account, pending, syncing, msg)
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        libraryDao.observeAll(),
        filterState,
        syncState,
    ) { allEntries, filter, sync ->
        val counts = WatchStatus.entries.associateWith { st ->
            allEntries.count { it.status == st }
        }
        val statusEntries = allEntries.filter { it.status == filter.status }
        val resolved = statusEntries.map { entity ->
            val animeEntity = animeDao.getById(entity.animeId)
            LibraryItemUi(
                entry = LibraryEntry(
                    animeId = entity.animeId,
                    status = entity.status,
                    score = entity.score,
                    watchedEpisodesCount = entity.watchedEpisodesCount,
                    preferredProviderId = entity.preferredProviderId,
                    preferredVoiceover = entity.preferredVoiceover,
                    notifyNewEpisodes = entity.notifyNewEpisodes,
                    lastNotifiedEpisode = entity.lastNotifiedEpisode,
                    updatedAt = entity.updatedAt,
                ),
                anime = animeEntity?.let { a ->
                    Anime(
                        id = a.id,
                        shikimoriId = a.shikimoriId,
                        malId = a.malId,
                        anilistId = a.anilistId,
                        anilibertyId = a.anilibertyId,
                        titleRu = a.titleRu,
                        titleEn = a.titleEn,
                        titleRomaji = a.titleRomaji,
                        posterUrl = a.posterUrl,
                        bannerUrl = a.bannerUrl,
                        episodesTotal = a.episodesTotal,
                        episodesAired = a.episodesAired,
                        status = a.status,
                        kind = a.kind,
                        year = a.year,
                        score = a.score,
                    )
                },
            )
        }

        val filtered = if (filter.query.isBlank()) {
            resolved
        } else {
            val q = filter.query.trim()
            val fts = filter.ftsIds
            resolved.filter { item ->
                (fts != null && item.entry.animeId in fts) ||
                    (item.anime?.titleRu?.contains(q, ignoreCase = true) == true) ||
                    (item.anime?.titleEn?.contains(q, ignoreCase = true) == true) ||
                    (item.entry.preferredVoiceover?.contains(q, ignoreCase = true) == true)
            }
        }

        val sorted = when (filter.sort) {
            LibrarySort.RECENT -> filtered.sortedByDescending { it.entry.updatedAt }
            LibrarySort.TITLE -> filtered.sortedBy { it.anime?.titleRu ?: it.entry.animeId }
            LibrarySort.SCORE -> filtered.sortedByDescending { it.entry.score.takeIf { s -> s > 0 }?.toFloat() ?: it.anime?.score ?: 0f }
        }

        LibraryUiState(
            selectedStatus = filter.status,
            searchQuery = filter.query,
            sort = filter.sort,
            countsByStatus = counts,
            items = sorted,
            shikimoriAccount = sync.account,
            pendingSyncCount = sync.pending,
            isSyncing = sync.syncing,
            syncMessage = sync.message,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LibraryUiState(),
    )

    fun selectStatus(status: WatchStatus) {
        selectedStatus.value = status
    }

    fun selectSort(sort: LibrarySort) {
        sortOrder.value = sort
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
        if (query.isBlank()) {
            ftsMatchIds.value = null
            return
        }
        viewModelScope.launch {
            val sanitized = query.trim().replace(Regex("[^\\p{L}\\p{N}\\s]"), " ").trim()
            if (sanitized.isBlank()) {
                ftsMatchIds.value = null
            } else {
                val ftsQuery = sanitized.split(Regex("\\s+")).joinToString(" ") { "$it*" }
                val hits = runCatching { animeDao.searchFts(ftsQuery, limit = 100) }.getOrDefault(emptyList())
                ftsMatchIds.value = hits.map { it.id }.toSet()
            }
        }
    }

    fun syncNow() {
        if (isSyncing.value) return
        viewModelScope.launch {
            isSyncing.value = true
            syncMessage.value = null
            try {
                val results = multiTrackerSyncCoordinator.syncAllConnected()
                syncMessage.value = if (results.isEmpty()) {
                    "Нет подключённых трекеров"
                } else {
                    results.joinToString(" · ")
                }
            } finally {
                isSyncing.value = false
            }
        }
    }

    fun incrementWatchedEpisode(item: LibraryItemUi) {
        val anime = item.anime ?: return
        val current = item.entry.watchedEpisodesCount
        val total = anime.episodesTotal
        val nextCount = if (total != null && total > 0) (current + 1).coerceAtMost(total) else current + 1
        if (nextCount == current && total != null && item.entry.status == WatchStatus.COMPLETED) return

        val nextStatus = when {
            total != null && total > 0 && nextCount >= total -> WatchStatus.COMPLETED
            item.entry.status == WatchStatus.PLANNED -> WatchStatus.WATCHING
            else -> item.entry.status
        }

        viewModelScope.launch {
            catalogRepository.updateLibraryEntryDetails(
                anime = anime,
                status = nextStatus,
                score = item.entry.score,
                watchedEpisodes = nextCount,
                preferredProviderId = item.entry.preferredProviderId ?: "aniliberty",
                preferredVoiceover = item.entry.preferredVoiceover ?: "AniLiberty",
            )
            multiTrackerSyncCoordinator.enqueueRateUpsertAll(
                animeId = anime.id,
                shikimoriId = anime.shikimoriId ?: anime.malId,
                malId = anime.malId ?: anime.shikimoriId,
                anilistId = anime.anilistId,
                status = nextStatus,
                episodes = nextCount,
                score = item.entry.score,
            )
        }
    }

    private data class FilterSpec(
        val status: WatchStatus,
        val query: String,
        val sort: LibrarySort,
        val ftsIds: Set<String>?,
    )

    private data class SyncBannerState(
        val account: ShikimoriAccount?,
        val pending: Int,
        val syncing: Boolean,
        val message: String?,
    )
}
