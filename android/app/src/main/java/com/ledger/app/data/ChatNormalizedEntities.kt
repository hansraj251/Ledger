package com.ledger.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

@Entity(tableName = "chat_conversations", indices = [Index("ownerUserId"), Index("updatedAt")])
data class ChatConversationEntity(
    @PrimaryKey val id: String,
    val ownerUserId: String,
    val type: String,
    val title: String,
    val category: String,
    val requestStatus: String,
    val lastMessage: String,
    val updatedAt: String,
    val peerUserId: String,
    val isBlockedByMe: Boolean,
    val isBlockedByPeer: Boolean
)

@Entity(tableName = "chat_contacts", indices = [Index("ownerUserId"), Index("email")])
data class ChatContactEntity(
    @PrimaryKey val cacheId: String,
    val ownerUserId: String,
    val userId: String,
    val email: String,
    val displayName: String,
    val sources: String,
    val avatarUrl: String
)

@Entity(tableName = "chat_messages", indices = [Index("ownerUserId", "conversationId"), Index("createdAt")])
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val ownerUserId: String,
    val conversationId: String,
    val senderId: String,
    val body: String,
    val createdAt: String,
    val timerDurationSeconds: Int? = null,
    val expiresAt: String? = null
)

@Entity(tableName = "chat_attachments", indices = [Index("ownerUserId"), Index("conversationId")])
data class ChatAttachmentEntity(
    @PrimaryKey val messageId: String,
    val ownerUserId: String,
    val conversationId: String,
    val remotePath: String,
    val displayName: String,
    val sizeBytes: Long,
    val mimeType: String = "application/pdf",
    val localFilePath: String? = null,
    val isDownloaded: Boolean = false,
    val cloudExpiresAt: Long? = null,
    val localDeletedAt: Long? = null
)

@Entity(tableName = "chat_sync_queue", indices = [Index("ownerUserId", "status"), Index("createdAt")])
data class ChatSyncQueueEntity(
    @PrimaryKey val id: String,
    val ownerUserId: String,
    val conversationId: String,
    val operation: String,
    val payload: String,
    val attachmentLocalPath: String? = null,
    val status: String = "PENDING",
    val retryCount: Int = 0,
    val createdAt: Long,
    val lastError: String? = null
)

@Entity(tableName = "chat_sync_state", indices = [Index("ownerUserId")])
data class ChatSyncStateEntity(
    @PrimaryKey val stateKey: String,
    val ownerUserId: String,
    val lastSuccessfulSyncAt: Long = 0L,
    val lastAttemptAt: Long = 0L,
    val cursor: String? = null
)

@Dao
interface ChatNormalizedDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putConversations(items: List<ChatConversationEntity>)

    @Query("DELETE FROM chat_conversations WHERE ownerUserId = :ownerUserId")
    suspend fun deleteConversations(ownerUserId: String)

    @Transaction
    suspend fun replaceConversations(
        ownerUserId: String,
        items: List<ChatConversationEntity>
    ) {
        deleteConversations(ownerUserId)
        if (items.isNotEmpty()) putConversations(items)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putContacts(items: List<ChatContactEntity>)

    @Query("DELETE FROM chat_contacts WHERE ownerUserId = :ownerUserId")
    suspend fun deleteContacts(ownerUserId: String)

    @Transaction
    suspend fun replaceContacts(ownerUserId: String, items: List<ChatContactEntity>) {
        deleteContacts(ownerUserId)
        if (items.isNotEmpty()) putContacts(items)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMessages(items: List<ChatMessageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAttachments(items: List<ChatAttachmentEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSyncState(item: ChatSyncStateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueue(item: ChatSyncQueueEntity)

    @Transaction
    suspend fun savePendingTextMessage(
        message: ChatMessageEntity,
        queueItem: ChatSyncQueueEntity
    ) {
        putMessages(listOf(message))
        enqueue(queueItem)
    }

    @Transaction
    suspend fun savePendingPdfMessage(
        message: ChatMessageEntity,
        attachment: ChatAttachmentEntity,
        queueItem: ChatSyncQueueEntity
    ) {
        putMessages(listOf(message))
        putAttachments(listOf(attachment))
        enqueue(queueItem)
    }

    @Query("UPDATE chat_attachments SET remotePath = :remotePath WHERE messageId = :messageId")
    suspend fun updateAttachmentRemotePath(messageId: String, remotePath: String)

    @Query("SELECT * FROM chat_attachments WHERE ownerUserId = :ownerUserId AND messageId = :messageId LIMIT 1")
    suspend fun attachment(ownerUserId: String, messageId: String): ChatAttachmentEntity?

    @Transaction
    suspend fun upsertRemoteAttachments(items: List<ChatAttachmentEntity>) {
        items.forEach { incoming ->
            val existing = attachment(incoming.ownerUserId, incoming.messageId)
            putAttachments(listOf(incoming.copy(
                localFilePath = existing?.localFilePath,
                isDownloaded = existing?.isDownloaded ?: false,
                localDeletedAt = existing?.localDeletedAt
            )))
        }
    }

    @Query("UPDATE chat_attachments SET localFilePath = :path, isDownloaded = :downloaded, localDeletedAt = :deletedAt WHERE ownerUserId = :ownerUserId AND messageId = :messageId")
    suspend fun updateAttachmentLocalState(ownerUserId: String, messageId: String, path: String?, downloaded: Boolean, deletedAt: Long?)

    @Query("SELECT * FROM chat_sync_queue WHERE ownerUserId = :ownerUserId AND status IN ('PENDING', 'SENDING') ORDER BY createdAt")
    suspend fun pendingQueue(ownerUserId: String): List<ChatSyncQueueEntity>

    @Query("SELECT payload FROM chat_sync_queue WHERE ownerUserId = :ownerUserId AND conversationId = :conversationId AND operation IN ('SEND_MESSAGE', 'SEND_PDF_ATTACHMENT') AND status != 'SENT'")
    suspend fun unsentMessagePayloads(ownerUserId: String, conversationId: String): List<String>

    @Query("SELECT * FROM chat_sync_queue WHERE id = :id LIMIT 1")
    suspend fun queueItem(id: String): ChatSyncQueueEntity?

    @Query("UPDATE chat_sync_queue SET status = :status, retryCount = :retryCount, lastError = :lastError WHERE id = :id")
    suspend fun updateQueueStatus(id: String, status: String, retryCount: Int, lastError: String?)

    @Query("UPDATE chat_sync_queue SET payload = :payload WHERE id = :id")
    suspend fun updateQueuePayload(id: String, payload: String)

    @Query("DELETE FROM chat_messages WHERE ownerUserId = :ownerUserId AND conversationId = :conversationId AND id IN (:messageIds)")
    suspend fun deleteMessagesByIds(ownerUserId: String, conversationId: String, messageIds: List<String>)

    @Query("DELETE FROM chat_attachments WHERE ownerUserId = :ownerUserId AND conversationId = :conversationId AND messageId IN (:messageIds)")
    suspend fun deleteAttachmentsByIds(ownerUserId: String, conversationId: String, messageIds: List<String>)

    @Query("DELETE FROM chat_sync_queue WHERE ownerUserId = :ownerUserId AND id IN (:messageIds)")
    suspend fun deleteQueueByIds(ownerUserId: String, messageIds: List<String>)

    @Query("SELECT * FROM chat_local_cache")
    suspend fun legacyCacheRows(): List<ChatLocalCacheEntity>

    @Query("SELECT * FROM chat_conversations WHERE ownerUserId = :ownerUserId ORDER BY updatedAt DESC")
    suspend fun conversations(ownerUserId: String): List<ChatConversationEntity>

    @Query("SELECT * FROM chat_contacts WHERE ownerUserId = :ownerUserId ORDER BY displayName COLLATE NOCASE")
    suspend fun contacts(ownerUserId: String): List<ChatContactEntity>

    @Query("SELECT * FROM chat_messages WHERE ownerUserId = :ownerUserId AND conversationId = :conversationId ORDER BY createdAt")
    suspend fun messages(ownerUserId: String, conversationId: String): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_attachments WHERE ownerUserId = :ownerUserId AND conversationId = :conversationId")
    suspend fun attachments(ownerUserId: String, conversationId: String): List<ChatAttachmentEntity>

    @Query("SELECT * FROM chat_sync_queue WHERE ownerUserId = :ownerUserId AND conversationId = :conversationId")
    suspend fun conversationQueue(ownerUserId: String, conversationId: String): List<ChatSyncQueueEntity>

    @Query("DELETE FROM chat_messages WHERE ownerUserId = :ownerUserId AND conversationId = :conversationId")
    suspend fun deleteConversationMessages(ownerUserId: String, conversationId: String)

    @Query("DELETE FROM chat_attachments WHERE ownerUserId = :ownerUserId AND conversationId = :conversationId")
    suspend fun deleteConversationAttachments(ownerUserId: String, conversationId: String)

    @Query("DELETE FROM chat_sync_queue WHERE ownerUserId = :ownerUserId AND conversationId = :conversationId")
    suspend fun deleteConversationQueue(ownerUserId: String, conversationId: String)

    @Query("DELETE FROM chat_conversations WHERE ownerUserId = :ownerUserId AND id = :conversationId")
    suspend fun deleteConversation(ownerUserId: String, conversationId: String)

    @Query("UPDATE chat_conversations SET lastMessage = '', updatedAt = :updatedAt WHERE ownerUserId = :ownerUserId AND id = :conversationId")
    suspend fun clearConversationPreview(ownerUserId: String, conversationId: String, updatedAt: String)

    @Query("SELECT * FROM chat_sync_state WHERE stateKey = :key LIMIT 1")
    suspend fun syncState(key: String): ChatSyncStateEntity?
}
