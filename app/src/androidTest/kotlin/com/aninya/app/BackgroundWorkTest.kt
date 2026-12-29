package com.aninya.app

import android.Manifest
import android.app.NotificationManager
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.NetworkType
import androidx.work.WorkManager
import com.aninya.core.datastore.SecureTokenStore
import com.aninya.data.download.AniNyaNotificationHelper
import com.aninya.data.tracker.ScheduledBackup
import com.aninya.data.tracker.WebDavConfig
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class BackgroundWorkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun notificationCanBeRetriedAfterPermissionGrant() {
        assumeTrue(context.packageName == "com.aninya.app.verification.debug")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val helper = AniNyaNotificationHelper
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(helper.CHANNEL_NEW_EPISODES)
        // This package exists only for tests. Keep the fixture silent on a physical device.
        channel.importance = NotificationManager.IMPORTANCE_LOW
        manager.createNotificationChannel(channel)
        val profile = (context.applicationContext as AniNyaApplication).profiles.active.value
        val id = "${profile.id}:fixture:2:test:studio".hashCode()
        fun post(target: android.content.Context) = helper.postNewEpisodeNotification(
            target, "fixture", "AniNya Test", 2, "test", "studio", profileId = profile.id,
        )
        val denied = object : ContextWrapper(context) {
            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                if (permission == Manifest.permission.POST_NOTIFICATIONS) PackageManager.PERMISSION_DENIED
                else super.checkPermission(permission, pid, uid)
        }
        try {
            assertFalse(post(denied))
            assertFalse(manager.activeNotifications.any { it.id == id })
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
            }
            assertTrue(post(context))
            val deadline = SystemClock.elapsedRealtime() + 5_000
            while (manager.activeNotifications.none { it.id == id } && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(50)
            }
            val notification = manager.activeNotifications.single { it.id == id }.notification
            assertEquals(helper.CHANNEL_NEW_EPISODES, notification.channelId)
            assertEquals(2, notification.actions.size)
            notification.actions.forEach { assertEquals(context.packageName, it.actionIntent.creatorPackage) }
        } finally {
            manager.cancel(id)
        }
    }

    @Test
    fun automaticBackupIsUniqueDailyAndCanBeCancelled() = runBlocking {
        assumeTrue(context.packageName == "com.aninya.app.verification.debug")
        val profile = (context.applicationContext as AniNyaApplication).profiles.active.value
        fun schedule() = ScheduledBackup(context, SecureTokenStore(context, profile), Json)
        val work = WorkManager.getInstance(context)
        fun pending() = work.getWorkInfosForUniqueWork(profile.scopedName("aninya_automatic_webdav"))
            .get(10, TimeUnit.SECONDS).filterNot { it.state.isFinished }
        // Only loopback is eligible if the OS fires the job during this short test.
        val config = WebDavConfig("https://127.0.0.1:1/dav/", "fixture", "temporary")
        val scheduler = schedule()
        try {
            assertTrue(scheduler.setDestination(config))
            assertFalse(scheduler.setDestination(config.copy(baseUrl = "http://127.0.0.1/")))
            assertEquals(config, schedule().destination())
            assertTrue(scheduler.setDestination(config))
            val job = pending().single()
            assertEquals(TimeUnit.DAYS.toMillis(1), job.periodicityInfo?.repeatIntervalMillis)
            assertEquals(NetworkType.UNMETERED, job.constraints.requiredNetworkType)
            assertTrue(job.constraints.requiresBatteryNotLow())
        } finally {
            assertTrue(scheduler.setDestination(null))
        }
        assertNull(schedule().destination())
        assertTrue(pending().isEmpty())
    }
}
