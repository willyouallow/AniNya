package com.aninya.data.catalog

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrServeAndLocalFolderTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `TorrServeClient normalizes server urls and validates torrent links`() {
        assertEquals("http://127.0.0.1:8090", TorrServeClient.normalizeServerUrl("127.0.0.1:8090/"))
        assertEquals("https://ts.local:8443/api", TorrServeClient.normalizeServerUrl("https://ts.local:8443/api///"))
        assertNull(TorrServeClient.normalizeServerUrl("ftp://127.0.0.1:8090"))
        assertNull(TorrServeClient.normalizeServerUrl(""))

        assertTrue(TorrServeClient.isValidTorrentLink("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"))
        assertTrue(TorrServeClient.isValidTorrentLink("0123456789abcdef0123456789abcdef01234567"))
        assertTrue(TorrServeClient.isValidTorrentLink("https://tracker.example/test.torrent"))
        assertFalse(TorrServeClient.isValidTorrentLink("not-a-torrent"))
    }

    @Test
    fun `TorrServeClient parses both flat file_stats and nested TorrServer data json`() {
        val raw = """
            [
              {
                "hash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                "title": "Frieren BDRip",
                "torrent_size": 12000000000,
                "file_stats": [
                  {"id": 1, "path": "Frieren/[SubsPlease] Frieren - 01.mkv", "length": 1400000000},
                  {"id": 2, "path": "Frieren/cover.jpg", "length": 120000}
                ]
              },
              {
                "hash": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                "name": "Solo Leveling",
                "data": "{\"TorrServer\":{\"Files\":[{\"id\":1,\"path\":\"EP01.mkv\",\"length\":800000000}]}}"
              }
            ]
        """.trimIndent()

        val torrents = TorrServeClient.parseTorrentsArray(raw, json)
        assertEquals(2, torrents.size)
        assertEquals("Frieren BDRip", torrents[0].title)
        assertEquals(1, torrents[0].videoFiles.size)
        assertEquals("[SubsPlease] Frieren - 01.mkv", torrents[0].videoFiles.first().fileName)

        assertEquals("Solo Leveling", torrents[1].title)
        assertEquals(1, torrents[1].videoFiles.size)
        assertEquals("EP01.mkv", torrents[1].videoFiles.first().fileName)

        val streamUrl = TorrServeClient.buildStreamUrl(
            baseUrl = "http://127.0.0.1:8090",
            torrentHash = torrents[0].hash,
            file = torrents[0].videoFiles.first(),
        )
        assertTrue(streamUrl.startsWith("http://127.0.0.1:8090/stream/"))
        assertTrue(streamUrl.contains("link=${torrents[0].hash}"))
        assertTrue(streamUrl.contains("index=1"))
        assertTrue(streamUrl.endsWith("&play"))
    }

    @Test
    fun `LocalFolderMediaManager extracts episode numbers and matches sidecar subs and audio`() {
        assertEquals(1, LocalFolderMediaManager.extractEpisodeNumber("[SubsPlease] Sousou no Frieren - 01 (1080p).mkv"))
        assertEquals(12, LocalFolderMediaManager.extractEpisodeNumber("Anime.S02E12.BDRip.1080p.mkv"))
        assertEquals(5, LocalFolderMediaManager.extractEpisodeNumber("05.mp4"))

        val scan = LocalFolderMediaManager.buildSeriesScan(
            animeId = "local_folder:1234567890ab",
            folderName = "Frieren BDRip",
            videoFiles = listOf(
                LocalMediaFile(
                    documentUri = "content://doc/ep01.mkv",
                    displayName = "[SubsPlease] Frieren - 01 (1080p).mkv",
                ),
                LocalMediaFile(
                    documentUri = "content://doc/ep02.mkv",
                    displayName = "[SubsPlease] Frieren - 02 (1080p).mkv",
                ),
            ),
            subtitleFiles = listOf(
                LocalMediaFile(
                    documentUri = "content://doc/ep01.ass",
                    displayName = "[SubsPlease] Frieren - 01 (1080p).ass",
                    folderHint = "Subtitles",
                ),
            ),
            audioFiles = listOf(
                LocalMediaFile(
                    documentUri = "content://doc/ep01.mka",
                    displayName = "Frieren - 01 (Ru).mka",
                    folderHint = "Rus Sound",
                ),
            ),
        )

        assertEquals(2, scan.episodes.size)
        val ep1Streams = scan.streamsByEpisode[1]
        assertNotNull(ep1Streams)
        assertEquals("content://doc/ep01.mkv", ep1Streams!!.first().url)
        assertEquals(1, ep1Streams.first().subtitleTrackUrls.size)
        assertEquals("content://doc/ep01.ass", ep1Streams.first().subtitleTrackUrls.first().url)
        assertEquals(1, ep1Streams.first().audioTrackUrls.size)
        assertEquals("content://doc/ep01.mka", ep1Streams.first().audioTrackUrls.first().url)
    }

    @Test
    fun `JikanEpisodeClient parses OP and ED themes cleanly`() {
        val raw = """
            {
              "data": {
                "openings": ["1: \"Yuusha\" by YOASOBI (eps 1-16)", "2: \"Haru\" by Yorushika (eps 17-28)"],
                "endings": ["1: \"Anytime Anywhere\" by milet"]
              }
            }
        """.trimIndent()
        val themes = JikanEpisodeClient.parseThemesJson(raw, json)
        assertEquals(2, themes.openings.size)
        assertEquals(1, themes.endings.size)
        assertTrue(themes.openings.first().contains("YOASOBI"))
    }
}
