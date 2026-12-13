package com.aninya.feature.extensions

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.provider.api.AvailableExtension
import com.aninya.provider.api.InstalledExtension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@Composable
fun ExtensionsScreen(
    onBack: () -> Unit,
    pendingRepoUrl: String? = null,
    onConsumePendingRepoUrl: () -> Unit = {},
    viewModel: ExtensionsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Пересканируем установленные APK каждый раз при возврате из системного установщика.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAll()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var repoInput by rememberSaveable { mutableStateOf("") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var langFilter by rememberSaveable { mutableStateOf("ru") }

    // Установка локального .apk расширения с телефона
    val localApkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val apkFile = withContext(Dispatchers.IO) { copyPickedApkToCache(context, uri) }
                if (apkFile != null) {
                    viewModel.installLocalApk(apkFile)
                }
            }
        }
    }

    // 1-кликовое подтверждение диплинка aniyomi://add-repo?url=...
    if (!pendingRepoUrl.isNullOrBlank() && state.isSupported) {
        AlertDialog(
            onDismissRequest = onConsumePendingRepoUrl,
            title = { Text("Добавить репозиторий расширений?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Источник:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = pendingRepoUrl,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Добавляйте только те репозитории, которым доверяете.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addRepo(pendingRepoUrl)
                        onConsumePendingRepoUrl()
                        selectedTab = 0
                    },
                ) {
                    Text("Добавить")
                }
            },
            dismissButton = {
                TextButton(onClick = onConsumePendingRepoUrl) {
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
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
                    }
                    Text(
                        text = "Расширения и озвучки",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    )
                }
                IconButton(onClick = viewModel::refreshAll, enabled = !state.isRefreshing) {
                    if (state.isRefreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Обновить")
                    }
                }
            }

            state.statusMessage?.let { msg ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            val tabs = listOf("Расширения", "Репозитории", "Приоритет озвучек")
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                tabs.forEachIndexed { idx, label ->
                    Tab(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        text = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }

            when (selectedTab) {
                0 -> ExtensionsListTab(
                    state = state,
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    langFilter = langFilter,
                    onLangFilterChange = { langFilter = it },
                    onTrust = viewModel::trustExtension,
                    onUntrust = viewModel::untrustExtension,
                    onInstall = viewModel::installExtension,
                    onUninstall = viewModel::uninstallExtension,
                    onOpenReposTab = { selectedTab = 1 },
                )
                1 -> ReposTab(
                    state = state,
                    repoInput = repoInput,
                    onRepoInputChange = { repoInput = it },
                    onPasteClipboard = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        val pasted = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                        if (pasted.isNotBlank()) repoInput = pasted
                    },
                    onAddRepo = { url ->
                        viewModel.addRepo(url)
                        repoInput = ""
                        selectedTab = 0
                    },
                    onPickLocalApk = {
                        localApkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                    },
                    onRemoveRepo = viewModel::removeRepo,
                )
                else -> VoiceoverPriorityTab(
                    studios = state.voiceoverPriority,
                    onAddStudio = viewModel::addCustomVoiceoverStudio,
                    onRemoveStudio = viewModel::removeVoiceoverStudio,
                    onMoveUp = viewModel::moveVoiceoverUp,
                    onMoveDown = viewModel::moveVoiceoverDown,
                )
            }
        }
    }
}

@Composable
private fun ExtensionsListTab(
    state: ExtensionsUiState,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    langFilter: String,
    onLangFilterChange: (String) -> Unit,
    onTrust: (InstalledExtension) -> Unit,
    onUntrust: (InstalledExtension) -> Unit,
    onInstall: (AvailableExtension) -> Unit,
    onUninstall: (String) -> Unit,
    onOpenReposTab: () -> Unit,
) {
    if (!state.isSupported) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "В Store-версии AniNya сторонние APK-расширения отключены. Для установки расширений Aniyomi используй Full-сборку с GitHub.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val installedMap = remember(state.installed) { state.installed.associateBy { it.pkg } }
    val filteredAvailable = remember(state.available, searchQuery, langFilter) {
        state.available.filter { ext ->
            val langOk = when (langFilter) {
                "ru" -> ext.lang == "ru"
                "all" -> ext.lang == "ru" || ext.lang == "all"
                else -> true
            }
            val queryOk = searchQuery.isBlank() ||
                ext.name.contains(searchQuery, ignoreCase = true) ||
                ext.pkg.contains(searchQuery, ignoreCase = true)
            langOk && queryOk
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.installed.isNotEmpty()) {
            item(key = "hdr_installed") {
                Text(
                    text = "Установленные (${state.installed.size})",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
            }
            items(state.installed, key = { "inst_${it.pkg}" }) { ext ->
                InstalledExtensionCard(
                    ext = ext,
                    onTrust = { onTrust(ext) },
                    onUntrust = { onUntrust(ext) },
                    onUninstall = { onUninstall(ext.pkg) },
                )
            }
        }

        item(key = "hdr_available") {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Доступные из репозиториев",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            )
        }

        if (state.repos.isEmpty()) {
            item(key = "no_repos") {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Репозитории расширений ещё не подключены.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "Добавь URL пользовательского репозитория расширений (index.min.json) на вкладке «Репозитории».",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onOpenReposTab, shape = RoundedCornerShape(999.dp)) {
                            Text("Перейти к репозиториям")
                        }
                    }
                }
            }
        } else {
            item(key = "search_bar") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        label = { Text("Поиск расширения по названию или пакету") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("ru" to "Русские (RU)", "all" to "RU + ALL", "any" to "Все").forEach { (key, title) ->
                            FilterChip(
                                selected = langFilter == key,
                                onClick = { onLangFilterChange(key) },
                                label = { Text(title) },
                            )
                        }
                    }
                }
            }

            items(filteredAvailable, key = { "avail_${it.pkg}" }) { ext ->
                val installed = installedMap[ext.pkg]
                AvailableExtensionCard(
                    ext = ext,
                    installed = installed,
                    isDownloading = state.downloadingPkg == ext.pkg,
                    onInstall = { onInstall(ext) },
                )
            }
        }
    }
}

@Composable
private fun InstalledExtensionCard(
    ext: InstalledExtension,
    onTrust: () -> Unit,
    onUntrust: () -> Unit,
    onUninstall: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Extension,
                        contentDescription = null,
                        tint = if (ext.isTrusted) MaterialTheme.colorScheme.primary else AniNyaTokens.OpeningAmber,
                    )
                    Column {
                        Text(
                            text = ext.name,
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = "v${ext.versionName} • ${ext.lang.uppercase()} • SHA256: ${ext.signatureSha256.take(12)}…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onUninstall) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Удалить", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (!ext.isTrusted) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Rounded.Security,
                            contentDescription = null,
                            tint = AniNyaTokens.OpeningAmber,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Требует подтверждения подписи",
                            style = MaterialTheme.typography.labelMedium,
                            color = AniNyaTokens.OpeningAmber,
                        )
                    }
                    Button(onClick = onTrust, shape = RoundedCornerShape(999.dp)) {
                        Text("Доверять")
                    }
                }
            } else if (ext.loadError != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = AniNyaTokens.ErrorRed, modifier = Modifier.size(16.dp))
                    Text(
                        text = "Ошибка загрузки: ${ext.loadError}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AniNyaTokens.ErrorRed,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AniNyaTokens.SuccessGreen, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Активно (${ext.sourceNames.joinToString(", ").ifBlank { "1 источник" }})",
                            style = MaterialTheme.typography.labelSmall,
                            color = AniNyaTokens.SuccessGreen,
                        )
                    }
                    OutlinedButton(onClick = onUntrust, shape = RoundedCornerShape(999.dp)) {
                        Text("Отозвать")
                    }
                }
            }
        }
    }
}

@Composable
private fun AvailableExtensionCard(
    ext: AvailableExtension,
    installed: InstalledExtension?,
    isDownloading: Boolean,
    onInstall: () -> Unit,
) {
    val hasUpdate = installed != null && ext.versionCode > installed.versionCode
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AsyncImage(
                model = ext.iconUrl,
                contentDescription = ext.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ext.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${ext.lang.uppercase()} • v${ext.version}" + if (ext.nsfw) " • 18+" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isDownloading) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else if (installed == null || hasUpdate) {
                Button(onClick = onInstall, shape = RoundedCornerShape(999.dp)) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(if (hasUpdate) "Обновить" else "Установить")
                }
            } else {
                Text(
                    text = "Установлено",
                    style = MaterialTheme.typography.labelMedium,
                    color = AniNyaTokens.SuccessGreen,
                )
            }
        }
    }
}

@Composable
private fun ReposTab(
    state: ExtensionsUiState,
    repoInput: String,
    onRepoInputChange: (String) -> Unit,
    onPasteClipboard: () -> Unit,
    onAddRepo: (String) -> Unit,
    onPickLocalApk: () -> Unit,
    onRemoveRepo: (String) -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "quick_guide_card") {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Как добавить любые озвучки за 30 секунд",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = "1. Найди любой сторонний репозиторий Aniyomi (index.min.json) и нажми на сайте «Add to Aniyomi» — AniNya перехватит ссылку автоматически.\n" +
                            "2. Либо вставь URL ниже или выбери скачанный .apk расширения с телефона.\n" +
                            "3. Установи нужное расширение и нажми «Доверять» — все его озвучки появятся прямо в карточках аниме.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item(key = "add_repo_card") {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Добавить репозиторий Aniyomi",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                    OutlinedTextField(
                        value = repoInput,
                        onValueChange = onRepoInputChange,
                        label = { Text("URL файла index.min.json") },
                        trailingIcon = {
                            IconButton(onClick = onPasteClipboard) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Вставить")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Button(
                            onClick = { onAddRepo(repoInput) },
                            enabled = repoInput.isNotBlank() && !state.isRefreshing,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(4.dp))
                            Text("Добавить")
                        }
                        if (state.isSupported) {
                            FilledTonalButton(
                                onClick = onPickLocalApk,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Из .apk")
                            }
                        }
                    }
                    Text(
                        text = "AniNya не содержит встроенных ссылок на сторонние репозитории. Вы сами решаете, какие источники подключать.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        items(state.repos, key = { it.indexUrl }) { repo ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(repo.label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
                        Text(
                            text = repo.indexUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { onRemoveRepo(repo.indexUrl) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Удалить репозиторий")
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceoverPriorityTab(
    studios: List<String>,
    onAddStudio: (String) -> Unit,
    onRemoveStudio: (String) -> Unit,
    onMoveUp: (Int) -> Unit,
    onMoveDown: (Int) -> Unit,
) {
    var customStudio by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "vp_info") {
            Text(
                text = "AniNya автоматически выбирает лучшую доступную озвучку со всех источников и шлёт уведомления строго по этому списку сверху вниз:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item(key = "vp_add") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = customStudio,
                    onValueChange = { customStudio = it },
                    placeholder = { Text("Добавить студию (напр. Dream Cast)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        onAddStudio(customStudio)
                        customStudio = ""
                    },
                    enabled = customStudio.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Добавить")
                }
            }
        }
        itemsIndexed(studios, key = { _, name -> name }) { index, studio ->
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${index + 1}. $studio",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.weight(1f),
                    )
                    Row {
                        IconButton(onClick = { onMoveUp(index) }, enabled = index > 0) {
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = "Выше")
                        }
                        IconButton(onClick = { onMoveDown(index) }, enabled = index < studios.lastIndex) {
                            Icon(Icons.Rounded.ArrowDownward, contentDescription = "Ниже")
                        }
                        if (studios.size > 1) {
                            IconButton(onClick = { onRemoveStudio(studio) }) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = "Удалить",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun copyPickedApkToCache(context: Context, uri: Uri): File? = runCatching {
    val resolver = context.contentResolver
    var fileName = "extension.apk"
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) {
                cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { fileName = it }
            }
        }
    }
    val safeName = fileName.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
    val dir = File(context.cacheDir, "extensions").apply { mkdirs() }
    val outFile = File(dir, if (safeName.endsWith(".apk", ignoreCase = true)) safeName else "$safeName.apk")
    resolver.openInputStream(uri)?.use { input ->
        FileOutputStream(outFile).use { output -> input.copyTo(output) }
    } ?: return null
    outFile
}.getOrNull()
