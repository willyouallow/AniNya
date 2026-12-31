package com.aninya.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.aninya.core.common.R as TextRes
import com.aninya.core.database.DatabaseModule
import com.aninya.core.database.entity.DownloadEntryEntity
import com.aninya.core.database.entity.EpisodeProgressEntity
import com.aninya.core.designsystem.theme.AniNyaTheme
import com.aninya.core.model.DownloadStatus
import com.aninya.feature.player.PlayerScreen
import com.aninya.feature.player.PlayerViewModel
import java.io.File
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Drive the actual Compose player, using only local files in an isolated profile. */
class PlayerScreenTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun autoplaySkipsMissingNumberAndSleepTimerStopsAtNextEnd() = runBlocking {
        assumeTrue(context.packageName == "com.aninya.app.verification.debug")
        val app = context.applicationContext as AniNyaApplication
        val profiles = app.profiles
        val original = profiles.active.value
        val name = "Playback fixture"
        val previous = profiles.list().firstOrNull { it.name == name }
        check(if (previous == null) profiles.createAndSelect(name) else profiles.select(previous.id))
        val profile = profiles.active.value
        val directory = profile.downloadDirectory(context.filesDir)
        val title = "offline-screen-fixture"
        val entries = mutableListOf<DownloadEntryEntity>()
        try {
            val database = DatabaseModule.provideDatabase(context, profile)
            val progress = database.episodeProgressDao()
            val downloads = database.downloadDao()
            app.settingsRepository.get().updateUserPreferences {
                it.copy(autoplayNextEpisode = true, controlsTimeoutSeconds = 20, autoDownloadNextCount = 0,
                    autoDeleteWatchedDownloads = true, notificationsEnabled = false)
            }
            directory.mkdirs()
            for (episode in listOf(1, 3, 4)) {
                val file = File.createTempFile("player-test-$episode-", ".mp4", directory)
                instrumentation.context.assets.open("playback/video.mp4").use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
                val row = DownloadEntryEntity(title, episode, "local", "v", "64p", file.absolutePath,
                    DownloadStatus.COMPLETED, 1f, file.length(), UUID.randomUUID().toString(), System.currentTimeMillis())
                entries.add(row)
                downloads.upsert(row)
                progress.upsert(EpisodeProgressEntity(title, episode, 0, 0, false, "local", "v", 0))
            }
            val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val activity = instrumentation.startActivitySync(intent) as MainActivity
            try {
                lateinit var player: PlayerViewModel
                instrumentation.runOnMainSync {
                    player = ViewModelProvider(activity)[PlayerViewModel::class.java]
                    activity.setContent {
                        AniNyaTheme {
                            PlayerScreen(title, 1, "local", "v", offlineQuality = "64p",
                                onBack = {}, viewModel = player)
                        }
                    }
                }
                withTimeout(20_000) {
                    while (player.uiState.value.currentEpisode?.number != 3) delay(50)
                }
                assertTrue(player.uiState.value.hasNextEpisode)
                assertTrue(player.uiState.value.autoplayNextEpisode)
                findLabel(TextRes.string.aninya_more, click = true)
                findLabel(TextRes.string.aninya_sleep_timer, click = true)
                findLabel(TextRes.string.aninya_after_this_episode, click = true)
                findLabel(TextRes.string.aninya_episode_finished_sleep_timer_stopped_playback)
                assertEquals(3, player.uiState.value.currentEpisode?.number)
                withTimeout(5_000) {
                    while (progress.getForEpisode(title, 3)?.isWatched != true) delay(50)
                }
                assertTrue(progress.getForEpisode(title, 1)?.isWatched == true)
                assertTrue(progress.getForEpisode(title, 4)?.isWatched == false)
                assertTrue(!File(checkNotNull(entries.first().localFilePath)).exists())
                assertTrue(entries.drop(1).all { File(checkNotNull(it.localFilePath)).isFile })
            } finally {
                instrumentation.runOnMainSync { activity.finish() }
                instrumentation.waitForIdleSync()
            }
        } finally {
            check(profiles.select(original.id))
            val downloads = DatabaseModule.provideDatabase(context, profile).downloadDao()
            for (row in entries) {
                downloads.delete(title, row.episodeNumber, "local", "v", "64p", row.workId, row.localFilePath)
                row.localFilePath?.let { File(it).delete() }
            }
        }
        Unit
    }

    private fun findLabel(id: Int, click: Boolean = false) {
        val text = context.getString(id)
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && (node.text?.toString() == text || node.contentDescription?.toString() == text)) {
                return node
            }
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { find(it) }?.let { return it }
            }
            return null
        }
        // A system overlay can own focus in immersive mode. The menu and dialog also
        // live in different windows. Only interact with the tested application's nodes.
        val automation = instrumentation.uiAutomation
        val info = automation.serviceInfo
        val previousFlags = info.flags
        var appWindows = 0
        var labelSeen = false
        try {
            info.flags = previousFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            automation.serviceInfo = info
            val deadline = SystemClock.elapsedRealtime() + 10_000
            do {
                val roots = automation.windows.asSequence()
                    .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    .mapNotNull { it.root }
                appWindows = 0
                for (root in sequenceOf(automation.rootInActiveWindow).filterNotNull().plus(roots).distinctBy { it.windowId }) {
                    if (root.packageName != context.packageName) continue
                    appWindows++
                    root.refresh()
                    var match = find(root) ?: continue
                    labelSeen = true
                    if (!click) return
                    while (!match.isClickable) match = match.parent ?: break
                    if (match.isClickable && match.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                }
                SystemClock.sleep(60)
            } while (SystemClock.elapsedRealtime() < deadline)
            throw AssertionError(
                "Missing player control or message: $text, visible app windows=$appWindows, label seen=$labelSeen, " +
                    "active package=${automation.rootInActiveWindow?.packageName}, orientation=${context.resources.configuration.orientation}",
            )
        } finally {
            info.flags = previousFlags
            automation.serviceInfo = info
        }
    }
}
