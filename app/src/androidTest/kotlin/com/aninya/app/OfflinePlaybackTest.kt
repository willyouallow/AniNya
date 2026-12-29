package com.aninya.app

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.aninya.core.model.MediaTrack
import com.aninya.core.model.VideoStream
import com.aninya.core.player.MpvPlayerEngine
import com.aninya.core.player.PlayerState
import com.aninya.data.download.HlsPlaylistParser
import java.io.File
import java.util.UUID
import org.junit.Assert.assertTrue
import org.junit.Test

/** Six seconds of generated solid colour and silence, no remote media or audio output. */
class OfflinePlaybackTest {
    @Test
    fun playLocalHlsWithSeparateAudioThenReplaceFileAndResume() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val assets = instrumentation.context.assets
        val dir = File(context.cacheDir, "offline-test-" + UUID.randomUUID())
        check(dir.mkdir())
        val engine = MpvPlayerEngine(context)
        try {
            engine.mpv.setPropertyString("ao", "null")
            fun playlist(name: String): String {
                val base = "https://example.invalid/$name.m3u8"
                val original = assets.open("playback/$name.m3u8").bufferedReader().use { it.readText() }
                val media = HlsPlaylistParser.parseMediaPlaylist(original, base)
                val remote = media.initSegments.single().url
                check(media.segmentUrls.size >= 3 && media.segmentUrls.all { it == remote })
                val local = "$name-local.mp4"
                assets.open("playback/$name.mp4").use { input ->
                    File(dir, local).outputStream().use { input.copyTo(it) }
                }
                val rewritten = HlsPlaylistParser.rewriteForOffline(
                    original, base, null, emptyMap(), media.segmentUrls.map { local },
                    mapKeyToLocalName = mapOf(remote to local), keepRanges = true,
                )
                return File(dir, "$name.m3u8").apply { writeText(rewritten) }.absolutePath
            }
            val hls = VideoStream(
                url = playlist("video"), quality = "64p", providerId = "local", voiceover = "fixture",
                audioTrackUrls = listOf(MediaTrack(playlist("audio"), "silence")),
            )
            fun await(stage: String, condition: (PlayerState) -> Boolean) {
                val start = SystemClock.elapsedRealtime()
                do {
                    val state = engine.state.value
                    if (condition(state)) return
                    if (state.error != null) break
                    SystemClock.sleep(50)
                } while (SystemClock.elapsedRealtime() - start < 15_000)
                throw AssertionError("$stage failed: ${engine.state.value}")
            }

            engine.loadStream(hls)
            await("offline HLS") {
                it.isReady && it.isPlaying && it.videoWidth == 96 && it.videoHeight == 64 &&
                    it.positionMs > 150 && it.audioTracks.any { track -> track.isExternal && track.isSelected }
            }
            engine.setPaused(true)
            await("pause") { it.isReady && !it.isPlaying }
            engine.loadStream(
                hls.copy(url = File(dir, "video-local.mp4").absolutePath, audioTrackUrls = emptyList()),
                startPositionMs = 2_500,
            )
            await("replace and resume") {
                it.isReady && it.isPlaying && it.positionMs >= 2_400 && it.durationMs >= 5_900 &&
                    it.audioTracks.isEmpty()
            }
            engine.loadStream(hls.copy(url = File(dir, "missing.mp4").absolutePath))
            await("missing file") { it.error != null && !it.isReady }
            engine.loadStream(hls)
            await("recover") { it.isReady && it.positionMs > 150 }
            assertTrue(engine.state.value.audioTracks.isNotEmpty())
        } finally {
            engine.release()
            dir.deleteRecursively()
        }
    }
}
