package com.aninya.feature.player

import android.content.ClipData
import android.content.ClipboardManager
import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.model.episodeLabel
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.aninya.core.model.Episode
import com.aninya.core.player.CastServerState
import com.aninya.core.player.DlnaDevice
import com.aninya.core.player.PlayerState
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.roundToInt

enum class SleepTimerOption(
    private val labelRes: Int,
    val minutes: Int?,
) {
    OFF(TextRes.string.aninya_off, null),
    END_OF_EPISODE(TextRes.string.aninya_after_this_episode, null),
    MIN_15(TextRes.string.aninya_15_min, 15),
    MIN_30(TextRes.string.aninya_30_min, 30),
    MIN_45(TextRes.string.aninya_45_min, 45),
    MIN_60(TextRes.string.aninya_60_min, 60);

    val label: String get() = appText(labelRes)
}

internal data class ScreenshotSaveResult(
    val shareUri: Uri?,
    val savedToGallery: Boolean,
)

private val DELAY_MS_DELTAS = listOf(-500, -100, 0, 100, 500)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepTimerDialog(
    selected: SleepTimerOption,
    remainingSec: Int?,
    onSelect: (SleepTimerOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xEB12121A),
            contentColor = Color.White,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_sleep_timer),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_close), tint = Color.White)
                    }
                }

                if (selected != SleepTimerOption.OFF) {
                    val statusText = when {
                        selected == SleepTimerOption.END_OF_EPISODE -> uiStrings.getString(TextRes.string.aninya_pause_when_the_current_episode_ends)
                        remainingSec != null -> {
                            val m = remainingSec / 60
                            val s = remainingSec % 60
                            uiStrings.getString(TextRes.string.aninya_remaining_02d_02d).format(m, s)
                        }
                        else -> ""
                    }
                    if (statusText.isNotBlank()) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SleepTimerOption.entries.forEach { opt ->
                        FilterChip(
                            selected = selected == opt,
                            onClick = {
                                onSelect(opt)
                                onDismiss()
                            },
                            label = { Text(opt.label) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ScreenshotCaptureDialog(
    onCaptureClean: () -> Unit,
    onCaptureWithSubtitles: () -> Unit,
    onDismiss: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xEB12121A),
            contentColor = Color.White,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = uiStrings.getString(TextRes.string.aninya_frame_capture_libmpv),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_close), tint = Color.White)
                    }
                }

                Text(
                    text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        "Делает чистый кадр исходного видео без кнопок и интерфейса — сохраняется в Pictures/AniNya."
                    } else {
                        "Делает чистый кадр исходного видео без кнопок и интерфейса — доступен для сохранения через «Поделиться»."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xBBFFFFFF),
                )

                Button(
                    onClick = {
                        onDismiss()
                        onCaptureClean()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(uiStrings.getString(TextRes.string.aninya_frame_without_subtitles))
                }
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        onCaptureWithSubtitles()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(uiStrings.getString(TextRes.string.aninya_frame_with_subtitles))
                }
            }
        }
    }
}

@Composable
internal fun PlayerEpisodesDialog(
    episodes: List<Episode>,
    currentEpisodeNumber: Int?,
    onSelectEpisode: (Episode) -> Unit,
    onDismiss: () -> Unit,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xEB12121A),
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_choose_episode, episodes.size),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_close), tint = Color.White)
                    }
                }

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 68.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(episodes, key = { it.number }) { ep ->
                        val isCurrent = ep.number == currentEpisodeNumber
                        Surface(
                            onClick = {
                                onDismiss()
                                onSelectEpisode(ep)
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) MaterialTheme.colorScheme.primary else Color(0x28FFFFFF),
                        ) {
                            Text(
                                text = ep.number.episodeLabel(),
                                color = if (isCurrent) MaterialTheme.colorScheme.onPrimary else Color.White,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Диалог расширенных настроек **Player Pro**:
 * Audio Boost (100–200%), Ночной режим звука, Deband, Фоновый звук, Color EQ,
 * задержка субтитров и аудио (±ms), масштаб шрифта субтитров (60–200%), двойные субтитры (secondary-sid),
 * покадровый просмотр, список MKV-глав и сохранение настроек для текущего аниме.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerProDialog(
    playerState: PlayerState,
    backgroundAudioEnabled: Boolean,
    statsOverlayVisible: Boolean,
    isLocalVideo: Boolean,
    hasAnimeOverride: Boolean,
    onAudioBoostChange: (Int) -> Unit,
    onAudioBoostCommit: (Int) -> Unit,
    onNightAudioToggle: (Boolean) -> Unit,
    onDebandToggle: (Boolean) -> Unit,
    onHwDecModeSelect: (com.aninya.core.model.HwDecMode) -> Unit,
    onBackgroundAudioToggle: (Boolean) -> Unit,
    onToggleStatsOverlay: (Boolean) -> Unit,
    onSetAbLoopA: () -> Unit,
    onSetAbLoopB: () -> Unit,
    onClearAbLoop: () -> Unit,
    onColorEqChange: (brightness: Int, contrast: Int, saturation: Int, gamma: Int) -> Unit,
    onSubDelayMsChange: (Int) -> Unit,
    onAudioDelayMsChange: (Int) -> Unit,
    onSubFontScaleChange: (Float) -> Unit,
    onSubFontScaleCommit: (Float) -> Unit,
    onSubPosPercentChange: (Int) -> Unit,
    onSubPosPercentCommit: (Int) -> Unit,
    onSubAssOverrideSelect: (com.aninya.core.model.SubAssOverrideMode) -> Unit,
    onSubBackgroundBoxToggle: (Boolean) -> Unit,
    onSelectSecondarySubtitle: (Int?) -> Unit,
    onFrameStep: (forward: Boolean) -> Unit,
    onSeekToChapter: (Int) -> Unit,
    onSaveAnimeOverride: () -> Unit,
    onClearAnimeOverride: () -> Unit,
    onDismiss: () -> Unit,
) {
    var localBoost by remember(playerState.audioBoostPercent) { mutableStateOf(playerState.audioBoostPercent.toFloat()) }
    var localSubScale by remember(playerState.subtitleScale) { mutableStateOf(playerState.subtitleScale.coerceIn(0.6f, 2.0f)) }
    var localSubPos by remember(playerState.subPosPercent) { mutableStateOf(playerState.subPosPercent.coerceIn(50, 100).toFloat()) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xF012121A),
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp),
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Equalizer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Player Pro",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Закрыть", tint = Color.White)
                    }
                }

                // === Декодер и Диагностика ===
                Text("Декодер (hwdec) и диагностика", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    com.aninya.core.model.HwDecMode.entries.forEach { mode ->
                        FilterChip(
                            selected = playerState.hwDecMode == mode,
                            onClick = { onHwDecModeSelect(mode) },
                            label = { Text(mode.displayName) },
                        )
                    }
                }
                ProSwitchRow(
                    label = "Stats for Nerds (кодек, FPS, буфер, дропы)",
                    checked = statsOverlayVisible,
                    onCheckedChange = onToggleStatsOverlay,
                )

                HorizontalDivider(color = Color(0x22FFFFFF))

                // === A-B Loop (зацикливание отрезка) ===
                Text("A–B Loop (повтор отрезка)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = onSetAbLoopA,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            playerState.abLoopStartMs?.let { "A: ${formatChapterTime(it / 1000.0)}" } ?: "Точка A",
                            maxLines = 1,
                        )
                    }
                    FilledTonalButton(
                        onClick = onSetAbLoopB,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            playerState.abLoopEndMs?.let { "B: ${formatChapterTime(it / 1000.0)}" } ?: "Точка B",
                            maxLines = 1,
                        )
                    }
                    if (playerState.abLoopStartMs != null || playerState.abLoopEndMs != null) {
                        OutlinedButton(onClick = onClearAbLoop) {
                            Text("Сброс", color = Color(0xFFF87171))
                        }
                    }
                }

                HorizontalDivider(color = Color(0x22FFFFFF))

                // === Звук и воспроизведение ===
                Text("Звук и фон", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Усиление звука (Boost)", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        Text("${localBoost.roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = localBoost,
                        onValueChange = { raw ->
                            val snapped = raw.roundToInt().coerceIn(100, 200)
                            localBoost = snapped.toFloat()
                            onAudioBoostChange(snapped)
                        },
                        onValueChangeFinished = {
                            onAudioBoostCommit(localBoost.roundToInt().coerceIn(100, 200))
                        },
                        valueRange = 100f..200f,
                        steps = 19,
                    )
                }

                ProSwitchRow(
                    label = "Ночной режим звука (dynaudnorm)",
                    checked = playerState.nightAudioMode,
                    onCheckedChange = onNightAudioToggle,
                )
                ProSwitchRow(
                    label = "Фоновый звук (не паузить при сворачивании)",
                    checked = backgroundAudioEnabled,
                    onCheckedChange = onBackgroundAudioToggle,
                )

                Text(
                    text = String.format(Locale.US, "Задержка аудио: %+d мс", playerState.audioDelayMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xCCFFFFFF),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DELAY_MS_DELTAS.forEach { delta ->
                        FilterChip(
                            selected = delta == 0 && playerState.audioDelayMs == 0,
                            onClick = {
                                if (delta == 0) onAudioDelayMsChange(0)
                                else onAudioDelayMsChange(playerState.audioDelayMs + delta)
                            },
                            label = { Text(if (delta == 0) "0" else String.format(Locale.US, "%+dмс", delta)) },
                        )
                    }
                }

                HorizontalDivider(color = Color(0x22FFFFFF))

                // === Видео и Color EQ ===
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Видео и Color EQ", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    val eqDirty = playerState.brightness != 0 || playerState.contrast != 0 || playerState.saturation != 0 || playerState.gamma != 0
                    if (eqDirty) {
                        Surface(
                            onClick = { onColorEqChange(0, 0, 0, 0) },
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0x28FFFFFF),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
                                Text("Сброс EQ", style = MaterialTheme.typography.labelSmall, color = Color.White)
                            }
                        }
                    }
                }

                ProSwitchRow(
                    label = "Deband (убрать бандинг градиентов)",
                    checked = playerState.debandEnabled,
                    onCheckedChange = onDebandToggle,
                )

                EqSliderRow(
                    label = "Яркость",
                    value = playerState.brightness,
                    onValueChange = { onColorEqChange(it, playerState.contrast, playerState.saturation, playerState.gamma) },
                )
                EqSliderRow(
                    label = "Контраст",
                    value = playerState.contrast,
                    onValueChange = { onColorEqChange(playerState.brightness, it, playerState.saturation, playerState.gamma) },
                )
                EqSliderRow(
                    label = "Насыщенность",
                    value = playerState.saturation,
                    onValueChange = { onColorEqChange(playerState.brightness, playerState.contrast, it, playerState.gamma) },
                )
                EqSliderRow(
                    label = "Гамма",
                    value = playerState.gamma,
                    onValueChange = { onColorEqChange(playerState.brightness, playerState.contrast, playerState.saturation, it) },
                )

                HorizontalDivider(color = Color(0x22FFFFFF))

                // === Субтитры (размер, позиция, ASS override, подложка, задержка, двойные субтитры) ===
                Text("Субтитры Pro", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Размер шрифта субтитров", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        Text("${(localSubScale * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = localSubScale,
                        onValueChange = { raw ->
                            val snapped = ((raw * 20f).roundToInt() / 20f).coerceIn(0.6f, 2.0f)
                            localSubScale = snapped
                            onSubFontScaleChange(snapped)
                        },
                        onValueChangeFinished = { onSubFontScaleCommit(localSubScale) },
                        valueRange = 0.6f..2.0f,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Позиция субтитров по вертикали", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        Text("${localSubPos.roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = localSubPos,
                        onValueChange = { raw ->
                            val snapped = raw.roundToInt().coerceIn(50, 100)
                            localSubPos = snapped.toFloat()
                            onSubPosPercentChange(snapped)
                        },
                        onValueChangeFinished = { onSubPosPercentCommit(localSubPos.roundToInt().coerceIn(50, 100)) },
                        valueRange = 50f..100f,
                    )
                }

                Text("Переопределение стиля ASS", style = MaterialTheme.typography.labelMedium, color = Color(0xCCFFFFFF))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    com.aninya.core.model.SubAssOverrideMode.entries.forEach { mode ->
                        FilterChip(
                            selected = playerState.subAssOverride == mode,
                            onClick = { onSubAssOverrideSelect(mode) },
                            label = { Text(mode.displayName) },
                        )
                    }
                }
                ProSwitchRow(
                    label = "Тёмная подложка под субтитрами",
                    checked = playerState.subBackgroundBox,
                    onCheckedChange = onSubBackgroundBoxToggle,
                )

                Text(
                    text = String.format(Locale.US, "Задержка субтитров: %+d мс", playerState.subDelayMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xCCFFFFFF),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DELAY_MS_DELTAS.forEach { delta ->
                        FilterChip(
                            selected = delta == 0 && playerState.subDelayMs == 0,
                            onClick = {
                                if (delta == 0) onSubDelayMsChange(0)
                                else onSubDelayMsChange(playerState.subDelayMs + delta)
                            },
                            label = { Text(if (delta == 0) "0" else String.format(Locale.US, "%+dмс", delta)) },
                        )
                    }
                }

                if (playerState.subtitleTracks.isNotEmpty()) {
                    Text(
                        text = "Двойные субтитры (вторая дорожка)",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xCCFFFFFF),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = playerState.secondarySubtitleId == null,
                            onClick = { onSelectSecondarySubtitle(null) },
                            label = { Text("Выкл") },
                        )
                        playerState.subtitleTracks.forEach { track ->
                            FilterChip(
                                selected = track.id == playerState.secondarySubtitleId,
                                onClick = { onSelectSecondarySubtitle(track.id) },
                                label = { Text(track.displayLabel) },
                            )
                        }
                    }
                }

                HorizontalDivider(color = Color(0x22FFFFFF))

                // === Покадровый шаг ===
                Text("Покадровый просмотр", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(
                        onClick = { onFrameStep(false) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("<| Кадр")
                    }
                    FilledTonalButton(
                        onClick = { onFrameStep(true) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Кадр |>")
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Rounded.SkipNext, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }

                // === MKV-главы ===
                if (playerState.chapters.isNotEmpty()) {
                    HorizontalDivider(color = Color(0x22FFFFFF))
                    Text("Главы (${playerState.chapters.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        playerState.chapters.forEach { ch ->
                            Surface(
                                onClick = {
                                    onSeekToChapter(ch.index)
                                    onDismiss()
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0x22FFFFFF),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = ch.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = formatChapterTime(ch.startSec),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }

                // === Профиль настроек для этого аниме ===
                if (!isLocalVideo) {
                    HorizontalDivider(color = Color(0x22FFFFFF))
                    Text("Настройки для этого аниме", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Button(
                        onClick = onSaveAnimeOverride,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Сохранить для этого аниме")
                    }
                    if (hasAnimeOverride) {
                        OutlinedButton(
                            onClick = onClearAnimeOverride,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Сбросить настройки аниме", color = Color(0xFFF87171))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatsForNerdsOverlay(
    playerState: PlayerState,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val d = playerState.diagnostics
    val speedLabel = when {
        d.cacheSpeedBytesPerSec >= 1024L * 1024L ->
            String.format(Locale.US, "%.2f МБ/с", d.cacheSpeedBytesPerSec / (1024.0 * 1024.0))
        d.cacheSpeedBytesPerSec >= 1024L ->
            "${d.cacheSpeedBytesPerSec / 1024L} КБ/с"
        else -> "0 КБ/с"
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = Color(0xB809090D),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Stats for Nerds",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
                Surface(
                    onClick = onClose,
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0x33FFFFFF),
                ) {
                    Text(
                        text = "✕",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            val res = if (playerState.videoWidth > 0 && playerState.videoHeight > 0) {
                "${playerState.videoWidth}×${playerState.videoHeight}"
            } else "—"
            val fps = if (d.fps > 0.0) String.format(Locale.US, "%.2f fps", d.fps) else "—"
            Text("Видео: ${d.videoCodec.ifBlank { "—" }} · $res · $fps", style = MaterialTheme.typography.labelSmall)
            Text("Декодер: ${d.hwdecCurrent.ifBlank { playerState.hwDecMode.mpvValue }} · Дропы: ${d.droppedFrames}", style = MaterialTheme.typography.labelSmall)
            Text("Аудио: ${d.audioCodec.ifBlank { "—" }} · Boost: ${playerState.audioBoostPercent}%", style = MaterialTheme.typography.labelSmall)
            Text(
                "Буфер: ${String.format(Locale.US, "%.1fс", d.cacheDurationSec)} · $speedLabel · ${playerState.anime4kPreset.badge}",
                style = MaterialTheme.typography.labelSmall,
            )
            if (playerState.isAbLoopActive) {
                Text(
                    "A–B Loop: ${formatChapterTime((playerState.abLoopStartMs ?: 0L) / 1000.0)} → ${formatChapterTime((playerState.abLoopEndMs ?: 0L) / 1000.0)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFFBBF24),
                )
            }
        }
    }
}

@Composable
internal fun AutoNextCountdownOverlay(
    nextEpisodeNumber: Int,
    nextEpisodeTitle: String?,
    secondsLeft: Int,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = Color(0xE6141422),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Следующая серия через $secondsLeft с",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = buildString {
                    append("Серия $nextEpisodeNumber")
                    if (!nextEpisodeTitle.isNullOrBlank()) append(" · $nextEpisodeTitle")
                },
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onPlayNow,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Смотреть сейчас")
                }
                OutlinedButton(
                    onClick = onCancel,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Отмена", color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun ProSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun EqSliderRow(
    label: String,
    value: Int,
    onValueChange: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Color(0xDDFFFFFF))
            Text(
                text = if (value > 0) "+$value" else value.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = if (value != 0) MaterialTheme.colorScheme.primary else Color(0x99FFFFFF),
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt().coerceIn(-50, 50)) },
            valueRange = -50f..50f,
        )
    }
}

private fun formatChapterTime(startSec: Double): String {
    val total = startSec.toLong().coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

/**
 * Диалог локальной трансляции на ТВ (Web-Cast в браузере ТВ/ПК + UPnP/DLNA MediaRenderer).
 */
@Composable
internal fun CastToTvDialog(
    context: Context,
    state: CastServerState,
    onStartOrRefresh: () -> Unit,
    onDiscoverDevices: () -> Unit,
    onCastToDevice: (DlnaDevice) -> Unit,
    onStopCast: () -> Unit,
    onCopyUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xF012121A),
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp),
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Cast, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Транслировать на ТВ",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Закрыть", tint = Color.White)
                    }
                }

                Text(
                    text = "Откройте ссылку ниже в браузере Smart TV / ПК (в одной Wi-Fi сети) или выберите DLNA-телевизор:",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xBBFFFFFF),
                )

                val webUrl = state.webUrl
                if (state.isRunning && !webUrl.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0x26FFFFFF),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = webUrl,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("AniNya Cast URL", webUrl))
                                        onCopyUrl(webUrl)
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Копировать")
                                }
                                OutlinedButton(
                                    onClick = {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, webUrl)
                                        }
                                        context.startActivity(Intent.createChooser(share, "Ссылка трансляции"))
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Поделиться")
                                }
                            }
                        }
                    }
                } else {
                    Button(
                        onClick = onStartOrRefresh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Запустить локальный сервер")
                    }
                }

                state.activeDeviceName?.let { devName ->
                    Text(
                        text = "● Трансляция отправлена на: $devName",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF4ADE80),
                    )
                }

                state.error?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFF87171),
                    )
                }

                HorizontalDivider(color = Color(0x22FFFFFF))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Устройства DLNA / Smart TV",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(0xDDFFFFFF),
                    )
                    FilledTonalButton(
                        onClick = onDiscoverDevices,
                        enabled = !state.isScanning,
                    ) {
                        if (state.isScanning) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("Поиск...")
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Найти")
                        }
                    }
                }

                if (state.devices.isEmpty() && !state.isScanning) {
                    Text(
                        text = "Устройства DLNA не найдены. Убедитесь, что ТВ в той же Wi-Fi сети, или откройте ссылку Web-Cast выше.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0x88FFFFFF),
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.devices.forEach { device ->
                            Surface(
                                onClick = { onCastToDevice(device) },
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0x22FFFFFF),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(Icons.Rounded.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = device.friendlyName,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "Нажмите для запуска на ТВ",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0x99FFFFFF),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (state.isRunning) {
                    OutlinedButton(
                        onClick = {
                            onStopCast()
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Остановить трансляцию", color = Color(0xFFF87171))
                    }
                }
            }
        }
    }
}

internal fun pruneOldScreenshots(
    dir: File,
    keepLatest: Int = 10,
    maxAgeMs: Long = 24L * 60L * 60L * 1000L,
) {
    runCatching {
        val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: return
        val cutoff = System.currentTimeMillis() - maxAgeMs
        files.forEachIndexed { idx, file ->
            if (idx >= keepLatest || file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }
}

internal fun persistScreenshotToGalleryAndGetShareUri(
    context: Context,
    cacheFile: File,
    animeTitle: String,
    episodeNumber: Int?,
): ScreenshotSaveResult {
    if (!cacheFile.exists() || cacheFile.length() <= 0L) {
        return ScreenshotSaveResult(shareUri = null, savedToGallery = false)
    }
    cacheFile.parentFile?.let { pruneOldScreenshots(it) }

    val safeName = animeTitle
        .replace(Regex("""[^\p{L}\p{N}_-]+"""), "_")
        .take(36)
        .ifBlank { "AniNya" }
    val displayName = "${safeName}_ep${episodeNumber ?: 0}_${System.currentTimeMillis()}.png"

    var savedToGallery = false
    // Сохраняем копию в системную галерею Pictures/AniNya (Android 10+ MediaStore без лишних разрешений)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        savedToGallery = runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/AniNya")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val inserted = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (inserted != null) {
                resolver.openOutputStream(inserted)?.use { out ->
                    cacheFile.inputStream().use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(inserted, values, null, null)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    val shareUri = runCatching {
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            cacheFile,
        )
    }.getOrNull()

    return ScreenshotSaveResult(shareUri = shareUri, savedToGallery = savedToGallery)
}

internal fun copyExternalSubtitleToCache(context: Context, uri: Uri): Pair<String, String>? = runCatching {
    val resolver = context.contentResolver
    var fileName = "external_sub.ass"
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) {
                cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { fileName = it }
            }
        }
    }
    val safeName = fileName.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
    val dir = File(context.cacheDir, "subtitles").apply { mkdirs() }
    val outFile = File(dir, "${System.currentTimeMillis()}_$safeName")
    resolver.openInputStream(uri)?.use { input ->
        FileOutputStream(outFile).use { output -> input.copyTo(output) }
    } ?: return null
    outFile.absolutePath to fileName
}.getOrNull()

internal fun copyExternalAudioToCache(context: Context, uri: Uri): Pair<String, String>? = runCatching {
    val resolver = context.contentResolver
    var fileName = "external_audio.mka"
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) {
                cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { fileName = it }
            }
        }
    }
    val safeName = fileName.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
    val dir = File(context.cacheDir, "audio_tracks").apply { mkdirs() }
    val outFile = File(dir, "${System.currentTimeMillis()}_$safeName")
    resolver.openInputStream(uri)?.use { input ->
        FileOutputStream(outFile).use { output -> input.copyTo(output) }
    } ?: return null
    outFile.absolutePath to fileName
}.getOrNull()
