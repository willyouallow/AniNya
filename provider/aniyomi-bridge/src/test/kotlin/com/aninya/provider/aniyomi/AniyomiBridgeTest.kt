package com.aninya.provider.aniyomi

import com.aninya.core.common.AppResult
import eu.kanade.tachiyomi.animesource.AnimeCatalogueSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addPerKeyFactory
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.get

class AniyomiBridgeTest {

    @Test
    fun `parses extension index json cleanly`() {
        val raw = """
            [
              {
                "name": "Aniyomi: SampleRU",
                "pkg": "eu.kanade.tachiyomi.animeextension.ru.sampleru",
                "apk": "aniyomi-ru.sampleru-v16.3.apk",
                "lang": "ru",
                "code": 3,
                "version": "16.3",
                "nsfw": 0,
                "sources": [{"name": "SampleRU", "lang": "ru", "id": "123", "baseUrl": "https://example.org"}]
              }
            ]
        """.trimIndent()
        val json = Json { ignoreUnknownKeys = true }
        val base = "https://example.org/extensions/repo"
        val list = AniyomiExtensionManager.parseRepoIndexJson(json, raw, base)

        assertEquals(1, list.size)
        assertEquals("SampleRU", list.first().name)
        assertEquals("$base/apk/aniyomi-ru.sampleru-v16.3.apk", list.first().apkUrl)
        assertEquals("ru", list.first().lang)
    }

    @Test
    fun `adapter extracts voiceovers, episodes, headers and tracks`() = runTest {
        val fakeSource = object : AnimeCatalogueSource {
            override val id: Long = 42L
            override val name: String = "FakeRU"
            override val lang: String = "ru"
            override val supportsLatest: Boolean = true
            override fun getFilterList(): AnimeFilterList = AnimeFilterList()
            override suspend fun getPopularAnime(page: Int): AnimesPage = AnimesPage(emptyList(), false)
            override suspend fun getLatestUpdates(page: Int): AnimesPage = AnimesPage(emptyList(), false)

            override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
                val anime = SAnime.create().apply {
                    url = "/anime/solo-leveling"
                    title = "Поднятие уровня в одиночку (2024)"
                }
                return AnimesPage(listOf(anime), false)
            }

            override suspend fun getAnimeDetails(anime: SAnime): SAnime = anime

            override suspend fun getSeasonList(anime: SAnime): List<SAnime> =
                (7 downTo 1).map { season ->
                    SAnime.create().apply { url = "/season/$season"; season_number = season.toDouble() }
                }

            override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> = when {
                anime.url == "/multi" -> emptyList()
                anime.url.startsWith("/season/") -> listOf(1f, 1.5f, 2f).map { number ->
                    SEpisode.create().apply {
                        url = "${anime.url}/$number"
                        name = "Episode $number"
                        episode_number = number
                        scanlator = "Studio Band"
                    }
                }
                else -> listOf(
                SEpisode.create().apply {
                    url = "/ep/1"
                    name = "Серия 1"
                    episode_number = 1f
                    scanlator = "Студийная Банда"
                },
            )
            }

            override suspend fun getHosterList(episode: SEpisode): List<Hoster> = listOf(
                Hoster(
                    hosterName = "Kodik",
                    videoList = listOf(
                        Video(
                            videoUrl = "https://cdn.example${episode.url}/video.m3u8",
                            videoTitle = "Kodik - 1080p",
                            headers = Headers.headersOf("Referer", "https://kodik.example"),
                            subtitleTracks = listOf(Track("https://cdn.example/ru.ass", "Русские")),
                        ),
                    ),
                ),
            )

            override suspend fun getVideoList(hoster: Hoster): List<Video> = hoster.videoList.orEmpty()
        }

        val adapter = AniyomiExtensionAdapter(pkg = "ru.fake", source = fakeSource)
        val hits = (adapter.search("Поднятие") as AppResult.Success).data
        assertEquals(1, hits.size)
        assertEquals(2024, hits.first().year)

        val voiceovers = (adapter.getVoiceovers("/anime/solo-leveling") as AppResult.Success).data
        assertEquals("Studio Band", voiceovers.first().studioName)

        val streams = (adapter.getStreams("/anime/solo-leveling", 1, "Studio Band") as AppResult.Success).data
        assertEquals(1, streams.size)
        assertEquals("1080p", streams.first().quality)
        assertEquals("https://kodik.example", streams.first().headers["Referer"])
        assertEquals(1, streams.first().subtitleTrackUrls.size)
        val episodes = (adapter.getEpisodes("test", "/multi", null) as AppResult.Success).data
        assertEquals(21, episodes.size)
        assertEquals(listOf(1, -1500, 2, 3, -3500, 4), episodes.take(6).map { it.number })
        val special = (adapter.getStreams("/multi", -3500, null) as AppResult.Success).data.single()
        assertTrue(special.url.contains("/season/2/1.5/"))
        assertTrue((adapter.getStreams("/multi", 3, "missing") as AppResult.Success).data.isEmpty())
        assertTrue((adapter.getEpisodes("test", "/multi", "missing") as AppResult.Success).data.isEmpty())
    }

    @Test
    fun `injekt singleton and per-key factory resolve isolated instances`() {
        Injekt.addSingleton<String>("aninya-test-singleton")
        assertTrue(Injekt.get<String>() == "aninya-test-singleton")

        var calls = 0
        Injekt.addPerKeyFactory<String, Int> { k -> "val_${k}_${++calls}" }
        val first1 = Injekt.get<String>(101)
        val second1 = Injekt.get<String>(101)
        val first2 = Injekt.get<String>(202)
        assertEquals(first1, second1)
        assertTrue(first1 != first2)
    }

    @Test
    fun `extracts episode numbers without matching resolution or season numbers`() {
        val ep1 = SEpisode.create().apply { name = "[1080p] Сезон 2, Серия 5"; episode_number = -1f }
        val ep2 = SEpisode.create().apply { name = "[720p] S02E01 — Pilot"; episode_number = -1f }
        val ep0 = SEpisode.create().apply { name = "Episode 0"; episode_number = 0f }
        assertEquals(5, AniyomiExtensionAdapter.extractEpisodeNumber(ep1, 0))
        assertEquals(1, AniyomiExtensionAdapter.extractEpisodeNumber(ep2, 0))
        assertEquals(0, AniyomiExtensionAdapter.extractEpisodeNumber(ep0, 1))
        val special = SEpisode.create().apply { name = "[1080p] Серия 1,5"; episode_number = -1f }
        assertEquals(-1500, AniyomiExtensionAdapter.extractEpisodeNumber(special, 2))
    }

    @Test
    fun `preserves multi-season episodes, populates maxEpisodeNumber, propagates mpvArgs, and keeps clean voiceover`() = runTest {
        val fakeMultiSeasonSource = object : AnimeCatalogueSource {
            override val id: Long = 99L
            override val name: String = "MultiSeasonRU"
            override val lang: String = "ru"
            override val supportsLatest: Boolean = false
            override fun getFilterList(): AnimeFilterList = AnimeFilterList()
            override suspend fun getPopularAnime(page: Int): AnimesPage = AnimesPage(emptyList(), false)
            override suspend fun getLatestUpdates(page: Int): AnimesPage = AnimesPage(emptyList(), false)
            override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage =
                AnimesPage(emptyList(), false)
            override suspend fun getAnimeDetails(anime: SAnime): SAnime = anime

            override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> = listOf(
                SEpisode.create().apply { url = "/s1e1"; name = "Серия 1"; episode_number = 1f; scanlator = "CustomDub" },
                SEpisode.create().apply { url = "/s1e2"; name = "Серия 2"; episode_number = 2f; scanlator = "CustomDub" },
                SEpisode.create().apply { url = "/s2e1"; name = "Серия 1"; episode_number = 1f; scanlator = "CustomDub" },
                SEpisode.create().apply { url = "/s2e2"; name = "Серия 2"; episode_number = 2f; scanlator = "CustomDub" },
            )

            override suspend fun getHosterList(episode: SEpisode): List<Hoster> = listOf(
                Hoster(
                    hosterName = "Sibnet",
                    videoList = listOf(
                        Video(
                            videoUrl = "https://cdn.example${episode.url}.m3u8",
                            videoTitle = "720p",
                            mpvArgs = listOf("http-header-fields" to "X-Test: 1"),
                        ),
                    ),
                ),
            )

            override suspend fun getVideoList(hoster: Hoster): List<Video> = hoster.videoList.orEmpty()
        }

        val adapter = AniyomiExtensionAdapter(pkg = "ru.multi", source = fakeMultiSeasonSource)
        val voiceovers = (adapter.getVoiceovers("/anime/multi") as AppResult.Success).data
        assertEquals(1, voiceovers.size)
        assertEquals(4, voiceovers.first().episodesCount)
        assertEquals(4, voiceovers.first().maxEpisodeNumber)

        val episodes = (adapter.getEpisodes("anime-1", "/anime/multi", "CustomDub") as AppResult.Success).data
        assertEquals(listOf(1, 2, 3, 4), episodes.map { it.number })
        assertTrue(episodes[2].title.orEmpty().startsWith("[S2]"))

        val s2e1Streams = (adapter.getStreams("/anime/multi", 3, "CustomDub") as AppResult.Success).data
        assertEquals(1, s2e1Streams.size)
        assertEquals("https://cdn.example/s2e1.m3u8", s2e1Streams.first().url)
        assertEquals("CustomDub", s2e1Streams.first().voiceover)
        assertEquals("X-Test: 1", s2e1Streams.first().mpvArgs["http-header-fields"])
    }

    @Test
    fun `enforces https on repository urls and supports v16 Video state and mutable videoUrl`() {
        assertEquals(null, AniyomiExtensionManager.normalizeIndexUrl("http://example.org/repo/index.min.json"))
        assertEquals(
            "https://example.org/repo/index.min.json",
            AniyomiExtensionManager.normalizeIndexUrl("https://example.org/repo"),
        )
        val video = Video(videoUrl = "https://a.example/v.m3u8", videoTitle = "1080p")
        video.videoUrl = "https://b.example/v.m3u8"
        video.status = Video.State.READY
        assertEquals("https://b.example/v.m3u8", video.videoUrl)
        assertEquals(Video.State.READY, video.status)
    }
}
