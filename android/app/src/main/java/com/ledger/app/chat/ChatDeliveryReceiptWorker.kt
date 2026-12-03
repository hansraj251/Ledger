package com.ledger.app.chat

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/** Durable, retryable acknowledgement that a chat message reached this device. */
class ChatDeliveryReceiptWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val conversationId = inputData.getString(KEY_CONVERSATION_ID)
            ?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val messageId = inputData.getString(KEY_MESSAGE_ID)
            ?.takeIf { it.isNotBlank() } ?: return Result.failure()

        return try {
            val delivered = ChatRepository(applicationContext)
                .markMessageDelivered(conversationId, messageId)
            when {
                delivered -> Result.success()
                runAttemptCount < MAX_ATTEMPTS -> Result.retry()
                else -> Result.failure()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_CONVERSATION_ID = "chat_delivery_conversation_id"
        const val KEY_MESSAGE_ID = "chat_delivery_message_id"
        private const val MAX_ATTEMPTS = 8
    }
}
