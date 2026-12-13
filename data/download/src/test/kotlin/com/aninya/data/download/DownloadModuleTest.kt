package com.aninya.data.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadModuleTest {

    @Test
    fun `hls parser selects highest variant from master playlist`() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=854x480
            480p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080
            1080p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2400000,RESOLUTION=1280x720
            720p/index.m3u8
        """.trimIndent()

        assertTrue(HlsPlaylistParser.isMasterPlaylist(master))
        val variants = HlsPlaylistParser.parseMasterVariants(master, "https://cdn.example/ep1/master.m3u8")
        assertEquals(3, variants.size)
        assertEquals(1080, variants.first().resolutionHeight)
        assertEquals("https://cdn.example/ep1/1080p/index.m3u8", variants.first().url)
    }

    @Test
    fun `hls media parser resolves init map and relative segment urls`() {
        val media = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:4.0,
            seg_001.m4s
            #EXTINF:4.0,
            https://other.cdn/seg_002.m4s
        """.trimIndent()

        assertFalse(HlsPlaylistParser.isMasterPlaylist(media))
        val parsed = HlsPlaylistParser.parseMediaPlaylist(media, "https://cdn.example/ep1/1080p/index.m3u8")
        assertEquals("https://cdn.example/ep1/1080p/init.mp4", parsed.initSegmentUrl)
        assertEquals(2, parsed.segmentUrls.size)
        assertEquals("https://cdn.example/ep1/1080p/seg_001.m4s", parsed.segmentUrls[0])
        assertEquals("https://other.cdn/seg_002.m4s", parsed.segmentUrls[1])
        assertFalse(parsed.hasEncryptionKey)
    }

    @Test
    fun `smart notify triggers only for preferred studio with newer episode`() {
        assertEquals(
            9,
            SmartNotifyWorker.findNewStudioEpisode(
                availableEpisodeNumbers = listOf(1, 2, 8, 9),
                availableStudios = listOf("AniLiberty", "Studio Band"),
                preferredStudio = "AniLiberty",
                lastNotifiedEpisode = 8,
            ),
        )
        // Не уведомляем, если серия уже была уведомлена
        assertNull(
            SmartNotifyWorker.findNewStudioEpisode(
                availableEpisodeNumbers = listOf(1, 2, 8),
                availableStudios = listOf("AniLiberty"),
                preferredStudio = "AniLiberty",
                lastNotifiedEpisode = 8,
            ),
        )
        // Не уведомляем, если нужная студия ещё не выпустила серию
        assertNull(
            SmartNotifyWorker.findNewStudioEpisode(
                availableEpisodeNumbers = listOf(1, 2, 9),
                availableStudios = listOf("AniDUB", "Субтитры"),
                preferredStudio = "AniLiberty",
                lastNotifiedEpisode = 8,
            ),
        )
    }
}
