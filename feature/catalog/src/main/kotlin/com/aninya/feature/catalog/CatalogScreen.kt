package com.aninya.feature.catalog

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.aninya.core.designsystem.component.RatingPill
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.Anime
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.CatalogGenre
import com.aninya.core.model.CatalogSeason
import com.aninya.core.model.CatalogSort
import com.aninya.core.model.CatalogSourceMode
import com.aninya.core.model.WatchStatus
import java.time.LocalDate
import java.time.Year
import java.util.Locale

private val DAY_LABELS get() = mapOf(
    1 to appText(TextRes.string.aninya_monday),
    2 to appText(TextRes.string.aninya_tuesday),
    3 to appText(TextRes.string.aninya_wednesday),
    4 to appText(TextRes.string.aninya_thursday),
    5 to appText(TextRes.string.aninya_friday),
    6 to appText(TextRes.string.aninya_saturday),
    7 to appText(TextRes.string.aninya_sunday),
)

private val DAY_SHORT_LABELS get() = listOf(
    1 to appText(TextRes.string.aninya_mon),
    2 to appText(TextRes.string.aninya_tue),
    3 to appText(TextRes.string.aninya_wed),
    4 to appText(TextRes.string.aninya_thu),
    5 to appText(TextRes.string.aninya_fri),
    6 to appText(TextRes.string.aninya_sat),
    7 to appText(TextRes.string.aninya_sun),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogScreen(
    onAnimeClick: (String) -> Unit,
    onOpenTraceSearch: () -> Unit = {},
    searchFocusRequestId: Int = 0,
    onConsumeSearchFocus: () -> Unit = {},
    openScheduleRequestId: Int = 0,
    onConsumeOpenSchedule: () -> Unit = {},
    presetFilter: CatalogFilter? = null,
    presetFilterRequestId: Int = 0,
    onConsumePresetFilter: () -> Unit = {},
    viewModel: CatalogViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var filterSheetOpen by remember { mutableStateOf(false) }
    var quickActionAnime by remember { mutableStateOf<Anime?>(null) }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    LaunchedEffect(searchFocusRequestId) {
        if (searchFocusRequestId > 0) {
            viewModel.selectTab(CatalogTab.CATALOG)
        }
    }

    LaunchedEffect(openScheduleRequestId) {
        if (openScheduleRequestId > 0) {
            viewModel.selectTab(CatalogTab.SCHEDULE)
            onConsumeOpenSchedule()
        }
    }

    LaunchedEffect(presetFilterRequestId) {
        if (presetFilterRequestId > 0 && presetFilter != null) {
            viewModel.applyFilter(presetFilter)
            onConsumePresetFilter()
        }
    }

    if (filterSheetOpen) {
        CatalogFilterBottomSheet(
            initialFilter = state.filter,
            availableGenres = state.availableGenres,
            onDismiss = { filterSheetOpen = false },
            onApply = { updated ->
                filterSheetOpen = false
                viewModel.applyFilter(updated)
            },
        )
    }

    quickActionAnime?.let { target ->
        CatalogQuickActionSheet(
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
                shareCatalogAnimeDeepLink(context, target)
            },
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            PrimaryTabRow(
                selectedTabIndex = state.selectedTab.ordinal,
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                CatalogTab.entries.forEach { tab ->
                    Tab(
                        selected = state.selectedTab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        text = { Text(tab.title) },
                    )
                }
            }

            when (state.selectedTab) {
                CatalogTab.CATALOG -> CatalogBrowseContent(
                    state = state,
                    searchFocusRequestId = searchFocusRequestId,
                    onConsumeSearchFocus = onConsumeSearchFocus,
                    onQueryChange = viewModel::onQueryChange,
                    onSubmitSearch = viewModel::submitSearch,
                    onSelectHistory = { viewModel.submitSearch(it) },
                    onRemoveHistory = viewModel::removeHistoryItem,
                    onClearHistory = viewModel::clearSearchHistory,
                    onSelectSourceMode = viewModel::selectSourceMode,
                    onOpenFilterSheet = { filterSheetOpen = true },
                    onOpenTraceSearch = onOpenTraceSearch,
                    onToggleOngoing = viewModel::toggleQuickOngoing,
                    onToggleTopRated = viewModel::toggleQuickTopRated,
                    onToggleMovies = viewModel::toggleQuickMovies,
                    onToggleYear = viewModel::toggleQuickYear,
                    onResetFilters = viewModel::resetFilters,
                    onRefresh = viewModel::refresh,
                    onLoadNextPage = viewModel::loadNextPage,
                    onAnimeClick = onAnimeClick,
                    onAnimeLongClick = { quickActionAnime = it },
                )
                CatalogTab.SCHEDULE -> ScheduleContent(
                    scheduleByDay = state.scheduleByDay,
                    selectedDay = state.selectedScheduleDay,
                    isLoading = state.isLoadingSchedule,
                    isRefreshing = state.isRefreshing,
                    scheduleError = state.scheduleError,
                    onSelectDay = viewModel::selectScheduleDay,
                    onRefresh = viewModel::refresh,
                    onRetry = viewModel::retrySchedule,
                    onAnimeClick = onAnimeClick,
                )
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
private fun CatalogQuickActionSheet(
    anime: Anime,
    onDismiss: () -> Unit,
    onAddToPlanned: () -> Unit,
    onSetWatching: () -> Unit,
    onShareDeepLink: () -> Unit,
) {
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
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

private fun shareCatalogAnimeDeepLink(context: Context, anime: Anime) {
    val deepLink = "aninya://anime/${anime.id}"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, "${anime.titleRu}\n$deepLink")
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Поделиться аниме"))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogBrowseContent(
    state: CatalogUiState,
    searchFocusRequestId: Int,
    onConsumeSearchFocus: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onSelectHistory: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onSelectSourceMode: (CatalogSourceMode) -> Unit,
    onOpenFilterSheet: () -> Unit,
    onOpenTraceSearch: () -> Unit,
    onToggleOngoing: () -> Unit,
    onToggleTopRated: () -> Unit,
    onToggleMovies: () -> Unit,
    onToggleYear: (Int) -> Unit,
    onResetFilters: () -> Unit,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
    onAnimeClick: (String) -> Unit,
    onAnimeLongClick: (Anime) -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val focusManager = LocalFocusManager.current
    val searchFocusRequester = remember { FocusRequester() }
    val gridState = rememberLazyGridState()
    val filter = state.filter
    val currentYear = remember { Year.now().value }
    val quickYears = remember(currentYear) { listOf(currentYear, currentYear - 1) }

    LaunchedEffect(searchFocusRequestId) {
        if (searchFocusRequestId > 0) {
            runCatching { searchFocusRequester.requestFocus() }
            onConsumeSearchFocus()
        }
    }

    // При смене фильтров/источника/поиска возвращаем сетку в самое начало
    LaunchedEffect(state.scrollToTopSeq) {
        if (state.scrollToTopSeq > 0) {
            runCatching { gridState.scrollToItem(0) }
        }
    }

    // Бесконечная прокрутка: подгружаем следующую страницу только при отсутствии активной ошибки пагинации
    val shouldLoadMore by remember {
        derivedStateOf {
            val info = gridState.layoutInfo
            val total = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 6
        }
    }
    LaunchedEffect(shouldLoadMore, state.canLoadMore, state.isLoadingMore, state.catalogError) {
        if (shouldLoadMore && state.canLoadMore && !state.isLoadingMore && !state.isLoading && state.catalogError == null) {
            onLoadNextPage()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Строка поиска + кнопка «Фильтры» со счётчиком активных фильтров
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = filter.query,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        if (filter.sourceMode == CatalogSourceMode.SHIKIMORI) {
                            uiStrings.getString(TextRes.string.aninya_search_all_shikimori_titles)
                        } else {
                            uiStrings.getString(TextRes.string.aninya_search_the_aniliberty_catalog)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (filter.query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_clear))
                        }
                    } else {
                        IconButton(onClick = onOpenTraceSearch) {
                            Icon(
                                Icons.Rounded.ImageSearch,
                                contentDescription = uiStrings.getString(TextRes.string.aninya_search_by_screenshot),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focusManager.clearFocus()
                        onSubmitSearch()
                    },
                ),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(searchFocusRequester),
            )

            BadgedBox(
                badge = {
                    if (filter.activeFiltersCount > 0) {
                        Badge { Text(filter.activeFiltersCount.toString()) }
                    }
                },
            ) {
                FilledTonalIconButton(
                    onClick = onOpenFilterSheet,
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = uiStrings.getString(TextRes.string.aninya_filters))
                }
            }
        }

        // Быстрая панель: источник (Вся база / AniLiberty) + быстрые фильтры
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(CatalogSourceMode.entries, key = { it.name }) { mode ->
                FilterChip(
                    selected = filter.sourceMode == mode,
                    onClick = { onSelectSourceMode(mode) },
                    label = { Text(mode.label) },
                )
            }
            item(key = "ongoing_chip") {
                FilterChip(
                    selected = filter.status == AnimeStatus.ONGOING,
                    onClick = onToggleOngoing,
                    label = { Text(uiStrings.getString(TextRes.string.aninya_airing_now)) },
                )
            }
            item(key = "top_chip") {
                FilterChip(
                    selected = filter.minScore == 8 && filter.sort == CatalogSort.RATING,
                    onClick = onToggleTopRated,
                    label = { Text(uiStrings.getString(TextRes.string.aninya_rated_8)) },
                )
            }
            item(key = "movies_chip") {
                FilterChip(
                    selected = filter.kind == AnimeKind.MOVIE,
                    onClick = onToggleMovies,
                    label = { Text(uiStrings.getString(TextRes.string.aninya_movies)) },
                )
            }
            items(quickYears, key = { "qyear_$it" }) { year ->
                FilterChip(
                    selected = filter.year == year,
                    onClick = { onToggleYear(year) },
                    label = { Text(year.toString()) },
                )
            }
            if (filter.activeFiltersCount > 0) {
                item(key = "reset_chip") {
                    TextButton(onClick = onResetFilters) {
                        Text(uiStrings.getString(TextRes.string.aninya_reset))
                    }
                }
            }
        }

        // История поиска (когда строка поиска пуста)
        if (filter.query.isBlank() && state.searchHistory.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(state.searchHistory, key = { "hist_$it" }) { historyQuery ->
                    InputChip(
                        selected = false,
                        onClick = { onSelectHistory(historyQuery) },
                        leadingIcon = {
                            Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(15.dp))
                        },
                        trailingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { onRemoveHistory(historyQuery) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Удалить",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        },
                        label = { Text(historyQuery, maxLines = 1) },
                    )
                }
                item(key = "clear_hist") {
                    TextButton(onClick = onClearHistory) {
                        Text(uiStrings.getString(TextRes.string.aninya_clear), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                state.isLoading && state.items.isEmpty() -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
                state.catalogError != null && state.items.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(state.catalogError, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(onClick = onRefresh, shape = RoundedCornerShape(999.dp)) {
                                Text(uiStrings.getString(TextRes.string.aninya_retry))
                            }
                        }
                    }
                }
                state.items.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(uiStrings.getString(TextRes.string.aninya_no_results), style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (filter.sourceMode == CatalogSourceMode.ANILIBERTY) {
                                    uiStrings.getString(TextRes.string.aninya_select_all_titles_shikimori_or_reset_the)
                                } else {
                                    uiStrings.getString(TextRes.string.aninya_try_a_different_search_or_reset_the)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (filter.activeFiltersCount > 0) {
                                OutlinedButton(onClick = onResetFilters, shape = RoundedCornerShape(999.dp)) {
                                    Text(uiStrings.getString(TextRes.string.aninya_reset_filters))
                                }
                            }
                        }
                    }
                }
                else -> {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(
                            minSize = if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 720) 156.dp else 112.dp,
                        ),
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(
                            items = state.items,
                            key = { it.id },
                            contentType = { "catalog_grid_card" },
                        ) { anime ->
                            CatalogGridCard(
                                anime = anime,
                                onClick = { onAnimeClick(anime.id) },
                                onLongClick = { onAnimeLongClick(anime) },
                            )
                        }

                        if (state.isLoadingMore) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "loading_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(28.dp),
                                        strokeWidth = 3.dp,
                                    )
                                }
                            }
                        } else if (state.catalogError != null && state.canLoadMore) {
                            item(span = { GridItemSpan(maxLineSpan) }, key = "load_more_error") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 14.dp, horizontal = 12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = state.catalogError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    OutlinedButton(onClick = onLoadNextPage, shape = RoundedCornerShape(999.dp)) {
                                        Text(uiStrings.getString(TextRes.string.aninya_load_more))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CatalogFilterBottomSheet(
    initialFilter: CatalogFilter,
    availableGenres: List<CatalogGenre>,
    onDismiss: () -> Unit,
    onApply: (CatalogFilter) -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    var draft by remember(initialFilter) { mutableStateOf(initialFilter) }
    val filterYears = remember { (Year.now().value downTo 1980).toList() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_filter_and_sort),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
                TextButton(onClick = { draft = draft.resetFilters() }) {
                    Text(uiStrings.getString(TextRes.string.aninya_reset))
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                FilterSectionTitle(uiStrings.getString(TextRes.string.aninya_sort_by))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CatalogSort.entries.forEach { sort ->
                        FilterChip(
                            selected = draft.sort == sort,
                            onClick = { draft = draft.copy(sort = sort) },
                            label = { Text(sort.label) },
                        )
                    }
                }

                FilterSectionTitle(uiStrings.getString(TextRes.string.aninya_status))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        null to uiStrings.getString(TextRes.string.aninya_any),
                        AnimeStatus.ONGOING to uiStrings.getString(TextRes.string.aninya_airing),
                        AnimeStatus.RELEASED to uiStrings.getString(TextRes.string.aninya_released),
                        AnimeStatus.ANONS to uiStrings.getString(TextRes.string.aninya_announced),
                    ).forEach { (status, label) ->
                        FilterChip(
                            selected = draft.status == status,
                            onClick = { draft = draft.copy(status = status) },
                            label = { Text(label) },
                        )
                    }
                }

                FilterSectionTitle(uiStrings.getString(TextRes.string.aninya_type))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        null to uiStrings.getString(TextRes.string.aninya_any),
                        AnimeKind.TV to uiStrings.getString(TextRes.string.aninya_tv_series),
                        AnimeKind.MOVIE to uiStrings.getString(TextRes.string.aninya_movie),
                        AnimeKind.OVA to "OVA",
                        AnimeKind.ONA to "ONA",
                        AnimeKind.SPECIAL to uiStrings.getString(TextRes.string.aninya_special),
                    ).forEach { (kind, label) ->
                        FilterChip(
                            selected = draft.kind == kind,
                            onClick = { draft = draft.copy(kind = kind) },
                            label = { Text(label) },
                        )
                    }
                }

                FilterSectionTitle(uiStrings.getString(TextRes.string.aninya_minimum_rating))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to uiStrings.getString(TextRes.string.aninya_any), 7 to "7+", 8 to "8+", 9 to "9+").forEach { (score, label) ->
                        FilterChip(
                            selected = draft.minScore == score,
                            onClick = { draft = draft.copy(minScore = score) },
                            label = { Text(label) },
                        )
                    }
                }

                FilterSectionTitle(uiStrings.getString(TextRes.string.aninya_season))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = draft.season == null,
                        onClick = { draft = draft.copy(season = null) },
                        label = { Text(uiStrings.getString(TextRes.string.aninya_any)) },
                    )
                    CatalogSeason.entries.forEach { season ->
                        FilterChip(
                            selected = draft.season == season,
                            onClick = { draft = draft.copy(season = if (draft.season == season) null else season) },
                            label = { Text(season.label) },
                        )
                    }
                }

                FilterSectionTitle(uiStrings.getString(TextRes.string.aninya_release_year))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = draft.year == null,
                            onClick = { draft = draft.copy(year = null) },
                            label = { Text(uiStrings.getString(TextRes.string.aninya_any)) },
                        )
                    }
                    items(filterYears, key = { "fyear_$it" }) { year ->
                        FilterChip(
                            selected = draft.year == year,
                            onClick = { draft = draft.copy(year = if (draft.year == year) null else year) },
                            label = { Text(year.toString()) },
                        )
                    }
                }

                if (availableGenres.isNotEmpty()) {
                    FilterSectionTitle(uiStrings.getString(TextRes.string.aninya_genres, draft.genreIds.size))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        availableGenres.forEach { genre ->
                            val selected = genre.id in draft.genreIds
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val updated = if (selected) draft.genreIds - genre.id else draft.genreIds + genre.id
                                    draft = draft.copy(genreIds = updated)
                                },
                                label = { Text(genre.nameRu) },
                            )
                        }
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(uiStrings.getString(TextRes.string.aninya_cancel))
                }
                Button(
                    onClick = { onApply(draft) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1.5f),
                ) {
                    Text(
                        if (draft.activeFiltersCount > 0) uiStrings.getString(TextRes.string.aninya_apply, draft.activeFiltersCount)
                        else uiStrings.getString(TextRes.string.aninya_apply_342),
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.primary,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleContent(
    scheduleByDay: Map<Int, List<Anime>>,
    selectedDay: Int,
    isLoading: Boolean,
    isRefreshing: Boolean,
    scheduleError: String?,
    onSelectDay: (Int) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onAnimeClick: (String) -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val today = remember { LocalDate.now().dayOfWeek.value }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "day_today") {
                FilterChip(
                    selected = selectedDay == today,
                    onClick = { onSelectDay(today) },
                    label = { Text(uiStrings.getString(TextRes.string.aninya_today, DAY_SHORT_LABELS.firstOrNull { it.first == today }?.second.orEmpty())) },
                )
            }
            items(DAY_SHORT_LABELS, key = { "chip_${it.first}" }) { (dayNum, shortLabel) ->
                if (dayNum != today) {
                    FilterChip(
                        selected = selectedDay == dayNum,
                        onClick = { onSelectDay(dayNum) },
                        label = { Text(shortLabel) },
                    )
                }
            }
            item(key = "day_all") {
                FilterChip(
                    selected = selectedDay == 0,
                    onClick = { onSelectDay(0) },
                    label = { Text(uiStrings.getString(TextRes.string.aninya_full_week)) },
                )
            }
        }

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (isLoading && scheduleByDay.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
                return@PullToRefreshBox
            }

            if (scheduleError != null && scheduleByDay.isEmpty()) {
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
                            text = scheduleError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onRetry, shape = RoundedCornerShape(999.dp)) {
                            Text("Повторить")
                        }
                    }
                }
                return@PullToRefreshBox
            }

            val daysToShow = if (selectedDay == 0) (1..7).toList() else listOf(selectedDay)
            val hasAny = daysToShow.any { scheduleByDay[it].orEmpty().isNotEmpty() }

            if (!hasAny) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_no_new_episodes_scheduled_for_this_day),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@PullToRefreshBox
            }

            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                daysToShow.forEach { day ->
                    val releases = scheduleByDay[day].orEmpty()
                    if (releases.isNotEmpty()) {
                        item(key = "day_$day") {
                            val title = buildString {
                                append(DAY_LABELS[day] ?: uiStrings.getString(TextRes.string.aninya_day, day))
                                if (day == today) append(uiStrings.getString(TextRes.string.aninya_today_347))
                                append(" (${releases.size})")
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        items(releases, key = { "sched_${day}_${it.id}" }) { anime ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainer)
                                    .clickable { onAnimeClick(anime.id) }
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AsyncImage(
                                    model = anime.posterUrl,
                                    contentDescription = anime.titleRu,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 56.dp, height = 78.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = anime.titleRu,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val sub = buildList {
                                        anime.episodesAired?.let { add(uiStrings.getString(TextRes.string.aninya_episodes, it)) }
                                        anime.genres.take(2).takeIf { it.isNotEmpty() }?.let { add(it.joinToString(", ")) }
                                    }.joinToString(" • ")
                                    if (sub.isNotBlank()) {
                                        Text(
                                            text = sub,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                anime.score?.let { score ->
                                    RatingPill(score = String.format(Locale.US, "%.1f", score))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CatalogGridCard(
    anime: Anime,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val posterRequest = remember(anime.posterUrl) {
        ImageRequest.Builder(context)
            .data(anime.posterUrl)
            .size(300, 420)
            .build()
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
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
                model = posterRequest,
                contentDescription = anime.titleRu,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (anime.status == AnimeStatus.ONGOING) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = AniNyaTokens.SuccessGreen.copy(alpha = 0.9f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                ) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_airing_574),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color.Black,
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
        }
        Text(
            text = anime.titleRu,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = buildList {
            if (anime.kind != AnimeKind.UNKNOWN) {
                add(
                    when (anime.kind) {
                        AnimeKind.TV -> "TV"
                        AnimeKind.MOVIE -> uiStrings.getString(TextRes.string.aninya_movie)
                        AnimeKind.OVA -> "OVA"
                        AnimeKind.ONA -> "ONA"
                        AnimeKind.SPECIAL -> uiStrings.getString(TextRes.string.aninya_special)
                        AnimeKind.UNKNOWN -> ""
                    },
                )
            }
            anime.year?.let { add(it.toString()) }
        }.filter { it.isNotBlank() }.joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
