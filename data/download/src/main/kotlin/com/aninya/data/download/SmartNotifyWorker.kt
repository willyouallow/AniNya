package com.aninya.data.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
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
 * - Прогревает установленные расширения на холодном старте, чтобы не пропускать Aniyomi-источники.
 * - Берёт только тайтлы `WATCHING` с `notifyNewEpisodes = true` и статусом `ONGOING`.
 * - Проверяет строго привязанный источник и студию озвучки пользователя без ложных срабатываний.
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
            val studioEpCount = matchingVoiceover?.episodesCount?.takeIf { it > 0 }
            val baseline = maxOf(entry.lastNotifiedEpisode, entry.watchedEpisodesCount)
            val newEp = findNewStudioEpisode(
                availableEpisodeNumbers = bundle.episodes.map { it.number },
                availableStudios = bundle.voiceovers.map { it.studioName },
                preferredStudio = preferredStudio,
                lastNotifiedEpisode = baseline,
                studioEpisodeCount = studioEpCount,
            ) ?: continue

            // При первом чеке только что добавленного онгоинга (baseline == 0) запоминаем текущую серию без спама.
            if (baseline == 0 && newEp > 1) {
                libraryDao.updateLastNotifiedEpisode(entry.animeId, newEp)
                continue
            }

            libraryDao.updateLastNotifiedEpisode(entry.animeId, newEp)
            val posterBitmap = anime.posterUrl?.let { fetchPosterBitmap(it) }

            AniNyaNotificationHelper.postNewEpisodeNotification(
                context = applicationContext,
                animeId = anime.id,
                animeTitle = anime.titleRu,
                episodeNumber = newEp,
                providerId = providerId,
                voiceover = preferredStudio,
                posterBitmap = posterBitmap,
            )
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
         */
        internal fun findNewStudioEpisode(
            availableEpisodeNumbers: List<Int>,
            availableStudios: List<String>,
            preferredStudio: String,
            lastNotifiedEpisode: Int,
            studioEpisodeCount: Int? = null,
        ): Int? {
            val studioPresent = availableStudios.any { it.equals(preferredStudio, ignoreCase = true) }
            if (!studioPresent) return null
            val maxEp = availableEpisodeNumbers.maxOrNull() ?: return null
            val effectiveStudioMax = if (studioEpisodeCount != null && studioEpisodeCount > 0) {
                minOf(maxEp, studioEpisodeCount)
            } else {
                maxEp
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

    fun syncSchedule(enabled: Boolean, intervalHours: Int) {
        if (!enabled) {
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        val safeHours = intervalHours.coerceIn(1, 12).toLong()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<SmartNotifyWorker>(safeHours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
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
    }
}
