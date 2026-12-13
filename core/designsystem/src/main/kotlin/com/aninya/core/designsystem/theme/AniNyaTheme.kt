package com.aninya.core.designsystem.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object AniNyaTokens {
    val OledBackground = Color(0xFF09090D)
    val DeepSurface = Color(0xFF12121A)
    val ElevatedSurface = Color(0xFF1A1A26)
    val HighSurface = Color(0xFF232333)
    val LavenderPrimary = Color(0xFFC4B5FD)
    val LavenderOnPrimary = Color(0xFF1E1338)
    val LavenderContainer = Color(0xFF2C224A)
    val CyanSecondary = Color(0xFF7DD3FC)
    val OpeningAmber = Color(0xFFF59E0B)
    val RatingGold = Color(0xFFFBBF24)
    val SuccessGreen = Color(0xFF4ADE80)
    val ErrorRed = Color(0xFFF87171)
}

private val AniNyaOledColorScheme = darkColorScheme(
    primary = AniNyaTokens.LavenderPrimary,
    onPrimary = AniNyaTokens.LavenderOnPrimary,
    primaryContainer = AniNyaTokens.LavenderContainer,
    onPrimaryContainer = Color(0xFFEDE9FE),
    secondary = AniNyaTokens.CyanSecondary,
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF16324A),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = AniNyaTokens.OpeningAmber,
    background = AniNyaTokens.OledBackground,
    onBackground = Color(0xFFF4F4F8),
    surface = AniNyaTokens.DeepSurface,
    onSurface = Color(0xFFF4F4F8),
    surfaceVariant = AniNyaTokens.ElevatedSurface,
    onSurfaceVariant = Color(0xFFA7A7BA),
    surfaceContainerLow = Color(0xFF101017),
    surfaceContainer = AniNyaTokens.DeepSurface,
    surfaceContainerHigh = AniNyaTokens.ElevatedSurface,
    surfaceContainerHighest = AniNyaTokens.HighSurface,
    outline = Color(0xFF2E2E42),
    outlineVariant = Color(0xFF222232),
    error = AniNyaTokens.ErrorRed,
)

private val AniNyaSoftDarkColorScheme = AniNyaOledColorScheme.copy(
    background = Color(0xFF12121A),
    surface = Color(0xFF181824),
    surfaceContainerLow = Color(0xFF161621),
    surfaceContainer = Color(0xFF1C1C2A),
    surfaceContainerHigh = Color(0xFF242436),
)

val AniNyaTypography = Typography(
    headlineLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
)

@Composable
fun AniNyaTheme(
    oledDarkMode: Boolean = true,
    content: @Composable () -> Unit,
) {
    val scheme = if (oledDarkMode) AniNyaOledColorScheme else AniNyaSoftDarkColorScheme
    MaterialTheme(
        colorScheme = scheme,
        typography = AniNyaTypography,
        content = content,
    )
}

/**
 * Динамическая тема экрана тайтла: мягко тонирует primary/surface/background
 * под доминирующий цвет постера аниме (DynamicPosterTheme).
 */
@Composable
fun DynamicPosterTheme(
    seedColorArgb: Int?,
    enabled: Boolean = true,
    oledDarkMode: Boolean = true,
    content: @Composable () -> Unit,
) {
    val base = if (oledDarkMode) AniNyaOledColorScheme else AniNyaSoftDarkColorScheme
    val targetScheme: ColorScheme = androidx.compose.runtime.remember(seedColorArgb, enabled, oledDarkMode) {
        if (!enabled || seedColorArgb == null) {
            base
        } else {
            val seed = Color(seedColorArgb)
            val tintedPrimary = lerp(seed, Color.White, 0.45f)
            val tintedContainer = lerp(seed, AniNyaTokens.OledBackground, 0.72f)
            val tintedBackground = if (oledDarkMode) {
                lerp(seed, AniNyaTokens.OledBackground, 0.92f)
            } else {
                lerp(seed, Color(0xFF12121A), 0.85f)
            }
            val tintedSurface = lerp(seed, AniNyaTokens.DeepSurface, 0.88f)
            base.copy(
                primary = tintedPrimary,
                primaryContainer = tintedContainer,
                background = tintedBackground,
                surface = tintedSurface,
                surfaceContainer = lerp(seed, AniNyaTokens.ElevatedSurface, 0.88f),
            )
        }
    }

    val animatedPrimary by animateColorAsState(targetScheme.primary, tween(200), label = "primary")
    val animatedContainer by animateColorAsState(targetScheme.primaryContainer, tween(200), label = "container")
    val animatedBackground by animateColorAsState(targetScheme.background, tween(200), label = "bg")

    MaterialTheme(
        colorScheme = targetScheme.copy(
            primary = animatedPrimary,
            primaryContainer = animatedContainer,
            background = animatedBackground,
        ),
        typography = AniNyaTypography,
        content = content,
    )
}
