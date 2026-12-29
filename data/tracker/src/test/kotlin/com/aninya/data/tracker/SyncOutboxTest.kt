package com.aninya.data.tracker

import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.SyncQueueDao
import com.aninya.core.database.entity.SyncQueueEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncOutboxTest {
    private class Queue : SyncQueueDao {
        val records = mutableMapOf<Long, SyncQueueEntity>()
        private var lastId = 0L

        override suspend fun enqueue(item: SyncQueueEntity): Long {
            records.values.removeAll {
                it.tracker == item.tracker && it.accountId == item.accountId && it.animeId == item.animeId
            }
            records[++lastId] = item.copy(id = lastId)
            return lastId
        }

        override suspend fun peekBatch(tracker: String, accountId: Long, afterId: Long, limit: Int) =
            records.values.filter {
                it.tracker == tracker && it.accountId == accountId && it.retryCount < 5 && it.id > afterId
            }.take(limit)

        override suspend fun isCurrent(id: Long, tracker: String, accountId: Long) =
            records[id]?.let { it.tracker == tracker && it.accountId == accountId } == true

        override suspend fun acknowledge(id: Long) { records.remove(id) }
        override suspend fun incrementRetry(id: Long) {
            val item = records[id] ?: return
            records[id] = item.copy(retryCount = item.retryCount + 1)
        }

        override suspend fun retryFailed(tracker: String, accountId: Long) {
            records.values.filter {
                it.tracker == tracker && it.accountId == accountId && it.retryCount >= 5
            }.forEach { records[it.id] = it.copy(retryCount = 0) }
        }

        override fun observePendingCount() = error("unused")
        override fun observeFailedCount() = error("unused")
        override fun observeLegacyCount() = error("unused")
        override fun observeNewWork() = error("unused")
        override suspend fun hasPending(tracker: String, accountId: Long, animeId: String) = error("unused")
        override suspend fun claimLegacy(tracker: String, accountId: Long) = error("unused")
        override suspend fun discardSupersededLegacy(tracker: String, accountId: Long) = error("unused")
    }

    private fun change(id: Int) = SyncQueueEntity(
        tracker = "mal", accountId = 7L, animeId = "mal:$id",
        action = "update", payloadJson = "{}", createdAt = 0L,
    )

    @Test
    fun batchesIsolateAccountsAndKeepFailuresForManualRetry() = runTest {
        val queue = Queue()
        repeat(137) { queue.enqueue(change(it)) }
        queue.enqueue(change(1).copy(accountId = 10))
        queue.enqueue(change(2).copy(accountId = 0))
        queue.enqueue(change(3).copy(tracker = "anilist"))
        repeat(5) { attempt ->
            val summary = queue.drain("mal", 7, false) {
                if (it.animeId == "mal:0") error("offline")
                AppResult.Success(Unit)
            }
            assertEquals(PushSummary(if (attempt == 0) 136 else 0, 1, attempt < 4), summary)
        }
        assertEquals(4, queue.records.size)
        assertEquals(1, queue.drain("mal", 7, true) { AppResult.Success(Unit) }.sent)
        assertEquals(3, queue.records.size)
    }

    @Test
    fun restoringAnItemDuringAnEarlierRequestCancelsThePendingRemoteDelete() = runTest {
        val queue = Queue()
        queue.enqueue(change(1))
        queue.enqueue(change(2).copy(action = "delete"))
        val requests = mutableListOf<String>()
        val report = queue.drain("mal", 7, false) { item ->
            requests += "${item.animeId} ${item.action}"
            if (item.animeId == "mal:1") queue.enqueue(change(2))
            AppResult.Success(Unit)
        }
        assertEquals(listOf("mal:1 update", "mal:2 update"), requests)
        assertEquals(PushSummary(2, 0, false), report)
        assertTrue(queue.records.isEmpty())
    }

    @Test
    fun replacementDuringSendSurvivesEarlierAcknowledgementAndCancellation() = runTest {
        val queue = Queue()
        queue.enqueue(change(1))
        val actions = mutableListOf<String>()
        try {
            queue.drain("mal", 7, false) {
                actions += it.action
                if (it.action == "delete") throw CancellationException()
                queue.enqueue(change(1).copy(action = "delete"))
                AppResult.Success(Unit)
            }
            error("Cancellation lost")
        } catch (_: CancellationException) {
            assertEquals(listOf("update", "delete"), actions)
            assertEquals(0, queue.records.values.single().retryCount)
        }
        queue.drain("mal", 7, false) { AppResult.Success(Unit) }
        assertTrue(queue.records.isEmpty())
    }
}
