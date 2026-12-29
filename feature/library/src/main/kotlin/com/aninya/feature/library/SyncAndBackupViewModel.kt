package com.aninya.feature.library

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aninya.core.common.AppResult
import com.aninya.data.tracker.AnixartImportPreview
import com.aninya.data.tracker.AnixartImporter
import com.aninya.data.tracker.BackupManager
import com.aninya.data.tracker.MalXmlExporter
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import com.aninya.data.tracker.ShikimoriAccount
import com.aninya.data.tracker.ShikimoriClient
import com.aninya.data.tracker.ShikimoriSyncRepository
import com.aninya.data.tracker.TrackerAccount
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

class PendingTrackerAuth(
    val tracker: String, // "shikimori" | "anilist" | "mal"
    val codeOrToken: String,
    val clientId: String,
    val clientSecret: String,
)

data class SyncBackupUiState(
    val account: ShikimoriAccount? = null,
    val aniListAccount: TrackerAccount? = null,
    val malAccount: TrackerAccount? = null,
    val pendingSyncCount: Int = 0,
    val failedSyncCount: Int = 0,
    val legacySyncCount: Int = 0,
    val hasBuiltInOAuth: Boolean = false,
    val hasBuiltInAniListOAuth: Boolean = false,
    val hasBuiltInMalOAuth: Boolean = false,
    val clientId: String = "",
    val clientSecret: String = "",
    val aniListClientId: String = "",
    val malClientId: String = "",
    val webDavConfig: WebDavConfig = WebDavConfig(),
    val scheduledDestination: String? = null,
    val backupDays: Int = 1,
    val unmeteredOnly: Boolean = true,
    val lastBackupAttempt: com.aninya.data.tracker.BackupAttempt? = null,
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
    private val schedule: com.aninya.data.tracker.ScheduledBackup,
    private val sessions: com.aninya.data.tracker.OAuthSessions,
) : ViewModel() {

    private val localState = MutableStateFlow(
        SyncBackupUiState(
            hasBuiltInOAuth = shikimoriSyncRepository.hasBuiltInCredentials,
            hasBuiltInAniListOAuth = multiTrackerSyncCoordinator.hasBuiltInAniListClientId,
            hasBuiltInMalOAuth = multiTrackerSyncCoordinator.hasBuiltInMalClientId,
            clientId = shikimoriSyncRepository.getClientCredentials().first,
            clientSecret = shikimoriSyncRepository.getClientCredentials().second,
            aniListClientId = multiTrackerSyncCoordinator.getAniListClientId(),
            malClientId = multiTrackerSyncCoordinator.getMalClientId(),
            webDavConfig = backupManager.getWebDavConfig(),
            scheduledDestination = schedule.destination()?.baseUrl,
            backupDays = schedule.intervalDays, unmeteredOnly = schedule.wifiOnly,
        ),
    )

    private val accountsFlow = combine(
        shikimoriSyncRepository.account,
        multiTrackerSyncCoordinator.aniListAccount,
        multiTrackerSyncCoordinator.malAccount,
        shikimoriSyncRepository.pendingSyncCount,
    ) { shiki, anilist, mal, pending ->
        AccountsSnapshot(shiki, anilist, mal, pending)
    }

    val uiState: StateFlow<SyncBackupUiState> = combine(
        accountsFlow,
        localState,
        multiTrackerSyncCoordinator.failedCount,
        multiTrackerSyncCoordinator.unassignedCount,
        schedule.lastAttempt,
    ) { acc, local, failed, unassigned, attempt ->
        local.copy(
            account = acc.shiki,
            aniListAccount = acc.aniList,
            malAccount = acc.mal,
            pendingSyncCount = acc.pending,
            failedSyncCount = failed,
            legacySyncCount = unassigned,
            lastBackupAttempt = attempt,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = localState.value,
    )

    fun claimLegacyQueue() {
        viewModelScope.launch { multiTrackerSyncCoordinator.claimLegacyQueue() }
    }

    fun syncAllTrackersNow() {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = appText(TextRes.string.aninya_syncing_connected_trackers)) }
            val report = multiTrackerSyncCoordinator.syncAllConnected()
            localState.update {
                it.copy(
                    isBusy = false,
                    statusMessage = if (report.isEmpty()) appText(TextRes.string.aninya_no_trackers_connected) else report.joinToString("\n"),
                )
            }
        }
    }

    // --- Shikimori ---

    fun openShikimoriOAuth(context: Context, clientId: String, clientSecret: String, useOob: Boolean) {
        val effectiveId = clientId.trim().ifBlank { shikimoriSyncRepository.getClientCredentials().first }
        if (effectiveId.isBlank()) {
            localState.update { it.copy(statusMessage = appText(TextRes.string.aninya_enter_the_shikimori_client_id)) }
            return
        }
        viewModelScope.launch {
            val redirect = if (useOob) ShikimoriClient.OOB_REDIRECT_URI else ShikimoriClient.DEFAULT_REDIRECT_URI
            val url = shikimoriSyncRepository.buildAuthorizeUrl(effectiveId, redirect)
            openUrlInBrowser(
                context, url, if (useOob) null else "shikimori", effectiveId,
                clientSecret.trim().ifBlank { shikimoriSyncRepository.getClientCredentials().second },
            )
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
            localState.update { it.copy(isBusy = true, statusMessage = appText(TextRes.string.aninya_signing_in_to_shikimori)) }
            val redirect = if (useOob) ShikimoriClient.OOB_REDIRECT_URI else ShikimoriClient.DEFAULT_REDIRECT_URI
            when (val res = shikimoriSyncRepository.completeOAuthLogin(code, effectiveId, effectiveSecret, redirect)) {
                is AppResult.Success -> {
                    localState.update {
                        it.copy(
                            clientId = effectiveId,
                            clientSecret = effectiveSecret,
                            statusMessage = appText(TextRes.string.aninya_signed_in_as_syncing_lists, res.data.nickname),
                        )
                    }
                    when (val sync = shikimoriSyncRepository.syncTwoWay()) {
                        is AppResult.Success -> localState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = appText(TextRes.string.aninya_shikimori_received_sent, res.data.nickname, sync.data.pulledCount, sync.data.pushedCount),
                            )
                        }
                        is AppResult.Error -> localState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = appText(TextRes.string.aninya_signed_in_as_sync_failed, res.data.nickname, sync.error.message),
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
                        statusMessage = appText(TextRes.string.aninya_shikimori_sent_received_errors, res.data.pushedCount, res.data.pulledCount, res.data.failedCount),
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    private fun signOut(message: Int, logout: suspend () -> Boolean) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true) }
            val success = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { logout() }
            val result = if (success) message else TextRes.string.sign_out_failed
            localState.update { it.copy(isBusy = false, statusMessage = appText(result)) }
        }
    }

    fun logoutShikimori() {
        signOut(TextRes.string.aninya_signed_out_of_shikimori) { shikimoriSyncRepository.logout() }
    }

    // --- AniList ---

    fun openAniListOAuth(context: Context, clientId: String = "") {
        val effectiveId = clientId.trim().ifBlank { multiTrackerSyncCoordinator.getAniListClientId() }
        if (effectiveId.isBlank()) {
            localState.update { it.copy(statusMessage = appText(TextRes.string.aninya_enter_an_anilist_client_id_from_anilist)) }
            return
        }
        val url = multiTrackerSyncCoordinator.buildAniListAuthUrl(effectiveId)
        localState.update { it.copy(aniListClientId = effectiveId) }
        openUrlInBrowser(context, url, "anilist", effectiveId)
    }

    fun completeAniListLogin(rawTokenOrUri: String, clientId: String = "") {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = appText(TextRes.string.aninya_connecting_anilist)) }
            when (val res = multiTrackerSyncCoordinator.completeAniListLogin(rawTokenOrUri, clientId)) {
                is AppResult.Success -> {
                    localState.update { it.copy(statusMessage = appText(TextRes.string.aninya_signed_in_to_anilist_as_syncing, res.data.username)) }
                    when (val sync = multiTrackerSyncCoordinator.syncAniListTwoWay()) {
                        is AppResult.Success -> localState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = appText(TextRes.string.aninya_anilist_received_sent, res.data.username, sync.data.pulledCount, sync.data.pushedCount),
                            )
                        }
                        is AppResult.Error -> localState.update {
                            it.copy(isBusy = false, statusMessage = appText(TextRes.string.aninya_connected_to_anilist_as_sync_failed, res.data.username, sync.error.message))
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
            when (val res = multiTrackerSyncCoordinator.syncAniListTwoWay()) {
                is AppResult.Success -> localState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = appText(TextRes.string.aninya_anilist_sent_received_errors, res.data.pushedCount, res.data.pulledCount, res.data.failedCount),
                    )
                }
                is AppResult.Error -> localState.update { it.copy(isBusy = false, statusMessage = res.error.message) }
            }
        }
    }

    fun logoutAniList() {
        signOut(TextRes.string.aninya_signed_out_of_anilist) { multiTrackerSyncCoordinator.logoutAniList() }
    }

    // --- MyAnimeList ---

    fun openMalOAuth(context: Context, clientId: String = "") {
        val effectiveId = clientId.trim().ifBlank { multiTrackerSyncCoordinator.getMalClientId() }
        if (effectiveId.isBlank()) {
            localState.update { it.copy(statusMessage = appText(TextRes.string.aninya_enter_a_mal_client_id_from_myanimelist)) }
            return
        }
        val url = multiTrackerSyncCoordinator.buildMalAuthUrl(effectiveId)
        localState.update { it.copy(malClientId = effectiveId) }
        openUrlInBrowser(context, url, "mal", effectiveId)
    }

    fun completeMalLogin(code: String, clientId: String = "") {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = appText(TextRes.string.aninya_connecting_myanimelist)) }
            when (val res = multiTrackerSyncCoordinator.completeMalLogin(code, clientId)) {
                is AppResult.Success -> {
                    localState.update { it.copy(statusMessage = appText(TextRes.string.aninya_signed_in_to_mal_as_syncing, res.data.username)) }
                    when (val sync = multiTrackerSyncCoordinator.syncMalTwoWay()) {
                        is AppResult.Success -> localState.update {
                            it.copy(
                                isBusy = false,
                                statusMessage = appText(TextRes.string.aninya_myanimelist_received_sent, res.data.username, sync.data.pulledCount, sync.data.pushedCount),
                            )
                        }
                        is AppResult.Error -> localState.update {
                            it.copy(isBusy = false, statusMessage = appText(TextRes.string.aninya_connected_to_mal_as_sync_failed, res.data.username, sync.error.message))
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
            when (val res = multiTrackerSyncCoordinator.syncMalTwoWay()) {
                is AppResult.Success -> localState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = appText(TextRes.string.aninya_myanimelist_sent_received_errors, res.data.pushedCount, res.data.pulledCount, res.data.failedCount),
                    )
                }
                is AppResult.Error -> localState.update { it.copy(isBusy = false, statusMessage = res.error.message) }
            }
        }
    }

    fun logoutMal() {
        signOut(TextRes.string.aninya_signed_out_of_myanimelist) { multiTrackerSyncCoordinator.logoutMal() }
    }

    // --- MAL XML Export & Import ---

    fun exportMalXmlToUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = appText(TextRes.string.aninya_preparing_mal_xml)) }
            val stream = runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
            if (stream == null) {
                localState.update { it.copy(isBusy = false, statusMessage = appText(TextRes.string.aninya_could_not_open_file_for_writing)) }
                return@launch
            }
            val username = uiState.value.malAccount?.username
                ?: uiState.value.account?.nickname
                ?: uiState.value.aniListAccount?.username
                ?: "AniNyaUser"
            val res = stream.use { malXmlExporter.exportToStream(it, username) }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = appText(TextRes.string.aninya_mal_xml_saved_titles_exported, res.data.exportedCount) +
                            if (res.data.skippedWithoutMalId > 0) appText(TextRes.string.aninya_skipped_without_a_mal_id, res.data.skippedWithoutMalId) else "",
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    fun importMalXmlFromUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = appText(TextRes.string.aninya_importing_mal_xml)) }
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes == null || bytes.isEmpty()) {
                localState.update { it.copy(isBusy = false, statusMessage = appText(TextRes.string.aninya_xml_file_is_empty_or_unavailable)) }
                return@launch
            }
            val res = malXmlExporter.importFromBytes(bytes)
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = appText(TextRes.string.aninya_mal_xml_imported_added_or_updated_of, res.data.importedCount, res.data.totalParsed),
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    // --- Anixart & Backups ---

    fun analyzeAnixartUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null, anixartProgressText = appText(TextRes.string.aninya_reading_json), anixartPreview = null) }
            val rawText = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
            if (rawText.isNullOrBlank()) {
                localState.update { it.copy(isBusy = false, anixartProgressText = null, statusMessage = appText(TextRes.string.aninya_file_is_empty_or_unreadable)) }
                return@launch
            }
            val res = anixartImporter.analyzeExportJson(rawText) { done, total ->
                localState.update { it.copy(anixartProgressText = appText(TextRes.string.aninya_matching_titles, done, total)) }
            }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        anixartProgressText = null,
                        anixartPreview = res.data,
                        statusMessage = appText(TextRes.string.aninya_matched_of_titles, res.data.matched.size, res.data.totalParsed),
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
                    statusMessage = appText(TextRes.string.aninya_imported_titles_into_the_library, count) +
                        if (alsoSyncShikimori) appText(TextRes.string.aninya_queued_for_shikimori) else "",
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
                localState.update { it.copy(isBusy = false, statusMessage = appText(TextRes.string.aninya_could_not_open_file_for_writing)) }
                return@launch
            }
            val res = stream.use { backupManager.exportToStream(it) }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = appText(TextRes.string.aninya_backup_saved_titles_and_progress_for_episodes, res.data.libraryCount, res.data.progressCount),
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
                localState.update { it.copy(isBusy = false, statusMessage = appText(TextRes.string.aninya_could_not_open_backup_file)) }
                return@launch
            }
            val res = stream.use { backupManager.importFromStream(it) }
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = appText(TextRes.string.aninya_backup_restored_titles_episodes_source_links, res.data.libraryCount, res.data.progressCount, res.data.mappingCount),
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    fun changeBackupSchedule(days: Int, unmetered: Boolean) {
        val current = schedule.destination() ?: return
        setScheduledBackup(current, days, unmetered)
    }

    fun setScheduledBackup(
        config: WebDavConfig?,
        days: Int = schedule.intervalDays,
        unmetered: Boolean = schedule.wifiOnly,
    ) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true) }
            val saved = schedule.setDestination(config, days, unmetered)
            localState.update {
                it.copy(
                    isBusy = false,
                    backupDays = schedule.intervalDays, unmeteredOnly = schedule.wifiOnly,
                    scheduledDestination = if (saved) config?.baseUrl else it.scheduledDestination,
                    statusMessage = when {
                        !saved -> appText(TextRes.string.aninya_could_not_update_the_schedule_check_the)
                        config == null -> appText(TextRes.string.aninya_automatic_backups_disabled)
                        else -> appText(TextRes.string.aninya_daily_backup_enabled_for, config.baseUrl)
                    },
                )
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
                        statusMessage = appText(TextRes.string.aninya_backup_uploaded_to_webdav_titles, res.data.libraryCount),
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    fun backupFilename(automatic: Boolean) = backupManager.backupFilename(automatic)

    fun downloadWebDav(config: WebDavConfig, automatic: Boolean, filename: String) {
        viewModelScope.launch {
            localState.update { it.copy(isBusy = true, statusMessage = null, webDavConfig = config) }
            val res = backupManager.downloadFromWebDav(config, automatic, filename)
            localState.update {
                when (res) {
                    is AppResult.Success -> it.copy(
                        isBusy = false,
                        statusMessage = appText(TextRes.string.aninya_restored_from_webdav_titles_episodes, res.data.libraryCount, res.data.progressCount),
                    )
                    is AppResult.Error -> it.copy(isBusy = false, statusMessage = res.error.message)
                }
            }
        }
    }

    private fun openUrlInBrowser(
        context: Context, url: String, tracker: String?, clientId: String, clientSecret: String = "",
    ) {
        val target = if (tracker == null) url else {
            val state = if (url.isBlank()) null else sessions.begin(tracker, clientId, clientSecret)
            if (url.isBlank() || state == null) {
                localState.update { it.copy(statusMessage = appText(TextRes.string.aninya_could_not_save_sign_in_session_try)) }
                return
            }
            "$url&state=$state"
        }
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { err ->
            if (tracker != null) sessions.cancel(tracker)
            localState.update { it.copy(statusMessage = appText(TextRes.string.aninya_could_not_open_browser, err.message)) }
        }
    }

    private data class AccountsSnapshot(
        val shiki: ShikimoriAccount?,
        val aniList: TrackerAccount?,
        val mal: TrackerAccount?,
        val pending: Int,
    )
}
