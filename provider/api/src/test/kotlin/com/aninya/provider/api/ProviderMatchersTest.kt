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

    @Test
    fun `SourceTitleMatcher rejects Monster matching Monster Musume even without year`() {
        val monster = Anime(
            id = "shiki:19",
            titleRu = "Монстр",
            titleEn = "Monster",
            titleRomaji = "Monster",
            year = 2004,
            episodesTotal = 74,
        )
        val wrongHits = listOf(
            ProviderSearchHit("aniliberty", "100", "Девушка-монстр", year = 2015),
            ProviderSearchHit("aniliberty", "101", "Девушка-монстр", year = null),
            ProviderSearchHit("aniliberty", "102", "Monster Musume no Iru Nichijou", year = null),
            ProviderSearchHit("aniliberty", "103", "Повседневная жизнь с девушкой-монстром", year = 2015),
        )
        assertEquals(null, SourceTitleMatcher.findBestMatch(monster, wrongHits))

        val rightHits = wrongHits + ProviderSearchHit("ext", "/monster", "Монстр (2004)", year = null)
        val matched = SourceTitleMatcher.findBestMatch(monster, rightHits)
        assertNotNull(matched)
        assertEquals("/monster", matched?.remoteIdOrUrl)
    }

    @Test
    fun `SourceTitleMatcher rejects cross-decade remake mismatch`() {
        val brotherhood = Anime(
            id = "shiki:5114",
            titleRu = "Стальной алхимик: Братство",
            titleEn = "Fullmetal Alchemist: Brotherhood",
            year = 2009,
        )
        val oldFma = listOf(
            ProviderSearchHit("ext", "/fma-2003", "Стальной алхимик", year = 2003),
        )
        assertEquals(null, SourceTitleMatcher.findBestMatch(brotherhood, oldFma))
    }

    @Test
    fun `VoiceoverExtractor keeps subtitle tracks distinct from AniLiberty dub`() {
        assertEquals("AniLiberty", VoiceoverExtractor.normalizeStudio("AniLibria"))
        assertEquals("AniLiberty", VoiceoverExtractor.normalizeStudio("AniLibria.TV"))
        assertEquals("AniLiberty (Субтитры)", VoiceoverExtractor.normalizeStudio("AniLibria (Субтитры)"))
        assertEquals("AniLiberty (Субтитры)", VoiceoverExtractor.normalizeStudio("AniLibria Sub"))
        assertEquals("Субтитры", VoiceoverExtractor.normalizeStudio("Русские субтитры"))
    }
}
