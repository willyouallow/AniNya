package com.aninya.feature.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SettingsRepository
import com.aninya.data.tracker.AnixartImportPreview
import com.aninya.data.tracker.AnixartImporter
import com.aninya.data.tracker.AutoBackupScheduler
import com.aninya.data.tracker.BackupManager
import com.aninya.data.tracker.MalXmlExporter
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import com.aninya.data.tracker.ShikimoriAccount
import com.aninya.data.tracker.ShikimoriClient
import com.aninya.data.tracker.ShikimoriSyncRepository
import com.aninya.data.tracker.TrackerAccount
import com.aninya.data.tracker.WebDavConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class PendingTrackerAuth(
    val tracker: String, // "shikimori" | "anilist" | "mal"
    val codeOrToken: String,
)

data class SyncBackupUiState(
    val account: ShikimoriAccount? = null,
    val aniListAccount: TrackerAccount? = null,
    val malAccount: TrackerAccount? = null,
    val pendingSyncCount: Int = 0,
    val shikimoriPendingCount: Int = 0,
    val aniListPendingCount: Int = 0,
    val malPendingCount: Int = 0,
    val failedSyncCount: Int = 0,
    val hasBuiltInOAuth: Boolean = false,
    val hasBuiltInAniListOAuth: Boolean = false,
    val hasBuiltInMalOAuth: Boolean = false,
    val clientId: String = "",
    val clientSecret: String = "",
    val aniListClientId: String = "",
    val malClientId: String = "",
    val webDavConfig: WebDavConfig = WebDavConfig(),
    val autoBackupIntervalDays: Int = 0,
    val autoBackupWifiOnly: Boolean = true,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val anixartProgressText: String? = null,
    val anixartPreview: AnixartImportPreview? = null,
) {
    val connectedTrackersCount: Int
        get() = listOfNotNull(account, aniListAccount, malAccount).size
}

@HiltViewModel
class SyncAndBackupViewModel @Inject constructor(
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
    private val malXmlExporter: MalXmlExporter,
    private val anixartImporter: AnixartImporter,
    private val backupManager: BackupManager,
    private val settingsRepository: SettingsRepository,
    private val autoBackupScheduler: AutoBackupScheduler,
) : ViewModel() {

    private val localState = MutableStateFlow(
        SyncBackupUiState(
            hasBuiltInOAuth = shikimoriSyncRepository.hasBuiltInCredentials,
            hasBuiltInAniListOAuth = multiTrackerSyncCoordinator.hasBuiltInAniListClientId,
            hasBuiltInMalOAuth = multiTrackerSyncCoordinator.hasBuiltInMalClientId,
        ),
    )

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val (customShikiId, customShikiSecret) = shikimoriSyncRepository.getCustomClientCredentials()
                LoadedCredentials(
                    shikiClientId = customShikiId,
                    shikiClientSecret = customShikiSecret,
                    aniListClientId = multiTrackerSyncCoordinator.getCustomAniListClientId(),
                    malClientId = multiTrackerSyncCoordinator.getCustomMalClientId(),
                    webDavConfig = backupManager.getWebDavConfig(),
                )
            }
            localState.update {
                it.copy(
                    clientId = loaded.shikiClientId,
                    clientSecret = loaded.shikiClientSecret,
                    aniListClientId = loaded.aniListClientId,
                    malClientId = loaded.malClientId,
                    webDavConfig = loaded.webDavConfig,
                )
            }
        }
    }

    private val queueCountsFlow = combine(
        multiTrackerSyncCoordinator.shikimoriPendingCount,
        multiTrackerSyncCoordinator.aniListPendingCount,
        multiTrackerSyncCoordinator.malPendingCount,
        multiTrackerSyncCoordinator.failedSyncCount,
    ) { shikiPending, aniListPending, malPending, failed ->
        QueueCountsSnapshot(
            shikimoriPending = shikiPending,
            aniListPending = aniListPending,
            malPending = malPending,
            failed = failed,
        )
    }

    private val accountsFlow = combine(
        shikimoriSyncRepository.account,
        multiTrackerSyncCoordinator.aniListAccount,
        multiTrackerSyncCoordinator.malAccount,
        queueCountsFlow,
    ) { shiki, anilist, mal, counts ->
        AccountsSnapshot(shiki, anilist, mal, counts)
    }

    val uiState: StateFlow<SyncBackupUiState> = combine(
        accountsFlow,
        localState,
        settingsRepository.userPreferences,
    ) { acc, local, prefs ->
        val c = acc.counts
        local.copy(
            account = acc.shiki,
            aniListAccount = acc.aniList,
            malAccount = acc.mal,
            pendingSyncCount = c.shikimoriPending + c.aniListPending + c.malPending,
            shikimoriPendingCount = c.shikimoriPending,
            aniListPendingCount = c.aniListPending,
            malPendingCount = c.malPending,
            failedSyncCount = c.failed,
            autoBackupIntervalDays = prefs.autoBackupIntervalDays,
            autoBackupWifiOnly = prefs.autoBackupWifiOnly,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = localState.value,
    )

    fun updateAutoBackupSchedule(intervalDays: Int, wifiOnly: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutoBackupConfig(intervalDays, wifiOnly)
            autoBackupScheduler.syncSchedule(intervalDays, wifiOnly)
            val msg = if (intervalDays <= 0) {
                "Авто-бэкап на WebDAV отключён"
            } else {
                val net = if (wifiOnly) "только по Wi-Fi" else "при любой сети"
                "Авто-бэкап на WebDAV включён: раз в $intervalDays дн. ($net)"
            }
            localState.update { it.copy(statusMessage = msg) }
        }
    }

    fun syncAllTrackersNow() {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = "Синхронизируем подключённые трекеры…") }
            val report = withContext(Dispatchers.IO) {
                multiTrackerSyncCoordinator.syncAllConnected()
            }
            localState.update {
                it.copy(
                    isBusy = false,
                    statusMessage = if (report.isEmpty()) "Нет подключённых трекеров" else report.joinToString("\n"),
                )
            }
        }
    }

    fun retryFailedSyncs() {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = "Повторяем неудачные синхронизации…") }
            val report = withContext(Dispatchers.IO) {
                multiTrackerSyncCoordinator.retryFailedSyncs()
            }
            localState.update {
                it.copy(
                    isBusy = false,
                    statusMessage = if (report.isEmpty()) {
                        "Нет подключённых трекеров"
                    } else {
                        "Повтор выполнен:\n" + report.joinToString("\n")
                    },
                )
            }
        }
    }

    // --- Shikimori ---

    fun openShikimoriOAuth(
        context: Context,
        clientId: String = "",
        clientSecret: String = "",
        useOob: Boolean = false,
    ) {
        val trimmedId = clientId.trim()
        val trimmedSecret = clientSecret.trim()
        val prevState = localState.value
        val shouldPersistCredentials = trimmedId.isNotBlank() ||
            trimmedSecret.isNotBlank() ||
            trimmedId != prevState.clientId ||
            trimmedSecret != prevState.clientSecret

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (shouldPersistCredentials) {
                    shikimoriSyncRepository.saveClientCredentials(trimmedId, trimmedSecret)
                }
                val effectiveId = trimmedId.ifBlank { shikimoriSyncRepository.getClientCredentials().first }
                if (effectiveId.isBlank()) {
                    return@withContext null
                }
                val redirect = if (useOob) ShikimoriClient.OOB_REDIRECT_URI else ShikimoriClient.DEFAULT_REDIRECT_URI
                val url = shikimoriSyncRepository.buildAuthorizeUrl(effectiveId, redirect)
                val (customId, customSecret) = shikimoriSyncRepository.getCustomClientCredentials()
                Triple(url, customId, customSecret)
            }
            if (result == null) {
                localState.update { it.copy(statusMessage = "Введите Client ID приложения Shikimori") }
                return@launch
            }
            val (url, customId, customSecret) = result
            localState.update { it.copy(clientId = customId, clientSecret = customSecret) }
            openUrlInBrowser(context, url)
        }
    }

    fun exchangeCode(
        code: String,
        clientId: String = "",
        clientSecret: String = "",
        useOob: Boolean = false,
    ) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = "Выполняем вход в Shikimori...") }
            val (effectiveId, effectiveSecret) = withContext(Dispatchers.IO) {
                val defaults = shikimoriSyncRepository.getClientCredentials()
                clientId.trim().ifBlank { defaults.first } to clientSecret.trim().ifBlank { defaults.second }
            }
            val redirect = if (useOob) ShikimoriClient.OOB_REDIRECT_URI else ShikimoriClient.DEFAULT_REDIRECT_URI
            val res = withContext(Dispatchers.IO) {
                shikimoriSyncRepository.completeOAuthLogin(code, effectiveId, effectiveSecret, redirect)
            }
            when (res) {
                is AppResult.Success -> {
                    val (customId, customSecret) = withContext(Dispatchers.IO) {
                        shikimoriSyncRepository.getCustomClientCredentials()
                    }
                    localState.update {
                        it.copy(
                            clientId = customId,
                            clientSecret = customSecret,
                            statusMessage = "Вход выполнен: ${res.data.nickname}. Синхронизируем списки...",
                        )
                    }
                    when (val sync = withContext(Dispatchers.IO) { shikimoriSyncRepository.syncTwoWay() }) {
                        is AppResult.Success -> localState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = "Shikimori (${res.data.nickname}) · получено ${sync.data.pulledCount}, отправлено ${sync.data.pushedCount}",
                            )
                        }
                        is AppResult.Error -> localState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = "Вход выполнен (${res.data.nickname}), но синк не удался: ${sync.error.message}",
                            )
                        }
                    }
                }
                is AppResult.Error -> localState.update {
                    it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    fun syncShikimoriNow() {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null) }
            val res = withContext(Dispatchers.IO) { shikimoriSyncRepository.syncTwoWay() }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = "Shikimori: отправлено ${res.data.pushedCount}, получено ${res.data.pulledCount}, ошибок ${res.data.failedCount}",
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    fun logoutShikimori() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { shikimoriSyncRepository.logout() }
            localState.update { it.copy(statusMessage = "Вышли из аккаунта Shikimori") }
        }
    }

    // --- AniList ---

    fun openAniListOAuth(context: Context, clientId: String = "") {
        val trimmedId = clientId.trim()
        val clearedCustom = trimmedId.isBlank() && localState.value.aniListClientId.isNotBlank()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val effectiveId = when {
                    trimmedId.isNotBlank() -> trimmedId
                    clearedCustom && multiTrackerSyncCoordinator.hasBuiltInAniListClientId -> ""
                    else -> multiTrackerSyncCoordinator.getAniListClientId()
                }
                if (effectiveId.isBlank() && !multiTrackerSyncCoordinator.hasBuiltInAniListClientId) {
                    return@withContext null
                }
                val url = multiTrackerSyncCoordinator.buildAniListAuthUrl(effectiveId)
                val customId = multiTrackerSyncCoordinator.getCustomAniListClientId()
                url to customId
            }
            if (result == null) {
                localState.update {
                    it.copy(
                        statusMessage = "Укажите AniList Client ID (создаётся за 10 сек на anilist.co/settings/developer с Redirect URL aninya://auth/anilist)",
                    )
                }
                return@launch
            }
            val (url, customId) = result
            localState.update { it.copy(aniListClientId = customId) }
            openUrlInBrowser(context, url)
        }
    }

    fun completeAniListLogin(rawTokenOrUri: String) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = "Подключаем AniList…") }
            val res = withContext(Dispatchers.IO) {
                multiTrackerSyncCoordinator.completeAniListLogin(rawTokenOrUri)
            }
            when (res) {
                is AppResult.Success -> {
                    localState.update { it.copy(statusMessage = "Вход AniList (${res.data.username}). Синхронизируем…") }
                    when (val sync = withContext(Dispatchers.IO) { multiTrackerSyncCoordinator.syncAniListTwoWay() }) {
                        is AppResult.Success -> localState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = "AniList (${res.data.username}) · получено ${sync.data.pulledCount}, отправлено ${sync.data.pushedCount}",
                            )
                        }
                        is AppResult.Error -> localState.update {
                            it.copy(isBusy = false, statusMessage = "AniList подключён (${res.data.username}), но синк: ${sync.error.message}")
                        }
                    }
                }
                is AppResult.Error -> localState.update { it.copy(isBusy = false, statusMessage = res.error.message) }
            }
        }
    }

    fun syncAniListNow() {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null) }
            when (val res = withContext(Dispatchers.IO) { multiTrackerSyncCoordinator.syncAniListTwoWay() }) {
                is AppResult.Success -> localState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = "AniList: отправлено ${res.data.pushedCount}, получено ${res.data.pulledCount}, ошибок ${res.data.failedCount}",
                    )
                }
                is AppResult.Error -> localState.update { it.copy(isBusy = false, statusMessage = res.error.message) }
            }
        }
    }

    fun logoutAniList() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { multiTrackerSyncCoordinator.logoutAniList() }
            localState.update { it.copy(statusMessage = "Вышли из аккаунта AniList") }
        }
    }

    // --- MyAnimeList ---

    fun openMalOAuth(context: Context, clientId: String = "") {
        val trimmedId = clientId.trim()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val effectiveId = trimmedId.ifBlank { multiTrackerSyncCoordinator.getMalClientId() }
                if (effectiveId.isBlank()) {
                    return@withContext null
                }
                val url = multiTrackerSyncCoordinator.buildMalAuthUrl(effectiveId)
                val customId = multiTrackerSyncCoordinator.getCustomMalClientId()
                url to customId
            }
            if (result == null) {
                localState.update {
                    it.copy(
                        statusMessage = "Укажите MAL Client ID (myanimelist.net/apiconfig, Redirect URL: aninya://auth/mal)",
                    )
                }
                return@launch
            }
            val (url, customId) = result
            localState.update { it.copy(malClientId = customId) }
            openUrlInBrowser(context, url)
        }
    }

    fun completeMalLogin(code: String, clientId: String = "") {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = "Подключаем MyAnimeList…") }
            val res = withContext(Dispatchers.IO) {
                multiTrackerSyncCoordinator.completeMalLogin(code, clientId)
            }
            when (res) {
                is AppResult.Success -> {
                    localState.update { it.copy(statusMessage = "Вход MAL (${res.data.username}). Синхронизируем…") }
                    when (val sync = withContext(Dispatchers.IO) { multiTrackerSyncCoordinator.syncMalTwoWay() }) {
                        is AppResult.Success -> localState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = "MyAnimeList (${res.data.username}) · получено ${sync.data.pulledCount}, отправлено ${sync.data.pushedCount}",
                            )
                        }
                        is AppResult.Error -> localState.update {
                            it.copy(isBusy = false, statusMessage = "MAL подключён (${res.data.username}), но синк: ${sync.error.message}")
                        }
                    }
                }
                is AppResult.Error -> localState.update { it.copy(isBusy = false, statusMessage = res.error.message) }
            }
        }
    }

    fun syncMalNow() {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null) }
            when (val res = withContext(Dispatchers.IO) { multiTrackerSyncCoordinator.syncMalTwoWay() }) {
                is AppResult.Success -> localState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = "MyAnimeList: отправлено ${res.data.pushedCount}, получено ${res.data.pulledCount}, ошибок ${res.data.failedCount}",
                    )
                }
                is AppResult.Error -> localState.update { it.copy(isBusy = false, statusMessage = res.error.message) }
            }
        }
    }

    fun logoutMal() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { multiTrackerSyncCoordinator.logoutMal() }
            localState.update { it.copy(statusMessage = "Вышли из аккаунта MyAnimeList") }
        }
    }

    // --- MAL XML Export & Import ---

    fun exportMalXmlToUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = "Формируем MAL XML…") }
            val username = uiState.value.malAccount?.username
                ?: uiState.value.account?.nickname
                ?: uiState.value.aniListAccount?.username
                ?: "AniNyaUser"
            val res = withContext(Dispatchers.IO) {
                val stream = runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
                    ?: return@withContext null
                stream.use { malXmlExporter.exportToStream(it, username) }
            }
            if (res == null) {
                localState.update { it.copy(isBusy = false, statusMessage = "Не удалось открыть файл для записи") }
                return@launch
            }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = "MAL XML сохранён: экспортировано ${res.data.exportedCount} тайтлов" +
                            if (res.data.skippedWithoutMalId > 0) " (пропущено без MAL ID: ${res.data.skippedWithoutMalId})" else "",
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    fun importMalXmlFromUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = "Импортируем MAL XML…") }
            val res = withContext(Dispatchers.IO) {
                val bytes = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
                if (bytes == null || bytes.isEmpty()) {
                    return@withContext null
                }
                malXmlExporter.importFromBytes(bytes)
            }
            if (res == null) {
                localState.update { it.copy(isBusy = false, statusMessage = "Файл XML пуст или недоступен") }
                return@launch
            }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = "MAL XML импортирован: добавлено/обновлено ${res.data.importedCount} из ${res.data.totalParsed} тайтлов",
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    // --- Anixart & Backups ---

    fun analyzeAnixartUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null, anixartProgressText = "Чтение JSON…", anixartPreview = null) }
            val res = withContext(Dispatchers.IO) {
                val rawText = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
                if (rawText.isNullOrBlank()) {
                    return@withContext null
                }
                anixartImporter.analyzeExportJson(rawText) { done, total ->
                    localState.update { it.copy(anixartProgressText = "Сопоставление тайтлов: $done / $total") }
                }
            }
            if (res == null) {
                localState.update { it.copy(isBusy = false, anixartProgressText = null, statusMessage = "Файл пуст или не удалось прочитать") }
                return@launch
            }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        anixartProgressText = null,
                        anixartPreview = res.data,
                        statusMessage = "Найдено ${res.data.matched.size} из ${res.data.totalParsed} тайтлов",
                    )
                    is AppResult.Error -> it.copy(
                        isBusy = false,
                        anixartProgressText = null,
                        statusMessage = res.error.message,
                    )
                }
            }
        }
    }

    fun commitAnixartImport(alsoSyncShikimori: Boolean) {
        val preview = localState.value.anixartPreview ?: return
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true) }
            val count = withContext(Dispatchers.IO) {
                anixartImporter.commitImport(preview, alsoSyncShikimori)
            }
            localState.update {
                it.copy(
                    isBusy = false,
                    anixartPreview = null,
                    statusMessage = "Импортировано в библиотеку: $count тайтлов" +
                        if (alsoSyncShikimori) " (поставлено в очередь Shikimori)" else "",
                )
            }
        }
    }

    fun dismissAnixartPreview() {
        localState.update { it.copy(anixartPreview = null) }
    }

    fun exportBackupToUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null) }
            val res = withContext(Dispatchers.IO) {
                val stream = runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
                    ?: return@withContext null
                stream.use { backupManager.exportToStream(it) }
            }
            if (res == null) {
                localState.update { it.copy(isBusy = false, statusMessage = "Не удалось открыть файл для записи") }
                return@launch
            }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = "Бекап сохранён: ${res.data.libraryCount} тайтлов, ${res.data.progressCount} серий прогресса",
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    fun importBackupFromUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null) }
            val res = withContext(Dispatchers.IO) {
                val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
                    ?: return@withContext null
                stream.use { backupManager.importFromStream(it) }
            }
            if (res == null) {
                localState.update { it.copy(isBusy = false, statusMessage = "Не удалось открыть файл бекапа") }
                return@launch
            }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = "Бекап восстановлен: ${res.data.libraryCount} тайтлов, ${res.data.progressCount} серий, ${res.data.mappingCount} привязок",
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    fun uploadWebDav(config: WebDavConfig) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null, webDavConfig = config) }
            val res = withContext(Dispatchers.IO) {
                backupManager.uploadToWebDav(config)
            }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = "Бекап загружен на WebDAV (${res.data.libraryCount} тайтлов)",
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    fun downloadWebDav(config: WebDavConfig) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null, webDavConfig = config) }
            val res = withContext(Dispatchers.IO) {
                backupManager.downloadFromWebDav(config)
            }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = "Восстановлено с WebDAV: ${res.data.libraryCount} тайтлов, ${res.data.progressCount} серий",
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    private fun openUrlInBrowser(context: Context, url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { err ->
            localState.update { it.copy(statusMessage = "Не удалось открыть браузер: ${err.message}") }
        }
    }

    private data class LoadedCredentials(
        val shikiClientId: String,
        val shikiClientSecret: String,
        val aniListClientId: String,
        val malClientId: String,
        val webDavConfig: WebDavConfig,
    )

    private data class QueueCountsSnapshot(
        val shikimoriPending: Int,
        val aniListPending: Int,
        val malPending: Int,
        val failed: Int,
    )

    private data class AccountsSnapshot(
        val shiki: ShikimoriAccount?,
        val aniList: TrackerAccount?,
        val mal: TrackerAccount?,
        val counts: QueueCountsSnapshot,
    )
}
