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

@Dao
interface LibraryDao {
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

    @Query("UPDATE library_entry SET lastNotifiedEpisode = :episodeNumber WHERE animeId = :animeId")
    suspend fun updateLastNotifiedEpisode(animeId: String, episodeNumber: Int)

    @Query("UPDATE library_entry SET notifyNewEpisodes = :enabled WHERE animeId = :animeId")
    suspend fun updateNotifyNewEpisodes(animeId: String, enabled: Boolean)
}

@Dao
interface EpisodeProgressDao {
    @Upsert
    suspend fun upsert(progress: EpisodeProgressEntity)

    @Upsert
    suspend fun upsertAll(items: List<EpisodeProgressEntity>)

    @Query("SELECT * FROM episode_progress")
    suspend fun getAll(): List<EpisodeProgressEntity>

    @Query("SELECT * FROM episode_progress")
    fun observeAll(): Flow<List<EpisodeProgressEntity>>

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
            ep.lastVoiceover AS ep_lastVoiceover, ep.watchedAt AS ep_watchedAt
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
            ep.isWatched = 1 AND a.episodesTotal IS NOT NULL AND a.episodesTotal > 0 AND ep.episodeNumber >= a.episodesTotal
        )
        AND NOT EXISTS (
            SELECT 1 FROM library_entry le
            WHERE le.animeId = ep.animeId AND le.status IN ('COMPLETED', 'DROPPED')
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
            ep.lastVoiceover AS ep_lastVoiceover, ep.watchedAt AS ep_watchedAt
        FROM episode_progress ep
        INNER JOIN anime_cache a ON a.id = ep.animeId
        ORDER BY ep.watchedAt DESC
        LIMIT :limit
        """,
    )
    fun observeWatchHistory(limit: Int = 50): Flow<List<ContinueWatchingRow>>

    @Query("DELETE FROM episode_progress")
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

    @Query("SELECT COUNT(*) FROM sync_queue WHERE retryCount < :maxRetries")
    fun observePendingCount(maxRetries: Int = 5): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE tracker = :tracker AND retryCount < :maxRetries")
    fun observePendingCountByTracker(tracker: String, maxRetries: Int = 5): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE retryCount >= :maxRetries")
    fun observeFailedCount(maxRetries: Int = 5): Flow<Int>

    @Query("UPDATE sync_queue SET retryCount = 0 WHERE retryCount >= :maxRetries")
    suspend fun resetFailedRetries(maxRetries: Int = 5)

    @Query("SELECT * FROM sync_queue WHERE tracker = :tracker AND retryCount < :maxRetries ORDER BY createdAt ASC LIMIT :limit")
    suspend fun peekBatch(tracker: String, limit: Int = 50, maxRetries: Int = 5): List<SyncQueueEntity>

    @Query("DELETE FROM sync_queue WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM sync_queue WHERE tracker = :tracker")
    suspend fun deleteByTracker(tracker: String)

    @Query("DELETE FROM sync_queue WHERE tracker = :tracker AND animeId = :animeId")
    suspend fun deleteByTrackerAndAnime(tracker: String, animeId: String)

    @Query("DELETE FROM sync_queue WHERE retryCount >= :maxRetries")
    suspend fun purgePoisoned(maxRetries: Int = 5)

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

    @Query("SELECT * FROM download_entry WHERE animeId = :animeId AND episodeNumber = :episodeNumber AND voiceover = :voiceover LIMIT 1")
    suspend fun getEntry(animeId: String, episodeNumber: Int, voiceover: String): DownloadEntryEntity?

    @Query(
        """
        SELECT * FROM download_entry
        WHERE animeId = :animeId AND episodeNumber = :episodeNumber AND status = 'COMPLETED'
        ORDER BY
            CASE WHEN :preferredVoiceover IS NOT NULL AND LOWER(voiceover) = LOWER(:preferredVoiceover) THEN 0 ELSE 1 END,
            updatedAt DESC
        LIMIT 1
        """,
    )
    suspend fun getCompletedForEpisode(
        animeId: String,
        episodeNumber: Int,
        preferredVoiceover: String? = null,
    ): DownloadEntryEntity?

    @Query("SELECT * FROM download_entry WHERE status = :status")
    suspend fun getByStatus(status: DownloadStatus): List<DownloadEntryEntity>

    @Query("DELETE FROM download_entry WHERE animeId = :animeId AND episodeNumber = :episodeNumber AND voiceover = :voiceover")
    suspend fun delete(animeId: String, episodeNumber: Int, voiceover: String)
}
