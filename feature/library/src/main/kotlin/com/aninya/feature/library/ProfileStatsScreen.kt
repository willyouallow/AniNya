package com.aninya.feature.library

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.episodeLabel
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.WatchStatus
import java.util.Locale

private val PROFILE_STATUS_META get() = listOf(
    Triple(WatchStatus.WATCHING, appText(TextRes.string.aninya_watching), Color(0xFF7C6CFF)),
    Triple(WatchStatus.COMPLETED, appText(TextRes.string.aninya_completed), Color(0xFF34D399)),
    Triple(WatchStatus.PLANNED, appText(TextRes.string.aninya_plan_to_watch_391), Color(0xFF38BDF8)),
    Triple(WatchStatus.ON_HOLD, appText(TextRes.string.aninya_on_hold), Color(0xFFFBBF24)),
    Triple(WatchStatus.DROPPED, appText(TextRes.string.aninya_dropped), Color(0xFFF87171)),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileStatsScreen(
    onBack: () -> Unit,
    onOpenSyncAndBackup: () -> Unit,
    onOpenAnime: (String) -> Unit,
    onWatchHistoryItem: (animeId: String, episodeNumber: Int, providerId: String, voiceover: String?) -> Unit,
    viewModel: ProfileStatsViewModel = hiltViewModel(),
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(uiStrings.getString(TextRes.string.aninya_clear_watch_history)) },
            text = { Text(uiStrings.getString(TextRes.string.aninya_playback_positions_and_watched_episodes_will_be)) },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; viewModel.clearWatchHistory() }) { Text(uiStrings.getString(TextRes.string.aninya_clear)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(uiStrings.getString(TextRes.string.aninya_cancel)) } },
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
                .navigationBarsPadding(),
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
                    text = uiStrings.getString(TextRes.string.aninya_profile_and_statistics),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                // Карточка профиля (Shikimori / AniList / MAL) + Архетип + Аниме-паспорт 9:16
                item(key = "profile_header") {
                    Card(
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(58.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val avatarUrl = state.avatarUrl
                                    if (!avatarUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = avatarUrl,
                                            contentDescription = state.displayName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Text(
                                            text = (state.displayName.firstOrNull() ?: 'A').uppercaseChar().toString(),
                                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text(
                                        text = state.displayName,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    )
                                    Text(
                                        text = "${state.archetype.emoji} ${state.archetype.title}",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = if (state.connectedTrackersLabel != null) {
                                            state.connectedTrackersLabel +
                                                if (state.pendingSyncCount > 0) uiStrings.getString(TextRes.string.aninya_queued_618, state.pendingSyncCount) else ""
                                        } else {
                                            state.archetype.subtitle
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Button(
                                    onClick = { if (state.hasAnyConnectedTracker) viewModel.syncNow() else onOpenSyncAndBackup() },
                                    enabled = !state.isSyncing,
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    if (state.isSyncing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    } else {
                                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (state.hasAnyConnectedTracker) uiStrings.getString(TextRes.string.aninya_sync_619) else uiStrings.getString(TextRes.string.aninya_sign_in))
                                    }
                                }
                            }

                            FilledTonalButton(
                                onClick = {
                                    viewModel.generatePassportCard { uri ->
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "image/png"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            putExtra(
                                                Intent.EXTRA_TEXT,
                                                uiStrings.getString(TextRes.string.aninya_my_aninya_anime_passport_episodes, state.archetype.emoji, state.archetype.title, state.totalEpisodesWatched),
                                            )
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(share, uiStrings.getString(TextRes.string.aninya_share_anime_passport)))
                                    }
                                },
                                enabled = !state.isGeneratingPassport,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                if (state.isGeneratingPassport) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(uiStrings.getString(TextRes.string.aninya_creating_9_16_card))
                                } else {
                                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(uiStrings.getString(TextRes.string.aninya_share_anime_passport_9_16))
                                    Spacer(Modifier.width(6.dp))
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                state.statusMessage?.let { msg ->
                    item(key = "status_banner") {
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

                // Сетка KPI 2x2
                item(key = "kpi_grid") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatKpiTile(
                                title = uiStrings.getString(TextRes.string.aninya_total_in_library),
                                value = state.totalTitles.toString(),
                                subtitle = uiStrings.getString(TextRes.string.aninya_titles),
                                modifier = Modifier.weight(1f),
                            )
                            StatKpiTile(
                                title = uiStrings.getString(TextRes.string.aninya_completed),
                                value = state.totalEpisodesWatched.toString(),
                                subtitle = if (state.repeats > 0) uiStrings.getString(TextRes.string.aninya_including_rewatches, state.repeats) else uiStrings.getString(TextRes.string.aninya_episodes_628),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatKpiTile(
                                title = uiStrings.getString(TextRes.string.aninya_watch_time),
                                value = formatWatchDuration(state.estimatedMinutesWatched),
                                subtitle = uiStrings.getString(TextRes.string.aninya_estimated_from_episode_duration),
                                modifier = Modifier.weight(1f),
                            )
                            StatKpiTile(
                                title = uiStrings.getString(TextRes.string.aninya_average_rating),
                                value = state.averageScore?.let { String.format(Locale.US, "★ %.2f", it) } ?: "—",
                                subtitle = if (state.scoredCount > 0) uiStrings.getString(TextRes.string.aninya_rated, state.scoredCount) else uiStrings.getString(TextRes.string.aninya_no_ratings),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // Распределение по статусам
                if (state.totalTitles > 0) {
                    item(key = "status_breakdown") {
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_library_breakdown),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(12.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                ) {
                                    PROFILE_STATUS_META.forEach { (status, _, color) ->
                                        val count = state.countsByStatus[status] ?: 0
                                        if (count > 0) {
                                            Box(
                                                modifier = Modifier
                                                    .weight(count.toFloat())
                                                    .fillMaxHeight()
                                                    .background(color),
                                            )
                                        }
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    PROFILE_STATUS_META.forEach { (status, label, color) ->
                                        val count = state.countsByStatus[status] ?: 0
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .clip(CircleShape)
                                                    .background(color),
                                            )
                                            Text(
                                                text = "$label: $count",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Топ любимых жанров
                if (state.topGenres.isNotEmpty()) {
                    item(key = "top_genres") {
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_favorite_genres),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                )
                                state.topGenres.forEach { g ->
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(g.genre, style = MaterialTheme.typography.bodySmall)
                                            Text(
                                                text = "${g.count}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { g.share.coerceIn(0.05f, 1f) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(999.dp)),
                                            color = MaterialTheme.colorScheme.primary,
                                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // История просмотров
                item(key = "history_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_watch_history),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        )
                        if (state.watchHistory.isNotEmpty()) {
                            TextButton(onClick = { confirmClear = true }) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(uiStrings.getString(TextRes.string.aninya_clear))
                            }
                        }
                    }
                }

                if (state.watchHistory.isEmpty()) {
                    item(key = "history_empty") {
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_recently_opened_episodes_will_appear_here),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(state.watchHistory, key = { "hist_${it.animeId}_${it.episodeNumber}" }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .clickable { onOpenAnime(item.animeId) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AsyncImage(
                                model = item.posterUrl,
                                contentDescription = item.titleRu,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 48.dp, height = 68.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = item.titleRu,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sub = buildList {
                                    add(uiStrings.getString(TextRes.string.aninya_episode_444, item.episodeNumber.episodeLabel()))
                                    if (item.isWatched) add(uiStrings.getString(TextRes.string.aninya_completed_247))
                                    else if (item.durationMs > 0L) add("${formatClock(item.positionMs)} / ${formatClock(item.durationMs)}")
                                    item.voiceover?.takeIf { it.isNotBlank() }?.let { add(it) }
                                }.joinToString(" • ")
                                Text(
                                    text = sub,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.isWatched) AniNyaTokens.SuccessGreen else MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = formatRelativeAgo(item.watchedAt),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    onWatchHistoryItem(
                                        item.animeId,
                                        item.episodeNumber,
                                        item.providerId,
                                        item.voiceover,
                                    )
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = uiStrings.getString(TextRes.string.aninya_watch),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatKpiTile(
    title: String,
    value: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private fun formatWatchDuration(totalMinutes: Long): String {
    if (totalMinutes <= 0L) return appText(TextRes.string.aninya_0_h)
    val totalHours = totalMinutes / 60L
    val days = totalHours / 24L
    val remHours = totalHours % 24L
    return when {
        days > 0L -> appText(TextRes.string.aninya_d_h, days, remHours)
        totalHours > 0L -> appText(TextRes.string.aninya_h_638, totalHours)
        else -> appText(TextRes.string.aninya_min_639, totalMinutes)
    }
}

private fun formatClock(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}

private fun formatRelativeAgo(timestampMs: Long): String {
    val diffSec = ((System.currentTimeMillis() - timestampMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> appText(TextRes.string.aninya_just_now)
        diffSec < 3600L -> appText(TextRes.string.aninya_min_ago, diffSec / 60L)
        diffSec < 86_400L -> appText(TextRes.string.aninya_h_ago, diffSec / 3600L)
        diffSec < 172_800L -> appText(TextRes.string.aninya_yesterday)
        else -> appText(TextRes.string.aninya_days_ago, diffSec / 86_400L)
    }
}
