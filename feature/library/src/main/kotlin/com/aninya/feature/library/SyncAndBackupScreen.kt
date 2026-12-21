package com.aninya.feature.library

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var clientId by rememberSaveable(state.clientId) { mutableStateOf(state.clientId) }
    var clientSecret by rememberSaveable(state.clientSecret) { mutableStateOf(state.clientSecret) }
    var authCode by rememberSaveable { mutableStateOf("") }
    var useOob by rememberSaveable { mutableStateOf(false) }
    var showAdvancedOAuth by rememberSaveable(state.hasBuiltInOAuth) { mutableStateOf(!state.hasBuiltInOAuth) }

    var aniListClientId by rememberSaveable(state.aniListClientId) { mutableStateOf(state.aniListClientId) }
    var aniListTokenInput by rememberSaveable { mutableStateOf("") }
    var showAniListManual by rememberSaveable { mutableStateOf(false) }

    var malClientId by rememberSaveable(state.malClientId) { mutableStateOf(state.malClientId) }
    var malCodeInput by rememberSaveable { mutableStateOf("") }
    var showMalManual by rememberSaveable { mutableStateOf(false) }

    var webDavUrl by rememberSaveable(state.webDavConfig.baseUrl) { mutableStateOf(state.webDavConfig.baseUrl) }
    var webDavUser by rememberSaveable(state.webDavConfig.username) { mutableStateOf(state.webDavConfig.username) }
    var webDavPass by rememberSaveable(state.webDavConfig.password) { mutableStateOf(state.webDavConfig.password) }
    var syncImportedToShikimori by remember { mutableStateOf(true) }
    var pendingLocalRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var pendingWebDavRestore by remember { mutableStateOf(false) }

    // Автоматически подхватываем OAuth-ответы из диплинков aninya://auth/{shikimori|anilist|mal}
    LaunchedEffect(pendingTrackerAuth) {
        pendingTrackerAuth?.let { pending ->
            when (pending.tracker) {
                "shikimori" -> {
                    authCode = pending.codeOrToken
                    viewModel.exchangeCode(
                        code = pending.codeOrToken,
                        clientId = clientId,
                        clientSecret = clientSecret,
                        useOob = false,
                    )
                }
                "anilist" -> {
                    viewModel.completeAniListLogin(pending.codeOrToken)
                }
                "mal" -> {
                    malCodeInput = pending.codeOrToken
                    viewModel.completeMalLogin(pending.codeOrToken, malClientId)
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
            title = { Text("Восстановить из бекапа?") },
            text = {
                Text("Записи библиотеки, прогресс, коллекции и настройки будут объединены и перезаписаны данными из выбранного файла.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingLocalRestoreUri = null
                        viewModel.importBackupFromUri(context, uri)
                    },
                ) {
                    Text("Восстановить")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingLocalRestoreUri = null }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (pendingWebDavRestore) {
        AlertDialog(
            onDismissRequest = { pendingWebDavRestore = false },
            title = { Text("Восстановить из WebDAV?") },
            text = {
                Text("Текущая библиотека, прогресс, коллекции и настройки будут перезаписаны облачной копией с WebDAV-сервера.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingWebDavRestore = false
                        viewModel.downloadWebDav(WebDavConfig(webDavUrl, webDavUser, webDavPass))
                    },
                ) {
                    Text("Скачать и восстановить")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingWebDavRestore = false }) {
                    Text("Отмена")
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
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
                }
                Text(
                    text = "Трекеры, Импорт и Бекапы",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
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
                            Text("Синхронизировать все трекеры (${state.connectedTrackersCount})")
                        }
                    }
                }

                if (state.failedSyncCount > 0) {
                    item(key = "failed_sync_card") {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                            ),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Ошибки синхронизации: ${state.failedSyncCount}",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Text(
                                    text = "Некоторые записи не удалось отправить после нескольких попыток.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Button(
                                    onClick = viewModel::retryFailedSyncs,
                                    enabled = !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Повторить ошибки")
                                }
                            }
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
                                text = "Shikimori (OAuth 2.0 · 2-Way Sync)",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            val acc = state.account
                            if (acc != null) {
                                Text(
                                    text = "Подключён: ${acc.nickname} (ID ${acc.userId})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AniNyaTokens.SuccessGreen,
                                )
                                Text(
                                    text = "В очереди синхронизации: ${state.shikimoriPendingCount}",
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
                                        Text("Синхронизировать")
                                    }
                                    OutlinedButton(
                                        onClick = viewModel::logoutShikimori,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text("Выйти")
                                    }
                                }
                            } else {
                                Text(
                                    text = if (state.hasBuiltInOAuth) {
                                        "Вход в 2 клика — подтверди доступ в браузере, и AniNya сама синхронизирует списки."
                                    } else {
                                        "Укажите Client ID и Client Secret вашего OAuth-приложения Shikimori."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )

                                Button(
                                    onClick = {
                                        viewModel.openShikimoriOAuth(
                                            context = context,
                                            clientId = clientId,
                                            clientSecret = clientSecret,
                                            useOob = useOob,
                                        )
                                    },
                                    enabled = (state.hasBuiltInOAuth || clientId.isNotBlank()) && !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Войти через Shikimori")
                                }

                                if (state.hasBuiltInOAuth) {
                                    TextButton(onClick = { showAdvancedOAuth = !showAdvancedOAuth }) {
                                        Text(
                                            if (showAdvancedOAuth) "Скрыть ручные настройки OAuth"
                                            else "Ручной код (OOB) или свои OAuth-ключи",
                                        )
                                    }
                                }

                                if (showAdvancedOAuth) {
                                    OutlinedTextField(
                                        value = clientId,
                                        onValueChange = { clientId = it },
                                        label = { Text("OAuth Client ID") },
                                        placeholder = if (state.hasBuiltInOAuth) {
                                            { Text("Используется встроенный ключ") }
                                        } else {
                                            null
                                        },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = clientSecret,
                                        onValueChange = { clientSecret = it },
                                        label = { Text("OAuth Client Secret") },
                                        placeholder = if (state.hasBuiltInOAuth) {
                                            { Text("Используется встроенный ключ") }
                                        } else {
                                            null
                                        },
                                        visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text("Режим ручного кода (OOB)", style = MaterialTheme.typography.bodySmall)
                                        Switch(checked = useOob, onCheckedChange = { useOob = it })
                                    }
                                    OutlinedTextField(
                                        value = authCode,
                                        onValueChange = { authCode = it },
                                        label = { Text("Код авторизации (если входили по OOB)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedButton(
                                        onClick = { viewModel.exchangeCode(authCode, clientId, clientSecret, useOob) },
                                        enabled = authCode.isNotBlank() &&
                                            (state.hasBuiltInOAuth || (clientId.isNotBlank() && clientSecret.isNotBlank())) &&
                                            !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text("Завершить вход по коду")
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
                                text = "AniList (OAuth 2.0 · GraphQL 2-Way Sync)",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            val acc = state.aniListAccount
                            if (acc != null) {
                                Text(
                                    text = "Подключён: ${acc.username} (ID ${acc.userId})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AniNyaTokens.SuccessGreen,
                                )
                                Text(
                                    text = "В очереди синхронизации: ${state.aniListPendingCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = viewModel::syncAniListNow,
                                        enabled = !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text("Синхронизировать")
                                    }
                                    OutlinedButton(
                                        onClick = viewModel::logoutAniList,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text("Выйти")
                                    }
                                }
                            } else {
                                Text(
                                    text = if (state.hasBuiltInAniListOAuth) {
                                        "Вход в 1 клик — подтверди доступ в браузере, и AniNya автоматически синхронизирует списки."
                                    } else {
                                        "AniList не требует Client Secret: укажи Client ID с Redirect URL aninya://auth/anilist (создаётся на anilist.co/settings/developer) или вставь токен."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!state.hasBuiltInAniListOAuth || showAniListManual) {
                                    OutlinedTextField(
                                        value = aniListClientId,
                                        onValueChange = { aniListClientId = it },
                                        label = { Text("AniList Client ID") },
                                        placeholder = if (state.hasBuiltInAniListOAuth) {
                                            { Text("Используется встроенный ключ") }
                                        } else {
                                            null
                                        },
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
                                    Text("Войти через AniList")
                                }
                                TextButton(onClick = { showAniListManual = !showAniListManual }) {
                                    Text(
                                        when {
                                            showAniListManual -> "Скрыть ручные настройки"
                                            state.hasBuiltInAniListOAuth -> "Свой Client ID или ручной access_token"
                                            else -> "Ввести access_token вручную"
                                        },
                                    )
                                }
                                if (showAniListManual) {
                                    OutlinedTextField(
                                        value = aniListTokenInput,
                                        onValueChange = { aniListTokenInput = it },
                                        label = { Text("Access token или URL с #access_token=...") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedButton(
                                        onClick = { viewModel.completeAniListLogin(aniListTokenInput) },
                                        enabled = aniListTokenInput.isNotBlank() && !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text("Войти по токену")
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
                                text = "MyAnimeList (OAuth 2.0 PKCE · API v2)",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            val acc = state.malAccount
                            if (acc != null) {
                                Text(
                                    text = "Подключён: ${acc.username} (ID ${acc.userId})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AniNyaTokens.SuccessGreen,
                                )
                                Text(
                                    text = "В очереди синхронизации: ${state.malPendingCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = viewModel::syncMalNow,
                                        enabled = !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp))
                                        Text("Синхронизировать")
                                    }
                                    OutlinedButton(
                                        onClick = viewModel::logoutMal,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text("Выйти")
                                    }
                                }
                            } else {
                                Text(
                                    text = if (state.hasBuiltInMalOAuth) {
                                        "Вход в 1 клик (OAuth 2.0 PKCE) — подтверди доступ в браузере, и AniNya автоматически синхронизирует списки."
                                    } else {
                                        "Используется безопасный OAuth 2.0 PKCE (без Client Secret). Redirect URL в myanimelist.net/apiconfig: aninya://auth/mal."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!state.hasBuiltInMalOAuth || showMalManual) {
                                    OutlinedTextField(
                                        value = malClientId,
                                        onValueChange = { malClientId = it },
                                        label = { Text("MyAnimeList Client ID") },
                                        placeholder = if (state.hasBuiltInMalOAuth) {
                                            { Text("Используется встроенный ключ") }
                                        } else {
                                            null
                                        },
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
                                    Text("Войти через MyAnimeList")
                                }
                                TextButton(onClick = { showMalManual = !showMalManual }) {
                                    Text(
                                        when {
                                            showMalManual -> "Скрыть ручные настройки"
                                            state.hasBuiltInMalOAuth -> "Свой Client ID или ручной код авторизации"
                                            else -> "Ввести код авторизации вручную"
                                        },
                                    )
                                }
                                if (showMalManual) {
                                    OutlinedTextField(
                                        value = malCodeInput,
                                        onValueChange = { malCodeInput = it },
                                        label = { Text("MAL authorization code") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedButton(
                                        onClick = { viewModel.completeMalLogin(malCodeInput, malClientId) },
                                        enabled = malCodeInput.isNotBlank() && !state.isBusy,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text("Завершить вход MAL")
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
                                text = "Экспорт и импорт MAL XML",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = "Стандартный файл myanimelist.xml (.xml / .xml.gz) — подходит для переноса списков в MyAnimeList, AniList, Shikimori, Kitsu и Simkl.",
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
                                    Text("Экспорт XML")
                                }
                                OutlinedButton(
                                    onClick = { malXmlLoadPicker.launch(arrayOf("text/xml", "application/xml", "application/gzip", "*/*")) },
                                    enabled = !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("Импорт XML")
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
                                text = "Импорт списков из Anixart (JSON)",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = "Поддерживаются выгрузки Anixart (по статусам и формат anixart-to-shikimori). Перед сохранением покажем превью совпадений.",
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
                                    text = "Готово к импорту: найдено ${preview.matched.size} из ${preview.totalParsed}" +
                                        if (preview.unmatched.isNotEmpty()) " (не найдено: ${preview.unmatched.size})" else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AniNyaTokens.SuccessGreen,
                                )
                                if (state.account != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text("Также отправить в Shikimori", style = MaterialTheme.typography.bodySmall)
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
                                        Text("Импортировать (${preview.matched.size})")
                                    }
                                    OutlinedButton(
                                        onClick = viewModel::dismissAnixartPreview,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text("Отмена")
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
                                    Text("Выбрать JSON-файл Anixart")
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
                                text = "Бекап и восстановление (.anibackup.json.gz)",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = "Сохраняет библиотеку, прогресс серий, привязки источников и настройки в сжатый GZIP-снимок.",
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
                                    Text("Экспорт")
                                }
                                OutlinedButton(
                                    onClick = { backupLoadPicker.launch(arrayOf("*/*")) },
                                    enabled = !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("Импорт файла")
                                }
                            }

                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Облако WebDAV (Яндекс.Диск / Nextcloud)",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            OutlinedTextField(
                                value = webDavUrl,
                                onValueChange = { webDavUrl = it },
                                label = { Text("WebDAV URL папки (https://webdav.yandex.ru/AniNya)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = webDavUser,
                                    onValueChange = { webDavUser = it },
                                    label = { Text("Логин") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = webDavPass,
                                    onValueChange = { webDavPass = it },
                                    label = { Text("Пароль приложения") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { viewModel.uploadWebDav(WebDavConfig(webDavUrl, webDavUser, webDavPass)) },
                                    enabled = webDavUrl.isNotBlank() && !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Загрузить")
                                }
                                OutlinedButton(
                                    onClick = { pendingWebDavRestore = true },
                                    enabled = webDavUrl.isNotBlank() && !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Скачать")
                                }
                            }

                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            Text(
                                text = "Авто-бэкап на WebDAV по расписанию",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = "Фоновая отправка снимка библиотеки через WorkManager (использует сохранённые WebDAV-данные).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                listOf(0 to "Выкл", 1 to "1 дн", 3 to "3 дн", 7 to "7 дн").forEach { (days, label) ->
                                    FilterChip(
                                        selected = state.autoBackupIntervalDays == days,
                                        onClick = {
                                            viewModel.updateAutoBackupSchedule(
                                                intervalDays = days,
                                                wifiOnly = state.autoBackupWifiOnly,
                                            )
                                        },
                                        label = { Text(label) },
                                    )
                                }
                            }
                            if (state.autoBackupIntervalDays > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Только по Wi-Fi",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Switch(
                                        checked = state.autoBackupWifiOnly,
                                        onCheckedChange = { wifiOnly ->
                                            viewModel.updateAutoBackupSchedule(
                                                intervalDays = state.autoBackupIntervalDays,
                                                wifiOnly = wifiOnly,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
