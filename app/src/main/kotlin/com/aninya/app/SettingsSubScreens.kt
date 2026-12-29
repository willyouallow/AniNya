package com.aninya.app

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aninya.core.common.AppDiagnosticsLog
import com.aninya.core.designsystem.theme.AniNyaTokens
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.DohProvider
import com.aninya.core.model.HwDecMode
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ProxyType
import com.aninya.core.model.ThemeMode
import com.aninya.core.model.ThemePalette
import java.net.URI
import kotlin.math.roundToInt

private fun paletteSwatchColor(palette: ThemePalette): Color = when (palette) {
    ThemePalette.LAVENDER -> Color(0xFFC4B5FD)
    ThemePalette.SAKURA -> Color(0xFFF9A8D4)
    ThemePalette.CATPPUCCIN -> Color(0xFFCBA6F7)
    ThemePalette.NORD -> Color(0xFF88C0D0)
    ThemePalette.CRIMSON -> Color(0xFFFDA4AF)
}

private fun isValidHttpsDohUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("https://", ignoreCase = true) || trimmed.length > 512) {
        return false
    }
    return runCatching {
        val uri = URI(trimmed)
        uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.host.contains('.') &&
            !trimmed.any { it.isWhitespace() }
    }.getOrDefault(false)
}

@Composable
private fun SettingsSubScreenScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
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
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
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

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppearancePlayerSettingsScreen(
    state: AppShellUiState,
    onBack: () -> Unit,
    onToggleOled: (Boolean) -> Unit,
    onToggleTrueAmoledBlack: (Boolean) -> Unit,
    onSelectThemePalette: (ThemePalette) -> Unit,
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
    onToggleDeband: (Boolean) -> Unit,
    onSetAudioBoostPercent: (Int) -> Unit,
    onToggleNightAudioMode: (Boolean) -> Unit,
    onToggleBackgroundAudio: (Boolean) -> Unit,
    onToggleHideFillers: (Boolean) -> Unit,
    onToggleAutoSkipOpening: (Boolean) -> Unit,
    onToggleAutoSkipEnding: (Boolean) -> Unit,
    onToggleAntiSpoiler: (Boolean) -> Unit = {},
    onSetWatchedThreshold: (Int) -> Unit = {},
    onToggleIncognitoMode: (Boolean) -> Unit = {},
    onToggleAppLock: (Boolean) -> Unit = {},
    onToggleHideRecentPreview: (Boolean) -> Unit = {},
) {
    val prefs = state.userPreferences
    val context = LocalContext.current
    val isDeviceSecure = remember(context) {
        runCatching {
            context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        }.getOrDefault(false)
    }

    SettingsSubScreenScaffold(title = "Оформление и плеер", onBack = onBack) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "appearance") {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Внешний вид",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = "Режим темы",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ThemeMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = prefs.themeMode == mode,
                                    onClick = { onSelectThemeMode(mode) },
                                    label = { Text(mode.displayName) },
                                )
                            }
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            SettingsToggleRow(
                                title = "Material You (цвета обоев)",
                                subtitle = "Использовать динамическую системную палитру Android 12+",
                                checked = prefs.dynamicSystemColor,
                                onCheckedChange = onToggleDynamicSystemColor,
                            )
                        }
                        Text(
                            text = "Цветовая палитра акцентов",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ThemePalette.entries.forEach { palette ->
                                val swatch = paletteSwatchColor(palette)
                                FilterChip(
                                    selected = prefs.themePalette == palette,
                                    onClick = { onSelectThemePalette(palette) },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .clip(CircleShape)
                                                .background(swatch)
                                                .border(
                                                    width = 1.dp,
                                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                                                    shape = CircleShape,
                                                ),
                                        )
                                    },
                                    label = { Text(palette.displayName) },
                                )
                            }
                        }
                        SettingsToggleRow(
                            title = "Тёмная OLED-тема (#09090D)",
                            subtitle = "Глубокий тёмный фон для комфортного просмотра",
                            checked = prefs.oledDarkMode,
                            onCheckedChange = onToggleOled,
                        )
                        SettingsToggleRow(
                            title = "True #000000 AMOLED",
                            subtitle = "Абсолютно чёрный фон #000000 для максимальной экономии OLED",
                            checked = prefs.trueAmoledBlack && prefs.oledDarkMode,
                            onCheckedChange = onToggleTrueAmoledBlack,
                        )
                        SettingsToggleRow(
                            title = "Динамические цвета от постера",
                            subtitle = "Акценты карточки тайтла подстраиваются под обложку",
                            checked = prefs.dynamicPosterTheme,
                            onCheckedChange = onToggleDynamicPoster,
                        )
                        SettingsToggleRow(
                            title = "Анти-спойлер режим",
                            subtitle = "Скрывать названия и превью ещё не просмотренных серий",
                            checked = prefs.antiSpoilerMode,
                            onCheckedChange = onToggleAntiSpoiler,
                        )
                        SettingsToggleRow(
                            title = "Офлайн-режим",
                            subtitle = "Быстрый доступ к скачанным сериям и локальным папкам без сети",
                            checked = prefs.offlineMode,
                            onCheckedChange = onToggleOfflineMode,
                        )
                    }
                }
            }

            item(key = "privacy") {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                "Приватность и безопасность",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                        SettingsToggleRow(
                            title = "Режим Инкогнито",
                            subtitle = "Не сохранять историю просмотров и локальный прогресс серий",
                            checked = prefs.incognitoMode,
                            onCheckedChange = onToggleIncognitoMode,
                        )
                        SettingsToggleRow(
                            title = "Блокировка приложения (PIN/Биометрия)",
                            subtitle = if (isDeviceSecure) {
                                "Запрашивать системный PIN, графический ключ или биометрию при запуске и возврате"
                            } else {
                                "На устройстве не задан экран блокировки — защита активируется после настройки PIN/биометрии в системе"
                            },
                            checked = prefs.appLockEnabled,
                            onCheckedChange = onToggleAppLock,
                        )
                        SettingsToggleRow(
                            title = "Скрывать экран в Недавних (FLAG_SECURE)",
                            subtitle = "Скрывает содержимое AniNya в списке недавних приложений и блокирует скриншоты",
                            checked = prefs.hideRecentPreview,
                            onCheckedChange = onToggleHideRecentPreview,
                        )
                    }
                }
            }

            item(key = "player") {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "Плеер libmpv и Anime4K v4",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = "Пресет GLSL-шейдеров по умолчанию (можно менять на лету во время просмотра)",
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
                        Text(
                            text = "Аппаратное декодирование (hwdec)",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            HwDecMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = prefs.hwDecMode == mode,
                                    onClick = { onSelectHwDecMode(mode) },
                                    label = { Text(mode.displayName) },
                                )
                            }
                        }
                        SettingsToggleRow(
                            title = "Дебандинг (Deband)",
                            subtitle = "Убирает ступеньки градиентов в тёмных сценах (libmpv)",
                            checked = prefs.debandEnabled,
                            onCheckedChange = onToggleDeband,
                        )
                        SettingsToggleRow(
                            title = "Автопереход к следующей серии",
                            subtitle = "Показывать таймер обратного отсчёта в конце серии с кнопками «Отмена» и «Сейчас»",
                            checked = prefs.autoNextEpisode,
                            onCheckedChange = onToggleAutoNextEpisode,
                        )
                        if (prefs.autoNextEpisode) {
                            Text(
                                text = if (prefs.autoplayNextEpisode) "Без таймера" else "Таймер автоперехода: ${prefs.autoNextCountdownSec} сек.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(0, 3, 5, 8, 10).forEach { sec ->
                                    FilterChip(
                                        selected = (if (prefs.autoplayNextEpisode) 0 else prefs.autoNextCountdownSec) == sec,
                                        onClick = { onSetAutoNextCountdownSec(sec) },
                                        label = { Text("${sec}с") },
                                    )
                                }
                            }
                        }
                        Text(
                            text = "Шаг перемотки двойным тапом: ${prefs.doubleTapSeekSec} сек.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(5, 10, 15, 30, 60).forEach { sec ->
                                FilterChip(
                                    selected = prefs.doubleTapSeekSec == sec,
                                    onClick = { onSetDoubleTapSeekSec(sec) },
                                    label = { Text("${sec}с") },
                                )
                            }
                        }
                        AdvancedPlaybackSettings(prefs)
                        Text(
                            text = "Скорость при удержании экрана: ${prefs.holdPlaybackSpeed}x",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(1.5f, 2.0f, 2.5f, 3.0f).forEach { spd ->
                                FilterChip(
                                    selected = kotlin.math.abs(prefs.holdPlaybackSpeed - spd) < 0.05f,
                                    onClick = { onSetHoldPlaybackSpeed(spd) },
                                    label = { Text("${spd}x") },
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Усиление звука (Audio Boost)", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "${prefs.audioBoostPercent}%",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Slider(
                                value = prefs.audioBoostPercent.coerceIn(100, 200).toFloat(),
                                onValueChange = { raw ->
                                    val snapped = ((raw / 10f).roundToInt() * 10).coerceIn(100, 200)
                                    if (snapped != prefs.audioBoostPercent) {
                                        onSetAudioBoostPercent(snapped)
                                    }
                                },
                                valueRange = 100f..200f,
                                steps = 9,
                            )
                        }
                        SettingsToggleRow(
                            title = "Ночной режим звука (Night Audio)",
                            subtitle = "Компрессия динамического диапазона: речь громче, взрывы тише",
                            checked = prefs.nightAudioMode,
                            onCheckedChange = onToggleNightAudioMode,
                        )
                        SettingsToggleRow(
                            title = "Фоновый звук (Background Audio)",
                            subtitle = "Продолжать воспроизведение аудио при сворачивании плеера",
                            checked = prefs.backgroundAudioEnabled,
                            onCheckedChange = onToggleBackgroundAudio,
                        )
                        SettingsToggleRow(
                            title = "Скрывать филлеры",
                            subtitle = "Отфильтровывать филлерные эпизоды в списке серий по умолчанию",
                            checked = prefs.hideFillers,
                            onCheckedChange = onToggleHideFillers,
                        )
                        SettingsToggleRow(
                            title = "Автопропуск опенингов (OP)",
                            checked = prefs.autoSkipOpening,
                            onCheckedChange = onToggleAutoSkipOpening,
                        )
                        SettingsToggleRow(
                            title = "Автопропуск эндингов (ED)",
                            checked = prefs.autoSkipEnding,
                            onCheckedChange = onToggleAutoSkipEnding,
                        )
                        Text(
                            text = "Порог авто-отметки серии просмотренной: ${prefs.markWatchedThresholdPercent}%",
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
    val net = state.networkSettings
    var customDohUrl by rememberSaveable { mutableStateOf(net.customDohUrl) }
    LaunchedEffect(net.customDohUrl) {
        if (customDohUrl.isBlank() && net.customDohUrl.isNotBlank()) {
            customDohUrl = net.customDohUrl
        }
    }
    val customDohValid = isValidHttpsDohUrl(customDohUrl)
    val showCustomDohError = customDohUrl.isNotBlank() && !customDohValid

    var proxyType by rememberSaveable(net.proxy.type) { mutableStateOf(net.proxy.type) }
    var proxyHost by rememberSaveable(net.proxy.host) { mutableStateOf(net.proxy.host) }
    var proxyPort by rememberSaveable(net.proxy.port) { mutableStateOf(net.proxy.port.toString()) }
    var proxyUsername by rememberSaveable(net.proxy.username) { mutableStateOf(net.proxy.username) }
    var proxyPassword by rememberSaveable(net.proxy.password) { mutableStateOf(net.proxy.password) }
    var splitRouting by rememberSaveable(net.proxy.splitRoutingEnabled) { mutableStateOf(net.proxy.splitRoutingEnabled) }

    SettingsSubScreenScaffold(title = "Сеть и обход блокировок", onBack = onBack) {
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
                                text = "Проверьте доступность зеркал через текущие DoH и прокси:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = buildString {
                                    appendLine("• AniLiberty: ${net.mirrors.anilibertyBaseUrl}")
                                    appendLine("• Shikimori: ${net.mirrors.shikimoriMirrors.joinToString(", ")}")
                                    append("• AniList: ${net.mirrors.anilistGraphQlUrl}")
                                },
                                style = MaterialTheme.typography.labelSmall,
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
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = res.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = res.url,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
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
                            DohProvider.entries.forEach { provider ->
                                FilterChip(
                                    selected = net.dohProvider == provider,
                                    onClick = {
                                        // Сохраняем введённый customDohUrl при переключении между пресетами.
                                        val preservedCustom = if (customDohValid) {
                                            customDohUrl.trim()
                                        } else {
                                            net.customDohUrl
                                        }
                                        onSelectDoh(provider, preservedCustom)
                                    },
                                    label = { Text(provider.displayName) },
                                )
                            }
                        }
                        if (net.dohProvider == DohProvider.CUSTOM) {
                            OutlinedTextField(
                                value = customDohUrl,
                                onValueChange = { customDohUrl = it },
                                label = { Text("HTTPS URL DoH-сервера") },
                                placeholder = { Text("https://dns.google/dns-query") },
                                singleLine = true,
                                isError = showCustomDohError,
                                supportingText = {
                                    Text(
                                        text = if (showCustomDohError) {
                                            "URL должен начинаться с https:// и содержать корректный домен"
                                        } else {
                                            "Например: https://dns.google/dns-query"
                                        },
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = { onSelectDoh(DohProvider.CUSTOM, customDohUrl.trim()) },
                                enabled = customDohValid,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text("Сохранить DoH URL")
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
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = proxyUsername,
                                    onValueChange = { proxyUsername = it },
                                    label = { Text("Логин (опц.)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    value = proxyPassword,
                                    onValueChange = { proxyPassword = it },
                                    label = { Text("Пароль (опц.)") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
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
                                        username = proxyUsername.trim(),
                                        password = proxyPassword,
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
        }
    }
}

@Composable
internal fun AboutUpdatesScreen(
    state: AppShellUiState,
    onBack: () -> Unit,
    onCheckForUpdates: (String?) -> Unit,
    onInstallUpdate: () -> Unit,
    onCancelUpdateDownload: () -> Unit = {},
    onReopenOnboarding: () -> Unit = {},
) {
    val prefs = state.userPreferences
    val updater = state.updateState
    var updateRepoInput by rememberSaveable(prefs.githubUpdateRepo) {
        mutableStateOf(prefs.githubUpdateRepo.ifBlank { BuildConfig.GITHUB_UPDATE_REPO })
    }

    SettingsSubScreenScaffold(title = "Обновления и о приложении", onBack = onBack) {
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
                                Text(
                                    "AniNya v${BuildConfig.VERSION_NAME}",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                )
                                Text(
                                    text = "Сборка: ${if (BuildConfig.HAS_EXTENSIONS) "full (GitHub)" else "store (F-Droid / RuStore)"} · Build ${BuildConfig.VERSION_CODE}",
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
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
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

                                if (updater.availableUpdate != null && !updater.isDownloading) {
                                    Button(
                                        onClick = onInstallUpdate,
                                        enabled = !updater.availableUpdate.expectedSha256.isNullOrBlank(),
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text("Установить ${updater.availableUpdate.versionTag}")
                                    }
                                }

                                if (updater.isDownloading) {
                                    TextButton(onClick = onCancelUpdateDownload) {
                                        Text("Отменить")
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
                                    "Без SHA256SUMS в релизе (установка заблокирована)"
                                }
                                Text(
                                    text = "${info.releaseName} · $shaBadge",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                if (info.releaseNotes.isNotBlank()) {
                                    Text(
                                        text = "Что нового:\n${info.releaseNotes.take(800)}",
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

            item(key = "diagnostics_logs") {
                val context = LocalContext.current
                val logEntries by AppDiagnosticsLog.entries.collectAsStateWithLifecycle()
                val recentPreview = remember(logEntries) {
                    logEntries.takeLast(12).joinToString("\n") { entry ->
                        "[${entry.level}] ${entry.tag}: ${entry.message}"
                    }
                }
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                Icons.Rounded.BugReport,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "Диагностика и логи (${logEntries.size})",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                        Text(
                            text = "События плеера libmpv, загрузок, TorrServe и авто-бэкапа. Токены и пароли автоматически скрываются.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (recentPreview.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = recentPreview,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(10.dp),
                                    maxLines = 12,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Text(
                                text = "Журнал пуст — ошибок не зафиксировано.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val exported = AppDiagnosticsLog.exportText()
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("AniNya Diagnostics", exported))
                                    Toast.makeText(context, "Лог скопирован в буфер", Toast.LENGTH_SHORT).show()
                                },
                                enabled = logEntries.isNotEmpty(),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Скопировать лог")
                            }
                            OutlinedButton(
                                onClick = { AppDiagnosticsLog.clear() },
                                enabled = logEntries.isNotEmpty(),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Очистить")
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
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Лицензии и стек",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = "• AniNya — GNU GPL-3.0 (open-source)\n• Плеер — libmpv (16 KB aligned)\n• Апскейл — Anime4K v4 (MIT)\n• Каталог — Shikimori GraphQL, AniLiberty API, AniList, trace.moe",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onReopenOnboarding,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text("Пройти знакомство заново")
                        }
                    }
                }
            }
        }
    }
}
