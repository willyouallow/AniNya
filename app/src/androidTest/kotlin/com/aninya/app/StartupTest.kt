package com.aninya.app

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.aninya.core.common.LocalProfiles
import com.aninya.core.datastore.SecureTokenStore
import com.aninya.data.tracker.OAuthSessions
import com.aninya.feature.library.SyncAndBackupViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class StartupTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext

    @Test
    fun trackerConfigurationReachesSyncScreen() {
        val requireLogin = InstrumentationRegistry.getArguments().getString("requireTrackerLogin") == "true"
        val intent = Intent(target, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        try {
            instrumentation.runOnMainSync {
                val state = ViewModelProvider(activity)[SyncAndBackupViewModel::class.java].uiState.value
                val shiki = BuildConfig.SHIKIMORI_CLIENT_ID.isNotBlank() &&
                    BuildConfig.SHIKIMORI_CLIENT_SECRET.isNotBlank()
                assertEquals(shiki, state.hasBuiltInOAuth)
                assertEquals(BuildConfig.ANILIST_CLIENT_ID.isNotBlank(), state.hasBuiltInAniListOAuth)
                assertEquals(BuildConfig.MAL_CLIENT_ID.isNotBlank(), state.hasBuiltInMalOAuth)
                if (requireLogin) {
                    // Only assert presence. Never print credentials or the complete UI state.
                    assertTrue(state.hasBuiltInOAuth && state.clientId.isNotBlank() && state.clientSecret.isNotBlank())
                    assertTrue(state.hasBuiltInAniListOAuth && state.aniListClientId.isNotBlank())
                    assertTrue(state.hasBuiltInMalOAuth && state.malClientId.isNotBlank())
                    for (tracker in listOf("shikimori", "anilist", "mal")) {
                        val callback = Intent(Intent.ACTION_VIEW, Uri.parse("aninya://auth/$tracker"))
                            .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(target.packageName)
                        assertEquals(MainActivity::class.java.name, callback.resolveActivity(target.packageManager)?.className)
                    }
                }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }

    @Test
    fun firstScreenIsAccessibleAndRespondsToDpad() {
        val intent = Intent(target, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        try {
            fun hasAction(node: AccessibilityNodeInfo): Boolean =
                (node.isVisibleToUser && node.isEnabled && node.isClickable) ||
                    (0 until node.childCount).any { node.getChild(it)?.let(::hasAction) == true }

            val automation = instrumentation.uiAutomation
            fun waitForControls(): Boolean {
                repeat(100) {
                    val root = automation.rootInActiveWindow
                    if (root?.packageName == target.packageName && hasAction(root)) return true
                    android.os.SystemClock.sleep(100)
                }
                return false
            }
            assertTrue(waitForControls())
            // Dispatch only to the activity under test, even if another window takes focus.
            instrumentation.runOnMainSync {
                activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
                activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN))
            }
            instrumentation.waitForIdleSync()
            assertTrue(waitForControls())
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun encryptedStateSurvivesRecreationAndCanOnlyBeUsedByItsOwnerOnce() {
        // Keep the registry and token stores isolated from all real profiles.
        val prefix = "instrumentation-" + UUID.randomUUID()
        val files = mutableSetOf<String>()
        val sandbox = object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                files.add(prefix + name)
                return target.getSharedPreferences(prefix + name, mode)
            }
        }
        try {
            val profiles = LocalProfiles(sandbox)
            fun session() = OAuthSessions(SecureTokenStore(sandbox, profiles.forInjection()))
            val state = requireNotNull(session().begin("mal", "client"))
            assertTrue(profiles.createAndSelect("Second"))
            assertNull(session().consume("mal", state))
            val restored = profiles.forProfile("main") { session() }
            assertNotNull(restored)
            assertNull(restored!!.consume("mal", "x".repeat(43)))
            assertEquals("client", restored.consume("mal", state)?.id)
            assertNull(restored.consume("mal", state))
        } finally {
            files.forEach { target.deleteSharedPreferences(it) }
        }
    }
}
