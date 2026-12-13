package com.aninya.app

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import coil3.compose.AsyncImage
import com.aninya.core.designsystem.component.AniNyaBrandLogo
import com.aninya.core.designsystem.component.LocalAniNyaAnimatedVisibilityScope
import com.aninya.core.designsystem.component.LocalAniNyaSharedTransitionScope
import com.aninya.core.designsystem.component.NetworkShieldBadge
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DohProvider
import com.aninya.core.model.ProxyConfig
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
    val label: String,
    val icon: ImageVector,
) {
    HOME("Главная", Icons.Rounded.Home),
    CATALOG("Каталог", Icons.Rounded.Explore),
    LIBRARY("Списки", Icons.Rounded.Bookmark),
    MORE("Ещё", Icons.Rounded.Menu),
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AniNyaShell(
    state: AppShellUiState,
    isInPictureInPicture: Boolean,
    pendingTrackerAuth: PendingTrackerAuth? = null,
    onConsumeTrackerAuth: () -> Unit = {},
    pendingWatchLink: PendingWatchDeepLink? = null,
    onConsumeWatchLink: () -> Unit = {},
    pendingShareImageUri: String? = null,
    onConsumeShareImageUri: () -> Unit = {},
    onRegisterUserLeaveHint: ((() -> Unit)?) -> Unit,
    onSelectDoh: (DohProvider, String) -> Unit,
    onSaveProxy: (ProxyConfig) -> Unit,
    onToggleOled: (Boolean) -> Unit,
    onToggleDynamicPoster: (Boolean) -> Unit,
    onSelectAnime4k: (Anime4kPreset) -> Unit,
    onToggleAutoSkipOpening: (Boolean) -> Unit,
    onToggleAutoSkipEnding: (Boolean) -> Unit,
    onProbeMirrors: () -> Unit,
    onCheckForUpdates: (String?) -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onCompleteOnboarding: () -> Unit = {},
    onReopenOnboarding: () -> Unit = {},
) {
    val navController = rememberNavController()

    if (state.shouldShowOnboarding) {
        OnboardingScreen(
            state = state,
            onToggleOled = onToggleOled,
            onToggleDynamicPoster = onToggleDynamicPoster,
            onSelectAnime4k = onSelectAnime4k,
            onSelectDoh = { doh -> onSelectDoh(doh, "") },
            onOpenTrackersAfterFinish = {
                onCompleteOnboarding()
                navController.navigate(SyncBackupRoute) { launchSingleTop = true }
            },
            onFinish = onCompleteOnboarding,
        )
        return
    }

    LaunchedEffect(pendingTrackerAuth) {
        if (pendingTrackerAuth != null) {
            navController.navigate(SyncBackupRoute) {
                launchSingleTop = true
            }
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

    LaunchedEffect(pendingShareImageUri) {
        pendingShareImageUri?.let { uriStr ->
            navController.navigate(TraceSearchRoute(initialImageUri = uriStr)) {
                launchSingleTop = true
            }
            onConsumeShareImageUri()
        }
    }

    SharedTransitionLayout {
        CompositionLocalProvider(LocalAniNyaSharedTransitionScope provides this) {
            NavHost(
                navController = navController,
                startDestination = MainTabsRoute,
            ) {
                composable<MainTabsRoute> {
                    CompositionLocalProvider(LocalAniNyaAnimatedVisibilityScope provides this) {
                        MainTabsScaffold(
                            state = state,
                            onOpenDetails = { animeId -> navController.navigate(DetailsRoute(animeId)) },
                            onOpenPlayer = { animeId, ep -> navController.navigate(PlayerRoute(animeId, ep)) },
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
                }
                composable<DetailsRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<DetailsRoute>()
                    CompositionLocalProvider(LocalAniNyaAnimatedVisibilityScope provides this) {
                        DetailsScreen(
                            animeId = route.animeId,
                            onBack = { navController.popBackStack() },
                            onWatchEpisode = { id, ep, providerId, voiceover ->
                                navController.navigate(PlayerRoute(id, ep, providerId, voiceover))
                            },
                            onOpenAnime = { nextAnimeId ->
                                navController.navigate(DetailsRoute(nextAnimeId))
                            },
                        )
                    }
                }
                composable<PlayerRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<PlayerRoute>()
                    PlayerScreen(
                        animeId = route.animeId,
                        episodeNumber = route.episodeNumber,
                        providerId = route.providerId,
                        voiceover = route.voiceover,
                        initialRoomCode = route.roomCode,
                        onBack = { navController.popBackStack() },
                        isInPictureInPicture = isInPictureInPicture,
                        onRegisterUserLeaveHint = onRegisterUserLeaveHint,
                    )
                }
                composable<TraceSearchRoute> { backStackEntry ->
                    val route = backStackEntry.toRoute<TraceSearchRoute>()
                    TraceSearchScreen(
                        initialImageUri = route.initialImageUri,
                        onBack = { navController.popBackStack() },
                        onOpenAnime = { animeId -> navController.navigate(DetailsRoute(animeId)) },
                        onWatchEpisode = { id, ep -> navController.navigate(PlayerRoute(id, ep)) },
                    )
                }
                composable<MoodSwiperRoute> {
                    MoodSwiperScreen(
                        onBack = { navController.popBackStack() },
                        onOpenAnime = { animeId -> navController.navigate(DetailsRoute(animeId)) },
                    )
                }
                composable<ExtensionsRoute> {
                    ExtensionsScreen(onBack = { navController.popBackStack() })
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
                        onPlayOffline = { id, ep, providerId, voiceover ->
                            navController.navigate(PlayerRoute(id, ep, providerId, voiceover))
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
                        onToggleDynamicPoster = onToggleDynamicPoster,
                        onSelectAnime4k = onSelectAnime4k,
                        onToggleAutoSkipOpening = onToggleAutoSkipOpening,
                        onToggleAutoSkipEnding = onToggleAutoSkipEnding,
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
                        onReopenOnboarding = {
                            navController.popBackStack()
                            onReopenOnboarding()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MainTabsScaffold(
    state: AppShellUiState,
    onOpenDetails: (String) -> Unit,
    onOpenPlayer: (String, Int) -> Unit,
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
    var currentTab by rememberSaveable { mutableStateOf(TopDestination.HOME) }
    var searchFocusRequestId by rememberSaveable { mutableIntStateOf(0) }

    val shieldActive = state.networkSettings.dohProvider != DohProvider.SYSTEM ||
        state.networkSettings.proxy.isActive
    val shieldLabel = when {
        state.networkSettings.proxy.isActive -> state.networkSettings.proxy.type.name
        state.networkSettings.dohProvider != DohProvider.SYSTEM -> "DoH"
        else -> "Direct"
    }

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            TopDestination.entries.forEach { dest ->
                item(
                    selected = currentTab == dest,
                    onClick = { currentTab = dest },
                    icon = { Icon(dest.icon, contentDescription = dest.label) },
                    label = { Text(dest.label) },
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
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
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = {
                            currentTab = TopDestination.CATALOG
                            searchFocusRequestId += 1
                        },
                        modifier = Modifier.size(38.dp),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "Быстрый поиск")
                    }
                    IconButton(
                        onClick = onOpenTraceSearch,
                        modifier = Modifier.size(38.dp),
                    ) {
                        Icon(Icons.Rounded.ImageSearch, contentDescription = "Поиск по кадру")
                    }
                    NetworkShieldBadge(
                        label = shieldLabel,
                        active = shieldActive,
                        onClick = onOpenNetworkSettings,
                    )
                }
            }

            when (currentTab) {
                TopDestination.HOME -> HomeScreen(
                    onAnimeClick = onOpenDetails,
                    onContinueClick = onOpenPlayer,
                    onOpenCatalog = { currentTab = TopDestination.CATALOG },
                    onOpenMoodSwiper = onOpenMoodSwiper,
                    onOpenTraceSearch = onOpenTraceSearch,
                )
                TopDestination.CATALOG -> CatalogScreen(
                    onAnimeClick = onOpenDetails,
                    onOpenTraceSearch = onOpenTraceSearch,
                    searchFocusRequestId = searchFocusRequestId,
                )
                TopDestination.LIBRARY -> LibraryScreen(
                    onAnimeClick = onOpenDetails,
                    onOpenSyncAndBackup = onOpenSyncBackup,
                    onOpenDownloads = onOpenDownloads,
                    onOpenProfileStats = onOpenProfileStats,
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
    val profile = state.profileSummary
    val prefs = state.userPreferences

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Живая карточка Профиля + статистики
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
                        val acc = profile.account
                        val avatarUrl = acc?.avatarUrl
                        if (!avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = avatarUrl,
                                contentDescription = acc.nickname,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Text(
                                text = (acc?.nickname?.firstOrNull() ?: 'A').uppercaseChar().toString(),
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
                            text = profile.account?.nickname ?: "Профиль и статистика",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        )
                        val hours = (profile.totalEpisodes * 24L) / 60L
                        Text(
                            text = if (profile.totalTitles > 0) {
                                "${profile.totalTitles} тайтлов · ${profile.totalEpisodes} сер. · ~$hours ч."
                            } else {
                                "История просмотров, статистика жанров и Shikimori"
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

        item(key = "group_content") {
            SettingsGroupCard {
                SettingsRowItem(
                    icon = Icons.Rounded.BarChart,
                    title = "Статистика и история просмотров",
                    subtitle = "Любимые жанры, время просмотра и недавние серии",
                    onClick = onOpenProfileStats,
                )
                SettingsRowItem(
                    icon = Icons.Rounded.DownloadDone,
                    title = "Загрузки и уведомления",
                    subtitle = "Офлайн-серии (HLS → MKV), Smart Auto-Download и пуши по студии",
                    onClick = onOpenDownloads,
                )
                SettingsRowItem(
                    icon = Icons.Rounded.CloudSync,
                    title = "Shikimori, импорт Anixart и бекапы",
                    subtitle = if (profile.account != null) {
                        "Подключён ${profile.account.nickname} · 2-Way Sync, JSON-импорт, WebDAV"
                    } else {
                        "Вход в Shikimori в 2 клика, перенос списков из Anixart и бекапы"
                    },
                    onClick = onOpenSyncBackup,
                )
                SettingsRowItem(
                    icon = Icons.Rounded.Extension,
                    title = if (BuildConfig.HAS_EXTENSIONS) "Расширения Aniyomi и озвучки" else "Приоритет студий озвучки",
                    subtitle = if (BuildConfig.HAS_EXTENSIONS) {
                        "Пользовательские репозитории (index.min.json), SHA-256 и порядок студий"
                    } else {
                        "Настройка приоритета любимых студий озвучки"
                    },
                    onClick = onOpenExtensions,
                )
            }
        }

        item(key = "group_settings") {
            SettingsGroupCard {
                SettingsRowItem(
                    icon = Icons.Rounded.Palette,
                    title = "Оформление и плеер",
                    subtitle = "OLED-тема, цвета постера, Anime4K (${prefs.anime4kPreset.badge}), автопропуск OP/ED",
                    onClick = onOpenAppearancePlayer,
                )
                SettingsRowItem(
                    icon = Icons.Rounded.Shield,
                    title = "Сеть и обход блокировок",
                    subtitle = "Текущий режим: $shieldLabel · DoH, SOCKS5/HTTP Split-Routing, зеркала",
                    onClick = onOpenNetworkSettings,
                )
                SettingsRowItem(
                    icon = Icons.Rounded.Info,
                    title = "Обновления и о приложении",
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
