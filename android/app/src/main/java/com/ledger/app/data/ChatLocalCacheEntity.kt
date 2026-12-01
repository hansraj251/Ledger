package com.ledger.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Entity(tableName = "chat_local_cache")
data class ChatLocalCacheEntity(
    @androidx.room.PrimaryKey val cacheKey: String,
    val payload: String,
    val updatedAt: Long
)

@Dao
interface ChatLocalCacheDao {
    @Query("SELECT payload FROM chat_local_cache WHERE cacheKey = :key LIMIT 1")
    suspend fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(item: ChatLocalCacheEntity)

    @Query("DELETE FROM chat_local_cache WHERE cacheKey = :key")
    suspend fun delete(key: String)
}
