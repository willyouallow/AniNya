package com.aninya.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.aninya.core.database.entity.CollectionAnimeCrossRef
import com.aninya.core.database.entity.UserCollectionEntity
import kotlinx.coroutines.flow.Flow

data class CollectionWithCountRow(
    val id: Long,
    val name: String,
    val emoji: String,
    val createdAt: Long,
    val itemCount: Int,
)

@Dao
interface CollectionDao {

    @Query(
        """
        SELECT c.id, c.name, c.emoji, c.createdAt, COUNT(r.animeId) AS itemCount
        FROM user_collection c
        LEFT JOIN collection_anime_cross_ref r ON c.id = r.collectionId
        GROUP BY c.id
        ORDER BY c.createdAt ASC
        """,
    )
    fun observeAllWithCounts(): Flow<List<CollectionWithCountRow>>

    @Query("SELECT * FROM user_collection ORDER BY createdAt ASC")
    suspend fun getAllCollections(): List<UserCollectionEntity>

    @Query("SELECT * FROM collection_anime_cross_ref")
    suspend fun getAllCrossRefs(): List<CollectionAnimeCrossRef>

    @Query("SELECT collectionId FROM collection_anime_cross_ref WHERE animeId = :animeId")
    fun observeCollectionIdsForAnime(animeId: String): Flow<List<Long>>

    @Query("SELECT animeId FROM collection_anime_cross_ref WHERE collectionId = :collectionId ORDER BY addedAt DESC")
    fun observeAnimeIdsInCollection(collectionId: Long): Flow<List<String>>

    // Используем @Upsert (вместо REPLACE), чтобы обновление коллекции НЕ запускало ON DELETE CASCADE.
    @Upsert
    suspend fun insertCollection(entity: UserCollectionEntity): Long

    @Upsert
    suspend fun upsertCollections(entities: List<UserCollectionEntity>)

    @Update
    suspend fun updateCollection(entity: UserCollectionEntity)

    @Query("DELETE FROM user_collection WHERE id = :collectionId")
    suspend fun deleteCollection(collectionId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addAnimeToCollection(ref: CollectionAnimeCrossRef)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addAnimeRefsToCollections(refs: List<CollectionAnimeCrossRef>)

    @Query("DELETE FROM collection_anime_cross_ref WHERE collectionId = :collectionId AND animeId = :animeId")
    suspend fun removeAnimeFromCollection(collectionId: Long, animeId: String)
}
