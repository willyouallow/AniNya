package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.dao.SyncQueueDao
import com.aninya.core.database.entity.SyncQueueEntity
import com.aninya.core.model.WatchStatus
import com.aninya.data.catalog.CatalogRepository
import androidx.room.withTransaction
import com.aninya.core.database.AniNyaDatabase
import com.aninya.core.model.Anime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject

@Serializable
private data class MultiSyncPayload(
    val malId: Long? = null,
    val anilistId: Long? = null,
    val status: WatchStatus,
    val episodes: Int,
    val score: Int = 0,
    val rewatchCount: Int = 0,
    val userNote: String? = null,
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
class MultiTrackerSyncCoordinator @Inject constructor(
    private val shikimoriSyncRepository: ShikimoriSyncRepository,
    private val aniListClient: AniListTrackerClient,
    private val malClient: MalTrackerClient,
    private val catalogRepository: CatalogRepository,
    private val libraryDao: LibraryDao,
    private val syncQueueDao: SyncQueueDao,
    private val json: Json,
    private val database: AniNyaDatabase,
    profile: com.aninya.core.common.LocalProfile,
) {
    private class Session(aniList: AniListTrackerClient, mal: MalTrackerClient) {
        val aniListLock = Mutex()
        val malLock = Mutex()
        val aniListAccount = MutableStateFlow(aniList.getSavedAccount())
        val malAccount = MutableStateFlow(mal.getSavedAccount())
    }
    private val session = profile.shared(Session::class.java) { Session(aniListClient, malClient) }
    private val aniListSyncMutex = session.aniListLock
    private val malSyncMutex = session.malLock
    private val _aniListAccount = session.aniListAccount
    val aniListAccount: StateFlow<TrackerAccount?> = _aniListAccount.asStateFlow()
    private val _malAccount = session.malAccount
    val malAccount: StateFlow<TrackerAccount?> = _malAccount.asStateFlow()

    val hasBuiltInAniListClientId: Boolean get() = aniListClient.hasBuiltInClientId
    val hasBuiltInMalClientId: Boolean get() = malClient.hasBuiltInClientId

    fun getAniListClientId(): String = aniListClient.getClientId()
    fun getMalClientId(): String = malClient.getClientId()

    fun buildAniListAuthUrl(clientId: String): String {
        return aniListClient.buildAuthorizeUrl(clientId)
    }

    fun buildMalAuthUrl(clientId: String): String =
        malClient.buildAuthorizeUrl(clientId)

    suspend fun completeAniListLogin(rawTokenOrUri: String, clientId: String = ""): AppResult<TrackerAccount> = aniListSyncMutex.withLock {
        val res = aniListClient.completeTokenLogin(rawTokenOrUri, clientId)
        if (res is AppResult.Success) _aniListAccount.value = res.data
        return res
    }

    suspend fun completeMalLogin(code: String, clientId: String = ""): AppResult<TrackerAccount> = malSyncMutex.withLock {
        val res = malClient.exchangeAuthorizationCode(code = code, clientId = clientId)
        if (res is AppResult.Success) _malAccount.value = res.data
        return res
    }

    suspend fun logoutAniList() = aniListSyncMutex.withLock {
        aniListClient.logout().also { success -> if (success) _aniListAccount.value = null }
    }

    suspend fun logoutMal() = malSyncMutex.withLock {
        malClient.logout().also { success -> if (success) _malAccount.value = null }
    }

    val failedCount = syncQueueDao.observeFailedCount()
    val unassignedCount = syncQueueDao.observeLegacyCount()

    suspend fun claimLegacyQueue() = database.withTransaction {
        suspend fun claim(tracker: String, owner: Long?) {
            if (owner == null) return
            syncQueueDao.claimLegacy(tracker, owner)
            syncQueueDao.discardSupersededLegacy(tracker, owner)
        }
        claim(ShikimoriSyncRepository.TRACKER_SHIKIMORI, shikimoriSyncRepository.account.value?.userId)
        claim(AniListTrackerClient.TRACKER_ID, _aniListAccount.value?.userId)
        claim(MalTrackerClient.TRACKER_ID, _malAccount.value?.userId)
    }

    /** Never persist a watched threshold crossing without the associated library and outbox changes. */
    suspend fun recordPlayback(
        anime: Anime, episode: Int, positionMs: Long, durationMs: Long,
        providerId: String, voiceover: String, threshold: Int, nextEpisode: Int?, scrobble: Boolean, canStartRepeat: Boolean,
    ) = database.withTransaction {
        catalogRepository.saveEpisodeProgress(
            anime.id, episode, positionMs, durationMs, providerId, voiceover, threshold, nextEpisode, canStartRepeat,
        )
        if (scrobble && episode > 0) {
            val existing = libraryDao.getEntry(anime.id)
            val count = maxOf(existing?.watchedEpisodesCount ?: 0, episode)
            val status = when {
                anime.episodesTotal?.let { it > 0 && count >= it } == true -> WatchStatus.COMPLETED
                existing == null || existing.status == WatchStatus.PLANNED -> WatchStatus.WATCHING
                else -> existing.status
            }
            updateLibrary(
                anime, status, watchedEpisodes = count,
                preferredProviderId = providerId, preferredVoiceover = voiceover,
            )
        }
    }

    /** Single transaction for the library and every connected account's outbox. */
    suspend fun updateLibrary(
        anime: Anime,
        status: WatchStatus?,
        score: Int? = null,
        watchedEpisodes: Int? = null,
        preferredProviderId: String? = null,
        preferredVoiceover: String? = null,
        markThrough: Int? = null,
        notifyNewEpisodes: Boolean? = null,
        rewatchCount: Int? = null,
        userNote: String? = null,
    ) = database.withTransaction {
        val canonical = catalogRepository.cacheAnimeList(listOf(anime)).single()
        libraryDao.recordLocalEdit(canonical.id, System.currentTimeMillis())
        val existing = libraryDao.getEntry(canonical.id)
        val count = (watchedEpisodes ?: existing?.watchedEpisodesCount ?: 0).coerceAtLeast(0)
        val rating = (score ?: existing?.score ?: 0).coerceIn(0, 10)
        if (status == null) {
            libraryDao.delete(canonical.id)
        } else {
            if (markThrough != null) {
                catalogRepository.markEpisodesWatchedUpTo(
                    canonical.id, markThrough, preferredProviderId ?: "aniliberty", preferredVoiceover ?: "AniLiberty",
                )
            }
            catalogRepository.updateLibraryEntryDetails(
                canonical, status, rating, count, preferredProviderId, preferredVoiceover, rewatchCount, userNote, notifyNewEpisodes,
            )
        }
        val repeats = (rewatchCount ?: existing?.rewatchCount ?: 0).coerceAtLeast(0)
        val note = userNote?.trim() ?: existing?.userNote
        val mal = canonical.malId
        val aniList = canonical.anilistId
        val shiki = canonical.shikimoriId
        shikimoriSyncRepository.enqueueRateUpsert(
            canonical.id, shiki, status ?: WatchStatus.PLANNED, count, rating, delete = status == null,
            rewatchCount = repeats, userNote = note,
        )
        val payload = json.encodeToString(MultiSyncPayload(mal, aniList, status ?: WatchStatus.PLANNED, count, rating, repeats, note))
        suspend fun enqueue(account: TrackerAccount) {
            syncQueueDao.enqueue(
                SyncQueueEntity(
                    tracker = account.trackerId, accountId = account.userId, animeId = canonical.id,
                    action = if (status == null) ShikimoriSyncRepository.ACTION_DELETE_RATE
                        else ShikimoriSyncRepository.ACTION_UPSERT_RATE,
                    payloadJson = payload, createdAt = System.currentTimeMillis(),
                ),
            )
        }
        if (aniList != null || mal != null) _aniListAccount.value?.let { enqueue(it) }
        if (mal != null && mal > 0) _malAccount.value?.let { enqueue(it) }
        Unit
    }

    private suspend fun push(account: TrackerAccount, manual: Boolean) =
        syncQueueDao.drain(account.trackerId, account.userId, manual) { item ->
            val payload = json.decodeFromString<MultiSyncPayload>(item.payloadJson)
            val delete = when (item.action) {
                ShikimoriSyncRepository.ACTION_DELETE_RATE -> true
                ShikimoriSyncRepository.ACTION_UPSERT_RATE -> false
                else -> return@drain AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_unknown_sync_operation)))
            }
            if (account.trackerId == AniListTrackerClient.TRACKER_ID) {
                if (delete) aniListClient.deleteAnimeEntry(payload.malId, payload.anilistId)
                else aniListClient.upsertAnimeEntry(
                    payload.malId, payload.anilistId, payload.status, payload.episodes, payload.score,
                    payload.rewatchCount, payload.userNote,
                )
            } else {
                malClient.upsertAnimeStatus(
                    requireNotNull(payload.malId), payload.status, payload.episodes, payload.score, delete,
                    payload.rewatchCount, payload.userNote,
                )
            }
        }

    suspend fun pushPending(): Boolean {
        val shiki = shikimoriSyncRepository.pushPending()
        val aniList = aniListSyncMutex.withLock { _aniListAccount.value?.let { push(it, manual = false).retry } }
        val mal = malSyncMutex.withLock { _malAccount.value?.let { push(it, manual = false).retry } }
        return shiki || aniList == true || mal == true
    }

    suspend fun syncAniListTwoWay(): AppResult<TrackerSyncSummary> = aniListSyncMutex.withLock {
        val account = _aniListAccount.value
            ?: return@withLock AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_anilist_account_not_connected)))
        sync(account, "AniList") { aniListClient.fetchUserAnimeList(account.userId) }
    }

    suspend fun syncMalTwoWay(): AppResult<TrackerSyncSummary> = malSyncMutex.withLock {
        val account = _malAccount.value
            ?: return@withLock AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_myanimelist_account_not_connected)))
        sync(account, "MyAnimeList") { malClient.fetchUserAnimeList() }
    }

    private suspend fun sync(
        account: TrackerAccount,
        name: String,
        fetch: suspend () -> AppResult<List<RemoteAnimeRate>>,
    ): AppResult<TrackerSyncSummary> {
        val result = push(account, manual = true)
        return when (val remote = fetch()) {
            is AppResult.Error -> remote
            is AppResult.Success -> {
                val pulled = mergeRemoteRatesIntoRoom(remote.data, account)
                AppResult.Success(TrackerSyncSummary(name, result.sent, pulled, result.failed))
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

    private suspend fun mergeRemoteRatesIntoRoom(remoteRates: List<RemoteAnimeRate>, account: TrackerAccount): Int {
        val pairs = remoteRates.mapNotNull { remote ->
            val mal = remote.malId?.takeIf { it > 0L }
            val aniList = remote.anilistId?.takeIf { it > 0L }
            val id = when {
                mal != null -> "mal:$mal"
                aniList != null -> "anilist:$aniList"
                else -> return@mapNotNull null
            }
            remote to Anime(
                id = id, malId = mal, anilistId = aniList, titleRu = remote.title?.takeIf { it.isNotBlank() } ?: id,
            )
        }
        val cached = catalogRepository.cacheAnimeList(pairs.map { it.second }, metadataOnly = true)
        var pulled = 0
        for ((i, pair) in pairs.withIndex()) {
            val remote = pair.first
            val localAnimeId = cached[i].id
            database.withTransaction {
                if (syncQueueDao.hasPending(account.trackerId, account.userId, localAnimeId)) return@withTransaction
                val local = libraryDao.getEntry(localAnimeId)
                if (libraryDao.supersedesRemote(localAnimeId, remote.updatedAtMs)) return@withTransaction
                val merged = ShikimoriSyncRepository.mergeEntry(
                    animeId = localAnimeId,
                    local = local,
                    remoteStatus = remote.status,
                    remoteEpisodes = remote.episodes,
                    remoteScore = remote.score,
                    remoteUpdatedAtMs = remote.updatedAtMs,
                    remoteRewatchCount = remote.rewatchCount, remoteUserNote = remote.userNote,
                )
                libraryDao.upsert(merged)
                pulled++
            }
        }
        return pulled
    }
}
