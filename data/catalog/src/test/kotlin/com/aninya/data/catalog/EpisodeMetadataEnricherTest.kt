package com.aninya.data.catalog

import com.aninya.core.model.Episode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeMetadataEnricherTest {

    @Test
    fun `transfers AniLiberty previews, russian titles, durations and skip intervals to external episodes`() {
        val builtIn = listOf(
            Episode(
                animeId = "shiki:52991",
                number = 1,
                title = "Конец путешествия",
                previewUrl = "https://aniliberty.top/ep1.jpg",
                durationSeconds = 1680,
                openingStartSec = 90,
                openingEndSec = 180,
            ),
            Episode(
                animeId = "shiki:52991",
                number = 2,
                title = "Вовсе не обязательно быть магом",
                previewUrl = "https://aniliberty.top/ep2.jpg",
                durationSeconds = 1440,
            ),
        ).associateBy { it.number }

        val external = listOf(
            Episode(animeId = "shiki:52991", number = 1, title = "Серия 1 [AniDUB]", previewUrl = null),
            Episode(animeId = "shiki:52991", number = 2, title = "Особое название от студии", previewUrl = null),
        )

        val enriched = EpisodeMetadataEnricher.enrich(external, builtInByNumber = builtIn)
        assertEquals("https://aniliberty.top/ep1.jpg", enriched[0].previewUrl)
        assertEquals("Конец путешествия", enriched[0].title)
        assertEquals(1680, enriched[0].durationSeconds)
        assertEquals(90, enriched[0].openingStartSec)
        assertEquals(180, enriched[0].openingEndSec)

        // Уникальное нешаблонное название от расширения сохраняется, но превью и длительность подтягиваются.
        assertEquals("https://aniliberty.top/ep2.jpg", enriched[1].previewUrl)
        assertEquals("Особое название от студии", enriched[1].title)
        assertEquals(1440, enriched[1].durationSeconds)
    }

    @Test
    fun `falls back to AniList streamingEpisodes with automatic season-offset matching`() {
        // Ситуация как у Solo Leveling S2: AniList хранит 13..15 в обратном порядке,
        // а внешнее расширение нумерует 2-й сезон как 1..3.
        val parsed = AniListClient.parseStreamingEpisodes(
            listOf(
                "Episode 15 - Still a Long Way to Go" to "https://img.example/ep15.jpg",
                "Episode 14 - I Suppose You Aren't Aware" to "https://img.example/ep14.jpg",
                "Episode 13 - You Aren't E-Rank, Are You?" to "https://img.example/ep13.jpg",
            ),
        )
        assertEquals(listOf(13, 14, 15), parsed.map { it.episodeNumber })
        assertEquals("You Aren't E-Rank, Are You?", parsed.first().title)

        val external = listOf(
            Episode(animeId = "shiki:58567", number = 1, title = "1 серия"),
            Episode(animeId = "shiki:58567", number = 2, title = "2 серия"),
            Episode(animeId = "shiki:58567", number = 3, title = "3 серия"),
        )
        val extras = AnimeRichExtras(
            episodeDurationMin = 24,
            episodePreviews = parsed,
        )

        val enriched = EpisodeMetadataEnricher.enrich(external, extras = extras)
        assertEquals("https://img.example/ep13.jpg", enriched[0].previewUrl)
        assertEquals("You Aren't E-Rank, Are You?", enriched[0].title)
        assertEquals(1440, enriched[0].durationSeconds)

        assertEquals("https://img.example/ep14.jpg", enriched[1].previewUrl)
        assertEquals("I Suppose You Aren't Aware", enriched[1].title)

        assertEquals("https://img.example/ep15.jpg", enriched[2].previewUrl)
        assertEquals("Still a Long Way to Go", enriched[2].title)
    }

    @Test
    fun `falls back to Shikimori screenshots and hides redundant generic titles`() {
        val external = listOf(
            Episode(animeId = "shiki:1", number = 1, title = "Серия 1"),
            Episode(animeId = "shiki:1", number = 2, title = "Episode 2"),
            Episode(animeId = "shiki:1", number = 3, title = "3"),
        )
        val extras = AnimeRichExtras(
            screenshots = listOf(
                "https://shikimori.io/s1.jpg",
                "https://shikimori.io/s2.jpg",
            ),
        )

        val enriched = EpisodeMetadataEnricher.enrich(external, extras = extras)
        assertEquals("https://shikimori.io/s1.jpg", enriched[0].previewUrl)
        assertEquals("https://shikimori.io/s2.jpg", enriched[1].previewUrl)
        assertEquals("https://shikimori.io/s1.jpg", enriched[2].previewUrl)
        assertNull(enriched[0].title)
        assertNull(enriched[1].title)
        assertNull(enriched[2].title)
    }

    @Test
    fun `detects generic vs meaningful episode titles accurately`() {
        assertTrue(EpisodeMetadataEnricher.isGenericEpisodeTitle("Серия 1"))
        assertTrue(EpisodeMetadataEnricher.isGenericEpisodeTitle("12 серия"))
        assertTrue(EpisodeMetadataEnricher.isGenericEpisodeTitle("Episode 5 (AniDUB)"))
        assertTrue(EpisodeMetadataEnricher.isGenericEpisodeTitle("Ep. 03 [Sub]"))
        assertFalse(EpisodeMetadataEnricher.isGenericEpisodeTitle("Конец путешествия"))
        assertFalse(EpisodeMetadataEnricher.isGenericEpisodeTitle("1 серия — Спецвыпуск"))
    }
}
