package com.aninya.feature.details

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.episodeOrder
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.CollectionDao
import com.aninya.core.database.dao.CollectionWithCountRow
import com.aninya.core.database.entity.CollectionAnimeCrossRef
import com.aninya.core.database.entity.UserCollectionEntity
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.Episode
import com.aninya.core.model.EpisodeProgress
import com.aninya.core.model.LibraryEntry
import com.aninya.core.model.VoiceoverOption
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.AnimeRichExtras
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.catalog.EpisodeMetadataEnricher
import com.aninya.data.catalog.ProviderSummary
import com.aninya.data.download.DownloadRepository
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import com.aninya.data.tracker.ShikimoriClient
import com.aninya.data.tracker.ShikimoriComment
import com.aninya.data.tracker.ShikimoriSyncRepository
import com.aninya.provider.api.ProviderSearchHit
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.aninya.core.database.entity.DownloadEntryEntity
import javax.inject.Inject

enum class DetailsTab(private val titleRes: Int) {
    EPISODES(TextRes.string.aninya_episodes_460),
    OVERVIEW(TextRes.string.aninya_overview),
    REVIEWS(TextRes.string.aninya_comments);

    val title: String get() = appText(titleRes)
}

data class UnifiedVoiceoverChoice(
    val providerId: String,
    val providerName: String,
    val studioName: String,
    val episodesCount: Int = 0,
    val isBuiltIn: Boolean = providerId == "aniliberty",
)

data class DetailsUiState(
    val isLoading: Boolean = true,
    val isSwitchingSource: Boolean = false,
    val isScanningVoiceovers: Boolean = false,
    val error: String? = null,
    val sourceError: String? = null,
    val actionMessage: String? = null,
    val anime: Anime? = null,
    val richExtras: AnimeRichExtras = AnimeRichExtras(),
    val isLoadingExtras: Boolean = false,
    val availableProviders: List<ProviderSummary> = emptyList(),
    val unifiedVoiceovers: List<UnifiedVoiceoverChoice> = emptyList(),
    val favoriteStudio: String? = null,
    val selectedProviderId: String = "aniliberty",
    val matchedRemoteTitle: String? = null,
    val isManualMapping: Boolean = false,
    val episodes: List<Episode> = emptyList(),
    val voiceovers: List<VoiceoverOption> = emptyList(),
    val selectedVoiceover: String = "AniLiberty",
    val progressByEpisode: Map<Int, EpisodeProgress> = emptyMap(),
    val downloads: List<DownloadEntryEntity> = emptyList(),
    val libraryEntry: LibraryEntry? = null,
    val selectedTab: DetailsTab = DetailsTab.EPISODES,
    val dynamicPosterThemeEnabled: Boolean = true,
    val oledDarkMode: Boolean = true,
    val antiSpoilerMode: Boolean = false,
    val seedColorArgb: Int? = null,
    // Пользовательские коллекции
    val collections: List<CollectionWithCountRow> = emptyList(),
    val animeCollectionIds: Set<Long> = emptySet(),
    // Состояние диалога «Привязать вручную»
    val manualBindSearching: Boolean = false,
    val manualBindHits: List<ProviderSearchHit> = emptyList(),
    val manualBindError: String? = null,
    // Комментарии Shikimori
    val commentsTopicId: Long? = null,
    val comments: List<ShikimoriComment> = emptyList(),
    val commentsPage: Int = 0,
    val commentsHasMore: Boolean = false,
    val isLoadingComments: Boolean = false,
    val isPostingComment: Boolean = false,
    val commentsError: String? = null,
    val isShikimoriSignedIn: Boolean = false,
) {
    val downloadStatusByEpisode: Map<Int, DownloadStatus> by lazy {
        downloads.filter {
            it.providerId == selectedProviderId && it.voiceover.equals(selectedVoiceover, ignoreCase = true)
        }.groupBy { it.episodeNumber }.mapValues { (_, entries) ->
            if (entries.any { it.status == DownloadStatus.COMPLETED }) DownloadStatus.COMPLETED
            else entries.maxBy { it.updatedAt }.status
        }
    }

    val nextEpisodeToWatch: Int
        get() {
            if (episodes.isEmpty()) return 1
            val inProgress = progressByEpisode.values
                .filter { (!it.isWatched || it.rewatching) && it.positionMs > 0L &&
                    episodes.any { ep -> ep.number == it.episodeNumber } }
                .maxByOrNull { it.watchedAt }
            if (inProgress != null) return inProgress.episodeNumber
            val lastWatched = progressByEpisode.values
                .filter { it.isWatched }
                .maxOfOrNull { it.episodeNumber.episodeOrder() }
            return if (lastWatched != null) {
                episodes.firstOrNull { it.number.episodeOrder() > lastWatched }?.number ?: episodes.last().number
            } else {
                episodes.first().number
            }
        }

    val isExternalProviderSelected: Boolean
        get() = selectedProviderId != "aniliberty"

    val hasExternalExtensions: Boolean
        get() = availableProviders.any { !it.isBuiltIn }
}

@HiltViewModel
class DetailsViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val settingsRepository: SettingsRepository,
    private val shikimoriClient: ShikimoriClient,
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
    private val downloadRepository: DownloadRepository,
    private val collectionDao: CollectionDao,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailsUiState())
    val uiState: StateFlow<DetailsUiState> = _uiState.asStateFlow()

    private var loadedAnimeId: String? = null
    private var loadJob: Job? = null
    private var observeJob: Job? = null
    private var sourceJob: Job? = null
    private var scanVoiceoversJob: Job? = null
    private var richExtrasJob: Job? = null
    private var userManuallyPickedVoiceover: Boolean = false
    private var voiceoverPriorityOrder: List<String> = emptyList()
    private var scannedExternalProviderIds: Set<String> = emptySet()
    private var builtInEpisodesByNumber: Map<Int, Episode> = emptyMap()
    private var rawCurrentSourceEpisodes: List<Episode> = emptyList()

    private fun observeAnime(animeId: String) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            val baseFlow = combine(
                catalogRepository.observeEpisodeProgress(animeId),
                catalogRepository.observeLibraryEntry(animeId),
                settingsRepository.userPreferences,
                catalogRepository.observeAvailableProviders(),
                shikimoriSyncRepository.account,
            ) { progress, libEntry, prefs, providers, account ->
                ObservedBundle(
                    progress = progress,
                    libEntry = libEntry,
                    dynamicPoster = prefs.dynamicPosterTheme,
                    oled = prefs.oledDarkMode,
                    antiSpoiler = prefs.antiSpoilerMode,
                    voiceoverPriority = prefs.voiceoverPriority,
                    providers = providers,
                    isSignedIn = account != null,
                )
            }
            val collectionsFlow = combine(
                collectionDao.observeAllWithCounts(),
                collectionDao.observeCollectionIdsForAnime(animeId),
            ) { allCols, linkedIds ->
                allCols to linkedIds.toSet()
            }
            combine(
                baseFlow,
                downloadRepository.observeDownloadsForAnime(animeId),
                collectionsFlow,
            ) { obs, downloads, colsPair ->
                Triple(obs, downloads, colsPair)
            }.collect { (obs, dlMap, colsPair) ->
                voiceoverPriorityOrder = obs.voiceoverPriority
                _uiState.update { st ->
                    st.copy(
                        progressByEpisode = obs.progress,
                        downloads = dlMap,
                        libraryEntry = obs.libEntry,
                        dynamicPosterThemeEnabled = obs.dynamicPoster,
                        oledDarkMode = obs.oled,
                        antiSpoilerMode = obs.antiSpoiler,
                        favoriteStudio = obs.voiceoverPriority.firstOrNull(),
                        availableProviders = obs.providers,
                        unifiedVoiceovers = sortUnifiedVoiceovers(st.unifiedVoiceovers, obs.voiceoverPriority),
                        isShikimoriSignedIn = obs.isSignedIn,
                        collections = colsPair.first,
                        animeCollectionIds = colsPair.second,
                    )
                }
                val loadedAnime = _uiState.value.anime
                val externalNow = obs.providers.filter { !it.isBuiltIn }
                val externalIds = externalNow.map { it.id }.toSet()
                if (!_uiState.value.isLoading && loadedAnime != null && externalNow.isNotEmpty() && externalIds != scannedExternalProviderIds) {
                    scannedExternalProviderIds = externalIds
                    val builtInOnly = _uiState.value.unifiedVoiceovers.filter { it.isBuiltIn }
                    scanAllExternalVoiceovers(
                        anime = loadedAnime,
                        externalProviders = externalNow,
                        builtInChoices = builtInOnly,
                        autoSwitchIfNeeded = !userManuallyPickedVoiceover,
                    )
                }
            }
        }
    }

    fun load(animeId: String) {
        if (loadedAnimeId == animeId && _uiState.value.anime != null) return
        loadedAnimeId = animeId
        userManuallyPickedVoiceover = false
        scannedExternalProviderIds = emptySet()
        builtInEpisodesByNumber = emptyMap()
        rawCurrentSourceEpisodes = emptyList()
        richExtrasJob?.cancel()

        loadJob?.cancel()
        sourceJob?.cancel()
        scanVoiceoversJob?.cancel()
        _uiState.value = DetailsUiState()
        observeJob?.cancel()
        loadJob = viewModelScope.launch {
            val cachedAnime = catalogRepository.cachedAnime(animeId)
            currentCoroutineContext().ensureActive()
            val observedId = cachedAnime?.id ?: animeId
            observeAnime(observedId)
            cachedAnime?.let { cached ->
                currentCoroutineContext().ensureActive()
                _uiState.update { it.copy(anime = cached, seedColorArgb = cached.seedColorArgb ?: it.seedColorArgb) }
            }
            val res = catalogRepository.loadAnimeDetails(animeId)
            currentCoroutineContext().ensureActive()
            when (res) {
                is AppResult.Success -> {
                    val bundle = res.data
                    if (bundle.anime.id != observedId) observeAnime(bundle.anime.id)
                    builtInEpisodesByNumber = bundle.episodes.associateBy { it.number }
                    rawCurrentSourceEpisodes = bundle.episodes
                    val noBuiltInEpisodes = bundle.episodes.isEmpty()
                    val currentProviders = catalogRepository.observeAvailableProviders().first()
                    val externalProviders = currentProviders.filter { !it.isBuiltIn }
                    val builtInChoices = if (bundle.episodes.isNotEmpty()) {
                        bundle.voiceovers.map { vo ->
                            UnifiedVoiceoverChoice(
                                providerId = "aniliberty",
                                providerName = "AniLiberty",
                                studioName = vo.studioName,
                                episodesCount = bundle.episodes.size,
                                isBuiltIn = true,
                            )
                        }
                    } else {
                        emptyList()
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            anime = bundle.anime,
                            selectedProviderId = "aniliberty",
                            matchedRemoteTitle = if (noBuiltInEpisodes) null else bundle.anime.titleRu,
                            isManualMapping = false,
                            episodes = enrichEpisodes(bundle.episodes, it.richExtras),
                            voiceovers = bundle.voiceovers,
                            unifiedVoiceovers = builtInChoices,
                            selectedVoiceover = bundle.voiceovers.firstOrNull()?.studioName ?: "AniLiberty",
                            seedColorArgb = bundle.anime.seedColorArgb ?: it.seedColorArgb,
                            sourceError = if (noBuiltInEpisodes && externalProviders.isEmpty()) {
                                appText(TextRes.string.aninya_this_title_is_unavailable_on_aniliberty_select)
                            } else null,
                        )
                    }
                    if (externalProviders.isNotEmpty()) {
                        scannedExternalProviderIds = externalProviders.map { it.id }.toSet()
                        scanAllExternalVoiceovers(
                            anime = bundle.anime,
                            externalProviders = externalProviders,
                            builtInChoices = builtInChoices,
                            autoSwitchIfNeeded = true,
                        )
                    }
                    loadRichExtras(bundle.anime)
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(isLoading = false, error = res.error.message, sourceError = res.error.message)
                    }
                }
            }
        }
    }

    private fun scanAllExternalVoiceovers(
        anime: Anime,
        externalProviders: List<ProviderSummary>,
        builtInChoices: List<UnifiedVoiceoverChoice>,
        autoSwitchIfNeeded: Boolean,
    ) {
        scanVoiceoversJob?.cancel()
        scanVoiceoversJob = viewModelScope.launch {
            _uiState.update { it.copy(isScanningVoiceovers = true) }
            val discovered = mutableMapOf<String, List<UnifiedVoiceoverChoice>>()
            fun choices() = (builtInChoices + externalProviders.flatMap { discovered[it.id].orEmpty() })
                .distinctBy { it.providerId to it.studioName.lowercase() }
            coroutineScope {
                val permits = Semaphore(4)
                externalProviders.forEach { provider ->
                    launch {
                        val res = permits.withPermit {
                            withTimeoutOrNull(8_000L) { catalogRepository.loadProviderSource(anime, provider.id) }
                        }
                        currentCoroutineContext().ensureActive()
                        if (res is AppResult.Success && res.data.episodes.isNotEmpty()) {
                            val src = res.data
                            val studios = src.voiceovers.ifEmpty {
                                listOf(
                                    VoiceoverOption(
                                        studioName = src.providerName,
                                        providerId = provider.id,
                                        rawLabel = src.providerName,
                                    ),
                                )
                            }
                            discovered[provider.id] = studios.map { vo ->
                                UnifiedVoiceoverChoice(
                                    providerId = provider.id,
                                    providerName = provider.displayName,
                                    studioName = vo.studioName,
                                    episodesCount = vo.episodesCount.takeIf { it > 0 } ?: src.episodes.size,
                                    isBuiltIn = false,
                                )
                            }
                            val partial = sortUnifiedVoiceovers(choices(), voiceoverPriorityOrder)
                            _uiState.update { it.copy(unifiedVoiceovers = partial) }
                        }
                    }
                }
            }

            val priority = settingsRepository.userPreferences.first().voiceoverPriority
            val merged = sortUnifiedVoiceovers(choices(), priority)
            _uiState.update {
                it.copy(
                    isScanningVoiceovers = false,
                    unifiedVoiceovers = merged,
                )
            }

            if (autoSwitchIfNeeded && !userManuallyPickedVoiceover && merged.isNotEmpty()) {
                val savedStudio = _uiState.value.libraryEntry?.preferredVoiceover
                val preferred = savedStudio?.let { saved ->
                    merged.firstOrNull { it.studioName.equals(saved, ignoreCase = true) }
                } ?: merged.first()
                val cur = _uiState.value
                val shouldSwitch = cur.episodes.isEmpty() ||
                    preferred.providerId != cur.selectedProviderId ||
                    !preferred.studioName.equals(cur.selectedVoiceover, ignoreCase = true)
                if (shouldSwitch) {
                    selectUnifiedVoiceover(preferred, isAuto = true)
                }
            }
        }
    }

    private fun sortUnifiedVoiceovers(
        list: List<UnifiedVoiceoverChoice>,
        priority: List<String>,
    ): List<UnifiedVoiceoverChoice> {
        if (list.size <= 1) return list
        fun rank(studio: String): Int {
            val norm = studio.lowercase().replace(" ", "")
            val idx = priority.indexOfFirst { pref ->
                val p = pref.lowercase().replace(" ", "")
                p.isNotBlank() && (norm.contains(p) || p.contains(norm))
            }
            return if (idx >= 0) idx else Int.MAX_VALUE
        }
        return list.sortedWith(
            compareBy<UnifiedVoiceoverChoice> { rank(it.studioName) }
                .thenByDescending { it.episodesCount }
                .thenByDescending { it.isBuiltIn },
        )
    }

    private fun loadRichExtras(anime: Anime) {
        richExtrasJob?.cancel()
        richExtrasJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingExtras = true) }
            val extras = runCatching { catalogRepository.loadAnimeRichExtras(anime) }
                .getOrDefault(AnimeRichExtras())
            if (loadedAnimeId != anime.id) return@launch
            _uiState.update { st ->
                st.copy(
                    richExtras = extras,
                    isLoadingExtras = false,
                    episodes = enrichEpisodes(rawCurrentSourceEpisodes, extras),
                )
            }
        }
    }

    private fun enrichEpisodes(
        rawEpisodes: List<Episode>,
        extras: AnimeRichExtras,
    ): List<Episode> = EpisodeMetadataEnricher.enrich(
        episodes = rawEpisodes,
        builtInByNumber = builtInEpisodesByNumber,
        extras = extras,
    )

    fun clearActionMessage() {
        _uiState.update { it.copy(actionMessage = null) }
    }

    fun toggleAntiSpoilerMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAntiSpoilerMode(enabled)
        }
    }

    fun downloadEpisode(episodeNumber: Int) {
        val st = _uiState.value
        val anime = st.anime ?: return
        viewModelScope.launch {
            val res = downloadRepository.enqueueEpisodeDownload(
                anime = anime,
                episodeNumber = episodeNumber,
                providerId = st.selectedProviderId,
                voiceover = st.selectedVoiceover,
                wifiOnly = false,
            )
            if (res is AppResult.Error) {
                _uiState.update { it.copy(sourceError = res.error.message) }
            }
        }
    }

    fun downloadAllRemainingEpisodes() {
        val st = _uiState.value
        val anime = st.anime ?: return
        val targets = st.episodes.filter { ep ->
            val dl = st.downloadStatusByEpisode[ep.number]
            dl != DownloadStatus.COMPLETED && dl != DownloadStatus.DOWNLOADING && dl != DownloadStatus.QUEUED
        }
        if (targets.isEmpty()) {
            _uiState.update { it.copy(actionMessage = appText(TextRes.string.aninya_all_episodes_are_downloaded_or_queued)) }
            return
        }
        viewModelScope.launch {
            var queued = 0
            for (ep in targets) {
                val res = downloadRepository.enqueueEpisodeDownload(
                    anime = anime,
                    episodeNumber = ep.number,
                    providerId = st.selectedProviderId,
                    voiceover = st.selectedVoiceover,
                    wifiOnly = false,
                )
                if (res is AppResult.Success) queued++
            }
            _uiState.update {
                it.copy(actionMessage = appText(TextRes.string.aninya_queued_episodes_for_download, queued))
            }
        }
    }

    fun markWatchedUpTo(episodeNumber: Int) {
        val st = _uiState.value
        val anime = st.anime ?: return
        val targetEp = episodeNumber.takeIf { it > 0 } ?: return
        viewModelScope.launch {
            val total = anime.episodesTotal
            val nextStatus = when {
                total != null && targetEp >= total -> WatchStatus.COMPLETED
                st.libraryEntry == null || st.libraryEntry.status == WatchStatus.PLANNED -> WatchStatus.WATCHING
                else -> st.libraryEntry.status
            }
            val score = st.libraryEntry?.score ?: 0
            multiTrackerSyncCoordinator.updateLibrary(
                anime = anime,
                status = nextStatus,
                score = score,
                watchedEpisodes = targetEp,
                markThrough = targetEp,
                preferredProviderId = st.selectedProviderId,
                preferredVoiceover = st.selectedVoiceover,
            )
            _uiState.update {
                it.copy(actionMessage = appText(TextRes.string.aninya_marked_through_episode_as_watched, targetEp))
            }
        }
    }

    fun toggleCollection(collectionId: Long) {
        val animeId = _uiState.value.anime?.id ?: return
        val isIn = collectionId in _uiState.value.animeCollectionIds
        viewModelScope.launch {
            if (isIn) {
                collectionDao.removeAnimeFromCollection(collectionId, animeId)
            } else {
                collectionDao.addAnimeToCollection(
                    CollectionAnimeCrossRef(collectionId = collectionId, animeId = animeId),
                )
            }
        }
    }

    fun createCollectionAndAdd(name: String, emoji: String) {
        val trimmed = name.trim()
        val animeId = _uiState.value.anime?.id ?: return
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val id = collectionDao.insertCollection(
                UserCollectionEntity(name = trimmed, emoji = emoji.ifBlank { "📁" }),
            )
            collectionDao.addAnimeToCollection(
                CollectionAnimeCrossRef(collectionId = id, animeId = animeId),
            )
            _uiState.update { it.copy(actionMessage = appText(TextRes.string.aninya_added_to, trimmed)) }
        }
    }

    fun selectTab(tab: DetailsTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == DetailsTab.REVIEWS && _uiState.value.comments.isEmpty() && !_uiState.value.isLoadingComments) {
            loadComments(reset = true)
        }
    }

    fun loadComments(reset: Boolean = false) {
        val shikiId = _uiState.value.anime?.shikimoriId
        if (shikiId == null || shikiId <= 0L) {
            _uiState.update { it.copy(commentsError = appText(TextRes.string.aninya_no_shikimori_id_is_linked_to_this)) }
            return
        }
        val nextPage = if (reset) 1 else _uiState.value.commentsPage + 1
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingComments = true, commentsError = null) }
            when (val res = shikimoriClient.fetchAnimeComments(shikiId, page = nextPage)) {
                is AppResult.Success -> {
                    val pageData = res.data
                    _uiState.update { st ->
                        val merged = if (reset) pageData.comments else (st.comments + pageData.comments).distinctBy { it.id }
                        st.copy(
                            isLoadingComments = false,
                            commentsTopicId = pageData.topicId ?: st.commentsTopicId,
                            comments = merged,
                            commentsPage = nextPage,
                            commentsHasMore = pageData.hasMore,
                            commentsError = if (merged.isEmpty()) appText(TextRes.string.aninya_no_comments_yet) else null,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(isLoadingComments = false, commentsError = res.error.message) }
                }
            }
        }
    }

    fun postComment(body: String) {
        val topicId = _uiState.value.commentsTopicId ?: return
        if (body.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isPostingComment = true, commentsError = null) }
            when (val res = shikimoriClient.postComment(topicId, body)) {
                is AppResult.Success -> {
                    _uiState.update { it.copy(isPostingComment = false) }
                    loadComments(reset = true)
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(isPostingComment = false, commentsError = res.error.message) }
                }
            }
        }
    }

    fun selectUnifiedVoiceover(
        choice: UnifiedVoiceoverChoice,
        isAuto: Boolean = false,
    ) {
        if (!isAuto) userManuallyPickedVoiceover = true
        val st = _uiState.value
        val anime = st.anime ?: return
        if (choice.providerId == st.selectedProviderId && st.sourceError == null && st.episodes.isNotEmpty()) {
            selectVoiceover(choice.studioName)
            return
        }
        sourceJob?.cancel()
        sourceJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    selectedProviderId = choice.providerId,
                    selectedVoiceover = choice.studioName,
                    isSwitchingSource = true,
                    sourceError = null,
                )
            }
            when (val res = catalogRepository.loadProviderSource(anime, choice.providerId, preferredVoiceover = choice.studioName)) {
                is AppResult.Success -> {
                    val src = res.data
                    rawCurrentSourceEpisodes = src.episodes
                    _uiState.update {
                        it.copy(
                            isSwitchingSource = false,
                            sourceError = null,
                            matchedRemoteTitle = src.matchedRemoteTitle,
                            isManualMapping = src.isManualMapping,
                            episodes = enrichEpisodes(src.episodes, it.richExtras),
                            voiceovers = src.voiceovers,
                            selectedVoiceover = choice.studioName,
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isSwitchingSource = false,
                            sourceError = res.error.message,
                        )
                    }
                }
            }
        }
    }

    fun pinFavoriteStudio(studioName: String) {
        val trimmed = studioName.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val current = settingsRepository.userPreferences.first().voiceoverPriority
            val updated = buildList {
                add(trimmed)
                addAll(current.filterNot { it.equals(trimmed, ignoreCase = true) })
            }
            settingsRepository.setVoiceoverPriority(updated)
            _uiState.update {
                it.copy(actionMessage = appText(TextRes.string.aninya_is_now_your_preferred_dub, trimmed))
            }
        }
    }

    fun selectProvider(providerId: String) {
        userManuallyPickedVoiceover = true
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
                    rawCurrentSourceEpisodes = src.episodes
                    _uiState.update { st ->
                        val newChoices = if (src.episodes.isNotEmpty()) {
                            val studios = src.voiceovers.ifEmpty {
                                listOf(
                                    VoiceoverOption(
                                        studioName = src.providerName,
                                        providerId = providerId,
                                        rawLabel = src.providerName,
                                    ),
                                )
                            }
                            studios.map { vo ->
                                UnifiedVoiceoverChoice(
                                    providerId = providerId,
                                    providerName = src.providerName,
                                    studioName = vo.studioName,
                                    episodesCount = vo.episodesCount.takeIf { it > 0 } ?: src.episodes.size,
                                    isBuiltIn = providerId == "aniliberty",
                                )
                            }
                        } else {
                            emptyList()
                        }
                        val merged = sortUnifiedVoiceovers(
                            (st.unifiedVoiceovers.filterNot { it.providerId == providerId } + newChoices)
                                .distinctBy { "${it.providerId}|${it.studioName.lowercase()}" },
                            voiceoverPriorityOrder,
                        )
                        st.copy(
                            isSwitchingSource = false,
                            sourceError = null,
                            matchedRemoteTitle = src.matchedRemoteTitle,
                            isManualMapping = src.isManualMapping,
                            episodes = enrichEpisodes(src.episodes, st.richExtras),
                            voiceovers = src.voiceovers,
                            unifiedVoiceovers = merged,
                            selectedVoiceover = src.voiceovers.firstOrNull()?.studioName ?: src.providerName,
                        )
                    }
                }
                is AppResult.Error -> {
                    rawCurrentSourceEpisodes = emptyList()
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
        userManuallyPickedVoiceover = true
        val st = _uiState.value
        val anime = st.anime ?: return
        _uiState.update { it.copy(selectedVoiceover = studio) }
        if (st.selectedProviderId != "aniliberty") {
            sourceJob?.cancel()
            sourceJob = viewModelScope.launch {
                val res = catalogRepository.loadProviderSource(anime, st.selectedProviderId, preferredVoiceover = studio)
                if (res is AppResult.Success) {
                    rawCurrentSourceEpisodes = res.data.episodes
                    _uiState.update { it.copy(episodes = enrichEpisodes(res.data.episodes, it.richExtras)) }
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
                            manualBindError = if (res.data.isEmpty()) appText(TextRes.string.aninya_no_results) else null,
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
            multiTrackerSyncCoordinator.updateLibrary(
                anime = anime, status = status,
                preferredProviderId = st.selectedProviderId, preferredVoiceover = st.selectedVoiceover,
            )
        }
    }

    fun updateRatingAndEpisodes(
        status: WatchStatus,
        score: Int,
        watchedEpisodes: Int,
    ) {
        val st = _uiState.value
        val anime = st.anime ?: return
        viewModelScope.launch {
            multiTrackerSyncCoordinator.updateLibrary(
                anime = anime,
                status = status,
                score = score,
                watchedEpisodes = watchedEpisodes,
                preferredProviderId = st.selectedProviderId,
                preferredVoiceover = st.selectedVoiceover,
            )
        }
    }

    private data class ObservedBundle(
        val progress: Map<Int, EpisodeProgress>,
        val libEntry: LibraryEntry?,
        val dynamicPoster: Boolean,
        val oled: Boolean,
        val antiSpoiler: Boolean,
        val voiceoverPriority: List<String>,
        val providers: List<ProviderSummary>,
        val isSignedIn: Boolean,
    )
}
