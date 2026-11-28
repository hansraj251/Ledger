package com.ledger.app.data

import androidx.room.*

@Entity(tableName = "sales_entries", indices = [Index(value = ["entryDate"])])
data class SalesEntryEntity(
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
interface SalesEntryDao {
    @Insert suspend fun insert(entry: SalesEntryEntity): Long
    @Update suspend fun update(entry: SalesEntryEntity)
    @Delete suspend fun delete(entry: SalesEntryEntity)
    @Query("SELECT * FROM sales_entries ORDER BY entryDate DESC, id DESC")
    suspend fun getAll(): List<SalesEntryEntity>
    @Query("SELECT * FROM sales_entries WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SalesEntryEntity?
    @Query("SELECT * FROM sales_entries WHERE entryDate BETWEEN :start AND :end ORDER BY entryDate DESC, id DESC")
    suspend fun getBetweenDates(start: Long, end: Long): List<SalesEntryEntity>
    @Query("SELECT COALESCE(SUM(totalAmount), 0) FROM sales_entries WHERE entryDate BETWEEN :start AND :end")
    suspend fun getTotalBetweenDates(start: Long, end: Long): Double
    @Query("SELECT COALESCE(SUM(gstAmount), 0) FROM sales_entries WHERE entryDate BETWEEN :start AND :end")
    suspend fun getGstBetweenDates(start: Long, end: Long): Double
}
