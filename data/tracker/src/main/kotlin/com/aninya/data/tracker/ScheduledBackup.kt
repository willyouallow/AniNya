package com.aninya.data.tracker

import com.aninya.core.common.LocalProfile
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aninya.core.common.AppResult
import com.aninya.core.datastore.SecureTokenStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit
import javax.inject.Inject

data class BackupAttempt(val timestamp: Long, val successful: Boolean)

/** The destination is fixed at opt-in. Manual imports and restores cannot redirect future uploads. */
class ScheduledBackup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: SecureTokenStore,
    private val json: Json,
) {
    private class State(context: Context, profile: LocalProfile) {
        val lock = Mutex()
        val prefs = context.getSharedPreferences(profile.scopedName("backup_status"), Context.MODE_PRIVATE)
        val attempt = MutableStateFlow(prefs.getLong("time", 0).takeIf { it > 0 }?.let {
            BackupAttempt(it, prefs.getBoolean("success", false))
        })

        fun record(value: BackupAttempt?) {
            prefs.edit().putLong("time", value?.timestamp ?: 0L)
                .putBoolean("success", value?.successful ?: false).apply()
            attempt.value = value
        }
    }

    private val state = store.profile.shared(State::class.java) { State(context, store.profile) }
    val lastAttempt = state.attempt.asStateFlow()

    internal suspend fun recordAttempt(config: WebDavConfig, successful: Boolean) = withContext(Dispatchers.IO) {
        state.lock.withLock {
            if (destination() == config) state.record(BackupAttempt(System.currentTimeMillis(), successful))
        }
    }

    fun destination(): WebDavConfig? {
        val secret = store.getSecret(KEY) ?: return null
        return runCatching { json.decodeFromString<WebDavConfig>(secret) }.getOrNull()?.takeIf { it.isConfigured }
    }

    val intervalDays: Int get() = state.prefs.getInt("interval", 1)
    val wifiOnly: Boolean get() = state.prefs.getBoolean("unmetered", true)

    suspend fun setDestination(
        config: WebDavConfig?,
        days: Int = intervalDays,
        unmetered: Boolean = wifiOnly,
    ): Boolean = withContext(Dispatchers.IO) {
        if (days !in 1..30) return@withContext false
        if (config != null && !config.isConfigured) return@withContext false
        state.lock.withLock {
            val previous = store.getSecret(KEY)
            val work = WorkManager.getInstance(context)
            val name = store.profile.scopedName(NAME)
            val value = config?.let { json.encodeToString(it) }
            if (!store.putSecrets(mapOf(KEY to value))) return@withLock false
            try {
                val operation = if (config == null) {
                    work.cancelUniqueWork(name)
                } else {
                    val request = PeriodicWorkRequestBuilder<BackupWorker>(days.toLong(), TimeUnit.DAYS)
                        .setInputData(androidx.work.workDataOf(LocalProfile.WORK_KEY to store.profile.id))
                        .setConstraints(
                            Constraints.Builder().setRequiredNetworkType(if (unmetered) NetworkType.UNMETERED else NetworkType.CONNECTED)
                                .setRequiresBatteryNotLow(true).build(),
                        )
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                        .build()
                    work.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request)
                }
                operation.result.get()
                state.prefs.edit().putInt("interval", days).putBoolean("unmetered", unmetered).apply()
                state.record(null)
                true
            } catch (e: Exception) {
                store.putSecrets(mapOf(KEY to previous))
                if (e is kotlinx.coroutines.CancellationException) throw e
                false
            }
        }
    }

    private companion object {
        const val NAME = "aninya_automatic_webdav"
        const val KEY = "scheduled_webdav_destination"
    }
}

@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val schedule: ScheduledBackup,
    private val backup: BackupManager,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val config = schedule.destination() ?: return Result.success()
        val result = backup.uploadToWebDav(config, automatic = true)
        schedule.recordAttempt(config, result is AppResult.Success)
        return when (result) {
            is AppResult.Success -> Result.success()
            is AppResult.Error -> if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
