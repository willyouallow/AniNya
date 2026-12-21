package com.aninya.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.common.DefaultDispatcher
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.CollectionDao
import com.aninya.core.database.dao.CollectionWithCountRow
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.entity.UserCollectionEntity
import com.aninya.core.model.Anime
import com.aninya.core.model.LibraryEntry
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import com.aninya.data.tracker.ShikimoriAccount
import com.aninya.data.tracker.ShikimoriSyncRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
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
    val selectedCollectionId: Long? = null,
    val collections: List<CollectionWithCountRow> = emptyList(),
    val searchQuery: String = "",
    val sort: LibrarySort = LibrarySort.RECENT,
    val countsByStatus: Map<WatchStatus, Int> = emptyMap(),
    val items: List<LibraryItemUi> = emptyList(),
    val shikimoriAccount: ShikimoriAccount? = null,
    val connectedTrackersCount: Int = 0,
    val pendingSyncCount: Int = 0,
    val isSyncing: Boolean = false,
    val syncMessage: String? = null,
) {
    val hasAnyConnectedTracker: Boolean get() = connectedTrackersCount > 0 || shikimoriAccount != null
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val libraryDao: LibraryDao,
    private val animeDao: AnimeDao,
    private val collectionDao: CollectionDao,
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val selectedStatus = MutableStateFlow(WatchStatus.WATCHING)
    private val selectedCollectionId = MutableStateFlow<Long?>(null)
    private val searchQuery = MutableStateFlow("")
    private val sortOrder = MutableStateFlow(LibrarySort.RECENT)
    private val ftsMatchIds = MutableStateFlow<Set<String>?>(null)
    private val isSyncing = MutableStateFlow(false)
    private val syncMessage = MutableStateFlow<String?>(null)
    private var ftsSearchJob: Job? = null

    private val filterState = combine(
        selectedStatus,
        selectedCollectionId,
        searchQuery,
        sortOrder,
        ftsMatchIds,
    ) { status, colId, query, sort, ftsIds ->
        FilterSpec(status, colId, query, sort, ftsIds)
    }

    private val selectedCollectionAnimeIds = selectedCollectionId.flatMapLatest { colId ->
        if (colId == null) flowOf(emptyList())
        else collectionDao.observeAnimeIdsInCollection(colId)
    }

    private val collectionsState = combine(
        collectionDao.observeAllWithCounts(),
        selectedCollectionAnimeIds,
    ) { cols, colAnimeIds ->
        cols to colAnimeIds
    }

    private val connectedTrackersFlow = combine(
        shikimoriSyncRepository.account,
        multiTrackerSyncCoordinator.aniListAccount,
        multiTrackerSyncCoordinator.malAccount,
    ) { shiki, al, mal ->
        shiki to (listOfNotNull(shiki, al, mal).size)
    }

    private val syncState = combine(
        connectedTrackersFlow,
        shikimoriSyncRepository.pendingSyncCount,
        isSyncing,
        syncMessage,
    ) { (account, connectedCount), pending, syncing, msg ->
        SyncBannerState(account, connectedCount, pending, syncing, msg)
    }

    val uiState: StateFlow<LibraryUiState> = combine(
        libraryDao.observeAll(),
        filterState,
        syncState,
        collectionsState,
    ) { allEntries, filter, sync, (collections, colAnimeIds) ->
        val counts = WatchStatus.entries.associateWith { st ->
            allEntries.count { it.status == st }
        }
        val entryByAnimeId = allEntries.associateBy { it.animeId }

        val resolved: List<LibraryItemUi> = if (filter.collectionId != null) {
            val animeById = loadAnimeMap(colAnimeIds)
            colAnimeIds.map { animeId ->
                val entity = entryByAnimeId[animeId]
                val animeEntity = animeById[animeId]
                LibraryItemUi(
                    entry = if (entity != null) {
                        LibraryEntry(
                            animeId = entity.animeId,
                            status = entity.status,
                            score = entity.score,
                            watchedEpisodesCount = entity.watchedEpisodesCount,
                            preferredProviderId = entity.preferredProviderId,
                            preferredVoiceover = entity.preferredVoiceover,
                            notifyNewEpisodes = entity.notifyNewEpisodes,
                            lastNotifiedEpisode = entity.lastNotifiedEpisode,
                            rewatchCount = entity.rewatchCount,
                            userNote = entity.userNote,
                            updatedAt = entity.updatedAt,
                        )
                    } else {
                        LibraryEntry(animeId = animeId, status = WatchStatus.PLANNED)
                    },
                    anime = animeEntity?.toUiAnime(),
                )
            }
        } else {
            val statusEntries = allEntries.filter { it.status == filter.status }
            val animeById = loadAnimeMap(statusEntries.map { it.animeId })
            statusEntries.map { entity ->
                val animeEntity = animeById[entity.animeId]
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
                        rewatchCount = entity.rewatchCount,
                        userNote = entity.userNote,
                        updatedAt = entity.updatedAt,
                    ),
                    anime = animeEntity?.toUiAnime(),
                )
            }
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
            selectedCollectionId = filter.collectionId,
            collections = collections,
            searchQuery = filter.query,
            sort = filter.sort,
            countsByStatus = counts,
            items = sorted,
            shikimoriAccount = sync.account,
            connectedTrackersCount = sync.connectedCount,
            pendingSyncCount = sync.pending,
            isSyncing = sync.syncing,
            syncMessage = sync.message,
        )
    }
        .flowOn(defaultDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = LibraryUiState(),
        )

    private suspend fun loadAnimeMap(ids: List<String>): Map<String, com.aninya.core.database.entity.AnimeEntity> {
        if (ids.isEmpty()) return emptyMap()
        return animeDao.getByIds(ids).associateBy { it.id }
    }

    fun selectStatus(status: WatchStatus) {
        selectedCollectionId.value = null
        selectedStatus.value = status
    }

    fun selectCollection(collectionId: Long?) {
        selectedCollectionId.value = if (selectedCollectionId.value == collectionId) null else collectionId
    }

    fun createCollection(name: String, emoji: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val id = collectionDao.insertCollection(
                UserCollectionEntity(name = trimmed, emoji = emoji.ifBlank { "📁" }),
            )
            selectedCollectionId.value = id
            syncMessage.value = "Создана коллекция «$trimmed»"
        }
    }

    fun deleteCollection(collectionId: Long) {
        viewModelScope.launch {
            collectionDao.deleteCollection(collectionId)
            if (selectedCollectionId.value == collectionId) {
                selectedCollectionId.value = null
            }
            syncMessage.value = "Коллекция удалена"
        }
    }

    fun selectSort(sort: LibrarySort) {
        sortOrder.value = sort
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
        ftsSearchJob?.cancel()
        if (query.isBlank()) {
            ftsMatchIds.value = null
            return
        }
        ftsSearchJob = viewModelScope.launch {
            val tokens = query.trim()
                .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
                .trim()
                .split(Regex("\\s+"))
                .filter { it.isNotBlank() && it.uppercase() !in FTS_RESERVED_OPERATORS }
            if (tokens.isEmpty()) {
                ftsMatchIds.value = null
            } else {
                val ftsQuery = tokens.joinToString(" ") { "$it*" }
                val ids = runCatching { animeDao.searchLibraryFtsIds(ftsQuery, limit = 500) }.getOrDefault(emptyList())
                ftsMatchIds.value = ids.toSet()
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
                rewatchCount = item.entry.rewatchCount,
                userNote = item.entry.userNote,
            )
        }
    }

    private fun com.aninya.core.database.entity.AnimeEntity.toUiAnime(): Anime = Anime(
        id = id,
        shikimoriId = shikimoriId,
        malId = malId,
        anilistId = anilistId,
        anilibertyId = anilibertyId,
        titleRu = titleRu,
        titleEn = titleEn,
        titleRomaji = titleRomaji,
        posterUrl = posterUrl,
        bannerUrl = bannerUrl,
        episodesTotal = episodesTotal,
        episodesAired = episodesAired,
        status = status,
        kind = kind,
        year = year,
        score = score,
    )

    private data class FilterSpec(
        val status: WatchStatus,
        val collectionId: Long?,
        val query: String,
        val sort: LibrarySort,
        val ftsIds: Set<String>?,
    )

    private data class SyncBannerState(
        val account: ShikimoriAccount?,
        val connectedCount: Int,
        val pending: Int,
        val syncing: Boolean,
        val message: String?,
    )

    companion object {
        private val FTS_RESERVED_OPERATORS = setOf("AND", "OR", "NOT", "NEAR")
    }
}
