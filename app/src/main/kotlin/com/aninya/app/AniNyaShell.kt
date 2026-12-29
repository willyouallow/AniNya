package com.aninya.app

import androidx.activity.compose.BackHandler
import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import coil3.compose.AsyncImage
import com.aninya.app.updater.AppUpdateInfo
import com.aninya.core.designsystem.component.AniNyaBrandLogo
import com.aninya.core.designsystem.component.NetworkShieldBadge
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.DohProvider
import com.aninya.core.model.HwDecMode
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ThemeMode
import com.aninya.core.model.ThemePalette
import com.aninya.feature.catalog.CatalogScreen
import com.aninya.feature.catalog.MoodSwiperScreen
import com.aninya.feature.catalog.TraceSearchScreen
import com.aninya.feature.details.DetailsScreen
import com.aninya.feature.downloads.DownloadsScreen
import com.aninya.feature.extensions.ExtensionsScreen
import com.aninya.feature.home.HomeScreen
import com.aninya.feature.library.LibraryScreen
import com.aninya.feature.library.PendingTrackerAuth
import com.aninya.feature.library.ProfileStatsScreen
import com.aninya.feature.library.SyncAndBackupScreen
import com.aninya.feature.player.PlayerScreen
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
private data object MainTabsRoute

@Serializable
private data class DetailsRoute(val animeId: String)

@Serializable
private data class PlayerRoute(
    val animeId: String,
    val episodeNumber: Int,
    val providerId: String = "aniliberty",
    val voiceover: String? = null,
    val roomCode: String? = null,
    val initialPositionMs: Long = 0L,
    val localVideoUri: String? = null,
    val localVideoTitle: String? = null,
    val localVideoAuthHeader: String? = null,
    val offlineQuality: String? = null,
)

@Serializable
private data object ExtensionsRoute

@Serializable
private data object SyncBackupRoute

@Serializable
private data object DownloadsRoute

@Serializable
private data object ProfileStatsRoute

@Serializable
private data object AppearancePlayerRoute

@Serializable
private data object NetworkSettingsRoute

@Serializable
private data object AboutUpdatesRoute

@Serializable
private data class TraceSearchRoute(val initialImageUri: String? = null)

@Serializable
private data object MoodSwiperRoute

private enum class TopDestination(
    private val labelRes: Int,
    val icon: ImageVector,
) {
    HOME(TextRes.string.aninya_home, Icons.Rounded.Home),
    CATALOG(TextRes.string.aninya_catalog, Icons.Rounded.Explore),
    LIBRARY(TextRes.string.aninya_library, Icons.Rounded.Bookmark),
    MORE(TextRes.string.aninya_more, Icons.Rounded.Menu);

    val label: String get() = appText(labelRes)
}

@Composable
fun AniNyaShell(
    state: AppShellUiState,
    isInPictureInPicture: Boolean,
    pendingTrackerAuth: PendingTrackerAuth? = null,
    onConsumeTrackerAuth: () -> Unit = {},
    pendingWatchLink: PendingWatchDeepLink? = null,
    onConsumeWatchLink: () -> Unit = {},
    pendingAnimeDetailsId: String? = null,
    onConsumeAnimeDetailsId: () -> Unit = {},
    pendingLocalVideo: PendingLocalVideo? = null,
    onConsumeLocalVideo: () -> Unit = {},
    pendingShareImageUri: String? = null,
    onConsumeShareImageUri: () -> Unit = {},
    pendingRepoUrl: String? = null,
    onConsumeRepoUrl: () -> Unit = {},
    pendingMagnetUrl: String? = null,
    onConsumeMagnetUrl: () -> Unit = {},
    pendingShortcutAction: String? = null,
    onConsumeShortcutAction: () -> Unit = {},
    onRegisterUserLeaveHint: ((() -> Unit)?) -> Unit,
    onSelectDoh: (DohProvider, String) -> Unit,
    onSaveProxy: (ProxyConfig) -> Unit,
    onToggleOled: (Boolean) -> Unit,
    onToggleTrueAmoledBlack: (Boolean) -> Unit = {},
    onSelectThemePalette: (ThemePalette) -> Unit = {},
    onSelectThemeMode: (ThemeMode) -> Unit = {},
    onToggleDynamicSystemColor: (Boolean) -> Unit = {},
    onToggleDynamicPoster: (Boolean) -> Unit,
    onSelectAnime4k: (Anime4kPreset) -> Unit,
    onSelectHwDecMode: (HwDecMode) -> Unit = {},
    onToggleAutoNextEpisode: (Boolean) -> Unit = {},
    onSetAutoNextCountdownSec: (Int) -> Unit = {},
    onSetDoubleTapSeekSec: (Int) -> Unit = {},
    onSetHoldPlaybackSpeed: (Float) -> Unit = {},
    onToggleOfflineMode: (Boolean) -> Unit = {},
    onToggleDeband: (Boolean) -> Unit = {},
    onSetAudioBoostPercent: (Int) -> Unit = {},
    onToggleNightAudioMode: (Boolean) -> Unit = {},
    onToggleBackgroundAudio: (Boolean) -> Unit = {},
    onToggleHideFillers: (Boolean) -> Unit = {},
    onToggleAutoSkipOpening: (Boolean) -> Unit,
    onToggleAutoSkipEnding: (Boolean) -> Unit,
    onToggleAntiSpoiler: (Boolean) -> Unit = {},
    onSetWatchedThreshold: (Int) -> Unit = {},
    onToggleIncognitoMode: (Boolean) -> Unit = {},
    onToggleAppLock: (Boolean) -> Unit = {},
    onToggleHideRecentPreview: (Boolean) -> Unit = {},
    onOpenExternalAnime: (
        sourcePackage: String,
        remoteUrl: String,
        title: String,
        posterUrl: String?,
        onOpened: (String) -> Unit,
    ) -> Unit = { _, _, _, _, _ -> },
    onProbeMirrors: () -> Unit,
    onCheckForUpdates: (String?) -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onDismissUpdateDialog: () -> Unit = {},
    onCompleteOnboarding: () -> Unit = {},
    onReopenOnboarding: () -> Unit = {},
) {
    val navController = rememberNavController()
    var pendingOpenTrackersAfterOnboarding by rememberSaveable { mutableStateOf(false) }
    var pendingCatalogFilter by remember { mutableStateOf<CatalogFilter?>(null) }
    var pendingCatalogFilterRequestId by rememberSaveable { mutableIntStateOf(0) }
    var externalSearchShortcutRequestId by rememberSaveable { mutableIntStateOf(0) }

    // Не мелькаем HomeScreen до загрузки настроек DataStore (иначе для новых пользователей видно мигание перед онбордингом).
    if (!state.isPreferencesLoaded) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            AniNyaBrandLogo()
        }
        return
    }

    if (state.shouldShowOnboarding) {
        OnboardingScreen(
            state = state,
            onToggleOled = onToggleOled,
            onToggleTrueAmoledBlack = onToggleTrueAmoledBlack,
            onToggleDynamicPoster = onToggleDynamicPoster,
            onSelectAnime4k = onSelectAnime4k,
            onSelectDoh = { doh -> onSelectDoh(doh, "") },
            onOpenTrackersAfterFinish = {
                // Ставим отложенный флаг — переход выполнится сразу после монтирования NavHost (без IllegalStateException).
                pendingOpenTrackersAfterOnboarding = true
                onCompleteOnboarding()
            },
            onFinish = onCompleteOnboarding,
        )
        return
    }

    LaunchedEffect(pendingOpenTrackersAfterOnboarding) {
        if (pendingOpenTrackersAfterOnboarding) {
            pendingOpenTrackersAfterOnboarding = false
            navController.navigate(SyncBackupRoute) { launchSingleTop = true }
        }
    }

    LaunchedEffect(pendingTrackerAuth) {
        if (pendingTrackerAuth != null) {
            navController.navigate(SyncBackupRoute) {
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(pendingAnimeDetailsId) {
        pendingAnimeDetailsId?.let { animeId ->
            navController.navigate(DetailsRoute(animeId)) {
                launchSingleTop = true
            }
            onConsumeAnimeDetailsId()
        }
    }

    LaunchedEffect(pendingWatchLink) {
        pendingWatchLink?.let { link ->
            navController.navigate(
                PlayerRoute(
                    animeId = link.animeId,
                    episodeNumber = link.episodeNumber,
                    providerId = link.providerId,
                    voiceover = link.voiceover,
                    roomCode = link.roomCode,
                ),
            ) {
                launchSingleTop = true
            }
            onConsumeWatchLink()
        }
    }

    LaunchedEffect(pendingLocalVideo) {
        pendingLocalVideo?.let { local ->
            navController.navigate(
                PlayerRoute(
                    animeId = "local",
                    episodeNumber = 1,
                    providerId = "local",
                    localVideoUri = local.uri,
                    localVideoTitle = local.title,
                ),
            ) {
                launchSingleTop = true
            }
            onConsumeLocalVideo()
        }
    }

    LaunchedEffect(pendingShareImageUri) {
        pendingShareImageUri?.let { uriStr ->
            navController.navigate(TraceSearchRoute(initialImageUri = uriStr)) {
                launchSingleTop = true
            }
            onConsumeShareImageUri()
        }
    }

    LaunchedEffect(pendingRepoUrl) {
        if (!pendingRepoUrl.isNullOrBlank()) {
            navController.navigate(ExtensionsRoute) {
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(pendingMagnetUrl) {
        if (!pendingMagnetUrl.isNullOrBlank()) {
            navController.navigate(ExtensionsRoute) {
                launchSingleTop = true
            }
        }
    }

    LaunchedEffect(pendingShortcutAction) {
        when (pendingShortcutAction) {
            "search" -> {
                externalSearchShortcutRequestId += 1
                navController.popBackStack(MainTabsRoute, inclusive = false)
                onConsumeShortcutAction()
            }
            "downloads" -> {
                navController.navigate(DownloadsRoute) { launchSingleTop = true }
                onConsumeShortcutAction()
            }
            "trace" -> {
                navController.navigate(TraceSearchRoute()) { launchSingleTop = true }
                onConsumeShortcutAction()
            }
            null -> Unit
            else -> onConsumeShortcutAction()
        }
    }

    val dialogUpdate = state.updateState.availableUpdate
    if (state.updateState.isDialogVisible && dialogUpdate != null) {
        AutoUpdateDialog(
            update = dialogUpdate,
            updateState = state.updateState,
            onInstall = onInstallUpdate,
            onCancelDownload = onCancelUpdateDownload,
            onDismiss = onDismissUpdateDialog,
        )
    }

    NavHost(
        navController = navController,
        startDestination = MainTabsRoute,
        enterTransition = {
            slideInHorizontally(animationSpec = tween(220)) { it / 6 } + fadeIn(animationSpec = tween(180))
        },
        exitTransition = {
            fadeOut(animationSpec = tween(120))
        },
        popEnterTransition = {
            fadeIn(animationSpec = tween(150))
        },
        popExitTransition = {
            slideOutHorizontally(animationSpec = tween(200)) { it / 6 } + fadeOut(animationSpec = tween(150))
        },
    ) {
        composable<MainTabsRoute> {
            MainTabsScaffold(
                state = state,
                pendingCatalogFilter = pendingCatalogFilter,
                pendingCatalogFilterRequestId = pendingCatalogFilterRequestId,
                externalSearchShortcutRequestId = externalSearchShortcutRequestId,
                onRequestCatalogWithFilter = { filter ->
                    pendingCatalogFilter = filter
                    pendingCatalogFilterRequestId += 1
                },
                onConsumeCatalogFilter = {
                    pendingCatalogFilterRequestId = 0
                },
                onDisableIncognito = { onToggleIncognitoMode(false) },
                onDisableOfflineMode = { onToggleOfflineMode(false) },
                onOpenDetails = { animeId -> navController.navigate(DetailsRoute(animeId)) },
                onOpenPlayer = { animeId, ep, providerId, voiceover ->
                    navController.navigate(PlayerRoute(animeId, ep, providerId, voiceover))
                },
                onOpenMoodSwiper = { navController.navigate(MoodSwiperRoute) },
                onOpenTraceSearch = { navController.navigate(TraceSearchRoute()) },
                onOpenExtensions = { navController.navigate(ExtensionsRoute) },
                onOpenSyncBackup = { navController.navigate(SyncBackupRoute) },
                onOpenDownloads = { navController.navigate(DownloadsRoute) },
                onOpenProfileStats = { navController.navigate(ProfileStatsRoute) },
                onOpenAppearancePlayer = { navController.navigate(AppearancePlayerRoute) },
                onOpenNetworkSettings = { navController.navigate(NetworkSettingsRoute) },
                onOpenAboutUpdates = { navController.navigate(AboutUpdatesRoute) },
            )
        }
        composable<DetailsRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<DetailsRoute>()
            DetailsScreen(
                animeId = route.animeId,
                onBack = { navController.popBackStack() },
                onWatchEpisode = { id, ep, providerId, voiceover ->
                    navController.navigate(PlayerRoute(id, ep, providerId, voiceover))
                },
                onOpenAnime = { nextAnimeId ->
                    navController.navigate(DetailsRoute(nextAnimeId))
                },
                onOpenExtensions = if (BuildConfig.HAS_EXTENSIONS) {
                    { navController.navigate(ExtensionsRoute) }
                } else null,
                onOpenTrackers = { navController.navigate(SyncBackupRoute) },
            )
        }
        composable<PlayerRoute>(
            enterTransition = { fadeIn(animationSpec = tween(160)) },
            exitTransition = { fadeOut(animationSpec = tween(140)) },
            popEnterTransition = { fadeIn(animationSpec = tween(140)) },
            popExitTransition = { fadeOut(animationSpec = tween(140)) },
        ) { backStackEntry ->
            val route = backStackEntry.toRoute<PlayerRoute>()
            PlayerScreen(
                animeId = route.animeId,
                episodeNumber = route.episodeNumber,
                providerId = route.providerId,
                voiceover = route.voiceover,
                initialRoomCode = route.roomCode,
                offlineQuality = route.offlineQuality,
                onBack = { navController.popBackStack() },
                isInPictureInPicture = isInPictureInPicture,
                onRegisterUserLeaveHint = onRegisterUserLeaveHint,
                initialPositionMs = route.initialPositionMs,
                localVideoUri = route.localVideoUri,
                localVideoTitle = route.localVideoTitle,
                localVideoHeaders = route.localVideoAuthHeader
                    ?.takeIf { it.isNotBlank() }
                    ?.let { mapOf("Authorization" to it) }
                    ?: emptyMap(),
            )
        }
        composable<TraceSearchRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<TraceSearchRoute>()
            TraceSearchScreen(
                initialImageUri = route.initialImageUri,
                onBack = { navController.popBackStack() },
                onOpenAnime = { animeId -> navController.navigate(DetailsRoute(animeId)) },
                onWatchEpisode = { id, ep, initialPositionMs ->
                    navController.navigate(
                        PlayerRoute(
                            animeId = id,
                            episodeNumber = ep,
                            initialPositionMs = initialPositionMs,
                        ),
                    )
                },
                onSearchInCatalog = { query ->
                    pendingCatalogFilter = CatalogFilter(query = query)
                    pendingCatalogFilterRequestId += 1
                    navController.popBackStack(MainTabsRoute, inclusive = false)
                },
            )
        }
        composable<MoodSwiperRoute> {
            MoodSwiperScreen(
                onBack = { navController.popBackStack() },
                onOpenAnime = { animeId -> navController.navigate(DetailsRoute(animeId)) },
            )
        }
        composable<ExtensionsRoute> {
            ExtensionsScreen(
                onBack = { navController.popBackStack() },
                pendingRepoUrl = pendingRepoUrl,
                onConsumePendingRepoUrl = onConsumeRepoUrl,
                pendingMagnetUrl = pendingMagnetUrl,
                onConsumePendingMagnetUrl = onConsumeMagnetUrl,
                onOpenAnime = { animeId ->
                    navController.navigate(DetailsRoute(animeId))
                },
                onOpenExternalAnime = { pkg, url, title, poster ->
                    onOpenExternalAnime(pkg, url, title, poster) { animeId ->
                        navController.navigate(DetailsRoute(animeId))
                    }
                },
                onPlayDirectStream = { url, title, authHeader ->
                    navController.navigate(
                        PlayerRoute(
                            animeId = "torrserve",
                            episodeNumber = 1,
                            providerId = "torrserve",
                            localVideoUri = url,
                            localVideoTitle = title,
                            localVideoAuthHeader = authHeader,
                        ),
                    )
                },
            )
        }
        composable<SyncBackupRoute> {
            SyncAndBackupScreen(
                onBack = { navController.popBackStack() },
                pendingTrackerAuth = pendingTrackerAuth,
                onConsumeTrackerAuth = onConsumeTrackerAuth,
            )
        }
        composable<DownloadsRoute> {
            DownloadsScreen(
                onBack = { navController.popBackStack() },
                onPlayOffline = { id, ep, providerId, voiceover, quality ->
                    navController.navigate(PlayerRoute(id, ep, providerId, voiceover, offlineQuality = quality))
                },
            )
        }
        composable<ProfileStatsRoute> {
            ProfileStatsScreen(
                onBack = { navController.popBackStack() },
                onOpenSyncAndBackup = { navController.navigate(SyncBackupRoute) },
                onOpenAnime = { animeId -> navController.navigate(DetailsRoute(animeId)) },
                onWatchHistoryItem = { id, ep, providerId, voiceover ->
                    navController.navigate(PlayerRoute(id, ep, providerId, voiceover))
                },
            )
        }
        composable<AppearancePlayerRoute> {
            AppearancePlayerSettingsScreen(
                state = state,
                onBack = { navController.popBackStack() },
                onToggleOled = onToggleOled,
                onToggleTrueAmoledBlack = onToggleTrueAmoledBlack,
                onSelectThemePalette = onSelectThemePalette,
                onSelectThemeMode = onSelectThemeMode,
                onToggleDynamicSystemColor = onToggleDynamicSystemColor,
                onToggleDynamicPoster = onToggleDynamicPoster,
                onSelectAnime4k = onSelectAnime4k,
                onSelectHwDecMode = onSelectHwDecMode,
                onToggleAutoNextEpisode = onToggleAutoNextEpisode,
                onSetAutoNextCountdownSec = onSetAutoNextCountdownSec,
                onSetDoubleTapSeekSec = onSetDoubleTapSeekSec,
                onSetHoldPlaybackSpeed = onSetHoldPlaybackSpeed,
                onToggleOfflineMode = onToggleOfflineMode,
                onToggleDeband = onToggleDeband,
                onSetAudioBoostPercent = onSetAudioBoostPercent,
                onToggleNightAudioMode = onToggleNightAudioMode,
                onToggleBackgroundAudio = onToggleBackgroundAudio,
                onToggleHideFillers = onToggleHideFillers,
                onToggleAutoSkipOpening = onToggleAutoSkipOpening,
                onToggleAutoSkipEnding = onToggleAutoSkipEnding,
                onToggleAntiSpoiler = onToggleAntiSpoiler,
                onSetWatchedThreshold = onSetWatchedThreshold,
                onToggleIncognitoMode = onToggleIncognitoMode,
                onToggleAppLock = onToggleAppLock,
                onToggleHideRecentPreview = onToggleHideRecentPreview,
            )
        }
        composable<NetworkSettingsRoute> {
            NetworkSettingsScreen(
                state = state,
                onBack = { navController.popBackStack() },
                onSelectDoh = onSelectDoh,
                onSaveProxy = onSaveProxy,
                onProbeMirrors = onProbeMirrors,
            )
        }
        composable<AboutUpdatesRoute> {
            AboutUpdatesScreen(
                state = state,
                onBack = { navController.popBackStack() },
                onCheckForUpdates = onCheckForUpdates,
                onInstallUpdate = onInstallUpdate,
                onCancelUpdateDownload = onCancelUpdateDownload,
                onReopenOnboarding = {
                    navController.popBackStack()
                    onReopenOnboarding()
                },
            )
        }
    }
}

@Composable
private fun AutoUpdateDialog(
    update: AppUpdateInfo,
    updateState: UpdateUiState,
    onInstall: () -> Unit,
    onCancelDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sizeMb = if (update.apkSizeBytes > 0L) {
        String.format(Locale.US, "%.1f МБ", update.apkSizeBytes / (1024f * 1024f))
    } else {
        null
    }

    AlertDialog(
        onDismissRequest = {
            if (!updateState.isDownloading) {
                onDismiss()
            }
        },
        icon = {
            Icon(
                imageVector = Icons.Rounded.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(
                text = "Обновление ${update.versionTag}",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = buildString {
                        append(update.releaseName)
                        if (sizeMb != null) append(" · $sizeMb")
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = if (!update.expectedSha256.isNullOrBlank()) {
                        "SHA-256: ${update.expectedSha256.take(16)}..."
                    } else {
                        "Внимание: отсутствует SHA256SUMS — установка заблокирована для безопасности."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (update.releaseNotes.isNotBlank()) {
                    Text(
                        text = "Что нового",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = update.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (updateState.isDownloading) {
                    LinearProgressIndicator(
                        progress = { updateState.downloadProgress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                updateState.statusMessage?.let { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onInstall,
                enabled = !updateState.isDownloading && !update.expectedSha256.isNullOrBlank(),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text("Установить")
            }
        },
        dismissButton = {
            if (updateState.isDownloading) {
                TextButton(onClick = onCancelDownload) {
                    Text("Отменить")
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("Позже")
                }
            }
        },
    )
}

@Composable
private fun MainTabsScaffold(
    state: AppShellUiState,
    pendingCatalogFilter: CatalogFilter?,
    pendingCatalogFilterRequestId: Int,
    externalSearchShortcutRequestId: Int,
    onRequestCatalogWithFilter: (CatalogFilter) -> Unit,
    onConsumeCatalogFilter: () -> Unit,
    onDisableIncognito: () -> Unit,
    onDisableOfflineMode: () -> Unit,
    onOpenDetails: (String) -> Unit,
    onOpenPlayer: (animeId: String, ep: Int, providerId: String, voiceover: String?) -> Unit,
    onOpenMoodSwiper: () -> Unit,
    onOpenTraceSearch: () -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenSyncBackup: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenProfileStats: () -> Unit,
    onOpenAppearancePlayer: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onOpenAboutUpdates: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    var currentTab by rememberSaveable { mutableStateOf(TopDestination.HOME) }
    var searchFocusRequestId by rememberSaveable { mutableIntStateOf(0) }
    var openScheduleRequestId by rememberSaveable { mutableIntStateOf(0) }
    val tabStateHolder = rememberSaveableStateHolder()

    LaunchedEffect(pendingCatalogFilterRequestId) {
        if (pendingCatalogFilterRequestId > 0) {
            currentTab = TopDestination.CATALOG
        }
    }

    LaunchedEffect(externalSearchShortcutRequestId) {
        if (externalSearchShortcutRequestId > 0) {
            currentTab = TopDestination.CATALOG
            searchFocusRequestId += 1
        }
    }

    // Системная кнопка «Назад» на второстепенных вкладках сначала возвращает на Главную.
    BackHandler(enabled = currentTab != TopDestination.HOME) {
        currentTab = TopDestination.HOME
    }

    val shieldActive = state.networkSettings.dohProvider != DohProvider.SYSTEM ||
        state.networkSettings.proxy.isActive
    val shieldLabel = when {
        state.networkSettings.proxy.isActive -> state.networkSettings.proxy.type.name
        state.networkSettings.dohProvider != DohProvider.SYSTEM -> "DoH"
        else -> "Direct"
    }

    val mainTabContent: @Composable (Modifier) -> Unit = { contentModifier ->
        Column(
            modifier = contentModifier
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AniNyaBrandLogo()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (currentTab != TopDestination.CATALOG) {
                        IconButton(
                            onClick = {
                                currentTab = TopDestination.CATALOG
                                searchFocusRequestId += 1
                            },
                            modifier = Modifier.size(38.dp),
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = uiStrings.getString(TextRes.string.aninya_quick_search))
                        }
                    }
                    NetworkShieldBadge(
                        label = shieldLabel,
                        active = shieldActive,
                        onClick = onOpenNetworkSettings,
                    )
                }
            }

            if (state.userPreferences.incognitoMode) {
                IncognitoBanner(
                    onExitIncognito = onDisableIncognito,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            if (state.userPreferences.offlineMode) {
                OfflineModeBanner(
                    onOpenDownloads = onOpenDownloads,
                    onExitOfflineMode = onDisableOfflineMode,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            Crossfade(
                targetState = currentTab,
                animationSpec = tween(durationMillis = 120),
                label = "main_tab_crossfade",
                modifier = Modifier.weight(1f),
            ) { tab ->
                // SaveableStateProvider сохраняет позицию скролла и UI-состояние каждой вкладки при переключении.
                tabStateHolder.SaveableStateProvider(key = tab.name) {
                    when (tab) {
                        TopDestination.HOME -> HomeScreen(
                            onAnimeClick = onOpenDetails,
                            onContinueClick = { id, ep, prov, voice -> onOpenPlayer(id, ep, prov, voice) },
                            onOpenCatalog = { currentTab = TopDestination.CATALOG },
                            onOpenCatalogWithFilter = { filter ->
                                onRequestCatalogWithFilter(filter)
                                currentTab = TopDestination.CATALOG
                            },
                            onOpenSchedule = {
                                currentTab = TopDestination.CATALOG
                                openScheduleRequestId += 1
                            },
                            onOpenMoodSwiper = onOpenMoodSwiper,
                            onOpenTraceSearch = onOpenTraceSearch,
                        )
                        TopDestination.CATALOG -> CatalogScreen(
                            onAnimeClick = onOpenDetails,
                            onOpenTraceSearch = onOpenTraceSearch,
                            searchFocusRequestId = searchFocusRequestId,
                            onConsumeSearchFocus = { searchFocusRequestId = 0 },
                            openScheduleRequestId = openScheduleRequestId,
                            onConsumeOpenSchedule = { openScheduleRequestId = 0 },
                            presetFilter = pendingCatalogFilter,
                            presetFilterRequestId = pendingCatalogFilterRequestId,
                            onConsumePresetFilter = onConsumeCatalogFilter,
                        )
                        TopDestination.LIBRARY -> LibraryScreen(
                            onAnimeClick = onOpenDetails,
                            onOpenSyncAndBackup = onOpenSyncBackup,
                        )
                        TopDestination.MORE -> MoreHubTab(
                            state = state,
                            shieldLabel = shieldLabel,
                            onOpenProfileStats = onOpenProfileStats,
                            onOpenDownloads = onOpenDownloads,
                            onOpenSyncBackup = onOpenSyncBackup,
                            onOpenExtensions = onOpenExtensions,
                            onOpenAppearancePlayer = onOpenAppearancePlayer,
                            onOpenNetworkSettings = onOpenNetworkSettings,
                            onOpenAboutUpdates = onOpenAboutUpdates,
                        )
                    }
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (maxWidth >= 600.dp) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
            ) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding(),
                ) {
                    Spacer(Modifier.height(12.dp))
                    TopDestination.entries.forEach { dest ->
                        NavigationRailItem(
                            selected = currentTab == dest,
                            onClick = { currentTab = dest },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) },
                        )
                    }
                }
                VerticalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                mainTabContent(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .navigationBarsPadding(),
                )
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        TopDestination.entries.forEach { dest ->
                            NavigationBarItem(
                                selected = currentTab == dest,
                                onClick = { currentTab = dest },
                                icon = { Icon(dest.icon, contentDescription = dest.label) },
                                label = { Text(dest.label) },
                            )
                        }
                    }
                },
            ) { innerPadding ->
                mainTabContent(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = innerPadding.calculateBottomPadding()),
                )
            }
        }
    }
}

@Composable
private fun IncognitoBanner(
    onExitIncognito: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.VisibilityOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Режим Инкогнито · история не сохраняется",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onExitIncognito,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "Выйти",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}

@Composable
private fun MoreHubTab(
    state: AppShellUiState,
    shieldLabel: String,
    onOpenProfileStats: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSyncBackup: () -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenAppearancePlayer: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onOpenAboutUpdates: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val profile = state.profileSummary
    val prefs = state.userPreferences

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Единая карточка Профиля, статистики, истории и Аниме-Паспорта
        item(key = "profile_card") {
            Card(
                onClick = onOpenProfileStats,
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        val avatarUrl = profile.avatarUrl
                        val displayName = profile.displayName
                        if (!avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = avatarUrl,
                                contentDescription = displayName ?: uiStrings.getString(TextRes.string.aninya_profile),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Text(
                                text = (displayName?.firstOrNull() ?: 'A').uppercaseChar().toString(),
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = profile.displayName ?: uiStrings.getString(TextRes.string.aninya_profile_and_statistics),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        )
                        val hours = (profile.totalEpisodes * 24L) / 60L
                        Text(
                            text = if (profile.totalTitles > 0) {
                                uiStrings.getString(TextRes.string.aninya_titles_episodes_h_passport_and_history, profile.totalTitles, profile.totalEpisodes, hours)
                            } else {
                                uiStrings.getString(TextRes.string.aninya_statistics_anime_passport_and_watch_history)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item(key = "local_profiles") { LocalProfilePicker() }

        item(key = "group_content") {
            SettingsGroupCard {
                SettingsRowItem(
                    icon = Icons.Rounded.DownloadDone,
                    title = uiStrings.getString(TextRes.string.aninya_downloads_and_notifications),
                    subtitle = uiStrings.getString(TextRes.string.aninya_offline_episodes_smart_downloads_and_studio_notifications),
                    onClick = onOpenDownloads,
                )
                SettingsRowItem(
                    icon = Icons.Rounded.CloudSync,
                    title = uiStrings.getString(TextRes.string.aninya_trackers_imports_and_backups),
                    subtitle = if (profile.connectedTrackersSummary != null) {
                        uiStrings.getString(TextRes.string.aninya_anixart_and_webdav, profile.connectedTrackersSummary)
                    } else {
                        uiStrings.getString(TextRes.string.aninya_connect_shikimori_anilist_or_mal_import_lists)
                    },
                    onClick = onOpenSyncBackup,
                )
                SettingsRowItem(
                    icon = Icons.Rounded.Extension,
                    title = if (BuildConfig.HAS_EXTENSIONS) uiStrings.getString(TextRes.string.aninya_extensions_and_dubs) else uiStrings.getString(TextRes.string.aninya_preferred_studios),
                    subtitle = if (BuildConfig.HAS_EXTENSIONS) {
                        uiStrings.getString(TextRes.string.aninya_aniyomi_repositories_index_min_json_and_studio)
                    } else {
                        uiStrings.getString(TextRes.string.aninya_choose_your_preferred_dubbing_studios)
                    },
                    onClick = onOpenExtensions,
                )
            }
        }

        item(key = "group_settings") {
            SettingsGroupCard {
                SettingsRowItem(
                    icon = Icons.Rounded.Palette,
                    title = "Оформление, приватность и плеер",
                    subtitle = "${prefs.themePalette.displayName} · Anime4K (${prefs.anime4kPreset.badge}) · Инкогнито и блокировка",
                    onClick = onOpenAppearancePlayer,
                )
                SettingsRowItem(
                    icon = Icons.Rounded.Shield,
                    title = uiStrings.getString(TextRes.string.aninya_network_settings),
                    subtitle = uiStrings.getString(TextRes.string.aninya_current_mode_doh_proxy_and_mirror_checks, shieldLabel),
                    onClick = onOpenNetworkSettings,
                )
                SettingsRowItem(
                    icon = Icons.Rounded.Info,
                    title = uiStrings.getString(TextRes.string.aninya_updates_and_about),
                    subtitle = "AniNya v${BuildConfig.VERSION_NAME} (${if (BuildConfig.HAS_EXTENSIONS) "full" else "store"}) · GPL-3.0",
                    onClick = onOpenAboutUpdates,
                )
            }
        }
    }
}

@Composable
private fun SettingsGroupCard(
    content: @Composable () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun SettingsRowItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun OfflineModeBanner(
    onOpenDownloads: () -> Unit,
    onExitOfflineMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.WifiOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = "Офлайн-режим",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOpenDownloads) {
                Text("Загрузки")
            }
            TextButton(onClick = onExitOfflineMode) {
                Text("Выйти")
            }
        }
    }
}

