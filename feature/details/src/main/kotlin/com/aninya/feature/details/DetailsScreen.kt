package com.aninya.feature.details

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.episodeLabel
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.toBitmap
import com.aninya.core.designsystem.component.AniNyaWatchPillButton
import com.aninya.core.designsystem.component.RatingPill
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.designsystem.theme.DynamicPosterTheme
import com.aninya.core.model.Anime
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.Episode
import com.aninya.core.model.EpisodeProgress
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.EpisodeMetadataEnricher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import com.aninya.core.model.DownloadStatus
import com.aninya.provider.api.ProviderSearchHit

private val WATCH_STATUS_LABELS get() = mapOf(
    WatchStatus.WATCHING to appText(TextRes.string.aninya_watching),
    WatchStatus.PLANNED to appText(TextRes.string.aninya_plan_to_watch_391),
    WatchStatus.COMPLETED to appText(TextRes.string.aninya_completed),
    WatchStatus.ON_HOLD to appText(TextRes.string.aninya_on_hold),
    WatchStatus.DROPPED to appText(TextRes.string.aninya_dropped),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailsScreen(
    animeId: String,
    onBack: () -> Unit,
    onWatchEpisode: (animeId: String, episodeNumber: Int, providerId: String, voiceover: String) -> Unit,
    onOpenAnime: (String) -> Unit = {},
    onOpenExtensions: (() -> Unit)? = null,
    viewModel: DetailsViewModel = hiltViewModel(),
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    LaunchedEffect(animeId) {
        viewModel.load(animeId)
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()

    DynamicPosterTheme(
        seedColorArgb = state.seedColorArgb,
        enabled = state.dynamicPosterThemeEnabled,
        oledDarkMode = state.oledDarkMode,
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            when {
                state.isLoading && state.anime == null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
                state.error != null && state.anime == null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(state.error ?: uiStrings.getString(TextRes.string.aninya_loading_failed), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(onClick = { viewModel.load(animeId) }, shape = RoundedCornerShape(999.dp)) {
                                Text(uiStrings.getString(TextRes.string.aninya_retry))
                            }
                        }
                    }
                }
                state.anime != null -> {
                    val anime = state.anime!!
                    DetailsContent(
                        anime = anime,
                        state = state,
                        onBack = onBack,
                        onWatchEpisode = { epNum ->
                            onWatchEpisode(anime.id, epNum, state.selectedProviderId, state.selectedVoiceover)
                        },
                        onOpenAnime = onOpenAnime,
                        onOpenExtensions = onOpenExtensions,
                        onDownloadEpisode = viewModel::downloadEpisode,
                        onDownloadAll = viewModel::downloadAllRemainingEpisodes,
                        onMarkWatchedUpTo = viewModel::markWatchedUpTo,
                        onToggleAntiSpoiler = { viewModel.toggleAntiSpoilerMode(!state.antiSpoilerMode) },
                        onToggleCollection = viewModel::toggleCollection,
                        onCreateCollection = viewModel::createCollectionAndAdd,
                        onClearActionMessage = viewModel::clearActionMessage,
                        onSelectTab = viewModel::selectTab,
                        onSelectProvider = viewModel::selectProvider,
                        onSelectVoiceover = viewModel::selectVoiceover,
                        onSelectUnifiedVoiceover = viewModel::selectUnifiedVoiceover,
                        onPinFavoriteStudio = viewModel::pinFavoriteStudio,
                        onSearchManualBind = viewModel::searchManualBind,
                        onBindManualMatch = viewModel::bindManualMatch,
                        onSetWatchStatus = viewModel::setWatchStatus,
                        onUpdateRatingAndEpisodes = viewModel::updateRatingAndEpisodes,
                        onPosterColorExtracted = viewModel::onPosterColorExtracted,
                        onLoadMoreComments = { viewModel.loadComments(reset = false) },
                        onRetryComments = { viewModel.loadComments(reset = true) },
                        onPostComment = viewModel::postComment,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsContent(
    anime: Anime,
    state: DetailsUiState,
    onBack: () -> Unit,
    onWatchEpisode: (Int) -> Unit,
    onOpenAnime: (String) -> Unit,
    onOpenExtensions: (() -> Unit)?,
    onDownloadEpisode: (Int) -> Unit,
    onDownloadAll: () -> Unit,
    onMarkWatchedUpTo: (Int) -> Unit,
    onToggleAntiSpoiler: () -> Unit,
    onToggleCollection: (Long) -> Unit,
    onCreateCollection: (String, String) -> Unit,
    onClearActionMessage: () -> Unit,
    onSelectTab: (DetailsTab) -> Unit,
    onSelectProvider: (String) -> Unit,
    onSelectVoiceover: (String) -> Unit,
    onSelectUnifiedVoiceover: (UnifiedVoiceoverChoice) -> Unit,
    onPinFavoriteStudio: (String) -> Unit,
    onSearchManualBind: (String) -> Unit,
    onBindManualMatch: (ProviderSearchHit) -> Unit,
    onSetWatchStatus: (WatchStatus?) -> Unit,
    onUpdateRatingAndEpisodes: (WatchStatus, Int, Int) -> Unit,
    onPosterColorExtracted: (Int) -> Unit,
    onLoadMoreComments: () -> Unit,
    onRetryComments: () -> Unit,
    onPostComment: (String) -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var paletteExtracted by remember(anime.id) { mutableStateOf(false) }
    var manualBindDialogOpen by remember { mutableStateOf(false) }
    var ratingDialogOpen by remember(anime.id) { mutableStateOf(false) }
    var confirmRemoval by remember(anime.id) { mutableStateOf(false) }
    var collectionsDialogOpen by remember { mutableStateOf(false) }
    var episodesGridMode by rememberSaveable { mutableStateOf(false) }
    var episodesDescending by rememberSaveable { mutableStateOf(false) }
    var askedNotificationPermission by rememberSaveable { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    fun ensureNotificationPermissionHint() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !askedNotificationPermission) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                askedNotificationPermission = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val bannerUrl = anime.bannerUrl ?: anime.posterUrl
    val bannerRequest = remember(bannerUrl) {
        ImageRequest.Builder(context)
            .data(bannerUrl)
            .size(720, 420)
            .build()
    }
    val posterRequest = remember(anime.posterUrl) {
        ImageRequest.Builder(context)
            .data(anime.posterUrl)
            .size(360, 510)
            .build()
    }

    if (collectionsDialogOpen) {
        AnimeCollectionsDialog(
            collections = state.collections,
            selectedIds = state.animeCollectionIds,
            onToggleCollection = onToggleCollection,
            onCreateCollection = onCreateCollection,
            onDismiss = { collectionsDialogOpen = false },
        )
    }

    if (manualBindDialogOpen) {
        ManualBindDialog(
            initialQuery = anime.titleRu,
            state = state,
            onSearch = onSearchManualBind,
            onSelectHit = { hit ->
                manualBindDialogOpen = false
                onBindManualMatch(hit)
            },
            onDismiss = { manualBindDialogOpen = false },
        )
    }

    if (confirmRemoval) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRemoval = false },
            title = { Text(uiStrings.getString(TextRes.string.confirm_remove_title, anime.titleRu)) },
            text = { Text(uiStrings.getString(TextRes.string.confirm_remove_body)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmRemoval = false
                    onSetWatchStatus(null)
                }) { Text(uiStrings.getString(TextRes.string.aninya_remove)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmRemoval = false }) {
                    Text(uiStrings.getString(TextRes.string.aninya_cancel))
                }
            },
        )
    }

    if (ratingDialogOpen) {
        val watchedFromPlayer = state.progressByEpisode.values.count { it.isWatched && it.episodeNumber > 0 }
        RatingAndProgressDialog(
            anime = anime,
            initialEntry = state.libraryEntry,
            defaultWatchedCount = watchedFromPlayer,
            onSave = { st, score, eps ->
                ratingDialogOpen = false
                onUpdateRatingAndEpisodes(st, score, eps)
            },
            onRemove = {
                ratingDialogOpen = false
                confirmRemoval = true
            },
            onDismiss = { ratingDialogOpen = false },
        )
    }

    val widthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val episodeColumns = ((widthDp - 32) / 64).coerceIn(3, 12)
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item(key = "header", contentType = "details_header") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(276.dp),
            ) {
                // Без live RenderEffect .blur() — чистый затемнённый градиент экономит GPU при скролле
                AsyncImage(
                    model = bannerRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color(0x8809090D),
                                0.55f to MaterialTheme.colorScheme.background.copy(alpha = 0.84f),
                                1.0f to MaterialTheme.colorScheme.background,
                            ),
                        ),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = uiStrings.getString(TextRes.string.aninya_back),
                            tint = Color.White,
                        )
                    }
                    IconButton(onClick = { shareAnime(context, anime) }) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = uiStrings.getString(TextRes.string.aninya_share),
                            tint = Color.White,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    AsyncImage(
                        model = posterRequest,
                        contentDescription = anime.titleRu,
                        contentScale = ContentScale.Crop,
                        onSuccess = { success ->
                            if (!paletteExtracted && state.dynamicPosterThemeEnabled) {
                                paletteExtracted = true
                                val img = success.result.image
                                scope.launch(Dispatchers.Default) {
                                    val extracted = runCatching {
                                        val bmp = img.toBitmap()
                                        val sw = if (bmp.config == Bitmap.Config.HARDWARE) {
                                            bmp.copy(Bitmap.Config.ARGB_8888, false)
                                        } else {
                                            bmp
                                        }
                                        val tiny = Bitmap.createScaledBitmap(sw, 64, 64, false)
                                        val palette = Palette.from(tiny).maximumColorCount(8).generate()
                                        if (tiny !== sw) tiny.recycle()
                                        if (sw !== bmp) sw.recycle()
                                        palette.vibrantSwatch?.rgb
                                            ?: palette.dominantSwatch?.rgb
                                            ?: palette.mutedSwatch?.rgb
                                    }.getOrNull()
                                    if (extracted != null) {
                                        withContext(Dispatchers.Main) {
                                            onPosterColorExtracted(extracted)
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier
                            .width(114.dp)
                            .aspectRatio(0.7f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = anime.titleRu,
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        anime.score?.let { score ->
                            RatingPill(score = String.format(Locale.US, "%.1f", score))
                        }
                        val statusText = when (anime.status) {
                            AnimeStatus.ONGOING -> uiStrings.getString(TextRes.string.aninya_airing)
                            AnimeStatus.RELEASED -> uiStrings.getString(TextRes.string.aninya_released_426)
                            AnimeStatus.ANONS -> uiStrings.getString(TextRes.string.aninya_announced)
                            AnimeStatus.UNKNOWN -> ""
                        }
                        val epSummary = buildString {
                            val aired = state.episodes.size.takeIf { it > 0 } ?: anime.episodesAired
                            if (aired != null) {
                                append(aired)
                                if (anime.episodesTotal != null) append("/${anime.episodesTotal}")
                            }
                        }
                        val line = listOfNotNull(
                            statusText.takeIf { it.isNotBlank() },
                            epSummary.takeIf { it.isNotBlank() },
                            anime.year?.toString(),
                        ).joinToString(" • ")
                        if (line.isNotBlank()) {
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        item(key = "cta_and_voiceovers", contentType = "details_cta") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.episodes.isNotEmpty()) {
                    val nextEp = state.nextEpisodeToWatch
                    AniNyaWatchPillButton(
                        text = uiStrings.getString(TextRes.string.aninya_watch_episode, nextEp.episodeLabel(), state.selectedVoiceover),
                        onClick = { onWatchEpisode(nextEp) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // Единая аккуратная панель: Список / Оценка + Папки-коллекции
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LibraryRatingQuickBar(
                        anime = anime,
                        entry = state.libraryEntry,
                        nextEpisodeCountdown = remember(state.richExtras.nextEpisodeAtIso) {
                            formatNextEpisodeCountdown(state.richExtras.nextEpisodeAtIso)
                        },
                        onOpenRatingDialog = { ratingDialogOpen = true },
                        modifier = Modifier.weight(1f),
                    )
                    val colCount = state.animeCollectionIds.size
                    OutlinedButton(
                        onClick = { collectionsDialogOpen = true },
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                    ) {
                        Text(
                            text = if (colCount > 0) "📁 $colCount" else "📁",
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }

                state.actionMessage?.let { msg ->
                    Card(
                        onClick = onClearActionMessage,
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }

                // Единая панель озвучек со всех подключённых источников
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_dub),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.isScanningVoiceovers) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_finding_studios),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val isPinnedFavorite = state.favoriteStudio?.equals(state.selectedVoiceover, ignoreCase = true) == true
                        if (state.episodes.isNotEmpty() && !isPinnedFavorite) {
                            OutlinedButton(
                                onClick = { onPinFavoriteStudio(state.selectedVoiceover) },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            ) {
                                Text(uiStrings.getString(TextRes.string.aninya_favorite), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (state.isExternalProviderSelected) {
                            OutlinedButton(
                                onClick = {
                                    manualBindDialogOpen = true
                                    onSearchManualBind(anime.titleRu)
                                },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            ) {
                                Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(uiStrings.getString(TextRes.string.aninya_link), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (state.unifiedVoiceovers.isNotEmpty()) {
                        state.unifiedVoiceovers.forEach { choice ->
                            val selected = choice.providerId == state.selectedProviderId &&
                                choice.studioName.equals(state.selectedVoiceover, ignoreCase = true)
                            val isFav = state.favoriteStudio?.equals(choice.studioName, ignoreCase = true) == true
                            val labelText = buildString {
                                if (isFav) append("⭐ ")
                                append(choice.studioName)
                                if (!choice.isBuiltIn && !choice.studioName.equals(choice.providerName, ignoreCase = true)) {
                                    append(" · ${choice.providerName}")
                                }
                            }
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectUnifiedVoiceover(choice) },
                                label = { Text(labelText, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    } else if (state.voiceovers.isNotEmpty()) {
                        state.voiceovers.forEach { vo ->
                            FilterChip(
                                selected = state.selectedVoiceover == vo.studioName,
                                onClick = { onSelectVoiceover(vo.studioName) },
                                label = { Text(vo.studioName) },
                            )
                        }
                    }

                    // 1-кликовый переход к подключению дополнительных расширений с озвучками (только full flavor)
                    if (onOpenExtensions != null) {
                        FilterChip(
                            selected = false,
                            onClick = onOpenExtensions,
                            label = {
                                Text(
                                    if (state.hasExternalExtensions) uiStrings.getString(TextRes.string.aninya_sources) else uiStrings.getString(TextRes.string.aninya_more_dubs),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            },
                        )
                    }
                }

                // Если подключены внешние расширения, которые ещё не сматчились автоматически — позволяем выбрать источник напрямую для ручной привязки
                val unmatchedExternal = state.availableProviders.filter { p ->
                    !p.isBuiltIn && state.unifiedVoiceovers.none { it.providerId == p.id }
                }
                if (unmatchedExternal.isNotEmpty() && !state.isScanningVoiceovers) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        unmatchedExternal.forEach { provider ->
                            FilterChip(
                                selected = state.selectedProviderId == provider.id,
                                onClick = { onSelectProvider(provider.id) },
                                label = { Text(uiStrings.getString(TextRes.string.aninya_find, provider.displayName), style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }

                if (state.isExternalProviderSelected && state.matchedRemoteTitle != null) {
                    Text(
                        text = (if (state.isManualMapping) uiStrings.getString(TextRes.string.aninya_manually_linked_to) else uiStrings.getString(TextRes.string.aninya_found_at)) + state.matchedRemoteTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                if (state.isSwitchingSource) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_loading_episodes_for_this_dub),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                state.sourceError?.let { srcErr ->
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = srcErr,
                                style = MaterialTheme.typography.bodySmall,
                                color = AniNyaTokens.OpeningAmber,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (state.isExternalProviderSelected) {
                                    Button(
                                        onClick = {
                                            manualBindDialogOpen = true
                                            onSearchManualBind(anime.titleRu)
                                        },
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_find_manually))
                                    }
                                } else if (onOpenExtensions != null) {
                                    Button(
                                        onClick = onOpenExtensions,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_connect_dubs))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "tabs") {
            PrimaryTabRow(
                selectedTabIndex = state.selectedTab.ordinal,
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                DetailsTab.entries.forEach { tab ->
                    Tab(
                        selected = state.selectedTab == tab,
                        onClick = { onSelectTab(tab) },
                        text = { Text(tab.title) },
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        when (state.selectedTab) {
            DetailsTab.EPISODES -> {
                if (state.episodes.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = if (state.isExternalProviderSelected) {
                                    uiStrings.getString(TextRes.string.aninya_this_source_page_has_no_episodes_the)
                                } else {
                                    uiStrings.getString(TextRes.string.aninya_no_episodes_have_been_added_to_this)
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            if (state.isExternalProviderSelected) {
                                Button(
                                    onClick = {
                                        manualBindDialogOpen = true
                                        onSearchManualBind(anime.titleRu)
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text(uiStrings.getString(TextRes.string.aninya_select_a_different_release_from_this_source))
                                }
                            }
                        }
                    }
                } else {
                    val displayedEpisodes = if (episodesDescending) state.episodes.reversed() else state.episodes
                    item(key = "episodes_toolbar") {
                        EpisodesToolbar(
                            totalCount = state.episodes.size,
                            isGridMode = episodesGridMode,
                            isDescending = episodesDescending,
                            antiSpoilerMode = state.antiSpoilerMode,
                            onToggleGridMode = { episodesGridMode = !episodesGridMode },
                            onToggleSort = { episodesDescending = !episodesDescending },
                            onToggleAntiSpoiler = onToggleAntiSpoiler,
                            onDownloadAll = {
                                ensureNotificationPermissionHint()
                                onDownloadAll()
                            },
                        )
                    }
                    if (episodesGridMode) {
                        val gridRows = displayedEpisodes.chunked(episodeColumns)
                        items(
                            items = gridRows,
                            key = { row -> "grid_row_${row.first().number}" },
                            contentType = { "episode_grid_row" },
                        ) { rowEpisodes ->
                            CompactEpisodesGridRow(
                                rowEpisodes = rowEpisodes,
                                columns = episodeColumns,
                                progressByEpisode = state.progressByEpisode,
                                onWatchEpisode = onWatchEpisode,
                            )
                        }
                    } else {
                        val artworkFallback = anime.bannerUrl ?: anime.posterUrl
                        items(displayedEpisodes, key = { it.number }) { ep ->
                            EpisodeRowCard(
                                episode = ep,
                                secondaryPreviewUrl = EpisodeMetadataEnricher.pickScreenshotForEpisode(
                                    episodeNumber = ep.number,
                                    screenshots = state.richExtras.screenshots,
                                ),
                                artworkFallbackUrl = artworkFallback,
                                progress = state.progressByEpisode[ep.number],
                                downloadStatus = state.downloadStatusByEpisode[ep.number],
                                antiSpoilerMode = state.antiSpoilerMode,
                                onClick = { onWatchEpisode(ep.number) },
                                onDownload = {
                                    ensureNotificationPermissionHint()
                                    onDownloadEpisode(ep.number)
                                },
                                onMarkWatchedUpTo = { onMarkWatchedUpTo(ep.number) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
            DetailsTab.OVERVIEW -> {
                item(key = "overview") {
                    RichOverviewSection(
                        anime = anime,
                        extras = state.richExtras,
                        onOpenAnime = onOpenAnime,
                        onOpenTrailer = { url -> openExternalUrl(context, url) },
                    )
                }
            }
            DetailsTab.REVIEWS -> {
                item(key = "comments_composer") {
                    ShikimoriCommentComposer(
                        isSignedIn = state.isShikimoriSignedIn,
                        isPosting = state.isPostingComment,
                        onPost = onPostComment,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                if (state.isLoadingComments && state.comments.isEmpty()) {
                    item(key = "comments_loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        }
                    }
                } else if (state.commentsError != null && state.comments.isEmpty()) {
                    item(key = "comments_error") {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = state.commentsError,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(onClick = onRetryComments, shape = RoundedCornerShape(999.dp)) {
                                    Text(uiStrings.getString(TextRes.string.aninya_refresh))
                                }
                            }
                        }
                    }
                } else {
                    items(state.comments, key = { "shiki_comment_${it.id}" }) { comment ->
                        ShikimoriCommentCard(
                            comment = comment,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 5.dp),
                        )
                    }
                    if (state.commentsHasMore) {
                        item(key = "comments_load_more") {
                            LoadMoreCommentsButton(
                                isLoading = state.isLoadingComments,
                                onClick = onLoadMoreComments,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeRowCard(
    episode: Episode,
    secondaryPreviewUrl: String?,
    artworkFallbackUrl: String?,
    progress: EpisodeProgress?,
    downloadStatus: DownloadStatus?,
    antiSpoilerMode: Boolean,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onMarkWatchedUpTo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val isWatched = progress?.isWatched == true
    val hideSpoiler = antiSpoilerMode && !isWatched

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 112.dp, height = 64.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    if (hideSpoiler) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "🛡️",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    } else {
                        val ctx = LocalContext.current
                        val candidateUrls = remember(episode.previewUrl, secondaryPreviewUrl, artworkFallbackUrl) {
                            listOfNotNull(
                                episode.previewUrl?.takeIf { it.isNotBlank() },
                                secondaryPreviewUrl?.takeIf { it.isNotBlank() },
                                artworkFallbackUrl?.takeIf { it.isNotBlank() },
                            ).distinct()
                        }
                        var urlIndex by remember(candidateUrls) { mutableIntStateOf(0) }
                        val activeUrl = candidateUrls.getOrNull(urlIndex)
                        val isUsingArtworkFallback = activeUrl != null &&
                            activeUrl != episode.previewUrl &&
                            activeUrl != secondaryPreviewUrl

                        if (activeUrl != null) {
                            val previewRequest = remember(activeUrl) {
                                ImageRequest.Builder(ctx)
                                    .data(activeUrl)
                                    .size(240, 140)
                                    .build()
                            }
                            AsyncImage(
                                model = previewRequest,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                onError = {
                                    if (urlIndex < candidateUrls.size) {
                                        urlIndex += 1
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (isUsingArtworkFallback) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.36f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.55f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }
                    if (isWatched) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = uiStrings.getString(TextRes.string.aninya_completed),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(AniNyaTokens.OledBackground),
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_episode_444, episode.number.episodeLabel()),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (hideSpoiler) {
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_hidden_to_prevent_spoilers),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    } else {
                        episode.title?.let { title ->
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    episode.durationSeconds?.takeIf { it > 0 }?.let { sec ->
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_min_446, sec / 60),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (!isWatched && episode.number > 0) {
                    IconButton(onClick = onMarkWatchedUpTo) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = uiStrings.getString(TextRes.string.aninya_mark_through_episode_as_watched, episode.number),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                when (downloadStatus) {
                    DownloadStatus.COMPLETED -> {
                        Icon(
                            imageVector = Icons.Rounded.DownloadDone,
                            contentDescription = uiStrings.getString(TextRes.string.aninya_downloaded),
                            tint = AniNyaTokens.SuccessGreen,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    }
                    DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.MUXING -> {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    else -> {
                        IconButton(onClick = onDownload) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = uiStrings.getString(TextRes.string.aninya_download_for_offline_viewing),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = uiStrings.getString(TextRes.string.aninya_watch),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            if (progress != null && progress.progressFraction > 0.01f) {
                LinearProgressIndicator(
                    progress = { progress.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                )
            }
        }
    }
}

@Composable
private fun ManualBindDialog(
    initialQuery: String,
    state: DetailsUiState,
    onSearch: (String) -> Unit,
    onSelectHit: (ProviderSearchHit) -> Unit,
    onDismiss: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_link_title_manually),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text(uiStrings.getString(TextRes.string.aninya_search_source)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onSearch(query) }, enabled = query.isNotBlank() && !state.manualBindSearching) {
                        Icon(Icons.Rounded.Search, contentDescription = uiStrings.getString(TextRes.string.aninya_search))
                    }
                }
                if (state.manualBindSearching) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                }
                state.manualBindError?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = AniNyaTokens.OpeningAmber)
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(state.manualBindHits, key = { it.remoteIdOrUrl }) { hit ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectHit(hit) },
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = hit.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                hit.year?.let { year ->
                                    Text(
                                        text = year.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(uiStrings.getString(TextRes.string.aninya_close))
                }
            }
        }
    }
}

