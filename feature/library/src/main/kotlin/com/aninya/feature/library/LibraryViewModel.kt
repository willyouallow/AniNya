package com.aninya.feature.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.common.DefaultDispatcher
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.CollectionDao
import com.aninya.core.database.dao.CollectionWithCountRow
import com.aninya.core.database.dao.DownloadDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.entity.CollectionAnimeCrossRef
import com.aninya.core.database.entity.UserCollectionEntity
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.LibraryEntry
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.catalog.LocalFolderMediaManager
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class LibrarySort(val label: String) {
    RECENT("Недавние"),
    TITLE("По названию"),
    SCORE("По оценке"),
}

enum class LibrarySmartFilter(val label: String) {
    ALL("Все"),
    OFFLINE_DOWNLOADED("Офлайн"),
    PINNED("Закреплённые"),
    WITH_NOTES("С заметками"),
    STALE_30D("30+ дн. назад"),
}

data class LibraryItemUi(
    val entry: LibraryEntry,
    val anime: Anime?,
    val isPinned: Boolean = false,
    val hasDownloads: Boolean = false,
    val isLocalFolder: Boolean = false,
)

data class LibraryUiState(
    val selectedStatus: WatchStatus = WatchStatus.WATCHING,
    val selectedCollectionId: Long? = null,
    val smartFilter: LibrarySmartFilter = LibrarySmartFilter.ALL,
    val collections: List<CollectionWithCountRow> = emptyList(),
    val searchQuery: String = "",
    val sort: LibrarySort = LibrarySort.RECENT,
    val countsByStatus: Map<WatchStatus, Int> = emptyMap(),
    val items: List<LibraryItemUi> = emptyList(),
    val selectedAnimeIds: Set<String> = emptySet(),
    val shikimoriAccount: ShikimoriAccount? = null,
    val connectedTrackersCount: Int = 0,
    val pendingSyncCount: Int = 0,
    val isSyncing: Boolean = false,
    val syncMessage: String? = null,
) {
    val hasAnyConnectedTracker: Boolean get() = connectedTrackersCount > 0 || shikimoriAccount != null
    val isSelectionMode: Boolean get() = selectedAnimeIds.isNotEmpty()
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val libraryDao: LibraryDao,
    private val animeDao: AnimeDao,
    private val collectionDao: CollectionDao,
    private val downloadDao: DownloadDao,
    private val settingsRepository: SettingsRepository,
    private val localFolderMediaManager: LocalFolderMediaManager,
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
    @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val selectedStatus = MutableStateFlow(WatchStatus.WATCHING)
    private val selectedCollectionId = MutableStateFlow<Long?>(null)
    private val smartFilter = MutableStateFlow(LibrarySmartFilter.ALL)
    private val searchQuery = MutableStateFlow("")
    private val sortOrder = MutableStateFlow(LibrarySort.RECENT)
    private val ftsMatchIds = MutableStateFlow<Set<String>?>(null)
    private val selectedAnimeIds = MutableStateFlow<Set<String>>(emptySet())
    private val isSyncing = MutableStateFlow(false)
    private val syncMessage = MutableStateFlow<String?>(null)
    private var ftsSearchJob: Job? = null

    private val filterBaseState = combine(
        selectedStatus,
        selectedCollectionId,
        smartFilter,
        searchQuery,
        sortOrder,
    ) { status, colId, smart, query, sort ->
        FilterBase(status, colId, smart, query, sort)
    }

    private val filterState = combine(
        filterBaseState,
        ftsMatchIds,
        selectedAnimeIds,
    ) { base, ftsIds, selected ->
        FilterSpec(base.status, base.collectionId, base.smartFilter, base.query, base.sort, ftsIds, selected)
    }

    private val selectedCollectionAnimeIds = selectedCollectionId.flatMapLatest { colId ->
        if (colId == null) flowOf(emptyList())
        else collectionDao.observeAnimeIdsInCollection(colId)
    }

    private val collectionsAndMetaState = combine(
        collectionDao.observeAllWithCounts(),
        selectedCollectionAnimeIds,
        settingsRepository.userPreferences.map { it.pinnedAnimeIds },
        downloadDao.observeAll().map { list ->
            list.asSequence()
                .filter { it.status == DownloadStatus.COMPLETED }
                .map { it.animeId }
                .toSet()
        },
    ) { cols, colAnimeIds, pinnedIds, downloadedIds ->
        CollectionsAndMeta(cols, colAnimeIds, pinnedIds, downloadedIds)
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
        collectionsAndMetaState,
    ) { allEntries, filter, sync, meta ->
        val counts = WatchStatus.entries.associateWith { st ->
            allEntries.count { it.status == st }
        }
        val entryByAnimeId = allEntries.associateBy { it.animeId }

        val resolved: List<LibraryItemUi> = if (filter.collectionId != null) {
            val animeById = loadAnimeMap(meta.colAnimeIds)
            meta.colAnimeIds.map { animeId ->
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
                    isPinned = animeId in meta.pinnedIds,
                    hasDownloads = animeId in meta.downloadedIds,
                    isLocalFolder = animeId.startsWith("local_folder:"),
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
                    isPinned = entity.animeId in meta.pinnedIds,
                    hasDownloads = entity.animeId in meta.downloadedIds,
                    isLocalFolder = entity.animeId.startsWith("local_folder:"),
                )
            }
        }

        val nowMs = System.currentTimeMillis()
        val smartFiltered = when (filter.smartFilter) {
            LibrarySmartFilter.ALL -> resolved
            LibrarySmartFilter.OFFLINE_DOWNLOADED -> resolved.filter { it.hasDownloads || it.isLocalFolder }
            LibrarySmartFilter.PINNED -> resolved.filter { it.isPinned }
            LibrarySmartFilter.WITH_NOTES -> resolved.filter { !it.entry.userNote.isNullOrBlank() }
            LibrarySmartFilter.STALE_30D -> resolved.filter {
                it.entry.updatedAt > 0L && (nowMs - it.entry.updatedAt) >= THIRTY_DAYS_MS
            }
        }

        val filtered = if (filter.query.isBlank()) {
            smartFiltered
        } else {
            val q = filter.query.trim()
            val fts = filter.ftsIds
            smartFiltered.filter { item ->
                (fts != null && item.entry.animeId in fts) ||
                    (item.anime?.titleRu?.contains(q, ignoreCase = true) == true) ||
                    (item.anime?.titleEn?.contains(q, ignoreCase = true) == true) ||
                    (item.entry.preferredVoiceover?.contains(q, ignoreCase = true) == true) ||
                    (item.entry.userNote?.contains(q, ignoreCase = true) == true)
            }
        }

        val secondaryComparator: Comparator<LibraryItemUi> = when (filter.sort) {
            LibrarySort.RECENT -> compareByDescending { it.entry.updatedAt }
            LibrarySort.TITLE -> compareBy { (it.anime?.titleRu ?: it.entry.animeId).lowercase() }
            LibrarySort.SCORE -> compareByDescending {
                it.entry.score.takeIf { s -> s > 0 }?.toFloat() ?: it.anime?.score ?: 0f
            }
        }
        val sorted = filtered.sortedWith(
            compareByDescending<LibraryItemUi> { it.isPinned }.then(secondaryComparator),
        )

        LibraryUiState(
            selectedStatus = filter.status,
            selectedCollectionId = filter.collectionId,
            smartFilter = filter.smartFilter,
            collections = meta.collections,
            searchQuery = filter.query,
            sort = filter.sort,
            countsByStatus = counts,
            items = sorted,
            selectedAnimeIds = filter.selectedIds,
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
        clearSelection()
    }

    fun selectSmartFilter(filter: LibrarySmartFilter) {
        smartFilter.value = if (smartFilter.value == filter && filter != LibrarySmartFilter.ALL) {
            LibrarySmartFilter.ALL
        } else {
            filter
        }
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

    fun togglePin(animeId: String) {
        viewModelScope.launch {
            settingsRepository.togglePinnedAnime(animeId)
        }
    }

    fun toggleSelectItem(animeId: String) {
        selectedAnimeIds.update { cur ->
            if (animeId in cur) cur - animeId else cur + animeId
        }
    }

    fun selectAllVisible() {
        val visibleIds = uiState.value.items.map { it.entry.animeId }.toSet()
        selectedAnimeIds.value = visibleIds
    }

    fun clearSelection() {
        selectedAnimeIds.value = emptySet()
    }

    fun clearSyncMessage() {
        syncMessage.value = null
    }

    fun batchChangeStatus(newStatus: WatchStatus) {
        val ids = selectedAnimeIds.value.toList()
        if (ids.isEmpty()) return
        val itemsById = uiState.value.items.associateBy { it.entry.animeId }
        clearSelection()
        viewModelScope.launch {
            var updated = 0
            ids.forEach { animeId ->
                val item = itemsById[animeId]
                val anime = item?.anime
                if (anime != null) {
                    catalogRepository.setWatchStatus(anime, newStatus)
                    multiTrackerSyncCoordinator.enqueueRateUpsertAll(
                        animeId = anime.id,
                        shikimoriId = anime.shikimoriId ?: anime.malId,
                        malId = anime.malId ?: anime.shikimoriId,
                        anilistId = anime.anilistId,
                        status = newStatus,
                        episodes = item.entry.watchedEpisodesCount,
                        score = item.entry.score,
                        rewatchCount = item.entry.rewatchCount,
                        userNote = item.entry.userNote,
                    )
                    updated++
                }
            }
            syncMessage.value = "Статус обновлён для $updated тайтл."
        }
    }

    fun batchAddToCollection(collectionId: Long) {
        val ids = selectedAnimeIds.value.toList()
        if (ids.isEmpty()) return
        clearSelection()
        viewModelScope.launch {
            val refs = ids.map { animeId ->
                CollectionAnimeCrossRef(collectionId = collectionId, animeId = animeId)
            }
            collectionDao.addAnimeRefsToCollections(refs)
            syncMessage.value = "Добавлено в коллекцию: ${ids.size}"
        }
    }

    fun batchTogglePin() {
        val ids = selectedAnimeIds.value.toList()
        if (ids.isEmpty()) return
        clearSelection()
        viewModelScope.launch {
            ids.forEach { settingsRepository.togglePinnedAnime(it) }
            syncMessage.value = "Закрепление обновлено (${ids.size})"
        }
    }

    fun batchDeleteFromLibrary() {
        val ids = selectedAnimeIds.value.toList()
        if (ids.isEmpty()) return
        clearSelection()
        viewModelScope.launch {
            ids.forEach { libraryDao.delete(it) }
            syncMessage.value = "Удалено из библиотеки: ${ids.size}"
        }
    }

    fun importLocalFolder(treeUri: Uri, onImported: (String) -> Unit) {
        viewModelScope.launch {
            when (val res = localFolderMediaManager.importLocalFolderSeries(treeUri)) {
                is AppResult.Success -> {
                    syncMessage.value = "Локальная папка добавлена в библиотеку"
                    onImported(res.data)
                }
                is AppResult.Error -> {
                    syncMessage.value = res.error.message
                }
            }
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

    private data class FilterBase(
        val status: WatchStatus,
        val collectionId: Long?,
        val smartFilter: LibrarySmartFilter,
        val query: String,
        val sort: LibrarySort,
    )

    private data class FilterSpec(
        val status: WatchStatus,
        val collectionId: Long?,
        val smartFilter: LibrarySmartFilter,
        val query: String,
        val sort: LibrarySort,
        val ftsIds: Set<String>?,
        val selectedIds: Set<String>,
    )

    private data class CollectionsAndMeta(
        val collections: List<CollectionWithCountRow>,
        val colAnimeIds: List<String>,
        val pinnedIds: Set<String>,
        val downloadedIds: Set<String>,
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
        private const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1000L
    }
}

