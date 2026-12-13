package com.aninya.feature.library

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Sync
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.data.tracker.BackupManager
import com.aninya.data.tracker.WebDavConfig

@Composable
fun SyncAndBackupScreen(
    onBack: () -> Unit,
    pendingOAuthCode: String? = null,
    onConsumeOAuthCode: () -> Unit = {},
    viewModel: SyncAndBackupViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var clientId by rememberSaveable(state.clientId) { mutableStateOf(state.clientId) }
    var clientSecret by rememberSaveable(state.clientSecret) { mutableStateOf(state.clientSecret) }
    var authCode by rememberSaveable { mutableStateOf("") }
    var useOob by rememberSaveable { mutableStateOf(false) }
    var showAdvancedOAuth by rememberSaveable(state.hasBuiltInOAuth) { mutableStateOf(!state.hasBuiltInOAuth) }

    var webDavUrl by rememberSaveable(state.webDavConfig.baseUrl) { mutableStateOf(state.webDavConfig.baseUrl) }
    var webDavUser by rememberSaveable(state.webDavConfig.username) { mutableStateOf(state.webDavConfig.username) }
    var webDavPass by rememberSaveable(state.webDavConfig.password) { mutableStateOf(state.webDavConfig.password) }
    var syncImportedToShikimori by remember { mutableStateOf(true) }

    // Автоматически подхватываем OAuth code из диплинка aninya://auth/shikimori?code=...
    LaunchedEffect(pendingOAuthCode) {
        if (!pendingOAuthCode.isNullOrBlank()) {
            authCode = pendingOAuthCode
            viewModel.exchangeCode(
                code = pendingOAuthCode,
                clientId = clientId,
                clientSecret = clientSecret,
                useOob = false,
            )
            onConsumeOAuthCode()
        }
    }

    val anixartPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.analyzeAnixartUri(context, uri)
    }
    val backupSavePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gzip"),
    ) { uri ->
        if (uri != null) viewModel.exportBackupToUri(context, uri)
    }
    val backupLoadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importBackupFromUri(context, uri)
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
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
                    text = "Shikimori, Импорт и Бекапы",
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
                                text = "Shikimori OAuth 2.0 и 2-Way Sync",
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
                                    text = "В офлайн-очереди sync_queue: ${state.pendingSyncCount}",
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
                                        "Нажми кнопку и подтверди доступ в браузере — AniNya сама войдёт и синхронизирует списки. Токены шифруются через Android Keystore."
                                    } else {
                                        "Укажите Client ID и Client Secret вашего OAuth-приложения Shikimori. Токены шифруются через Android Keystore (AES-256-GCM)."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )

                                Button(
                                    onClick = { viewModel.openShikimoriOAuth(context, clientId, useOob) },
                                    enabled = (state.hasBuiltInOAuth || clientId.isNotBlank()) && !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    if (state.isBusy) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                        Spacer(Modifier.size(8.dp))
                                    }
                                    Text("Войти через Shikimori")
                                }

                                if (state.hasBuiltInOAuth) {
                                    TextButton(
                                        onClick = { showAdvancedOAuth = !showAdvancedOAuth },
                                    ) {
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
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = clientSecret,
                                        onValueChange = { clientSecret = it },
                                        label = { Text("OAuth Client Secret") },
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

                // 2. Мастер импорта из Anixart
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

                // 3. Локальный и облачный (WebDAV) бекап .anibackup.json.gz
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
                                    Text("В облако")
                                }
                                OutlinedButton(
                                    onClick = { viewModel.downloadWebDav(WebDavConfig(webDavUrl, webDavUser, webDavPass)) },
                                    enabled = webDavUrl.isNotBlank() && !state.isBusy,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Из облака")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
