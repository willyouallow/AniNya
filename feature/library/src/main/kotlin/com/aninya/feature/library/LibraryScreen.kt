package com.aninya.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.aninya.core.model.WatchStatus

private val STATUS_LABELS = mapOf(
    WatchStatus.WATCHING to "Смотрю",
    WatchStatus.PLANNED to "В планах",
    WatchStatus.COMPLETED to "Просмотрено",
    WatchStatus.ON_HOLD to "Отложено",
    WatchStatus.DROPPED to "Брошено",
)

@Composable
fun LibraryScreen(
    onAnimeClick: (String) -> Unit,
    onOpenSyncAndBackup: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        // Поиск по локальной базе (FTS4)
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = viewModel::updateSearchQuery,
            placeholder = { Text("Поиск по библиотеке (FTS)…") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (state.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Очистить")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        )

        // Быстрые действия: Загрузки + Shikimori Sync + Импорт Anixart / Бекап
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                AssistChip(
                    onClick = onOpenDownloads,
                    label = { Text("Загрузки") },
                )
            }
            item {
                AssistChip(
                    onClick = {
                        if (state.shikimoriAccount != null) viewModel.syncNow() else onOpenSyncAndBackup()
                    },
                    label = {
                        val label = when {
                            state.isSyncing -> "Синхронизация…"
                            state.shikimoriAccount != null && state.pendingSyncCount > 0 ->
                                "Shikimori (${state.pendingSyncCount})"
                            state.shikimoriAccount != null -> "Синхр. ${state.shikimoriAccount!!.nickname}"
                            else -> "Войти в Shikimori"
                        }
                        Text(label)
                    },
                    leadingIcon = {
                        if (state.isSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    },
                )
            }
            item {
                AssistChip(
                    onClick = onOpenSyncAndBackup,
                    label = { Text("Импорт Anixart / Бекап") },
                    leadingIcon = {
                        Icon(Icons.Rounded.Backup, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                )
            }
            items(LibrarySort.entries) { sortOption ->
                FilterChip(
                    selected = state.sort == sortOption,
                    onClick = { viewModel.selectSort(sortOption) },
                    label = { Text(sortOption.label) },
                )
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
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(WatchStatus.entries) { status ->
                val count = state.countsByStatus[status] ?: 0
                FilterChip(
                    selected = state.selectedStatus == status,
                    onClick = { viewModel.selectStatus(status) },
                    label = { Text("${STATUS_LABELS[status] ?: status.name} ($count)") },
                )
            }
        }

        if (state.items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (state.searchQuery.isNotBlank()) {
                        "По запросу «${state.searchQuery}» ничего не найдено."
                    } else {
                        "В списке «${STATUS_LABELS[state.selectedStatus]}» пока пусто.\nДобавляй тайтлы через закладку или перенеси список через «Импорт Anixart / Бекап»."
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
                items(state.items, key = { it.entry.animeId }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .clickable { onAnimeClick(item.entry.animeId) }
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            model = item.anime?.posterUrl,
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
                            val meta = buildList {
                                item.entry.preferredVoiceover?.let { add(it) }
                                if (item.entry.watchedEpisodesCount > 0) {
                                    val total = item.anime?.episodesTotal?.let { "/$it" } ?: ""
                                    add("Серий: ${item.entry.watchedEpisodesCount}$total")
                                }
                                if (item.entry.score > 0) add("★ ${item.entry.score}/10")
                            }.joinToString(" • ")
                            if (meta.isNotBlank()) {
                                Text(
                                    text = meta,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
