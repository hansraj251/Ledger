#!/usr/bin/env python3
from pathlib import Path
from datetime import datetime
import re, shutil, sys

ROOT = Path.cwd()
DB = ROOT / "app/src/main/java/com/ledger/app/data/LedgerDatabase.kt"
PROVIDER = ROOT / "app/src/main/java/com/ledger/app/data/LedgerDatabaseProvider.kt"
DATA = ROOT / "app/src/main/java/com/ledger/app/data"

def stop(msg):
    print("ERROR:", msg)
    sys.exit(1)

if not DB.is_file() or not PROVIDER.is_file():
    stop("Run from the Align Ledger Android project root.")
db, provider = DB.read_text(), PROVIDER.read_text()
if not re.search(r'version\s*=\s*42\b', db):
    stop("Expected Room database version 42; no files changed.")
if "MIGRATION_41_42" not in provider or "MIGRATION_42_43" in provider:
    stop("Migration anchors do not match expected version 42 state; no files changed.")

files = [DATA / n for n in ("SalesEntryData.kt", "PurchaseEntryData.kt", "StockItemData.kt", "StockMovementData.kt")]
if any(p.exists() for p in files):
    stop("A target source file already exists; refusing to overwrite.")
if not re.search(r'@Database\s*\((.*?)\)\s*abstract\s+class\s+LedgerDatabase', db, re.S):
    stop("Could not safely parse LedgerDatabase @Database declaration.")
if not re.search(r'entities\s*=\s*\[', db):
    stop("Room entities list not found.")

stamp = datetime.now().strftime("%Y%m%d_%H%M%S")
for p in (DB, PROVIDER):
    shutil.copy2(p, p.with_suffix(p.suffix + ".bak_" + stamp))

sales = r'''package com.ledger.app.data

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
'''
purchase = sales.replace("SalesEntryEntity", "PurchaseEntryEntity").replace("SalesEntryDao", "PurchaseEntryDao").replace("sales_entries", "purchase_entries")

stock_item = r'''package com.ledger.app.data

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
'''

stock_movement = r'''package com.ledger.app.data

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
'''

db2, n = re.subn(
    r'(entities\s*=\s*\[)(.*?)(\])',
    lambda m: m.group(1) + m.group(2).rstrip() +
    (",\n        " if m.group(2).strip() else "\n        ") +
    "SalesEntryEntity::class,\n        PurchaseEntryEntity::class,\n        StockItemEntity::class,\n        StockMovementEntity::class\n    " + m.group(3),
    db, count=1, flags=re.S)
if n != 1:
    stop("Could not update Room entity list.")
db2, n = re.subn(r'(version\s*=\s*)42\b', r'\g<1>43', db2, count=1)
if n != 1:
    stop("Could not update Room version.")
end = db2.rfind("}")
if end < 0:
    stop("LedgerDatabase class closing brace not found.")
dao_methods = (
    "\n    abstract fun salesEntryDao(): SalesEntryDao\n"
    "    abstract fun purchaseEntryDao(): PurchaseEntryDao\n"
    "    abstract fun stockItemDao(): StockItemDao\n"
    "    abstract fun stockMovementDao(): StockMovementDao\n"
)
db2 = db2[:end] + dao_methods + db2[end:]

migration = '''
        val MIGRATION_42_43 = object : Migration(42, 43) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `sales_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `totalAmount` REAL NOT NULL, `gstMode` TEXT NOT NULL, `gstRate` REAL NOT NULL, `gstAmount` REAL NOT NULL, `taxableAmount` REAL NOT NULL, `entryDate` INTEGER NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sales_entries_entryDate` ON `sales_entries` (`entryDate`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `purchase_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `totalAmount` REAL NOT NULL, `gstMode` TEXT NOT NULL, `gstRate` REAL NOT NULL, `gstAmount` REAL NOT NULL, `taxableAmount` REAL NOT NULL, `entryDate` INTEGER NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_purchase_entries_entryDate` ON `purchase_entries` (`entryDate`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `stock_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `unit` TEXT NOT NULL, `minimumStock` REAL NOT NULL, `createdAt` INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_stock_items_name` ON `stock_items` (`name`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `stock_movements` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `itemId` INTEGER NOT NULL, `movementType` TEXT NOT NULL, `quantity` REAL NOT NULL, `movementDate` INTEGER NOT NULL, `note` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`itemId`) REFERENCES `stock_items`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_stock_movements_itemId_movementDate` ON `stock_movements` (`itemId`, `movementDate`)")
            }
        }

'''
provider2, n = re.subn(r'(\s*val\s+MIGRATION_41_42\b)', migration + r'\1', provider, count=1)
if n != 1:
    stop("Could not insert migration definition.")
provider2, n = re.subn(r'(\.addMigrations\([\s\S]*?MIGRATION_41_42)(\s*\))',
                       r'\1,\n                MIGRATION_42_43\2', provider2, count=1)
if n != 1:
    stop("Could not register migration.")
# Restrict the edit to the generic activity logging list identified by its
# declaration, rather than searching the whole provider file.
decl = "val trackedTables = listOf("
decl_pos = provider2.find(decl)
if decl_pos < 0:
    stop("Could not find exact declaration: val trackedTables = listOf(")
list_start = decl_pos + len(decl)
list_end = provider2.find("\n        )", list_start)
if list_end < 0:
    stop("Could not find closing line of the runtime trackedTables list.")
tracked_block = provider2[list_start:list_end]
anchor = '"emi_charge_settlements"'
if tracked_block.count(anchor) != 1:
    stop("Expected one emi_charge_settlements entry in runtime trackedTables list; found " + str(tracked_block.count(anchor)))
tracked_block = tracked_block.replace(anchor, anchor +
    ',\n            "sales_entries",\n            "purchase_entries",\n            "stock_items",\n            "stock_movements"', 1)
provider2 = provider2[:list_start] + tracked_block + provider2[list_end:]

for p, content in zip(files, (sales, purchase, stock_item, stock_movement)):
    p.write_text(content)
DB.write_text(db2)
PROVIDER.write_text(provider2)
print("Phase 1 database patch applied.")
print("Created four entity/DAO files; updated database and provider.")
print("Backups:", DB.name + ".bak_" + stamp, "and", PROVIDER.name + ".bak_" + stamp)
print("Next run: ./gradlew assembleDebug")
