package com.aninya.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.CollectionDao
import com.aninya.core.database.dao.DownloadDao
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.dao.SourceMappingDao
import com.aninya.core.database.dao.SyncQueueDao
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.database.entity.AnimeFtsEntity
import com.aninya.core.database.entity.CollectionAnimeCrossRef
import com.aninya.core.database.entity.DownloadEntryEntity
import com.aninya.core.database.entity.EpisodeProgressEntity
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.database.entity.LibraryRevisionEntity
import com.aninya.core.database.entity.SourceTitleMappingEntity
import com.aninya.core.database.entity.SyncQueueEntity
import com.aninya.core.database.entity.UserCollectionEntity
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.WatchStatus
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent

class AniNyaTypeConverters {
    @TypeConverter fun fromAnimeStatus(v: AnimeStatus): String = v.name
    @TypeConverter fun toAnimeStatus(v: String): AnimeStatus = runCatching { AnimeStatus.valueOf(v) }.getOrDefault(AnimeStatus.UNKNOWN)

    @TypeConverter fun fromAnimeKind(v: AnimeKind): String = v.name
    @TypeConverter fun toAnimeKind(v: String): AnimeKind = runCatching { AnimeKind.valueOf(v) }.getOrDefault(AnimeKind.UNKNOWN)

    @TypeConverter fun fromWatchStatus(v: WatchStatus): String = v.name
    @TypeConverter fun toWatchStatus(v: String): WatchStatus = runCatching { WatchStatus.valueOf(v) }.getOrDefault(WatchStatus.PLANNED)

    @TypeConverter fun fromDownloadStatus(v: DownloadStatus): String = v.name
    @TypeConverter fun toDownloadStatus(v: String): DownloadStatus = runCatching { DownloadStatus.valueOf(v) }.getOrDefault(DownloadStatus.QUEUED)
}

@Database(
    entities = [
        AnimeEntity::class,
        AnimeFtsEntity::class,
        LibraryEntryEntity::class,
        LibraryRevisionEntity::class,
        EpisodeProgressEntity::class,
        SourceTitleMappingEntity::class,
        SyncQueueEntity::class,
        DownloadEntryEntity::class,
        UserCollectionEntity::class,
        CollectionAnimeCrossRef::class,
    ],
    version = 8,
    exportSchema = true,
)
@TypeConverters(AniNyaTypeConverters::class)
abstract class AniNyaDatabase : RoomDatabase() {
    abstract fun animeDao(): AnimeDao
    abstract fun libraryDao(): LibraryDao
    abstract fun episodeProgressDao(): EpisodeProgressDao
    abstract fun sourceMappingDao(): SourceMappingDao
    abstract fun syncQueueDao(): SyncQueueDao
    abstract fun downloadDao(): DownloadDao
    abstract fun collectionDao(): CollectionDao

    companion object {
        private fun hasColumn(db: SupportSQLiteDatabase, table: String, column: String): Boolean =
            db.query("PRAGMA table_info(`$table`)").use { cursor ->
                val nameIndex = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIndex) == column) return@use true
                }
                false
            }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Preview 4–7 does not have the title-level fields added by stable.
                if (!hasColumn(db, "library_entry", "rewatchCount")) {
                    MIGRATION_3_4.migrate(db)
                }
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS library_revision (animeId TEXT NOT NULL, changedAt INTEGER NOT NULL, PRIMARY KEY(animeId))")
                db.execSQL("INSERT INTO library_revision SELECT animeId, MAX(createdAt) FROM sync_queue GROUP BY animeId")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE episode_progress ADD COLUMN nextEpisodeNumber INTEGER")
                db.execSQL("ALTER TABLE episode_progress ADD COLUMN rewatching INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE episode_progress ADD COLUMN repeatCount INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // The two branches shipped different version-4 schemas. Only stable
                // needs the offline columns and the new composite download key.
                if (!hasColumn(db, "episode_progress", "showInHistory")) {
                    db.execSQL("ALTER TABLE episode_progress ADD COLUMN showInHistory INTEGER NOT NULL DEFAULT 1")
                    db.execSQL(
                        """
                        CREATE TABLE download_entry_new (
                            animeId TEXT NOT NULL, episodeNumber INTEGER NOT NULL, providerId TEXT NOT NULL,
                            voiceover TEXT NOT NULL, quality TEXT NOT NULL, localFilePath TEXT,
                            status TEXT NOT NULL, progress REAL NOT NULL, totalBytes INTEGER NOT NULL,
                            workId TEXT, updatedAt INTEGER NOT NULL,
                            PRIMARY KEY(animeId, episodeNumber, providerId, voiceover, quality)
                        )
                        """.trimIndent(),
                    )
                    db.execSQL(
                        """
                        INSERT INTO download_entry_new
                        SELECT animeId, episodeNumber, providerId, voiceover, quality, localFilePath,
                               status, progress, totalBytes, NULL, updatedAt FROM download_entry
                        """.trimIndent(),
                    )
                    db.execSQL("DROP TABLE download_entry")
                    db.execSQL("ALTER TABLE download_entry_new RENAME TO download_entry")
                    db.execSQL("CREATE INDEX index_download_entry_status ON download_entry(status)")
                }
                // Older jobs have no reliable owner. Keep them for explicit user confirmation.
                db.execSQL("ALTER TABLE sync_queue ADD COLUMN accountId INTEGER NOT NULL DEFAULT 0")
                db.execSQL("DELETE FROM sync_queue WHERE id NOT IN (SELECT MAX(id) FROM sync_queue GROUP BY tracker, animeId)")
                db.execSQL("CREATE UNIQUE INDEX index_sync_queue_tracker_accountId_animeId ON sync_queue(tracker, accountId, animeId)")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `user_collection` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `emoji` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `collection_anime_cross_ref` (
                        `collectionId` INTEGER NOT NULL,
                        `animeId` TEXT NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`collectionId`, `animeId`),
                        FOREIGN KEY(`collectionId`) REFERENCES `user_collection`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_collection_anime_cross_ref_collectionId` ON `collection_anime_cross_ref` (`collectionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_collection_anime_cross_ref_animeId` ON `collection_anime_cross_ref` (`animeId`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Пересоздаём FTS4-таблицу с unicode61 для регистронезависимого поиска на русском языке.
                db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_anime_fts_BEFORE_UPDATE")
                db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_anime_fts_BEFORE_DELETE")
                db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_anime_fts_AFTER_UPDATE")
                db.execSQL("DROP TRIGGER IF EXISTS room_fts_content_sync_anime_fts_AFTER_INSERT")
                db.execSQL("DROP TABLE IF EXISTS `anime_fts`")
                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `anime_fts` USING FTS4(" +
                        "`titleRu` TEXT NOT NULL, `titleEn` TEXT, `titleRomaji` TEXT, `synonymsJson` TEXT NOT NULL, " +
                        "tokenize=unicode61, content=`anime_cache`)",
                )
                db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_anime_fts_BEFORE_UPDATE BEFORE UPDATE ON `anime_cache` BEGIN DELETE FROM `anime_fts` WHERE `docid`=OLD.`rowid`; END")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_anime_fts_BEFORE_DELETE BEFORE DELETE ON `anime_cache` BEGIN DELETE FROM `anime_fts` WHERE `docid`=OLD.`rowid`; END")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_anime_fts_AFTER_UPDATE AFTER UPDATE ON `anime_cache` BEGIN INSERT INTO `anime_fts`(`docid`, `titleRu`, `titleEn`, `titleRomaji`, `synonymsJson`) VALUES (NEW.`rowid`, NEW.`titleRu`, NEW.`titleEn`, NEW.`titleRomaji`, NEW.`synonymsJson`); END")
                db.execSQL("CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_anime_fts_AFTER_INSERT AFTER INSERT ON `anime_cache` BEGIN INSERT INTO `anime_fts`(`docid`, `titleRu`, `titleEn`, `titleRomaji`, `synonymsJson`) VALUES (NEW.`rowid`, NEW.`titleRu`, NEW.`titleEn`, NEW.`titleRomaji`, NEW.`synonymsJson`); END")
                db.execSQL("INSERT INTO `anime_fts`(`anime_fts`) VALUES('rebuild')")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episode_progress_animeId_watchedAt` ON `episode_progress` (`animeId`, `watchedAt`)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `library_entry` ADD COLUMN `rewatchCount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `library_entry` ADD COLUMN `userNote` TEXT")
            }
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    fun provideDatabase(
        @ApplicationContext context: Context,
        profile: com.aninya.core.common.LocalProfile,
    ): AniNyaDatabase = profile.shared(AniNyaDatabase::class.java) {
        openDatabase(context, profile.scopedName("aninya.db"))
    }

    internal fun openDatabase(context: Context, name: String): AniNyaDatabase =
        Room.databaseBuilder(context, AniNyaDatabase::class.java, name)
            .addMigrations(
                AniNyaDatabase.MIGRATION_1_2,
                AniNyaDatabase.MIGRATION_2_3,
                AniNyaDatabase.MIGRATION_3_4,
                AniNyaDatabase.MIGRATION_4_5,
                AniNyaDatabase.MIGRATION_5_6,
                AniNyaDatabase.MIGRATION_6_7,
                AniNyaDatabase.MIGRATION_7_8,
            )
            .build()

    @Provides fun provideAnimeDao(db: AniNyaDatabase): AnimeDao = db.animeDao()
    @Provides fun provideLibraryDao(db: AniNyaDatabase): LibraryDao = db.libraryDao()
    @Provides fun provideEpisodeProgressDao(db: AniNyaDatabase): EpisodeProgressDao = db.episodeProgressDao()
    @Provides fun provideSourceMappingDao(db: AniNyaDatabase): SourceMappingDao = db.sourceMappingDao()
    @Provides fun provideSyncQueueDao(db: AniNyaDatabase): SyncQueueDao = db.syncQueueDao()
    @Provides fun provideDownloadDao(db: AniNyaDatabase): DownloadDao = db.downloadDao()
    @Provides fun provideCollectionDao(db: AniNyaDatabase): CollectionDao = db.collectionDao()
}
