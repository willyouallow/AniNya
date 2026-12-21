package com.aninya.feature.extensions

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
import com.aninya.provider.api.ExtensionPrefItem
import com.aninya.provider.api.InstalledExtension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private const val REPO_WEB_SEARCH_URL =
    "https://www.google.com/search?q=aniyomi+extensions+repo+index.min.json"

@Composable
fun ExtensionsScreen(
    onBack: () -> Unit,
    pendingRepoUrl: String? = null,
    onConsumePendingRepoUrl: () -> Unit = {},
    pendingMagnetUrl: String? = null,
    onConsumePendingMagnetUrl: () -> Unit = {},
    onOpenAnime: ((animeId: String) -> Unit)? = null,
    onOpenExternalAnime: ((sourcePackage: String, remoteUrl: String, title: String, posterUrl: String?) -> Unit)? = null,
    onPlayDirectStream: ((url: String, title: String, authHeader: String?) -> Unit)? = null,
    viewModel: ExtensionsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val configState by viewModel.configState.collectAsStateWithLifecycle()
    val browseState by viewModel.browseState.collectAsStateWithLifecycle()
    val globalSearchState by viewModel.globalSearchState.collectAsStateWithLifecycle()
    val torrServeState by viewModel.torrServeState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var repoInput by rememberSaveable { mutableStateOf("") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var langFilter by rememberSaveable { mutableStateOf("ru") }
    var detectedClipboardRepo by remember { mutableStateOf<String?>(null) }
    var dismissedClipboardRepo by rememberSaveable { mutableStateOf<String?>(null) }
    var awaitingBrowserReturn by rememberSaveable { mutableStateOf(false) }

    val latestRepos by rememberUpdatedState(state.repos)

    LaunchedEffect(pendingMagnetUrl) {
        if (!pendingMagnetUrl.isNullOrBlank()) {
            selectedTab = 2
        }
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = msg,
            duration = SnackbarDuration.Long,
            withDismissAction = true,
        )
        viewModel.clearStatusMessage()
    }

    // Пересканируем установленные APK при возврате на экран (репозитории — с дебаунсом 30с);
    // буфер читаем ТОЛЬКО после возврата из браузера, чтобы не спамить системный тост Android 12+.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshOnResume()
                if (awaitingBrowserReturn) {
                    awaitingBrowserReturn = false
                    val candidate = extractRepoUrlFromClipboard(context)
                    val alreadyAdded = candidate != null && latestRepos.any { it.indexUrl.equals(candidate, ignoreCase = true) }
                    detectedClipboardRepo = if (candidate != null && !alreadyAdded && candidate != dismissedClipboardRepo) {
                        candidate
                    } else {
                        null
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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

    val openRepoSearchInBrowser: () -> Unit = {
        awaitingBrowserReturn = true
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(REPO_WEB_SEARCH_URL)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    // Диалог настроек ConfigurableAnimeSource-расширения (домен/зеркало, качество, язык и т.д.)
    configState.target?.let { targetExt ->
        ExtensionPreferencesDialog(
            ext = targetExt,
            prefs = configState.prefs,
            isLoading = configState.isLoading,
            onUpdatePref = viewModel::updateExtensionPref,
            onDismiss = viewModel::closeExtensionConfig,
        )
    }

    // Прямой обзор источника («Обзор») внутри BottomSheet
    if (browseState.target != null) {
        ExtensionBrowserBottomSheet(
            state = browseState,
            onSelectTab = viewModel::selectBrowseTab,
            onQueryChange = viewModel::updateBrowseQuery,
            onSubmitSearch = viewModel::submitBrowseSearch,
            onLoadMore = viewModel::loadMoreBrowsePage,
            onRetry = viewModel::retryBrowse,
            onOpenItem = { item ->
                viewModel.closeExtensionBrowser()
                if (onOpenExternalAnime != null) {
                    onOpenExternalAnime(item.sourcePackage, item.url, item.title, item.posterUrl)
                } else {
                    scope.launch {
                        snackbarHostState.showSnackbar("Выбрано: ${item.title}")
                    }
                }
            },
            onDismiss = viewModel::closeExtensionBrowser,
        )
    }

    // 1-кликовое подтверждение диплинка aniyomi://add-repo?url=...
    if (!pendingRepoUrl.isNullOrBlank() && state.isSupported) {
        AlertDialog(
            onDismissRequest = onConsumePendingRepoUrl,
            title = { Text("Добавить каталог расширений?") },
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
                        text = "Добавляй только те каталоги, которым доверяешь.",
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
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

                // Автоподхват скопированной ссылки на каталог из буфера обмена (после возврата из браузера)
                detectedClipboardRepo?.let { clipUrl ->
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "📋 Найдена ссылка на каталог в буфере обмена",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = clipUrl,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        viewModel.addRepo(clipUrl)
                                        detectedClipboardRepo = null
                                        selectedTab = 0
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("Подключить в 1 клик")
                                }
                                TextButton(
                                    onClick = {
                                        dismissedClipboardRepo = clipUrl
                                        detectedClipboardRepo = null
                                    },
                                ) {
                                    Text("Скрыть")
                                }
                            }
                        }
                    }
                }

                val tabs = listOf("Расширения", "Поиск везде", "TorrServe", "Репозитории", "Озвучки")
                PrimaryScrollableTabRow(
                    selectedTabIndex = selectedTab.coerceIn(0, tabs.lastIndex),
                    containerColor = MaterialTheme.colorScheme.background,
                    edgePadding = 12.dp,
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
                        onBrowse = viewModel::openExtensionBrowser,
                        onOpenSettings = viewModel::openExtensionConfig,
                        onInstall = viewModel::installExtension,
                        onUninstall = viewModel::uninstallExtension,
                        onFindReposInBrowser = openRepoSearchInBrowser,
                        onPickLocalApk = {
                            localApkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                        },
                        onOpenReposTab = { selectedTab = 3 },
                    )
                    1 -> GlobalSearchTab(
                        state = globalSearchState,
                        onQueryChange = viewModel::updateGlobalSearchQuery,
                        onSubmitSearch = { viewModel.submitGlobalSearch() },
                        onOpenAnime = { animeId -> onOpenAnime?.invoke(animeId) },
                        onOpenExternalAnime = onOpenExternalAnime,
                    )
                    2 -> TorrServeTab(
                        state = torrServeState,
                        initialMagnetInput = pendingMagnetUrl.orEmpty(),
                        onConsumeInitialMagnet = onConsumePendingMagnetUrl,
                        onConfigFieldsChange = viewModel::updateTorrServeConfigFields,
                        onSaveAndPing = viewModel::saveAndPingTorrServe,
                        onRefresh = { viewModel.refreshTorrServeTorrents(silent = false) },
                        onAddMagnet = { viewModel.addTorrServeMagnet(it) },
                        onRemoveTorrent = viewModel::removeTorrServeTorrent,
                        onPlayFile = { torrent, file ->
                            scope.launch {
                                val resolved = viewModel.resolveTorrServePlayable(torrent.hash, file)
                                if (resolved != null && onPlayDirectStream != null) {
                                    val (streamUrl, headers) = resolved
                                    val displayTitle = "${torrent.title} • ${file.fileName}"
                                    onPlayDirectStream(streamUrl, displayTitle, headers["Authorization"])
                                } else {
                                    snackbarHostState.showSnackbar("Не удалось сформировать ссылку потока TorrServe")
                                }
                            }
                        },
                    )
                    3 -> ReposTab(
                        state = state,
                        repoInput = repoInput,
                        onRepoInputChange = { repoInput = it },
                        onFindReposInBrowser = openRepoSearchInBrowser,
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

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun ExtensionPreferencesDialog(
    ext: InstalledExtension,
    prefs: List<ExtensionPrefItem>,
    isLoading: Boolean,
    onUpdatePref: (ExtensionPrefItem, Any?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Настройки: ${ext.name}") },
        text = {
            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }
            } else if (prefs.isEmpty()) {
                Text(
                    text = "У этого расширения нет дополнительных параметров.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    prefs.forEachIndexed { idx, pref ->
                        if (idx > 0) HorizontalDivider()
                        when (pref) {
                            is ExtensionPrefItem.SwitchPref -> {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onUpdatePref(pref, !pref.checked) }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(pref.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                        pref.summary?.takeIf { it.isNotBlank() }?.let {
                                            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Switch(
                                        checked = pref.checked,
                                        onCheckedChange = { onUpdatePref(pref, it) },
                                    )
                                }
                            }
                            is ExtensionPrefItem.TextPref -> {
                                var textVal by remember(pref.key, pref.value) { mutableStateOf(pref.value) }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(pref.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                    pref.summary?.takeIf { it.isNotBlank() }?.let {
                                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    OutlinedTextField(
                                        value = textVal,
                                        onValueChange = { textVal = it },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    if (textVal != pref.value) {
                                        FilledTonalButton(
                                            onClick = { onUpdatePref(pref, textVal.trim()) },
                                            shape = RoundedCornerShape(999.dp),
                                        ) {
                                            Text("Сохранить")
                                        }
                                    }
                                }
                            }
                            is ExtensionPrefItem.ListPref -> {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(pref.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                    pref.summary?.takeIf { it.isNotBlank() }?.let {
                                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    pref.entries.forEach { (entryVal, label) ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { onUpdatePref(pref, entryVal) }
                                                .padding(vertical = 2.dp),
                                        ) {
                                            RadioButton(
                                                selected = pref.selectedValue == entryVal,
                                                onClick = { onUpdatePref(pref, entryVal) },
                                            )
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.bodySmall,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                            }
                            is ExtensionPrefItem.MultiSelectPref -> {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(pref.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                    pref.summary?.takeIf { it.isNotBlank() }?.let {
                                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    pref.entries.forEach { (entryVal, label) ->
                                        val isChecked = entryVal in pref.selectedValues
                                        val toggle: () -> Unit = {
                                            val next = if (!isChecked) pref.selectedValues + entryVal else pref.selectedValues - entryVal
                                            onUpdatePref(pref, next)
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable(onClick = toggle)
                                                .padding(vertical = 2.dp),
                                        ) {
                                            Checkbox(
                                                checked = isChecked,
                                                onCheckedChange = { toggle() },
                                            )
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.bodySmall,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Готово")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExtensionBrowserBottomSheet(
    state: ExtensionBrowseState,
    onSelectTab: (ExtensionBrowseTab) -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpenItem: (ExtensionBrowseItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.target?.name ?: "Обзор источника",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Прямой каталог источника",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Закрыть")
                }
            }

            PrimaryTabRow(
                selectedTabIndex = ExtensionBrowseTab.entries.indexOf(state.tab).coerceAtLeast(0),
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                ExtensionBrowseTab.entries.forEach { tab ->
                    Tab(
                        selected = state.tab == tab,
                        onClick = { onSelectTab(tab) },
                        text = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }

            if (state.tab == ExtensionBrowseTab.SEARCH) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = onQueryChange,
                        placeholder = { Text("Поиск в источнике…") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSubmitSearch() }),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = onSubmitSearch,
                        enabled = state.query.isNotBlank() && !state.isLoading,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "Искать")
                    }
                }
            }

            when {
                state.isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
                state.errorMessage != null && state.items.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = AniNyaTokens.ErrorRed,
                            modifier = Modifier.size(36.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = state.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        FilledTonalButton(onClick = onRetry, shape = RoundedCornerShape(999.dp)) {
                            Text("Повторить")
                        }
                    }
                }
                state.items.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (state.tab == ExtensionBrowseTab.SEARCH && state.query.isBlank()) {
                                "Введи название тайтла для поиска в этом источнике."
                            } else {
                                "Ничего не найдено."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 112.dp),
                        contentPadding = PaddingValues(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        items(state.items, key = { it.url }) { item ->
                            BrowseAnimeGridCard(
                                item = item,
                                onClick = { onOpenItem(item) },
                            )
                        }
                        if (state.errorMessage != null) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "browse_err") {
                                Text(
                                    text = state.errorMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AniNyaTokens.ErrorRed,
                                    modifier = Modifier.padding(vertical = 4.dp),
                                )
                            }
                        }
                        if (state.hasNextPage) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "browse_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (state.isLoadingMore) {
                                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                                    } else {
                                        FilledTonalButton(
                                            onClick = onLoadMore,
                                            shape = RoundedCornerShape(999.dp),
                                        ) {
                                            Text("Ещё")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowseAnimeGridCard(
    item: ExtensionBrowseItem,
    onClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
        ) {
            AsyncImage(
                model = item.posterUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.82f),
                            ),
                        ),
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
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
    onBrowse: (InstalledExtension) -> Unit,
    onOpenSettings: (InstalledExtension) -> Unit,
    onInstall: (AvailableExtension) -> Unit,
    onUninstall: (String) -> Unit,
    onFindReposInBrowser: () -> Unit,
    onPickLocalApk: () -> Unit,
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
                    onBrowse = { onBrowse(ext) },
                    onOpenSettings = { onOpenSettings(ext) },
                    onUninstall = { onUninstall(ext.pkg) },
                )
            }
        }

        if (state.repos.isEmpty()) {
            item(key = "no_repos") {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "Как добавить любые озвучки (AniDUB, Dream Cast, Studio Band, субтитры)",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        )
                        Text(
                            text = "1. Нажми «Найти каталоги расширений» — откроется поиск каталогов Aniyomi в браузере.\n" +
                                "2. Открой любой каталог и нажми «Add to Aniyomi» (или скопируй ссылку на .json и вернись сюда — AniNya сама предложит подключить её в 1 клик!).\n" +
                                "3. Установи нужные русские источники из списка и нажми «Включить».",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = onFindReposInBrowser,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Найти каталоги расширений")
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            FilledTonalButton(
                                onClick = onOpenReposTab,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Вставить ссылку", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = onPickLocalApk,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("Из .apk", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        } else {
            item(key = "hdr_available") {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Доступные из каталогов",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
            }
            item(key = "search_bar") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        label = { Text("Поиск расширения по названию") },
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
    onBrowse: () -> Unit,
    onOpenSettings: () -> Unit,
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
                            text = "v${ext.versionName} • ${ext.lang.uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (ext.isTrusted && ext.isConfigurable && ext.loadError == null) {
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                Icons.Rounded.Settings,
                                contentDescription = "Настройки расширения",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = onUninstall) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Удалить", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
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
                            text = "Нажми «Включить», чтобы озвучки появились в аниме",
                            style = MaterialTheme.typography.labelSmall,
                            color = AniNyaTokens.OpeningAmber,
                        )
                    }
                    Button(onClick = onTrust, shape = RoundedCornerShape(999.dp)) {
                        Text("Включить")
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
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AniNyaTokens.SuccessGreen, modifier = Modifier.size(16.dp))
                        Text(
                            text = "Активно (${ext.sourceNames.joinToString(", ").ifBlank { "1 источник" }})",
                            style = MaterialTheme.typography.labelSmall,
                            color = AniNyaTokens.SuccessGreen,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(
                            onClick = onBrowse,
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Rounded.Explore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text("Обзор")
                        }
                        OutlinedButton(
                            onClick = onUntrust,
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("Отозвать")
                        }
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
    onFindReposInBrowser: () -> Unit,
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
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Где взять расширения с озвучками?",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = "1. Нажми «Найти каталоги в браузере» и открой любой каталог расширений Aniyomi.\n" +
                            "2. Нажми там «Add to Aniyomi» — либо скопируй ссылку на .json и вернись в AniNya (мы сами предложим подключить её в 1 клик).\n" +
                            "3. Установи русские источники (RU) и нажми «Включить».",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onFindReposInBrowser,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Найти каталоги в браузере")
                    }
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

private fun extractRepoUrlFromClipboard(context: Context): String? = runCatching {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
    if (text.isBlank()) return null
    val uri = Uri.parse(text)
    val scheme = uri.scheme?.lowercase().orEmpty()
    when {
        (scheme == "aniyomi" || scheme == "tachiyomi" || scheme == "aninya") && uri.host == "add-repo" ->
            uri.getQueryParameter("url")?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }
        scheme == "https" && text.contains(".json", ignoreCase = true) ->
            text.takeIf { it.length <= 512 && !it.contains(' ') }
        else -> null
    }
}.getOrNull()
