package com.aninya.core.designsystem.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.aninya.core.model.ThemeMode
import com.aninya.core.model.ThemePalette

object AniNyaTokens {
    val TrueAmoledBlack = Color(0xFF000000)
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

private data class PaletteAccents(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
)

private fun darkPaletteAccents(palette: ThemePalette): PaletteAccents = when (palette) {
    ThemePalette.LAVENDER -> PaletteAccents(
        primary = AniNyaTokens.LavenderPrimary,
        onPrimary = AniNyaTokens.LavenderOnPrimary,
        primaryContainer = AniNyaTokens.LavenderContainer,
        onPrimaryContainer = Color(0xFFEDE9FE),
        secondary = AniNyaTokens.CyanSecondary,
        onSecondary = Color(0xFF082F49),
        secondaryContainer = Color(0xFF16324A),
        onSecondaryContainer = Color(0xFFE0F2FE),
    )
    ThemePalette.SAKURA -> PaletteAccents(
        primary = Color(0xFFF9A8D4),
        onPrimary = Color(0xFF3B0D24),
        primaryContainer = Color(0xFF4A1D34),
        onPrimaryContainer = Color(0xFFFCE7F3),
        secondary = Color(0xFFFDE68A),
        onSecondary = Color(0xFF3D2E05),
        secondaryContainer = Color(0xFF423514),
        onSecondaryContainer = Color(0xFFFEF3C7),
    )
    ThemePalette.CATPPUCCIN -> PaletteAccents(
        primary = Color(0xFFCBA6F7),
        onPrimary = Color(0xFF1E1E2E),
        primaryContainer = Color(0xFF31284A),
        onPrimaryContainer = Color(0xFFCDD6F4),
        secondary = Color(0xFF94E2D5),
        onSecondary = Color(0xFF0A2E2A),
        secondaryContainer = Color(0xFF1B3A36),
        onSecondaryContainer = Color(0xFFCCFBF1),
    )
    ThemePalette.NORD -> PaletteAccents(
        primary = Color(0xFF88C0D0),
        onPrimary = Color(0xFF14242B),
        primaryContainer = Color(0xFF1E3742),
        onPrimaryContainer = Color(0xFFECEFF4),
        secondary = Color(0xFF81A1C1),
        onSecondary = Color(0xFF102236),
        secondaryContainer = Color(0xFF233245),
        onSecondaryContainer = Color(0xFFE2E8F0),
    )
    ThemePalette.CRIMSON -> PaletteAccents(
        primary = Color(0xFFFDA4AF),
        onPrimary = Color(0xFF3B0B15),
        primaryContainer = Color(0xFF4C1622),
        onPrimaryContainer = Color(0xFFFFE4E6),
        secondary = Color(0xFFFDBA74),
        onSecondary = Color(0xFF431407),
        secondaryContainer = Color(0xFF432613),
        onSecondaryContainer = Color(0xFFFFEDD5),
    )
}

private fun lightPaletteAccents(palette: ThemePalette): PaletteAccents = when (palette) {
    ThemePalette.LAVENDER -> PaletteAccents(
        primary = Color(0xFF6D28D9),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFEDE9FE),
        onPrimaryContainer = Color(0xFF2E1065),
        secondary = Color(0xFF0284C7),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFE0F2FE),
        onSecondaryContainer = Color(0xFF0C4A6E),
    )
    ThemePalette.SAKURA -> PaletteAccents(
        primary = Color(0xFFBE185D),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFFCE7F3),
        onPrimaryContainer = Color(0xFF500724),
        secondary = Color(0xFFB45309),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFFEF3C7),
        onSecondaryContainer = Color(0xFF451A03),
    )
    ThemePalette.CATPPUCCIN -> PaletteAccents(
        primary = Color(0xFF8839EF),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFEFE6FE),
        onPrimaryContainer = Color(0xFF2D1057),
        secondary = Color(0xFF179299),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFD9F3F4),
        onSecondaryContainer = Color(0xFF08383B),
    )
    ThemePalette.NORD -> PaletteAccents(
        primary = Color(0xFF2E6F85),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFDCEEF4),
        onPrimaryContainer = Color(0xFF102A33),
        secondary = Color(0xFF4C566A),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFE5E9F0),
        onSecondaryContainer = Color(0xFF2E3440),
    )
    ThemePalette.CRIMSON -> PaletteAccents(
        primary = Color(0xFFBE123C),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFFFE4E6),
        onPrimaryContainer = Color(0xFF4C0519),
        secondary = Color(0xFFC2410C),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFFFEDD5),
        onSecondaryContainer = Color(0xFF431407),
    )
}

private fun buildDarkColorScheme(
    oledDarkMode: Boolean,
    trueAmoledBlack: Boolean,
    palette: ThemePalette,
): ColorScheme {
    val accents = darkPaletteAccents(palette)
    val bg = when {
        oledDarkMode && trueAmoledBlack -> AniNyaTokens.TrueAmoledBlack
        oledDarkMode -> AniNyaTokens.OledBackground
        else -> Color(0xFF12121A)
    }
    val surface = when {
        oledDarkMode && trueAmoledBlack -> Color(0xFF0B0B10)
        oledDarkMode -> AniNyaTokens.DeepSurface
        else -> Color(0xFF181824)
    }
    val containerLow = when {
        oledDarkMode && trueAmoledBlack -> Color(0xFF08080C)
        oledDarkMode -> Color(0xFF101017)
        else -> Color(0xFF161621)
    }
    val container = when {
        oledDarkMode && trueAmoledBlack -> Color(0xFF101018)
        oledDarkMode -> AniNyaTokens.DeepSurface
        else -> Color(0xFF1C1C2A)
    }
    val containerHigh = when {
        oledDarkMode && trueAmoledBlack -> Color(0xFF171722)
        oledDarkMode -> AniNyaTokens.ElevatedSurface
        else -> Color(0xFF242436)
    }
    return darkColorScheme(
        primary = accents.primary,
        onPrimary = accents.onPrimary,
        primaryContainer = accents.primaryContainer,
        onPrimaryContainer = accents.onPrimaryContainer,
        secondary = accents.secondary,
        onSecondary = accents.onSecondary,
        secondaryContainer = accents.secondaryContainer,
        onSecondaryContainer = accents.onSecondaryContainer,
        tertiary = AniNyaTokens.OpeningAmber,
        background = bg,
        onBackground = Color(0xFFF4F4F8),
        surface = surface,
        onSurface = Color(0xFFF4F4F8),
        surfaceVariant = containerHigh,
        onSurfaceVariant = Color(0xFFA7A7BA),
        surfaceContainerLow = containerLow,
        surfaceContainer = container,
        surfaceContainerHigh = containerHigh,
        surfaceContainerHighest = AniNyaTokens.HighSurface,
        outline = Color(0xFF2E2E42),
        outlineVariant = Color(0xFF222232),
        error = AniNyaTokens.ErrorRed,
    )
}

private fun buildLightColorScheme(palette: ThemePalette): ColorScheme {
    val accents = lightPaletteAccents(palette)
    return lightColorScheme(
        primary = accents.primary,
        onPrimary = accents.onPrimary,
        primaryContainer = accents.primaryContainer,
        onPrimaryContainer = accents.onPrimaryContainer,
        secondary = accents.secondary,
        onSecondary = accents.onSecondary,
        secondaryContainer = accents.secondaryContainer,
        onSecondaryContainer = accents.onSecondaryContainer,
        tertiary = Color(0xFFD97706),
        background = Color(0xFFF8F8FC),
        onBackground = Color(0xFF14141F),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF14141F),
        surfaceVariant = Color(0xFFEBEBF4),
        onSurfaceVariant = Color(0xFF57576B),
        surfaceContainerLow = Color(0xFFF2F2F8),
        surfaceContainer = Color(0xFFECECF5),
        surfaceContainerHigh = Color(0xFFE4E4F0),
        surfaceContainerHighest = Color(0xFFDCDCEB),
        outline = Color(0xFFC4C4D6),
        outlineVariant = Color(0xFFDADAE8),
        error = Color(0xFFDC2626),
    )
}

@Composable
fun resolveIsDarkTheme(themeMode: ThemeMode): Boolean = when (themeMode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@Composable
private fun rememberAniNyaColorScheme(
    themeMode: ThemeMode,
    dynamicSystemColor: Boolean,
    oledDarkMode: Boolean,
    trueAmoledBlack: Boolean,
    palette: ThemePalette,
): ColorScheme {
    val isDark = resolveIsDarkTheme(themeMode)
    val context = LocalContext.current
    if (dynamicSystemColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dynamic = if (isDark) {
            val base = dynamicDarkColorScheme(context)
            if (oledDarkMode && trueAmoledBlack) {
                base.copy(
                    background = AniNyaTokens.TrueAmoledBlack,
                    surface = Color(0xFF0B0B10),
                    surfaceContainerLow = Color(0xFF08080C),
                )
            } else {
                base
            }
        } else {
            dynamicLightColorScheme(context)
        }
        return dynamic
    }
    return androidx.compose.runtime.remember(isDark, oledDarkMode, trueAmoledBlack, palette) {
        if (isDark) buildDarkColorScheme(oledDarkMode, trueAmoledBlack, palette)
        else buildLightColorScheme(palette)
    }
}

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
    themeMode: ThemeMode = ThemeMode.DARK,
    dynamicSystemColor: Boolean = false,
    oledDarkMode: Boolean = true,
    trueAmoledBlack: Boolean = false,
    palette: ThemePalette = ThemePalette.LAVENDER,
    content: @Composable () -> Unit,
) {
    val scheme = rememberAniNyaColorScheme(
        themeMode = themeMode,
        dynamicSystemColor = dynamicSystemColor,
        oledDarkMode = oledDarkMode,
        trueAmoledBlack = trueAmoledBlack,
        palette = palette,
    )
    MaterialTheme(
        colorScheme = scheme,
        typography = AniNyaTypography,
        content = content,
    )
}

/**
 * Динамическая тема экрана тайтла: мягко тонирует primary/surface/background
 * под доминирующий цвет постера аниме с гарантированным WCAG-контрастом текста кнопок.
 */
@Composable
fun DynamicPosterTheme(
    seedColorArgb: Int?,
    enabled: Boolean = true,
    themeMode: ThemeMode = ThemeMode.DARK,
    dynamicSystemColor: Boolean = false,
    oledDarkMode: Boolean = true,
    trueAmoledBlack: Boolean = false,
    palette: ThemePalette = ThemePalette.LAVENDER,
    content: @Composable () -> Unit,
) {
    val isDark = resolveIsDarkTheme(themeMode)
    val base = rememberAniNyaColorScheme(
        themeMode = themeMode,
        dynamicSystemColor = dynamicSystemColor,
        oledDarkMode = oledDarkMode,
        trueAmoledBlack = trueAmoledBlack,
        palette = palette,
    )
    val targetScheme: ColorScheme = androidx.compose.runtime.remember(
        seedColorArgb,
        enabled,
        base,
        isDark,
        oledDarkMode,
        trueAmoledBlack,
    ) {
        if (!enabled || seedColorArgb == null) {
            base
        } else {
            val seed = Color(seedColorArgb)
            if (isDark) {
                val tintedPrimary = lerp(seed, Color.White, 0.52f)
                val accessibleOnPrimary = if (tintedPrimary.luminance() > 0.185f) Color(0xFF14111D) else Color(0xFFF8F8FC)
                val tintedContainer = lerp(seed, base.background, 0.72f)
                val tintedBackground = when {
                    oledDarkMode && trueAmoledBlack -> AniNyaTokens.TrueAmoledBlack
                    oledDarkMode -> lerp(seed, AniNyaTokens.OledBackground, 0.92f)
                    else -> lerp(seed, Color(0xFF12121A), 0.85f)
                }
                val tintedSurface = lerp(seed, base.surface, 0.88f)
                base.copy(
                    primary = tintedPrimary,
                    onPrimary = accessibleOnPrimary,
                    primaryContainer = tintedContainer,
                    background = tintedBackground,
                    surface = tintedSurface,
                    surfaceContainer = lerp(seed, base.surfaceContainer, 0.88f),
                )
            } else {
                val tintedPrimary = lerp(seed, Color(0xFF1A1626), 0.35f)
                val accessibleOnPrimary = if (tintedPrimary.luminance() > 0.185f) Color(0xFF14111D) else Color.White
                val tintedContainer = lerp(seed, Color.White, 0.82f)
                base.copy(
                    primary = tintedPrimary,
                    onPrimary = accessibleOnPrimary,
                    primaryContainer = tintedContainer,
                    onPrimaryContainer = Color(0xFF161320),
                    background = lerp(seed, Color(0xFFF8F8FC), 0.94f),
                    surface = lerp(seed, Color.White, 0.96f),
                    surfaceContainer = lerp(seed, Color(0xFFECECF5), 0.92f),
                )
            }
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
