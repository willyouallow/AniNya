package com.aninya.core.database.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.database.entity.DownloadEntryEntity
import com.aninya.core.database.entity.EpisodeProgressEntity
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.database.entity.SourceTitleMappingEntity
import com.aninya.core.database.entity.SyncQueueEntity
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.WatchStatus
import kotlinx.coroutines.flow.Flow

data class ContinueWatchingRow(
    @Embedded(prefix = "anime_") val anime: AnimeEntity,
    @Embedded(prefix = "ep_") val progress: EpisodeProgressEntity,
)

data class LibraryWithAnimeRow(
    @Embedded(prefix = "lib_") val entry: LibraryEntryEntity,
    @Embedded(prefix = "anime_") val anime: AnimeEntity?,
)

@Dao
interface AnimeDao {
    @Upsert
    suspend fun upsertAll(items: List<AnimeEntity>)

    @Upsert
    suspend fun upsert(item: AnimeEntity)

    @Query("SELECT * FROM anime_cache WHERE id = :id")
    fun observeById(id: String): Flow<AnimeEntity?>

    @Query("SELECT * FROM anime_cache WHERE id = :id")
    suspend fun getById(id: String): AnimeEntity?

    @Query("SELECT * FROM anime_cache WHERE shikimoriId = :shikimoriId LIMIT 1")
    suspend fun getByShikimoriId(shikimoriId: Long): AnimeEntity?

    @Query("SELECT * FROM anime_cache WHERE anilibertyId = :anilibertyId LIMIT 1")
    suspend fun getByAnilibertyId(anilibertyId: Long): AnimeEntity?

    @Query("SELECT * FROM anime_cache WHERE malId = :malId LIMIT 1")
    suspend fun getByMalId(malId: Long): AnimeEntity?

    @Query("SELECT * FROM anime_cache WHERE anilistId = :anilistId LIMIT 1")
    suspend fun getByAnilistId(anilistId: Long): AnimeEntity?

    @Query("SELECT * FROM anime_cache WHERE shikimoriId IN (:ids) ORDER BY id ASC")
    suspend fun getByShikimoriIds(ids: List<Long>): List<AnimeEntity>

    @Query(
        """
        SELECT a.* FROM anime_cache a
        LEFT JOIN library_entry l ON l.animeId = a.id
        WHERE a.id IN (:ids) OR a.shikimoriId IN (:shiki) OR a.anilibertyId IN (:liberty)
           OR a.malId IN (:mal) OR a.anilistId IN (:aniList)
        ORDER BY (l.animeId IS NULL), a.id
        """,
    )
    suspend fun findIdentities(
        ids: List<String>, shiki: List<Long>, liberty: List<Long>, mal: List<Long>, aniList: List<Long>,
    ): List<AnimeEntity>

    @Query("SELECT * FROM anime_cache WHERE id IN (:ids)")
    suspend fun getByIdsRaw(ids: List<String>): List<AnimeEntity>

    suspend fun getByIds(ids: List<String>): List<AnimeEntity> {
        val unique = ids.distinct()
        if (unique.isEmpty()) return emptyList()
        if (unique.size <= 500) return getByIdsRaw(unique)
        return unique.chunked(500).flatMap { getByIdsRaw(it) }
    }

    @Query("SELECT * FROM anime_cache")
    suspend fun getAll(): List<AnimeEntity>

    @Query(
        """
        SELECT anime_cache.* FROM anime_cache
        JOIN anime_fts ON anime_cache.rowid = anime_fts.rowid
        WHERE anime_fts MATCH :ftsQuery
        LIMIT :limit
        """,
    )
    suspend fun searchFts(ftsQuery: String, limit: Int = 50): List<AnimeEntity>

    @Query(
        """
        SELECT anime_cache.id FROM anime_cache
        INNER JOIN library_entry ON library_entry.animeId = anime_cache.id
        JOIN anime_fts ON anime_cache.rowid = anime_fts.rowid
        WHERE anime_fts MATCH :ftsQuery
        LIMIT :limit
        """,
    )
    suspend fun searchLibraryFtsIds(ftsQuery: String, limit: Int = 200): List<String>
}

data class LibraryTotals(val titles: Int, val episodes: Long)

data class LibraryStatRow(
    val status: WatchStatus,
    val score: Int,
    val updatedAt: Long,
    val titleRu: String?,
    val genresJson: String?,
    val posterUrl: String?,
)

data class ViewingTotals(val episodes: Long, val repeats: Long, val minutes: Long)

@Dao
interface LibraryDao {
    @Query(
        """SELECT COUNT(*) AS titles, COALESCE(SUM(MAX(0, watchedEpisodesCount)), 0) AS episodes
           FROM library_entry""",
    )
    fun observeTotals(): Flow<LibraryTotals>

    @Query(
        """SELECT l.status, l.score, l.updatedAt, a.titleRu, a.genresJson, a.posterUrl
           FROM library_entry l LEFT JOIN anime_cache a ON a.id = l.animeId
           ORDER BY l.updatedAt DESC, l.animeId""",
    )
    fun observeLibraryStats(): Flow<List<LibraryStatRow>>

    @Query("INSERT OR REPLACE INTO library_revision(animeId, changedAt) VALUES (:animeId, :changedAt)")
    suspend fun recordLocalEdit(animeId: String, changedAt: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM library_revision WHERE animeId = :animeId AND changedAt >= :remoteTime)")
    suspend fun supersedesRemote(animeId: String, remoteTime: Long): Boolean

    @Upsert
    suspend fun upsert(entry: LibraryEntryEntity)

    @Upsert
    suspend fun upsertAll(entries: List<LibraryEntryEntity>)

    @Query("DELETE FROM library_entry WHERE animeId = :animeId")
    suspend fun delete(animeId: String)

    @Query("SELECT * FROM library_entry WHERE animeId = :animeId")
    fun observeEntry(animeId: String): Flow<LibraryEntryEntity?>

    @Query("SELECT * FROM library_entry WHERE animeId = :animeId")
    suspend fun getEntry(animeId: String): LibraryEntryEntity?

    @Query("SELECT * FROM library_entry ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<LibraryEntryEntity>>

    @Query("SELECT * FROM library_entry")
    suspend fun getAll(): List<LibraryEntryEntity>

    @Query("SELECT * FROM library_entry WHERE status = :status ORDER BY updatedAt DESC")
    fun observeByStatus(status: WatchStatus): Flow<List<LibraryEntryEntity>>

    @Query(
        """
        SELECT
            le.animeId AS lib_animeId, le.status AS lib_status, le.score AS lib_score,
            le.watchedEpisodesCount AS lib_watchedEpisodesCount,
            le.preferredProviderId AS lib_preferredProviderId, le.preferredVoiceover AS lib_preferredVoiceover,
            le.notifyNewEpisodes AS lib_notifyNewEpisodes, le.lastNotifiedEpisode AS lib_lastNotifiedEpisode,
            le.rewatchCount AS lib_rewatchCount, le.userNote AS lib_userNote, le.updatedAt AS lib_updatedAt,
            a.id AS anime_id, a.shikimoriId AS anime_shikimoriId, a.malId AS anime_malId,
            a.anilistId AS anime_anilistId, a.anilibertyId AS anime_anilibertyId,
            a.titleRu AS anime_titleRu, a.titleEn AS anime_titleEn, a.titleRomaji AS anime_titleRomaji,
            a.synonymsJson AS anime_synonymsJson, a.description AS anime_description,
            a.posterUrl AS anime_posterUrl, a.bannerUrl AS anime_bannerUrl,
            a.episodesTotal AS anime_episodesTotal, a.episodesAired AS anime_episodesAired,
            a.status AS anime_status, a.kind AS anime_kind, a.year AS anime_year,
            a.score AS anime_score, a.genresJson AS anime_genresJson,
            a.seedColorArgb AS anime_seedColorArgb, a.updatedAt AS anime_updatedAt
        FROM library_entry le
        LEFT JOIN anime_cache a ON a.id = le.animeId
        WHERE le.status = :status
        ORDER BY le.updatedAt DESC
        """,
    )
    fun observeWithAnimeByStatus(status: WatchStatus): Flow<List<LibraryWithAnimeRow>>

    @Query("SELECT * FROM library_entry WHERE status = 'WATCHING' AND notifyNewEpisodes = 1")
    suspend fun getNotificationCandidates(): List<LibraryEntryEntity>

    @Query("UPDATE library_entry SET notifyNewEpisodes = :enabled WHERE animeId = :animeId")
    suspend fun updateNotifyNewEpisodes(animeId: String, enabled: Boolean)

    @Query(
        """UPDATE library_entry SET lastNotifiedEpisode = :episodeNumber WHERE animeId = :animeId
           AND lastNotifiedEpisode = :previous AND updatedAt = :revision
           AND status = 'WATCHING' AND notifyNewEpisodes = 1""",
    )
    suspend fun updateLastNotifiedEpisode(animeId: String, episodeNumber: Int, previous: Int, revision: Long)
}

@Dao
interface EpisodeProgressDao {
    // Imported totals contain numbered episodes only. Specials and repeats are counted separately.
    // A hidden history row still represents a viewing. Estimate missing durations as 24 minutes.
    @Query(
        """
        WITH recorded AS (
            SELECT COUNT(*) AS watched, COALESCE(SUM(MAX(0, repeatCount)), 0) AS repeats,
                   TOTAL((CASE WHEN durationMs > 0 THEN durationMs ELSE 1440000 END)
                         * (1 + MAX(0, repeatCount))) AS elapsed
            FROM episode_progress WHERE isWatched = 1
        ), imported AS (
            SELECT COALESCE(SUM(MAX(0, l.watchedEpisodesCount - COALESCE(p.numbered, 0))), 0) AS missing
            FROM library_entry l LEFT JOIN (
                SELECT animeId, COUNT(*) AS numbered
                FROM episode_progress WHERE isWatched = 1 AND episodeNumber > 0
                GROUP BY animeId
            ) p ON p.animeId = l.animeId
        )
        SELECT watched + repeats + missing AS episodes, repeats,
               CAST(elapsed / 60000 AS INTEGER) + 24 * missing AS minutes
        FROM recorded CROSS JOIN imported
        """,
    )
    fun observeViewingTotals(): Flow<ViewingTotals>

    @Upsert
    suspend fun upsert(progress: EpisodeProgressEntity)

    @Upsert
    suspend fun upsertAll(items: List<EpisodeProgressEntity>)

    @Query("SELECT * FROM episode_progress")
    suspend fun getAll(): List<EpisodeProgressEntity>

    @Query("SELECT * FROM episode_progress")
    fun observeAll(): Flow<List<EpisodeProgressEntity>>

    @Query("SELECT * FROM episode_progress WHERE animeId = :animeId AND episodeNumber BETWEEN 1 AND :last")
    suspend fun getThrough(animeId: String, last: Int): List<EpisodeProgressEntity>

    @Query("SELECT * FROM episode_progress WHERE animeId = :animeId ORDER BY episodeNumber ASC")
    fun observeForAnime(animeId: String): Flow<List<EpisodeProgressEntity>>

    @Query("SELECT * FROM episode_progress WHERE animeId = :animeId AND episodeNumber = :episodeNumber LIMIT 1")
    suspend fun getForEpisode(animeId: String, episodeNumber: Int): EpisodeProgressEntity?

    @Query(
        """
        SELECT
            a.id AS anime_id, a.shikimoriId AS anime_shikimoriId, a.malId AS anime_malId,
            a.anilistId AS anime_anilistId, a.anilibertyId AS anime_anilibertyId,
            a.titleRu AS anime_titleRu, a.titleEn AS anime_titleEn, a.titleRomaji AS anime_titleRomaji,
            a.synonymsJson AS anime_synonymsJson, a.description AS anime_description,
            a.posterUrl AS anime_posterUrl, a.bannerUrl AS anime_bannerUrl,
            a.episodesTotal AS anime_episodesTotal, a.episodesAired AS anime_episodesAired,
            a.status AS anime_status, a.kind AS anime_kind, a.year AS anime_year,
            a.score AS anime_score, a.genresJson AS anime_genresJson,
            a.seedColorArgb AS anime_seedColorArgb, a.updatedAt AS anime_updatedAt,
            ep.animeId AS ep_animeId, ep.episodeNumber AS ep_episodeNumber,
            ep.positionMs AS ep_positionMs, ep.durationMs AS ep_durationMs,
            ep.isWatched AS ep_isWatched, ep.lastProviderId AS ep_lastProviderId,
            ep.lastVoiceover AS ep_lastVoiceover, ep.watchedAt AS ep_watchedAt, ep.showInHistory AS ep_showInHistory,
            ep.nextEpisodeNumber AS ep_nextEpisodeNumber, ep.rewatching AS ep_rewatching, ep.repeatCount AS ep_repeatCount
        FROM episode_progress ep
        INNER JOIN anime_cache a ON a.id = ep.animeId
        WHERE ep.watchedAt = (
            SELECT MAX(ep2.watchedAt) FROM episode_progress ep2 WHERE ep2.animeId = ep.animeId
        )
        AND ep.episodeNumber = (
            SELECT MAX(ep3.episodeNumber) FROM episode_progress ep3
            WHERE ep3.animeId = ep.animeId AND ep3.watchedAt = ep.watchedAt
        )
        AND NOT (
            ep.isWatched = 1 AND ep.rewatching = 0 AND ep.nextEpisodeNumber IS NULL AND a.episodesTotal IS NOT NULL AND a.episodesTotal > 0 AND ep.episodeNumber >= a.episodesTotal
        )
        AND NOT (ep.isWatched = 1 AND ep.rewatching = 0 AND ep.nextEpisodeNumber IS NULL AND a.status = 'ONGOING' AND a.episodesAired IS NOT NULL AND ep.episodeNumber >= a.episodesAired)
        AND NOT (ep.isWatched = 1 AND ep.rewatching = 0 AND ep.episodeNumber <= 0 AND ep.nextEpisodeNumber IS NULL)
        AND NOT EXISTS (
            SELECT 1 FROM library_entry le
            WHERE le.animeId = ep.animeId AND (le.status = 'DROPPED' OR (le.status = 'COMPLETED' AND ep.rewatching = 0))
        )
        ORDER BY ep.watchedAt DESC
        LIMIT :limit
        """,
    )
    fun observeContinueWatching(limit: Int = 20): Flow<List<ContinueWatchingRow>>

    @Query(
        """
        SELECT
            a.id AS anime_id, a.shikimoriId AS anime_shikimoriId, a.malId AS anime_malId,
            a.anilistId AS anime_anilistId, a.anilibertyId AS anime_anilibertyId,
            a.titleRu AS anime_titleRu, a.titleEn AS anime_titleEn, a.titleRomaji AS anime_titleRomaji,
            a.synonymsJson AS anime_synonymsJson, a.description AS anime_description,
            a.posterUrl AS anime_posterUrl, a.bannerUrl AS anime_bannerUrl,
            a.episodesTotal AS anime_episodesTotal, a.episodesAired AS anime_episodesAired,
            a.status AS anime_status, a.kind AS anime_kind, a.year AS anime_year,
            a.score AS anime_score, a.genresJson AS anime_genresJson,
            a.seedColorArgb AS anime_seedColorArgb, a.updatedAt AS anime_updatedAt,
            ep.animeId AS ep_animeId, ep.episodeNumber AS ep_episodeNumber,
            ep.positionMs AS ep_positionMs, ep.durationMs AS ep_durationMs,
            ep.isWatched AS ep_isWatched, ep.lastProviderId AS ep_lastProviderId,
            ep.lastVoiceover AS ep_lastVoiceover, ep.watchedAt AS ep_watchedAt, ep.showInHistory AS ep_showInHistory,
            ep.nextEpisodeNumber AS ep_nextEpisodeNumber, ep.rewatching AS ep_rewatching, ep.repeatCount AS ep_repeatCount
        FROM episode_progress ep
        INNER JOIN anime_cache a ON a.id = ep.animeId
        WHERE ep.showInHistory = 1
        ORDER BY ep.watchedAt DESC
        LIMIT :limit
        """,
    )
    fun observeWatchHistory(limit: Int = 50): Flow<List<ContinueWatchingRow>>

    @Query("UPDATE episode_progress SET showInHistory = 0 WHERE showInHistory = 1")
    suspend fun clearHistory()
}

@Dao
interface SourceMappingDao {
    @Upsert
    suspend fun upsert(mapping: SourceTitleMappingEntity)

    @Upsert
    suspend fun upsertAll(mappings: List<SourceTitleMappingEntity>)

    @Query("SELECT * FROM source_title_mapping")
    suspend fun getAll(): List<SourceTitleMappingEntity>

    @Query("SELECT * FROM source_title_mapping WHERE animeId = :animeId AND providerId = :providerId")
    suspend fun getMapping(animeId: String, providerId: String): SourceTitleMappingEntity?

    @Query("SELECT * FROM source_title_mapping WHERE animeId = :animeId")
    fun observeMappings(animeId: String): Flow<List<SourceTitleMappingEntity>>

    @Query("DELETE FROM source_title_mapping WHERE animeId = :animeId AND providerId = :providerId")
    suspend fun deleteMapping(animeId: String, providerId: String)

    @Query("DELETE FROM source_title_mapping WHERE providerId = :providerId")
    suspend fun deleteByProvider(providerId: String)
}

@Dao
interface SyncQueueDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(item: SyncQueueEntity): Long

    @Query("SELECT COUNT(*) FROM sync_queue")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE retryCount >= 5 AND accountId != 0")
    fun observeFailedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE accountId = 0")
    fun observeLegacyCount(): Flow<Int>

    @Query("SELECT MAX(id) FROM sync_queue WHERE accountId != 0 AND retryCount = 0")
    fun observeNewWork(): Flow<Long?>

    @Query("UPDATE OR IGNORE sync_queue SET accountId = :accountId, retryCount = 0 WHERE tracker = :tracker AND accountId = 0")
    suspend fun claimLegacy(tracker: String, accountId: Long)

    @Query("DELETE FROM sync_queue WHERE tracker = :tracker AND accountId = 0 AND animeId IN (SELECT animeId FROM sync_queue WHERE tracker = :tracker AND accountId = :accountId)")
    suspend fun discardSupersededLegacy(tracker: String, accountId: Long)

    @Query("SELECT * FROM sync_queue WHERE tracker = :tracker AND accountId = :accountId AND retryCount < 5 AND id > :afterId ORDER BY id LIMIT :limit")
    suspend fun peekBatch(tracker: String, accountId: Long, afterId: Long, limit: Int = 50): List<SyncQueueEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM sync_queue WHERE tracker = :tracker AND accountId IN (0, :accountId) AND animeId = :animeId)")
    suspend fun hasPending(tracker: String, accountId: Long, animeId: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM sync_queue WHERE id = :id AND tracker = :tracker AND accountId = :accountId)")
    suspend fun isCurrent(id: Long, tracker: String, accountId: Long): Boolean

    @Query("DELETE FROM sync_queue WHERE id = :id")
    suspend fun acknowledge(id: Long)

    @Query("UPDATE sync_queue SET retryCount = 0 WHERE tracker = :tracker AND accountId = :accountId AND retryCount >= 5")
    suspend fun retryFailed(tracker: String, accountId: Long)

    @Query("UPDATE sync_queue SET retryCount = retryCount + 1 WHERE id = :id")
    suspend fun incrementRetry(id: Long)
}

@Dao
interface DownloadDao {
    @Upsert
    suspend fun upsert(entry: DownloadEntryEntity)

    @Query("SELECT * FROM download_entry ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<DownloadEntryEntity>>

    @Query("SELECT * FROM download_entry WHERE animeId = :animeId ORDER BY episodeNumber ASC")
    fun observeForAnime(animeId: String): Flow<List<DownloadEntryEntity>>

    @Query(
        """SELECT * FROM download_entry
           WHERE animeId = :animeId AND episodeNumber = :episodeNumber AND providerId = :providerId
           AND (:voiceover IS NULL OR voiceover = :voiceover)
           AND (:quality IS NULL OR quality = :quality)
           ORDER BY (status = 'COMPLETED') DESC, updatedAt DESC LIMIT 1""",
    )
    suspend fun getEntry(
        animeId: String, episodeNumber: Int, providerId: String, voiceover: String?, quality: String? = null,
    ): DownloadEntryEntity?

    @Query("SELECT * FROM download_entry WHERE status = :status")
    suspend fun getByStatus(status: DownloadStatus): List<DownloadEntryEntity>

    // A worker that was cancelled, replaced or deleted can never recreate its row.
    @Query(
        """UPDATE download_entry SET status = :status, progress = :progress, localFilePath = :path,
           totalBytes = :bytes, updatedAt = :now
           WHERE animeId = :animeId AND episodeNumber = :episodeNumber AND providerId = :providerId
           AND voiceover = :voiceover AND quality = :quality AND workId IS :workId
           AND status NOT IN ('PAUSED', 'COMPLETED')""",
    )
    suspend fun updateWork(
        animeId: String, episodeNumber: Int, providerId: String, voiceover: String, quality: String,
        workId: String?, status: DownloadStatus, progress: Float, path: String?, bytes: Long, now: Long,
    ): Int

    @Query(
        """UPDATE download_entry SET status = 'PAUSED', updatedAt = :now
           WHERE animeId = :animeId AND episodeNumber = :episodeNumber AND providerId = :providerId
           AND voiceover = :voiceover AND quality = :quality AND workId IS :workId AND status != 'COMPLETED'""",
    )
    suspend fun pause(
        animeId: String, episodeNumber: Int, providerId: String, voiceover: String,
        quality: String, workId: String?, now: Long,
    ): Int

    @Query("SELECT EXISTS(SELECT 1 FROM download_entry WHERE localFilePath = :path)")
    suspend fun usesFile(path: String): Boolean

    @Query(
        """DELETE FROM download_entry WHERE animeId = :animeId AND episodeNumber = :episodeNumber
           AND providerId = :providerId AND voiceover = :voiceover AND quality = :quality
           AND workId IS :workId AND localFilePath IS :path""",
    )
    suspend fun delete(
        animeId: String, episodeNumber: Int, providerId: String, voiceover: String, quality: String,
        workId: String?, path: String?,
    ): Int
}
