package com.aninya.feature.player

import com.aninya.core.common.R as TextRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.size
import com.aninya.core.model.VoiceoverOption
import com.aninya.core.player.PlayerState
import com.aninya.core.player.VideoAspectMode
import java.util.Locale

private val SUB_SCALE_PRESETS = listOf(0.75f, 0.9f, 1.0f, 1.2f, 1.4f)
private val SUB_DELAY_DELTAS = listOf(-0.5, -0.2, 0.0, 0.2, 0.5)

/**
 * Компактное полупрозрачное окно выбора озвучки/источника на лету, аудиодорожек, ASS-субтитров,
 * внешних субтитров, масштаба видео (Fit/Fill/Stretch/16:9), масштаба/задержки субтитров и автопропуска OP/ED.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerTracksDialog(
    playerState: PlayerState,
    autoSkipOpening: Boolean,
    autoSkipEnding: Boolean,
    availableVoiceovers: List<VoiceoverOption> = emptyList(),
    activeProviderId: String = "",
    activeVoiceover: String? = null,
    isSwitchingVoiceover: Boolean = false,
    onSelectVoiceover: (VoiceoverOption) -> Unit = {},
    onSelectAudio: (Int) -> Unit,
    onPickExternalAudio: () -> Unit,
    onSelectSubtitle: (Int?) -> Unit,
    onPickExternalSubtitle: () -> Unit,
    onSetSubtitleScale: (Float) -> Unit,
    onAdjustSubtitleDelay: (Double) -> Unit,
    onResetSubtitleDelay: () -> Unit,
    onSelectAspectMode: (VideoAspectMode) -> Unit,
    onToggleAutoSkipOpening: (Boolean) -> Unit,
    onToggleAutoSkipEnding: (Boolean) -> Unit,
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
                    Text(
                        text = "Озвучка, дорожки и экран",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = uiStrings.getString(TextRes.string.aninya_close), tint = Color.White)
                    }
                }

                // Быстрое переключение озвучки / источника прямо в плеере без потери позиции
                if (availableVoiceovers.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Озвучка / Источник", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        if (isSwitchingVoiceover) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        availableVoiceovers.forEach { opt ->
                            val isCurrent = opt.providerId == activeProviderId &&
                                opt.studioName.equals(activeVoiceover, ignoreCase = true)
                            FilterChip(
                                selected = isCurrent,
                                enabled = !isSwitchingVoiceover,
                                onClick = {
                                    if (!isCurrent) onSelectVoiceover(opt)
                                },
                                label = {
                                    val countSuffix = if (opt.episodesCount > 0) " (${opt.episodesCount})" else ""
                                    Text("${opt.studioName}$countSuffix")
                                },
                            )
                        }
                    }
                    HorizontalDivider(color = Color(0x22FFFFFF))
                }

                // Масштаб экрана (Fit / Fill / Stretch / 16:9)
                Text(uiStrings.getString(TextRes.string.aninya_video_scaling), style = MaterialTheme.typography.labelLarge, color = Color(0xCCFFFFFF))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    VideoAspectMode.entries.forEach { mode ->
                        FilterChip(
                            selected = playerState.aspectMode == mode,
                            onClick = { onSelectAspectMode(mode) },
                            label = { Text(mode.label) },
                        )
                    }
                }

                HorizontalDivider(color = Color(0x22FFFFFF))

                // Аудиодорожки + подключение внешней озвучки
                Text("Аудиодорожка потока", style = MaterialTheme.typography.labelLarge, color = Color(0xCCFFFFFF))
                if (playerState.audioTracks.isEmpty()) {
                    Text(
                        text = uiStrings.getString(TextRes.string.aninya_one_embedded_audio_track),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0x88FFFFFF),
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        playerState.audioTracks.forEach { track ->
                            val isSelected = if (playerState.selectedAudioId != null) {
                                track.id == playerState.selectedAudioId
                            } else {
                                track.isSelected
                            }
                            FilterChip(
                                selected = isSelected,
                                onClick = { onSelectAudio(track.id) },
                                label = { Text(track.displayLabel) },
                            )
                        }
                    }
                }
                FilledTonalButton(
                    onClick = onPickExternalAudio,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Text(uiStrings.getString(TextRes.string.aninya_add_an_external_audio_file_mka_m4a))
                }

                HorizontalDivider(color = Color(0x22FFFFFF))

                // Субтитры (ASS / SRT / VTT)
                Text(uiStrings.getString(TextRes.string.aninya_subtitles_ass_external), style = MaterialTheme.typography.labelLarge, color = Color(0xCCFFFFFF))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = playerState.selectedSubtitleId == null,
                        onClick = { onSelectSubtitle(null) },
                        label = { Text(uiStrings.getString(TextRes.string.aninya_off)) },
                    )
                    playerState.subtitleTracks.forEach { track ->
                        FilterChip(
                            selected = track.id == playerState.selectedSubtitleId,
                            onClick = { onSelectSubtitle(track.id) },
                            label = { Text(track.displayLabel) },
                        )
                    }
                }

                FilledTonalButton(
                    onClick = onPickExternalSubtitle,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Text(uiStrings.getString(TextRes.string.aninya_add_a_subtitle_file_ass_srt_vtt))
                }

                if (playerState.subtitleTracks.isNotEmpty()) {
                    Text(
                        text = String.format(Locale.US, uiStrings.getString(TextRes.string.aninya_subtitle_scale_2fx), playerState.subtitleScale),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xBBFFFFFF),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SUB_SCALE_PRESETS.forEach { scale ->
                            FilterChip(
                                selected = kotlin.math.abs(playerState.subtitleScale - scale) < 0.04f,
                                onClick = { onSetSubtitleScale(scale) },
                                label = { Text("${scale}x") },
                            )
                        }
                    }

                    Text(
                        text = String.format(Locale.US, uiStrings.getString(TextRes.string.aninya_subtitle_delay_1f_s), playerState.subtitleDelaySec),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xBBFFFFFF),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SUB_DELAY_DELTAS.forEach { delta ->
                            FilterChip(
                                selected = delta == 0.0 && kotlin.math.abs(playerState.subtitleDelaySec) < 0.05,
                                onClick = {
                                    if (delta == 0.0) onResetSubtitleDelay()
                                    else onAdjustSubtitleDelay(delta)
                                },
                                label = {
                                    Text(if (delta == 0.0) uiStrings.getString(TextRes.string.aninya_reset_812) else String.format(Locale.US, "%+.1fs", delta))
                                },
                            )
                        }
                    }
                }

                HorizontalDivider(color = Color(0x22FFFFFF))

                // Настройки автопропуска OP/ED
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(uiStrings.getString(TextRes.string.aninya_skip_opening_automatically), style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    Switch(checked = autoSkipOpening, onCheckedChange = onToggleAutoSkipOpening)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(uiStrings.getString(TextRes.string.aninya_skip_ending_automatically), style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    Switch(checked = autoSkipEnding, onCheckedChange = onToggleAutoSkipEnding)
                }
            }
        }
    }
}
