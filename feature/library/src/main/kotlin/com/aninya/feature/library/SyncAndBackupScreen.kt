package com.aninya.feature.library

import com.aninya.core.common.R as TextRes
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.data.tracker.BackupManager
import com.aninya.data.tracker.MalXmlExporter
import com.aninya.data.tracker.WebDavConfig

@Composable
fun SyncAndBackupScreen(
    onBack: () -> Unit,
    pendingTrackerAuth: PendingTrackerAuth? = null,
    onConsumeTrackerAuth: () -> Unit = {},
    viewModel: SyncAndBackupViewModel = hiltViewModel(),
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var clientId by rememberSaveable(state.clientId) { mutableStateOf(state.clientId) }
    val clientSecret = remember(state.clientSecret) { TextFieldState(state.clientSecret) }
    val authCode = remember { TextFieldState() }
    var useOob by rememberSaveable { mutableStateOf(false) }
    var showAdvancedOAuth by rememberSaveable(state.hasBuiltInOAuth) { mutableStateOf(!state.hasBuiltInOAuth) }

    var aniListClientId by rememberSaveable(state.aniListClientId) { mutableStateOf(state.aniListClientId) }
    val aniListTokenInput = remember { TextFieldState() }
    var showAniListManual by rememberSaveable { mutableStateOf(false) }

    var malClientId by rememberSaveable(state.malClientId) { mutableStateOf(state.malClientId) }
    val malCodeInput = remember { TextFieldState() }
    var showMalManual by rememberSaveable { mutableStateOf(false) }

    var webDavUrl by rememberSaveable(state.webDavConfig.baseUrl) { mutableStateOf(state.webDavConfig.baseUrl) }
    var webDavUser by rememberSaveable(state.webDavConfig.username) { mutableStateOf(state.webDavConfig.username) }
    val webDavPass = remember(state.webDavConfig.password) { TextFieldState(state.webDavConfig.password) }
    var syncImportedToShikimori by remember { mutableStateOf(true) }
    var pendingLocalRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var pendingWebDavRestore by remember { mutableStateOf(false) }
    var restoreAutomatic by remember { mutableStateOf(false) }

    // Автоматически подхватываем OAuth-ответы из диплинков aninya://auth/{shikimori|anilist|mal}
    LaunchedEffect(pendingTrackerAuth) {
        pendingTrackerAuth?.let { pending ->
            when (pending.tracker) {
                "shikimori" -> {
                    viewModel.exchangeCode(
                        code = pending.codeOrToken,
                        clientId = pending.clientId,
                        clientSecret = pending.clientSecret,
                        useOob = false,
                    )
                }
                "anilist" -> {
                    viewModel.completeAniListLogin(pending.codeOrToken, pending.clientId)
                }
                "mal" -> {
                    viewModel.completeMalLogin(pending.codeOrToken, pending.clientId)
                }
            }
            onConsumeTrackerAuth()
        }
    }

    val anixartPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.analyzeAnixartUri(context, uri)
    }
    val malXmlSavePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/xml"),
    ) { uri ->
        if (uri != null) viewModel.exportMalXmlToUri(context, uri)
    }
    val malXmlLoadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importMalXmlFromUri(context, uri)
    }
    val backupSavePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gzip"),
    ) { uri ->
        if (uri != null) viewModel.exportBackupToUri(context, uri)
    }
    val backupLoadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pendingLocalRestoreUri = uri
    }

    pendingLocalRestoreUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingLocalRestoreUri = null },
            title = { Text(uiStrings.getString(TextRes.string.aninya_restore_backup)) },
            text = {
                Text(uiStrings.getString(TextRes.string.aninya_library_entries_progress_collections_and_settings_will))
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingLocalRestoreUri = null
                        viewModel.importBackupFromUri(context, uri)
                    },
                ) {
                    Text(uiStrings.getString(TextRes.string.aninya_restore))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingLocalRestoreUri = null }) {
                    Text(uiStrings.getString(TextRes.string.aninya_cancel))
                }
            },
        )
    }

    if (pendingWebDavRestore) {
        var filename by remember(restoreAutomatic) { mutableStateOf(viewModel.backupFilename(restoreAutomatic)) }
        val validFilename = BackupManager.isBackupFilename(filename)
        AlertDialog(
            onDismissRequest = { pendingWebDavRestore = false },
            title = { Text(if (restoreAutomatic) uiStrings.getString(TextRes.string.aninya_restore_daily_backup) else uiStrings.getString(TextRes.string.aninya_restore_from_webdav)) },
            text = {
                Column {
                    Text(uiStrings.getString(TextRes.string.aninya_the_webdav_backup_will_replace_matching_library))
                    OutlinedTextField(
                        value = filename,
                        onValueChange = { filename = it.trim() },
                        label = { Text(uiStrings.getString(TextRes.string.backup_filename)) },
                        singleLine = true,
                        isError = !validFilename,
                        supportingText = {
                            if (!validFilename) Text(uiStrings.getString(TextRes.string.invalid_backup_filename))
                        },
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = validFilename,
                    onClick = {
                        pendingWebDavRestore = false
                        viewModel.downloadWebDav(WebDavConfig(webDavUrl, webDavUser, webDavPass.text.toString()), restoreAutomatic, filename)
                    },
                ) {
                    Text(uiStrings.getString(TextRes.string.aninya_download_and_restore))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingWebDavRestore = false }) {
                    Text(uiStrings.getString(TextRes.string.aninya_cancel))
                }
            },
        )
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = uiStrings.getString(TextRes.string.aninya_back))
                }
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_trackers_imports_and_backups_656),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (state.failedSyncCount > 0) {
                    item {
                        Text(uiStrings.getString(TextRes.string.aninya_failed_to_send_changes_check_the_connection, state.failedSyncCount))
                    }
                }
                if (state.legacySyncCount > 0 && state.connectedTrackersCount > 0) {
                    item {
                        Text(uiStrings.getString(TextRes.string.aninya_changes_from_an_older_version_have_no, state.legacySyncCount))
                        OutlinedButton(onClick = viewModel::claimLegacyQueue) {
                            Text(uiStrings.getString(TextRes.string.aninya_link_to_connected_accounts_and_send))
                        }
                    }
                }
                state.statusMessage?.let { msg ->
                    item(key = "status_msg") {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                            )
                        }
                    }
                }

                if (state.connectedTrackersCount > 0) {
                    item(key = "sync_all_btn") {
                        Button(
                            onClick = viewModel::syncAllTrackersNow,
                            enabled = !state.isBusy,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (state.isBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.size(8.dp))
                            Text(uiStrings.getString(TextRes.string.aninya_sync_all_trackers, state.connectedTrackersCount))
                        }
                    }
                }

                // 1. Shikimori OAuth 2.0 + 2-Way Sync
                item(key = "shikimori_card") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = uiStrings.getString(TextRes.string.tracker_two_way, "Shikimori"),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            val acc = state.account
                            if (acc != null) {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_connected_as_id, acc.nickname, acc.userId),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AniNyaTokens.SuccessGreen,
                                )
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_queued_offline, state.pendingSyncCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = viewModel::syncShikimoriNow,
                                        enabled = !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text(uiStrings.getString(TextRes.string.aninya_sync))
                                    }
                                    OutlinedButton(
                                        onClick = viewModel::logoutShikimori,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_sign_out))
                                    }
                                }
                            } else {
                                Text(
                                    text = if (state.hasBuiltInOAuth) {
                                        uiStrings.getString(TextRes.string.aninya_confirm_access_in_your_browser_and_aninya)
                                    } else {
                                        uiStrings.getString(TextRes.string.aninya_enter_the_client_id_and_client_secret)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )

                                Button(
                                    onClick = { viewModel.openShikimoriOAuth(context, clientId, clientSecret.text.toString(), useOob) },
                                    enabled = (state.hasBuiltInOAuth || clientId.isNotBlank()) && !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(uiStrings.getString(TextRes.string.aninya_sign_in_with_shikimori))
                                }

                                if (state.hasBuiltInOAuth) {
                                    TextButton(onClick = { showAdvancedOAuth = !showAdvancedOAuth }) {
                                        Text(
                                            if (showAdvancedOAuth) uiStrings.getString(TextRes.string.aninya_hide_manual_oauth_settings)
                                            else uiStrings.getString(TextRes.string.aninya_manual_code_oob_or_custom_oauth_keys),
                                        )
                                    }
                                }

                                if (showAdvancedOAuth) {
                                    OutlinedTextField(
                                        value = clientId,
                                        onValueChange = { clientId = it },
                                        label = { Text(uiStrings.getString(TextRes.string.oauth_client_id)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedSecureTextField(
                                        state = clientSecret,
                                        textObfuscationMode = TextObfuscationMode.Hidden,
                                        label = { Text(uiStrings.getString(TextRes.string.oauth_client_secret)) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_manual_code_mode_oob), style = MaterialTheme.typography.bodySmall)
                                        Switch(checked = useOob, onCheckedChange = { useOob = it })
                                    }
                                    OutlinedSecureTextField(
                                        state = authCode,
                                        textObfuscationMode = TextObfuscationMode.Hidden,
                                        label = { Text(uiStrings.getString(TextRes.string.aninya_authorization_code_oob_only)) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.exchangeCode(authCode.text.toString(), clientId, clientSecret.text.toString(), useOob)
                                            authCode.clearText()
                                        },
                                        enabled = authCode.text.isNotBlank() &&
                                            (state.hasBuiltInOAuth || (clientId.isNotBlank() && clientSecret.text.isNotBlank())) &&
                                            !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_sign_in_with_code))
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. AniList OAuth 2.0 (Implicit Grant) + 2-Way Sync
                item(key = "anilist_card") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = uiStrings.getString(TextRes.string.tracker_two_way, "AniList"),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            val acc = state.aniListAccount
                            if (acc != null) {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_connected_as_id, acc.username, acc.userId),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AniNyaTokens.SuccessGreen,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = viewModel::syncAniListNow,
                                        enabled = !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text(uiStrings.getString(TextRes.string.aninya_sync))
                                    }
                                    OutlinedButton(
                                        onClick = viewModel::logoutAniList,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_sign_out))
                                    }
                                }
                            } else {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_anilist_needs_no_client_secret_enter_a),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!state.hasBuiltInAniListOAuth || showAniListManual) {
                                    OutlinedTextField(
                                        value = aniListClientId,
                                        onValueChange = { aniListClientId = it },
                                        label = { Text(uiStrings.getString(TextRes.string.anilist_client_id)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                Button(
                                    onClick = { viewModel.openAniListOAuth(context, aniListClientId) },
                                    enabled = (state.hasBuiltInAniListOAuth || aniListClientId.isNotBlank()) && !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(uiStrings.getString(TextRes.string.aninya_sign_in_with_anilist))
                                }
                                TextButton(onClick = { showAniListManual = !showAniListManual }) {
                                    Text(if (showAniListManual) uiStrings.getString(TextRes.string.aninya_hide_manual_token_input) else uiStrings.getString(TextRes.string.aninya_enter_access_token_manually))
                                }
                                if (showAniListManual) {
                                    OutlinedSecureTextField(
                                        state = aniListTokenInput,
                                        textObfuscationMode = TextObfuscationMode.Hidden,
                                        label = { Text(uiStrings.getString(TextRes.string.aninya_access_token_or_url_with_access_token)) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.completeAniListLogin(aniListTokenInput.text.toString(), aniListClientId)
                                            aniListTokenInput.clearText()
                                        },
                                        enabled = aniListTokenInput.text.isNotBlank() && !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_sign_in_with_token))
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. MyAnimeList OAuth 2.0 PKCE + 2-Way Sync
                item(key = "mal_card") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = uiStrings.getString(TextRes.string.tracker_two_way, "MyAnimeList"),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            val acc = state.malAccount
                            if (acc != null) {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_connected_as_id, acc.username, acc.userId),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AniNyaTokens.SuccessGreen,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = viewModel::syncMalNow,
                                        enabled = !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text(uiStrings.getString(TextRes.string.aninya_sync))
                                    }
                                    OutlinedButton(
                                        onClick = viewModel::logoutMal,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_sign_out))
                                    }
                                }
                            } else {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_uses_oauth_2_0_pkce_without_a),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!state.hasBuiltInMalOAuth || showMalManual) {
                                    OutlinedTextField(
                                        value = malClientId,
                                        onValueChange = { malClientId = it },
                                        label = { Text(uiStrings.getString(TextRes.string.mal_client_id)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                Button(
                                    onClick = { viewModel.openMalOAuth(context, malClientId) },
                                    enabled = (state.hasBuiltInMalOAuth || malClientId.isNotBlank()) && !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(uiStrings.getString(TextRes.string.aninya_sign_in_with_myanimelist))
                                }
                                TextButton(onClick = { showMalManual = !showMalManual }) {
                                    Text(if (showMalManual) uiStrings.getString(TextRes.string.aninya_hide_manual_code_input) else uiStrings.getString(TextRes.string.aninya_enter_authorization_code_manually))
                                }
                                if (showMalManual) {
                                    OutlinedSecureTextField(
                                        state = malCodeInput,
                                        textObfuscationMode = TextObfuscationMode.Hidden,
                                        label = { Text(uiStrings.getString(TextRes.string.mal_auth_code)) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.completeMalLogin(malCodeInput.text.toString(), malClientId)
                                            malCodeInput.clearText()
                                        },
                                        enabled = malCodeInput.text.isNotBlank() && !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_finish_mal_sign_in))
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Экспорт и импорт в универсальном формате MAL XML
                item(key = "mal_xml_card") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_export_and_import_mal_xml),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_standard_myanimelist_xml_files_xml_xml_gz),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { malXmlSavePicker.launch(MalXmlExporter.DEFAULT_FILENAME) },
                                    enabled = !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text(uiStrings.getString(TextRes.string.aninya_export_xml))
                                }
                                OutlinedButton(
                                    onClick = { malXmlLoadPicker.launch(arrayOf("text/xml", "application/xml", "application/gzip", "*/*")) },
                                    enabled = !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text(uiStrings.getString(TextRes.string.aninya_import_xml))
                                }
                            }
                        }
                    }
                }

                // 5. Мастер импорта из Anixart
                item(key = "anixart_card") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_import_anixart_lists_json),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_supports_anixart_exports_grouped_by_status_and),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            state.anixartProgressText?.let { prog ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text(prog, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            val preview = state.anixartPreview
                            if (preview != null) {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_ready_to_import_of_matched, preview.matched.size, preview.totalParsed) +
                                        if (preview.unmatched.isNotEmpty()) uiStrings.getString(TextRes.string.aninya_unmatched, preview.unmatched.size) else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AniNyaTokens.SuccessGreen,
                                )
                                if (state.account != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_also_send_to_shikimori), style = MaterialTheme.typography.bodySmall)
                                        Switch(
                                            checked = syncImportedToShikimori,
                                            onCheckedChange = { syncImportedToShikimori = it },
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { viewModel.commitAnixartImport(syncImportedToShikimori && state.account != null) },
                                        enabled = preview.matched.isNotEmpty() && !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_import, preview.matched.size))
                                    }
                                    OutlinedButton(
                                        onClick = viewModel::dismissAnixartPreview,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_cancel))
                                    }
                                }
                            } else {
                                Button(
                                    onClick = { anixartPicker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                                    enabled = !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text(uiStrings.getString(TextRes.string.aninya_select_anixart_json_file))
                                }
                            }
                        }
                    }
                }

                // 6. Локальный и облачный (WebDAV) бекап .anibackup.json.gz
                item(key = "backup_card") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_backup_and_restore_anibackup_json_gz),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_save_your_library_episode_progress_source_links),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { backupSavePicker.launch(BackupManager.DEFAULT_BACKUP_FILENAME) },
                                    enabled = !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text(uiStrings.getString(TextRes.string.aninya_export))
                                }
                                OutlinedButton(
                                    onClick = { backupLoadPicker.launch(arrayOf("*/*")) },
                                    enabled = !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text(uiStrings.getString(TextRes.string.aninya_import_file))
                                }
                            }

                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_webdav_storage_yandex_disk_nextcloud),
                                style = MaterialTheme.typography.labelLarge,
                            )
                            OutlinedTextField(
                                value = webDavUrl,
                                onValueChange = { webDavUrl = it },
                                label = { Text(uiStrings.getString(TextRes.string.aninya_webdav_folder_url_https_webdav_yandex_ru)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = webDavUser,
                                    onValueChange = { webDavUser = it },
                                    label = { Text(uiStrings.getString(TextRes.string.aninya_username)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedSecureTextField(
                                    state = webDavPass,
                                    textObfuscationMode = TextObfuscationMode.Hidden,
                                    label = { Text(uiStrings.getString(TextRes.string.aninya_app_password)) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { viewModel.uploadWebDav(WebDavConfig(webDavUrl, webDavUser, webDavPass.text.toString())) },
                                    enabled = webDavUrl.isNotBlank() && !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text(uiStrings.getString(TextRes.string.aninya_upload))
                                }
                                OutlinedButton(
                                    onClick = { restoreAutomatic = false; pendingWebDavRestore = true },
                                    enabled = webDavUrl.isNotBlank() && !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text(uiStrings.getString(TextRes.string.aninya_download))
                                }
                            }
                            Text(
                                uiStrings.getString(TextRes.string.profile_backup_files,
                                    viewModel.backupFilename(false), viewModel.backupFilename(true)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            val destination = WebDavConfig(webDavUrl, webDavUser, webDavPass.text.toString())
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(uiStrings.getString(TextRes.string.aninya_daily_webdav_backup))
                                    Text(
                                        state.scheduledDestination?.let { uiStrings.getString(TextRes.string.aninya_automatic_backup_folder, it) }
                                            ?: uiStrings.getString(TextRes.string.aninya_runs_on_an_unmetered_network_when_the),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Switch(
                                    checked = state.scheduledDestination != null,
                                    enabled = !state.isBusy,
                                    onCheckedChange = { enabled ->
                                        viewModel.setScheduledBackup(if (enabled) destination else null)
                                    },
                                )
                            }
                            if (state.scheduledDestination != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(1, 3, 7).forEach { days ->
                                        androidx.compose.material3.FilterChip(
                                            selected = state.backupDays == days,
                                            enabled = !state.isBusy,
                                            onClick = { viewModel.changeBackupSchedule(days, state.unmeteredOnly) },
                                            label = { Text(uiStrings.getString(TextRes.string.backup_interval_days, days)) },
                                        )
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(uiStrings.getString(TextRes.string.backup_unmetered), Modifier.weight(1f))
                                    Switch(
                                        checked = state.unmeteredOnly, enabled = !state.isBusy,
                                        onCheckedChange = { viewModel.changeBackupSchedule(state.backupDays, it) },
                                    )
                                }
                            }
                            state.lastBackupAttempt?.let { attempt ->
                                val message = if (attempt.successful) TextRes.string.backup_last_success
                                    else TextRes.string.backup_last_failure
                                val timestamp = java.text.DateFormat.getDateTimeInstance(
                                    java.text.DateFormat.SHORT, java.text.DateFormat.SHORT,
                                ).format(java.util.Date(attempt.timestamp))
                                Text(
                                    uiStrings.getString(message, timestamp),
                                    color = if (attempt.successful) MaterialTheme.colorScheme.onSurfaceVariant
                                        else MaterialTheme.colorScheme.error,
                                )
                            }
                            TextButton(
                                enabled = !state.isBusy && destination.isConfigured,
                                onClick = { restoreAutomatic = true; pendingWebDavRestore = true },
                            ) {
                                Text(uiStrings.getString(TextRes.string.aninya_restore_daily_backup_from_this_folder))
                            }
                        }
                    }
                }
            }
        }
    }
}
