package com.aninya.app

import com.aninya.core.common.LocalProfile
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aninya.data.tracker.MultiTrackerSyncCoordinator
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

@HiltWorker
class TrackerPushWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val coordinator: MultiTrackerSyncCoordinator,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (coordinator.pushPending()) Result.retry() else Result.success()

    companion object {
        fun schedule(context: Context, profile: LocalProfile) {
            val request = OneTimeWorkRequestBuilder<TrackerPushWorker>()
                .setInputData(androidx.work.workDataOf(LocalProfile.WORK_KEY to profile.id))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                profile.scopedName("aninya_tracker_push"), ExistingWorkPolicy.APPEND_OR_REPLACE, request,
            )
        }
    }
}
