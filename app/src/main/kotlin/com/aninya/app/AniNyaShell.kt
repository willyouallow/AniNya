package com.aninya.app

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aninya.core.designsystem.component.AniNyaBrandLogo
import com.aninya.core.designsystem.component.AniNyaWatchPillButton
import com.aninya.core.designsystem.component.NetworkShieldBadge
import com.aninya.core.designsystem.component.RatingPill
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DohProvider
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ProxyType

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
    onSelectDoh: (DohProvider, String) -> Unit,
    onSaveProxy: (ProxyConfig) -> Unit,
    onToggleOled: (Boolean) -> Unit,
    onToggleDynamicPoster: (Boolean) -> Unit,
    onSelectAnime4k: (Anime4kPreset) -> Unit,
    onProbeMirrors: () -> Unit,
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
                    .padding(horizontal = 16.dp, vertical = 12.dp),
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
                TopDestination.HOME -> HomeFoundationTab(
                    onOpenNetworkTools = {
                        currentTab = TopDestination.MORE
                        onProbeMirrors()
                    },
                )
                TopDestination.CATALOG -> SprintPlaceholderTab(
                    title = "Каталог и календарь онгоингов",
                    sprintTag = "Спринт 1",
                    description = "Гибридный поиск по AniLiberty API v3 + Shikimori GraphQL + AniList с кэшированием в Room и фильтрами по жанрам, сезонам и статусу.",
                )
                TopDestination.LIBRARY -> SprintPlaceholderTab(
                    title = "Списки, прогресс и импорт Anixart",
                    sprintTag = "Спринт 4",
                    description = "Offline-first библиотека («Смотрю», «В планах», «Просмотрено»), FTS-поиск, 2-way синк Shikimori и мастер миграции из Anixart.",
                )
                TopDestination.MORE -> MoreNetworkSettingsTab(
                    state = state,
                    onSelectDoh = onSelectDoh,
                    onSaveProxy = onSaveProxy,
                    onToggleOled = onToggleOled,
                    onToggleDynamicPoster = onToggleDynamicPoster,
                    onSelectAnime4k = onSelectAnime4k,
                    onProbeMirrors = onProbeMirrors,
                )
            }
        }
    }
}

@Composable
private fun HomeFoundationTab(
    onOpenNetworkTools: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFF2B1F4F),
                                Color(0xFF151226),
                                AniNyaTokens.OledBackground,
                            ),
                        ),
                    )
                    .padding(20.dp),
            ) {
                RatingPill(
                    score = "v0.1 · Sprint 0",
                    modifier = Modifier.align(Alignment.TopEnd),
                )
                Column(
                    modifier = Modifier.align(Alignment.BottomStart),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "AniNya готов к запуску",
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "Flavor: ${if (BuildConfig.HAS_EXTENSIONS) "FULL (Aniyomi Bridge)" else "STORE (чистое ядро)"} · OLED Material 3",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    AniNyaWatchPillButton(
                        text = "Проверить зеркала РФ",
                        onClick = onOpenNetworkTools,
                    )
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Фундамент Спринта 0 собран",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "• Multi-module Gradle + Convention Plugins\n" +
                            "• Room DB (6 таблиц + FTS4-индекс)\n" +
                            "• DataStore + Keystore AES-256-GCM\n" +
                            "• OkHttp 5 + DoH + SOCKS5/HTTP Split-Routing + Coil 3\n" +
                            "• Material 3 Expressive + DynamicPosterTheme",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SprintPlaceholderTab(
    title: String,
    sprintTag: String,
    description: String,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = sprintTag.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    onProbeMirrors: () -> Unit,
) {
    val net = state.networkSettings
    val prefs = state.userPreferences

    var proxyType by rememberSaveable(net.proxy.type) { mutableStateOf(net.proxy.type) }
    var proxyHost by rememberSaveable(net.proxy.host) { mutableStateOf(net.proxy.host) }
    var proxyPort by rememberSaveable(net.proxy.port) { mutableStateOf(net.proxy.port.toString()) }
    var splitRouting by rememberSaveable(net.proxy.splitRoutingEnabled) { mutableStateOf(net.proxy.splitRoutingEnabled) }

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
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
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
                }
            }
        }
    }
}
