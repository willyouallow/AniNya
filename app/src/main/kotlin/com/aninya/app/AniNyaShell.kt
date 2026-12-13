package com.aninya.app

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.aninya.core.designsystem.component.AniNyaBrandLogo
import com.aninya.core.designsystem.component.NetworkShieldBadge
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DohProvider
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ProxyType
import com.aninya.feature.catalog.CatalogScreen
import com.aninya.feature.details.DetailsScreen
import com.aninya.feature.downloads.DownloadsScreen
import com.aninya.feature.extensions.ExtensionsScreen
import com.aninya.feature.home.HomeScreen
import com.aninya.feature.library.LibraryScreen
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
)

@Serializable
private data object ExtensionsRoute

@Serializable
private data object SyncBackupRoute

@Serializable
private data object DownloadsRoute

private enum class TopDestination(
    val label: String,
    val icon: ImageVector,
) {
    HOME("Главная", Icons.Rounded.Home),
    CATALOG("Каталог", Icons.Rounded.Explore),
    LIBRARY("Списки", Icons.Rounded.Bookmark),
    MORE("Ещё", Icons.Rounded.Menu),
}

@Composable
fun AniNyaShell(
    state: AppShellUiState,
    isInPictureInPicture: Boolean,
    pendingOAuthCode: String? = null,
    onConsumeOAuthCode: () -> Unit = {},
    pendingWatchLink: PendingWatchDeepLink? = null,
    onConsumeWatchLink: () -> Unit = {},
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
) {
    val navController = rememberNavController()

    LaunchedEffect(pendingOAuthCode) {
        if (!pendingOAuthCode.isNullOrBlank()) {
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
                ),
            ) {
                launchSingleTop = true
            }
            onConsumeWatchLink()
        }
    }

    NavHost(
        navController = navController,
        startDestination = MainTabsRoute,
    ) {
        composable<MainTabsRoute> {
            MainTabsScaffold(
                state = state,
                onSelectDoh = onSelectDoh,
                onSaveProxy = onSaveProxy,
                onToggleOled = onToggleOled,
                onToggleDynamicPoster = onToggleDynamicPoster,
                onSelectAnime4k = onSelectAnime4k,
                onToggleAutoSkipOpening = onToggleAutoSkipOpening,
                onToggleAutoSkipEnding = onToggleAutoSkipEnding,
                onProbeMirrors = onProbeMirrors,
                onCheckForUpdates = onCheckForUpdates,
                onInstallUpdate = onInstallUpdate,
                onOpenDetails = { animeId -> navController.navigate(DetailsRoute(animeId)) },
                onOpenPlayer = { animeId, ep -> navController.navigate(PlayerRoute(animeId, ep)) },
                onOpenExtensions = { navController.navigate(ExtensionsRoute) },
                onOpenSyncBackup = { navController.navigate(SyncBackupRoute) },
                onOpenDownloads = { navController.navigate(DownloadsRoute) },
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
            )
        }
        composable<PlayerRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<PlayerRoute>()
            PlayerScreen(
                animeId = route.animeId,
                episodeNumber = route.episodeNumber,
                providerId = route.providerId,
                voiceover = route.voiceover,
                onBack = { navController.popBackStack() },
                isInPictureInPicture = isInPictureInPicture,
                onRegisterUserLeaveHint = onRegisterUserLeaveHint,
            )
        }
        composable<ExtensionsRoute> {
            ExtensionsScreen(onBack = { navController.popBackStack() })
        }
        composable<SyncBackupRoute> {
            SyncAndBackupScreen(
                onBack = { navController.popBackStack() },
                pendingOAuthCode = pendingOAuthCode,
                onConsumeOAuthCode = onConsumeOAuthCode,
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
    }
}

@Composable
private fun MainTabsScaffold(
    state: AppShellUiState,
    onSelectDoh: (DohProvider, String) -> Unit,
    onSaveProxy: (ProxyConfig) -> Unit,
    onToggleOled: (Boolean) -> Unit,
    onToggleDynamicPoster: (Boolean) -> Unit,
    onSelectAnime4k: (Anime4kPreset) -> Unit,
    onToggleAutoSkipOpening: (Boolean) -> Unit,
    onToggleAutoSkipEnding: (Boolean) -> Unit,
    onProbeMirrors: () -> Unit,
    onCheckForUpdates: (String?) -> Unit,
    onInstallUpdate: () -> Unit,
    onOpenDetails: (String) -> Unit,
    onOpenPlayer: (String, Int) -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenSyncBackup: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    var currentTab by rememberSaveable { mutableStateOf(TopDestination.HOME) }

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
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AniNyaBrandLogo()
                NetworkShieldBadge(
                    label = shieldLabel,
                    active = shieldActive,
                    onClick = { currentTab = TopDestination.MORE },
                )
            }

            when (currentTab) {
                TopDestination.HOME -> HomeScreen(
                    onAnimeClick = onOpenDetails,
                    onContinueClick = onOpenPlayer,
                    onOpenCatalog = { currentTab = TopDestination.CATALOG },
                )
                TopDestination.CATALOG -> CatalogScreen(
                    onAnimeClick = onOpenDetails,
                )
                TopDestination.LIBRARY -> LibraryScreen(
                    onAnimeClick = onOpenDetails,
                    onOpenSyncAndBackup = onOpenSyncBackup,
                    onOpenDownloads = onOpenDownloads,
                )
                TopDestination.MORE -> MoreNetworkSettingsTab(
                    state = state,
                    onSelectDoh = onSelectDoh,
                    onSaveProxy = onSaveProxy,
                    onToggleOled = onToggleOled,
                    onToggleDynamicPoster = onToggleDynamicPoster,
                    onSelectAnime4k = onSelectAnime4k,
                    onToggleAutoSkipOpening = onToggleAutoSkipOpening,
                    onToggleAutoSkipEnding = onToggleAutoSkipEnding,
                    onProbeMirrors = onProbeMirrors,
                    onCheckForUpdates = onCheckForUpdates,
                    onInstallUpdate = onInstallUpdate,
                    onOpenExtensions = onOpenExtensions,
                    onOpenSyncBackup = onOpenSyncBackup,
                    onOpenDownloads = onOpenDownloads,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoreNetworkSettingsTab(
    state: AppShellUiState,
    onSelectDoh: (DohProvider, String) -> Unit,
    onSaveProxy: (ProxyConfig) -> Unit,
    onToggleOled: (Boolean) -> Unit,
    onToggleDynamicPoster: (Boolean) -> Unit,
    onSelectAnime4k: (Anime4kPreset) -> Unit,
    onToggleAutoSkipOpening: (Boolean) -> Unit,
    onToggleAutoSkipEnding: (Boolean) -> Unit,
    onProbeMirrors: () -> Unit,
    onCheckForUpdates: (String?) -> Unit,
    onInstallUpdate: () -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenSyncBackup: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val net = state.networkSettings
    val prefs = state.userPreferences

    var proxyType by rememberSaveable(net.proxy.type) { mutableStateOf(net.proxy.type) }
    var proxyHost by rememberSaveable(net.proxy.host) { mutableStateOf(net.proxy.host) }
    var proxyPort by rememberSaveable(net.proxy.port) { mutableStateOf(net.proxy.port.toString()) }
    var splitRouting by rememberSaveable(net.proxy.splitRoutingEnabled) { mutableStateOf(net.proxy.splitRoutingEnabled) }
    var updateRepoInput by rememberSaveable(prefs.githubUpdateRepo) {
        mutableStateOf(prefs.githubUpdateRepo.ifBlank { BuildConfig.GITHUB_UPDATE_REPO })
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenDownloads() }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Загрузки и Уведомления",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = "Офлайн-серии (HLS → MKV), Smart Auto-Download и пуши строго по любимой студии",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = onOpenDownloads, shape = RoundedCornerShape(999.dp)) {
                        Text("Открыть")
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenSyncBackup() }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Shikimori, Импорт Anixart и Бекапы",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = "OAuth 2.0 и 2-Way Sync, перенос списков из Anixart JSON, локальный и WebDAV бекап",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = onOpenSyncBackup, shape = RoundedCornerShape(999.dp)) {
                        Text("Открыть")
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenExtensions() }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (BuildConfig.HAS_EXTENSIONS) "Расширения Aniyomi и озвучки" else "Приоритет студий озвучки",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = if (BuildConfig.HAS_EXTENSIONS) {
                                "Пользовательские репозитории (index.min.json), проверка SHA-256 подписей и порядок студий"
                            } else {
                                "Настройка приоритета любимых студий озвучки"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = onOpenExtensions, shape = RoundedCornerShape(999.dp)) {
                        Text("Открыть")
                    }
                }
            }
        }

        item {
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
                        Text("Диагностика зеркал", style = MaterialTheme.typography.titleMedium)
                        Button(
                            onClick = onProbeMirrors,
                            enabled = !state.isProbingMirrors,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            if (state.isProbingMirrors) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Проверить")
                        }
                    }

                    if (state.mirrorProbeResults.isEmpty()) {
                        Text(
                            text = "Нажми «Проверить», чтобы протестировать доступность AniLiberty, Shikimori (.io / .rip) и AniList через текущий DoH и прокси.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        state.mirrorProbeResults.forEach { res ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = if (res.reachable) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (res.reachable) AniNyaTokens.SuccessGreen else AniNyaTokens.ErrorRed,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column {
                                    Text(res.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = if (res.reachable) "HTTP ${res.statusCode} · ${res.latencyMs} мс" else (res.error ?: "Недоступно"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("DNS-over-HTTPS (DoH)", style = MaterialTheme.typography.titleMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            DohProvider.SYSTEM,
                            DohProvider.CLOUDFLARE,
                            DohProvider.QUAD9,
                            DohProvider.ADGUARD,
                        ).forEach { provider ->
                            FilterChip(
                                selected = net.dohProvider == provider,
                                onClick = { onSelectDoh(provider, "") },
                                label = { Text(provider.displayName) },
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Прокси (SOCKS5 / HTTP) + Split-Routing", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProxyType.entries.forEach { type ->
                            FilterChip(
                                selected = proxyType == type,
                                onClick = { proxyType = type },
                                label = { Text(type.name) },
                            )
                        }
                    }
                    if (proxyType != ProxyType.DIRECT) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = proxyHost,
                                onValueChange = { proxyHost = it },
                                label = { Text("Хост") },
                                singleLine = true,
                                modifier = Modifier.weight(2f),
                            )
                            OutlinedTextField(
                                value = proxyPort,
                                onValueChange = { proxyPort = it.filter(Char::isDigit) },
                                label = { Text("Порт") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Split-Routing", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Проксировать только Shikimori/MAL, видео напрямую",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = splitRouting, onCheckedChange = { splitRouting = it })
                        }
                    }
                    Button(
                        onClick = {
                            onSaveProxy(
                                net.proxy.copy(
                                    type = proxyType,
                                    host = proxyHost.trim(),
                                    port = proxyPort.toIntOrNull()?.coerceIn(1, 65535) ?: 1080,
                                    splitRoutingEnabled = splitRouting,
                                ),
                            )
                        },
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("Применить прокси")
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Оформление и Anime4K", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Чистая OLED-тема (#09090D)", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = prefs.oledDarkMode, onCheckedChange = onToggleOled)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Динамические цвета от постера", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = prefs.dynamicPosterTheme, onCheckedChange = onToggleDynamicPoster)
                    }
                    Text("Пресет шейдеров Anime4K (libmpv)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Anime4kPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = prefs.anime4kPreset == preset,
                                onClick = { onSelectAnime4k(preset) },
                                label = { Text(preset.badge) },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Автопропуск опенингов (OP)", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = prefs.autoSkipOpening, onCheckedChange = onToggleAutoSkipOpening)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Автопропуск эндингов (ED)", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = prefs.autoSkipEnding, onCheckedChange = onToggleAutoSkipEnding)
                    }
                }
            }
        }

        item {
            val updater = state.updateState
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
                            Text("Обновления и о приложении", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "AniNya v${BuildConfig.VERSION_NAME} (${if (BuildConfig.HAS_EXTENSIONS) "full" else "store"}) · GPL-3.0",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }

                    if (updater.isSupported) {
                        OutlinedTextField(
                            value = updateRepoInput,
                            onValueChange = { updateRepoInput = it },
                            label = { Text("GitHub-репозиторий (owner/repo)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onCheckForUpdates(updateRepoInput) },
                                enabled = !updater.isChecking && !updater.isDownloading,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                if (updater.isChecking) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    Spacer(Modifier.size(6.dp))
                                }
                                Text("Проверить обновления")
                            }

                            if (updater.availableUpdate != null) {
                                Button(
                                    onClick = onInstallUpdate,
                                    enabled = !updater.isDownloading,
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("Установить ${updater.availableUpdate.versionTag}")
                                }
                            }
                        }

                        if (updater.isDownloading) {
                            LinearProgressIndicator(
                                progress = { updater.downloadProgress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        updater.availableUpdate?.let { info ->
                            val shaBadge = if (!info.expectedSha256.isNullOrBlank()) {
                                "SHA-256: ${info.expectedSha256.take(12)}..."
                            } else {
                                "Без SHA256SUMS в релизе"
                            }
                            Text(
                                text = "${info.releaseName} · $shaBadge",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (info.changelog.isNotBlank()) {
                                Text(
                                    text = info.changelog.take(400),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        updater.statusMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Text(
                            text = "Сборка для магазинов приложений (RuStore / F-Droid). Обновления доставляются через магазин.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
