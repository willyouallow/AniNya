package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.SyncQueueDao
import com.aninya.core.database.entity.SyncQueueEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class PushSummary(val sent: Int, val failed: Int, val retry: Boolean)

internal suspend fun SyncQueueDao.drain(
    tracker: String,
    accountId: Long,
    manual: Boolean,
    send: suspend (SyncQueueEntity) -> AppResult<Unit>,
): PushSummary {
    if (manual) retryFailed(tracker, accountId)
    var sent = 0
    var failed = 0
    var retry = false
    var cursor = 0L
    while (true) {
        val batch = peekBatch(tracker, accountId, cursor)
        if (batch.isEmpty()) break
        for (item in batch) {
            currentCoroutineContext().ensureActive()
            cursor = item.id
            // A later operation in this batch may have been replaced while earlier requests ran.
            // In particular, never send a queued delete after the user has restored that title.
            if (!isCurrent(item.id, tracker, accountId)) continue
            val result = try {
                send(item)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                AppResult.Error(AppError.Unknown(appText(TextRes.string.aninya_could_not_send_change), e))
            }
            when (result) {
                is AppResult.Success -> {
                    // INSERT OR REPLACE gives subsequent edits a new id. Never acknowledge a newer edit.
                    acknowledge(item.id)
                    sent++
                }
                is AppResult.Error -> {
                    incrementRetry(item.id)
                    failed++
                    retry = retry || item.retryCount < 4
                }
            }
        }
    }
    return PushSummary(sent, failed, retry)
}
