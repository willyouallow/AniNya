package com.aninya.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aninya.core.designsystem.theme.AniNyaTokens

/**
 * Фирменный логотип AniNya: минималистичный силуэт кошачьей головы + wordmark.
 */
@Composable
fun AniNyaBrandLogo(
    modifier: Modifier = Modifier,
    iconSize: Dp = 26.dp,
) {
    val primary = MaterialTheme.colorScheme.primary
    val onBackground = MaterialTheme.colorScheme.onBackground

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Canvas(modifier = Modifier.size(iconSize)) {
            val w = size.width
            val h = size.height
            val catPath = Path().apply {
                // Левое ухо
                moveTo(w * 0.14f, h * 0.44f)
                lineTo(w * 0.18f, h * 0.12f)
                lineTo(w * 0.42f, h * 0.30f)
                // Макушка и правое ухо
                lineTo(w * 0.58f, h * 0.30f)
                lineTo(w * 0.82f, h * 0.12f)
                lineTo(w * 0.86f, h * 0.44f)
                // Нижняя округлая часть мордочки
                cubicTo(w * 0.92f, h * 0.78f, w * 0.74f, h * 0.92f, w * 0.50f, h * 0.92f)
                cubicTo(w * 0.26f, h * 0.92f, w * 0.08f, h * 0.78f, w * 0.14f, h * 0.44f)
                close()
            }
            drawPath(path = catPath, color = onBackground)

            // Внутренний play-треугольник акцентным цветом
            val playPath = Path().apply {
                moveTo(w * 0.43f, h * 0.47f)
                lineTo(w * 0.65f, h * 0.60f)
                lineTo(w * 0.43f, h * 0.73f)
                close()
            }
            drawPath(path = playPath, color = primary)
        }
        Text(
            text = "AniNya",
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = onBackground,
        )
    }
}

/**
 * Компактный индикатор активной защиты сети (DoH / SOCKS5 / HTTP прокси).
 */
@Composable
fun NetworkShieldBadge(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (active) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (active) AniNyaTokens.SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant),
            )
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * Выразительная pill-кнопка действия (как кнопка «Смотреть» на главном экране и карточке).
 */
@Composable
fun AniNyaWatchPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
fun RatingPill(
    score: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = Color(0xB309090D),
    ) {
        Text(
            text = "★ $score",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = AniNyaTokens.RatingGold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}
