package com.aninya.feature.home

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.CatalogSort
import com.aninya.core.model.CatalogSourceMode
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.ContinueWatchingItem
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onAnimeClick: (String) -> Unit,
    onContinueClick: (animeId: String, episodeNumber: Int, providerId: String, voiceover: String?) -> Unit,
    onOpenCatalog: () -> Unit,
    onOpenCatalogWithFilter: ((CatalogFilter) -> Unit)? = null,
    onOpenSchedule: () -> Unit = onOpenCatalog,
    onOpenMoodSwiper: () -> Unit = {},
    onOpenTraceSearch: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var quickActionAnime by remember { mutableStateOf<Anime?>(null) }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    quickActionAnime?.let { target ->
        PosterQuickActionSheet(
            anime = target,
            onDismiss = { quickActionAnime = null },
            onAddToPlanned = {
                quickActionAnime = null
                viewModel.quickSetWatchStatus(target, WatchStatus.PLANNED)
            },
            onSetWatching = {
                quickActionAnime = null
                viewModel.quickSetWatchStatus(target, WatchStatus.WATCHING)
            },
            onShareDeepLink = {
                quickActionAnime = null
                shareAnimeDeepLink(context, target)
            },
        )
    }

    val openFilteredCatalog: (CatalogFilter) -> Unit = { filter ->
        if (onOpenCatalogWithFilter != null) {
            onOpenCatalogWithFilter(filter)
        } else {
            onOpenCatalog()
        }
    }

    val hasAnyContent = state.heroItems.isNotEmpty() ||
        state.continueWatching.isNotEmpty() ||
        state.offlineCached.isNotEmpty() ||
        state.popularOngoing.isNotEmpty() ||
        state.latestReleases.isNotEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            state.isLoading && !hasAnyContent -> {
                HomeShimmerSkeleton()
            }
            state.error != null && !hasAnyContent -> {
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
                            text = state.error ?: "Не удалось загрузить каталог",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = { viewModel.refresh(isPullRefresh = false) }, shape = RoundedCornerShape(999.dp)) {
                            Text("Повторить")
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
                        if (state.error != null) {
                            item(key = "offline_banner", contentType = "offline_banner") {
                                Card(
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CloudOff,
                                            contentDescription = null,
                                            tint = AniNyaTokens.OpeningAmber,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Офлайн-режим",
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            )
                                            Text(
                                                text = state.error ?: "Нет соединения с сетью",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { viewModel.refresh(isPullRefresh = true) },
                                            shape = RoundedCornerShape(999.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        ) {
                                            Text("Повторить", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }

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
                                    Text("Свайпер", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                FilledTonalButton(
                                    onClick = onOpenTraceSearch,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.ImageSearch, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("По кадру", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                    Text(if (state.isPickingRandom) "..." else "Рандом", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        if (state.continueWatching.isNotEmpty()) {
                            item(key = "continue", contentType = "continue_rail") {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SectionHeader(
                                        title = "Продолжить просмотр",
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

                        if (state.error != null && state.heroItems.isEmpty() && state.offlineCached.isNotEmpty()) {
                            item(key = "offline_cached", contentType = "poster_rail") {
                                AnimePosterRail(
                                    title = "Сохранённые в кэше",
                                    subtitle = "Доступны без сети",
                                    items = state.offlineCached,
                                    keyPrefix = "cached",
                                    onAnimeClick = onAnimeClick,
                                    onAnimeLongClick = { quickActionAnime = it },
                                )
                            }
                        }

                        if (state.airingToday.isNotEmpty()) {
                            item(key = "airing_today", contentType = "poster_rail") {
                                AnimePosterRail(
                                    title = "Выходит сегодня",
                                    subtitle = "Свежие серии по расписанию",
                                    actionLabel = "Календарь",
                                    onActionClick = onOpenSchedule,
                                    items = state.airingToday,
                                    keyPrefix = "today",
                                    onAnimeClick = onAnimeClick,
                                    onAnimeLongClick = { quickActionAnime = it },
                                )
                            }
                        }

                        if (state.recommendations.items.isNotEmpty()) {
                            item(key = "personal_recs") {
                                val sub = state.recommendations.basedOnTitle?.let { "На основе: $it" }
                                AnimePosterRail(
                                    title = "Рекомендации для тебя",
                                    subtitle = sub,
                                    items = state.recommendations.items,
                                    keyPrefix = "rec",
                                    onAnimeClick = onAnimeClick,
                                    onAnimeLongClick = { quickActionAnime = it },
                                )
                            }
                        }

                        if (state.popularOngoing.isNotEmpty()) {
                            item(key = "popular_ongoing") {
                                AnimePosterRail(
                                    title = "Популярные онгоинги",
                                    actionLabel = "Все",
                                    onActionClick = {
                                        openFilteredCatalog(
                                            CatalogFilter(
                                                sourceMode = CatalogSourceMode.SHIKIMORI,
                                                sort = CatalogSort.POPULARITY,
                                                status = AnimeStatus.ONGOING,
                                            ),
                                        )
                                    },
                                    items = state.popularOngoing,
                                    keyPrefix = "ongoing",
                                    onAnimeClick = onAnimeClick,
                                    onAnimeLongClick = { quickActionAnime = it },
                                )
                            }
                        }

                        if (state.topRated.isNotEmpty()) {
                            item(key = "top_rated") {
                                AnimePosterRail(
                                    title = "Топ по рейтингу",
                                    subtitle = "Лучшие оценки Shikimori (8.0+)",
                                    actionLabel = "Каталог",
                                    onActionClick = {
                                        openFilteredCatalog(
                                            CatalogFilter(
                                                sourceMode = CatalogSourceMode.SHIKIMORI,
                                                sort = CatalogSort.RATING,
                                                minScore = 8,
                                            ),
                                        )
                                    },
                                    items = state.topRated,
                                    keyPrefix = "top",
                                    onAnimeClick = onAnimeClick,
                                    onAnimeLongClick = { quickActionAnime = it },
                                )
                            }
                        }

                        if (state.popularMovies.isNotEmpty()) {
                            item(key = "movies") {
                                AnimePosterRail(
                                    title = "Полнометражные фильмы",
                                    actionLabel = "Все",
                                    onActionClick = {
                                        openFilteredCatalog(
                                            CatalogFilter(
                                                sourceMode = CatalogSourceMode.SHIKIMORI,
                                                sort = CatalogSort.POPULARITY,
                                                kind = AnimeKind.MOVIE,
                                            ),
                                        )
                                    },
                                    items = state.popularMovies,
                                    keyPrefix = "movie",
                                    onAnimeClick = onAnimeClick,
                                    onAnimeLongClick = { quickActionAnime = it },
                                )
                            }
                        }

                        if (state.latestReleases.isNotEmpty()) {
                            item(key = "latest_libria") {
                                AnimePosterRail(
                                    title = "Свежее в AniLiberty",
                                    subtitle = "Мгновенный запуск во встроенной озвучке",
                                    actionLabel = "Все",
                                    onActionClick = {
                                        openFilteredCatalog(
                                            CatalogFilter(
                                                sourceMode = CatalogSourceMode.ANILIBERTY,
                                                sort = CatalogSort.FRESH,
                                            ),
                                        )
                                    },
                                    items = state.latestReleases,
                                    keyPrefix = "latest",
                                    onAnimeClick = onAnimeClick,
                                    onAnimeLongClick = { quickActionAnime = it },
                                )
                            }
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(12.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PosterQuickActionSheet(
    anime: Anime,
    onDismiss: () -> Unit,
    onAddToPlanned: () -> Unit,
    onSetWatching: () -> Unit,
    onShareDeepLink: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = anime.titleRu,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            ListItem(
                headlineContent = { Text("В планы") },
                leadingContent = { Icon(Icons.Rounded.BookmarkAdd, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onAddToPlanned),
            )
            ListItem(
                headlineContent = { Text("Смотрю") },
                leadingContent = { Icon(Icons.Rounded.PlayArrow, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onSetWatching),
            )
            ListItem(
                headlineContent = { Text("Поделиться ссылкой") },
                supportingContent = { Text("aninya://anime/${anime.id}") },
                leadingContent = { Icon(Icons.Rounded.Share, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onShareDeepLink),
            )
        }
    }
}

private fun shareAnimeDeepLink(context: Context, anime: Anime) {
    val deepLink = "aninya://anime/${anime.id}"
    val text = "${anime.titleRu}\n$deepLink"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Поделиться аниме"))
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
                    text = "ОНГОИНГ",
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
                            add("$ep$total сер.")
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
                    text = "Смотреть",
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
    onAnimeLongClick: (Anime) -> Unit,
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
                    onLongClick = { onAnimeLongClick(anime) },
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
                    text = "${item.progress.episodeNumber} серия",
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AnimePosterCard(
    anime: Anime,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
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
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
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
