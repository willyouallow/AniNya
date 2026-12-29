package com.aninya.app

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.app.updater.AppUpdateInfo
import com.aninya.app.updater.AppUpdater
import com.aninya.core.common.AppResult
import com.aninya.core.common.LocalProfile
import com.aninya.core.common.LocalProfiles
import com.aninya.core.common.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Provider
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DohProvider
import com.aninya.core.model.MirrorProbeResult
import com.aninya.core.model.NetworkSettings
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.UserPreferences
import com.aninya.core.network.MirrorConfigManager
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

data class UpdateUiState(
    val isSupported: Boolean = false,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val availableUpdate: AppUpdateInfo? = null,
    val statusMessage: String? = null,
)

data class ProfileSummaryUi(
    val account: ShikimoriAccount? = null,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val connectedTrackersSummary: String? = null,
    val connectedTrackersCount: Int = 0,
    val totalTitles: Int = 0,
    val totalEpisodes: Long = 0L,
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
    private val settingsRepository: SettingsRepository,
    private val mirrorConfigManager: MirrorConfigManager,
    private val appUpdater: AppUpdater,
    private val shikimoriSyncRepository: Provider<ShikimoriSyncRepository>,
    private val multiTrackerSyncCoordinator: Provider<MultiTrackerSyncCoordinator>,
    private val libraryDao: LibraryDao,
    private val profiles: LocalProfiles,
    private val profile: LocalProfile,
    @IoDispatcher io: CoroutineDispatcher,
) : ViewModel() {

    private val probingState = MutableStateFlow(false)
    private val probeResults = MutableStateFlow<List<MirrorProbeResult>>(emptyList())
    private val updateState = MutableStateFlow(UpdateUiState(isSupported = appUpdater.isSupported))
    private val forceOnboarding = MutableStateFlow(false)

    // Account constructors read Android Keystore. Resolve them off the main thread.
    private val profileSummaryFlow = flow {
        val (shikimori, trackers) = checkNotNull(profiles.forProfile(profile.id) {
            shikimoriSyncRepository.get() to multiTrackerSyncCoordinator.get()
        })
        emitAll(observeSummary(shikimori, trackers))
    }.flowOn(io)

    private fun observeSummary(shikimori: ShikimoriSyncRepository, trackers: MultiTrackerSyncCoordinator) = combine(
        shikimori.account,
        trackers.aniListAccount,
        trackers.malAccount,
        libraryDao.observeTotals().distinctUntilChanged(),
    ) { shiki, al, mal, totals ->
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
            totalTitles = totals.titles,
            totalEpisodes = totals.episodes,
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

    fun completeOnboarding() {
        forceOnboarding.value = false
        viewModelScope.launch {
            settingsRepository.setOnboardingCompleted(true)
        }
    }

    fun reopenOnboarding() {
        forceOnboarding.value = true
    }

    private val networkErrors = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
    val networkSaveErrors: kotlinx.coroutines.flow.Flow<Unit> = networkErrors

    private fun saveNetwork(change: suspend () -> Boolean) {
        viewModelScope.launch {
            if (!change()) networkErrors.emit(Unit)
        }
    }

    fun selectDoh(provider: DohProvider, customUrl: String = "") =
        saveNetwork { settingsRepository.setDohProvider(provider, customUrl) }

    fun saveProxy(config: ProxyConfig) = saveNetwork { settingsRepository.setProxyConfig(config) }

    fun toggleOled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setOledDarkMode(enabled)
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

    fun checkForAppUpdates(repoOverride: String? = null) {
        if (!appUpdater.isSupported || updateState.value.isChecking) return
        val repo = (repoOverride?.takeIf { it.isNotBlank() }
            ?: uiState.value.userPreferences.githubUpdateRepo.takeIf { it.isNotBlank() }
            ?: BuildConfig.GITHUB_UPDATE_REPO).trim()

        if (repo.isBlank()) {
            updateState.value = updateState.value.copy(
                statusMessage = appText(TextRes.string.aninya_enter_a_github_repository_owner_repo_to),
            )
            return
        }

        viewModelScope.launch {
            settingsRepository.setGithubUpdateRepo(repo)
            updateState.value = updateState.value.copy(
                isChecking = true,
                statusMessage = appText(TextRes.string.aninya_checking_releases_in, repo),
            )
            when (val res = appUpdater.checkForUpdate(repo, BuildConfig.VERSION_NAME)) {
                is AppResult.Success -> {
                    val info = res.data
                    updateState.value = updateState.value.copy(
                        isChecking = false,
                        availableUpdate = info,
                        statusMessage = if (info == null) {
                            appText(TextRes.string.aninya_you_have_the_latest_version, BuildConfig.VERSION_NAME)
                        } else {
                            appText(TextRes.string.aninya_version_is_available, info.versionTag, info.apkName)
                        },
                    )
                }
                is AppResult.Error -> {
                    updateState.value = updateState.value.copy(
                        isChecking = false,
                        statusMessage = res.error.message,
                    )
                }
            }
        }
    }

    fun installAvailableUpdate() {
        val update = updateState.value.availableUpdate ?: return
        if (!appUpdater.isSupported || updateState.value.isDownloading) return

        viewModelScope.launch {
            updateState.value = updateState.value.copy(
                isDownloading = true,
                downloadProgress = 0f,
                statusMessage = appText(TextRes.string.aninya_downloading, update.apkName),
            )
            val result = appUpdater.downloadAndInstall(update) { done, total ->
                val progress = if (total > 0L) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                updateState.value = updateState.value.copy(downloadProgress = progress)
            }
            updateState.value = when (result) {
                is AppResult.Success -> updateState.value.copy(
                    isDownloading = false,
                    downloadProgress = 1f,
                    statusMessage = appText(TextRes.string.aninya_sha_256_verified_system_installer_opened),
                )
                is AppResult.Error -> updateState.value.copy(
                    isDownloading = false,
                    statusMessage = result.error.message,
                )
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
