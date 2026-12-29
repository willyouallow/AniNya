package com.aninya.data.tracker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aninya.core.datastore.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * Фоновый воркер планового резервного копирования библиотеки, прогресса и настроек на WebDAV.
 */
@HiltWorker
class AutoBackupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val migration: BackupScheduleMigration,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return if (migration.run()) Result.success() else Result.retry()
    }
}

/** Move the old default-profile job once. Never infer consent from imported backups. */
class BackupScheduleMigration @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupManager: BackupManager,
    private val settingsRepository: SettingsRepository,
    private val schedule: ScheduledBackup,
    private val profile: com.aninya.core.common.LocalProfile,
) {
    suspend fun run(): Boolean {
        if (!profile.isDefault) return true
        val prefs = settingsRepository.userPreferences.first()
        if (prefs.autoBackupIntervalDays <= 0) return true
        if (schedule.destination() == null) {
            val config = backupManager.getWebDavConfig()
            if (config.isConfigured && !schedule.setDestination(
                    config, prefs.autoBackupIntervalDays.coerceIn(1, 30), prefs.autoBackupWifiOnly,
                )) return false
        }
        settingsRepository.setAutoBackupConfig(0, true)
        WorkManager.getInstance(context).cancelUniqueWork("aninya_auto_webdav_backup")
        return true
    }
}
