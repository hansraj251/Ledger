package com.ledger.app.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ledger.app.cloudgroup.CloudSupabaseClient
import io.github.jan.supabase.storage.storage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Stores a validated snapshot of the existing local Room/SQLite database in private Supabase Storage. */
class SupabaseLedgerBackup(context: Context) {
    companion object {
        const val BUCKET = "ledger-backups"
        private const val FILE_NAME = "Ledger Backup.db"
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var uploading = false

    private fun objectPath(userId: String) = "$userId/$FILE_NAME"

    fun upload(
        database: SupportSQLiteDatabase,
        userId: String,
        overwrite: Boolean,
        callback: (Result<Unit>) -> Unit
    ) {
        synchronized(lock) {
            if (uploading) {
                mainHandler.post { callback(Result.failure(IllegalStateException("A Ledger Online backup is already running."))) }
                return
            }
            uploading = true
        }
        Thread {
            var snapshot: File? = null
            try {
                require(userId.matches(Regex("[0-9a-fA-F-]{36}"))) { "Ledger Online account ID is invalid." }
                snapshot = createSnapshot(database)
                runBlocking {
                    withContext(Dispatchers.IO) {
                        CloudSupabaseClient.client.storage
                            .from(BUCKET)
                            .upload(objectPath(userId), snapshot!!.readBytes()) {
                                upsert = overwrite
                            }
                    }
                }
                mainHandler.post { callback(Result.success(Unit)) }
            } catch (error: Exception) {
                mainHandler.post { callback(Result.failure(error)) }
            } finally {
                snapshot?.delete()
                synchronized(lock) { uploading = false }
            }
        }.start()
    }

    fun download(userId: String, callback: (Result<File>) -> Unit) {
        Thread {
            val destination = File(appContext.cacheDir, "ledger_online_restore.db")
            try {
                require(userId.matches(Regex("[0-9a-fA-F-]{36}"))) { "Ledger Online account ID is invalid." }
                destination.delete()
                runBlocking {
                    withContext(Dispatchers.IO) {
                        val bytes = CloudSupabaseClient.client.storage
                            .from(BUCKET)
                            .downloadAuthenticated(objectPath(userId))
                        destination.writeBytes(bytes)
                    }
                }
                validateDatabase(destination)
                mainHandler.post { callback(Result.success(destination)) }
            } catch (error: Exception) {
                destination.delete()
                mainHandler.post { callback(Result.failure(error)) }
            }
        }.start()
    }

    private fun createSnapshot(database: SupportSQLiteDatabase): File {
        val file = File(appContext.cacheDir, "ledger_online_snapshot.db")
        file.delete()
        val escaped = file.absolutePath.replace("'", "''")
        database.execSQL("VACUUM INTO '$escaped'")
        if (!file.exists() || file.length() <= 0L) {
            file.delete()
            throw IllegalStateException("Local Ledger database snapshot could not be created.")
        }
        return file
    }

    private fun validateDatabase(file: File) {
        require(file.exists() && file.length() > 0L) { "Ledger Online backup is empty or missing." }
        val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            db.rawQuery("PRAGMA quick_check", null).use { cursor ->
                if (!cursor.moveToFirst() || cursor.getString(0) != "ok") {
                    throw IllegalStateException("Ledger Online backup failed SQLite integrity validation.")
                }
            }
        } finally {
            db.close()
        }
    }
}
