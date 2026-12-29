package com.aninya.feature.extensions

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SettingsRepository
import com.aninya.provider.api.AvailableExtension
import com.aninya.provider.api.ExtensionManager
import com.aninya.provider.api.ExtensionPrefItem
import com.aninya.provider.api.ExtensionRepo
import com.aninya.provider.api.InstalledExtension
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ExtensionConfigState(
    val target: InstalledExtension? = null,
    val prefs: List<ExtensionPrefItem> = emptyList(),
    val isLoading: Boolean = false,
)

data class ExtensionsUiState(
    val isSupported: Boolean = false,
    val repos: List<ExtensionRepo> = emptyList(),
    val installed: List<InstalledExtension> = emptyList(),
    val available: List<AvailableExtension> = emptyList(),
    val voiceoverPriority: List<String> = emptyList(),
    val isRefreshing: Boolean = false,
    val downloadingPkg: String? = null,
    val statusMessage: String? = null,
)

@HiltViewModel
class ExtensionsViewModel @Inject constructor(
    private val extensionManager: ExtensionManager,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val isRefreshing = MutableStateFlow(false)
    private val downloadingPkg = MutableStateFlow<String?>(null)
    private val statusMessage = MutableStateFlow<String?>(null)
    private val _configState = MutableStateFlow(ExtensionConfigState())
    val configState: StateFlow<ExtensionConfigState> = _configState.asStateFlow()

    private val dynamicState = combine(
        isRefreshing,
        downloadingPkg,
        statusMessage,
        settingsRepository.userPreferences,
    ) { refreshing, downloading, message, prefs ->
        Quad(refreshing, downloading, message, prefs.voiceoverPriority)
    }

    val uiState: StateFlow<ExtensionsUiState> = combine(
        extensionManager.repos,
        extensionManager.installedExtensions,
        extensionManager.availableExtensions,
        dynamicState,
    ) { repos, installed, available, dyn ->
        ExtensionsUiState(
            isSupported = extensionManager.isSupported,
            repos = repos,
            installed = installed,
            available = available,
            voiceoverPriority = dyn.fourth,
            isRefreshing = dyn.first,
            downloadingPkg = dyn.second,
            statusMessage = dyn.third,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ExtensionsUiState(isSupported = extensionManager.isSupported),
    )

    fun refreshAll() {
        viewModelScope.launch {
            isRefreshing.value = true
            statusMessage.value = null
            try {
                extensionManager.refreshInstalled()
                val res = extensionManager.refreshRepos()
                if (res is AppResult.Error) {
                    statusMessage.value = res.error.message
                }
            } finally {
                isRefreshing.value = false
            }
        }
    }

    fun addRepo(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            isRefreshing.value = true
            statusMessage.value = null
            try {
                when (val res = extensionManager.addRepo(url)) {
                    is AppResult.Success -> statusMessage.value = appText(TextRes.string.aninya_repository_added, res.data.label)
                    is AppResult.Error -> statusMessage.value = res.error.message
                }
            } finally {
                isRefreshing.value = false
            }
        }
    }

    fun removeRepo(indexUrl: String) {
        viewModelScope.launch {
            extensionManager.removeRepo(indexUrl)
        }
    }

    fun trustExtension(ext: InstalledExtension) {
        viewModelScope.launch {
            extensionManager.trustExtension(ext.pkg, ext.signatureSha256)
            statusMessage.value = appText(TextRes.string.aninya_is_now_trusted, ext.name)
        }
    }

    fun untrustExtension(ext: InstalledExtension) {
        viewModelScope.launch {
            extensionManager.untrustExtension(ext.pkg)
        }
    }

    fun openExtensionConfig(ext: InstalledExtension) {
        viewModelScope.launch {
            _configState.value = ExtensionConfigState(target = ext, isLoading = true)
            val prefs = extensionManager.getExtensionPreferences(ext.pkg)
            _configState.value = ExtensionConfigState(target = ext, prefs = prefs, isLoading = false)
        }
    }

    fun updateExtensionPref(item: ExtensionPrefItem, value: Any?) {
        val target = _configState.value.target ?: return
        viewModelScope.launch {
            extensionManager.updateExtensionPreference(target.pkg, item.sourceId, item.key, value)
            val updated = extensionManager.getExtensionPreferences(target.pkg)
            _configState.value = _configState.value.copy(prefs = updated)
        }
    }

    fun closeExtensionConfig() {
        _configState.value = ExtensionConfigState()
    }

    fun installExtension(ext: AvailableExtension) {
        if (downloadingPkg.value != null) return
        viewModelScope.launch {
            downloadingPkg.value = ext.pkg
            statusMessage.value = null
            try {
                when (val res = extensionManager.downloadExtensionApk(ext)) {
                    is AppResult.Success -> {
                        val launched = extensionManager.triggerInstallApk(res.data)
                        statusMessage.value = if (launched) {
                            appText(TextRes.string.aninya_installer_opened_for_after_installation_select_refresh, ext.name)
                        } else {
                            appText(TextRes.string.aninya_could_not_open_the_apk_installer)
                        }
                    }
                    is AppResult.Error -> statusMessage.value = res.error.message
                }
            } finally {
                downloadingPkg.value = null
            }
        }
    }

    fun installLocalApk(apkFile: java.io.File) {
        val launched = extensionManager.triggerInstallApk(apkFile)
        statusMessage.value = if (launched) {
            appText(TextRes.string.aninya_installer_opened_for_after_installation_return_to, apkFile.name)
        } else {
            appText(TextRes.string.aninya_could_not_open_the_apk_installer)
        }
    }

    fun uninstallExtension(pkg: String) {
        extensionManager.triggerUninstallPackage(pkg)
    }

    fun addCustomVoiceoverStudio(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val current = uiState.value.voiceoverPriority.toMutableList()
        if (current.any { it.equals(trimmed, ignoreCase = true) }) {
            statusMessage.value = appText(TextRes.string.aninya_is_already_in_your_list, trimmed)
            return
        }
        current.add(0, trimmed)
        viewModelScope.launch {
            settingsRepository.setVoiceoverPriority(current)
            statusMessage.value = appText(TextRes.string.aninya_is_now_first_in_your_priority_list, trimmed)
        }
    }

    fun removeVoiceoverStudio(name: String) {
        val current = uiState.value.voiceoverPriority.filterNot { it.equals(name, ignoreCase = true) }
        if (current.isEmpty()) return
        viewModelScope.launch { settingsRepository.setVoiceoverPriority(current) }
    }

    fun moveVoiceoverUp(index: Int) {
        val list = uiState.value.voiceoverPriority.toMutableList()
        if (index <= 0 || index >= list.size) return
        val item = list.removeAt(index)
        list.add(index - 1, item)
        viewModelScope.launch { settingsRepository.setVoiceoverPriority(list) }
    }

    fun moveVoiceoverDown(index: Int) {
        val list = uiState.value.voiceoverPriority.toMutableList()
        if (index < 0 || index >= list.lastIndex) return
        val item = list.removeAt(index)
        list.add(index + 1, item)
        viewModelScope.launch { settingsRepository.setVoiceoverPriority(list) }
    }

    fun clearStatusMessage() {
        statusMessage.value = null
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
