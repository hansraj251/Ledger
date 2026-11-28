package com.ledger.app.data

import androidx.room.*

@Entity(
    tableName = "stock_movements",
    foreignKeys = [ForeignKey(entity = StockItemEntity::class, parentColumns = ["id"], childColumns = ["itemId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index(value = ["itemId", "movementDate"])]
)
data class StockMovementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemId: Long,
    val movementType: String,
    val quantity: Double,
    val movementDate: Long,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface StockMovementDao {
    @Insert suspend fun insert(movement: StockMovementEntity): Long
    @Update suspend fun update(movement: StockMovementEntity)
    @Delete suspend fun delete(movement: StockMovementEntity)
    @Query("SELECT * FROM stock_movements WHERE itemId = :itemId ORDER BY movementDate DESC, id DESC")
    suspend fun getByItemId(itemId: Long): List<StockMovementEntity>
    @Query("SELECT * FROM stock_movements WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): StockMovementEntity?
    @Query("SELECT COALESCE(SUM(CASE WHEN movementType = 'IN' THEN quantity ELSE -quantity END), 0) FROM stock_movements WHERE itemId = :itemId")
    suspend fun getCurrentQuantity(itemId: Long): Double
}
