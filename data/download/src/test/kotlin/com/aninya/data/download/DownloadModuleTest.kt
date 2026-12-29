package com.aninya.data.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.aninya.core.model.DownloadStatus

class DownloadModuleTest {
    @Test
    fun specialsUsePlaybackOrderInNotificationsAndPrefetch() {
        val special = com.aninya.core.model.episodeKey(2.5)
        val episodes = listOf(4, 1, special, 2, 4)
        assertEquals(listOf(special, 4), upcomingEpisodes(episodes, 2, 3))
        assertEquals(listOf(4), upcomingEpisodes(episodes, special, 2))
        fun latest(numbers: List<Int>, previous: Int, count: Int) =
            SmartNotifyWorker.findNewStudioEpisode(numbers, listOf("dub"), "dub", previous, count)
        assertEquals(special, latest(listOf(special, 1, 2), 2, 3))
        assertNull(latest(listOf(2, 1), special, 2))
        assertNull(latest(episodes, special, 0))
        assertEquals(4, latest(episodes, special, 4))
    }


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

    @Test
    fun `hls offline rewriter maps init segment, aes128 key and segments to local files`() {
        val media = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:6
            #EXT-X-MAP:URI="init.mp4"
            #EXT-X-KEY:METHOD=AES-128,URI="keys/ep1.key",IV=0x00000000000000000000000000000001
            #EXTINF:4.0,
            seg_001.m4s
            #EXTINF:4.0,
            https://other.cdn/seg_002.m4s
        """.trimIndent()
        val baseUrl = "https://cdn.example/ep1/1080p/index.m3u8"
        val parsed = HlsPlaylistParser.parseMediaPlaylist(media, baseUrl)

        assertTrue(parsed.hasEncryptionKey)
        assertEquals(listOf("https://cdn.example/ep1/1080p/keys/ep1.key"), parsed.keyUrls)

        val rewritten = HlsPlaylistParser.rewriteForOffline(
            content = media,
            baseUrl = baseUrl,
            initLocalName = "init.mp4",
            keyUrlToLocalName = mapOf("https://cdn.example/ep1/1080p/keys/ep1.key" to "key_0.bin"),
            segmentLocalNames = listOf("seg_00000.m4s", "seg_00001.m4s"),
        )
        assertTrue(rewritten.contains("#EXT-X-MAP:URI=\"init.mp4\""))
        assertTrue(rewritten.contains("URI=\"key_0.bin\""))
        assertTrue(rewritten.contains("IV=0x00000000000000000000000000000001"))
        assertTrue(rewritten.contains("seg_00000.m4s"))
        assertTrue(rewritten.contains("seg_00001.m4s"))
        assertTrue(rewritten.endsWith("#EXT-X-ENDLIST"))
    }

    @Test
    fun `matchesPrefixSafely prevents Studio from deleting Studio_Band files`() {
        val studioPrefix = DownloadEpisodeWorker.safeBasePrefix("shiki_1", 1, "Studio")
        assertTrue(DownloadEpisodeWorker.matchesPrefixSafely("${studioPrefix}.mp4", studioPrefix))
        assertTrue(DownloadEpisodeWorker.matchesPrefixSafely("${studioPrefix}.mp4.part", studioPrefix))
        assertTrue(DownloadEpisodeWorker.matchesPrefixSafely("${studioPrefix}_hls", studioPrefix))
        assertFalse(DownloadEpisodeWorker.matchesPrefixSafely("${studioPrefix}_Band.mp4", studioPrefix))
        assertFalse(DownloadEpisodeWorker.matchesPrefixSafely("${studioPrefix}_Band_hls", studioPrefix))
    }

    @Test
    fun `season offset is independent from studio count`() {
        assertEquals(16, SmartNotifyWorker.findNewStudioEpisode(
            listOf(13, 14, 15, 16), listOf("V"), "V", 15, studioEpisodeCount = 4,
        ))
    }

    @Test
    fun `file identity includes voice quality and provider`() {
        val keys = listOf(
            downloadKey("a", 1, "p", "v", "720"),
            downloadKey("a", 1, "q", "v", "720"),
            downloadKey("a", 1, "p", "v", "1080"),
            downloadKey("a", 1, "p", "v!", "720"),
            downloadKey("a", 1, "p", "v?", "720"),
        )
        assertEquals(5, keys.distinct().size)
    }

    @Test
    fun `throttle only intermediate download writes`() {
        val status = DownloadStatus.DOWNLOADING
        assertTrue(DownloadEpisodeWorker.shouldWriteProgress(status, null, 0))
        assertFalse(DownloadEpisodeWorker.shouldWriteProgress(status, 1, 750))
        assertTrue(DownloadEpisodeWorker.shouldWriteProgress(status, 1, 751))
        assertTrue(DownloadEpisodeWorker.shouldWriteProgress(DownloadStatus.COMPLETED, 2, 3))
        assertTrue(DownloadEpisodeWorker.shouldWriteProgress(DownloadStatus.FAILED, 2, 3))
    }

    @Test
    fun `hls preserves byte ranges multi map and default alternate audio`() {
        val base = "https://cdn.example/show/master.m3u8"
        val master = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="dub",DEFAULT=NO,URI="other.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="dub",DEFAULT=YES,URI="default.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=4000,AUDIO="dub"
            video.m3u8
        """.trimIndent()
        val variant = HlsPlaylistParser.parseMasterVariants(master, base).single()
        assertEquals("https://cdn.example/show/default.m3u8", variant.audioPlaylistUrl)
        val media = """
            #EXTM3U
            #EXT-X-MAP:URI="a.mp4",BYTERANGE="200@0"
            #EXT-X-BYTERANGE:300@200
            a.mp4
            #EXT-X-DISCONTINUITY
            #EXT-X-MAP:URI="b.mp4"
            #EXT-X-BYTERANGE:400@100
            b.mp4
        """.trimIndent()
        val parsed = HlsPlaylistParser.parseMediaPlaylist(media, variant.url)
        assertEquals(2, parsed.initSegmentUrls.size)
        val names = listOf("1.mp4", "2.mp4")
        val local = HlsPlaylistParser.rewriteForOffline(
            media, variant.url, null, emptyMap(), names, parsed.initSegmentUrls.zip(names).toMap(), keepRanges = true,
        )
        assertTrue(local.contains("#EXT-X-MAP:URI=\"1.mp4\",BYTERANGE=\"200@0\""))
        assertTrue(local.contains("#EXT-X-MAP:URI=\"2.mp4\""))
        assertTrue(local.contains("#EXT-X-BYTERANGE:400@100\n2.mp4"))
    }

    @Test
    fun onlyResumeTheRequestedByteRange() {
        assertEquals(900L, DownloadEpisodeWorker.validatedRangeTotal("bytes 100-899/900", 100, 800))
        assertEquals(null, DownloadEpisodeWorker.validatedRangeTotal("bytes 99-899/900", 100, 801))
        assertEquals(null, DownloadEpisodeWorker.validatedRangeTotal("bytes 100-899/900", 100, 799))
        assertEquals(null, DownloadEpisodeWorker.validatedRangeTotal("bytes 100-900/900", 100, 801))
        assertEquals(null, DownloadEpisodeWorker.validatedRangeTotal(null, 100, 800))
    }

    @Test
    fun changedPlaylistInvalidatesSegmentsWithReusedUrls() {
        val url = "https://cdn.example/show.m3u8"
        val first = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:1\na.ts"
        val second = first.replace(":1", ":2")
        assertFalse(DownloadEpisodeWorker.playlistFingerprint(first, url) ==
            DownloadEpisodeWorker.playlistFingerprint(second, url))
    }
}
