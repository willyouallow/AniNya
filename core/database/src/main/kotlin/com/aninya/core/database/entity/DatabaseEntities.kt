package com.aninya.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.WatchStatus

@Entity(
    tableName = "anime_cache",
    indices = [
        Index(value = ["shikimoriId"]),
        Index(value = ["malId"]),
        Index(value = ["anilistId"]),
        Index(value = ["anilibertyId"]),
    ],
)
data class AnimeEntity(
    @PrimaryKey val id: String,
    val shikimoriId: Long?,
    val malId: Long?,
    val anilistId: Long?,
    val anilibertyId: Long?,
    val titleRu: String,
    val titleEn: String?,
    val titleRomaji: String?,
    val synonymsJson: String,
    val description: String?,
    val posterUrl: String?,
    val bannerUrl: String?,
    val episodesTotal: Int?,
    val episodesAired: Int?,
    val status: AnimeStatus,
    val kind: AnimeKind,
    val year: Int?,
    val score: Float?,
    val genresJson: String,
    val seedColorArgb: Int?,
    val updatedAt: Long,
)

@Fts4(
    contentEntity = AnimeEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
)
@Entity(tableName = "anime_fts")
data class AnimeFtsEntity(
    @ColumnInfo(name = "titleRu") val titleRu: String,
    @ColumnInfo(name = "titleEn") val titleEn: String?,
    @ColumnInfo(name = "titleRomaji") val titleRomaji: String?,
    @ColumnInfo(name = "synonymsJson") val synonymsJson: String,
)

// Survives a local deletion so stale snapshots cannot recreate an entry after queue acknowledgement.
@Entity(tableName = "library_revision")
data class LibraryRevisionEntity(
    @PrimaryKey val animeId: String,
    val changedAt: Long,
)

@Entity(
    tableName = "library_entry",
    indices = [Index(value = ["status"]), Index(value = ["updatedAt"])],
)
data class LibraryEntryEntity(
    @PrimaryKey val animeId: String,
    val status: WatchStatus,
    val score: Int = 0,
    val watchedEpisodesCount: Int = 0,
    val preferredProviderId: String? = null,
    val preferredVoiceover: String? = null,
    val notifyNewEpisodes: Boolean = true,
    val lastNotifiedEpisode: Int = 0,
    val rewatchCount: Int = 0,
    val userNote: String? = null,
    val updatedAt: Long,
)

@Entity(
    tableName = "episode_progress",
    primaryKeys = ["animeId", "episodeNumber"],
    indices = [
        Index(value = ["watchedAt"]),
        Index(value = ["animeId", "watchedAt"]),
    ],
)
data class EpisodeProgressEntity(
    val animeId: String,
    val episodeNumber: Int,
    val positionMs: Long,
    val durationMs: Long,
    val isWatched: Boolean,
    val lastProviderId: String?,
    val lastVoiceover: String?,
    val watchedAt: Long,
    @ColumnInfo(defaultValue = "1") val showInHistory: Boolean = true,
    val nextEpisodeNumber: Int? = null,
    @ColumnInfo(defaultValue = "0") val rewatching: Boolean = false,
    @ColumnInfo(defaultValue = "0") val repeatCount: Int = 0,
)

@Entity(
    tableName = "source_title_mapping",
    primaryKeys = ["animeId", "providerId"],
)
data class SourceTitleMappingEntity(
    val animeId: String,
    val providerId: String,
    val remoteUrl: String,
    val remoteTitle: String,
    val isManualOverride: Boolean = false,
    val matchedAt: Long,
)

@Entity(
    tableName = "sync_queue",
    indices = [
        Index(value = ["tracker", "createdAt"]),
        Index(value = ["tracker", "accountId", "animeId"], unique = true),
    ],
)
data class SyncQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val tracker: String,
    @ColumnInfo(defaultValue = "0") val accountId: Long,
    val animeId: String,
    val action: String,
    val payloadJson: String,
    val retryCount: Int = 0,
    val createdAt: Long,
)

@Entity(
    tableName = "download_entry",
    primaryKeys = ["animeId", "episodeNumber", "providerId", "voiceover", "quality"],
    indices = [Index(value = ["status"])],
)
data class DownloadEntryEntity(
    val animeId: String,
    val episodeNumber: Int,
    val providerId: String,
    val voiceover: String,
    val quality: String,
    val localFilePath: String?,
    val status: DownloadStatus,
    val progress: Float,
    val totalBytes: Long,
    val workId: String? = null,
    val updatedAt: Long,
)
