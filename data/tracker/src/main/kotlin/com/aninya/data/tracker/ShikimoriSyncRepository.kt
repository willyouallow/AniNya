package com.aninya.data.tracker

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.common.ApplicationScope
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.dao.SyncQueueDao
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.database.entity.SyncQueueEntity
import com.aninya.core.model.WatchStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Офлайн-очередь и двусторонняя синхронизация с Shikimori:
 * - Все локальные изменения сначала пишутся в Room + `sync_queue` (zero-latency, с коалесцингом по animeId).
 * - При слиянии используется стратегия `max(localEpisodes, remoteEpisodes)` и `lastModifiedWins` для статуса/оценки.
 */
@Singleton
class ShikimoriSyncRepository @Inject constructor(
    private val shikimoriClient: ShikimoriClient,
    private val catalogRepository: com.aninya.data.catalog.CatalogRepository,
    private val animeDao: AnimeDao,
    private val libraryDao: LibraryDao,
    private val syncQueueDao: SyncQueueDao,
    private val json: Json,
    @ApplicationScope private val applicationScope: CoroutineScope,
) {
    private val _account = MutableStateFlow(shikimoriClient.getSavedAccount())
    val account: StateFlow<ShikimoriAccount?> = _account.asStateFlow()

    private val syncMutex = Mutex()

    val pendingSyncCount: Flow<Int> = syncQueueDao.observePendingCount()

    val hasBuiltInCredentials: Boolean
        get() = shikimoriClient.hasBuiltInCredentials

    fun getClientCredentials(): Pair<String, String> = shikimoriClient.getClientCredentials()

    suspend fun buildAuthorizeUrl(clientId: String, redirectUri: String = ShikimoriClient.DEFAULT_REDIRECT_URI): String =
        shikimoriClient.buildAuthorizeUrl(clientId, redirectUri)

    suspend fun completeOAuthLogin(
        code: String,
        clientId: String,
        clientSecret: String,
        redirectUri: String = ShikimoriClient.DEFAULT_REDIRECT_URI,
    ): AppResult<ShikimoriAccount> {
        val res = shikimoriClient.exchangeAuthorizationCode(code, clientId, clientSecret, redirectUri)
        if (res is AppResult.Success) {
            _account.value = res.data
        }
        return res
    }

    fun logout() {
        shikimoriClient.logout()
        _account.value = null
        applicationScope.launch {
            runCatching { syncQueueDao.deleteByTracker(TRACKER_SHIKIMORI) }
        }
    }

    suspend fun enqueueRateUpsert(
        animeId: String,
        shikimoriId: Long?,
        status: WatchStatus,
        episodes: Int,
        score: Int = 0,
    ) {
        // Не копим «мёртвую» очередь, если пользователь не авторизован в Shikimori.
        if (_account.value == null && shikimoriClient.getSavedAccount() == null) return
        if (shikimoriId == null || shikimoriId <= 0L) return
        val payload = SyncRatePayload(
            shikimoriId = shikimoriId,
            status = status,
            episodes = episodes.coerceAtLeast(0),
            score = score.coerceIn(0, 10),
        )
        // Коалесцируем очередь: оставляем только последнее состояние для данного аниме.
        syncQueueDao.deleteByTrackerAndAnime(TRACKER_SHIKIMORI, animeId)
        syncQueueDao.enqueue(
            SyncQueueEntity(
                tracker = TRACKER_SHIKIMORI,
                animeId = animeId,
                action = ACTION_UPSERT_RATE,
                payloadJson = json.encodeToString(payload),
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun syncTwoWay(): AppResult<ShikimoriSyncSummary> = syncMutex.withLock {
        val acc = _account.value ?: shikimoriClient.getSavedAccount()?.also { _account.value = it }
            ?: return@withLock AppResult.Error(AppError.Unauthorized("Аккаунт Shikimori не подключён"))

        syncQueueDao.purgePoisoned()

        // 1. Выгружаем локальную очередь sync_queue
        var pushed = 0
        var failed = 0
        val batch = syncQueueDao.peekBatch(TRACKER_SHIKIMORI, limit = 50)
        val succeededIds = mutableListOf<Long>()
        for (item in batch) {
            if (item.action == ACTION_UPSERT_RATE) {
                val payload = runCatching { json.decodeFromString<SyncRatePayload>(item.payloadJson) }.getOrNull()
                if (payload == null) {
                    succeededIds += item.id
                    continue
                }
                when (shikimoriClient.upsertUserRate(acc.userId, payload)) {
                    is AppResult.Success -> {
                        pushed++
                        succeededIds += item.id
                    }
                    is AppResult.Error -> {
                        failed++
                        syncQueueDao.incrementRetry(item.id)
                    }
                }
            }
        }
        if (succeededIds.isNotEmpty()) {
            syncQueueDao.deleteByIds(succeededIds)
        }

        // 2. Подтягиваем ВЕСЬ удалённый список Shikimori и пакетно догружаем метаданные отсутствующих тайтлов
        when (val remoteRes = shikimoriClient.fetchUserRates(acc.userId)) {
            is AppResult.Error -> remoteRes
            is AppResult.Success -> {
                val remoteRates = remoteRes.data
                val idMap = catalogRepository.ensureShikimoriAnimesCached(remoteRates.map { it.targetId })
                var pulled = 0
                for (remote in remoteRates) {
                    val localAnimeId = idMap[remote.targetId]
                        ?: animeDao.getByShikimoriId(remote.targetId)?.id
                        ?: continue
                    val local = libraryDao.getEntry(localAnimeId)
                    val remoteUpdatedMs = parseIsoTimestampMs(remote.updatedAt)
                    val merged = mergeEntry(
                        animeId = localAnimeId,
                        local = local,
                        remoteStatus = remote.status.fromShikimoriStatus(),
                        remoteEpisodes = remote.episodes,
                        remoteScore = remote.score,
                        remoteUpdatedAtMs = remoteUpdatedMs,
                    )
                    libraryDao.upsert(merged)
                    pulled++
                }
                AppResult.Success(ShikimoriSyncSummary(pushedCount = pushed, pulledCount = pulled, failedCount = failed))
            }
        }
    }

    companion object {
        const val TRACKER_SHIKIMORI = "SHIKIMORI"
        const val ACTION_UPSERT_RATE = "UPSERT_RATE"

        /**
         * Разрешение конфликтов при 2-Way Sync:
         * - Просмотренные серии: всегда `max(local, remote)` (прогресс никогда не откатывается назад).
         * - Статус и оценка: побеждает запись с более поздним `updatedAt` (`lastModifiedWins`).
         */
        internal fun mergeEntry(
            animeId: String,
            local: LibraryEntryEntity?,
            remoteStatus: WatchStatus,
            remoteEpisodes: Int,
            remoteScore: Int,
            remoteUpdatedAtMs: Long,
        ): LibraryEntryEntity {
            if (local == null) {
                return LibraryEntryEntity(
                    animeId = animeId,
                    status = remoteStatus,
                    score = remoteScore.coerceIn(0, 10),
                    watchedEpisodesCount = remoteEpisodes.coerceAtLeast(0),
                    updatedAt = remoteUpdatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                )
            }
            val remoteNewer = remoteUpdatedAtMs >= local.updatedAt
            return local.copy(
                status = if (remoteNewer) remoteStatus else local.status,
                score = if (remoteNewer) remoteScore.coerceIn(0, 10) else local.score,
                watchedEpisodesCount = maxOf(local.watchedEpisodesCount, remoteEpisodes),
                updatedAt = maxOf(local.updatedAt, remoteUpdatedAtMs),
            )
        }

        // OffsetDateTime.parse корректно парсит +03:00 и Z на всех Android 8–16 (API 26–36).
        internal fun parseIsoTimestampMs(iso: String?): Long = iso?.trim()?.let { raw ->
            runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
                ?: runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
        } ?: 0L
    }
}
