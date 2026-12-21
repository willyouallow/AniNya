package com.aninya.data.download

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.Anime
import com.aninya.core.model.AnimeStatus
import com.aninya.data.catalog.CatalogRepository
import com.aninya.provider.api.ExtensionManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Умный фоновый воркер уведомлений «строго по моей студии»:
 * - Мгновенно завершается без сетевых запросов, если на Android 13+ не выдано разрешение `POST_NOTIFICATIONS`.
 * - Прогревает установленные расширения на холодном старте, чтобы не пропускать Aniyomi-источники.
 * - Берёт только тайтлы `WATCHING` с `notifyNewEpisodes = true` и статусом `ONGOING`/`UNKNOWN`.
 * - Корректно поддерживает сквозную нумерацию 2+ сезонов (`maxEpisodeNumber`) и не спамит на первом чеке.
 */
@HiltWorker
class SmartNotifyWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val libraryDao: LibraryDao,
    private val animeDao: AnimeDao,
    private val catalogRepository: CatalogRepository,
    private val extensionManager: ExtensionManager,
    private val settingsRepository: SettingsRepository,
    private val okHttpClient: OkHttpClient,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return@withContext Result.success()
        }

        val prefs = settingsRepository.userPreferences.first()
        if (!prefs.notificationsEnabled) return@withContext Result.success()

        val candidates = libraryDao.getNotificationCandidates()
        if (candidates.isEmpty()) return@withContext Result.success()

        // Дожидаемся загрузки доверенных расширений при холодном старте WorkManager.
        if (extensionManager.isSupported && extensionManager.activeProviders.value.isEmpty()) {
            runCatching { extensionManager.refreshInstalled() }
        }

        val animeById = animeDao.getByIds(candidates.map { it.animeId }.distinct()).associateBy { it.id }

        for (entry in candidates) {
            val cached = animeById[entry.animeId] ?: continue
            if (cached.status != AnimeStatus.ONGOING && cached.status != AnimeStatus.UNKNOWN) continue

            val providerId = entry.preferredProviderId?.ifBlank { "aniliberty" } ?: "aniliberty"
            val preferredStudio = entry.preferredVoiceover?.ifBlank { null }
                ?: prefs.voiceoverPriority.firstOrNull()
                ?: "AniLiberty"

            val anime = Anime(
                id = cached.id,
                shikimoriId = cached.shikimoriId,
                malId = cached.malId,
                anilistId = cached.anilistId,
                anilibertyId = cached.anilibertyId,
                titleRu = cached.titleRu,
                titleEn = cached.titleEn,
                titleRomaji = cached.titleRomaji,
                posterUrl = cached.posterUrl,
                bannerUrl = cached.bannerUrl,
                episodesTotal = cached.episodesTotal,
                episodesAired = cached.episodesAired,
                status = cached.status,
                kind = cached.kind,
                year = cached.year,
                score = cached.score,
            )

            val sourceRes = catalogRepository.loadProviderSource(anime, providerId, preferredVoiceover = preferredStudio)
            if (sourceRes !is AppResult.Success) continue

            val bundle = sourceRes.data
            val matchingVoiceover = bundle.voiceovers.firstOrNull {
                it.studioName.equals(preferredStudio, ignoreCase = true)
            }
            // Не отправляем ложные уведомления, если выбранная студия пока не выпустила ни одной серии.
            if (matchingVoiceover != null && matchingVoiceover.episodesCount <= 0 && matchingVoiceover.maxEpisodeNumber <= 0) {
                continue
            }

            val studioEpCount = matchingVoiceover?.episodesCount
            val studioMaxEpNumber = matchingVoiceover?.maxEpisodeNumber?.takeIf { it > 0 }
            val baseline = maxOf(entry.lastNotifiedEpisode, entry.watchedEpisodesCount)
            val newEp = findNewStudioEpisode(
                availableEpisodeNumbers = bundle.episodes.map { it.number },
                availableStudios = bundle.voiceovers.map { it.studioName },
                preferredStudio = preferredStudio,
                lastNotifiedEpisode = baseline,
                studioEpisodeCount = studioEpCount,
                studioMaxEpisodeNumber = studioMaxEpNumber,
            )

            // При первом в истории чеке (lastNotifiedEpisode == 0) тихо инициализируем базовую точку
            // текущим числом вышедших/доступных серий без ложных алертов про 1-ю серию.
            if (entry.lastNotifiedEpisode == 0) {
                val initBaseline = maxOf(
                    newEp ?: 0,
                    cached.episodesAired ?: 0,
                    entry.watchedEpisodesCount,
                )
                if (initBaseline > 0) {
                    libraryDao.updateLastNotifiedEpisode(entry.animeId, initBaseline)
                }
                continue
            }

            if (newEp == null) continue

            libraryDao.updateLastNotifiedEpisode(entry.animeId, newEp)
            val posterBitmap = anime.posterUrl?.let { fetchPosterBitmap(it) }
            try {
                AniNyaNotificationHelper.postNewEpisodeNotification(
                    context = applicationContext,
                    animeId = anime.id,
                    animeTitle = anime.titleRu,
                    episodeNumber = newEp,
                    providerId = providerId,
                    voiceover = preferredStudio,
                    posterBitmap = posterBitmap,
                )
            } finally {
                posterBitmap?.recycle()
            }
            Log.d(TAG, "Notified new episode #$newEp ($preferredStudio) for ${anime.titleRu}")
        }
        Result.success()
    }

    private fun fetchPosterBitmap(url: String): Bitmap? = runCatching {
        val req = Request.Builder().url(url).get().build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            BitmapFactory.decodeStream(resp.body.byteStream())
        }
    }.getOrNull()

    companion object {
        private const val TAG = "AniNyaSmartNotify"

        /**
         * Определяет, вышла ли новая серия строго в выбранной студии пользователя.
         * Поддерживает сквозную нумерацию (13..24, 1080..1120) через [studioMaxEpisodeNumber].
         */
        internal fun findNewStudioEpisode(
            availableEpisodeNumbers: List<Int>,
            availableStudios: List<String>,
            preferredStudio: String,
            lastNotifiedEpisode: Int,
            studioEpisodeCount: Int? = null,
            studioMaxEpisodeNumber: Int? = null,
        ): Int? {
            val studioPresent = availableStudios.any { it.equals(preferredStudio, ignoreCase = true) }
            if (!studioPresent) return null
            // Явный 0 серий у студии (и нет maxEpisodeNumber) — защита от ложных срабатываний чужих студий.
            if (studioEpisodeCount != null && studioEpisodeCount <= 0 && (studioMaxEpisodeNumber == null || studioMaxEpisodeNumber <= 0)) {
                return null
            }
            val maxEp = availableEpisodeNumbers.maxOrNull() ?: return null
            val effectiveStudioMax = when {
                studioMaxEpisodeNumber != null && studioMaxEpisodeNumber > 0 ->
                    maxOf(studioMaxEpisodeNumber, studioEpisodeCount ?: 0)
                studioEpisodeCount != null && studioEpisodeCount > 0 ->
                    minOf(maxEp, studioEpisodeCount)
                else -> maxEp
            }
            return if (effectiveStudioMax > lastNotifiedEpisode) effectiveStudioMax else null
        }
    }
}

@Singleton
class SmartNotifyScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val workManager: WorkManager
        get() = WorkManager.getInstance(context)

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun syncSchedule(enabled: Boolean, intervalHours: Int) {
        if (!enabled) {
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            prefs.edit().remove(KEY_SCHEDULED_INTERVAL_HOURS).apply()
            return
        }
        val safeHours = intervalHours.coerceIn(1, 12)
        val previousHours = prefs.getInt(KEY_SCHEDULED_INTERVAL_HOURS, -1)
        val policy = if (previousHours == safeHours) {
            ExistingPeriodicWorkPolicy.KEEP
        } else {
            ExistingPeriodicWorkPolicy.UPDATE
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val flexMinutes = (safeHours * 60L / 4L).coerceIn(15L, 60L)
        val request = PeriodicWorkRequestBuilder<SmartNotifyWorker>(
            safeHours.toLong(),
            TimeUnit.HOURS,
            flexMinutes,
            TimeUnit.MINUTES,
        )
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            policy,
            request,
        )
        prefs.edit().putInt(KEY_SCHEDULED_INTERVAL_HOURS, safeHours).apply()
    }

    fun checkNowOnce() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<SmartNotifyWorker>()
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniqueWork(ONE_TIME_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    companion object {
        private const val PERIODIC_WORK_NAME = "aninya_smart_notify_periodic"
        private const val ONE_TIME_WORK_NAME = "aninya_smart_notify_now"
        private const val PREFS_NAME = "aninya_smart_notify_prefs"
        private const val KEY_SCHEDULED_INTERVAL_HOURS = "scheduled_interval_hours"
    }
}

