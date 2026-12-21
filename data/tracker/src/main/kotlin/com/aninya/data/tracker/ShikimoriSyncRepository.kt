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
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Офлайн-очередь и двусторонняя синхронизация с Shikimori:
 * - Все локальные изменения сначала пишутся в Room + `sync_queue` (zero-latency, с коалесцингом по animeId).
 * - При слиянии используется стратегия `max(localEpisodes, remoteEpisodes)` и `lastModifiedWins` для статуса/оценки.
 * - Очередь выгружается пакетами по 50 записей (до 20 пакетов) и мгновенно прерывается при офлайне/401/429
 *   без сжигания `retryCount` и без деструктивной очистки очереди.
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
    val shikimoriPendingCount: Flow<Int> = syncQueueDao.observePendingCountByTracker(TRACKER_SHIKIMORI)
    val failedSyncCount: Flow<Int> = syncQueueDao.observeFailedCount()

    val hasBuiltInCredentials: Boolean
        get() = shikimoriClient.hasBuiltInCredentials

    fun getCustomClientCredentials(): Pair<String, String> = shikimoriClient.getCustomClientCredentials()

    fun getClientCredentials(): Pair<String, String> = shikimoriClient.getClientCredentials()

    fun saveClientCredentials(clientId: String, clientSecret: String) =
        shikimoriClient.saveClientCredentials(clientId, clientSecret)

    suspend fun buildAuthorizeUrl(clientId: String, redirectUri: String = ShikimoriClient.DEFAULT_REDIRECT_URI): String =
        shikimoriClient.buildAuthorizeUrl(clientId, redirectUri)

    suspend fun completeOAuthLogin(
        code: String,
        clientId: String,
        clientSecret: String,
        redirectUri: String = ShikimoriClient.DEFAULT_REDIRECT_URI,
        state: String? = null,
    ): AppResult<ShikimoriAccount> {
        val res = shikimoriClient.exchangeAuthorizationCode(code, clientId, clientSecret, redirectUri, state)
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
        rewatchCount: Int = 0,
        userNote: String? = null,
    ) {
        // Не копим «мёртвую» очередь, если пользователь не авторизован в Shikimori.
        if (_account.value == null && shikimoriClient.getSavedAccount() == null) return
        if (shikimoriId == null || shikimoriId <= 0L) return
        val payload = SyncRatePayload(
            shikimoriId = shikimoriId,
            status = status,
            episodes = episodes.coerceAtLeast(0),
            score = score.coerceIn(0, 10),
            rewatchCount = rewatchCount.coerceAtLeast(0),
            userNote = userNote,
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

        // 1. Пакетно выгружаем всю локальную очередь sync_queue (до 20 пакетов по 50 записей)
        var pushed = 0
        var failed = 0
        var abortError: AppError? = null
        val attemptedIds = HashSet<Long>()

        for (batchIndex in 0 until MAX_FLUSH_BATCHES) {
            val rawBatch = syncQueueDao.peekBatch(TRACKER_SHIKIMORI, limit = FLUSH_BATCH_SIZE)
            val batch = rawBatch.filterNot { it.id in attemptedIds }
            if (batch.isEmpty()) break

            val succeededIds = mutableListOf<Long>()
            var aborted = false
            for (item in batch) {
                attemptedIds += item.id
                if (item.action != ACTION_UPSERT_RATE) {
                    succeededIds += item.id
                    continue
                }
                val payload = runCatching { json.decodeFromString<SyncRatePayload>(item.payloadJson) }.getOrNull()
                if (payload == null) {
                    succeededIds += item.id
                    continue
                }
                when (val pushRes = shikimoriClient.upsertUserRate(acc.userId, payload)) {
                    is AppResult.Success -> {
                        pushed++
                        succeededIds += item.id
                    }
                    is AppResult.Error -> {
                        if (isAbortableFlushError(pushRes.error)) {
                            abortError = pushRes.error
                            aborted = true
                            break
                        }
                        failed++
                        syncQueueDao.incrementRetry(item.id)
                    }
                }
            }
            if (succeededIds.isNotEmpty()) {
                syncQueueDao.deleteByIds(succeededIds)
            }
            if (aborted) break
        }

        if (abortError != null) {
            return@withLock AppResult.Error(abortError!!)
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
                        remoteRewatchCount = remote.rewatches,
                        remoteUserNote = remote.text,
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
        internal const val FLUSH_BATCH_SIZE = 50
        internal const val MAX_FLUSH_BATCHES = 20

        /**
         * Определяет ошибки, при которых нужно немедленно прервать выгрузку `sync_queue`
         * без инкремента `retryCount`: офлайн/разрыв соединения, HTTP 401 или HTTP 429.
         */
        internal fun isAbortableFlushError(error: AppError): Boolean {
            if (error is AppError.Unauthorized || error is AppError.BlockedOrMirrorRequired) return true
            if (error.message.contains("429")) return true
            var cause: Throwable? = error.cause
            var depth = 0
            while (cause != null && depth < 6) {
                if (
                    cause is UnknownHostException ||
                    cause is ConnectException ||
                    cause is NoRouteToHostException ||
                    cause is SocketTimeoutException
                ) {
                    return true
                }
                cause = cause.cause
                depth++
            }
            return false
        }

        /**
         * Разрешение конфликтов при 2-Way Sync:
         * - Просмотренные серии и пересмотры: всегда `max(local, remote)` (прогресс никогда не откатывается назад).
         * - Статус, оценка и заметка: `lastModifiedWins`, при этом пустая локальная оценка/заметка
         *   дополняется непустым удалённым значением, а нулевая удалённая оценка не затирает локальную.
         */
        internal fun mergeEntry(
            animeId: String,
            local: LibraryEntryEntity?,
            remoteStatus: WatchStatus,
            remoteEpisodes: Int,
            remoteScore: Int,
            remoteUpdatedAtMs: Long,
            remoteRewatchCount: Int = 0,
            remoteUserNote: String? = null,
        ): LibraryEntryEntity {
            val cleanRemoteNote = remoteUserNote?.takeIf { it.isNotBlank() }
            if (local == null) {
                return LibraryEntryEntity(
                    animeId = animeId,
                    status = remoteStatus,
                    score = remoteScore.coerceIn(0, 10),
                    watchedEpisodesCount = remoteEpisodes.coerceAtLeast(0),
                    rewatchCount = remoteRewatchCount.coerceAtLeast(0),
                    userNote = cleanRemoteNote,
                    updatedAt = remoteUpdatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                )
            }
            val remoteNewer = remoteUpdatedAtMs >= local.updatedAt
            val mergedScore = when {
                remoteNewer && remoteScore > 0 -> remoteScore.coerceIn(1, 10)
                local.score == 0 && remoteScore > 0 -> remoteScore.coerceIn(1, 10)
                else -> local.score
            }
            val mergedNote = when {
                remoteNewer && cleanRemoteNote != null -> cleanRemoteNote
                local.userNote.isNullOrBlank() && cleanRemoteNote != null -> cleanRemoteNote
                else -> local.userNote
            }
            return local.copy(
                status = if (remoteNewer) remoteStatus else local.status,
                score = mergedScore,
                watchedEpisodesCount = maxOf(local.watchedEpisodesCount, remoteEpisodes),
                rewatchCount = maxOf(local.rewatchCount, remoteRewatchCount.coerceAtLeast(0)),
                userNote = mergedNote,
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

