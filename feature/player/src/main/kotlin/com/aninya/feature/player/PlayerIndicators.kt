package com.aninya.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aninya.core.common.R as TextRes
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class DoubleTapHud(val label: String, val isLeft: Boolean)

@Composable
internal fun BoxScope.PlayerIndicators(
    isBoost2x: Boolean,
    brightnessHud: Float?,
    volumeHud: Float?,
    horizontalSeekTargetMs: Long?,
    horizontalSeekDeltaMs: Long,
    doubleTapHud: DoubleTapHud?,
    durationMs: Long,
    shaderFallbackMessage: String?,
    tempSubBannerVisible: Boolean,
    controlsVisible: Boolean,
) {
    val uiStrings = androidx.compose.ui.platform.LocalResources.current
    // Верхняя плашка 2.0x при длинном удержании
    AnimatedVisibility(
        visible = isBoost2x,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = 20.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = Color(0xCC09090D),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FastForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = uiStrings.getString(TextRes.string.aninya_2_0x_speed),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }

    // Индикатор свайпа яркости / громкости
    brightnessHud?.let { level ->
        GestureLevelHud(
            icon = Icons.Rounded.BrightnessHigh,
            percent = (level * 100).roundToInt(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 36.dp),
        )
    }
    volumeHud?.let { level ->
        GestureLevelHud(
            icon = if (level <= 0.01f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
            percent = (level * 100).roundToInt(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 36.dp),
        )
    }

    // Превью горизонтальной перемотки
    horizontalSeekTargetMs?.let { targetMs ->
        val sign = if (horizontalSeekDeltaMs >= 0L) "+" else "−"
        val deltaLabel = "$sign${formatTime(abs(horizontalSeekDeltaMs))}"
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xCC09090D),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "${formatTime(targetMs)} / ${formatTime(durationMs)}",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
                Text(
                    text = deltaLabel,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }

    // Индикатор двойного тапа ±10 сек
    doubleTapHud?.let { hud ->
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = Color(0xB309090D),
            modifier = Modifier
                .align(if (hud.isLeft) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 42.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = if (hud.isLeft) Icons.Rounded.FastRewind else Icons.Rounded.FastForward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Text(hud.label, color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    // Баннер временных субтитров / GPU-фоллбэка
    val statusBanner = shaderFallbackMessage
        ?: if (tempSubBannerVisible) uiStrings.getString(TextRes.string.aninya_subtitles_enabled_for_8_seconds) else null
    AnimatedVisibility(
        visible = statusBanner != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = if (controlsVisible) 66.dp else 18.dp),
    ) {
        statusBanner?.let { msg ->
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xCC1A1A26),
            ) {
                Text(
                    text = msg,
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun GestureLevelHud(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    percent: Int,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xCC09090D),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .width(120.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            LinearProgressIndicator(
                progress = { (percent / 100f).coerceIn(0f, 1f) },
                color = MaterialTheme.colorScheme.primary,
                trackColor = Color(0x44FFFFFF),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
            )
            Text(
                text = "$percent%",
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

internal fun formatTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
