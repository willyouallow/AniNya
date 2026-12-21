package com.aninya.feature.extensions

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SettingsRepository
import com.aninya.provider.api.AvailableExtension
import com.aninya.provider.api.ExtensionManager
import com.aninya.provider.api.ExtensionPrefItem
import com.aninya.provider.api.ExtensionRepo
import com.aninya.provider.api.InstalledExtension
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.lang.reflect.InvocationTargetException
import javax.inject.Inject
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

enum class ExtensionBrowseTab(val label: String, val modeName: String) {
    POPULAR("Популярное", "POPULAR"),
    LATEST("Новинки", "LATEST"),
    SEARCH("Поиск", "SEARCH"),
}

data class ExtensionBrowseItem(
    val title: String,
    val url: String,
    val posterUrl: String?,
    val sourcePackage: String,
    val sourceName: String,
)

data class ExtensionBrowseState(
    val target: InstalledExtension? = null,
    val tab: ExtensionBrowseTab = ExtensionBrowseTab.POPULAR,
    val query: String = "",
    val items: List<ExtensionBrowseItem> = emptyList(),
    val page: Int = 1,
    val hasNextPage: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
)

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
    @ApplicationContext private val context: Context,
    private val extensionManager: ExtensionManager,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val isRefreshing = MutableStateFlow(false)
    private val downloadingPkg = MutableStateFlow<String?>(null)
    private val statusMessage = MutableStateFlow<String?>(null)
    private val _configState = MutableStateFlow(ExtensionConfigState())
    val configState: StateFlow<ExtensionConfigState> = _configState.asStateFlow()

    private val _browseState = MutableStateFlow(ExtensionBrowseState())
    val browseState: StateFlow<ExtensionBrowseState> = _browseState.asStateFlow()

    private var lastRepoRefreshElapsedMs: Long = 0L
    private var browseJob: Job? = null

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
                lastRepoRefreshElapsedMs = SystemClock.elapsedRealtime()
                val res = extensionManager.refreshRepos()
                if (res is AppResult.Error) {
                    statusMessage.value = res.error.message
                }
            } finally {
                isRefreshing.value = false
            }
        }
    }

    /**
     * Обновляет список установленных APK на каждый ON_RESUME,
     * но сетевое обновление репозиториев выполняет не чаще одного раза в 30 секунд.
     */
    fun refreshOnResume() {
        viewModelScope.launch {
            extensionManager.refreshInstalled()
            val now = SystemClock.elapsedRealtime()
            val shouldRefreshRepos = lastRepoRefreshElapsedMs == 0L ||
                (now - lastRepoRefreshElapsedMs) >= REPO_RESUME_DEBOUNCE_MS
            if (!shouldRefreshRepos || isRefreshing.value) return@launch

            isRefreshing.value = true
            try {
                lastRepoRefreshElapsedMs = now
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
                    is AppResult.Success -> {
                        lastRepoRefreshElapsedMs = SystemClock.elapsedRealtime()
                        statusMessage.value = "Репозиторий ${res.data.label} добавлен"
                    }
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
            statusMessage.value = "${ext.name} добавлено в доверенные"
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

    fun openExtensionBrowser(ext: InstalledExtension) {
        browseJob?.cancel()
        _browseState.value = ExtensionBrowseState(
            target = ext,
            tab = ExtensionBrowseTab.POPULAR,
            query = "",
            isLoading = true,
        )
        loadBrowsePage(ext = ext, tab = ExtensionBrowseTab.POPULAR, query = "", page = 1, append = false)
    }

    fun closeExtensionBrowser() {
        browseJob?.cancel()
        browseJob = null
        _browseState.value = ExtensionBrowseState()
    }

    fun selectBrowseTab(tab: ExtensionBrowseTab) {
        val current = _browseState.value
        val target = current.target ?: return
        if (current.tab == tab && current.items.isNotEmpty() && current.errorMessage == null) return
        browseJob?.cancel()
        if (tab == ExtensionBrowseTab.SEARCH && current.query.isBlank()) {
            _browseState.value = current.copy(
                tab = tab,
                items = emptyList(),
                page = 1,
                hasNextPage = false,
                isLoading = false,
                isLoadingMore = false,
                errorMessage = null,
            )
            return
        }
        _browseState.value = current.copy(
            tab = tab,
            items = emptyList(),
            page = 1,
            hasNextPage = false,
            isLoading = true,
            isLoadingMore = false,
            errorMessage = null,
        )
        loadBrowsePage(ext = target, tab = tab, query = current.query, page = 1, append = false)
    }

    fun updateBrowseQuery(query: String) {
        _browseState.value = _browseState.value.copy(query = query)
    }

    fun submitBrowseSearch() {
        val current = _browseState.value
        val target = current.target ?: return
        val q = current.query.trim()
        if (q.isEmpty()) return
        browseJob?.cancel()
        _browseState.value = current.copy(
            tab = ExtensionBrowseTab.SEARCH,
            items = emptyList(),
            page = 1,
            hasNextPage = false,
            isLoading = true,
            isLoadingMore = false,
            errorMessage = null,
        )
        loadBrowsePage(ext = target, tab = ExtensionBrowseTab.SEARCH, query = q, page = 1, append = false)
    }

    fun loadMoreBrowsePage() {
        val current = _browseState.value
        val target = current.target ?: return
        if (current.isLoading || current.isLoadingMore || !current.hasNextPage) return
        val nextPage = current.page + 1
        _browseState.value = current.copy(isLoadingMore = true, errorMessage = null)
        loadBrowsePage(ext = target, tab = current.tab, query = current.query, page = nextPage, append = true)
    }

    fun retryBrowse() {
        val current = _browseState.value
        val target = current.target ?: return
        browseJob?.cancel()
        _browseState.value = current.copy(isLoading = true, isLoadingMore = false, errorMessage = null)
        loadBrowsePage(ext = target, tab = current.tab, query = current.query, page = 1, append = false)
    }

    private fun loadBrowsePage(
        ext: InstalledExtension,
        tab: ExtensionBrowseTab,
        query: String,
        page: Int,
        append: Boolean,
    ) {
        browseJob = viewModelScope.launch {
            when (val res = invokeBrowseSource(ext.pkg, tab.modeName, query, page)) {
                is AppResult.Success -> {
                    val (newItems, hasNext) = res.data
                    val merged = if (append) {
                        (_browseState.value.items + newItems).distinctBy { it.url }
                    } else {
                        newItems.distinctBy { it.url }
                    }
                    _browseState.value = _browseState.value.copy(
                        items = merged,
                        page = page,
                        hasNextPage = hasNext,
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = null,
                    )
                }
                is AppResult.Error -> {
                    _browseState.value = _browseState.value.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = res.error.message,
                    )
                }
            }
        }
    }

    private suspend fun invokeBrowseSource(
        packageName: String,
        modeName: String,
        query: String,
        page: Int,
    ): AppResult<Pair<List<ExtensionBrowseItem>, Boolean>> {
        if (!extensionManager.isSupported) {
            return AppResult.Error(AppError.Unknown("Обзор источников недоступен в Store-сборке"))
        }
        return try {
            val mgrClass = extensionManager.javaClass
            val loader = mgrClass.classLoader ?: javaClass.classLoader
            val modeClass = Class.forName("com.aninya.provider.aniyomi.BrowseMode", false, loader)
            val enumConstants = modeClass.enumConstants
                ?: return AppResult.Error(AppError.Unknown("Не удалось инициализировать режим обзора"))
            val modeEnum = enumConstants.firstOrNull { (it as Enum<*>).name == modeName }
                ?: enumConstants.first()
            val method = mgrClass.getMethod(
                "browseSource",
                String::class.java,
                modeClass,
                String::class.java,
                Int::class.javaPrimitiveType,
                Continuation::class.java,
            )
            val rawResult = suspendCoroutineUninterceptedOrReturn<Any?> { cont ->
                try {
                    method.invoke(extensionManager, packageName, modeEnum, query, page, cont)
                } catch (e: InvocationTargetException) {
                    throw e.targetException ?: e
                }
            }
            when (rawResult) {
                is AppResult.Error -> rawResult
                is AppResult.Success<*> -> {
                    val pageObj = rawResult.data
                        ?: return AppResult.Success(emptyList<ExtensionBrowseItem>() to false)
                    val pageClass = pageObj.javaClass
                    val rawItems = (pageClass.getMethod("getItems").invoke(pageObj) as? List<*>) ?: emptyList<Any?>()
                    val hasNext = (pageClass.getMethod("getHasNextPage").invoke(pageObj) as? Boolean) ?: false
                    val mapped = rawItems.mapNotNull { itemObj ->
                        if (itemObj == null) return@mapNotNull null
                        val itemClass = itemObj.javaClass
                        val title = (itemClass.getMethod("getTitle").invoke(itemObj) as? String).orEmpty()
                        val url = (itemClass.getMethod("getUrl").invoke(itemObj) as? String).orEmpty()
                        val posterUrl = itemClass.getMethod("getPosterUrl").invoke(itemObj) as? String
                        val srcPkg = (itemClass.getMethod("getSourcePackage").invoke(itemObj) as? String) ?: packageName
                        val srcName = (itemClass.getMethod("getSourceName").invoke(itemObj) as? String).orEmpty()
                        if (title.isBlank() || url.isBlank()) {
                            null
                        } else {
                            ExtensionBrowseItem(
                                title = title,
                                url = url,
                                posterUrl = posterUrl,
                                sourcePackage = srcPkg,
                                sourceName = srcName,
                            )
                        }
                    }
                    AppResult.Success(mapped to hasNext)
                }
                else -> AppResult.Error(AppError.Unknown("Неожиданный ответ обзора источника"))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            AppResult.Error(AppError.Unknown(e.message ?: "Ошибка обзора источника", e))
        }
    }

    private fun needsUnknownSourcesPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()

    fun installExtension(ext: AvailableExtension) {
        if (downloadingPkg.value != null) return
        viewModelScope.launch {
            downloadingPkg.value = ext.pkg
            statusMessage.value = null
            try {
                when (val res = extensionManager.downloadExtensionApk(ext)) {
                    is AppResult.Success -> {
                        val missingPermBefore = needsUnknownSourcesPermission()
                        val launched = extensionManager.triggerInstallApk(res.data)
                        statusMessage.value = when {
                            launched ->
                                "Открыт установщик для ${ext.name}. После установки вернись в AniNya и нажми «Включить»."
                            missingPermBefore || needsUnknownSourcesPermission() ->
                                "Разреши установку неизвестных приложений для AniNya в открывшихся настройках и повтори установку ${ext.name}."
                            else ->
                                "Не удалось открыть системный установщик APK для ${ext.name}"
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
        val missingPermBefore = needsUnknownSourcesPermission()
        val launched = extensionManager.triggerInstallApk(apkFile)
        statusMessage.value = when {
            launched ->
                "Открыт установщик для ${apkFile.name}. После установки вернись в AniNya и нажми «Включить»."
            missingPermBefore || needsUnknownSourcesPermission() ->
                "Разреши установку неизвестных приложений для AniNya в открывшихся настройках и выбери APK ещё раз."
            else ->
                "Не удалось открыть системный установщик APK для ${apkFile.name}"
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
            statusMessage.value = "Студия «$trimmed» уже есть в списке"
            return
        }
        current.add(0, trimmed)
        viewModelScope.launch {
            settingsRepository.setVoiceoverPriority(current)
            statusMessage.value = "⭐ «$trimmed» добавлена на 1-е место приоритета"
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

    companion object {
        private const val REPO_RESUME_DEBOUNCE_MS = 30_000L
    }
}
