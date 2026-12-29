package com.aninya.app

import com.aninya.core.common.R as TextRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.ui.unit.dp
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DohProvider
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ProxyType

@Composable
private fun SettingsSubScreenScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = uiStrings.getString(TextRes.string.aninya_back))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
            }
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppearancePlayerSettingsScreen(
    state: AppShellUiState,
    onBack: () -> Unit,
    onToggleOled: (Boolean) -> Unit,
    onToggleDynamicPoster: (Boolean) -> Unit,
    onSelectAnime4k: (Anime4kPreset) -> Unit,
    onToggleAutoSkipOpening: (Boolean) -> Unit,
    onToggleAutoSkipEnding: (Boolean) -> Unit,
    onToggleAntiSpoiler: (Boolean) -> Unit = {},
    onSetWatchedThreshold: (Int) -> Unit = {},
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val prefs = state.userPreferences
    SettingsSubScreenScaffold(title = uiStrings.getString(TextRes.string.aninya_appearance_and_player), onBack = onBack) {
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
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(uiStrings.getString(TextRes.string.aninya_appearance), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(uiStrings.getString(TextRes.string.aninya_oled_dark_theme_09090d), style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    uiStrings.getString(TextRes.string.aninya_deep_black_background_for_amoled_displays),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = prefs.oledDarkMode, onCheckedChange = onToggleOled)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(uiStrings.getString(TextRes.string.aninya_use_poster_colors_79), style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    uiStrings.getString(TextRes.string.aninya_match_title_page_accents_to_the_cover),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = prefs.dynamicPosterTheme, onCheckedChange = onToggleDynamicPoster)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(uiStrings.getString(TextRes.string.aninya_spoiler_protection), style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    uiStrings.getString(TextRes.string.aninya_hide_titles_and_previews_of_unwatched_episodes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = prefs.antiSpoilerMode, onCheckedChange = onToggleAntiSpoiler)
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
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(uiStrings.getString(TextRes.string.aninya_libmpv_player_and_anime4k_v4), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_default_glsl_shader_preset_you_can_change),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Anime4kPreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = prefs.anime4kPreset == preset,
                                    onClick = { onSelectAnime4k(preset) },
                                    label = { Text(preset.displayName) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(uiStrings.getString(TextRes.string.aninya_skip_openings_automatically), style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = prefs.autoSkipOpening, onCheckedChange = onToggleAutoSkipOpening)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(uiStrings.getString(TextRes.string.aninya_skip_endings_automatically), style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = prefs.autoSkipEnding, onCheckedChange = onToggleAutoSkipEnding)
                        }
                        AdvancedPlaybackSettings(prefs)
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_mark_an_episode_as_watched_at, prefs.markWatchedThresholdPercent),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(75, 80, 85, 90, 95).forEach { pct ->
                                FilterChip(
                                    selected = prefs.markWatchedThresholdPercent == pct,
                                    onClick = { onSetWatchedThreshold(pct) },
                                    label = { Text("$pct%") },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NetworkSettingsScreen(
    state: AppShellUiState,
    onBack: () -> Unit,
    onSelectDoh: (DohProvider, String) -> Unit,
    onSaveProxy: (ProxyConfig) -> Unit,
    onProbeMirrors: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val net = state.networkSettings
    var customDohUrl by rememberSaveable(net.customDohUrl) { mutableStateOf(net.customDohUrl) }
    var proxyType by rememberSaveable(net.proxy.type) { mutableStateOf(net.proxy.type) }
    var proxyHost by rememberSaveable(net.proxy.host) { mutableStateOf(net.proxy.host) }
    var proxyPort by rememberSaveable(net.proxy.port) { mutableStateOf(net.proxy.port.toString()) }
    var proxyUsername by remember(net.proxy.username) { mutableStateOf(net.proxy.username) }
    val proxyPassword = remember(net.proxy.password) { TextFieldState(net.proxy.password) }
    var splitRouting by rememberSaveable(net.proxy.splitRoutingEnabled) { mutableStateOf(net.proxy.splitRoutingEnabled) }

    SettingsSubScreenScaffold(title = uiStrings.getString(TextRes.string.aninya_network_settings), onBack = onBack) {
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
                            Text(uiStrings.getString(TextRes.string.aninya_mirror_diagnostics), style = MaterialTheme.typography.titleMedium)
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
                                Text(uiStrings.getString(TextRes.string.aninya_check))
                            }
                        }

                        if (state.mirrorProbeResults.isEmpty()) {
                            Text(
                                text = uiStrings.getString(TextRes.string.aninya_check_aniliberty_shikimori_io_rip_one_and),
                                style = MaterialTheme.typography.bodySmall,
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
                                            text = if (res.reachable) uiStrings.getString(TextRes.string.aninya_http_ms, res.statusCode, res.latencyMs) else (res.error ?: uiStrings.getString(TextRes.string.aninya_unavailable)),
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
                            DohProvider.entries.forEach { provider ->
                                FilterChip(
                                    selected = net.dohProvider == provider,
                                    onClick = {
                                        onSelectDoh(
                                            provider,
                                            if (provider == DohProvider.CUSTOM) customDohUrl else "",
                                        )
                                    },
                                    label = { Text(provider.displayName) },
                                )
                            }
                        }
                        if (net.dohProvider == DohProvider.CUSTOM) {
                            OutlinedTextField(
                                value = customDohUrl,
                                onValueChange = { customDohUrl = it },
                                label = { Text(uiStrings.getString(TextRes.string.aninya_doh_server_https_url)) },
                                placeholder = { Text("https://dns.google/dns-query") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = { onSelectDoh(DohProvider.CUSTOM, customDohUrl.trim()) },
                                enabled = customDohUrl.trim().startsWith("https://"),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(uiStrings.getString(TextRes.string.aninya_save_doh_url))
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
                        Text(uiStrings.getString(TextRes.string.aninya_proxy_socks5_http_and_split_routing), style = MaterialTheme.typography.titleMedium)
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
                                    label = { Text(uiStrings.getString(TextRes.string.aninya_host)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(2f),
                                )
                                OutlinedTextField(
                                    value = proxyPort,
                                    onValueChange = { proxyPort = it.filter(Char::isDigit) },
                                    label = { Text(uiStrings.getString(TextRes.string.aninya_port)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = proxyUsername,
                                    onValueChange = { proxyUsername = it },
                                    label = { Text(uiStrings.getString(TextRes.string.aninya_username_optional)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedSecureTextField(
                                    state = proxyPassword,
                                    textObfuscationMode = TextObfuscationMode.Hidden,
                                    label = { Text(uiStrings.getString(TextRes.string.aninya_password_optional)) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(uiStrings.getString(TextRes.string.split_routing), style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        uiStrings.getString(TextRes.string.aninya_use_proxy_for_shikimori_and_mal_only),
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
                                        username = proxyUsername.trim(),
                                        password = proxyPassword.text.toString(),
                                        splitRoutingEnabled = splitRouting,
                                    ),
                                )
                            },
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(uiStrings.getString(TextRes.string.aninya_apply_proxy))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AboutUpdatesScreen(
    state: AppShellUiState,
    onBack: () -> Unit,
    onCheckForUpdates: (String?) -> Unit,
    onInstallUpdate: () -> Unit,
    onReopenOnboarding: () -> Unit = {},
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    val prefs = state.userPreferences
    val updater = state.updateState
    var updateRepoInput by rememberSaveable(prefs.githubUpdateRepo) {
        mutableStateOf(prefs.githubUpdateRepo.ifBlank { BuildConfig.GITHUB_UPDATE_REPO })
    }

    SettingsSubScreenScaffold(title = uiStrings.getString(TextRes.string.aninya_updates_and_about), onBack = onBack) {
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text("AniNya v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                                Text(
                                    text = uiStrings.getString(TextRes.string.aninya_version_build, if (BuildConfig.HAS_EXTENSIONS) "full (GitHub)" else "store (F-Droid / RuStore)", BuildConfig.VERSION_CODE),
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
                                label = { Text(uiStrings.getString(TextRes.string.aninya_github_repository_owner_repo)) },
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
                                    Text(uiStrings.getString(TextRes.string.aninya_check_for_updates))
                                }

                                if (updater.availableUpdate != null) {
                                    Button(
                                        onClick = onInstallUpdate,
                                        enabled = !updater.isDownloading,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(uiStrings.getString(TextRes.string.aninya_install, updater.availableUpdate.versionTag))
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
                                    uiStrings.getString(TextRes.string.aninya_installation_blocked_because_sha256sums_is_missing)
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
                                text = uiStrings.getString(TextRes.string.aninya_store_build_rustore_f_droid_updates_are),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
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
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(uiStrings.getString(TextRes.string.aninya_licenses_and_technologies), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_aninya_gnu_gpl_3_0_open_source),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onReopenOnboarding,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(uiStrings.getString(TextRes.string.aninya_show_introduction_again))
                        }
                    }
                }
            }
        }
    }
}
