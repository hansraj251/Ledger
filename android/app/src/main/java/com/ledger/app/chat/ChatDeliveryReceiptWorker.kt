package com.ledger.app.chat

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/**
 * Durable, retryable acknowledgement that a chat message reached this device.
 */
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
            Log.i(TAG, "Starting delivery acknowledgement. messageId=$messageId, attempt=$runAttemptCount")

            // Background WorkManager execution may happen before MainActivity
            // initializes the Ledger Online session.
            com.ledger.app.cloudgroup.CloudOnlineSession.initialize(
                applicationContext
            )

            Log.i(TAG, "Ledger Online session initialization completed.")

            val delivered = ChatRepository(applicationContext)
                .markMessageDelivered(conversationId, messageId)

            when {
                delivered -> {
                    Log.i(TAG, "Delivery acknowledgement successful. messageId=$messageId")
                    Result.success()
                }

                runAttemptCount < MAX_ATTEMPTS -> {
                    Log.w(TAG, "Delivery RPC returned false. Retrying. messageId=$messageId")
                    Result.retry()
                }

                else -> {
                    Log.e(TAG, "Delivery acknowledgement failed after retries. messageId=$messageId")
                    Result.failure()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e(
                TAG,
                "Delivery acknowledgement error. messageId=$messageId, attempt=$runAttemptCount",
                error
            )

            if (runAttemptCount < MAX_ATTEMPTS) {
                Result.retry()
            } else {
                Log.e(TAG, "Delivery acknowledgement exhausted retries. messageId=$messageId")
                Result.failure()
            }
        }
    }

    companion object {
        private const val TAG = "ChatDeliveryReceipt"
        const val KEY_CONVERSATION_ID = "chat_delivery_conversation_id"
        const val KEY_MESSAGE_ID = "chat_delivery_message_id"
        private const val MAX_ATTEMPTS = 8
    }
}
