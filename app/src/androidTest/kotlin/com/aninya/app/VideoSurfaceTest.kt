package com.aninya.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.test.platform.app.InstrumentationRegistry
import com.aninya.core.model.VideoStream
import com.aninya.core.player.AniNyaMpvSurface
import com.aninya.core.player.MpvPlayerEngine
import `is`.xyz.mpv.BaseMPVView
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sample only the player's own SurfaceView. A running clock alone can hide a black screen. */
class VideoSurfaceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun rendersLocalFrameAndCanStartAgainAfterEnd() {
        val context = instrumentation.targetContext
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        val video = File.createTempFile("frame-", ".mp4", context.cacheDir)
        val small = File.createTempFile("frame-small-", ".mp4", context.cacheDir)
        val engine = MpvPlayerEngine(context)
        try {
            instrumentation.context.assets.open("playback/hd.mp4").use { input ->
                video.outputStream().use { input.copyTo(it) }
            }
            instrumentation.context.assets.open("playback/video.mp4").use { input ->
                small.outputStream().use { input.copyTo(it) }
            }
            val stream = VideoStream(
                url = video.absolutePath, providerId = "local", quality = "720p", voiceover = "fixture",
            )
            instrumentation.runOnMainSync {
                activity.setContent { AniNyaMpvSurface(engine, Modifier.fillMaxSize()) }
            }
            var surface: BaseMPVView? = null
            await("valid player surface") {
                instrumentation.runOnMainSync {
                    surface = activity.window.decorView.findSurface()?.takeIf { it.holder.surface.isValid }
                }
                surface != null
            }
            val playerView = checkNotNull(surface)
            engine.loadStream(stream)
            await("playback with a surface") {
                val state = engine.state.value
                state.isReady && state.isPlaying && state.positionMs > 150
            }
            await("blue video frame") { hasBlueFrame(playerView) }
            assertTrue(engine.mpv.getPropertyString("hwdec")?.startsWith("auto") == true)
            await("end of stream") { engine.state.value.isEnded && !engine.state.value.isPlaying }
            engine.loadStream(stream.copy(url = small.absolutePath, quality = "64p"))
            await("replay") {
                val state = engine.state.value
                !state.isEnded && state.isPlaying && state.isReady && state.videoHeight == 64 && state.positionMs > 150
            }
            assertTrue(engine.mpv.getPropertyString("hwdec") == "no")
            await("blue video frame after restart") { hasBlueFrame(playerView) }
            engine.loadStream(stream.copy(quality = "Auto"))
            await("adaptive resolution") {
                val state = engine.state.value
                state.videoHeight == 720 && state.isPlaying && state.positionMs > 300 &&
                    engine.mpv.getPropertyString("hwdec")?.startsWith("auto") == true
            }
            await("blue HD frame after switching decoder") { hasBlueFrame(playerView) }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            engine.release()
            video.delete()
            small.delete()
        }
    }

    private fun View.findSurface(): BaseMPVView? {
        if (this is BaseMPVView) return this
        if (this is ViewGroup) {
            for (index in 0 until childCount) getChildAt(index).findSurface()?.let { return it }
        }
        return null
    }

    private fun hasBlueFrame(view: BaseMPVView): Boolean {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var result = PixelCopy.ERROR_UNKNOWN
        PixelCopy.request(view, bitmap, { result = it; done.countDown() }, Handler(Looper.getMainLooper()))
        assertTrue("PixelCopy timed out", done.await(3, TimeUnit.SECONDS))
        val pixel = bitmap.getPixel(8, 8)
        bitmap.recycle()
        return result == PixelCopy.SUCCESS && Color.blue(pixel) > 160 &&
            Color.red(pixel) < 70 && Color.green(pixel) < 70
    }

    private fun await(step: String, ready: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        do {
            if (ready()) return
            SystemClock.sleep(80)
        } while (SystemClock.elapsedRealtime() - start < 15_000)
        throw AssertionError("Timed out waiting for $step")
    }
}
