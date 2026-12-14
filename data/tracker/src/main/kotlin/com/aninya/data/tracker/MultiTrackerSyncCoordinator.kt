package com.aninya.data.tracker

import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.dao.SyncQueueDao
import com.aninya.core.database.entity.SyncQueueEntity
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import com.aninya.core.common.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class MultiSyncPayload(
    val malId: Long? = null,
    val anilistId: Long? = null,
    val status: WatchStatus,
    val episodes: Int,
    val score: Int = 0,
)

data class TrackerSyncSummary(
    val trackerName: String,
    val pushedCount: Int,
    val pulledCount: Int,
    val failedCount: Int,
)

/**
 * Единый координатор мульти-трекеров: **Shikimori + AniList + MyAnimeList**.
 * Все локальные изменения статуса, серий и оценки ставятся в единую офлайн-очередь `sync_queue`
 * для каждого подключённого трекера и синхронизируются по стратегии `max(local, remote)` + `lastModifiedWins`.
 */
@Singleton
class MultiTrackerSyncCoordinator @Inject constructor(
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val aniListClient: AniListTrackerClient,
    private val malClient: MalTrackerClient,
    private val catalogRepository: CatalogRepository,
    private val animeDao: AnimeDao,
    private val libraryDao: LibraryDao,
    private val syncQueueDao: SyncQueueDao,
    private val json: Json,
    @ApplicationScope private val applicationScope: CoroutineScope,
) {
    private val aniListSyncMutex = Mutex()
    private val malSyncMutex = Mutex()

    private val _aniListAccount = MutableStateFlow(aniListClient.getSavedAccount())
    val aniListAccount: StateFlow<TrackerAccount?> = _aniListAccount.asStateFlow()

    private val _malAccount = MutableStateFlow(malClient.getSavedAccount())
    val malAccount: StateFlow<TrackerAccount?> = _malAccount.asStateFlow()

    val hasBuiltInAniListClientId: Boolean get() = aniListClient.hasBuiltInClientId
    val hasBuiltInMalClientId: Boolean get() = malClient.hasBuiltInClientId

    fun getAniListClientId(): String = aniListClient.getClientId()
    fun getMalClientId(): String = malClient.getClientId()

    fun buildAniListAuthUrl(clientId: String): String {
        aniListClient.saveClientId(clientId)
        return aniListClient.buildAuthorizeUrl(clientId)
    }

    fun buildMalAuthUrl(clientId: String): String =
        malClient.buildAuthorizeUrl(clientId)

    suspend fun completeAniListLogin(rawTokenOrUri: String): AppResult<TrackerAccount> {
        val res = aniListClient.completeTokenLogin(rawTokenOrUri)
        if (res is AppResult.Success) _aniListAccount.value = res.data
        return res
    }

    suspend fun completeMalLogin(code: String, clientId: String = ""): AppResult<TrackerAccount> {
        val res = malClient.exchangeAuthorizationCode(code = code, clientId = clientId)
        if (res is AppResult.Success) _malAccount.value = res.data
        return res
    }

    fun logoutAniList() {
        aniListClient.logout()
        _aniListAccount.value = null
        applicationScope.launch {
            runCatching { syncQueueDao.deleteByTracker(AniListTrackerClient.TRACKER_ID) }
        }
    }

    fun logoutMal() {
        malClient.logout()
        _malAccount.value = null
        applicationScope.launch {
            runCatching { syncQueueDao.deleteByTracker(MalTrackerClient.TRACKER_ID) }
        }
    }

    /**
     * Ставит обновление статуса/серий/оценки в офлайн-очередь для ВСЕХ подключённых трекеров.
     * Схлопывает старые записи очереди по `(tracker, animeId)`, чтобы не отправлять устаревший прогресс.
     */
    suspend fun enqueueRateUpsertAll(
        animeId: String,
        shikimoriId: Long?,
        malId: Long?,
        anilistId: Long?,
        status: WatchStatus,
        episodes: Int,
        score: Int = 0,
    ) {
        val effectiveMalId = malId ?: shikimoriId
        shikimoriSyncRepository.enqueueRateUpsert(
            animeId = animeId,
            shikimoriId = shikimoriId ?: malId,
            status = status,
            episodes = episodes,
            score = score,
        )

        val now = System.currentTimeMillis()
        val payloadJson = json.encodeToString(
            MultiSyncPayload(
                malId = effectiveMalId,
                anilistId = anilistId,
                status = status,
                episodes = episodes.coerceAtLeast(0),
                score = score.coerceIn(0, 10),
            ),
        )

        if (_aniListAccount.value != null && (anilistId != null || effectiveMalId != null)) {
            syncQueueDao.deleteByTrackerAndAnime(AniListTrackerClient.TRACKER_ID, animeId)
            syncQueueDao.enqueue(
                SyncQueueEntity(
                    tracker = AniListTrackerClient.TRACKER_ID,
                    animeId = animeId,
                    action = ShikimoriSyncRepository.ACTION_UPSERT_RATE,
                    payloadJson = payloadJson,
                    createdAt = now,
                ),
            )
        }

        if (_malAccount.value != null && effectiveMalId != null && effectiveMalId > 0L) {
            syncQueueDao.deleteByTrackerAndAnime(MalTrackerClient.TRACKER_ID, animeId)
            syncQueueDao.enqueue(
                SyncQueueEntity(
                    tracker = MalTrackerClient.TRACKER_ID,
                    animeId = animeId,
                    action = ShikimoriSyncRepository.ACTION_UPSERT_RATE,
                    payloadJson = payloadJson,
                    createdAt = now,
                ),
            )
        }
    }

    suspend fun syncAniListTwoWay(): AppResult<TrackerSyncSummary> = aniListSyncMutex.withLock {
        val acc = _aniListAccount.value ?: aniListClient.getSavedAccount()?.also { _aniListAccount.value = it }
            ?: return@withLock AppResult.Error(AppError.Unauthorized("Аккаунт AniList не подключён"))

        syncQueueDao.purgePoisoned(maxRetries = 5)
        var pushed = 0
        var failed = 0
        val batch = syncQueueDao.peekBatch(AniListTrackerClient.TRACKER_ID, limit = 50, maxRetries = 5)
        val doneIds = mutableListOf<Long>()
        for (item in batch) {
            val payload = runCatching { json.decodeFromString<MultiSyncPayload>(item.payloadJson) }.getOrNull()
            if (payload == null) {
                doneIds += item.id
                continue
            }
            when (
                aniListClient.upsertAnimeEntry(
                    malId = payload.malId,
                    anilistId = payload.anilistId,
                    status = payload.status,
                    episodes = payload.episodes,
                    score = payload.score,
                )
            ) {
                is AppResult.Success -> {
                    pushed++
                    doneIds += item.id
                }
                is AppResult.Error -> {
                    failed++
                    syncQueueDao.incrementRetry(item.id)
                }
            }
        }
        if (doneIds.isNotEmpty()) syncQueueDao.deleteByIds(doneIds)

        when (val remoteRes = aniListClient.fetchUserAnimeList(acc.userId)) {
            is AppResult.Error -> remoteRes
            is AppResult.Success -> {
                val pulled = mergeRemoteRatesIntoRoom(remoteRes.data)
                AppResult.Success(TrackerSyncSummary("AniList", pushed, pulled, failed))
            }
        }
    }

    suspend fun syncMalTwoWay(): AppResult<TrackerSyncSummary> = malSyncMutex.withLock {
        _malAccount.value ?: malClient.getSavedAccount()?.also { _malAccount.value = it }
            ?: return@withLock AppResult.Error(AppError.Unauthorized("Аккаунт MyAnimeList не подключён"))

        syncQueueDao.purgePoisoned(maxRetries = 5)
        var pushed = 0
        var failed = 0
        val batch = syncQueueDao.peekBatch(MalTrackerClient.TRACKER_ID, limit = 50, maxRetries = 5)
        val doneIds = mutableListOf<Long>()
        for (item in batch) {
            val payload = runCatching { json.decodeFromString<MultiSyncPayload>(item.payloadJson) }.getOrNull()
            val malId = payload?.malId
            if (payload == null || malId == null || malId <= 0L) {
                doneIds += item.id
                continue
            }
            when (malClient.upsertAnimeStatus(malId, payload.status, payload.episodes, payload.score)) {
                is AppResult.Success -> {
                    pushed++
                    doneIds += item.id
                }
                is AppResult.Error -> {
                    failed++
                    syncQueueDao.incrementRetry(item.id)
                }
            }
        }
        if (doneIds.isNotEmpty()) syncQueueDao.deleteByIds(doneIds)

        when (val remoteRes = malClient.fetchUserAnimeList()) {
            is AppResult.Error -> remoteRes
            is AppResult.Success -> {
                val pulled = mergeRemoteRatesIntoRoom(remoteRes.data)
                AppResult.Success(TrackerSyncSummary("MyAnimeList", pushed, pulled, failed))
            }
        }
    }

    suspend fun syncAllConnected(): List<String> {
        val report = mutableListOf<String>()
        if (shikimoriSyncRepository.account.value != null) {
            when (val res = shikimoriSyncRepository.syncTwoWay()) {
                is AppResult.Success -> report += "Shikimori: ↑${res.data.pushedCount} ↓${res.data.pulledCount}"
                is AppResult.Error -> report += "Shikimori: ${res.error.message}"
            }
        }
        if (_aniListAccount.value != null) {
            when (val res = syncAniListTwoWay()) {
                is AppResult.Success -> report += "AniList: ↑${res.data.pushedCount} ↓${res.data.pulledCount}"
                is AppResult.Error -> report += "AniList: ${res.error.message}"
            }
        }
        if (_malAccount.value != null) {
            when (val res = syncMalTwoWay()) {
                is AppResult.Success -> report += "MAL: ↑${res.data.pushedCount} ↓${res.data.pulledCount}"
                is AppResult.Error -> report += "MAL: ${res.error.message}"
            }
        }
        return report
    }

    private suspend fun mergeRemoteRatesIntoRoom(remoteRates: List<RemoteAnimeRate>): Int {
        val malIds = remoteRates.mapNotNull { it.malId?.takeIf { id -> id > 0L } }.distinct()
        val idMap = catalogRepository.ensureShikimoriAnimesCached(malIds)
        var pulled = 0
        for (remote in remoteRates) {
            val malId = remote.malId ?: continue
            val localAnimeId = idMap[malId]
                ?: animeDao.getByShikimoriId(malId)?.id
                ?: continue
            val local = libraryDao.getEntry(localAnimeId)
            val merged = ShikimoriSyncRepository.mergeEntry(
                animeId = localAnimeId,
                local = local,
                remoteStatus = remote.status,
                remoteEpisodes = remote.episodes,
                remoteScore = remote.score,
                remoteUpdatedAtMs = remote.updatedAtMs,
            )
            libraryDao.upsert(merged)
            pulled++
        }
        return pulled
    }
}
