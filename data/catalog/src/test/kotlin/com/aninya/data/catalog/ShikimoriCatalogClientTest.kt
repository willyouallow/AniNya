package com.aninya.data.catalog

import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.CatalogFilter
import com.aninya.core.model.CatalogSeason
import com.aninya.core.model.CatalogSort
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShikimoriCatalogClientTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `buildCatalogGraphQlArgs includes search, filters, season and genres together`() {
        val filter = CatalogFilter(
            query = "Фрирен",
            sort = CatalogSort.RATING,
            status = AnimeStatus.RELEASED,
            kind = AnimeKind.TV,
            year = 2023,
            season = CatalogSeason.AUTUMN,
            minScore = 8,
            genreIds = linkedSetOf("10", "2"),
        )
        val args = ShikimoriCatalogClient.buildCatalogGraphQlArgs(filter, page = 2, limit = 24)
        assertTrue(args.contains("page: 2"))
        assertTrue(args.contains("limit: 24"))
        assertTrue(args.contains("order: ranked"))
        assertTrue(args.contains("search: \"Фрирен\""))
        assertTrue(args.contains("status: \"released\""))
        assertTrue(args.contains("kind: \"tv\""))
        assertTrue(args.contains("season: \"autumn_2023\""))
        assertTrue(args.contains("score: 8"))
        assertTrue(args.contains("genre: \"10,2\""))
    }

    @Test
    fun `parses GraphQL anime response and strips BBCode tags from description`() {
        val payload = """
            {
              "data": {
                "animes": [
                  {
                    "id": "52991",
                    "malId": "52991",
                    "name": "Sousou no Frieren",
                    "russian": "Провожающая в последний путь Фрирен",
                    "english": "Frieren: Beyond Journey's End",
                    "score": 9.24,
                    "status": "released",
                    "kind": "tv",
                    "episodes": 28,
                    "episodesAired": 28,
                    "airedOn": {"year": 2023},
                    "poster": {"originalUrl": "https://shikimori.io/poster.jpg"},
                    "genres": [{"russian": "Фэнтези"}, {"russian": "Драма"}],
                    "description": "Отряд героя [character=186854]Химмеля[/character] победил."
                  }
                ]
              }
            }
        """.trimIndent()

        val list = ShikimoriCatalogClient.parseAnimesJsonForTest(json, payload)
        assertEquals(1, list.size)
        val anime = list.first()
        assertEquals("shiki:52991", anime.id)
        assertEquals(52991L, anime.shikimoriId)
        assertEquals("Провожающая в последний путь Фрирен", anime.titleRu)
        assertEquals(2023, anime.year)
        assertEquals(listOf("Фэнтези", "Драма"), anime.genres)
        assertEquals("Отряд героя Химмеля победил.", anime.description)
    }

    @Test
    fun `parses rich extras (studios, age rating, trailers, related) and similar list`() {
        val richRaw = """
            {
              "data": {
                "animes": [
                  {
                    "id": "52991",
                    "rating": "pg_13",
                    "duration": 24,
                    "nextEpisodeAt": "2026-12-20T15:00:00+03:00",
                    "studios": [{"name": "Madhouse"}],
                    "videos": [
                      {"name": "PV1", "url": "https://youtu.be/abc", "kind": "pv"},
                      {"name": "Ep 2", "url": "https://youtu.be/def", "kind": "episode_preview"}
                    ],
                    "screenshots": [
                      {"x332Url": "https://shikimori.io/s1_332.jpg", "originalUrl": "https://shikimori.io/s1.jpg"},
                      {"x332Url": null, "originalUrl": "https://shikimori.io/s2.jpg"}
                    ],
                    "related": [
                      {
                        "relationKind": "sequel",
                        "relationText": "Продолжение",
                        "anime": {
                          "id": "59978",
                          "malId": "59978",
                          "name": "Sousou no Frieren 2",
                          "russian": "Фрирен 2",
                          "score": 9.1,
                          "status": "anons",
                          "kind": "tv",
                          "airedOn": {"year": 2026},
                          "poster": {"originalUrl": "https://shikimori.io/f2.jpg"}
                        }
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val extras = ShikimoriCatalogClient.parseRichExtrasForTest(json, richRaw)
        assertEquals(listOf("Madhouse"), extras.studios)
        assertEquals("13+", extras.ageRating)
        assertEquals(24, extras.episodeDurationMin)
        assertEquals(1, extras.trailers.size)
        assertEquals("PV1", extras.trailers.first().name)
        assertEquals(
            listOf("https://shikimori.io/s1_332.jpg", "https://shikimori.io/s2.jpg"),
            extras.screenshots,
        )
        assertEquals(1, extras.related.size)
        assertEquals("Продолжение", extras.related.first().relationLabel)
        assertEquals("shiki:59978", extras.related.first().anime.id)

        val similarRaw = """
            [
              {
                "id": 33352,
                "name": "Violet Evergarden",
                "russian": "Вайолет Эвергарден",
                "image": {"original": "/system/animes/original/33352.jpg"},
                "kind": "tv",
                "score": "8.7",
                "status": "released",
                "aired_on": "2018-01-11",
                "episodes": 13
              }
            ]
        """.trimIndent()
        val similar = ShikimoriCatalogClient.parseSimilarAnimesForTest(json, similarRaw, "https://shikimori.io")
        assertEquals(1, similar.size)
        assertEquals("shiki:33352", similar.first().id)
        assertEquals("Вайолет Эвергарден", similar.first().titleRu)
        assertEquals("https://shikimori.io/system/animes/original/33352.jpg", similar.first().posterUrl)
        assertEquals(2018, similar.first().year)
    }
}
