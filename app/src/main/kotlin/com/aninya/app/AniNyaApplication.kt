package com.aninya.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.ListenableWorker
import android.content.Context
import com.aninya.core.common.LocalProfiles
import com.aninya.core.common.LocalProfile
import javax.inject.Provider
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.aninya.core.common.ApplicationScope
import com.aninya.core.datastore.SettingsRepository
import com.aninya.data.download.AniNyaNotificationHelper
import com.aninya.data.download.SmartNotifyScheduler
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
import com.aninya.core.database.dao.SyncQueueDao
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class AniNyaApplication : Application(), SingletonImageLoader.Factory, Configuration.Provider {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        com.aninya.core.common.AppMessages.install(resources)
    }

    @Inject
    lateinit var aninyaImageLoader: Provider<ImageLoader>

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var profiles: LocalProfiles

    @Inject
    lateinit var smartNotifyScheduler: Provider<SmartNotifyScheduler>

    @Inject
    lateinit var outbox: Provider<SyncQueueDao>

    @Inject
    lateinit var settingsRepository: Provider<SettingsRepository>

    @Inject
    lateinit var backupMigration: Provider<com.aninya.data.tracker.BackupScheduleMigration>

    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context, workerClassName: String, workerParameters: WorkerParameters,
                ): ListenableWorker? {
                    val owner = workerParameters.inputData.getString(LocalProfile.WORK_KEY)
                    return profiles.forProfile(owner) {
                        workerFactory.createWorker(appContext, workerClassName, workerParameters)
                    }
                }
            })
            .build()

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        AniNyaNotificationHelper.ensureChannels(this)
        applicationScope.launch {
            val observed = mutableSetOf<String>()
            fun observeOutbox(profile: LocalProfile) {
                if (!observed.add(profile.id)) return
                val dao = profiles.forProfile(profile.id) { outbox.get() } ?: return
                launch {
                    dao.observeNewWork().distinctUntilChanged().debounce(1_500).collect { newest ->
                        if (newest != null) TrackerPushWorker.schedule(this@AniNyaApplication, profile)
                    }
                }
            }
            profiles.list().forEach(::observeOutbox)
            launch(kotlinx.coroutines.Dispatchers.IO) {
                profiles.forProfile(LocalProfile.DEFAULT_ID) { backupMigration.get() }?.run()
            }
            profiles.active.collect { profile ->
                observeOutbox(profile)
                val (scheduler, repository) = profiles.forProfile(profile.id) {
                    smartNotifyScheduler.get() to settingsRepository.get()
                } ?: return@collect
                val prefs = repository.userPreferences.first()
                scheduler.syncSchedule(prefs.notificationsEnabled, prefs.notifyIntervalHours)
            }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = aninyaImageLoader.get()
}
