package com.aninya.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Search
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

private val STATUS_LABELS = mapOf(
    WatchStatus.WATCHING to "Смотрю",
    WatchStatus.PLANNED to "В планах",
    WatchStatus.COMPLETED to "Просмотрено",
    WatchStatus.ON_HOLD to "Отложено",
    WatchStatus.DROPPED to "Брошено",
)

private val LIBRARY_COLLECTION_EMOJIS = listOf("📁", "❤️", "🔥", "🌙", "👑", "🤝", "☕", "🎬")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    onAnimeClick: (String) -> Unit,
    onOpenSyncAndBackup: () -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var createCollectionDialogOpen by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var pendingDeleteCollection by remember { mutableStateOf<CollectionWithCountRow?>(null) }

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
                        text = "Новая коллекция",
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
                        placeholder = { Text("Например: Уютные тайтлы") },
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
                            Text("Создать")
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
                placeholder = { Text("Поиск по моим спискам…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Очистить")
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
                            contentDescription = if (state.hasAnyConnectedTracker) "Синхронизировать" else "Подключить трекер",
                        )
                    }
                }
            }

            Box {
                FilledTonalIconButton(
                    onClick = { sortMenuExpanded = true },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = "Сортировка")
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

        state.syncMessage?.let { msg ->
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(10.dp),
                )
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

        // Пользовательские коллекции / папки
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
                    label = { Text("+ Папка") },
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
                                contentDescription = "Удалить папку",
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
                            activeCollection != null ->
                                "В папке «${activeCollection.emoji} ${activeCollection.name}» пока пусто.\nДобавляй тайтлы через кнопку «📁 В коллекцию» в карточке аниме."
                            else ->
                                "В списке «${STATUS_LABELS[state.selectedStatus]}» пока пусто.\nДобавляй тайтлы через закладку или синхронизируй аккаунт Shikimori."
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
                        LibraryEntryCard(
                            item = item,
                            onClick = { onAnimeClick(item.entry.animeId) },
                            onIncrementEpisode = { viewModel.incrementWatchedEpisode(item) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryEntryCard(
    item: LibraryItemUi,
    onClick: () -> Unit,
    onIncrementEpisode: () -> Unit,
) {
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
    val canIncrement = item.anime != null &&
        item.entry.status != WatchStatus.COMPLETED &&
        item.entry.status != WatchStatus.DROPPED &&
        (total == null || total <= 0 || watched < total)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = thumbRequest,
                contentDescription = item.anime?.titleRu,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 58.dp, height = 82.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.anime?.titleRu ?: item.entry.animeId,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val epLabel = if (total != null && total > 0) "$watched / $total сер." else "$watched сер."
                val meta = buildList {
                    add(epLabel)
                    if (item.entry.score > 0) add("★ ${item.entry.score}/10")
                    item.entry.preferredVoiceover?.takeIf { it.isNotBlank() }?.let { add(it) }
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
