package com.aninya.feature.extensions

import com.aninya.core.common.R as TextRes
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.rememberUpdatedState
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
    viewModel: ExtensionsViewModel = hiltViewModel(),
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val configState by viewModel.configState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var repoInput by rememberSaveable { mutableStateOf("") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var langFilter by rememberSaveable { mutableStateOf("ru") }
    var detectedClipboardRepo by remember { mutableStateOf<String?>(null) }
    var dismissedClipboardRepo by rememberSaveable { mutableStateOf<String?>(null) }
    var awaitingBrowserReturn by rememberSaveable { mutableStateOf(false) }

    val latestRepos by rememberUpdatedState(state.repos)

    // Пересканируем установленные APK при возврате на экран; буфер читаем ТОЛЬКО после возврата
    // из браузера (после нажатия «Найти каталоги»), чтобы не спамить системный тост Android 12+.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshAll()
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

    // 1-кликовое подтверждение диплинка aniyomi://add-repo?url=...
    if (!pendingRepoUrl.isNullOrBlank() && state.isSupported) {
        AlertDialog(
            onDismissRequest = onConsumePendingRepoUrl,
            title = { Text(uiStrings.getString(TextRes.string.aninya_add_extension_catalog)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_source),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = pendingRepoUrl,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_only_add_catalogs_you_trust),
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
                    Text(uiStrings.getString(TextRes.string.aninya_add))
                }
            },
            dismissButton = {
                TextButton(onClick = onConsumePendingRepoUrl) {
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
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = uiStrings.getString(TextRes.string.aninya_back))
                    }
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_extensions_and_dubs),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    )
                }
                IconButton(onClick = viewModel::refreshAll, enabled = !state.isRefreshing) {
                    if (state.isRefreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = uiStrings.getString(TextRes.string.aninya_refresh))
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
                            text = uiStrings.getString(TextRes.string.aninya_catalog_link_found_on_the_clipboard),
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
                                Text(uiStrings.getString(TextRes.string.aninya_connect))
                            }
                            TextButton(
                                onClick = {
                                    dismissedClipboardRepo = clipUrl
                                    detectedClipboardRepo = null
                                },
                            ) {
                                Text(uiStrings.getString(TextRes.string.aninya_hide_509))
                            }
                        }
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

            val tabs = listOf(uiStrings.getString(TextRes.string.aninya_extensions), uiStrings.getString(TextRes.string.aninya_repositories), uiStrings.getString(TextRes.string.aninya_dub_priority))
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
                    onOpenSettings = viewModel::openExtensionConfig,
                    onInstall = viewModel::installExtension,
                    onUninstall = viewModel::uninstallExtension,
                    onFindReposInBrowser = openRepoSearchInBrowser,
                    onPickLocalApk = {
                        localApkPicker.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                    },
                    onOpenReposTab = { selectedTab = 1 },
                )
                1 -> ReposTab(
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
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiStrings.getString(TextRes.string.aninya_settings_for, ext.name)) },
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
                    text = uiStrings.getString(TextRes.string.aninya_this_extension_has_no_additional_settings),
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
                                    modifier = Modifier.fillMaxWidth(),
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
                                            Text(uiStrings.getString(TextRes.string.aninya_save))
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
                                    pref.entries.forEach { (label, entryVal) ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            RadioButton(
                                                selected = pref.selectedValue == entryVal,
                                                onClick = { onUpdatePref(pref, entryVal) },
                                            )
                                            Text(label, style = MaterialTheme.typography.bodySmall)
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
                                    pref.entries.forEach { (label, entryVal) ->
                                        val isChecked = entryVal in pref.selectedValues
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Checkbox(
                                                checked = isChecked,
                                                onCheckedChange = { checked ->
                                                    val next = if (checked) pref.selectedValues + entryVal else pref.selectedValues - entryVal
                                                    onUpdatePref(pref, next)
                                                },
                                            )
                                            Text(label, style = MaterialTheme.typography.bodySmall)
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
                Text(uiStrings.getString(TextRes.string.aninya_done))
            }
        },
    )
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
    onOpenSettings: (InstalledExtension) -> Unit,
    onInstall: (AvailableExtension) -> Unit,
    onUninstall: (String) -> Unit,
    onFindReposInBrowser: () -> Unit,
    onPickLocalApk: () -> Unit,
    onOpenReposTab: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    if (!state.isSupported) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = uiStrings.getString(TextRes.string.aninya_the_store_edition_does_not_support_third),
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
                    text = uiStrings.getString(TextRes.string.aninya_installed, state.installed.size),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
            }
            items(state.installed, key = { "inst_${it.pkg}" }) { ext ->
                InstalledExtensionCard(
                    ext = ext,
                    onTrust = { onTrust(ext) },
                    onUntrust = { onUntrust(ext) },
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
                            text = uiStrings.getString(TextRes.string.aninya_how_to_add_dubs_and_subtitles),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        )
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_1_select_find_extension_catalogs_to_search) +
                                uiStrings.getString(TextRes.string.aninya_2_open_a_trusted_catalog_and_select) +
                                uiStrings.getString(TextRes.string.aninya_3_install_your_chosen_sources_and_select),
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
                            Text(uiStrings.getString(TextRes.string.aninya_find_extension_catalogs))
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
                                Text(uiStrings.getString(TextRes.string.aninya_paste_link), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = onPickLocalApk,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(uiStrings.getString(TextRes.string.aninya_from_apk), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        } else {
            item(key = "hdr_available") {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_available_from_catalogs),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
            }
            item(key = "search_bar") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        label = { Text(uiStrings.getString(TextRes.string.aninya_search_extensions_by_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("ru" to uiStrings.getString(TextRes.string.aninya_russian_ru), "all" to "RU + ALL", "any" to uiStrings.getString(TextRes.string.aninya_all)).forEach { (key, title) ->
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
    onOpenSettings: () -> Unit,
    onUninstall: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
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
                                contentDescription = uiStrings.getString(TextRes.string.aninya_extension_settings),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = onUninstall) {
                        Icon(Icons.Rounded.Delete, contentDescription = uiStrings.getString(TextRes.string.aninya_remove), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            text = uiStrings.getString(TextRes.string.aninya_select_enable_to_make_the_dubs_available),
                            style = MaterialTheme.typography.labelSmall,
                            color = AniNyaTokens.OpeningAmber,
                        )
                    }
                    Button(onClick = onTrust, shape = RoundedCornerShape(999.dp)) {
                        Text(uiStrings.getString(TextRes.string.aninya_enable))
                    }
                }
            } else if (ext.loadError != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = AniNyaTokens.ErrorRed, modifier = Modifier.size(16.dp))
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_loading_failed_532, ext.loadError),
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
                            text = uiStrings.getString(TextRes.string.aninya_active, ext.sourceNames.joinToString(", ").ifBlank { uiStrings.getString(TextRes.string.aninya_1_source) }),
                            style = MaterialTheme.typography.labelSmall,
                            color = AniNyaTokens.SuccessGreen,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(onClick = onUntrust, shape = RoundedCornerShape(999.dp)) {
                        Text(uiStrings.getString(TextRes.string.aninya_revoke))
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
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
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
                    Text(if (hasUpdate) uiStrings.getString(TextRes.string.aninya_refresh) else uiStrings.getString(TextRes.string.aninya_install_536))
                }
            } else {
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_installed_537),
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
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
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
                        text = uiStrings.getString(TextRes.string.aninya_where_can_i_find_dubbing_extensions),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_1_select_find_catalogs_in_browser_and) +
                            uiStrings.getString(TextRes.string.aninya_2_select_add_to_aniyomi_or_copy) +
                            uiStrings.getString(TextRes.string.aninya_3_install_russian_ru_sources_and_select),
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
                        Text(uiStrings.getString(TextRes.string.aninya_find_catalogs_in_browser))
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
                        text = uiStrings.getString(TextRes.string.aninya_add_aniyomi_repository),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                    OutlinedTextField(
                        value = repoInput,
                        onValueChange = onRepoInputChange,
                        label = { Text(uiStrings.getString(TextRes.string.aninya_url_of_index_min_json)) },
                        trailingIcon = {
                            IconButton(onClick = onPasteClipboard) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = uiStrings.getString(TextRes.string.aninya_paste))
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
                            Text(uiStrings.getString(TextRes.string.aninya_add))
                        }
                        if (state.isSupported) {
                            FilledTonalButton(
                                onClick = onPickLocalApk,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text(uiStrings.getString(TextRes.string.aninya_from_apk))
                            }
                        }
                    }
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_aninya_has_no_built_in_third_party),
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
                        Icon(Icons.Rounded.Delete, contentDescription = uiStrings.getString(TextRes.string.aninya_remove_repository))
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
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    var customStudio by rememberSaveable { mutableStateOf("") }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "vp_info") {
            Text(
                text = uiStrings.getString(TextRes.string.aninya_aninya_selects_an_available_dub_and_checks),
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
                    placeholder = { Text(uiStrings.getString(TextRes.string.aninya_add_a_studio_e_g_dream_cast)) },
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
                    Icon(Icons.Rounded.Add, contentDescription = uiStrings.getString(TextRes.string.aninya_add))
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
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = uiStrings.getString(TextRes.string.aninya_move_up))
                        }
                        IconButton(onClick = { onMoveDown(index) }, enabled = index < studios.lastIndex) {
                            Icon(Icons.Rounded.ArrowDownward, contentDescription = uiStrings.getString(TextRes.string.aninya_move_down))
                        }
                        if (studios.size > 1) {
                            IconButton(onClick = { onRemoveStudio(studio) }) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = uiStrings.getString(TextRes.string.aninya_remove),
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
            uri.getQueryParameter("url")?.trim()?.takeIf { it.startsWith("http") }
        (scheme == "https" || scheme == "http") && text.contains(".json", ignoreCase = true) ->
            text.takeIf { it.length <= 512 && !it.contains(' ') }
        else -> null
    }
}.getOrNull()
