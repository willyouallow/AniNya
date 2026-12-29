package com.aninya.core.model

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import kotlinx.serialization.Serializable

@Serializable
enum class Anime4kPreset(private val displayNameRes: Int, private val shortName: String?) {
    OFF(TextRes.string.aninya_off, null),
    FAST(TextRes.string.aninya_fast_restore_s, "Anime4K: S"),
    BALANCED(TextRes.string.aninya_balanced_mode_a, "Anime4K: A"),
    HIGH(TextRes.string.aninya_maximum_mode_a_a, "Anime4K: A+");

    val displayName: String get() = appText(displayNameRes)
    val badge: String get() = shortName ?: displayName
}

@Serializable
enum class ThemePalette(val displayName: String) {
    LAVENDER("Лаванда"),
    SAKURA("Сакура"),
    CATPPUCCIN("Catppuccin"),
    NORD("Nord"),
    CRIMSON("Багрянец"),
}

@Serializable
enum class ThemeMode(val displayName: String) {
    SYSTEM("Как в системе"),
    DARK("Тёмная"),
    LIGHT("Светлая"),
}

@Serializable
enum class HwDecMode(val displayName: String, val mpvValue: String) {
    AUTO("Авто (HW)", "mediacodec"),
    MEDIACODEC_COPY("Совместимый (Copy)", "mediacodec-copy"),
    SOFTWARE("Программный (SW)", "no"),
}

@Serializable
enum class SubAssOverrideMode(val displayName: String, val mpvValue: String) {
    OFF("Оригинал ASS", "no"),
    SCALE("Только масштаб", "scale"),
    FORCE("Свой стиль", "force"),
}

@Serializable
data class AnimePlayerOverride(
    val anime4kPreset: Anime4kPreset? = null,
    val speed: Float? = null,
    val subDelayMs: Int? = null,
    val audioDelayMs: Int? = null,
    val aspectMode: String? = null,
    val debandEnabled: Boolean? = null,
    val audioBoostPercent: Int? = null,
    val hwDecMode: HwDecMode? = null,
)

@Serializable
data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicSystemColor: Boolean = false,
    val oledDarkMode: Boolean = true,
    val trueAmoledBlack: Boolean = false,
    val themePalette: ThemePalette = ThemePalette.LAVENDER,
    val dynamicPosterTheme: Boolean = true,
    val voiceoverPriority: List<String> = DEFAULT_VOICEOVER_PRIORITY,
    val anime4kPreset: Anime4kPreset = Anime4kPreset.OFF,
    val hwDecMode: HwDecMode = HwDecMode.AUTO,
    val debandEnabled: Boolean = false,
    val audioBoostPercent: Int = 100,
    val nightAudioMode: Boolean = false,
    val subFontScale: Float = 1.0f,
    val subPosPercent: Int = 100,
    val subAssOverride: SubAssOverrideMode = SubAssOverrideMode.OFF,
    val subBackgroundBox: Boolean = false,
    val backgroundAudioEnabled: Boolean = false,
    val autoSkipOpening: Boolean = false,
    val autoSkipEnding: Boolean = false,
    val autoNextEpisode: Boolean = true,
    val autoNextCountdownSec: Int = 5,
    val doubleTapSeekSec: Int = 10,
    val holdPlaybackSpeed: Float = 2.0f,
    val markWatchedThresholdPercent: Int = 85,
    val autoDownloadNextCount: Int = 0,
    val autoDownloadWifiOnly: Boolean = true,
    val autoDeleteWatchedDownloads: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val notifyIntervalHours: Int = 3,
    val extensionRepoUrls: List<String> = emptyList(),
    val trustedExtensionSignatures: Map<String, String> = emptyMap(),
    val githubUpdateRepo: String = "",
    val searchHistory: List<String> = emptyList(),
    val antiSpoilerMode: Boolean = false,
    val hideFillers: Boolean = false,
    val incognitoMode: Boolean = false,
    val offlineMode: Boolean = false,
    val appLockEnabled: Boolean = false,
    val hideRecentPreview: Boolean = false,
    val pinnedAnimeIds: Set<String> = emptySet(),
    val autoBackupIntervalDays: Int = 0,
    val autoBackupWifiOnly: Boolean = true,
    val torrServeUrl: String = "",
    val perAnimeOverrides: Map<String, AnimePlayerOverride> = emptyMap(),
    val onboardingCompleted: Boolean = false,
    val seekStepSeconds: Int = 10,
    val controlsTimeoutSeconds: Int = 4,
    val autoplayNextEpisode: Boolean = false,
) {
    companion object {
        val DEFAULT_VOICEOVER_PRIORITY = listOf(
            "AniLiberty",
            "Studio Band",
            "Dream Cast",
            "AniDUB",
            "Jam Club",
            "SovetRomantica",
            "SHIZA Project",
            "Субтитры",
        )
    }
}
