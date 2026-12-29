package com.aninya.feature.extensions

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SettingsRepository
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.catalog.TorrServeClient
import com.aninya.data.catalog.TorrServeFile
import com.aninya.data.catalog.TorrServeTorrent
import com.aninya.provider.api.AvailableExtension
import com.aninya.provider.api.BrowseMode
import com.aninya.provider.api.ExtensionManager
import com.aninya.provider.api.ExtensionPrefItem
import com.aninya.provider.api.ExtensionRepo
import com.aninya.provider.api.InstalledExtension
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import javax.inject.Inject

enum class ExtensionBrowseTab(val label: String, val mode: BrowseMode) {
    POPULAR("Популярное", BrowseMode.POPULAR),
    LATEST("Новинки", BrowseMode.LATEST),
    SEARCH("Поиск", BrowseMode.SEARCH),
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

data class GlobalSearchHit(
    val title: String,
    val posterUrl: String?,
    val animeId: String? = null,
    val sourcePackage: String? = null,
    val remoteUrl: String? = null,
    val sourceName: String,
)

data class GlobalSearchGroup(
    val sourceId: String,
    val sourceName: String,
    val isBuiltIn: Boolean,
    val isLoading: Boolean = false,
    val items: List<GlobalSearchHit> = emptyList(),
    val error: String? = null,
)

data class GlobalSearchState(
    val query: String = "",
    val isSearching: Boolean = false,
    val groups: List<GlobalSearchGroup> = emptyList(),
)

data class TorrServeUiState(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val isConnected: Boolean = false,
    val serverVersion: String? = null,
    val isLoading: Boolean = false,
    val torrents: List<TorrServeTorrent> = emptyList(),
    val errorMessage: String? = null,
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
    private val catalogRepository: CatalogRepository,
    private val torrServeClient: TorrServeClient,
) : ViewModel() {

    private val isRefreshing = MutableStateFlow(false)
    private val downloadingPkg = MutableStateFlow<String?>(null)
    private val statusMessage = MutableStateFlow<String?>(null)
    private val _configState = MutableStateFlow(ExtensionConfigState())
    val configState: StateFlow<ExtensionConfigState> = _configState.asStateFlow()

    private val _browseState = MutableStateFlow(ExtensionBrowseState())
    val browseState: StateFlow<ExtensionBrowseState> = _browseState.asStateFlow()

    private val _globalSearchState = MutableStateFlow(GlobalSearchState())
    val globalSearchState: StateFlow<GlobalSearchState> = _globalSearchState.asStateFlow()

    private val _torrServeState = MutableStateFlow(TorrServeUiState())
    val torrServeState: StateFlow<TorrServeUiState> = _torrServeState.asStateFlow()

    private var lastRepoRefreshElapsedMs: Long = 0L
    private var browseJob: Job? = null
    private var globalSearchJob: Job? = null

    init {
        viewModelScope.launch {
            val prefs = settingsRepository.userPreferences.first()
            val (user, pass) = settingsRepository.getTorrServeCredentials()
            _torrServeState.update {
                it.copy(
                    serverUrl = prefs.torrServeUrl,
                    username = user,
                    password = pass,
                )
            }
            if (prefs.torrServeUrl.isNotBlank()) {
                refreshTorrServeTorrents(silent = true)
            }
        }
    }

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
            when (val res = extensionManager.browseSource(ext.pkg, tab.mode, query, page)) {
                is AppResult.Success -> {
                    val newItems = res.data.items.map { item ->
                        ExtensionBrowseItem(
                            title = item.title,
                            url = item.url,
                            posterUrl = item.posterUrl,
                            sourcePackage = item.sourcePackage.ifBlank { ext.pkg },
                            sourceName = item.sourceName.ifBlank { ext.name },
                        )
                    }
                    val merged = if (append) {
                        (_browseState.value.items + newItems).distinctBy { it.url }
                    } else {
                        newItems.distinctBy { it.url }
                    }
                    _browseState.value = _browseState.value.copy(
                        items = merged,
                        page = page,
                        hasNextPage = res.data.hasNextPage,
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

    // ─── Глобальный поиск по всем источникам (AniLiberty + все доверенные расширения) ───

    fun updateGlobalSearchQuery(query: String) {
        _globalSearchState.update { it.copy(query = query) }
    }

    fun submitGlobalSearch(queryOverride: String? = null) {
        val q = (queryOverride ?: _globalSearchState.value.query).trim()
        if (q.isEmpty()) return
        globalSearchJob?.cancel()

        val trustedExtensions = extensionManager.installedExtensions.value
            .filter { it.isTrusted && it.loadError == null }
        val initialGroups = buildList {
            add(
                GlobalSearchGroup(
                    sourceId = "aniliberty",
                    sourceName = "AniLiberty (каталог)",
                    isBuiltIn = true,
                    isLoading = true,
                ),
            )
            trustedExtensions.forEach { ext ->
                add(
                    GlobalSearchGroup(
                        sourceId = ext.pkg,
                        sourceName = ext.name,
                        isBuiltIn = false,
                        isLoading = true,
                    ),
                )
            }
        }
        _globalSearchState.value = GlobalSearchState(
            query = q,
            isSearching = true,
            groups = initialGroups,
        )

        globalSearchJob = viewModelScope.launch {
            try {
                supervisorScope {
                    val jobs = mutableListOf(
                        async {
                            val res = runCatching { catalogRepository.search(q) }.getOrElse {
                                AppResult.Error(AppError.Unknown(it.message ?: "Ошибка поиска"))
                            }
                            updateGlobalGroup("aniliberty") { g ->
                                when (res) {
                                    is AppResult.Success -> g.copy(
                                        isLoading = false,
                                        items = res.data.take(15).map { anime ->
                                            GlobalSearchHit(
                                                title = anime.titleRu.ifBlank { anime.titleEn.orEmpty() },
                                                posterUrl = anime.posterUrl,
                                                animeId = anime.id,
                                                sourceName = "AniLiberty",
                                            )
                                        },
                                        error = null,
                                    )
                                    is AppResult.Error -> g.copy(isLoading = false, error = res.error.message)
                                }
                            }
                        },
                    )
                    trustedExtensions.forEach { ext ->
                        jobs += async {
                            val res = runCatching {
                                extensionManager.browseSource(ext.pkg, BrowseMode.SEARCH, q, 1)
                            }.getOrElse {
                                if (it is CancellationException) throw it
                                AppResult.Error(AppError.Unknown(it.message ?: "Ошибка расширения"))
                            }
                            updateGlobalGroup(ext.pkg) { g ->
                                when (res) {
                                    is AppResult.Success -> g.copy(
                                        isLoading = false,
                                        items = res.data.items.take(15).map { item ->
                                            GlobalSearchHit(
                                                title = item.title,
                                                posterUrl = item.posterUrl,
                                                sourcePackage = item.sourcePackage.ifBlank { ext.pkg },
                                                remoteUrl = item.url,
                                                sourceName = item.sourceName.ifBlank { ext.name },
                                            )
                                        },
                                        error = null,
                                    )
                                    is AppResult.Error -> g.copy(isLoading = false, error = res.error.message)
                                }
                            }
                        }
                    }
                    jobs.awaitAll()
                }
            } finally {
                _globalSearchState.update { st ->
                    st.copy(
                        isSearching = false,
                        groups = st.groups.map { if (it.isLoading) it.copy(isLoading = false) else it },
                    )
                }
            }
        }
    }

    private fun updateGlobalGroup(sourceId: String, transform: (GlobalSearchGroup) -> GlobalSearchGroup) {
        _globalSearchState.update { st ->
            st.copy(groups = st.groups.map { g -> if (g.sourceId == sourceId) transform(g) else g })
        }
    }

    // ─── TorrServe (прямой стриминг magnet / BDRip в libmpv) ───

    fun updateTorrServeConfigFields(url: String, user: String, pass: String) {
        _torrServeState.update { it.copy(serverUrl = url, username = user, password = pass) }
    }

    fun saveAndPingTorrServe() {
        val current = _torrServeState.value
        val normalized = TorrServeClient.normalizeServerUrl(current.serverUrl)
        if (current.serverUrl.isNotBlank() && normalized == null) {
            _torrServeState.update {
                it.copy(errorMessage = "Укажите корректный HTTP/HTTPS адрес, например http://127.0.0.1:8090")
            }
            return
        }
        viewModelScope.launch {
            _torrServeState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                settingsRepository.setTorrServeConfig(
                    url = normalized.orEmpty(),
                    username = current.username,
                    password = current.password,
                )
                if (normalized.isNullOrBlank()) {
                    _torrServeState.update {
                        it.copy(
                            serverUrl = "",
                            isConnected = false,
                            serverVersion = null,
                            torrents = emptyList(),
                            isLoading = false,
                        )
                    }
                    statusMessage.value = "TorrServe отключён"
                    return@launch
                }
                when (val pingRes = torrServeClient.ping(normalized, current.username, current.password)) {
                    is AppResult.Success -> {
                        _torrServeState.update {
                            it.copy(
                                serverUrl = normalized,
                                isConnected = true,
                                serverVersion = pingRes.data,
                                errorMessage = null,
                            )
                        }
                        statusMessage.value = "TorrServe подключён (${pingRes.data})"
                        refreshTorrServeTorrents(silent = true)
                    }
                    is AppResult.Error -> {
                        _torrServeState.update {
                            it.copy(
                                isConnected = false,
                                serverVersion = null,
                                isLoading = false,
                                errorMessage = pingRes.error.message,
                            )
                        }
                    }
                }
            } finally {
                _torrServeState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun refreshTorrServeTorrents(silent: Boolean = false) {
        viewModelScope.launch {
            if (!silent) _torrServeState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                when (val res = torrServeClient.listTorrents()) {
                    is AppResult.Success -> {
                        _torrServeState.update {
                            it.copy(
                                isConnected = true,
                                torrents = res.data,
                                errorMessage = null,
                            )
                        }
                    }
                    is AppResult.Error -> {
                        if (!silent) {
                            _torrServeState.update { it.copy(isConnected = false, errorMessage = res.error.message) }
                        }
                    }
                }
            } finally {
                _torrServeState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun addTorrServeMagnet(link: String, title: String? = null) {
        val trimmed = link.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            _torrServeState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                when (val res = torrServeClient.addTorrent(link = trimmed, title = title)) {
                    is AppResult.Success -> {
                        statusMessage.value = "Добавлено в TorrServe: ${res.data.title}"
                        refreshTorrServeTorrents(silent = true)
                    }
                    is AppResult.Error -> {
                        _torrServeState.update { it.copy(errorMessage = res.error.message) }
                    }
                }
            } finally {
                _torrServeState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun removeTorrServeTorrent(hash: String) {
        viewModelScope.launch {
            when (val res = torrServeClient.removeTorrent(hash)) {
                is AppResult.Success -> {
                    _torrServeState.update { st -> st.copy(torrents = st.torrents.filterNot { it.hash == hash }) }
                    statusMessage.value = "Торрент удалён из TorrServe"
                }
                is AppResult.Error -> statusMessage.value = res.error.message
            }
        }
    }

    suspend fun resolveTorrServePlayable(
        torrentHash: String,
        file: TorrServeFile,
    ): Pair<String, Map<String, String>>? = torrServeClient.buildStreamUrlAndHeaders(torrentHash, file)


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

    companion object {
        private const val REPO_RESUME_DEBOUNCE_MS = 30_000L
    }
}
