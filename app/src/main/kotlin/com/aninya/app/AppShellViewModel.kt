package com.aninya.app

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.app.updater.AppUpdateInfo
import com.aninya.app.updater.AppUpdater
import com.aninya.app.widget.AniNyaWidgetProvider
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DohProvider
import com.aninya.core.model.HwDecMode
import com.aninya.core.model.MirrorProbeResult
import com.aninya.core.model.NetworkSettings
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ThemeMode
import com.aninya.core.model.ThemePalette
import com.aninya.core.model.UserPreferences
import com.aninya.core.network.MirrorConfigManager
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import com.aninya.data.tracker.ShikimoriAccount
import com.aninya.data.tracker.ShikimoriSyncRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class UpdateUiState(
    val isSupported: Boolean = false,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val availableUpdate: AppUpdateInfo? = null,
    val isDialogVisible: Boolean = false,
    val statusMessage: String? = null,
)

data class ProfileSummaryUi(
    val account: ShikimoriAccount? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val connectedTrackersSummary: String? = null,
    val connectedTrackersCount: Int = 0,
    val totalTitles: Int = 0,
    val totalEpisodes: Int = 0,
)

data class AppShellUiState(
    val networkSettings: NetworkSettings = NetworkSettings(),
    val userPreferences: UserPreferences = UserPreferences(),
    val isPreferencesLoaded: Boolean = false,
    val forceShowOnboarding: Boolean = false,
    val isProbingMirrors: Boolean = false,
    val mirrorProbeResults: List<MirrorProbeResult> = emptyList(),
    val updateState: UpdateUiState = UpdateUiState(),
    val profileSummary: ProfileSummaryUi = ProfileSummaryUi(),
) {
    val shouldShowOnboarding: Boolean
        get() = forceShowOnboarding || (
            isPreferencesLoaded &&
                !userPreferences.onboardingCompleted &&
                profileSummary.totalTitles == 0 &&
                profileSummary.connectedTrackersCount == 0
            )
}

@HiltViewModel
class AppShellViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val settingsRepository: SettingsRepository,
    private val mirrorConfigManager: MirrorConfigManager,
    private val appUpdater: AppUpdater,
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
    private val libraryDao: LibraryDao,
    private val episodeProgressDao: EpisodeProgressDao,
    private val catalogRepository: CatalogRepository,
) : ViewModel() {

    private val probingState = MutableStateFlow(false)
    private val probeResults = MutableStateFlow<List<MirrorProbeResult>>(emptyList())
    private val updateState = MutableStateFlow(UpdateUiState(isSupported = appUpdater.isSupported))
    private val forceOnboarding = MutableStateFlow(false)

    private var updateDownloadJob: Job? = null

    init {
        viewModelScope.launch {
            episodeProgressDao.observeContinueWatching(limit = 1)
                .drop(1)
                .distinctUntilChanged()
                .collect {
                    AniNyaWidgetProvider.requestUpdate(appContext)
                }
        }
    }

    private val profileSummaryFlow = combine(
        shikimoriSyncRepository.account,
        multiTrackerSyncCoordinator.aniListAccount,
        multiTrackerSyncCoordinator.malAccount,
        libraryDao.observeAll(),
    ) { shiki, al, mal, entries ->
        val connected = buildList {
            if (shiki != null) add("Shikimori (${shiki.nickname})")
            if (al != null) add("AniList (${al.username})")
            if (mal != null) add("MAL (${mal.username})")
        }
        ProfileSummaryUi(
            account = shiki,
            displayName = shiki?.nickname ?: al?.username ?: mal?.username,
            avatarUrl = shiki?.avatarUrl ?: al?.avatarUrl ?: mal?.avatarUrl,
            connectedTrackersSummary = connected.takeIf { it.isNotEmpty() }?.joinToString(", "),
            connectedTrackersCount = connected.size,
            totalTitles = entries.size,
            totalEpisodes = entries.sumOf { it.watchedEpisodesCount.coerceAtLeast(0) },
        )
    }

    private val settingsAndProbing = combine(
        settingsRepository.networkSettings,
        settingsRepository.userPreferences,
        probingState,
        probeResults,
    ) { network, prefs, probing, results ->
        SettingsBundle(network, prefs, probing, results)
    }

    val uiState: StateFlow<AppShellUiState> = combine(
        settingsAndProbing,
        updateState,
        profileSummaryFlow,
        forceOnboarding,
    ) { base, updater, profile, forceOnb ->
        AppShellUiState(
            networkSettings = base.network,
            userPreferences = base.prefs,
            isPreferencesLoaded = true,
            forceShowOnboarding = forceOnb,
            isProbingMirrors = base.probing,
            mirrorProbeResults = base.results,
            updateState = updater,
            profileSummary = profile,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppShellUiState(updateState = UpdateUiState(isSupported = appUpdater.isSupported)),
    )

    fun refreshWidget() {
        AniNyaWidgetProvider.requestUpdate(appContext)
    }

    fun completeOnboarding() {
        forceOnboarding.value = false
        viewModelScope.launch {
            settingsRepository.setOnboardingCompleted(true)
        }
    }

    fun reopenOnboarding() {
        forceOnboarding.value = true
    }

    fun selectDoh(provider: DohProvider, customUrl: String = "") {
        viewModelScope.launch {
            settingsRepository.setDohProvider(provider, customUrl)
        }
    }

    fun saveProxy(config: ProxyConfig) {
        viewModelScope.launch {
            settingsRepository.setProxyConfig(config)
        }
    }

    fun toggleOled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setOledDarkMode(enabled)
        }
    }

    fun toggleTrueAmoledBlack(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                settingsRepository.updateUserPreferences {
                    it.copy(oledDarkMode = true, trueAmoledBlack = true)
                }
            } else {
                settingsRepository.setTrueAmoledBlack(false)
            }
        }
    }

    fun selectThemePalette(palette: ThemePalette) {
        viewModelScope.launch {
            settingsRepository.setThemePalette(palette)
        }
    }

    fun selectThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            settingsRepository.setThemeMode(mode)
        }
    }

    fun toggleDynamicSystemColor(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDynamicSystemColor(enabled)
        }
    }

    fun toggleDynamicPoster(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDynamicPosterTheme(enabled)
        }
    }

    fun selectAnime4k(preset: Anime4kPreset) {
        viewModelScope.launch {
            settingsRepository.setAnime4kPreset(preset)
        }
    }

    fun selectHwDecMode(mode: HwDecMode) {
        viewModelScope.launch {
            settingsRepository.setHwDecMode(mode)
        }
    }

    fun toggleAutoNextEpisode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoNextEpisode(enabled)
        }
    }

    fun setAutoNextCountdownSec(seconds: Int) {
        viewModelScope.launch {
            settingsRepository.setAutoNextCountdownSec(seconds)
        }
    }

    fun setDoubleTapSeekSec(seconds: Int) {
        viewModelScope.launch {
            settingsRepository.setDoubleTapSeekSec(seconds)
        }
    }

    fun setHoldPlaybackSpeed(speed: Float) {
        viewModelScope.launch {
            settingsRepository.setHoldPlaybackSpeed(speed)
        }
    }

    fun toggleOfflineMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setOfflineMode(enabled)
        }
    }

    fun toggleDeband(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDebandEnabled(enabled)
        }
    }

    fun setAudioBoostPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setAudioBoostPercent(percent)
        }
    }

    fun toggleNightAudioMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setNightAudioMode(enabled)
        }
    }

    fun toggleBackgroundAudio(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setBackgroundAudioEnabled(enabled)
        }
    }

    fun toggleHideFillers(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHideFillers(enabled)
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

    fun toggleAntiSpoiler(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAntiSpoilerMode(enabled)
        }
    }

    fun setWatchedThreshold(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setMarkWatchedThresholdPercent(percent)
        }
    }

    fun toggleIncognitoMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setIncognitoMode(enabled)
        }
    }

    fun toggleAppLock(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAppLockEnabled(enabled)
        }
    }

    fun toggleHideRecentPreview(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHideRecentPreview(enabled)
        }
    }

    fun openExternalAnime(
        sourcePackage: String,
        remoteUrl: String,
        title: String,
        posterUrl: String?,
        onOpened: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val animeId = catalogRepository.createOrOpenExternalAnime(
                sourcePackage = sourcePackage,
                remoteUrl = remoteUrl,
                title = title,
                posterUrl = posterUrl,
            )
            onOpened(animeId)
        }
    }

    fun checkForAppUpdates(repoOverride: String? = null) {
        if (!appUpdater.isSupported || updateState.value.isChecking) return
        val repo = (repoOverride?.takeIf { it.isNotBlank() }
            ?: uiState.value.userPreferences.githubUpdateRepo.takeIf { it.isNotBlank() }
            ?: BuildConfig.GITHUB_UPDATE_REPO).trim()

        if (repo.isBlank()) {
            updateState.update {
                it.copy(statusMessage = "Укажите GitHub-репозиторий (owner/repo) для проверки релизов")
            }
            return
        }

        viewModelScope.launch {
            settingsRepository.setGithubUpdateRepo(repo)
            updateState.update {
                it.copy(
                    isChecking = true,
                    statusMessage = "Проверяем релизы $repo...",
                )
            }
            when (val res = appUpdater.checkForUpdate(repo, BuildConfig.VERSION_NAME)) {
                is AppResult.Success -> {
                    val info = res.data
                    updateState.update {
                        it.copy(
                            isChecking = false,
                            availableUpdate = info,
                            isDialogVisible = info != null,
                            statusMessage = if (info == null) {
                                "Установлена актуальная версия (${BuildConfig.VERSION_NAME})"
                            } else {
                                "Доступна версия ${info.versionTag} (${info.apkName})"
                            },
                        )
                    }
                }
                is AppResult.Error -> {
                    updateState.update {
                        it.copy(
                            isChecking = false,
                            statusMessage = res.error.message,
                        )
                    }
                }
            }
        }
    }

    fun dismissUpdateDialog() {
        updateState.update { it.copy(isDialogVisible = false) }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        updateState.update {
            it.copy(
                isDownloading = false,
                downloadProgress = 0f,
                statusMessage = "Загрузка обновления отменена",
            )
        }
    }

    fun installAvailableUpdate() {
        val update = updateState.value.availableUpdate ?: return
        if (!appUpdater.isSupported || updateState.value.isDownloading) return

        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            updateState.update {
                it.copy(
                    isDownloading = true,
                    downloadProgress = 0f,
                    statusMessage = "Подготовка ${update.apkName}...",
                )
            }
            var lastEmitMs = 0L
            var lastEmitPct = -1

            try {
                val result = appUpdater.downloadAndInstall(update) { done, total ->
                    val progress = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    val pct = (progress * 100f).toInt().coerceIn(0, 100)
                    val now = SystemClock.elapsedRealtime()
                    val shouldEmit = lastEmitMs == 0L ||
                        (now - lastEmitMs) >= 250L ||
                        (pct - lastEmitPct) >= 2 ||
                        pct >= 100
                    if (shouldEmit) {
                        lastEmitMs = now
                        lastEmitPct = pct
                        updateState.update {
                            it.copy(
                                downloadProgress = progress,
                                statusMessage = if (pct >= 100) {
                                    "Проверка SHA-256 и запуск установщика..."
                                } else {
                                    "Скачивание ${update.apkName}: $pct%"
                                },
                            )
                        }
                    }
                }
                updateState.update { current ->
                    when (result) {
                        is AppResult.Success -> current.copy(
                            isDownloading = false,
                            downloadProgress = 1f,
                            isDialogVisible = false,
                            statusMessage = "SHA-256 проверен — открыт системный установщик",
                        )
                        is AppResult.Error -> current.copy(
                            isDownloading = false,
                            statusMessage = result.error.message,
                        )
                    }
                }
            } catch (ce: CancellationException) {
                updateState.update {
                    it.copy(
                        isDownloading = false,
                        downloadProgress = 0f,
                        statusMessage = "Загрузка обновления отменена",
                    )
                }
                throw ce
            } finally {
                updateDownloadJob = null
            }
        }
    }

    fun probeMirrors() {
        if (probingState.value) return
        viewModelScope.launch {
            probingState.value = true
            try {
                probeResults.value = mirrorConfigManager.probeAllMirrors()
            } finally {
                probingState.value = false
            }
        }
    }

    private data class SettingsBundle(
        val network: NetworkSettings,
        val prefs: UserPreferences,
        val probing: Boolean,
        val results: List<MirrorProbeResult>,
    )
}
