package com.aninya.feature.player

import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.model.AnimePlayerOverride
import com.aninya.core.model.HwDecMode
import com.aninya.core.model.SubAssOverrideMode
import com.aninya.core.model.VoiceoverOption
import com.aninya.core.model.WatchStatus
import com.aninya.core.player.PlayerChapter
import com.aninya.data.skip.ChapterMarker
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.episodeOrder
import com.aninya.core.model.episodeLabel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.common.ApplicationScope
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.DownloadDao
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.Episode
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.VideoStream
import com.aninya.core.network.DynamicProxySelector
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.catalog.EpisodeMetadataEnricher
import com.aninya.data.download.DownloadRepository
import com.aninya.data.skip.EpisodeSkipTimes
import com.aninya.data.skip.SkipRepository
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import javax.inject.Inject

data class PlayerScreenUiState(
    val isLoading: Boolean = true,
    val error: String? = null,
    val anime: Anime? = null,
    val providerId: String = "aniliberty",
    val voiceover: String? = null,
    val availableVoiceovers: List<VoiceoverOption> = emptyList(),
    val isSwitchingVoiceover: Boolean = false,
    val episodes: List<Episode> = emptyList(),
    val currentEpisode: Episode? = null,
    val availableStreams: List<VideoStream> = emptyList(),
    val activeStream: VideoStream? = null,
    val resumePositionMs: Long = 0L,
    val watchedThresholdPercent: Int = 85,
    val skipTimes: EpisodeSkipTimes = EpisodeSkipTimes(),
    val preferredAnime4kPreset: Anime4kPreset = Anime4kPreset.OFF,
    val autoSkipOpening: Boolean = false,
    val autoSkipEnding: Boolean = false,
    val hwDecMode: HwDecMode = HwDecMode.AUTO,
    val autoNextEpisode: Boolean = true,
    val autoNextCountdownSec: Int = 5,
    val doubleTapSeekSec: Int = 10,
    val holdPlaybackSpeed: Float = 2.0f,
    val debandEnabled: Boolean = false,
    val audioBoostPercent: Int = 100,
    val nightAudioMode: Boolean = false,
    val subFontScale: Float = 1.0f,
    val subPosPercent: Int = 100,
    val subAssOverride: SubAssOverrideMode = SubAssOverrideMode.OFF,
    val subBackgroundBox: Boolean = false,
    val backgroundAudioEnabled: Boolean = false,
    val incognitoMode: Boolean = false,
    val activeAnimeOverride: AnimePlayerOverride? = null,
    val isLocalVideo: Boolean = false,
    val localVideoTitle: String? = null,
    val seekStepSeconds: Int = 10,
    val controlsTimeoutSeconds: Int = 4,
    val autoplayNextEpisode: Boolean = false,
) {
    val hasAnimeOverride: Boolean get() = activeAnimeOverride != null

    internal fun roomTarget(event: com.aninya.core.player.SyncPlayEvent): Episode? {
        val title = anime ?: return null
        val matches = when (val id = event.animeId) {
            null -> false
            title.id -> true
            else -> id == title.shikimoriId?.let { "shiki:$it" } ||
                id == title.anilibertyId?.let { "libria:$it" } ||
                id == title.malId?.let { "mal:$it" } ||
                id == title.anilistId?.let { "anilist:$it" }
        }
        return if (matches) episodes.firstOrNull { it.number == event.episodeNumber } else null
    }

    internal fun adjacent(number: Int, forward: Boolean): Episode? = if (forward) {
        episodes.filter { it.number.episodeOrder() > number.episodeOrder() }.minByOrNull { it.number.episodeOrder() }
    } else {
        episodes.filter { it.number.episodeOrder() < number.episodeOrder() }.maxByOrNull { it.number.episodeOrder() }
    }

    val hasNextEpisode: Boolean
        get() {
            val cur = currentEpisode ?: return false
            return episodes.any { it.number.episodeOrder() > cur.number.episodeOrder() }
        }

    val hasPreviousEpisode: Boolean
        get() {
            val cur = currentEpisode ?: return false
            return episodes.any { it.number.episodeOrder() < cur.number.episodeOrder() }
        }
}

internal fun List<Int>.nextAfter(number: Int): Int? =
    asSequence().filter { it.episodeOrder() > number.episodeOrder() }.minByOrNull { it.episodeOrder() }

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val settingsRepository: SettingsRepository,
    private val skipRepository: SkipRepository,
    private val downloadRepository: DownloadRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
    private val animeDao: AnimeDao,
    private val episodeProgressDao: EpisodeProgressDao,
    private val downloadDao: DownloadDao,
    private val json: Json,
    private val dynamicProxySelector: DynamicProxySelector,
    val sharedOkHttpClient: OkHttpClient,
    @ApplicationScope private val applicationScope: CoroutineScope,
) : ViewModel() {

    val currentProxyConfig: ProxyConfig
        get() = dynamicProxySelector.current()

    private val _uiState = MutableStateFlow(PlayerScreenUiState())
    val uiState: StateFlow<PlayerScreenUiState> = _uiState.asStateFlow()

    private var builtInStreamsByEpisode: Map<Int, List<VideoStream>> = emptyMap()
    private var loadedKey: LoadArgs? = null
    private var voiceoversLoadJob: Job? = null
    private var playbackJob: Job? = null
    private var saveJob: Deferred<Boolean>? = null
    internal val playbackFiles = PlaybackFiles { file, saved ->
        applicationScope.launch {
            if (saved.await()) downloadRepository.deleteWatchedFile(file.animeId, file.episode, file.stream)
        }
    }
    private var lastLoadArgs: LoadArgs? = null
    private var skipLoadJob: Job? = null
    private var smartDownloadTriggeredForEp: Int? = null
    private var canStartRepeat = false

    private data class LoadArgs(
        val animeId: String,
        val episodeNumber: Int,
        val providerId: String,
        val voiceover: String?,
        val offlineQuality: String? = null,
        val initialPositionMs: Long = 0L,
    )

    init {
        settingsRepository.userPreferences
            .onEach { prefs ->
                _uiState.update { state ->
                    val currentAnimeId = state.anime?.id ?: lastLoadArgs?.animeId
                    state.copy(
                        watchedThresholdPercent = prefs.markWatchedThresholdPercent,
                        preferredAnime4kPreset = prefs.anime4kPreset,
                        seekStepSeconds = prefs.seekStepSeconds.coerceIn(5, 60),
                        controlsTimeoutSeconds = prefs.controlsTimeoutSeconds.coerceIn(2, 20),
                        autoplayNextEpisode = prefs.autoplayNextEpisode,
                        hwDecMode = prefs.hwDecMode,
                        autoSkipOpening = prefs.autoSkipOpening,
                        autoSkipEnding = prefs.autoSkipEnding,
                        autoNextEpisode = prefs.autoNextEpisode,
                        autoNextCountdownSec = prefs.autoNextCountdownSec,
                        doubleTapSeekSec = prefs.doubleTapSeekSec,
                        holdPlaybackSpeed = prefs.holdPlaybackSpeed,
                        debandEnabled = prefs.debandEnabled,
                        audioBoostPercent = prefs.audioBoostPercent,
                        nightAudioMode = prefs.nightAudioMode,
                        subFontScale = prefs.subFontScale,
                        subPosPercent = prefs.subPosPercent,
                        subAssOverride = prefs.subAssOverride,
                        subBackgroundBox = prefs.subBackgroundBox,
                        backgroundAudioEnabled = prefs.backgroundAudioEnabled,
                        incognitoMode = prefs.incognitoMode,
                        activeAnimeOverride = if (!state.isLocalVideo && currentAnimeId != null) {
                            prefs.perAnimeOverrides[currentAnimeId]
                        } else {
                            null
                        },
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    fun loadLocalVideo(
        resolvedUrl: String,
        title: String?,
        initialPositionMs: Long = 0L,
        headers: Map<String, String> = emptyMap(),
    ) {
        playbackJob?.cancel()
        skipLoadJob?.cancel()
        voiceoversLoadJob?.cancel()
        loadedKey = null
        smartDownloadTriggeredForEp = null
        val isNetworkDirect = resolvedUrl.startsWith("http://", ignoreCase = true) ||
            resolvedUrl.startsWith("https://", ignoreCase = true)
        val displayTitle = title?.takeIf { it.isNotBlank() } ?: if (isNetworkDirect) "TorrServe" else "Локальное видео"
        val stream = VideoStream(
            url = resolvedUrl,
            quality = if (isNetworkDirect) "TorrServe" else "Локальный",
            providerId = if (isNetworkDirect) "torrserve" else "local",
            voiceover = if (isNetworkDirect) "TorrServe" else "Локальный файл",
            headers = headers,
        )
        _uiState.update {
            it.copy(
                isLoading = false,
                error = null,
                anime = null,
                providerId = stream.providerId,
                voiceover = stream.voiceover,
                availableVoiceovers = emptyList(),
                episodes = emptyList(),
                currentEpisode = null,
                availableStreams = listOf(stream),
                activeStream = stream,
                resumePositionMs = initialPositionMs.coerceAtLeast(0L),
                skipTimes = EpisodeSkipTimes(),
                activeAnimeOverride = null,
                isLocalVideo = true,
                localVideoTitle = displayTitle,
            )
        }
    }

    fun retryLoad(currentPositionMs: Long = 0L) {
        val args = lastLoadArgs ?: return
        loadedKey = null
        load(args.animeId, args.episodeNumber, args.providerId, args.voiceover, args.offlineQuality, currentPositionMs)
    }

    fun load(
        animeId: String,
        episodeNumber: Int,
        providerId: String = "aniliberty",
        voiceover: String? = null,
        offlineQuality: String? = null,
        initialPositionMs: Long = 0L,
    ) {
        val args = LoadArgs(animeId, episodeNumber, providerId.ifBlank { "aniliberty" }, voiceover, offlineQuality, initialPositionMs)
        if (loadedKey == args && _uiState.value.activeStream != null) return
        resolvePlayback(args)
    }

    private fun resolvePlayback(args: LoadArgs, previous: PlayerScreenUiState? = null) {
        playbackJob?.cancel()
        skipLoadJob?.cancel()
        lastLoadArgs = args
        playbackJob = viewModelScope.launch {
            val (animeId, number, provider, voice, quality) = args
            _uiState.update { it.copy(isLoading = true, error = null) }
            saveJob?.join()
            val saved = episodeProgressDao.getForEpisode(animeId, number)
            val prefs = settingsRepository.userPreferences.first()
            val resume = args.initialPositionMs.takeIf { it > 0L } ?: saved?.takeUnless { it.isWatched && !it.rewatching }?.positionMs ?: 0L
            val offline = downloadRepository.findOfflineEpisodeStream(animeId, number, provider, voice, quality)
            ensureActive()

            fun fail(message: String) {
                ensureActive()
                if (offline == null) _uiState.update { it.copy(isLoading = false, error = message) }
            }

            fun publish(
                anime: Anime, episodes: List<Episode>, episode: Episode,
                selected: VideoStream, streams: List<VideoStream>,
            ) {
                ensureActive()
                smartDownloadTriggeredForEp = null
                canStartRepeat = saved?.isWatched == true
                loadedKey = args
                _uiState.update {
                    it.copy(
                        isLoading = false, error = null, anime = anime, providerId = selected.providerId,
                        voiceover = voice ?: selected.voiceover, episodes = episodes,
                        currentEpisode = episode, availableStreams = streams, activeStream = selected,
                        isLocalVideo = false, localVideoTitle = null, activeAnimeOverride = prefs.perAnimeOverrides[anime.id],
                        resumePositionMs = resume, skipTimes = EpisodeSkipTimes(),
                    )
                }
            }

            // Render a playable local file before any metadata or stream requests.
            if (offline != null) {
                val anime = previous?.anime ?: animeDao.getById(animeId)?.toFullAnime()
                    ?: Anime(id = animeId, titleRu = animeId)
                val episodes = previous?.episodes ?: downloadDao.observeForAnime(animeId).first()
                    .filter { it.status == DownloadStatus.COMPLETED && it.providerId == provider &&
                        it.voiceover.equals(offline.voiceover, ignoreCase = true) }
                    .map { it.episodeNumber }.distinct().sortedBy { it.episodeOrder() }
                    .map { Episode(animeId, it, title = appText(TextRes.string.aninya_episode_offline, it.episodeLabel())) }
                val ep = episodes.firstOrNull { it.number == number } ?: Episode(animeId, number)
                publish(anime, episodes, ep, offline, listOf(offline))
                if (prefs.offlineMode || quality != null) return@launch
                loadSkipTimes(ep, anime.malId)
            } else if (quality != null || (prefs.offlineMode && provider != "local_folder")) {
                fail(appText(TextRes.string.aninya_downloaded_file_unavailable_download_this_episode_again))
                return@launch
            }

            val anime: Anime
            val episodes: List<Episode>
            if (previous?.anime != null) {
                anime = previous.anime
                episodes = previous.episodes
            } else {
                val details = catalogRepository.loadAnimeDetails(animeId)
                ensureActive()
                if (details is AppResult.Error) {
                    fail(details.error.message)
                    return@launch
                }
                val bundle = (details as AppResult.Success).data
                anime = bundle.anime
                builtInStreamsByEpisode = bundle.streamsByEpisode
                loadAvailableVoiceovers(anime, bundle.voiceovers)
                episodes = if (provider == "aniliberty") bundle.episodes else {
                    when (val source = catalogRepository.loadProviderSource(anime, provider, voice)) {
                        is AppResult.Error -> {
                            fail(source.error.message)
                            return@launch
                        }
                        is AppResult.Success -> EpisodeMetadataEnricher.enrich(
                            source.data.episodes, bundle.episodes.associateBy { it.number },
                        )
                    }
                }
            }
            ensureActive()
            val target = episodes.firstOrNull { it.number == number }
            if (target == null) {
                fail(appText(TextRes.string.aninya_episode_not_found_at_the_selected_source, number.episodeLabel()))
                return@launch
            }
            if (offline != null) {
                _uiState.update { it.copy(anime = anime, episodes = episodes, currentEpisode = target) }
                loadSkipTimes(target, anime.malId)
            }
            val result = catalogRepository.loadStreamsForEpisode(anime, provider, number, voice, builtInStreamsByEpisode)
            ensureActive()
            val online = (result as? AppResult.Success)?.data.orEmpty()
            if (offline != null) {
                _uiState.update { it.copy(availableStreams = listOf(offline) + online) }
            } else {
                val selected = online.firstOrNull { it.quality == previous?.activeStream?.quality } ?: online.firstOrNull()
                if (selected == null) {
                    fail((result as? AppResult.Error)?.error?.message ?: appText(TextRes.string.aninya_no_streams_available_for_episode, number.episodeLabel()))
                    return@launch
                }
                publish(anime, episodes, target, selected, online)
                loadSkipTimes(target, anime.malId)
            }
        }
    }

    override fun onCleared() {
        playbackFiles.clear()
    }

    private fun loadAvailableVoiceovers(anime: Anime, builtInVoiceovers: List<VoiceoverOption>) {
        if (anime.id.startsWith("local_folder:")) {
            _uiState.update { it.copy(availableVoiceovers = builtInVoiceovers) }
            return
        }
        voiceoversLoadJob?.cancel()
        voiceoversLoadJob = viewModelScope.launch {
            val collected = mutableListOf<VoiceoverOption>()
            collected.addAll(builtInVoiceovers)
            val providers = runCatching { catalogRepository.observeAvailableProviders().first() }.getOrDefault(emptyList())
                .filterNot { it.isBuiltIn }
            if (providers.isNotEmpty()) {
                val extra = supervisorScope {
                    providers.map { prov ->
                        async {
                            runCatching {
                                (catalogRepository.loadProviderSource(anime, prov.id, null) as? AppResult.Success)
                                    ?.data
                                    ?.voiceovers
                                    .orEmpty()
                            }.getOrDefault(emptyList())
                        }
                    }.awaitAll().flatten()
                }
                collected.addAll(extra)
            }
            val unique = collected.distinctBy { "${it.providerId}:${it.studioName.lowercase()}" }
            _uiState.update { it.copy(availableVoiceovers = unique) }
        }
    }

    fun switchVoiceover(option: VoiceoverOption, currentPosMs: Long) {
        val st = _uiState.value
        val anime = st.anime ?: return
        val curEp = st.currentEpisode ?: return
        if (st.isLocalVideo || st.isSwitchingVoiceover) return
        if (option.providerId == st.providerId && option.studioName.equals(st.voiceover, ignoreCase = true)) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSwitchingVoiceover = true) }
            try {
                loadedKey = null
                load(
                    animeId = anime.id,
                    episodeNumber = curEp.number,
                    providerId = option.providerId,
                    voiceover = option.studioName,
                    initialPositionMs = currentPosMs.coerceAtLeast(0L),
                )
            } finally {
                _uiState.update { it.copy(isSwitchingVoiceover = false) }
            }
        }
    }

    fun selectQuality(stream: VideoStream, currentPosMs: Long) {
        _uiState.update {
            it.copy(
                activeStream = stream,
                resumePositionMs = currentPosMs,
            )
        }
    }

    fun playNextEpisode() {
        val st = _uiState.value
        val cur = st.currentEpisode ?: return
        val next = st.adjacent(cur.number, forward = true) ?: return
        switchToEpisode(next)
    }

    fun playPreviousEpisode() {
        val st = _uiState.value
        val cur = st.currentEpisode ?: return
        val prev = st.adjacent(cur.number, forward = false) ?: return
        switchToEpisode(prev)
    }

    fun playEpisode(episode: Episode) {
        if (_uiState.value.currentEpisode?.number == episode.number) return
        switchToEpisode(episode)
    }

    fun selectAnime4kPreset(preset: Anime4kPreset) {
        viewModelScope.launch {
            settingsRepository.setAnime4kPreset(preset)
        }
    }

    fun setHwDecMode(mode: HwDecMode) {
        viewModelScope.launch {
            settingsRepository.setHwDecMode(mode)
        }
    }

    fun toggleAutoSkipOpening(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoSkipOpening(enabled)
        }
    }

    fun toggleAutoSkipEnding(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoSkipEnding(enabled)
        }
    }

    fun setAutoNextEpisode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoNextEpisode(enabled)
        }
    }

    fun setDebandEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDebandEnabled(enabled)
        }
    }

    fun setAudioBoostPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setAudioBoostPercent(percent)
        }
    }

    fun setNightAudioMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setNightAudioMode(enabled)
        }
    }

    fun setSubFontScale(scale: Float) {
        viewModelScope.launch {
            settingsRepository.setSubFontScale(scale)
        }
    }

    fun setSubPosPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setSubPosPercent(percent)
        }
    }

    fun setSubAssOverride(mode: SubAssOverrideMode) {
        viewModelScope.launch {
            settingsRepository.setSubAssOverride(mode)
        }
    }

    fun setSubBackgroundBox(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSubBackgroundBox(enabled)
        }
    }

    fun setBackgroundAudioEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setBackgroundAudioEnabled(enabled)
        }
    }

    fun saveAnimeOverride(override: AnimePlayerOverride) {
        val animeId = _uiState.value.anime?.id ?: return
        if (_uiState.value.isLocalVideo) return
        viewModelScope.launch {
            settingsRepository.setAnimePlayerOverride(animeId, override)
        }
    }

    fun clearAnimeOverride() {
        val animeId = _uiState.value.anime?.id ?: return
        if (_uiState.value.isLocalVideo) return
        viewModelScope.launch {
            settingsRepository.clearAnimePlayerOverride(animeId)
        }
    }

    fun refreshSkipTimesWithDuration(durationMs: Long) {
        val st = _uiState.value
        val ep = st.currentEpisode ?: return
        val malId = st.anime?.malId ?: return
        if (durationMs <= 0L || (st.skipTimes.opening != null && st.skipTimes.ending != null)) return
        loadSkipTimes(ep, malId, episodeLengthSec = durationMs / 1000.0)
    }

    fun applyChapterSkipFallback(chapters: List<PlayerChapter>, durationMs: Long) {
        val st = _uiState.value
        if (chapters.isEmpty() || st.skipTimes.segments.isNotEmpty()) return
        val markers = chapters.map { ChapterMarker(title = it.title, startSec = it.startSec) }
        val fallbackSegments = skipRepository.chaptersToSkipSegments(markers, durationMs / 1000.0)
        if (fallbackSegments.isEmpty()) return
        _uiState.update { current ->
            if (current.skipTimes.segments.isEmpty()) {
                current.copy(skipTimes = EpisodeSkipTimes(fallbackSegments))
            } else {
                current
            }
        }
    }

    fun saveProgress(positionMs: Long, durationMs: Long) {
        if (_uiState.value.incognitoMode || _uiState.value.isLocalVideo) return
        val st = _uiState.value
        val anime = st.anime ?: return
        val epNumber = st.currentEpisode?.number ?: return
        val stream = st.activeStream ?: return
        val file = PlaybackFile(anime.id, epNumber, stream)
        if (durationMs <= 0L || !playbackFiles.isPlaying(file)) return

        val ratio = (positionMs * 100L) / durationMs
        val isWatched = ratio >= st.watchedThresholdPercent
        val repeatAllowed = canStartRepeat
        if (isWatched) canStartRepeat = false
        val shouldTriggerWatched = isWatched && epNumber > 0 && smartDownloadTriggeredForEp != epNumber
        if (shouldTriggerWatched) {
            smartDownloadTriggeredForEp = epNumber
        }
        val availableEpisodeNumbers = st.episodes.map { it.number }
        val providerId = st.providerId
        val voiceover = st.voiceover ?: stream.voiceover
        val watchedThreshold = st.watchedThresholdPercent

        // Используем applicationScope + NonCancellable, чтобы выход из плеера (popBackStack)
        // никогда не обрывал запись последнего прогресса и авто-скробблинг трекеров.
        val priorSave = saveJob
        val saving = applicationScope.async {
            priorSave?.join()
            try {
                withContext(NonCancellable) {
                    multiTrackerSyncCoordinator.recordPlayback(
                        anime, epNumber, positionMs, durationMs, stream.providerId, stream.voiceover,
                        watchedThreshold, availableEpisodeNumbers.nextAfter(epNumber), shouldTriggerWatched, repeatAllowed,
                    )
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Exception) {
                viewModelScope.launch {
                    if (_uiState.value.activeStream == stream) {
                        smartDownloadTriggeredForEp = null
                        _uiState.update { it.copy(error = appText(TextRes.string.save_progress_failed)) }
                    }
                }
                return@async false
            }
            if (shouldTriggerWatched) {
                applicationScope.launch {
                    downloadRepository.onEpisodeWatched(
                        anime = anime,
                        watchedEpisodeNumber = epNumber,
                        availableEpisodeNumbers = availableEpisodeNumbers,
                        providerId = providerId,
                        voiceover = voiceover,
                    )
                }
            }
            true
        }
        saveJob = saving
        playbackFiles.saving(file, isWatched, saving)
    }

    private fun switchToEpisode(target: Episode) {
        val st = _uiState.value
        val anime = st.anime ?: return
        resolvePlayback(LoadArgs(anime.id, target.number, st.providerId, st.voiceover), previous = st)
    }

    private fun AnimeEntity.toFullAnime(): Anime = Anime(
        id = id,
        shikimoriId = shikimoriId,
        malId = malId,
        anilistId = anilistId,
        anilibertyId = anilibertyId,
        titleRu = titleRu,
        titleEn = titleEn,
        titleRomaji = titleRomaji,
        synonyms = runCatching { json.decodeFromString<List<String>>(synonymsJson) }.getOrDefault(emptyList()),
        description = description,
        posterUrl = posterUrl,
        bannerUrl = bannerUrl,
        episodesTotal = episodesTotal,
        episodesAired = episodesAired,
        status = status,
        kind = kind,
        year = year,
        score = score,
        genres = runCatching { json.decodeFromString<List<String>>(genresJson) }.getOrDefault(emptyList()),
        seedColorArgb = seedColorArgb,
    )

    private fun loadSkipTimes(
        episode: Episode,
        malId: Long?,
        episodeLengthSec: Double = 0.0,
    ) {
        skipLoadJob?.cancel()
        skipLoadJob = viewModelScope.launch {
            val skipTimes = skipRepository.getSkipTimes(
                episode = episode,
                malId = malId,
                episodeLengthSec = episodeLengthSec,
            )
            _uiState.update { state ->
                if (state.anime?.id == episode.animeId && state.currentEpisode?.number == episode.number) {
                    state.copy(skipTimes = skipTimes)
                } else {
                    state
                }
            }
        }
    }
}
