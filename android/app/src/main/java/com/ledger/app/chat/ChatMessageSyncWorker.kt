package com.ledger.app.chat

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Durable network-constrained retry worker for locally queued text messages. */
class ChatMessageSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val owner = inputData.getString(KEY_OWNER_ID) ?: return Result.failure()
        return try {
            val repository = ChatRepository(applicationContext)
            if (repository.flushPendingMessages(owner)) Result.success() else Result.retry()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val KEY_OWNER_ID = "chat_sync_owner_id"
    }
}
