package com.aninya.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.aninya.core.common.ApplicationScope
import com.aninya.core.datastore.SettingsRepository
import com.aninya.data.download.AniNyaNotificationHelper
import com.aninya.data.download.SmartNotifyScheduler
import com.aninya.data.tracker.AutoBackupScheduler
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class AniNyaApplication : Application(), SingletonImageLoader.Factory, Configuration.Provider {

    @Inject
    lateinit var aninyaImageLoader: ImageLoader

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var smartNotifyScheduler: SmartNotifyScheduler

    @Inject
    lateinit var autoBackupScheduler: AutoBackupScheduler

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        AniNyaNotificationHelper.ensureChannels(this)
        applicationScope.launch {
            val prefs = settingsRepository.userPreferences.first()
            smartNotifyScheduler.syncSchedule(
                enabled = prefs.notificationsEnabled,
                intervalHours = prefs.notifyIntervalHours,
            )
            autoBackupScheduler.syncSchedule(
                intervalDays = prefs.autoBackupIntervalDays,
                wifiOnly = prefs.autoBackupWifiOnly,
            )
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = aninyaImageLoader
}
