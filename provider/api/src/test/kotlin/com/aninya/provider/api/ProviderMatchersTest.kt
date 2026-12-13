package com.aninya.provider.api

import com.aninya.core.model.Anime
import com.aninya.core.model.VoiceoverOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ProviderMatchersTest {

    @Test
    fun `normalizeStudio maps Russian and English aliases cleanly`() {
        assertEquals("AniLiberty", VoiceoverExtractor.normalizeStudio("Kodik — AniLibria (1080p)"))
        assertEquals("Studio Band", VoiceoverExtractor.normalizeStudio("Студийная Банда"))
        assertEquals("Субтитры", VoiceoverExtractor.normalizeStudio("Русские субтитры"))
    }

    @Test
    fun `sortByUserPriority respects preferred studio order`() {
        val options = listOf(
            VoiceoverOption("p1", "AniDUB", "AniDUB", episodesCount = 12),
            VoiceoverOption("p2", "Studio Band", "Студийная Банда", episodesCount = 12),
            VoiceoverOption("p3", "AniLiberty", "AniLiberty", episodesCount = 12),
        )
        val sorted = VoiceoverExtractor.sortByUserPriority(
            options = options,
            priority = listOf("AniLiberty", "Studio Band", "AniDUB"),
        )
        assertEquals(listOf("AniLiberty", "Studio Band", "AniDUB"), sorted.map { it.studioName })
    }

    @Test
    fun `SourceTitleMatcher selects exact year and closest title`() {
        val anime = Anime(
            id = "libria:1",
            titleRu = "Поднятие уровня в одиночку",
            titleEn = "Solo Leveling",
            year = 2024,
        )
        val hits = listOf(
            ProviderSearchHit("ext", "/2", "Поднятие уровня в одиночку 2", year = 2025),
            ProviderSearchHit("ext", "/1", "Поднятие уровня в одиночку", year = 2024),
        )
        val best = SourceTitleMatcher.findBestMatch(anime, hits)
        assertNotNull(best)
        assertEquals("/1", best?.remoteIdOrUrl)
    }
}
