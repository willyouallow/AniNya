package com.aninya.app

import android.content.Intent
import android.content.res.Configuration
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.aninya.core.common.R as TextRes
import com.aninya.core.designsystem.theme.AniNyaTheme
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test

/** Constrain only this Compose tree. The phone's window, font scale and locale stay unchanged. */
class AdaptiveOnboardingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext

    @Test
    fun largeFontOnPhoneAndTablet() {
        checkLayout(320, 640, 1.8f, "ru")
        checkLayout(840, 960, 2f, "en")
    }

    @Test
    fun televisionCanCompleteAllThreePagesUsingDpad() {
        checkLayout(960, 540, 1.15f, "en", television = true)
    }

    private fun checkLayout(width: Int, height: Int, scale: Float, language: String, television: Boolean = false) {
        val configuration = Configuration(target.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language))
            screenWidthDp = width
            screenHeightDp = height
            smallestScreenWidthDp = minOf(width, height)
            orientation = if (width > height) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            fontScale = scale
            if (television) uiMode = (uiMode and Configuration.UI_MODE_TYPE_MASK.inv()) or Configuration.UI_MODE_TYPE_TELEVISION
        }
        val resources = target.createConfigurationContext(configuration).resources
        val complete = CountDownLatch(1)
        val rendered = CountDownLatch(1)
        val intent = Intent(target, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    LaunchedEffect(Unit) { withFrameNanos { rendered.countDown() } }
                    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val density = minOf(constraints.maxWidth.toFloat() / width, constraints.maxHeight.toFloat() / height)
                        CompositionLocalProvider(
                            LocalConfiguration provides configuration,
                            LocalResources provides resources,
                            LocalDensity provides Density(density, scale),
                        ) {
                            Box(Modifier.requiredSize(width.dp, height.dp).consumeWindowInsets(WindowInsets.systemBars)) {
                                AniNyaTheme {
                                    OnboardingScreen(
                                        state = AppShellUiState(isPreferencesLoaded = true),
                                        onToggleOled = {}, onToggleDynamicPoster = {},
                                        onSelectAnime4k = {}, onSelectDoh = {},
                                        onOpenTrackersAfterFinish = {}, onFinish = complete::countDown,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            assertTrue(rendered.await(10, TimeUnit.SECONDS))
            val automation = instrumentation.uiAutomation
            fun waitForText(id: Int) {
                val text = resources.getString(id)
                fun found(node: AccessibilityNodeInfo): Boolean =
                    (node.isVisibleToUser && node.text?.contains(text) == true) ||
                        (0 until node.childCount).any { node.getChild(it)?.let(::found) == true }
                repeat(100) {
                    val root = automation.rootInActiveWindow
                    if (root?.packageName == target.packageName && found(root)) return
                    SystemClock.sleep(100)
                }
                throw AssertionError("Missing $text at ${width}x$height, font $scale")
            }
            fun center() {
                instrumentation.runOnMainSync {
                    for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                        val key = KeyEvent(action, KeyEvent.KEYCODE_DPAD_CENTER)
                        key.source = InputDevice.SOURCE_DPAD
                        activity.dispatchKeyEvent(key)
                    }
                }
            }
            waitForText(TextRes.string.aninya_skip)
            waitForText(TextRes.string.aninya_next)
            waitForText(TextRes.string.aninya_welcome_to_aninya)
            if (television) {
                center()
                waitForText(TextRes.string.aninya_connect_your_trackers)
                center()
                waitForText(TextRes.string.aninya_start_watching)
                center()
                assertTrue(complete.await(5, TimeUnit.SECONDS))
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }
}
