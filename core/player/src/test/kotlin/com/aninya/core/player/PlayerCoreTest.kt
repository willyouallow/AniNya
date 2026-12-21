package com.aninya.core.player

import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.ProxyConfig
import com.aninya.core.model.ProxyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerCoreTest {

    @Test
    fun `anime4k shader chains match presets`() {
        assertTrue(Anime4kShaderManager.shaderFilesFor(Anime4kPreset.OFF).isEmpty())
        assertEquals(2, Anime4kShaderManager.shaderFilesFor(Anime4kPreset.FAST).size)
        assertEquals(6, Anime4kShaderManager.shaderFilesFor(Anime4kPreset.BALANCED).size)
        assertEquals(7, Anime4kShaderManager.shaderFilesFor(Anime4kPreset.HIGH).size)
    }

    @Test
    fun `media track formats label cleanly`() {
        val trackWithTitle = MediaTrack(1, TrackType.SUBTITLE, "Русские (ASS)", "rus", true)
        assertEquals("Русские (ASS) (RUS)", trackWithTitle.displayLabel)

        val fallbackAudio = MediaTrack(2, TrackType.AUDIO, null, "jpn", false)
        assertEquals("JPN", fallbackAudio.displayLabel)

        val bareTrack = MediaTrack(3, TrackType.AUDIO, null, null, false)
        assertEquals("Дорожка #3", bareTrack.displayLabel)
    }

    @Test
    fun `mpv proxy respects split routing, socks5, local urls and RFC 3986 userinfo encoding`() {
        val socksProxy = ProxyConfig(
            type = ProxyType.SOCKS5,
            host = "proxy.example.org",
            port = 1080,
            username = "my user",
            password = "p@ss word:1",
            splitRoutingEnabled = true,
            proxiedDomains = listOf("cdn.blocked.net"),
        )
        // Не в списке proxiedDomains -> без прокси
        assertEquals("", MpvPlayerEngine.resolveMpvProxyUrl(socksProxy, "https://fast.cdn.ru/ep1.m3u8"))
        // В списке proxiedDomains -> SOCKS5 с %20 (RFC 3986, а не '+')
        assertEquals(
            "socks5://my%20user:p%40ss%20word%3A1@proxy.example.org:1080",
            MpvPlayerEngine.resolveMpvProxyUrl(socksProxy, "https://eu.cdn.blocked.net/ep1.m3u8"),
        )
        // Локальный файл никогда не идёт через прокси
        assertEquals("", MpvPlayerEngine.resolveMpvProxyUrl(socksProxy.copy(splitRoutingEnabled = false), "/storage/emulated/0/ep1.mkv"))
    }

    @Test
    fun `local stream detection and mpvArgs allowlist enforce security`() {
        assertTrue(MpvPlayerEngine.isLocalStreamUrl("/data/user/0/ep1.mkv"))
        assertTrue(MpvPlayerEngine.isLocalStreamUrl("file:///storage/emulated/0/ep1.mp4"))
        assertTrue(MpvPlayerEngine.isLocalStreamUrl("fdclose://42"))
        assertFalse(MpvPlayerEngine.isLocalStreamUrl("https://cdn.example.com/playlist.m3u8"))

        val filtered = MpvPlayerEngine.filterSafeMpvArgs(
            mapOf(
                "referrer" to "https://example.com/",
                "script" to "/tmp/evil.lua",
                "tls-verify" to "no",
                "demuxer-lavf-o" to "allowed_extensions=ALL",
                "stream-lavf-o" to "allowed_extensions=ALL",
                "hls-bitrate" to "max",
            ),
        )
        assertEquals(mapOf("referrer" to "https://example.com/", "hls-bitrate" to "max"), filtered)
    }

    @Test
    fun `local cast HLS playlist rewrites relative segments and AES keys to proxy URLs`() {
        val playlist = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-KEY:METHOD=AES-128,URI="keys/enc.key"
            #EXTINF:6.0,
            seg_001.ts
            https://other.cdn.example/seg_002.ts
        """.trimIndent()

        val rewritten = LocalCastServer.rewriteHlsPlaylist(
            playlistText = playlist,
            baseUrl = "https://video.example.com/anime/ep1/index.m3u8",
        )
        val expectedKey = LocalCastServer.encodeBase64Url("https://video.example.com/anime/ep1/keys/enc.key")
        val expectedSeg1 = LocalCastServer.encodeBase64Url("https://video.example.com/anime/ep1/seg_001.ts")
        val expectedSeg2 = LocalCastServer.encodeBase64Url("https://other.cdn.example/seg_002.ts")

        assertTrue(rewritten.contains("""URI="/proxy?u=$expectedKey""""))
        assertTrue(rewritten.contains("/proxy?u=$expectedSeg1"))
        assertTrue(rewritten.contains("/proxy?u=$expectedSeg2"))
    }
}
