package com.aninya.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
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

    @Query("SELECT collectionId FROM collection_anime_cross_ref WHERE animeId = :animeId")
    fun observeCollectionIdsForAnime(animeId: String): Flow<List<Long>>

    @Query("SELECT animeId FROM collection_anime_cross_ref WHERE collectionId = :collectionId ORDER BY addedAt DESC")
    fun observeAnimeIdsInCollection(collectionId: Long): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCollection(entity: UserCollectionEntity): Long

    @Query("DELETE FROM user_collection WHERE id = :collectionId")
    suspend fun deleteCollection(collectionId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addAnimeToCollection(ref: CollectionAnimeCrossRef)

    @Query("DELETE FROM collection_anime_cross_ref WHERE collectionId = :collectionId AND animeId = :animeId")
    suspend fun removeAnimeFromCollection(collectionId: Long, animeId: String)
}
