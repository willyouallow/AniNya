package com.aninya.feature.downloads

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.episodeLabel
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.saveable.rememberSaveable
import com.aninya.data.download.AniNyaNotificationHelper
import android.provider.Settings
import android.content.Intent
import coil3.compose.AsyncImage
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.DownloadStatus
import com.aninya.data.download.AnimeStorageSummary
import com.aninya.data.download.DownloadEntryUi
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(
    onBack: () -> Unit,
    onPlayOffline: (animeId: String, episodeNumber: Int, providerId: String, voiceover: String, quality: String) -> Unit,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs = state.preferences
    var pendingDeleteItem by remember { mutableStateOf<DownloadEntryUi?>(null) }
    var pendingDeleteAnime by remember { mutableStateOf<AnimeStorageSummary?>(null) }
    var notificationsAvailable by remember(context) {
        mutableStateOf(AniNyaNotificationHelper.canPostEpisodes(context))
    }
    var requested by rememberSaveable { mutableStateOf(false) }
    fun refreshNotifications() {
        val enabled = AniNyaNotificationHelper.canPostEpisodes(context)
        val restored = !notificationsAvailable && enabled
        notificationsAvailable = enabled
        if (restored && prefs.notificationsEnabled) viewModel.checkNewEpisodesNow()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshNotifications() }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { refreshNotifications() }

    fun ensureNotificationPermission(openSettings: Boolean = false) {
        if (notificationsAvailable) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !requested &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requested = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (openSettings) {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            runCatching { context.startActivity(intent) }
        }
    }

    pendingDeleteAnime?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAnime = null },
            title = { Text("Удалить все серии тайтла?") },
            text = {
                Text("Будут удалены ${target.episodesCount} скачанных серий «${target.animeTitle}» (${formatBytes(target.totalBytes)}).")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteAllForAnime(target.animeId, target.animeTitle)
                        pendingDeleteAnime = null
                    },
                ) { Text("Удалить") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAnime = null }) { Text("Отмена") }
            },
        )
    }

    pendingDeleteItem?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteItem = null },
            title = { Text(uiStrings.getString(TextRes.string.aninya_delete_download)) },
            text = {
                Text(uiStrings.getString(TextRes.string.aninya_episode_of_will_be_removed_from_this, target.episodeNumber.episodeLabel(), target.animeTitle, target.voiceover))
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.delete(target)
                        pendingDeleteItem = null
                    },
                ) {
                    Text(uiStrings.getString(TextRes.string.aninya_remove))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteItem = null }) {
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
                    text = uiStrings.getString(TextRes.string.aninya_downloads_and_notifications_479),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (!notificationsAvailable) {
                    item(key = "notif_perm_banner") {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_allow_notifications_to_see_download_progress_and),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = { ensureNotificationPermission(openSettings = true) },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text(uiStrings.getString(TextRes.string.aninya_allow))
                                }
                            }
                        }
                    }
                }

                state.statusMessage?.let { msg ->
                    item(key = "dl_status_msg") {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                            modifier = Modifier.clickable { viewModel.clearStatusMessage() },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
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
                }

                // Менеджер хранилища офлайн-загрузок
                if (state.storageBreakdown.isNotEmpty()) {
                    item(key = "storage_manager_card") {
                        Card(
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Менеджер хранилища",
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                        )
                                        Text(
                                            text = "Занято: ${formatBytes(state.totalStorageBytes)} (${state.storageBreakdown.sumOf { it.episodesCount }} сер.)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = viewModel::deleteAllWatchedDownloads,
                                        shape = RoundedCornerShape(999.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.CleaningServices,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.size(6.dp))
                                        Text("Просмотренные", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                HorizontalDivider()
                                state.storageBreakdown.forEach { summary ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = summary.animeTitle,
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "${summary.episodesCount} сер. • ${formatBytes(summary.totalBytes)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        IconButton(onClick = { pendingDeleteAnime = summary }) {
                                            Icon(
                                                Icons.Rounded.Delete,
                                                contentDescription = "Удалить все серии тайтла",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Список загрузок
                item(key = "hdr_downloads") {
                    val activeCount = state.downloads.count {
                        it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.MUXING
                    }
                    val queuedCount = state.downloads.count { it.status == DownloadStatus.QUEUED }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Офлайн-серии (${state.downloads.size})",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        if (activeCount > 0 || queuedCount > 0) {
                            Text(
                                text = "Активно: $activeCount/2" + if (queuedCount > 0) " • Очередь: $queuedCount" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                if (state.downloads.isEmpty()) {
                    item(key = "empty_downloads") {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        ) {
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_no_downloads_yet_open_a_title_and),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                } else {
                    items(
                        state.downloads,
                        key = { "${it.animeId}:${it.episodeNumber}:${it.providerId}:${it.voiceover}:${it.quality}" },
                    ) { item ->
                        DownloadRowCard(
                            item = item,
                            onPlay = { onPlayOffline(item.animeId, item.episodeNumber, item.providerId, item.voiceover, item.quality) },
                            onPause = { viewModel.pause(item) },
                            onResume = {
                                ensureNotificationPermission()
                                viewModel.resume(item)
                            },
                            onExport = { viewModel.exportEpisode(item) },
                            onDelete = { pendingDeleteItem = item },
                        )
                    }
                }

                // Smart Auto-Download
                item(key = "smart_autodownload_card") {
                    Spacer(Modifier.height(4.dp))
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = uiStrings.getString(TextRes.string.smart_downloads_title),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_keep_the_following_number_of_episodes_downloaded),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(0, 1, 2, 3, 5).forEach { count ->
                                    FilterChip(
                                        selected = prefs.autoDownloadNextCount == count,
                                        onClick = {
                                            if (count > 0) ensureNotificationPermission()
                                            viewModel.updateSmartAutoDownload(
                                                nextCount = count,
                                                wifiOnly = prefs.autoDownloadWifiOnly,
                                                autoDeleteWatched = prefs.autoDeleteWatchedDownloads,
                                            )
                                        },
                                        label = { Text(if (count == 0) uiStrings.getString(TextRes.string.aninya_off) else uiStrings.getString(TextRes.string.aninya_ep, count)) },
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(uiStrings.getString(TextRes.string.aninya_wi_fi_only), style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = prefs.autoDownloadWifiOnly,
                                    onCheckedChange = { wifi ->
                                        viewModel.updateSmartAutoDownload(
                                            nextCount = prefs.autoDownloadNextCount,
                                            wifiOnly = wifi,
                                            autoDeleteWatched = prefs.autoDeleteWatchedDownloads,
                                        )
                                    },
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(uiStrings.getString(TextRes.string.aninya_automatically_delete_watched_episodes, prefs.markWatchedThresholdPercent), style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = prefs.autoDeleteWatchedDownloads,
                                    onCheckedChange = { del ->
                                        viewModel.updateSmartAutoDownload(
                                            nextCount = prefs.autoDownloadNextCount,
                                            wifiOnly = prefs.autoDownloadWifiOnly,
                                            autoDeleteWatched = del,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                // Умные пуши «по моей студии»
                item(key = "smart_notify_card") {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = uiStrings.getString(TextRes.string.aninya_studio_notifications),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    )
                                    Text(
                                        text = uiStrings.getString(TextRes.string.aninya_get_notified_when_an_episode_is_available),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = prefs.notificationsEnabled,
                                    onCheckedChange = { enabled ->
                                        if (enabled) ensureNotificationPermission()
                                        viewModel.updateSmartNotify(enabled, prefs.notifyIntervalHours)
                                    },
                                )
                            }

                            if (prefs.notificationsEnabled) {
                                Text(uiStrings.getString(TextRes.string.aninya_check_interval), style = MaterialTheme.typography.labelLarge)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    listOf(1, 3, 6).forEach { hrs ->
                                        FilterChip(
                                            selected = prefs.notifyIntervalHours == hrs,
                                            onClick = { viewModel.updateSmartNotify(true, hrs) },
                                            label = { Text(uiStrings.getString(TextRes.string.aninya_every_h, hrs)) },
                                        )
                                    }
                                }
                                Button(
                                    onClick = {
                                        if (notificationsAvailable) viewModel.checkNewEpisodesNow()
                                        else ensureNotificationPermission(openSettings = true)
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text(uiStrings.getString(TextRes.string.aninya_check_for_new_episodes_now))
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
private fun DownloadRowCard(
    item: DownloadEntryUi,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val statusLabel = when (item.status) {
        DownloadStatus.QUEUED -> uiStrings.getString(TextRes.string.aninya_queued)
        DownloadStatus.DOWNLOADING -> uiStrings.getString(TextRes.string.aninya_downloading_493, (item.progress * 100).toInt())
        DownloadStatus.MUXING -> uiStrings.getString(TextRes.string.aninya_preparing_offline_file)
        DownloadStatus.COMPLETED -> uiStrings.getString(TextRes.string.aninya_available_offline, formatBytes(item.totalBytes))
        DownloadStatus.PAUSED -> uiStrings.getString(TextRes.string.aninya_paused_at, (item.progress * 100).toInt())
        DownloadStatus.FAILED -> uiStrings.getString(TextRes.string.aninya_loading_failed)
    }
    val statusColor = when (item.status) {
        DownloadStatus.COMPLETED -> AniNyaTokens.SuccessGreen
        DownloadStatus.FAILED -> AniNyaTokens.ErrorRed
        DownloadStatus.MUXING, DownloadStatus.DOWNLOADING -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val canExport = item.status == DownloadStatus.COMPLETED &&
        !item.localFilePath.isNullOrBlank() &&
        !item.localFilePath!!.endsWith(".m3u8", ignoreCase = true)

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = item.status == DownloadStatus.COMPLETED) { onPlay() },
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AsyncImage(
                    model = item.posterUrl,
                    contentDescription = item.animeTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 50.dp, height = 70.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.animeTitle,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Серия ${item.episodeNumber} • ${item.voiceover}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (item.quality.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                            ) {
                                Text(
                                    text = item.quality,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = statusColor,
                    )
                }
                Row {
                    when (item.status) {
                        DownloadStatus.COMPLETED -> {
                            IconButton(onClick = onPlay) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = uiStrings.getString(TextRes.string.aninya_watch_offline), tint = MaterialTheme.colorScheme.primary)
                            }
                            if (canExport) {
                                IconButton(onClick = onExport) {
                                    Icon(Icons.Rounded.SaveAlt, contentDescription = "Экспорт в Movies/AniNya")
                                }
                            }
                        }
                        DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                            IconButton(onClick = onPause) {
                                Icon(Icons.Rounded.Pause, contentDescription = uiStrings.getString(TextRes.string.aninya_pause))
                            }
                        }
                        DownloadStatus.PAUSED, DownloadStatus.FAILED -> {
                            IconButton(onClick = onResume) {
                                Icon(Icons.Rounded.Refresh, contentDescription = uiStrings.getString(TextRes.string.aninya_retry), tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        DownloadStatus.MUXING -> Unit
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = uiStrings.getString(TextRes.string.aninya_remove), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.MUXING) {
                LinearProgressIndicator(
                    progress = { item.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return appText(TextRes.string.aninya_0_mb)
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, appText(TextRes.string.aninya_2f_gb), mb / 1024.0)
    } else {
        String.format(Locale.US, appText(TextRes.string.aninya_1f_mb), mb)
    }
}
