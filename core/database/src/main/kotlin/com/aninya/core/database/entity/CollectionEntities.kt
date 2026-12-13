package com.aninya.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "user_collection")
data class UserCollectionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val emoji: String = "📁",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "collection_anime_cross_ref",
    primaryKeys = ["collectionId", "animeId"],
    foreignKeys = [
        ForeignKey(
            entity = UserCollectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["collectionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("collectionId"), Index("animeId")],
)
data class CollectionAnimeCrossRef(
    val collectionId: Long,
    val animeId: String,
    val addedAt: Long = System.currentTimeMillis(),
)
