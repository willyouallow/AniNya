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
