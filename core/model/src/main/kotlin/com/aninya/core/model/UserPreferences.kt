package com.aninya.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class Anime4kPreset(val displayName: String, val badge: String) {
    OFF("Выкл", "Off"),
    FAST("Быстрый (Restore S)", "Anime4K: S"),
    BALANCED("Сбалансированный (Mode A)", "Anime4K: A"),
    HIGH("Максимальный (Mode A+A)", "Anime4K: A+"),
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
data class AnimePlayerOverride(
    val anime4kPreset: Anime4kPreset? = null,
    val speed: Float? = null,
    val subDelayMs: Int? = null,
    val audioDelayMs: Int? = null,
    val aspectMode: String? = null,
    val debandEnabled: Boolean? = null,
    val audioBoostPercent: Int? = null,
)

@Serializable
data class UserPreferences(
    val oledDarkMode: Boolean = true,
    val trueAmoledBlack: Boolean = false,
    val themePalette: ThemePalette = ThemePalette.LAVENDER,
    val dynamicPosterTheme: Boolean = true,
    val voiceoverPriority: List<String> = DEFAULT_VOICEOVER_PRIORITY,
    val anime4kPreset: Anime4kPreset = Anime4kPreset.OFF,
    val debandEnabled: Boolean = false,
    val audioBoostPercent: Int = 100,
    val nightAudioMode: Boolean = false,
    val subFontScale: Float = 1.0f,
    val backgroundAudioEnabled: Boolean = false,
    val autoSkipOpening: Boolean = false,
    val autoSkipEnding: Boolean = false,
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
    val appLockEnabled: Boolean = false,
    val hideRecentPreview: Boolean = false,
    val perAnimeOverrides: Map<String, AnimePlayerOverride> = emptyMap(),
    val onboardingCompleted: Boolean = false,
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
