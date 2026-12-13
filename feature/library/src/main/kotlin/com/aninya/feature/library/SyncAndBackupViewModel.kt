package com.aninya.feature.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.data.tracker.AnixartImportPreview
import com.aninya.data.tracker.AnixartImporter
import com.aninya.data.tracker.BackupManager
import com.aninya.data.tracker.ShikimoriAccount
import com.aninya.data.tracker.ShikimoriClient
import com.aninya.data.tracker.ShikimoriSyncRepository
import com.aninya.data.tracker.WebDavConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SyncBackupUiState(
    val account: ShikimoriAccount? = null,
    val pendingSyncCount: Int = 0,
    val hasBuiltInOAuth: Boolean = false,
    val clientId: String = "",
    val clientSecret: String = "",
    val webDavConfig: WebDavConfig = WebDavConfig(),
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val anixartProgressText: String? = null,
    val anixartPreview: AnixartImportPreview? = null,
)

@HiltViewModel
class SyncAndBackupViewModel @Inject constructor(
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val anixartImporter: AnixartImporter,
    private val backupManager: BackupManager,
) : ViewModel() {

    private val localState = MutableStateFlow(
        SyncBackupUiState(
            hasBuiltInOAuth = shikimoriSyncRepository.hasBuiltInCredentials,
            clientId = shikimoriSyncRepository.getClientCredentials().first,
            clientSecret = shikimoriSyncRepository.getClientCredentials().second,
            webDavConfig = backupManager.getWebDavConfig(),
        ),
    )

    val uiState: StateFlow<SyncBackupUiState> = combine(
        shikimoriSyncRepository.account,
        shikimoriSyncRepository.pendingSyncCount,
        localState,
    ) { account, pending, local ->
        local.copy(account = account, pendingSyncCount = pending)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = localState.value,
    )

    fun openShikimoriOAuth(context: Context, clientId: String = "", useOob: Boolean = false) {
        val effectiveId = clientId.trim().ifBlank { shikimoriSyncRepository.getClientCredentials().first }
        if (effectiveId.isBlank()) {
            localState.update { it.copy(statusMessage = "Введите Client ID приложения Shikimori") }
            return
        }
        viewModelScope.launch {
            val redirect = if (useOob) ShikimoriClient.OOB_REDIRECT_URI else ShikimoriClient.DEFAULT_REDIRECT_URI
            val url = shikimoriSyncRepository.buildAuthorizeUrl(effectiveId, redirect)
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure { err ->
                localState.update { it.copy(statusMessage = "Не удалось открыть браузер: ${err.message}") }
            }
        }
    }

    fun exchangeCode(
        code: String,
        clientId: String = "",
        clientSecret: String = "",
        useOob: Boolean = false,
    ) {
        val defaults = shikimoriSyncRepository.getClientCredentials()
        val effectiveId = clientId.trim().ifBlank { defaults.first }
        val effectiveSecret = clientSecret.trim().ifBlank { defaults.second }

        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = "Выполняем вход в Shikimori...") }
            val redirect = if (useOob) ShikimoriClient.OOB_REDIRECT_URI else ShikimoriClient.DEFAULT_REDIRECT_URI
            when (val res = shikimoriSyncRepository.completeOAuthLogin(code, effectiveId, effectiveSecret, redirect)) {
                is AppResult.Success -> {
                    localState.update {
                        it.copy(
                            clientId = effectiveId,
                            clientSecret = effectiveSecret,
                            statusMessage = "Вход выполнен: ${res.data.nickname}. Синхронизируем списки...",
                        )
                    }
                    when (val sync = shikimoriSyncRepository.syncTwoWay()) {
                        is AppResult.Success -> localState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = "Вход выполнен (${res.data.nickname}) · получено ${sync.data.pulledCount}, отправлено ${sync.data.pushedCount}",
                            )
                        }
                        is AppResult.Error -> localState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = "Вход выполнен (${res.data.nickname}), но синхронизация не удалась: ${sync.error.message}",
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
            val res = shikimoriSyncRepository.syncTwoWay()
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = "Синхронизировано: отправлено ${res.data.pushedCount}, получено ${res.data.pulledCount}, ошибок ${res.data.failedCount}",
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    fun logoutShikimori() {
        shikimoriSyncRepository.logout()
        localState.update { it.copy(statusMessage = "Вышли из аккаунта Shikimori") }
    }

    fun analyzeAnixartUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null, anixartProgressText = "Чтение JSON…", anixartPreview = null) }
            val rawText = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
            if (rawText.isNullOrBlank()) {
                localState.update { it.copy(isBusy = false, anixartProgressText = null, statusMessage = "Файл пуст или не удалось прочитать") }
                return@launch
            }
            val res = anixartImporter.analyzeExportJson(rawText) { done, total ->
                localState.update { it.copy(anixartProgressText = "Сопоставление тайтлов: $done / $total") }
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
            val count = anixartImporter.commitImport(preview, alsoSyncShikimori)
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
            val stream = runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
            if (stream == null) {
                localState.update { it.copy(isBusy = false, statusMessage = "Не удалось открыть файл для записи") }
                return@launch
            }
            val res = stream.use { backupManager.exportToStream(it) }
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
            val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            if (stream == null) {
                localState.update { it.copy(isBusy = false, statusMessage = "Не удалось открыть файл бекапа") }
                return@launch
            }
            val res = stream.use { backupManager.importFromStream(it) }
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
            val res = backupManager.uploadToWebDav(config)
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
            val res = backupManager.downloadFromWebDav(config)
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
}
