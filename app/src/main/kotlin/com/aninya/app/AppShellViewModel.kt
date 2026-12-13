package com.aninya.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DohProvider
import com.aninya.core.model.MirrorProbeResult
import com.aninya.core.model.NetworkSettings
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.UserPreferences
import com.aninya.core.network.MirrorConfigManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppShellUiState(
    val networkSettings: NetworkSettings = NetworkSettings(),
    val userPreferences: UserPreferences = UserPreferences(),
    val isProbingMirrors: Boolean = false,
    val mirrorProbeResults: List<MirrorProbeResult> = emptyList(),
)

@HiltViewModel
class AppShellViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val mirrorConfigManager: MirrorConfigManager,
    private val catalogRepository: com.aninya.data.catalog.CatalogRepository,
) : ViewModel() {

    fun observeLibrary(status: com.aninya.core.model.WatchStatus) =
        catalogRepository.observeLibraryByStatus(status)

    private val probingState = MutableStateFlow(false)
    private val probeResults = MutableStateFlow<List<MirrorProbeResult>>(emptyList())

    val uiState: StateFlow<AppShellUiState> = combine(
        settingsRepository.networkSettings,
        settingsRepository.userPreferences,
        probingState,
        probeResults,
    ) { network, prefs, probing, results ->
        AppShellUiState(
            networkSettings = network,
            userPreferences = prefs,
            isProbingMirrors = probing,
            mirrorProbeResults = results,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppShellUiState(),
    )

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
}
