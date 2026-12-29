package com.aninya.app

import android.content.Context
import android.content.Intent
import android.os.Process
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.aninya.core.common.LocalProfile
import com.aninya.core.database.DatabaseModule
import com.aninya.core.database.entity.DownloadEntryEntity
import com.aninya.core.model.DownloadStatus
import com.aninya.data.download.DownloadEpisodeWorker
import com.aninya.data.download.downloadKey
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only in the opt-in test installation. The existing app, its profiles and network stay untouched. */
class DownloadRecoveryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as AniNyaApplication
    private val profiles = app.profiles
    private val work = WorkManager.getInstance(context)
    private val checkpoint = context.getSharedPreferences("download-test", Context.MODE_PRIVATE)

    @Test
    fun queuedWorkKeepsItsProfileAndOnlyRemovesTheWatchedCopy() = runBlocking {
        assumeTrue(context.packageName == "com.aninya.app.verification.debug")
        val phase = InstrumentationRegistry.getArguments().getString("phase")
        if (phase != "resume") {
            enqueue(if (phase == "prepare") 15L else 0L)
            if (phase == "prepare") return@runBlocking
        } else {
            assertNotEquals(checkpoint.getInt("pid", -1), Process.myPid())
        }
        val id = UUID.fromString(checkNotNull(checkpoint.getString("id", null)))
        val ownerId = checkNotNull(checkpoint.getString("owner", null))
        assertNotEquals(ownerId, profiles.active.value.id)
        val owner = checkNotNull(profiles.forProfile(ownerId) { profiles.forInjection() })
        val dao = DatabaseModule.provideDatabase(context, owner).downloadDao()
        val active = DatabaseModule.provideDatabase(context, profiles.active.value).downloadDao()
        val result = withTimeout(60_000) {
            work.getWorkInfoByIdFlow(id).first { it?.state?.isFinished == true }
        }
        assertEquals(WorkInfo.State.SUCCEEDED, result?.state)
        val entry = checkNotNull(dao.getEntry("fixture", 1, "local", "v", "720"))
        assertEquals(DownloadStatus.COMPLETED, entry.status)
        assertNull(active.getEntry("fixture", 1, "local", "v", "720"))
        val file = File(checkNotNull(entry.localFilePath))
        assertEquals(owner.downloadDirectory(context.filesDir), file.parentFile)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val bytes = instrumentation.context.assets.open("playback/video.mp4").use { it.readBytes() }
        assertTrue(bytes.contentEquals(context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }))

        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        val other = File(file.parentFile, "other.mp4").apply { writeBytes(bytes) }
        val duplicate = entry.copy(quality = "1080", localFilePath = other.absolutePath, workId = UUID.randomUUID().toString())
        dao.upsert(duplicate)
        val shared = entry.copy(quality = "480", workId = UUID.randomUUID().toString())
        dao.upsert(shared)
        try {
            val downloads = checkNotNull(profiles.forProfile(owner.id) { activity.downloadRepository.get() })
            val local = checkNotNull(downloads.findOfflineEpisodeStream("fixture", 1, "local", "v", "720"))
            downloads.deleteWatchedFile("fixture", 1, local.copy(offlineWorkId = "stale"))
            assertTrue(file.isFile)
            downloads.deleteWatchedFile("fixture", 1, local)
            assertNull(dao.getEntry("fixture", 1, "local", "v", "720"))
            assertTrue(file.isFile)
            val alias = checkNotNull(downloads.findOfflineEpisodeStream("fixture", 1, "local", "v", "480"))
            downloads.deleteWatchedFile("fixture", 1, alias)
            assertFalse(file.exists())
            assertNull(dao.getEntry("fixture", 1, "local", "v", "480"))
            assertEquals(duplicate, dao.getEntry("fixture", 1, "local", "v", "1080"))
            assertTrue(other.isFile)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            dao.delete("fixture", 1, "local", "v", "1080", duplicate.workId, duplicate.localFilePath)
            dao.delete("fixture", 1, "local", "v", "480", shared.workId, shared.localFilePath)
            other.delete()
            checkpoint.edit().clear().commit()
        }
        Unit
    }

    private suspend fun enqueue(delay: Long) {
        val original = profiles.active.value
        val name = "Offline fixture"
        val owner = profiles.list().firstOrNull { it.name == name }?.also { check(profiles.select(it.id)) }
            ?: run {
                check(profiles.createAndSelect(name))
                profiles.active.value
            }
        try {
            val request = OneTimeWorkRequestBuilder<DownloadEpisodeWorker>()
                .setInputData(workDataOf(
                    LocalProfile.WORK_KEY to owner.id,
                    DownloadEpisodeWorker.KEY_ANIME_ID to "fixture",
                    DownloadEpisodeWorker.KEY_EPISODE_NUMBER to 1,
                    DownloadEpisodeWorker.KEY_PROVIDER_ID to "local",
                    DownloadEpisodeWorker.KEY_VOICEOVER to "v",
                    DownloadEpisodeWorker.KEY_QUALITY to "720",
                    DownloadEpisodeWorker.KEY_STREAM_URL to "https://127.0.0.1:1/fixture.mp4",
                )).setInitialDelay(delay, TimeUnit.SECONDS).build()
            val key = downloadKey("fixture", 1, "local", "v", "720")
            // Recreate a process exit after the final byte was committed, before the move to downloads.
            val temp = File(owner.downloadDirectory(context.filesDir), ".tmp_$key").apply { mkdirs() }
            instrumentation.context.assets.open("playback/video.mp4").use { input ->
                File(temp, "video.mp4").outputStream().use { input.copyTo(it) }
            }
            DatabaseModule.provideDatabase(context, owner).downloadDao().upsert(
                DownloadEntryEntity("fixture", 1, "local", "v", "720", null, DownloadStatus.QUEUED,
                    0f, 0L, request.id.toString(), System.currentTimeMillis()),
            )
            check(checkpoint.edit().putString("owner", owner.id).putInt("pid", Process.myPid())
                .putString("id", request.id.toString()).commit())
            check(profiles.select(original.id))
            work.enqueue(request).result.get(20, TimeUnit.SECONDS)
        } finally {
            if (profiles.active.value != original) check(profiles.select(original.id))
        }
    }
}
