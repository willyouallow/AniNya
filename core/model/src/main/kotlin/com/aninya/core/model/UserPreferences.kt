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
data class UserPreferences(
    val oledDarkMode: Boolean = true,
    val dynamicPosterTheme: Boolean = true,
    val voiceoverPriority: List<String> = DEFAULT_VOICEOVER_PRIORITY,
    val anime4kPreset: Anime4kPreset = Anime4kPreset.OFF,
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
