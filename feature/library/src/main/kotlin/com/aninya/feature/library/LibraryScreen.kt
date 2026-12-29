package com.aninya.feature.library

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.aninya.core.database.dao.CollectionWithCountRow
import com.aninya.core.model.WatchStatus

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow

private val STATUS_LABELS get() = mapOf(
    WatchStatus.WATCHING to appText(TextRes.string.aninya_watching),
    WatchStatus.PLANNED to appText(TextRes.string.aninya_plan_to_watch_391),
    WatchStatus.COMPLETED to appText(TextRes.string.aninya_completed),
    WatchStatus.ON_HOLD to appText(TextRes.string.aninya_on_hold),
    WatchStatus.DROPPED to appText(TextRes.string.aninya_dropped),
)

private val LIBRARY_COLLECTION_EMOJIS = listOf("📁", "❤️", "🔥", "🌙", "👑", "🤝", "☕", "🎬")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    onAnimeClick: (String) -> Unit,
    onOpenSyncAndBackup: () -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var createCollectionDialogOpen by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var pendingDeleteCollection by remember { mutableStateOf<CollectionWithCountRow?>(null) }
    var batchStatusMenuExpanded by remember { mutableStateOf(false) }
    var batchCollectionMenuExpanded by remember { mutableStateOf(false) }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            viewModel.importLocalFolder(treeUri) { importedAnimeId ->
                onAnimeClick(importedAnimeId)
            }
        }
    }

    if (confirmBatchDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            title = { Text("Удалить выбранные (${state.selectedAnimeIds.size})?") },
            text = { Text("Тайтлы будут удалены из вашей локальной библиотеки.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.batchDeleteFromLibrary()
                        confirmBatchDelete = false
                    },
                ) { Text("Удалить") }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDelete = false }) { Text("Отмена") }
            },
        )
    }

    pendingDeleteCollection?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteCollection = null },
            title = { Text("Удалить коллекцию?") },
            text = {
                Text("Папка «${target.emoji} ${target.name}» будет удалена. Сами тайтлы останутся в твоей библиотеке.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteCollection(target.id)
                        pendingDeleteCollection = null
                    },
                ) {
                    Text("Удалить")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteCollection = null }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (createCollectionDialogOpen) {
        var name by remember { mutableStateOf("") }
        var emoji by remember { mutableStateOf("📁") }
        Dialog(onDismissRequest = { createCollectionDialogOpen = false }) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_new_collection),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        LIBRARY_COLLECTION_EMOJIS.forEach { em ->
                            FilterChip(
                                selected = emoji == em,
                                onClick = { emoji = em },
                                label = { Text(em) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        placeholder = { Text(uiStrings.getString(TextRes.string.aninya_for_example_cozy_titles)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Button(
                            onClick = {
                                if (name.isNotBlank()) {
                                    viewModel.createCollection(name, emoji)
                                    createCollectionDialogOpen = false
                                }
                            },
                            enabled = name.isNotBlank(),
                        ) {
                            Text(uiStrings.getString(TextRes.string.aninya_create))
                        }
                    }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Компактная строка поиска + кнопки синхронизации и сортировки (без дублей с вкладкой «Ещё»)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::updateSearchQuery,
                placeholder = { Text(uiStrings.getString(TextRes.string.aninya_search_my_library), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_clear))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.weight(1f),
            )

            BadgedBox(
                badge = {
                    if (state.pendingSyncCount > 0) {
                        Badge { Text(state.pendingSyncCount.toString()) }
                    }
                },
            ) {
                FilledTonalIconButton(
                    onClick = {
                        if (state.hasAnyConnectedTracker) viewModel.syncNow() else onOpenSyncAndBackup()
                    },
                    modifier = Modifier.size(48.dp),
                ) {
                    if (state.isSyncing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            Icons.Rounded.Sync,
                            contentDescription = if (state.hasAnyConnectedTracker) uiStrings.getString(TextRes.string.aninya_sync) else uiStrings.getString(TextRes.string.aninya_connect_a_tracker),
                        )
                    }
                }
            }

            Box {
                FilledTonalIconButton(
                    onClick = { sortMenuExpanded = true },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = uiStrings.getString(TextRes.string.aninya_sort_by))
                }
                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false },
                ) {
                    LibrarySort.entries.forEach { sortOption ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (state.sort == sortOption) "✓ ${sortOption.label}" else sortOption.label,
                                    fontWeight = if (state.sort == sortOption) FontWeight.Bold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                viewModel.selectSort(sortOption)
                                sortMenuExpanded = false
                            },
                        )
                    }
                }
            }
        }

        // Панель пакетных действий при выделении (долгое нажатие на карточку)
        if (state.isSelectionMode) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = viewModel::clearSelection) {
                            Icon(Icons.Rounded.Close, contentDescription = "Снять выделение")
                        }
                        Text(
                            text = "Выбрано: ${state.selectedAnimeIds.size}",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = viewModel::selectAllVisible) {
                            Icon(Icons.Rounded.SelectAll, contentDescription = "Выбрать все")
                        }
                        Box {
                            IconButton(onClick = { batchStatusMenuExpanded = true }) {
                                Icon(Icons.Rounded.SwapHoriz, contentDescription = "Сменить статус")
                            }
                            DropdownMenu(
                                expanded = batchStatusMenuExpanded,
                                onDismissRequest = { batchStatusMenuExpanded = false },
                            ) {
                                WatchStatus.entries.forEach { st ->
                                    DropdownMenuItem(
                                        text = { Text(STATUS_LABELS[st] ?: st.name) },
                                        onClick = {
                                            viewModel.batchChangeStatus(st)
                                            batchStatusMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                        if (state.collections.isNotEmpty()) {
                            Box {
                                IconButton(onClick = { batchCollectionMenuExpanded = true }) {
                                    Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = "В коллекцию")
                                }
                                DropdownMenu(
                                    expanded = batchCollectionMenuExpanded,
                                    onDismissRequest = { batchCollectionMenuExpanded = false },
                                ) {
                                    state.collections.forEach { col ->
                                        DropdownMenuItem(
                                            text = { Text("${col.emoji} ${col.name}") },
                                            onClick = {
                                                viewModel.batchAddToCollection(col.id)
                                                batchCollectionMenuExpanded = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        IconButton(onClick = viewModel::batchTogglePin) {
                            Icon(Icons.Rounded.PushPin, contentDescription = "Закрепить / открепить")
                        }
                        IconButton(onClick = { confirmBatchDelete = true }) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "Удалить",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }

        state.syncMessage?.let { msg ->
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clickable { viewModel.clearSyncMessage() },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Скрыть",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        // Вкладки статусов со счётчиками
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(WatchStatus.entries, key = { it.name }) { status ->
                val count = state.countsByStatus[status] ?: 0
                FilterChip(
                    selected = state.selectedCollectionId == null && state.selectedStatus == status,
                    onClick = { viewModel.selectStatus(status) },
                    label = { Text("${STATUS_LABELS[status] ?: status.name} ($count)") },
                )
            }
        }

        // Умные фильтры (Офлайн, Закреплённые, С заметками, Давно не смотрел)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(LibrarySmartFilter.entries, key = { "sf_${it.name}" }) { sf ->
                FilterChip(
                    selected = state.smartFilter == sf,
                    onClick = { viewModel.selectSmartFilter(sf) },
                    label = { Text(sf.label) },
                )
            }
        }

        // Пользовательские коллекции / папки + импорт локальной папки с сериалом
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "new_collection") {
                AssistChip(
                    onClick = { createCollectionDialogOpen = true },
                    leadingIcon = {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text("+ Коллекция") },
                )
            }
            item(key = "import_local_folder") {
                AssistChip(
                    onClick = { folderPicker.launch(null) },
                    leadingIcon = {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text("+ Папка с видео") },
                )
            }
            items(state.collections, key = { "col_${it.id}" }) { col ->
                val selected = state.selectedCollectionId == col.id
                FilterChip(
                    selected = selected,
                    onClick = { viewModel.selectCollection(col.id) },
                    label = { Text("${col.emoji} ${col.name} (${col.itemCount})") },
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = uiStrings.getString(TextRes.string.aninya_delete_folder),
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { pendingDeleteCollection = col },
                            )
                        }
                    } else null,
                )
            }
        }

        PullToRefreshBox(
            isRefreshing = state.isSyncing,
            onRefresh = {
                if (state.hasAnyConnectedTracker) viewModel.syncNow()
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            if (state.items.isEmpty()) {
                val activeCollection = state.collections.firstOrNull { it.id == state.selectedCollectionId }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when {
                            state.searchQuery.isNotBlank() ->
                                "По запросу «${state.searchQuery}» ничего не найдено."
                            state.smartFilter != LibrarySmartFilter.ALL ->
                                "Нет тайтлов под фильтр «${state.smartFilter.label}»."
                            activeCollection != null ->
                                uiStrings.getString(TextRes.string.aninya_is_empty_use_add_to_collection_on, activeCollection.emoji, activeCollection.name)
                            else ->
                                uiStrings.getString(TextRes.string.aninya_is_empty_bookmark_a_title_or_sync, STATUS_LABELS[state.selectedStatus])
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        items = state.items,
                        key = { it.entry.animeId },
                        contentType = { "library_entry" },
                    ) { item ->
                        val isSelected = item.entry.animeId in state.selectedAnimeIds
                        LibraryEntryCard(
                            item = item,
                            isSelected = isSelected,
                            isSelectionMode = state.isSelectionMode,
                            onClick = {
                                if (state.isSelectionMode) {
                                    viewModel.toggleSelectItem(item.entry.animeId)
                                } else {
                                    onAnimeClick(item.entry.animeId)
                                }
                            },
                            onLongClick = { viewModel.toggleSelectItem(item.entry.animeId) },
                            onIncrementEpisode = { viewModel.incrementWatchedEpisode(item) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryEntryCard(
    item: LibraryItemUi,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onIncrementEpisode: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val posterUrl = item.anime?.posterUrl
    val thumbRequest = remember(posterUrl) {
        ImageRequest.Builder(context)
            .data(posterUrl)
            .size(180, 250)
            .build()
    }
    val total = item.anime?.episodesTotal
    val watched = item.entry.watchedEpisodesCount
    val canIncrement = !isSelectionMode &&
        item.anime != null &&
        item.entry.status != WatchStatus.COMPLETED &&
        item.entry.status != WatchStatus.DROPPED &&
        (total == null || total <= 0 || watched < total)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    AsyncImage(
                        model = thumbRequest,
                        contentDescription = item.anime?.titleRu,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(width = 58.dp, height = 82.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = "Выбрано",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (item.isPinned) {
                            Icon(
                                Icons.Rounded.PushPin,
                                contentDescription = "Закреплено",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        if (item.hasDownloads || item.isLocalFolder) {
                            Icon(
                                imageVector = if (item.isLocalFolder) Icons.Rounded.FolderOpen else Icons.Rounded.OfflinePin,
                                contentDescription = if (item.isLocalFolder) "Локальная папка" else "Доступно офлайн",
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        Text(
                            text = item.anime?.titleRu ?: item.entry.animeId,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    val epLabel = if (total != null && total > 0) "$watched / $total сер." else "$watched сер."
                    val meta = buildList {
                        add(epLabel)
                        if (item.entry.score > 0) add("★ ${item.entry.score}/10")
                        if (item.isLocalFolder) {
                            add("Локальная папка")
                        } else {
                            item.entry.preferredVoiceover?.takeIf { it.isNotBlank() }?.let { add(it) }
                        }
                    }.joinToString(" • ")
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (canIncrement) {
                    FilledTonalButton(
                        onClick = onIncrementEpisode,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("1", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
            if (total != null && total > 0 && watched > 0) {
                LinearProgressIndicator(
                    progress = { (watched.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                )
            }
        }
    }
}

