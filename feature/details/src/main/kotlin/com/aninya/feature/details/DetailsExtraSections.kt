package com.aninya.feature.details

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.episodeLabel
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.aninya.core.designsystem.component.RatingPill
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.Anime
import com.aninya.core.model.Episode
import com.aninya.core.model.EpisodeProgress
import com.aninya.core.model.LibraryEntry
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.AnimeRichExtras
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale

private val STATUS_LABELS get() = mapOf(
    WatchStatus.WATCHING to appText(TextRes.string.aninya_watching),
    WatchStatus.PLANNED to appText(TextRes.string.aninya_plan_to_watch_391),
    WatchStatus.COMPLETED to appText(TextRes.string.aninya_completed),
    WatchStatus.ON_HOLD to appText(TextRes.string.aninya_on_hold),
    WatchStatus.DROPPED to appText(TextRes.string.aninya_dropped),
)

internal fun formatNextEpisodeCountdown(iso: String?): String? {
    if (iso.isNullOrBlank()) return null
    val target = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull()
        ?: runCatching { Instant.parse(iso) }.getOrNull()
        ?: return null
    val diff = Duration.between(Instant.now(), target)
    if (diff.isNegative || diff.isZero) return null
    val days = diff.toDays()
    val hours = diff.toHours() % 24
    val mins = diff.toMinutes() % 60
    return when {
        days > 0 -> appText(TextRes.string.aninya_next_episode_in_d_h, days, hours)
        hours > 0 -> appText(TextRes.string.aninya_next_episode_in_h_min, hours, mins)
        else -> appText(TextRes.string.aninya_next_episode_in_min, mins)
    }
}

internal fun shareAnime(context: Context, anime: Anime) {
    val link = anime.shikimoriId?.let { "https://shikimori.io/animes/$it" }
        ?: anime.anilibertyId?.let { "https://aniliberty.top/anime/releases/release/$it" }
        ?: ""
    val scoreText = anime.score?.let { " (★ ${String.format(Locale.US, "%.1f", it)})" }.orEmpty()
    val text = buildString {
        append(anime.titleRu)
        append(scoreText)
        if (link.isNotBlank()) {
            append("\n")
            append(link)
        }
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, appText(TextRes.string.aninya_share_anime)))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LibraryRatingQuickBar(
    anime: Anime,
    entry: LibraryEntry?,
    nextEpisodeCountdown: String?,
    onOpenRatingDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        nextEpisodeCountdown?.let { countdown ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = countdown,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }

        Card(
            onClick = onOpenRatingDialog,
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (entry != null) {
                            STATUS_LABELS[entry.status] ?: entry.status.name
                        } else {
                            uiStrings.getString(TextRes.string.aninya_add_to_library_and_rate)
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                    val epTotal = anime.episodesTotal?.let { "/$it" }.orEmpty()
                    val epCount = entry?.watchedEpisodesCount ?: 0
                    val extraMeta = buildList {
                        if (entry != null) {
                            add("Серий: $epCount$epTotal")
                            if (entry.rewatchCount > 0) add("Пересмотров: ${entry.rewatchCount}")
                            if (!entry.userNote.isNullOrBlank()) add("📝 Заметка")
                        }
                    }.joinToString(" • ")
                    Text(
                        text = if (entry != null) {
                            extraMeta
                        } else {
                            uiStrings.getString(TextRes.string.aninya_synced_with_trackers)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if ((entry?.score ?: 0) > 0) AniNyaTokens.OpeningAmber.copy(alpha = 0.2f)
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = null,
                            tint = AniNyaTokens.OpeningAmber,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if ((entry?.score ?: 0) > 0) "${entry!!.score}/10" else uiStrings.getString(TextRes.string.aninya_rate),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RatingAndProgressDialog(
    anime: Anime,
    initialEntry: LibraryEntry?,
    defaultWatchedCount: Int,
    onSave: (
        status: WatchStatus,
        score: Int,
        watchedEpisodes: Int,
        rewatchCount: Int,
        userNote: String,
        notifyNewEpisodes: Boolean,
    ) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    // Фиксируем состояние по anime.id, чтобы фоновая синхронизация трекеров не сбрасывала ввод пользователя
    var selectedStatus by remember(anime.id) {
        mutableStateOf(initialEntry?.status ?: WatchStatus.WATCHING)
    }
    var selectedScore by remember(anime.id) {
        mutableIntStateOf(initialEntry?.score ?: 0)
    }
    var watchedEpisodes by remember(anime.id) {
        mutableIntStateOf(maxOf(initialEntry?.watchedEpisodesCount ?: 0, defaultWatchedCount))
    }
    var rewatchCount by remember(anime.id) {
        mutableIntStateOf(initialEntry?.rewatchCount ?: 0)
    }
    var userNote by remember(anime.id) {
        mutableStateOf(initialEntry?.userNote.orEmpty())
    }
    var notifyNewEpisodes by remember(anime.id) {
        mutableStateOf(initialEntry?.notifyNewEpisodes ?: true)
    }
    val maxEp = anime.episodesTotal ?: anime.episodesAired ?: 9999

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "Список, оценка и заметки",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )

                Text(uiStrings.getString(TextRes.string.aninya_status), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    WatchStatus.entries.forEach { st ->
                        FilterChip(
                            selected = selectedStatus == st,
                            onClick = {
                                selectedStatus = st
                                if (st == WatchStatus.COMPLETED && anime.episodesTotal != null) {
                                    watchedEpisodes = anime.episodesTotal!!
                                }
                            },
                            label = { Text(STATUS_LABELS[st] ?: st.name) },
                        )
                    }
                }

                Text(
                    text = if (selectedScore > 0) uiStrings.getString(TextRes.string.aninya_your_rating_10, selectedScore) else uiStrings.getString(TextRes.string.aninya_not_rated_yet),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    (0..10).forEach { value ->
                        FilterChip(
                            selected = selectedScore == value,
                            onClick = { selectedScore = value },
                            label = { Text(if (value == 0) "—" else value.toString()) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(uiStrings.getString(TextRes.string.aninya_episodes_watched_406), style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { watchedEpisodes = (watchedEpisodes - 1).coerceAtLeast(0) },
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = uiStrings.getString(TextRes.string.aninya_decrease))
                        }
                        Text(
                            text = if (anime.episodesTotal != null) "$watchedEpisodes / ${anime.episodesTotal}" else "$watchedEpisodes",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        )
                        IconButton(
                            onClick = { watchedEpisodes = (watchedEpisodes + 1).coerceAtMost(maxEp) },
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = uiStrings.getString(TextRes.string.aninya_increase))
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Пересмотров", style = MaterialTheme.typography.labelLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { rewatchCount = (rewatchCount - 1).coerceAtLeast(0) },
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = "Уменьшить пересмотры")
                        }
                        Text(
                            text = rewatchCount.toString(),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        )
                        IconButton(
                            onClick = { rewatchCount = (rewatchCount + 1).coerceAtMost(99) },
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Увеличить пересмотры")
                        }
                    }
                }

                OutlinedTextField(
                    value = userNote,
                    onValueChange = { if (it.length <= 500) userNote = it },
                    label = { Text("Личная заметка") },
                    placeholder = { Text("Впечатления, любимые моменты, с какой серии продолжить...") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Уведомления о новых сериях", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Пуш-оповещение при выходе новой серии этого тайтла",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = notifyNewEpisodes,
                        onCheckedChange = { notifyNewEpisodes = it },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (initialEntry != null) {
                        OutlinedButton(
                            onClick = onRemove,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(uiStrings.getString(TextRes.string.aninya_remove), color = AniNyaTokens.ErrorRed)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(999.dp)) {
                        Text(uiStrings.getString(TextRes.string.aninya_cancel))
                    }
                    Button(
                        onClick = {
                            onSave(
                                selectedStatus,
                                selectedScore,
                                watchedEpisodes,
                                rewatchCount,
                                userNote,
                                notifyNewEpisodes,
                            )
                        },
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(uiStrings.getString(TextRes.string.aninya_save))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EpisodesToolbar(
    totalCount: Int,
    visibleCount: Int,
    fillerCount: Int,
    isGridMode: Boolean,
    isDescending: Boolean,
    antiSpoilerMode: Boolean,
    hideFillers: Boolean,
    rangeLabels: List<String>,
    selectedRangeIndex: Int,
    onSelectRange: (Int) -> Unit,
    onJumpToEpisode: (Int) -> Unit,
    onToggleGridMode: () -> Unit,
    onToggleSort: () -> Unit,
    onToggleAntiSpoiler: () -> Unit,
    onToggleHideFillers: () -> Unit,
    onDownloadAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    var jumpDialogOpen by remember { mutableStateOf(false) }

    if (jumpDialogOpen) {
        var input by remember { mutableStateOf("") }
        Dialog(onDismissRequest = { jumpDialogOpen = false }) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Перейти к серии",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it.filter(Char::isDigit).take(4) },
                        label = { Text("Номер серии") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        OutlinedButton(onClick = { jumpDialogOpen = false }, shape = RoundedCornerShape(999.dp)) {
                            Text("Отмена")
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val ep = input.toIntOrNull()
                                if (ep != null && ep > 0) {
                                    jumpDialogOpen = false
                                    onJumpToEpisode(ep)
                                }
                            },
                            enabled = (input.toIntOrNull() ?: 0) > 0,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text("Перейти")
                        }
                    }
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val countLabel = if (visibleCount != totalCount) {
                "Серий: $visibleCount из $totalCount"
            } else {
                "Серий: $totalCount"
            }
            Text(
                text = countLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onDownloadAll,
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(uiStrings.getString(TextRes.string.aninya_download_all), style = MaterialTheme.typography.labelMedium)
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilterChip(
                selected = isDescending,
                onClick = onToggleSort,
                leadingIcon = { Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text(if (isDescending) uiStrings.getString(TextRes.string.aninya_newest_first) else uiStrings.getString(TextRes.string.aninya_oldest_first)) },
            )
            FilterChip(
                selected = isGridMode,
                onClick = onToggleGridMode,
                leadingIcon = {
                    Icon(
                        imageVector = if (isGridMode) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { Text(if (isGridMode) uiStrings.getString(TextRes.string.aninya_list) else uiStrings.getString(TextRes.string.aninya_grid)) },
            )
            FilterChip(
                selected = antiSpoilerMode,
                onClick = onToggleAntiSpoiler,
                label = { Text(if (antiSpoilerMode) uiStrings.getString(TextRes.string.aninya_spoiler_protection_on) else uiStrings.getString(TextRes.string.aninya_spoiler_protection_416)) },
            )
            if (fillerCount > 0 || hideFillers) {
                FilterChip(
                    selected = hideFillers,
                    onClick = onToggleHideFillers,
                    label = {
                        Text(
                            if (fillerCount > 0) "Скрыть филлеры ($fillerCount)" else "Скрыть филлеры",
                        )
                    },
                )
            }
        }

        if (rangeLabels.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item(key = "jump_to_ep") {
                    FilterChip(
                        selected = false,
                        onClick = { jumpDialogOpen = true },
                        label = { Text("Перейти к №…") },
                    )
                }
                items(rangeLabels.indices.toList(), key = { "range_$it" }) { idx ->
                    FilterChip(
                        selected = selectedRangeIndex == idx,
                        onClick = { onSelectRange(idx) },
                        label = { Text(rangeLabels[idx]) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun CompactEpisodesGridRow(
    rowEpisodes: List<Episode>,
    columns: Int = 5,
    progressByEpisode: Map<Int, EpisodeProgress>,
    onWatchEpisode: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rowEpisodes.forEach { ep ->
            val progress = progressByEpisode[ep.number]
            val watched = progress?.isWatched == true
            val inProgress = (progress?.positionMs ?: 0L) > 0L && !watched
            Surface(
                onClick = { onWatchEpisode(ep.number) },
                shape = RoundedCornerShape(12.dp),
                color = when {
                    watched -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                    inProgress -> MaterialTheme.colorScheme.tertiaryContainer
                    else -> MaterialTheme.colorScheme.surfaceContainer
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = ep.number.episodeLabel(),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (watched) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    if (ep.isFiller || ep.isRecap) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(5.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(
                                    if (ep.isFiller) AniNyaTokens.OpeningAmber
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                        )
                    }
                    if (watched) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(12.dp),
                        )
                    }
                }
            }
        }
        repeat((columns - rowEpisodes.size).coerceAtLeast(0)) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
internal fun CompactEpisodesGrid(
    episodes: List<Episode>,
    progressByEpisode: Map<Int, EpisodeProgress>,
    onWatchEpisode: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(episodes) { episodes.chunked(5) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        rows.forEach { rowEpisodes ->
            CompactEpisodesGridRow(
                rowEpisodes = rowEpisodes,
                progressByEpisode = progressByEpisode,
                onWatchEpisode = onWatchEpisode,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RichOverviewSection(
    anime: Anime,
    extras: AnimeRichExtras,
    isLoadingExtras: Boolean = false,
    relatedStatuses: Map<String, WatchStatus> = emptyMap(),
    currentWatchStatus: WatchStatus? = null,
    onOpenAnime: (String) -> Unit,
    onOpenTrailer: (String) -> Unit,
    onClickStudio: (String) -> Unit = {},
    onClickSeiyuu: (seiyuuName: String, personId: Long?) -> Unit = { _, _ -> },
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (isLoadingExtras) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = "Загружаем студии, персонажей и связанные тайтлы…",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Кликабельные студии + длительность + возрастной рейтинг
        val hasFacts = extras.studios.isNotEmpty() || extras.episodeDurationMin != null || extras.ageRating != null
        if (hasFacts) {
            FlowRow(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                extras.studios.forEach { studio ->
                    Surface(
                        onClick = { onClickStudio(studio) },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    ) {
                        Text(
                            text = "🎬 $studio",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                extras.episodeDurationMin?.let { min ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Text(
                            text = "$min мин/сер.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                extras.ageRating?.let { rating ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Text(
                            text = "Рейтинг: $rating",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        if (extras.characters.isNotEmpty()) {
            CharactersSeiyuuRail(
                characters = extras.characters,
                onClickSeiyuu = onClickSeiyuu,
            )
        }

        if (anime.genres.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                anime.genres.forEach { genre ->
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            text = genre,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }

        Text(
            text = anime.description?.ifBlank { uiStrings.getString(TextRes.string.aninya_no_description_available) } ?: uiStrings.getString(TextRes.string.aninya_no_description_available),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        // Трейлеры (PV)
        if (extras.trailers.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_trailers),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(extras.trailers, key = { it.url }) { trailer ->
                        OutlinedButton(
                            onClick = { onOpenTrailer(trailer.url) },
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(Icons.Rounded.PlayCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(trailer.name, maxLines = 1)
                        }
                    }
                }
            }
        }

        // Саундтреки (OP / ED из Jikan)
        if (!extras.themes.isEmpty) {
            AnimeSoundtracksSection(
                themes = extras.themes,
                onSearchTrack = onOpenTrailer,
            )
        }

        // Дерево / Порядок просмотра франшизы + прогресс прохождения
        if (extras.related.isNotEmpty()) {
            val orderedRelated = remember(extras.related) {
                sortFranchiseWatchOrder(extras.related)
            }
            val totalFranchiseParts = orderedRelated.size + 1
            val completedParts = orderedRelated.count { relatedStatuses[it.anime.id] == WatchStatus.COMPLETED } +
                if (currentWatchStatus == WatchStatus.COMPLETED) 1 else 0

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Порядок просмотра франшизы",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = "$completedParts / $totalFranchiseParts",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (completedParts > 0) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { (completedParts.toFloat() / totalFranchiseParts.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp)),
                    )
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(orderedRelated.distinctBy { it.anime.id }, key = { "rel_${it.anime.id}" }) { rel ->
                        MiniAnimeCard(
                            anime = rel.anime,
                            badge = rel.relationLabel,
                            watchStatus = relatedStatuses[rel.anime.id],
                            onClick = { onOpenAnime(rel.anime.id) },
                        )
                    }
                }
            }
        }

        // Похожие аниме
        if (extras.similar.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_similar_anime),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(extras.similar.distinctBy { it.id }, key = { "sim_${it.id}" }) { sim ->
                        MiniAnimeCard(
                            anime = sim,
                            badge = sim.year?.toString(),
                            watchStatus = relatedStatuses[sim.id],
                            onClick = { onOpenAnime(sim.id) },
                        )
                    }
                }
            }
        }
    }
}

internal fun sortFranchiseWatchOrder(related: List<com.aninya.data.catalog.RelatedAnimeItem>): List<com.aninya.data.catalog.RelatedAnimeItem> {
    fun relationRank(label: String): Int {
        val l = label.lowercase()
        return when {
            l.contains("предыстор") || l.contains("приквел") || l.contains("prequel") -> 0
            l.contains("основн") || l.contains("parent") -> 1
            l.contains("продолж") || l.contains("сиквел") || l.contains("sequel") -> 2
            l.contains("побоч") || l.contains("спин") || l.contains("side") || l.contains("spin") -> 3
            l.contains("альтерн") || l.contains("alternative") -> 4
            l.contains("компиляц") || l.contains("summary") -> 5
            else -> 6
        }
    }
    return related.sortedWith(
        compareBy<com.aninya.data.catalog.RelatedAnimeItem> { relationRank(it.relationLabel) }
            .thenBy { it.anime.year ?: Int.MAX_VALUE }
            .thenBy { it.anime.titleRu },
    )
}

@Composable
private fun AnimeSoundtracksSection(
    themes: com.aninya.data.catalog.AnimeThemes,
    onSearchTrack: (String) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Саундтреки (OP / ED)",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
        )
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (themes.openings.isNotEmpty()) {
                    Text(
                        text = "Опенинги",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    themes.openings.take(6).forEach { track ->
                        SoundtrackRow(track = track, onSearchTrack = onSearchTrack)
                    }
                }
                if (themes.endings.isNotEmpty()) {
                    if (themes.openings.isNotEmpty()) {
                        androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                    Text(
                        text = "Эндинги",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    themes.endings.take(6).forEach { track ->
                        SoundtrackRow(track = track, onSearchTrack = onSearchTrack)
                    }
                }
            }
        }
    }
}

@Composable
private fun SoundtrackRow(
    track: String,
    onSearchTrack: (String) -> Unit,
) {
    val cleanQuery = remember(track) {
        track.replace(Regex("^\\d+:\\s*"), "")
            .replace(Regex("\\(eps?\\s*[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .trim()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable {
                val encoded = java.net.URLEncoder.encode(cleanQuery, "UTF-8")
                onSearchTrack("https://music.youtube.com/search?q=$encoded")
            }
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayCircleOutline,
            contentDescription = "Найти трек",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = track,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MiniAnimeCard(
    anime: Anime,
    badge: String?,
    watchStatus: WatchStatus? = null,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(122.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.7f)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            AsyncImage(
                model = anime.posterUrl,
                contentDescription = anime.titleRu,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            watchStatus?.let { status ->
                val (label, bgColor) = when (status) {
                    WatchStatus.COMPLETED -> "✓" to Color(0xDD16A34A)
                    WatchStatus.WATCHING -> "▶" to Color(0xDD7C3AED)
                    WatchStatus.PLANNED -> "📌" to Color(0xDD0284C7)
                    WatchStatus.ON_HOLD -> "⏸" to Color(0xDDD97706)
                    WatchStatus.DROPPED -> "✕" to Color(0xDDDC2626)
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = bgColor,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
            anime.score?.let { score ->
                RatingPill(
                    score = String.format(Locale.US, "%.1f", score),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                )
            }
            if (!badge.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(0xCC09090D),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp),
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        Text(
            text = anime.titleRu,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
