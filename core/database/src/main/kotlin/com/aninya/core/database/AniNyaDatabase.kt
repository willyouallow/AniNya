package com.aninya.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.aninya.core.database.dao.AnimeDao
import com.aninya.core.database.dao.DownloadDao
import com.aninya.core.database.dao.EpisodeProgressDao
import com.aninya.core.database.dao.LibraryDao
import com.aninya.core.database.dao.SourceMappingDao
import com.aninya.core.database.dao.SyncQueueDao
import com.aninya.core.database.entity.AnimeEntity
import com.aninya.core.database.entity.AnimeFtsEntity
import com.aninya.core.database.entity.DownloadEntryEntity
import com.aninya.core.database.entity.EpisodeProgressEntity
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.database.entity.SourceTitleMappingEntity
import com.aninya.core.database.entity.SyncQueueEntity
import com.aninya.core.model.AnimeKind
import com.aninya.core.model.AnimeStatus
import com.aninya.core.model.DownloadStatus
import com.aninya.core.model.WatchStatus
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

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
        EpisodeProgressEntity::class,
        SourceTitleMappingEntity::class,
        SyncQueueEntity::class,
        DownloadEntryEntity::class,
    ],
    version = 1,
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
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AniNyaDatabase =
        Room.databaseBuilder(context, AniNyaDatabase::class.java, "aninya.db")
            .fallbackToDestructiveMigration(dropAllTables = false)
            .build()

    @Provides fun provideAnimeDao(db: AniNyaDatabase): AnimeDao = db.animeDao()
    @Provides fun provideLibraryDao(db: AniNyaDatabase): LibraryDao = db.libraryDao()
    @Provides fun provideEpisodeProgressDao(db: AniNyaDatabase): EpisodeProgressDao = db.episodeProgressDao()
    @Provides fun provideSourceMappingDao(db: AniNyaDatabase): SourceMappingDao = db.sourceMappingDao()
    @Provides fun provideSyncQueueDao(db: AniNyaDatabase): SyncQueueDao = db.syncQueueDao()
    @Provides fun provideDownloadDao(db: AniNyaDatabase): DownloadDao = db.downloadDao()
}
