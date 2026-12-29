package com.aninya.feature.home

import com.aninya.core.common.R as TextRes
import com.aninya.core.model.episodeLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.aninya.core.designsystem.component.AniNyaWatchPillButton
import com.aninya.core.designsystem.component.HomeShimmerSkeleton
import com.aninya.core.designsystem.component.RatingPill
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.Anime
import com.aninya.core.model.AnimeStatus
import com.aninya.data.catalog.ContinueWatchingItem
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onAnimeClick: (String) -> Unit,
    onContinueClick: (animeId: String, episodeNumber: Int, providerId: String, voiceover: String?) -> Unit,
    onOpenCatalog: () -> Unit,
    onOpenSchedule: () -> Unit = onOpenCatalog,
    onOpenMoodSwiper: () -> Unit = {},
    onOpenTraceSearch: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    when {
        state.isLoading && state.heroItems.isEmpty() -> {
            HomeShimmerSkeleton()
        }
        state.error != null && state.heroItems.isEmpty() -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = state.error ?: uiStrings.getString(TextRes.string.aninya_could_not_load_catalog),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { viewModel.refresh(isPullRefresh = false) }, shape = RoundedCornerShape(999.dp)) {
                        Text(uiStrings.getString(TextRes.string.aninya_retry))
                    }
                }
            }
        }
        else -> {
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = { viewModel.refresh(isPullRefresh = true) },
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    if (state.heroItems.isNotEmpty()) {
                        item(key = "hero_carousel", contentType = "hero") {
                            HeroCarousel(
                                items = state.heroItems,
                                onAnimeClick = onAnimeClick,
                            )
                        }
                    }

                    // Быстрые инструменты открытия: Свайпер + Поиск по кадру + Случайное
                    item(key = "quick_actions", contentType = "quick_actions") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = onOpenMoodSwiper,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Explore, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(uiStrings.getString(TextRes.string.aninya_swipe), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            FilledTonalButton(
                                onClick = onOpenTraceSearch,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.ImageSearch, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(uiStrings.getString(TextRes.string.aninya_screenshot), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            FilledTonalButton(
                                onClick = { viewModel.pickRandomAnime(onAnimeClick) },
                                enabled = !state.isPickingRandom,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Casino, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (state.isPickingRandom) "..." else uiStrings.getString(TextRes.string.aninya_random), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    if (state.continueWatching.isNotEmpty()) {
                        item(key = "continue", contentType = "continue_rail") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SectionHeader(
                                    title = uiStrings.getString(TextRes.string.aninya_continue_watching),
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    items(
                                        items = state.continueWatching,
                                        key = { "${it.anime.id}_${it.progress.episodeNumber}" },
                                        contentType = { "continue_card" },
                                    ) { item ->
                                        ContinueWatchingCard(
                                            item = item,
                                            onClick = {
                                                onContinueClick(
                                                    item.anime.id,
                                                    item.progress.episodeNumber,
                                                    item.progress.lastProviderId?.takeIf { it.isNotBlank() } ?: "aniliberty",
                                                    item.progress.lastVoiceover,
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (state.airingToday.isNotEmpty()) {
                        item(key = "airing_today", contentType = "poster_rail") {
                            AnimePosterRail(
                                title = uiStrings.getString(TextRes.string.aninya_airing_today),
                                subtitle = uiStrings.getString(TextRes.string.aninya_new_episodes_on_the_schedule),
                                actionLabel = uiStrings.getString(TextRes.string.aninya_schedule),
                                onActionClick = onOpenSchedule,
                                items = state.airingToday,
                                keyPrefix = "today",
                                onAnimeClick = onAnimeClick,
                            )
                        }
                    }

                    if (state.recommendations.items.isNotEmpty()) {
                        item(key = "personal_recs") {
                            val sub = state.recommendations.basedOnTitle?.let { uiStrings.getString(TextRes.string.aninya_based_on, it) }
                            AnimePosterRail(
                                title = uiStrings.getString(TextRes.string.aninya_recommended_for_you),
                                subtitle = sub,
                                items = state.recommendations.items,
                                keyPrefix = "rec",
                                onAnimeClick = onAnimeClick,
                            )
                        }
                    }

                    if (state.popularOngoing.isNotEmpty()) {
                        item(key = "popular_ongoing") {
                            AnimePosterRail(
                                title = uiStrings.getString(TextRes.string.aninya_popular_ongoing_series),
                                actionLabel = uiStrings.getString(TextRes.string.aninya_all),
                                onActionClick = onOpenCatalog,
                                items = state.popularOngoing,
                                keyPrefix = "ongoing",
                                onAnimeClick = onAnimeClick,
                            )
                        }
                    }

                    if (state.topRated.isNotEmpty()) {
                        item(key = "top_rated") {
                            AnimePosterRail(
                                title = uiStrings.getString(TextRes.string.aninya_top_rated_569),
                                subtitle = uiStrings.getString(TextRes.string.aninya_highest_rated_on_shikimori_8_0),
                                actionLabel = uiStrings.getString(TextRes.string.aninya_catalog),
                                onActionClick = onOpenCatalog,
                                items = state.topRated,
                                keyPrefix = "top",
                                onAnimeClick = onAnimeClick,
                            )
                        }
                    }

                    if (state.popularMovies.isNotEmpty()) {
                        item(key = "movies") {
                            AnimePosterRail(
                                title = uiStrings.getString(TextRes.string.aninya_feature_films_571),
                                items = state.popularMovies,
                                keyPrefix = "movie",
                                onAnimeClick = onAnimeClick,
                            )
                        }
                    }

                    if (state.latestReleases.isNotEmpty()) {
                        item(key = "latest_libria") {
                            AnimePosterRail(
                                title = uiStrings.getString(TextRes.string.aninya_new_on_aniliberty),
                                subtitle = uiStrings.getString(TextRes.string.aninya_start_watching_with_the_built_in_dub),
                                items = state.latestReleases,
                                keyPrefix = "latest",
                                onAnimeClick = onAnimeClick,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroCarousel(
    items: List<Anime>,
    onAnimeClick: (String) -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { items.size })

    // Плавное авто-перелистывание карусели (на паузе, пока пользователь листает вручную)
    LaunchedEffect(items.size) {
        if (items.size > 1) {
            while (true) {
                delay(6_000L)
                if (!pagerState.isScrollInProgress) {
                    val next = (pagerState.currentPage + 1) % items.size
                    pagerState.animateScrollToPage(next)
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HorizontalPager(
            state = pagerState,
            contentPadding = PaddingValues(horizontal = 16.dp),
            pageSpacing = 12.dp,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            val anime = items[page]
            HeroBannerCard(
                anime = anime,
                onClick = { onAnimeClick(anime.id) },
            )
        }

        if (items.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(items.size) { index ->
                    val active = pagerState.currentPage == index
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .height(6.dp)
                            .width(if (active) 20.dp else 6.dp)
                            .clip(CircleShape)
                            .background(
                                if (active) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroBannerCard(
    anime: Anime,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val imageUrl = anime.bannerUrl ?: anime.posterUrl
    val heroRequest = remember(imageUrl) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .size(800, 460)
            .build()
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(255.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = heroRequest,
            contentDescription = anime.titleRu,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.42f to Color(0x6609090D),
                        1.0f to AniNyaTokens.OledBackground,
                    ),
                ),
        )
        if (anime.status == AnimeStatus.ONGOING) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = AniNyaTokens.SuccessGreen.copy(alpha = 0.92f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(14.dp),
            ) {
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_airing_574),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.Black,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        anime.score?.let { score ->
            RatingPill(
                score = String.format(Locale.US, "%.1f", score),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp),
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = anime.titleRu,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val meta = remember(anime.id, anime.episodesAired) {
                    buildList {
                        anime.genres.firstOrNull()?.let { add(it) }
                        anime.year?.let { add(it.toString()) }
                        anime.episodesAired?.let { ep ->
                            val total = anime.episodesTotal?.let { "/$it" } ?: ""
                            add(uiStrings.getString(TextRes.string.aninya_ep_575, ep, total))
                        }
                    }.joinToString(" • ")
                }
                if (meta.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0x9912121A),
                    ) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFE2E2EE),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }
                AniNyaWatchPillButton(
                    text = uiStrings.getString(TextRes.string.aninya_watch),
                    onClick = onClick,
                )
            }
        }
    }
}

@Composable
private fun AnimePosterRail(
    title: String,
    items: List<Anime>,
    keyPrefix: String,
    onAnimeClick: (String) -> Unit,
    subtitle: String? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader(
            title = title,
            subtitle = subtitle,
            actionLabel = actionLabel,
            onActionClick = onActionClick,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(
                items = items,
                key = { "${keyPrefix}_${it.id}" },
                contentType = { "poster_card" },
            ) { anime ->
                AnimePosterCard(
                    anime = anime,
                    onClick = { onAnimeClick(anime.id) },
                )
            }
        }
    }
}

@Composable
private fun ContinueWatchingCard(
    item: ContinueWatchingItem,
    onClick: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val thumbUrl = item.anime.bannerUrl ?: item.anime.posterUrl
    val thumbRequest = remember(thumbUrl) {
        ImageRequest.Builder(context)
            .data(thumbUrl)
            .size(480, 270)
            .build()
    }
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.width(214.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
            ) {
                AsyncImage(
                    model = thumbRequest,
                    contentDescription = item.anime.titleRu,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                1.0f to Color(0xCC09090D),
                            ),
                        ),
                )
                item.progress.lastVoiceover?.let { studio ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xB309090D),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    ) {
                        Text(
                            text = studio,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_episode_444, item.progress.episodeNumber.episodeLabel()),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp),
                )
            }
            LinearProgressIndicator(
                progress = { item.progress.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            Text(
                text = item.anime.titleRu,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun AnimePosterCard(
    anime: Anime,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val posterRequest = remember(anime.posterUrl) {
        ImageRequest.Builder(context)
            .data(anime.posterUrl)
            .size(300, 420)
            .build()
    }
    Column(
        modifier = Modifier
            .width(124.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.7f)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            AsyncImage(
                model = posterRequest,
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
        }
        Text(
            text = anime.titleRu,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SectionHeader(
    title: String,
    subtitle: String? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (actionLabel != null && onActionClick != null) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onActionClick),
            )
        }
    }
}
