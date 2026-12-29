package com.aninya.app

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.aninya.core.database.DatabaseModule
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.designsystem.theme.AniNyaTheme
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.feature.details.DetailsScreen
import com.aninya.feature.details.DetailsViewModel
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class DetailsCacheTest {
    @Test
    fun cachedTitleAppearsWhileLoadingAndSurvivesDisconnect() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(context.packageName == "com.aninya.app.verification.debug")
        val app = context.applicationContext as AniNyaApplication
        val settings = app.settingsRepository.get()
        val mirrors = settings.networkSettings.first().mirrors
        val profile = app.profiles.active.value
        val database = DatabaseModule.provideDatabase(context, profile)
        val id = "libria:900000001"
        val title = "Cached title fixture"
        val old = database.animeDao().getById(id)
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        try {
            database.animeDao().upsert(AnimeEntity(
                id, null, null, null, 900000001L, title, null, null, "[]", null, null, null,
                12, 2, AnimeStatus.ONGOING, AnimeKind.TV, null, null, "[]", null, 1,
            ))
            val base = "https://127.0.0.1:${server.localPort}/api"
            check(settings.setMirrorConfig(mirrors.copy(anilibertyBaseUrl = base)))
            val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val activity = instrumentation.startActivitySync(intent) as MainActivity
            try {
                lateinit var details: DetailsViewModel
                instrumentation.runOnMainSync {
                    details = ViewModelProvider(activity)[DetailsViewModel::class.java]
                    activity.setContent {
                        AniNyaTheme {
                            DetailsScreen(id, onBack = {}, onWatchEpisode = { _, _, _, _ -> }, viewModel = details)
                        }
                    }
                }
                // Compose exposes virtual descendants. The platform's text-search shortcut
                // does not traverse them on every Android version.
                fun titleVisible(node: AccessibilityNodeInfo): Boolean =
                    (node.isVisibleToUser && node.text?.contains(title) == true) ||
                        (0 until node.childCount).any { node.getChild(it)?.let(::titleVisible) == true }
                suspend fun awaitTitle() = withTimeout(5_000) {
                    while (true) {
                        val root = instrumentation.uiAutomation.rootInActiveWindow
                        if (root?.packageName == context.packageName && titleVisible(root)) break
                        delay(60)
                    }
                }
                // Hold the handshake open. The cached UI must not wait for a response or timeout.
                server.soTimeout = 10_000
                server.accept().use { socket ->
                    // Closing the listener here would reject any other pending connection.
                    // Keep the entire fixture online until the UI has rendered.
                    socket.soTimeout = 5_000
                    assertTrue(socket.getInputStream().read() >= 0)
                    awaitTitle()
                    val loading = details.uiState.value
                    assertEquals(title, loading.anime?.titleRu)
                    assertTrue("Refresh finished before disconnect: ${loading.error}", loading.isLoading)
                    server.close()
                }
                val failed = withTimeout(10_000) { details.uiState.first { !it.isLoading && it.error != null } }
                assertEquals(title, failed.anime?.titleRu)
                awaitTitle()
            } finally {
                instrumentation.runOnMainSync { activity.finish() }
                instrumentation.waitForIdleSync()
            }
        } finally {
            server.close()
            check(settings.setMirrorConfig(mirrors))
            if (old != null) database.animeDao().upsert(old)
            else database.openHelper.writableDatabase.execSQL("DELETE FROM anime_cache WHERE id = ?", arrayOf(id))
        }
        Unit
    }
}
