package com.aninya.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.aninya.core.database.dao.ViewingTotals
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.database.entity.SyncQueueEntity
import com.aninya.core.model.WatchStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DatabaseUpgradeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val name = "upgrade-test.db"

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, AniNyaDatabase::class.java)

    private suspend fun withDatabase(block: suspend (AniNyaDatabase) -> Unit) {
        val db = DatabaseModule.openDatabase(context, name)
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    @After
    fun cleanUp() {
        context.deleteDatabase(name)
    }

    @Test
    fun upgradeAndReopenPreservesPositionsAndQueueOwnership() = runBlocking {
        helper.createDatabase(name, 1).use { db ->
            db.execSQL(
                """INSERT INTO anime_cache(id,titleRu,synonymsJson,status,kind,genresJson,updatedAt)
                    VALUES('A','Привет','[]','ONGOING','TV','[]',1)""",
            )
            db.execSQL("INSERT INTO episode_progress VALUES('A',1,456,1000,0,'p','v',5)")
            db.execSQL("INSERT INTO download_entry VALUES('A',1,'p','v','720','old','COMPLETED',1,123,5)")
            db.execSQL(
                """INSERT INTO sync_queue(tracker,animeId,action,payloadJson,retryCount,createdAt)
                    VALUES('MAL','A','UPSERT_RATE','{}',0,1)""",
            )
        }
        withDatabase { db ->
            assertEquals("A", db.animeDao().searchFts("прив*").single().id)
            assertEquals("old", db.downloadDao().getEntry("A", 1, "p", "v", "720")?.localFilePath)
            assertTrue(db.episodeProgressDao().observeWatchHistory().first().isNotEmpty())
            db.episodeProgressDao().clearHistory()
            val outbox = db.syncQueueDao()
            assertTrue(outbox.peekBatch("MAL", 7, 0).isEmpty())
            outbox.claimLegacy("MAL", 7)
            val first = outbox.peekBatch("MAL", 7, 0).single()
            outbox.enqueue(first.copy(id = 0, action = "DELETE_RATE"))
            outbox.acknowledge(first.id)
            val rollback = runCatching {
                db.withTransaction {
                    outbox.enqueue(SyncQueueEntity(0, "MAL", 7, "B", "UPSERT_RATE", "{}", 0, 2))
                    error("rollback")
                }
            }
            assertTrue(rollback.isFailure)
        }
        withDatabase { db ->
            assertTrue(db.episodeProgressDao().observeWatchHistory().first().isEmpty())
            val latest = db.episodeProgressDao().observeContinueWatching().first().single().progress
            assertEquals(456L, latest.positionMs)
            assertFalse(latest.rewatching)
            assertEquals("DELETE_RATE", db.syncQueueDao().peekBatch("MAL", 7, 0).single().action)
            assertTrue(db.syncQueueDao().peekBatch("MAL", 8, 0).isEmpty())
            db.libraryDao().upsert(LibraryEntryEntity("A", WatchStatus.WATCHING, watchedEpisodesCount = 3, updatedAt = 42))
            assertEquals("Привет", db.libraryDao().observeLibraryStats().first().single().titleRu)
            val watched = latest.copy(isWatched = true, durationMs = 600_000L, repeatCount = 1)
            db.episodeProgressDao().upsertAll(listOf(watched, watched.copy(episodeNumber = -1500, repeatCount = 0)))
            assertEquals(ViewingTotals(5, 1, 78), db.episodeProgressDao().observeViewingTotals().first())
        }
    }

    @Test
    fun stableLibraryAndDownloadSurviveUpgrade() = runBlocking {
        helper.createDatabase(name, 4).use { db ->
            db.execSQL("""INSERT INTO library_entry(animeId,status,watchedEpisodesCount,score,
                notifyNewEpisodes,lastNotifiedEpisode,rewatchCount,userNote,updatedAt)
                VALUES('A','WATCHING',5,9,1,1,3,'заметка',50)""")
            db.execSQL("INSERT INTO episode_progress VALUES('A',1,456,1000,0,'p','v',5)")
            db.execSQL("INSERT INTO download_entry VALUES('A',1,'p','v','720','old','COMPLETED',1,123,5)")
        }
        withDatabase { db ->
            val entry = requireNotNull(db.libraryDao().getEntry("A"))
            assertEquals(3, entry.rewatchCount)
            assertEquals("заметка", entry.userNote)
            val progress = requireNotNull(db.episodeProgressDao().getForEpisode("A", 1))
            assertTrue(progress.showInHistory)
            assertEquals(456L, progress.positionMs)
            assertEquals("old", db.downloadDao().getEntry("A", 1, "p", "v", "720")?.localFilePath)
        }
    }

    @Test
    fun previewHistoryAndWorkOwnershipSurviveUpgrade() = runBlocking {
        helper.createDatabase(name, 7).use { db ->
            db.execSQL("""INSERT INTO library_entry(animeId,status,watchedEpisodesCount,score,
                notifyNewEpisodes,lastNotifiedEpisode,updatedAt) VALUES('A','WATCHING',5,9,1,1,50)""")
            db.execSQL("""INSERT INTO episode_progress(animeId,episodeNumber,durationMs,watchedAt,
                isWatched,positionMs,showInHistory,repeatCount) VALUES('A',1,1000,1,1,456,0,2)""")
            db.execSQL("""INSERT INTO download_entry(animeId,episodeNumber,providerId,voiceover,
                quality,localFilePath,status,progress,totalBytes,workId,updatedAt)
                VALUES('A',1,'p','v','720','old','COMPLETED',1,123,'job',5)""")
        }
        withDatabase { db ->
            val entry = requireNotNull(db.libraryDao().getEntry("A"))
            assertEquals(0, entry.rewatchCount)
            assertEquals(null, entry.userNote)
            val progress = requireNotNull(db.episodeProgressDao().getForEpisode("A", 1))
            assertFalse(progress.showInHistory)
            assertEquals(2, progress.repeatCount)
            assertEquals("job", db.downloadDao().getEntry("A", 1, "p", "v", "720")?.workId)
        }
    }
}
