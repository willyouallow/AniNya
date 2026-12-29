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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
                    Text(
                        text = if (entry != null) {
                            uiStrings.getString(TextRes.string.aninya_episodes_watched, epCount, epTotal)
                        } else {
                            uiStrings.getString(TextRes.string.aninya_synced_with_trackers)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    onSave: (WatchStatus, Int, Int) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    var selectedStatus by remember(initialEntry) {
        mutableStateOf(initialEntry?.status ?: WatchStatus.WATCHING)
    }
    var selectedScore by remember(initialEntry) {
        mutableIntStateOf(initialEntry?.score ?: 0)
    }
    var watchedEpisodes by remember(initialEntry, defaultWatchedCount) {
        mutableIntStateOf(maxOf(initialEntry?.watchedEpisodesCount ?: 0, defaultWatchedCount))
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
                    text = uiStrings.getString(TextRes.string.aninya_list_rating_and_progress),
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
                        onClick = { onSave(selectedStatus, selectedScore, watchedEpisodes) },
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
    isGridMode: Boolean,
    isDescending: Boolean,
    antiSpoilerMode: Boolean,
    onToggleGridMode: () -> Unit,
    onToggleSort: () -> Unit,
    onToggleAntiSpoiler: () -> Unit,
    onDownloadAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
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
            Text(
                text = uiStrings.getString(TextRes.string.aninya_episodes, totalCount),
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
    onOpenAnime: (String) -> Unit,
    onOpenTrailer: (String) -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Студия, длительность, возрастной рейтинг
        val facts = buildList {
            if (extras.studios.isNotEmpty()) add(uiStrings.getString(TextRes.string.aninya_studio, extras.studios.joinToString(", ")))
            extras.episodeDurationMin?.let { add(uiStrings.getString(TextRes.string.aninya_min_per_episode, it)) }
            extras.ageRating?.let { add(uiStrings.getString(TextRes.string.aninya_rating, it)) }
        }
        if (facts.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                facts.forEach { fact ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Text(
                            text = fact,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        if (extras.characters.isNotEmpty()) {
            CharactersSeiyuuRail(characters = extras.characters)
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

        // Хронология и связанные тайтлы (франшиза)
        if (extras.related.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_chronology_and_related_titles),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(extras.related, key = { "rel_${it.anime.id}" }) { rel ->
                        MiniAnimeCard(
                            anime = rel.anime,
                            badge = rel.relationLabel,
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
                    items(extras.similar, key = { "sim_${it.id}" }) { sim ->
                        MiniAnimeCard(
                            anime = sim,
                            badge = sim.year?.toString(),
                            onClick = { onOpenAnime(sim.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniAnimeCard(
    anime: Anime,
    badge: String?,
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
