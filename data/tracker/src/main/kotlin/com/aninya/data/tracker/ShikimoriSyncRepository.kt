package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
import com.aninya.core.common.AppError
import com.aninya.core.common.AppResult
import androidx.room.withTransaction
import com.aninya.core.database.AniNyaDatabase
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.dao.SyncQueueDao
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.database.entity.SyncQueueEntity
import com.aninya.core.model.WatchStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject

/**
 * Офлайн-очередь и двусторонняя синхронизация с Shikimori:
 * - Все локальные изменения сначала пишутся в Room + `sync_queue` (zero-latency, с коалесцингом по animeId).
 * - При слиянии используется стратегия `max(localEpisodes, remoteEpisodes)` и `lastModifiedWins` для статуса/оценки.
 */
class ShikimoriSyncRepository @Inject constructor(
    private val shikimoriClient: ShikimoriClient,
    private val catalogRepository: com.aninya.data.catalog.CatalogRepository,
    private val animeDao: AnimeDao,
    private val libraryDao: LibraryDao,
    private val syncQueueDao: SyncQueueDao,
    private val json: Json,
    private val database: AniNyaDatabase,
    profile: com.aninya.core.common.LocalProfile,
) {
    private class Session(client: ShikimoriClient) {
        val account = MutableStateFlow(client.getSavedAccount())
        val lock = Mutex()
    }
    private val session = profile.shared(Session::class.java) { Session(shikimoriClient) }
    private val _account = session.account
    val account: StateFlow<ShikimoriAccount?> = _account.asStateFlow()
    private val syncMutex = session.lock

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
    ): AppResult<ShikimoriAccount> = syncMutex.withLock {
        val res = shikimoriClient.exchangeAuthorizationCode(code, clientId, clientSecret, redirectUri)
        if (res is AppResult.Success) {
            _account.value = res.data
        }
        return res
    }

    suspend fun logout() = syncMutex.withLock {
        shikimoriClient.logout().also { success -> if (success) _account.value = null }
    }

    suspend fun enqueueRateUpsert(
        animeId: String,
        shikimoriId: Long?,
        status: WatchStatus,
        episodes: Int,
        score: Int = 0,
        delete: Boolean = false,
        rewatchCount: Int = 0,
        userNote: String? = null,
    ) {
        // Не копим «мёртвую» очередь, если пользователь не авторизован в Shikimori.
        val owner = _account.value?.userId ?: return
        if (shikimoriId == null || shikimoriId <= 0L) return
        val payload = SyncRatePayload(
            shikimoriId = shikimoriId,
            status = status,
            episodes = episodes.coerceAtLeast(0),
            score = score.coerceIn(0, 10),
            rewatchCount = rewatchCount, userNote = userNote,
        )
        // Коалесцируем очередь: оставляем только последнее состояние для данного аниме.
        syncQueueDao.enqueue(
            SyncQueueEntity(
                tracker = TRACKER_SHIKIMORI,
                animeId = animeId,
                accountId = owner,
                action = if (delete) ACTION_DELETE_RATE else ACTION_UPSERT_RATE,
                payloadJson = json.encodeToString(payload),
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    internal suspend fun pushPending(): Boolean = syncMutex.withLock {
        val userId = _account.value?.userId ?: return@withLock false
        push(userId, manual = false).retry
    }

    private suspend fun push(userId: Long, manual: Boolean) =
        syncQueueDao.drain(TRACKER_SHIKIMORI, userId, manual) { item ->
            val payload = json.decodeFromString<SyncRatePayload>(item.payloadJson)
            when (item.action) {
                ACTION_UPSERT_RATE -> shikimoriClient.upsertUserRate(userId, payload)
                ACTION_DELETE_RATE -> shikimoriClient.deleteUserRate(userId, payload.shikimoriId)
                else -> AppResult.Error(AppError.Parsing(appText(TextRes.string.aninya_unknown_sync_operation)))
            }
        }

    suspend fun syncTwoWay(): AppResult<ShikimoriSyncSummary> = syncMutex.withLock {
        val acc = _account.value ?: shikimoriClient.getSavedAccount()?.also { _account.value = it }
            ?: return@withLock AppResult.Error(AppError.Unauthorized(appText(TextRes.string.aninya_shikimori_account_not_connected)))

        val (pushed, failed) = push(acc.userId, manual = true)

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
                    database.withTransaction {
                        if (syncQueueDao.hasPending(TRACKER_SHIKIMORI, acc.userId, localAnimeId)) return@withTransaction
                        val local = libraryDao.getEntry(localAnimeId)
                        val remoteUpdatedMs = parseIsoTimestampMs(remote.updatedAt)
                        if (libraryDao.supersedesRemote(localAnimeId, remoteUpdatedMs)) return@withTransaction
                        val merged = mergeEntry(
                            animeId = localAnimeId,
                            local = local,
                            remoteStatus = remote.status.fromShikimoriStatus(),
                            remoteEpisodes = remote.episodes,
                            remoteScore = remote.score,
                            remoteUpdatedAtMs = remoteUpdatedMs,
                            remoteRewatchCount = remote.rewatches, remoteUserNote = remote.text,
                        )
                        libraryDao.upsert(merged)
                        pulled++
                    }
                }
                AppResult.Success(ShikimoriSyncSummary(pushedCount = pushed, pulledCount = pulled, failedCount = failed))
            }
        }
    }

    companion object {
        const val TRACKER_SHIKIMORI = "SHIKIMORI"
        const val ACTION_DELETE_RATE = "DELETE_RATE"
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
