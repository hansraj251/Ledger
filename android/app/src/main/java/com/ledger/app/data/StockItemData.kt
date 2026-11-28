package com.ledger.app.data

import androidx.room.*

@Entity(tableName = "stock_items", indices = [Index(value = ["name"], unique = true)])
data class StockItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val unit: String,
    val minimumStock: Double = 0.0,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface StockItemDao {
    @Insert suspend fun insert(item: StockItemEntity): Long
    @Update suspend fun update(item: StockItemEntity)
    @Delete suspend fun delete(item: StockItemEntity)
    @Query("SELECT * FROM stock_items ORDER BY name COLLATE NOCASE")
    suspend fun getAll(): List<StockItemEntity>
    @Query("SELECT * FROM stock_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): StockItemEntity?
    @Query("SELECT COUNT(*) FROM stock_movements WHERE itemId = :itemId")
    suspend fun movementCount(itemId: Long): Int
    @Query("SELECT COALESCE(SUM(CASE WHEN movementType = 'IN' THEN quantity ELSE -quantity END), 0) FROM stock_movements WHERE itemId = :itemId")
    suspend fun getCurrentQuantity(itemId: Long): Double
}
