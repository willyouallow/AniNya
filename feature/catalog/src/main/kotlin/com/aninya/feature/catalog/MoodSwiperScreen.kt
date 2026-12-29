package com.aninya.feature.catalog

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.designsystem.component.RatingPill
import com.aninya.core.model.Anime
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.CatalogSort
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt

enum class MoodPreset(
    private val titleRes: Int,
    val emoji: String,
    val filter: CatalogFilter,
    val maxEpisodesHint: Int? = null,
) {
    MASTERPIECES(
        titleRes = TextRes.string.aninya_top_rated_8_5,
        emoji = "👑",
        filter = CatalogFilter(sort = CatalogSort.RATING, minScore = 8),
    ),
    ONE_EVENING(
        titleRes = TextRes.string.aninya_one_evening,
        emoji = "🌙",
        filter = CatalogFilter(sort = CatalogSort.RATING, minScore = 7, kind = AnimeKind.TV),
        maxEpisodesHint = 13,
    ),
    COZY(
        titleRes = TextRes.string.aninya_cozy_bedtime,
        emoji = "☕",
        filter = CatalogFilter(sort = CatalogSort.RATING, genreIds = setOf("36"), minScore = 7),
    ),
    THRILLER(
        titleRes = TextRes.string.aninya_dark_thriller,
        emoji = "🕵️",
        filter = CatalogFilter(sort = CatalogSort.RATING, genreIds = setOf("41", "40"), minScore = 7),
    ),
    COMEDY(
        titleRes = TextRes.string.aninya_comedy,
        emoji = "😂",
        filter = CatalogFilter(sort = CatalogSort.POPULARITY, genreIds = setOf("4"), minScore = 7),
    ),
    ROMANCE(
        titleRes = TextRes.string.aninya_romance,
        emoji = "💗",
        filter = CatalogFilter(sort = CatalogSort.RATING, genreIds = setOf("22"), minScore = 7),
    ),
    ACTION(
        titleRes = TextRes.string.aninya_action_and_shonen,
        emoji = "🔥",
        filter = CatalogFilter(sort = CatalogSort.POPULARITY, genreIds = setOf("1", "27"), minScore = 7),
    ),
    MOVIES(
        titleRes = TextRes.string.aninya_feature_films,
        emoji = "🎬",
        filter = CatalogFilter(sort = CatalogSort.RATING, kind = AnimeKind.MOVIE, minScore = 7),
    );

    val title: String get() = appText(titleRes)
}

data class MoodSwiperUiState(
    val selectedMood: MoodPreset = MoodPreset.MASTERPIECES,
    val deck: List<Anime> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val plannedThisSession: Int = 0,
    val canUndo: Boolean = false,
    val lastActionHint: String? = null,
)

private data class SwipeHistoryEntry(
    val anime: Anime,
    val wasPlanned: Boolean,
)

@HiltViewModel
class MoodSwiperViewModel @Inject constructor(
    private val catalogRepository: CatalogRepository,
    private val libraryDao: LibraryDao,
    private val multiTrackerSyncCoordinator: MultiTrackerSyncCoordinator,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MoodSwiperUiState())
    val uiState: StateFlow<MoodSwiperUiState> = _uiState.asStateFlow()

    private val seenIds = HashSet<String>()
    private val undoStack = ArrayDeque<SwipeHistoryEntry>()
    private var currentPage = 1
    private var loadJob: kotlinx.coroutines.Job? = null

    init {
        selectMood(MoodPreset.MASTERPIECES)
    }

    fun selectMood(mood: MoodPreset) {
        loadJob?.cancel()
        currentPage = (1..3).random()
        seenIds.clear()
        undoStack.clear()
        _uiState.update {
            it.copy(
                selectedMood = mood,
                deck = emptyList(),
                isLoading = true,
                error = null,
                canUndo = false,
                lastActionHint = null,
            )
        }
        loadNextBatch(mood)
    }

    fun swipeRightPlan(anime: Anime) {
        popTopAndRefill(anime, wasPlanned = true)
        _uiState.update {
            it.copy(
                plannedThisSession = it.plannedThisSession + 1,
                lastActionHint = appText(TextRes.string.aninya_added_to_plan_to_watch, anime.titleRu),
            )
        }
        viewModelScope.launch {
            multiTrackerSyncCoordinator.updateLibrary(
                anime = anime,
                status = WatchStatus.PLANNED,
                score = 0,
                watchedEpisodes = 0,
            )
        }
    }

    fun swipeLeftSkip(anime: Anime) {
        popTopAndRefill(anime, wasPlanned = false)
        _uiState.update { it.copy(lastActionHint = "Пропущено: ${anime.titleRu}") }
    }

    fun undoLast() {
        val last = undoStack.removeLastOrNull() ?: return
        seenIds.remove(last.anime.id)
        if (last.wasPlanned) {
            viewModelScope.launch {
                multiTrackerSyncCoordinator.updateLibrary(last.anime, status = null)
            }
        }
        _uiState.update { st ->
            st.copy(
                deck = listOf(last.anime) + st.deck.filterNot { it.id == last.anime.id },
                plannedThisSession = if (last.wasPlanned) (st.plannedThisSession - 1).coerceAtLeast(0) else st.plannedThisSession,
                canUndo = undoStack.isNotEmpty(),
                lastActionHint = if (last.wasPlanned) {
                    "Отменено добавление «${last.anime.titleRu}»"
                } else {
                    "Вернули «${last.anime.titleRu}»"
                },
            )
        }
    }

    fun reload() {
        val mood = _uiState.value.selectedMood
        loadJob?.cancel()
        seenIds.clear()
        currentPage = (1..4).random()
        _uiState.update {
            it.copy(
                deck = emptyList(),
                isLoading = true,
                error = null,
                lastActionHint = null,
            )
        }
        loadNextBatch(mood)
    }

    private fun popTopAndRefill(anime: Anime, wasPlanned: Boolean) {
        undoStack.addLast(SwipeHistoryEntry(anime = anime, wasPlanned = wasPlanned))
        if (undoStack.size > 15) undoStack.removeFirst()
        _uiState.update { st ->
            st.copy(
                deck = st.deck.filterNot { it.id == anime.id },
                canUndo = undoStack.isNotEmpty(),
            )
        }
        if (_uiState.value.deck.size <= 4 && !_uiState.value.isLoading && loadJob?.isActive != true) {
            currentPage += 1
            loadNextBatch(_uiState.value.selectedMood)
        }
    }

    private fun loadNextBatch(mood: MoodPreset) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = it.deck.isEmpty(), error = null) }
            val libraryIds = libraryDao.getAll().map { it.animeId }.toHashSet()
            var attempts = 0
            var accumulated = emptyList<Anime>()
            var lastError: String? = null

            // Автоматически пролистываем пустые после фильтрации страницы (до 4 страниц подряд)
            while (attempts < 4 && accumulated.isEmpty()) {
                when (val res = catalogRepository.loadCatalog(mood.filter, page = currentPage, limit = 24)) {
                    is AppResult.Success -> {
                        val raw = res.data
                        val fresh = raw
                            .filter { a ->
                                val epTotal = a.episodesTotal
                                a.id !in seenIds &&
                                    a.id !in libraryIds &&
                                    !a.posterUrl.isNullOrBlank() &&
                                    (mood.maxEpisodesHint == null || (epTotal != null && epTotal in 1..mood.maxEpisodesHint))
                            }
                            .shuffled()
                        if (fresh.isNotEmpty()) {
                            fresh.forEach { seenIds.add(it.id) }
                            accumulated = fresh
                            break
                        }
                        if (raw.isEmpty()) break
                        currentPage += 1
                        attempts += 1
                    }
                    is AppResult.Error -> {
                        lastError = res.error.message
                        break
                    }
                }
            }

            _uiState.update { st ->
                if (st.selectedMood != mood) {
                    st
                } else {
                    val nextDeck = st.deck + accumulated
                    st.copy(
                        deck = nextDeck,
                        isLoading = false,
                        error = when {
                            lastError != null && nextDeck.isEmpty() -> lastError
                            nextDeck.isEmpty() -> "Карточки для этого настроения закончились — попробуй другое или нажми обновить!"
                            else -> null
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun MoodSwiperScreen(
    onBack: () -> Unit,
    onOpenAnime: (String) -> Unit,
    viewModel: MoodSwiperViewModel = hiltViewModel(),
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var isAnimatingCard by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = uiStrings.getString(TextRes.string.aninya_back))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_what_to_watch),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    )
                    Text(
                        text = if (state.plannedThisSession > 0) {
                            uiStrings.getString(TextRes.string.aninya_swipe_right_to_plan_added, state.plannedThisSession)
                        } else {
                            uiStrings.getString(TextRes.string.aninya_swipe_right_to_plan_left_to_skip)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = viewModel::reload) {
                    Icon(Icons.Rounded.Refresh, contentDescription = uiStrings.getString(TextRes.string.aninya_refresh_deck))
                }
            }

            // Mood chips
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(MoodPreset.entries, key = { it.name }) { mood ->
                    FilterChip(
                        selected = state.selectedMood == mood,
                        onClick = { viewModel.selectMood(mood) },
                        label = { Text("${mood.emoji} ${mood.title}") },
                    )
                }
            }

            // Deck area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    state.isLoading -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_finding_titles_for_your_mood),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    state.deck.isEmpty() -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = state.error ?: uiStrings.getString(TextRes.string.aninya_no_cards_left),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = { viewModel.selectMood(state.selectedMood) }) {
                                Text(uiStrings.getString(TextRes.string.aninya_load_more))
                            }
                        }
                    }
                    else -> {
                        val topCard = state.deck.first()
                        val secondCard = state.deck.getOrNull(1)

                        // Подложка следующей карточки
                        if (secondCard != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .scale(0.94f)
                                    .alpha(0.65f),
                            ) {
                                SwiperCardContent(anime = secondCard)
                            }
                        }

                        // Активная свайпаемая карточка
                        val offsetX = remember(topCard.id) { Animatable(0f) }
                        val offsetY = remember(topCard.id) { Animatable(0f) }

                        val swipeRightProgress = (offsetX.value / 260f).coerceIn(0f, 1f)
                        val swipeLeftProgress = (-offsetX.value / 260f).coerceIn(0f, 1f)
                        val swipeUpProgress = (-offsetY.value / 260f).coerceIn(0f, 1f)

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .offset { IntOffset(offsetX.value.roundToInt(), offsetY.value.roundToInt()) }
                                .rotate(offsetX.value / 28f)
                                .pointerInput(topCard.id) {
                                    detectDragGestures(
                                        onDragEnd = {
                                            scope.launch {
                                                when {
                                                    offsetX.value > 220f -> {
                                                        isAnimatingCard = true
                                                        try {
                                                            offsetX.animateTo(1100f, tween(200))
                                                            viewModel.swipeRightPlan(topCard)
                                                        } finally {
                                                            isAnimatingCard = false
                                                        }
                                                    }
                                                    offsetX.value < -220f -> {
                                                        isAnimatingCard = true
                                                        try {
                                                            offsetX.animateTo(-1100f, tween(200))
                                                            viewModel.swipeLeftSkip(topCard)
                                                        } finally {
                                                            isAnimatingCard = false
                                                        }
                                                    }
                                                    offsetY.value < -220f && abs(offsetX.value) < 180f -> {
                                                        offsetY.animateTo(0f, spring())
                                                        offsetX.animateTo(0f, spring())
                                                        onOpenAnime(topCard.id)
                                                    }
                                                    else -> {
                                                        launch { offsetX.animateTo(0f, spring(Spring.DampingRatioMediumBouncy)) }
                                                        launch { offsetY.animateTo(0f, spring(Spring.DampingRatioMediumBouncy)) }
                                                    }
                                                }
                                            }
                                        },
                                        onDragCancel = {
                                            scope.launch {
                                                launch { offsetX.animateTo(0f, spring()) }
                                                launch { offsetY.animateTo(0f, spring()) }
                                            }
                                        },
                                        onDrag = { change, dragAmount ->
                                            if (isAnimatingCard) return@detectDragGestures
                                            change.consume()
                                            scope.launch {
                                                offsetX.snapTo(offsetX.value + dragAmount.x)
                                                offsetY.snapTo(offsetY.value + dragAmount.y)
                                            }
                                        },
                                    )
                                },
                        ) {
                            SwiperCardContent(anime = topCard)

                            if (swipeRightProgress > 0.15f) {
                                SwipeStampOverlay(
                                    label = uiStrings.getString(TextRes.string.aninya_plan),
                                    color = Color(0xFF22C55E),
                                    alpha = swipeRightProgress,
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(24.dp)
                                        .rotate(-14f),
                                )
                            }
                            if (swipeLeftProgress > 0.15f) {
                                SwipeStampOverlay(
                                    label = uiStrings.getString(TextRes.string.aninya_skip_369),
                                    color = Color(0xFFEF4444),
                                    alpha = swipeLeftProgress,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(24.dp)
                                        .rotate(14f),
                                )
                            }
                            if (swipeUpProgress > 0.2f && swipeRightProgress < 0.3f && swipeLeftProgress < 0.3f) {
                                SwipeStampOverlay(
                                    label = uiStrings.getString(TextRes.string.aninya_watch_370),
                                    color = MaterialTheme.colorScheme.primary,
                                    alpha = swipeUpProgress,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 140.dp),
                                )
                            }
                        }
                    }
                }
            }

            state.lastActionHint?.let { hint ->
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(horizontal = 20.dp),
                )
            }

            // Action buttons row
            val top = state.deck.firstOrNull()
            val controlsEnabled = top != null && !isAnimatingCard
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalIconButton(
                    onClick = { viewModel.undoLast() },
                    enabled = state.canUndo && !isAnimatingCard,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = uiStrings.getString(TextRes.string.aninya_undo))
                }
                FilledIconButton(
                    onClick = { top?.let(viewModel::swipeLeftSkip) },
                    enabled = controlsEnabled,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Color(0xFFEF4444).copy(alpha = 0.18f),
                        contentColor = Color(0xFFEF4444),
                    ),
                    modifier = Modifier.size(60.dp),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_skip), modifier = Modifier.size(30.dp))
                }
                FilledIconButton(
                    onClick = { top?.let { onOpenAnime(it.id) } },
                    enabled = controlsEnabled,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier.size(64.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = uiStrings.getString(TextRes.string.aninya_open_and_watch), modifier = Modifier.size(34.dp))
                }
                FilledIconButton(
                    onClick = { top?.let(viewModel::swipeRightPlan) },
                    enabled = controlsEnabled,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Color(0xFF22C55E).copy(alpha = 0.2f),
                        contentColor = Color(0xFF22C55E),
                    ),
                    modifier = Modifier.size(60.dp),
                ) {
                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = uiStrings.getString(TextRes.string.aninya_plan_to_watch), modifier = Modifier.size(28.dp))
                }
            }
        }
    }
}

@Composable
private fun SwiperCardContent(anime: Anime) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Card(
        shape = RoundedCornerShape(28.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = anime.posterUrl,
                contentDescription = anime.titleRu,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.2f),
                            0.45f to Color.Transparent,
                            0.72f to Color.Black.copy(alpha = 0.78f),
                            1f to Color.Black.copy(alpha = 0.96f),
                        ),
                    ),
            )
            anime.score?.let { score ->
                RatingPill(
                    score = String.format(java.util.Locale.US, "%.1f", score),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp),
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = anime.titleRu,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = buildList {
                    anime.year?.let { add(it.toString()) }
                    anime.episodesTotal?.let { add(uiStrings.getString(TextRes.string.aninya_ep, it)) }
                    addAll(anime.genres.take(3))
                }.joinToString(" • ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val synopsis = anime.description?.trim().orEmpty()
                if (synopsis.isNotBlank()) {
                    Text(
                        text = synopsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

@Composable
private fun SwipeStampOverlay(
    label: String,
    color: Color,
    alpha: Float,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .alpha(alpha)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.45f))
            .border(3.dp, color, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = color,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
        )
    }
}
