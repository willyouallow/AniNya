package com.aninya.feature.details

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
import com.aninya.core.model.ThemePalette
import com.aninya.core.model.VoiceoverOption
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.AnimeRichExtras
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.catalog.EpisodeMetadataEnricher
import com.aninya.data.catalog.ProviderSourceBundle
import com.aninya.data.catalog.ProviderSummary
import com.aninya.data.download.DownloadRepository
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import com.aninya.data.tracker.ShikimoriClient
import com.aninya.data.tracker.ShikimoriComment
import com.aninya.data.tracker.ShikimoriSyncRepository
import com.aninya.provider.api.ProviderSearchHit
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

enum class DetailsTab(val title: String) {
    EPISODES("Серии"),
    OVERVIEW("Обзор"),
    REVIEWS("Комментарии"),
}

data class UnifiedVoiceoverChoice(
    val providerId: String,
    val providerName: String,
    val studioName: String,
    val episodesCount: Int = 0,
    val isBuiltIn: Boolean = providerId == "aniliberty",
)

data class FilmographySheetState(
    val title: String,
    val subtitle: String,
    val isLoading: Boolean = true,
    val items: List<Anime> = emptyList(),
    val error: String? = null,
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
    val downloadStatusByEpisode: Map<Int, DownloadStatus> = emptyMap(),
    val libraryEntry: LibraryEntry? = null,
    val selectedTab: DetailsTab = DetailsTab.EPISODES,
    val dynamicPosterThemeEnabled: Boolean = true,
    val themeMode: com.aninya.core.model.ThemeMode = com.aninya.core.model.ThemeMode.DARK,
    val dynamicSystemColor: Boolean = false,
    val oledDarkMode: Boolean = true,
    val trueAmoledBlack: Boolean = false,
    val themePalette: ThemePalette = ThemePalette.LAVENDER,
    val antiSpoilerMode: Boolean = false,
    val hideFillers: Boolean = false,
    val seedColorArgb: Int? = null,
    val relatedStatuses: Map<String, WatchStatus> = emptyMap(),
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
    val commentPostedSeq: Int = 0,
    val isShikimoriSignedIn: Boolean = false,
    // Фильмография студии / сэйю
    val filmographySheet: FilmographySheetState? = null,
) {
    val nextEpisodeToWatch: Int
        get() {
            if (episodes.isEmpty()) return 1
            val inProgress = progressByEpisode.values
                .filter { !it.isWatched && it.positionMs > 0L }
                .maxByOrNull { it.watchedAt }
            if (inProgress != null) return inProgress.episodeNumber
            val lastWatched = progressByEpisode.values
                .filter { it.isWatched }
                .maxOfOrNull { it.episodeNumber }
            return if (lastWatched != null) {
                episodes.firstOrNull { it.number > lastWatched }?.number ?: episodes.last().number
            } else {
                episodes.first().number
            }
        }

    val isExternalProviderSelected: Boolean
        get() = selectedProviderId != "aniliberty" && selectedProviderId != "local_folder"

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
    private val libraryDao: com.aninya.core.database.dao.LibraryDao,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailsUiState())
    val uiState: StateFlow<DetailsUiState> = _uiState.asStateFlow()

    private var loadedAnimeId: String? = null
    private var observedAnimeId: String? = null
    private var observeJob: Job? = null
    private var sourceJob: Job? = null
    private var scanVoiceoversJob: Job? = null
    private var richExtrasJob: Job? = null
    private var filmographyJob: Job? = null
    private var userManuallyPickedVoiceover: Boolean = false
    private var voiceoverPriorityOrder: List<String> = emptyList()
    private var scannedExternalProviderIds: Set<String> = emptySet()
    private var builtInEpisodesByNumber: Map<Int, Episode> = emptyMap()
    private var rawCurrentSourceEpisodes: List<Episode> = emptyList()

    fun load(animeId: String) {
        if (loadedAnimeId == animeId && _uiState.value.anime != null) return
        loadedAnimeId = animeId
        userManuallyPickedVoiceover = false
        scannedExternalProviderIds = emptySet()
        builtInEpisodesByNumber = emptyMap()
        rawCurrentSourceEpisodes = emptyList()
        richExtrasJob?.cancel()
        scanVoiceoversJob?.cancel()
        sourceJob?.cancel()

        startObserving(animeId)

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    error = null,
                    sourceError = null,
                    richExtras = AnimeRichExtras(),
                )
            }
            when (val res = catalogRepository.loadAnimeDetails(animeId)) {
                is AppResult.Success -> {
                    val bundle = res.data
                    val canonicalId = bundle.anime.id
                    if (canonicalId != observedAnimeId) {
                        loadedAnimeId = canonicalId
                        startObserving(canonicalId)
                    }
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
                    val isLocalFolder = bundle.anime.id.startsWith("local_folder:")
                    val defaultProvId = if (isLocalFolder) "local_folder" else "aniliberty"
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            anime = bundle.anime,
                            selectedProviderId = defaultProvId,
                            matchedRemoteTitle = if (noBuiltInEpisodes) null else bundle.anime.titleRu,
                            isManualMapping = isLocalFolder,
                            episodes = enrichEpisodes(bundle.episodes, it.richExtras),
                            voiceovers = bundle.voiceovers,
                            unifiedVoiceovers = builtInChoices,
                            selectedVoiceover = bundle.voiceovers.firstOrNull()?.studioName
                                ?: if (isLocalFolder) "Локальная папка" else "AniLiberty",
                            seedColorArgb = bundle.anime.seedColorArgb ?: it.seedColorArgb,
                            sourceError = if (!isLocalFolder && noBuiltInEpisodes && externalProviders.isEmpty()) {
                                "В AniLiberty этого релиза нет. Нажми «+ Ещё озвучки», чтобы подключить расширение Aniyomi с другими студиями."
                            } else null,
                        )
                    }
                    if (!isLocalFolder && externalProviders.isNotEmpty()) {
                        scannedExternalProviderIds = externalProviders.map { it.id }.toSet()
                        scanAllExternalVoiceovers(
                            anime = bundle.anime,
                            externalProviders = externalProviders,
                            builtInChoices = builtInChoices,
                            autoSwitchIfNeeded = true,
                        )
                    }
                    if (!isLocalFolder) {
                        loadRichExtras(bundle.anime)
                    }
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, error = res.error.message) }
                }
            }
        }
    }

    private fun startObserving(animeId: String) {
        observedAnimeId = animeId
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
                    themeMode = prefs.themeMode,
                    dynamicSystemColor = prefs.dynamicSystemColor,
                    oled = prefs.oledDarkMode,
                    trueAmoled = prefs.trueAmoledBlack,
                    themePalette = prefs.themePalette,
                    antiSpoiler = prefs.antiSpoilerMode,
                    hideFillers = prefs.hideFillers,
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
                Triple(obs, downloads.mapValues { it.value.status }, colsPair)
            }.collect { (obs, dlMap, colsPair) ->
                voiceoverPriorityOrder = obs.voiceoverPriority
                _uiState.update { st ->
                    st.copy(
                        progressByEpisode = obs.progress,
                        downloadStatusByEpisode = dlMap,
                        libraryEntry = obs.libEntry,
                        dynamicPosterThemeEnabled = obs.dynamicPoster,
                        themeMode = obs.themeMode,
                        dynamicSystemColor = obs.dynamicSystemColor,
                        oledDarkMode = obs.oled,
                        trueAmoledBlack = obs.trueAmoled,
                        themePalette = obs.themePalette,
                        antiSpoilerMode = obs.antiSpoiler,
                        hideFillers = obs.hideFillers,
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
                if (loadedAnime != null && externalNow.isNotEmpty() && externalIds != scannedExternalProviderIds) {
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

    private fun scanAllExternalVoiceovers(
        anime: Anime,
        externalProviders: List<ProviderSummary>,
        builtInChoices: List<UnifiedVoiceoverChoice>,
        autoSwitchIfNeeded: Boolean,
    ) {
        scanVoiceoversJob?.cancel()
        scanVoiceoversJob = viewModelScope.launch {
            _uiState.update { it.copy(isScanningVoiceovers = true) }
            val savedEntry = _uiState.value.libraryEntry
            val savedProviderId = savedEntry?.preferredProviderId
            val savedStudio = savedEntry?.preferredVoiceover

            val scannedPairs: List<Pair<ProviderSourceBundle?, List<UnifiedVoiceoverChoice>>> = coroutineScope {
                externalProviders.map { provider ->
                    async {
                        val prefVoice = if (provider.id == savedProviderId) savedStudio else null
                        val res = withTimeoutOrNull(8_000L) {
                            catalogRepository.loadProviderSource(anime, provider.id, preferredVoiceover = prefVoice)
                        }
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
                            val choices = studios.map { vo ->
                                UnifiedVoiceoverChoice(
                                    providerId = provider.id,
                                    providerName = provider.displayName,
                                    studioName = vo.studioName,
                                    episodesCount = vo.episodesCount.takeIf { it > 0 } ?: src.episodes.size,
                                    isBuiltIn = false,
                                )
                            }
                            src to choices
                        } else {
                            null to emptyList()
                        }
                    }
                }.awaitAll()
            }

            val bundlesByProvider = scannedPairs.mapNotNull { it.first }.associateBy { it.providerId }
            val discovered = scannedPairs.flatMap { it.second }

            val priority = settingsRepository.userPreferences.first().voiceoverPriority
            val merged = sortUnifiedVoiceovers(
                (builtInChoices + discovered).distinctBy { "${it.providerId}|${it.studioName.lowercase()}" },
                priority,
            )
            _uiState.update {
                it.copy(
                    isScanningVoiceovers = false,
                    unifiedVoiceovers = merged,
                )
            }

            if (autoSwitchIfNeeded && !userManuallyPickedVoiceover && merged.isNotEmpty()) {
                val latestEntry = _uiState.value.libraryEntry
                val prefProvider = latestEntry?.preferredProviderId
                val prefStudio = latestEntry?.preferredVoiceover

                val preferred = when {
                    !prefProvider.isNullOrBlank() && !prefStudio.isNullOrBlank() ->
                        merged.firstOrNull {
                            it.providerId == prefProvider && it.studioName.equals(prefStudio, ignoreCase = true)
                        } ?: merged.firstOrNull { it.providerId == prefProvider }
                            ?: merged.firstOrNull { it.studioName.equals(prefStudio, ignoreCase = true) }
                    !prefProvider.isNullOrBlank() ->
                        merged.firstOrNull { it.providerId == prefProvider }
                    !prefStudio.isNullOrBlank() ->
                        merged.firstOrNull { it.studioName.equals(prefStudio, ignoreCase = true) }
                    else -> null
                } ?: merged.first()

                val cur = _uiState.value
                val shouldSwitch = cur.episodes.isEmpty() ||
                    preferred.providerId != cur.selectedProviderId ||
                    !preferred.studioName.equals(cur.selectedVoiceover, ignoreCase = true)

                if (shouldSwitch) {
                    // Используем уже загруженный в ходе скана bundle, чтобы не делать повторный сетевой запрос!
                    val alreadyFetched = bundlesByProvider[preferred.providerId]
                    val canApplyDirectly = alreadyFetched != null && (
                        alreadyFetched.voiceovers.size <= 1 ||
                            alreadyFetched.voiceovers.firstOrNull()?.studioName.equals(preferred.studioName, ignoreCase = true) ||
                            (preferred.providerId == savedProviderId && preferred.studioName.equals(savedStudio, ignoreCase = true))
                        )
                    if (canApplyDirectly && alreadyFetched != null) {
                        rawCurrentSourceEpisodes = alreadyFetched.episodes
                        _uiState.update { st ->
                            st.copy(
                                selectedProviderId = alreadyFetched.providerId,
                                selectedVoiceover = preferred.studioName,
                                isSwitchingSource = false,
                                sourceError = null,
                                matchedRemoteTitle = alreadyFetched.matchedRemoteTitle,
                                isManualMapping = alreadyFetched.isManualMapping,
                                episodes = enrichEpisodes(alreadyFetched.episodes, st.richExtras),
                                voiceovers = alreadyFetched.voiceovers,
                            )
                        }
                    } else {
                        selectUnifiedVoiceover(preferred, isAuto = true)
                    }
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
            val relatedIds = (extras.related.map { it.anime.id } + extras.similar.map { it.id }).toSet()
            val statusMap = if (relatedIds.isNotEmpty()) {
                runCatching {
                    libraryDao.observeAll().first()
                        .asSequence()
                        .filter { it.animeId in relatedIds }
                        .associate { it.animeId to it.status }
                }.getOrDefault(emptyMap())
            } else {
                emptyMap()
            }
            _uiState.update { st ->
                st.copy(
                    richExtras = extras,
                    relatedStatuses = statusMap,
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

    fun toggleHideFillers(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHideFillers(enabled)
        }
    }

    fun openStudioFilmography(studioName: String) {
        val clean = studioName.trim()
        if (clean.isBlank()) return
        filmographyJob?.cancel()
        filmographyJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    filmographySheet = FilmographySheetState(
                        title = clean,
                        subtitle = "Студия • популярные тайтлы",
                        isLoading = true,
                    ),
                )
            }
            when (val res = catalogRepository.fetchAnimeByStudio(clean)) {
                is AppResult.Success -> _uiState.update { st ->
                    st.copy(
                        filmographySheet = st.filmographySheet?.copy(
                            isLoading = false,
                            items = res.data,
                            error = if (res.data.isEmpty()) "Аниме этой студии не найдены" else null,
                        ),
                    )
                }
                is AppResult.Error -> _uiState.update { st ->
                    st.copy(
                        filmographySheet = st.filmographySheet?.copy(
                            isLoading = false,
                            error = res.error.message,
                        ),
                    )
                }
            }
        }
    }

    fun openSeiyuuFilmography(seiyuuName: String, personId: Long? = null) {
        val clean = seiyuuName.trim()
        if (clean.isBlank() && (personId == null || personId <= 0L)) return
        filmographyJob?.cancel()
        filmographyJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    filmographySheet = FilmographySheetState(
                        title = clean.ifBlank { "Сэйю #$personId" },
                        subtitle = "Сэйю • роли в аниме",
                        isLoading = true,
                    ),
                )
            }
            when (val res = catalogRepository.fetchAnimeBySeiyuuName(clean, personId)) {
                is AppResult.Success -> _uiState.update { st ->
                    st.copy(
                        filmographySheet = st.filmographySheet?.copy(
                            isLoading = false,
                            items = res.data,
                            error = if (res.data.isEmpty()) "Роли этого сэйю не найдены" else null,
                        ),
                    )
                }
                is AppResult.Error -> _uiState.update { st ->
                    st.copy(
                        filmographySheet = st.filmographySheet?.copy(
                            isLoading = false,
                            error = res.error.message,
                        ),
                    )
                }
            }
        }
    }

    fun dismissFilmographySheet() {
        filmographyJob?.cancel()
        _uiState.update { it.copy(filmographySheet = null) }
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
            _uiState.update { it.copy(actionMessage = "Все серии уже скачаны или в очереди") }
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
                it.copy(actionMessage = "Поставлено в очередь на скачивание: $queued сер.")
            }
        }
    }

    fun toggleSingleEpisodeWatched(episodeNumber: Int) {
        val st = _uiState.value
        val anime = st.anime ?: return
        viewModelScope.launch {
            val nowWatched = catalogRepository.toggleSingleEpisodeWatched(
                animeId = anime.id,
                episodeNumber = episodeNumber,
                providerId = st.selectedProviderId,
                voiceover = st.selectedVoiceover,
            )
            val updatedWatchedCount = st.progressByEpisode.values.count {
                if (it.episodeNumber == episodeNumber) nowWatched else it.isWatched
            }.let { count ->
                if (nowWatched && episodeNumber !in st.progressByEpisode) count + 1 else count
            }
            val nextWatched = if (nowWatched) {
                maxOf(st.libraryEntry?.watchedEpisodesCount ?: 0, updatedWatchedCount)
            } else {
                updatedWatchedCount
            }
            val total = anime.episodesTotal
            val nextStatus = when {
                nowWatched && total != null && nextWatched >= total -> WatchStatus.COMPLETED
                st.libraryEntry == null || st.libraryEntry.status == WatchStatus.PLANNED -> WatchStatus.WATCHING
                else -> st.libraryEntry.status
            }
            val score = st.libraryEntry?.score ?: 0
            catalogRepository.updateLibraryEntryDetails(
                anime = anime,
                status = nextStatus,
                score = score,
                watchedEpisodes = nextWatched,
                preferredProviderId = st.selectedProviderId,
                preferredVoiceover = st.selectedVoiceover,
            )
            multiTrackerSyncCoordinator.enqueueRateUpsertAll(
                animeId = anime.id,
                shikimoriId = anime.shikimoriId ?: anime.malId,
                malId = anime.malId ?: anime.shikimoriId,
                anilistId = anime.anilistId,
                status = nextStatus,
                episodes = nextWatched,
                score = score,
            )
            _uiState.update {
                it.copy(
                    actionMessage = if (nowWatched) {
                        "Серия $episodeNumber отмечена просмотренной"
                    } else {
                        "Снята отметка с $episodeNumber серии"
                    },
                )
            }
        }
    }

    fun markWatchedUpTo(episodeNumber: Int) {
        val st = _uiState.value
        val anime = st.anime ?: return
        val targetEp = episodeNumber.coerceAtLeast(1)
        viewModelScope.launch {
            catalogRepository.markEpisodesWatchedUpTo(
                animeId = anime.id,
                upToEpisode = targetEp,
                providerId = st.selectedProviderId,
                voiceover = st.selectedVoiceover,
            )
            val total = anime.episodesTotal
            // Не понижаем уже достигнутый прогресс и статус COMPLETED
            val existingWatched = st.libraryEntry?.watchedEpisodesCount ?: 0
            val nextWatched = maxOf(existingWatched, targetEp)
            val nextStatus = when {
                st.libraryEntry?.status == WatchStatus.COMPLETED -> WatchStatus.COMPLETED
                total != null && nextWatched >= total -> WatchStatus.COMPLETED
                st.libraryEntry == null || st.libraryEntry.status == WatchStatus.PLANNED -> WatchStatus.WATCHING
                else -> st.libraryEntry.status
            }
            val score = st.libraryEntry?.score ?: 0
            catalogRepository.updateLibraryEntryDetails(
                anime = anime,
                status = nextStatus,
                score = score,
                watchedEpisodes = nextWatched,
                preferredProviderId = st.selectedProviderId,
                preferredVoiceover = st.selectedVoiceover,
            )
            multiTrackerSyncCoordinator.enqueueRateUpsertAll(
                animeId = anime.id,
                shikimoriId = anime.shikimoriId ?: anime.malId,
                malId = anime.malId ?: anime.shikimoriId,
                anilistId = anime.anilistId,
                status = nextStatus,
                episodes = nextWatched,
                score = score,
            )
            _uiState.update {
                it.copy(actionMessage = "Отмечено просмотренным до $targetEp серии")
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
            _uiState.update { it.copy(actionMessage = "Добавлено в коллекцию «$trimmed»") }
        }
    }

    fun selectTab(tab: DetailsTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        if (tab == DetailsTab.REVIEWS && _uiState.value.comments.isEmpty() && !_uiState.value.isLoadingComments) {
            loadComments(reset = true)
        }
    }

    fun loadComments(reset: Boolean = false) {
        val shikiId = _uiState.value.anime?.shikimoriId ?: _uiState.value.anime?.malId
        if (shikiId == null || shikiId <= 0L) {
            _uiState.update { it.copy(commentsError = "У этого тайтла нет привязанного Shikimori ID.") }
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
                            commentsError = if (merged.isEmpty()) "Комментариев пока нет." else null,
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
        if (body.isBlank()) return
        val topicId = _uiState.value.commentsTopicId
        if (topicId == null) {
            _uiState.update {
                it.copy(commentsError = "Тема обсуждения для этого тайтла ещё не создана на Shikimori — отправка невозможна.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isPostingComment = true, commentsError = null) }
            when (val res = shikimoriClient.postComment(topicId, body)) {
                is AppResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isPostingComment = false,
                            commentPostedSeq = it.commentPostedSeq + 1,
                        )
                    }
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
                it.copy(actionMessage = "⭐ «$trimmed» выбрана любимой озвучкой по умолчанию")
            }
        }
    }

    fun selectProvider(providerId: String, forceReload: Boolean = false) {
        userManuallyPickedVoiceover = true
        val anime = _uiState.value.anime ?: return
        if (!forceReload && providerId == _uiState.value.selectedProviderId && _uiState.value.sourceError == null) return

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
                _uiState.update { it.copy(isSwitchingSource = true, sourceError = null) }
                when (val res = catalogRepository.loadProviderSource(anime, st.selectedProviderId, preferredVoiceover = studio)) {
                    is AppResult.Success -> {
                        rawCurrentSourceEpisodes = res.data.episodes
                        _uiState.update {
                            it.copy(
                                isSwitchingSource = false,
                                sourceError = null,
                                episodes = enrichEpisodes(res.data.episodes, it.richExtras),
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
                            )
                        }
                    }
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
                    val deduped = res.data.distinctBy { it.remoteIdOrUrl }
                    _uiState.update {
                        it.copy(
                            manualBindSearching = false,
                            manualBindHits = deduped,
                            manualBindError = if (deduped.isEmpty()) "Ничего не найдено" else null,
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
            selectProvider(providerId, forceReload = true)
        }
    }

    fun unbindCurrentSource() {
        val anime = _uiState.value.anime ?: return
        val providerId = _uiState.value.selectedProviderId
        viewModelScope.launch {
            catalogRepository.unbindProviderMapping(anime.id, providerId)
            rawCurrentSourceEpisodes = emptyList()
            _uiState.update { st ->
                st.copy(
                    matchedRemoteTitle = null,
                    isManualMapping = false,
                    episodes = emptyList(),
                    voiceovers = emptyList(),
                    unifiedVoiceovers = st.unifiedVoiceovers.filterNot { it.providerId == providerId },
                    sourceError = "Привязка к источнику сброшена. Выбери другой источник или привяжи вручную.",
                    actionMessage = "Привязка источника сброшена",
                )
            }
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
            catalogRepository.setWatchStatus(
                anime = anime,
                status = status,
                preferredProviderId = st.selectedProviderId,
                preferredVoiceover = st.selectedVoiceover,
            )
            if (status != null) {
                val watchedCount = st.progressByEpisode.values.count { it.isWatched }
                multiTrackerSyncCoordinator.enqueueRateUpsertAll(
                    animeId = anime.id,
                    shikimoriId = anime.shikimoriId ?: anime.malId,
                    malId = anime.malId ?: anime.shikimoriId,
                    anilistId = anime.anilistId,
                    status = status,
                    episodes = maxOf(watchedCount, st.libraryEntry?.watchedEpisodesCount ?: 0),
                    score = st.libraryEntry?.score ?: 0,
                )
            }
        }
    }

    fun updateRatingAndEpisodes(
        status: WatchStatus,
        score: Int,
        watchedEpisodes: Int,
        rewatchCount: Int = _uiState.value.libraryEntry?.rewatchCount ?: 0,
        userNote: String? = _uiState.value.libraryEntry?.userNote,
        notifyNewEpisodes: Boolean = _uiState.value.libraryEntry?.notifyNewEpisodes ?: true,
    ) {
        val st = _uiState.value
        val anime = st.anime ?: return
        viewModelScope.launch {
            catalogRepository.updateLibraryEntryDetails(
                anime = anime,
                status = status,
                score = score,
                watchedEpisodes = watchedEpisodes,
                preferredProviderId = st.selectedProviderId,
                preferredVoiceover = st.selectedVoiceover,
                rewatchCount = rewatchCount,
                userNote = userNote ?: "",
                notifyNewEpisodes = notifyNewEpisodes,
            )
            multiTrackerSyncCoordinator.enqueueRateUpsertAll(
                animeId = anime.id,
                shikimoriId = anime.shikimoriId ?: anime.malId,
                malId = anime.malId ?: anime.shikimoriId,
                anilistId = anime.anilistId,
                status = status,
                episodes = watchedEpisodes,
                score = score,
            )
            _uiState.update { it.copy(actionMessage = "Сохранено в библиотеке") }
        }
    }

    fun updateNotifyNewEpisodes(enabled: Boolean) {
        val animeId = _uiState.value.anime?.id ?: return
        viewModelScope.launch {
            catalogRepository.updateNotifyNewEpisodes(animeId, enabled)
        }
    }

    private data class ObservedBundle(
        val progress: Map<Int, EpisodeProgress>,
        val libEntry: LibraryEntry?,
        val dynamicPoster: Boolean,
        val themeMode: com.aninya.core.model.ThemeMode,
        val dynamicSystemColor: Boolean,
        val oled: Boolean,
        val trueAmoled: Boolean,
        val themePalette: ThemePalette,
        val antiSpoiler: Boolean,
        val hideFillers: Boolean,
        val voiceoverPriority: List<String>,
        val providers: List<ProviderSummary>,
        val isSignedIn: Boolean,
    )
}
