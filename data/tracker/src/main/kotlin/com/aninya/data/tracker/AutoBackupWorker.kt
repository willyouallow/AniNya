package com.aninya.data.tracker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aninya.core.common.AppDiagnosticsLog
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Фоновый воркер планового резервного копирования библиотеки, прогресса и настроек на WebDAV.
 */
@HiltWorker
class AutoBackupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val backupManager: BackupManager,
    private val settingsRepository: SettingsRepository,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = runCatching { settingsRepository.userPreferences.first() }.getOrNull()
            ?: return Result.success()
        if (prefs.autoBackupIntervalDays <= 0) return Result.success()

        val webDav = backupManager.getWebDavConfig()
        if (!webDav.isConfigured) return Result.success()

        return when (val res = backupManager.uploadToWebDav(webDav)) {
            is AppResult.Success -> {
                AppDiagnosticsLog.info("AutoBackup", "WebDAV backup succeeded (${res.data} B)")
                Result.success()
            }
            is AppResult.Error -> {
                AppDiagnosticsLog.warn("AutoBackup", "WebDAV backup failed: ${res.error.message}")
                if (runAttemptCount < 2) Result.retry() else Result.failure()
            }
        }
    }
}

@Singleton
class AutoBackupScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun syncSchedule(intervalDays: Int, wifiOnly: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (intervalDays <= 0) {
            wm.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }
        val clampedDays = intervalDays.coerceIn(1, 30).toLong()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(clampedDays, TimeUnit.DAYS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "aninya_auto_webdav_backup"
    }
}
