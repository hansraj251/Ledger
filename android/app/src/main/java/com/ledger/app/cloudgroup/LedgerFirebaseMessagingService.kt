package com.ledger.app.cloudgroup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.util.Log
import com.ledger.app.MainActivity
import com.ledger.app.chat.ChatDeliveryReceiptWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class LedgerFirebaseMessagingService : FirebaseMessagingService() {

    companion object {
        private const val TAG = "LedgerFCM"
        // Keep the existing channel ID so users retain their current notification settings.
        private const val CHANNEL_ID = "group_notifications"
    }

    private val serviceScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        serviceScope.launch {
            FcmTokenRepository.registerToken(token)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        val data = message.data
        val notificationType = data["type"]
        val attendanceDecision = data["decision"]

        val defaultTitle = when (notificationType) {
            "chat_message" -> "New message"
            "attendance_approval" -> "Attendance approval required"
            "staff_invitation" -> "Attendance invitation"
            "supplier_invite_received" -> "Supplier connection request"
            "supplier_invite_accepted" -> "Supplier request accepted"
            "supplier_invite_rejected" -> "Supplier request rejected"
            "supplier_invite_cancelled" -> "Supplier request cancelled"
            "supplier_order_received" -> "New purchase order"
            "supplier_order_accepted" -> "Purchase order accepted"
            "supplier_order_rejected" -> "Purchase order rejected"
            "supplier_order_partial" -> "Partial acceptance needs approval"
            "supplier_order_revision_approved" -> "Revised order approved"
            "supplier_order_revision_rejected" -> "Revised order rejected"
            "supplier_order_delivered" -> "Order marked delivered"
            "supplier_order_cancelled" -> "Purchase order cancelled"
            "online_party_invitation_received" -> "Online Party invitation"
            "online_party_invitation_accepted" -> "Online Party connected"
            "online_party_invitation_rejected" -> "Online Party invitation declined"
            "online_party_invitation_cancelled" -> "Online Party invitation cancelled"
            "online_party_approval_required" -> "Online Party approval required"
            "online_party_request_approved" -> "Online Party request approved"
            "online_party_request_rejected" -> "Online Party request rejected"
            else -> "Added to a Group"
        }

        val defaultBody = when (notificationType) {
            "chat_message" -> data["body"] ?: "You have a new message."
            "attendance_approval" -> "A staff member has submitted attendance for approval."
            "staff_invitation" -> "You have received a staff attendance invitation."
            "supplier_invite_received" -> "You have received a supplier connection request."
            "supplier_invite_accepted" -> "Your supplier connection request was accepted."
            "supplier_invite_rejected" -> "Your supplier connection request was rejected."
            "supplier_invite_cancelled" -> "A supplier connection request was cancelled."
            "supplier_order_received" -> "A new purchase order has been sent to you."
            "supplier_order_accepted" -> "Your purchase order was accepted."
            "supplier_order_rejected" -> "Your purchase order was rejected."
            "supplier_order_partial" -> "The supplier proposed reduced quantities. Your approval is required."
            "supplier_order_revision_approved" -> "The buyer approved your revised quantities."
            "supplier_order_revision_rejected" -> "The buyer rejected your revised quantities."
            "supplier_order_delivered" -> "The supplier marked the purchase order as delivered."
            "supplier_order_cancelled" -> "The supplier cancelled the purchase order."
            "online_party_invitation_received" -> "You have received an Online Party invitation."
            "online_party_invitation_accepted" -> "Your Online Party invitation was accepted."
            "online_party_invitation_rejected" -> "Your Online Party invitation was declined."
            "online_party_invitation_cancelled" -> "An Online Party invitation was cancelled."
            "online_party_approval_required" -> "A transaction, interest or settlement request needs your approval."
            "online_party_request_approved" -> "Your Online Party request was approved."
            "online_party_request_rejected" -> "Your Online Party request was rejected."
            else -> "You have a new group update."
        }

        val title = data["title"] ?: defaultTitle
        val body = data["body"] ?: defaultBody

        val groupId = data["group_id"]
        val requestId = data["request_id"]
        val revision = data["revision"]
        val staffId = data["staff_id"]
        val workplaceId = data["workplace_id"]
        val connectionId = data["connection_id"]
        val orderId = data["order_id"]
        val propertyId = data["property_id"]
        val serviceId = data["service_id"]
        val onlinePartyRequestId = data["online_party_request_id"]
        val conversationId = data["conversation_id"]
        val messageId = data["message_id"]

        if (notificationType == "chat_message" && !conversationId.isNullOrBlank() &&
            ChatNotificationState.shouldSuppress(this, conversationId)
        ) {
            Log.d(TAG, "Suppressing Chat notification for active conversation=$conversationId")
            if (!messageId.isNullOrBlank()) {
                enqueueChatDeliveryAcknowledgement(conversationId, messageId)
            }
            return
        }

        Log.d(
            TAG,
            "Notification received. type=$notificationType, groupId=$groupId, " +
                "requestId=$requestId, staffId=$staffId, connectionId=$connectionId, " +
                "orderId=$orderId, onlinePartyRequestId=$onlinePartyRequestId"
        )

        showNotification(
            title = title,
            body = body,
            groupId = groupId,
            requestId = requestId,
            revision = revision,
            notificationType = notificationType,
            staffId = staffId,
            workplaceId = workplaceId,
            connectionId = connectionId,
            orderId = orderId,
            propertyId = propertyId,
            serviceId = serviceId,
            onlinePartyRequestId = onlinePartyRequestId,
            conversationId = conversationId,
            messageId = messageId,
            attendanceDecision = attendanceDecision
        )

        // Display first; the network acknowledgement must not delay the notification.
        if (notificationType == "chat_message" &&
            !conversationId.isNullOrBlank() && !messageId.isNullOrBlank()
        ) {
            enqueueChatDeliveryAcknowledgement(conversationId, messageId)
        }
    }

    /**
     * Use durable WorkManager work because FirebaseMessagingService may be
     * destroyed immediately after onMessageReceived().
     */
    private fun enqueueChatDeliveryAcknowledgement(conversationId: String, messageId: String) {
        try {
            val request = OneTimeWorkRequestBuilder<ChatDeliveryReceiptWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setInputData(
                    workDataOf(
                        ChatDeliveryReceiptWorker.KEY_CONVERSATION_ID to conversationId,
                        ChatDeliveryReceiptWorker.KEY_MESSAGE_ID to messageId
                    )
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                "chat-delivery-$messageId",
                ExistingWorkPolicy.KEEP,
                request
            )
            Log.d(TAG, "Queued durable delivery acknowledgement for message=$messageId")
        } catch (error: Exception) {
            Log.e(TAG, "Could not enqueue chat delivery acknowledgement", error)
        }
    }

    private fun showNotification(
        title: String,
        body: String,
        groupId: String?,
        requestId: String?,
        revision: String?,
        notificationType: String?,
        staffId: String?,
        workplaceId: String?,
        connectionId: String?,
        orderId: String?,
        propertyId: String?,
        serviceId: String?,
        onlinePartyRequestId: String?,
        conversationId: String?,
        messageId: String?,
        attendanceDecision: String?
    ) {
        val manager =
            getSystemService(NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Ledger Notifications",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Chat, Group, expense, attendance, supplier, purchase order and Online Party notifications"
            }
            manager.createNotificationChannel(channel)
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP

            if (!groupId.isNullOrBlank()) putExtra("group_id", groupId)
            if (!requestId.isNullOrBlank()) putExtra("request_id", requestId)
            if (!revision.isNullOrBlank()) putExtra("revision", revision)
            if (!notificationType.isNullOrBlank()) {
                putExtra("notification_type", notificationType)
            }
            if (!staffId.isNullOrBlank()) putExtra("staff_id", staffId)
            if (!attendanceDecision.isNullOrBlank()) {
                putExtra("attendance_decision", attendanceDecision)
            }
            if (!workplaceId.isNullOrBlank()) {
                putExtra("workplace_id", workplaceId)
            }
            if (!connectionId.isNullOrBlank()) putExtra("connection_id", connectionId)
            if (!orderId.isNullOrBlank()) putExtra("order_id", orderId)
            if (!propertyId.isNullOrBlank()) putExtra("property_id", propertyId)
            if (!serviceId.isNullOrBlank()) putExtra("service_id", serviceId)
            if (!onlinePartyRequestId.isNullOrBlank()) {
                putExtra("online_party_request_id", onlinePartyRequestId)
            }
            if (!conversationId.isNullOrBlank()) {
                putExtra("conversation_id", conversationId)
                putExtra("notification_type", "chat_message")
            }
        }

        val notificationKey = listOfNotNull(
            notificationType,
            requestId,
            staffId,
            groupId,
            workplaceId,
            connectionId,
            orderId,
            propertyId,
            serviceId,
            onlinePartyRequestId,
            conversationId,
            messageId
        ).joinToString(":").ifBlank { System.currentTimeMillis().toString() }

        val notificationCode = notificationKey.hashCode()
        val pendingIntent = PendingIntent.getActivity(
            this,
            notificationCode,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            android.app.Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            android.app.Notification.Builder(this)
        }

        val notification = builder
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(android.app.Notification.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        manager.notify(notificationCode, notification)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
