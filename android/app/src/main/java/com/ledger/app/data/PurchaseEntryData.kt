package com.ledger.app.data

import androidx.room.*

@Entity(tableName = "purchase_entries", indices = [Index(value = ["entryDate"])])
data class PurchaseEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val totalAmount: Double,
    val gstMode: String,
    val gstRate: Double,
    val gstAmount: Double,
    val taxableAmount: Double,
    val entryDate: Long,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface PurchaseEntryDao {
    @Insert suspend fun insert(entry: PurchaseEntryEntity): Long
    @Update suspend fun update(entry: PurchaseEntryEntity)
    @Delete suspend fun delete(entry: PurchaseEntryEntity)
    @Query("SELECT * FROM purchase_entries ORDER BY entryDate DESC, id DESC")
    suspend fun getAll(): List<PurchaseEntryEntity>
    @Query("SELECT * FROM purchase_entries WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): PurchaseEntryEntity?
    @Query("SELECT * FROM purchase_entries WHERE entryDate BETWEEN :start AND :end ORDER BY entryDate DESC, id DESC")
    suspend fun getBetweenDates(start: Long, end: Long): List<PurchaseEntryEntity>
    @Query("SELECT COALESCE(SUM(totalAmount), 0) FROM purchase_entries WHERE entryDate BETWEEN :start AND :end")
    suspend fun getTotalBetweenDates(start: Long, end: Long): Double
    @Query("SELECT COALESCE(SUM(gstAmount), 0) FROM purchase_entries WHERE entryDate BETWEEN :start AND :end")
    suspend fun getGstBetweenDates(start: Long, end: Long): Double
}
