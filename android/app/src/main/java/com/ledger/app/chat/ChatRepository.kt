package com.ledger.app.chat

import kotlin.math.roundToInt
import java.io.ByteArrayOutputStream
import androidx.exifinterface.media.ExifInterface
import android.os.Build
import android.graphics.Matrix
import android.graphics.ImageDecoder
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.content.Context
import android.net.Uri
import android.content.Context.MODE_PRIVATE
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.storage.storage
import com.ledger.app.cloudgroup.CloudSupabaseClient
import com.ledger.app.data.LedgerDatabaseProvider
import com.ledger.app.data.ChatLocalCacheEntity
import com.ledger.app.data.ChatContactEntity
import com.ledger.app.data.ChatConversationEntity
import com.ledger.app.data.ChatMessageEntity
import com.ledger.app.data.ChatAttachmentEntity
import com.ledger.app.data.ChatSyncQueueEntity
import com.ledger.app.data.ChatSyncStateEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flow
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.UUID
import java.time.Instant
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

@Serializable
data class ChatConversation(
    val id: String,
    val type: String,
    val title: String,
    val category: String,
    val requestStatus: String,
    val lastMessage: String,
    val updatedAt: String,
    val peerUserId: String = "",
    val isBlockedByMe: Boolean = false,
    val isBlockedByPeer: Boolean = false,
    val avatarUrl: String = ""
)

data class ChatPerson(val userId: String, val email: String, val displayName: String, val avatarUrl: String = "")

@Serializable
data class ChatLinkedContact(
    val userId: String,
    val email: String,
    val displayName: String,
    val sources: String,
    val avatarUrl: String = ""
)

@Serializable
data class ChatUserProfile(
    val userId: String,
    val email: String,
    val name: String,
    val avatarUrl: String,
    val status: String,
    val about: String,
    val isPremium: Boolean = false
)

@Serializable
data class ChatMessage(
    val id: String,
    val senderId: String,
    val body: String,
    val createdAt: String,
    val attachmentPath: String? = null,
    val attachmentName: String? = null,
    val attachmentSize: Long? = null,
    val localAttachmentPath: String? = null,
    val replyToMessageId: String? = null,
    val replyToBody: String? = null,
    val isDeleted: Boolean = false,
    val isEdited: Boolean = false,
    val timerDurationSeconds: Int? = null,
    val expiresAt: String? = null
)

@Serializable
data class ChatMessageReaction(
    val messageId: String,
    val userId: String,
    val emoji: String
)

@Serializable
data class ChatMessageReceiptStatus(
    val recipientCount: Int,
    val deliveredCount: Int,
    val readCount: Int
) {
    val deliveredToAll: Boolean get() = recipientCount > 0 && deliveredCount >= recipientCount
    val readByAll: Boolean get() = recipientCount > 0 && readCount >= recipientCount
}

@Serializable
data class ChatGroupMember(
    val userId: String,
    val email: String,
    val displayName: String,
    val status: String,
    val isOwner: Boolean,
    val avatarUrl: String = ""
)

@Serializable
data class ChatGroupDetails(
    val conversationId: String,
    val title: String,
    val ownerId: String,
    val currentUserId: String,
    val members: List<ChatGroupMember>,
    val avatarUrl: String = ""
) {
    val isOwner: Boolean get() = ownerId == currentUserId
}

data class ChatPresenceMember(
    val userId: String,
    val displayName: String,
    val isOnline: Boolean,
    val lastSeenAt: String
)

data class ChatConversationStatus(
    val members: List<ChatPresenceMember>,
    val typingUsers: List<String>
)

class ChatRepository(context: Context) {
    private val appContext = context.applicationContext
    private val client = CloudSupabaseClient.client
    private val cachePrefs = context.applicationContext.getSharedPreferences("ledger_chat_local_cache", MODE_PRIVATE)
    private val cacheJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val localCacheDao = LedgerDatabaseProvider.get(appContext).chatLocalCacheDao()
    private val normalizedDao = LedgerDatabaseProvider.get(appContext).chatNormalizedDao()
    private fun localKey(userId: String, kind: String, itemId: String = "") = "${userId}_${kind}_${itemId}"
    private suspend fun readLocal(key: String): String? = runCatching { localCacheDao.get(key) }.getOrNull()
    private suspend fun writeLocal(key: String, payload: String) { runCatching { localCacheDao.put(ChatLocalCacheEntity(key, payload, System.currentTimeMillis())) } }

    private fun inboxCacheKey(userId: String) = "inbox_$userId"
    private fun messagesCacheKey(userId: String, conversationId: String) = "messages_${userId}_$conversationId"

    private fun receiptsCacheKey(userId: String, conversationId: String) = "${userId}_receipts_$conversationId"
    private fun reactionsCacheKey(userId: String, conversationId: String) = localKey(userId, "message_reactions", conversationId)

    suspend fun cachedMessageReactions(conversationId: String): List<ChatMessageReaction> {
        val owner = currentUserId() ?: return emptyList()
        val raw = readLocal(reactionsCacheKey(owner, conversationId)) ?: return emptyList()
        return runCatching {
            cacheJson.decodeFromString<List<ChatMessageReaction>>(raw)
        }.getOrDefault(emptyList())
    }

    suspend fun saveMessageReactionsCache(
        conversationId: String,
        reactions: List<ChatMessageReaction>
    ) {
        val owner = currentUserId() ?: return
        writeLocal(reactionsCacheKey(owner, conversationId), cacheJson.encodeToString(reactions))
    }

    /** Applies the one-reaction-per-user rule locally and persists an optimistic snapshot. */
    suspend fun updateMessageReactionCache(
        conversationId: String,
        messageId: String,
        userId: String,
        emoji: String,
        current: List<ChatMessageReaction>
    ): List<ChatMessageReaction> {
        val existing = current.firstOrNull {
            it.messageId == messageId && it.userId == userId
        }
        val updated = if (existing?.emoji == emoji) {
            current.filterNot { it.messageId == messageId && it.userId == userId }
        } else {
            current.filterNot { it.messageId == messageId && it.userId == userId } +
                ChatMessageReaction(messageId = messageId, userId = userId, emoji = emoji)
        }
        saveMessageReactionsCache(conversationId, updated)
        return updated
    }

    suspend fun cachedMessageReceipts(conversationId: String): Map<String, ChatMessageReceiptStatus> {
        val owner = currentUserId() ?: return emptyMap()
        val raw = readLocal(receiptsCacheKey(owner, conversationId)) ?: return emptyMap()
        return runCatching {
            cacheJson.decodeFromString<Map<String, ChatMessageReceiptStatus>>(raw)
        }.getOrDefault(emptyMap())
    }

    suspend fun saveMessageReceiptsCache(
        conversationId: String,
        receipts: Map<String, ChatMessageReceiptStatus>
    ) {
        val owner = currentUserId() ?: return
        writeLocal(receiptsCacheKey(owner, conversationId), cacheJson.encodeToString(receipts))
    }

    private suspend fun persistNormalizedInbox(owner: String, items: List<ChatConversation>) {
        normalizedDao.replaceConversations(owner, items.map { ChatConversationEntity(
            id = it.id, ownerUserId = owner, type = it.type, title = it.title,
            category = it.category, requestStatus = it.requestStatus, lastMessage = it.lastMessage,
            updatedAt = it.updatedAt, peerUserId = it.peerUserId,
            isBlockedByMe = it.isBlockedByMe, isBlockedByPeer = it.isBlockedByPeer
        ) })
    }

    private suspend fun persistNormalizedMessages(owner: String, conversationId: String, items: List<ChatMessage>) {
        normalizedDao.putMessages(items.map { message ->
            ChatMessageEntity(
                id = message.id,
                ownerUserId = owner,
                conversationId = conversationId,
                senderId = message.senderId,
                body = message.body,
                createdAt = message.createdAt,
                timerDurationSeconds = message.timerDurationSeconds,
                expiresAt = message.expiresAt ?: if (message.timerDurationSeconds == null) {
                    runCatching {
                        Instant.parse(message.createdAt)
                            .atZone(java.time.ZoneOffset.UTC)
                            .plusYears(2)
                            .toInstant()
                            .toString()
                    }.getOrNull()
                } else null
            )
        })
        val attachments = items.filter { !it.attachmentPath.isNullOrBlank() }.map { message ->
            ChatAttachmentEntity(
                messageId = message.id, ownerUserId = owner, conversationId = conversationId,
                remotePath = message.attachmentPath.orEmpty(), displayName = message.attachmentName.orEmpty(),
                sizeBytes = message.attachmentSize ?: 0L
            )
        }
        if (attachments.isNotEmpty()) normalizedDao.upsertRemoteAttachments(attachments)
    }

    private suspend fun persistNormalizedContacts(owner: String, items: List<ChatLinkedContact>) {
        normalizedDao.replaceContacts(owner, items.map { item ->
            ChatContactEntity("$owner:${item.userId}", owner, item.userId, item.email,
                item.displayName, item.sources, item.avatarUrl)
        })
    }

    /** One-time, idempotent import from both pre-normalization cache stores. */
    private suspend fun ensureNormalizedBackfill(owner: String) {
        val stateKey = "$owner:phase2a_backfill"
        if (normalizedDao.syncState(stateKey)?.cursor == "complete") return
        val roomRows = runCatching { normalizedDao.legacyCacheRows() }.getOrDefault(emptyList())
        val prefsRows = cachePrefs.all.mapNotNull { (key, value) ->
            if (value is String) key to value else null
        }
        val payloads = LinkedHashMap<String, String>()
        roomRows.forEach { payloads[it.cacheKey] = it.payload }
        prefsRows.forEach { (key, value) -> payloads.putIfAbsent(key, value) }
        var backfillHadError = false
        payloads.forEach { (key, raw) ->
            runCatching {
                when {
                    key == localKey(owner, "inbox") || key == inboxCacheKey(owner) -> {
                        val list = cacheJson.decodeFromString<List<ChatConversation>>(raw)
                        persistNormalizedInbox(owner, list)
                    }
                    key == localKey(owner, "contacts") -> {
                        val list = cacheJson.decodeFromString<List<ChatLinkedContact>>(raw)
                        persistNormalizedContacts(owner, list)
                    }
                    key.startsWith(localKey(owner, "messages")) -> {
                        val conversationId = key.removePrefix(localKey(owner, "messages"))
                        val list = cacheJson.decodeFromString<List<ChatMessage>>(raw)
                        persistNormalizedMessages(owner, conversationId, list)
                    }
                    key.startsWith("messages_${owner}_") -> {
                        val conversationId = key.removePrefix("messages_${owner}_")
                        val list = cacheJson.decodeFromString<List<ChatMessage>>(raw)
                        persistNormalizedMessages(owner, conversationId, list)
                    }
                }
            }.onFailure { backfillHadError = true }
        }
        if (!backfillHadError) normalizedDao.putSyncState(ChatSyncStateEntity(stateKey, owner, lastSuccessfulSyncAt = 0L, lastAttemptAt = System.currentTimeMillis(), cursor = "complete"))
    }

    suspend fun cachedInbox(): List<ChatConversation> {
        val userId = currentUserId() ?: return emptyList()
        ensureNormalizedBackfill(userId)
        val normalized = normalizedDao.conversations(userId)
        if (normalized.isNotEmpty()) {
            // Preserve group avatar URLs from the rich local inbox snapshot.
            val cachedRaw = readLocal(localKey(userId, "inbox"))
                ?: cachePrefs.getString(inboxCacheKey(userId), null)
            val cachedAvatarUrls = cachedRaw?.let { raw ->
                runCatching {
                    cacheJson.decodeFromString<List<ChatConversation>>(raw)
                        .associate { it.id to it.avatarUrl }
                }.getOrDefault(emptyMap())
            }.orEmpty()
            return normalized.map { row -> ChatConversation(
                row.id, row.type, row.title, row.category, row.requestStatus, row.lastMessage, row.updatedAt,
                row.peerUserId, row.isBlockedByMe, row.isBlockedByPeer,
                cachedAvatarUrls[row.id].orEmpty()
            ) }
        }
        val key = localKey(userId, "inbox")
        val roomRaw = readLocal(key)
        val legacyRaw = cachePrefs.getString(inboxCacheKey(userId), null)
        val raw = roomRaw ?: legacyRaw ?: return emptyList()
        return runCatching { cacheJson.decodeFromString<List<ChatConversation>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun cachedMessages(conversationId: String): List<ChatMessage> {
        val userId = currentUserId() ?: return emptyList()
        ensureNormalizedBackfill(userId)
        val normalized = normalizedDao.messages(userId, conversationId)
        val attachments = normalizedDao.attachments(userId, conversationId).associateBy { it.messageId }
        val key = localKey(userId, "messages", conversationId)
        val roomRaw = readLocal(key)
        val legacyRaw = cachePrefs.getString(messagesCacheKey(userId, conversationId), null)
        val raw = roomRaw ?: legacyRaw
        val richCached = raw?.let {
            runCatching { cacheJson.decodeFromString<List<ChatMessage>>(it) }.getOrNull()
        }
        if (richCached != null) {
            val normalizedById = normalized.associateBy { it.id }
            val withLocalPaths = richCached.map { message ->
                val attachment = attachments[message.id]
                val normalizedMessage = normalizedById[message.id]
                message.copy(
                    attachmentPath = message.attachmentPath ?: attachment?.remotePath?.takeIf { it.isNotBlank() },
                    attachmentName = message.attachmentName ?: attachment?.displayName,
                    attachmentSize = message.attachmentSize ?: attachment?.sizeBytes,
                    localAttachmentPath = message.localAttachmentPath ?: attachment?.localFilePath,
                    timerDurationSeconds = message.timerDurationSeconds ?: normalizedMessage?.timerDurationSeconds,
                    expiresAt = message.expiresAt ?: normalizedMessage?.expiresAt
                )
            }
            val queued = normalizedDao.pendingQueue(userId)
                .filter { it.conversationId == conversationId && it.operation in setOf("SEND_MESSAGE", "SEND_PDF_ATTACHMENT") }
                .mapNotNull { runCatching { cacheJson.decodeFromString<ChatMessage>(it.payload) }.getOrNull() }
            return purgeExpiredLocalMessages(
                userId, conversationId,
                (withLocalPaths + queued).distinctBy { it.id }.sortedBy { it.createdAt }
            )
        }

        val stored = normalized.map { row ->
            val attachment = attachments[row.id]
            ChatMessage(
                id = row.id,
                senderId = row.senderId,
                body = row.body,
                createdAt = row.createdAt,
                attachmentPath = attachment?.remotePath?.takeIf { it.isNotBlank() },
                attachmentName = attachment?.displayName,
                attachmentSize = attachment?.sizeBytes,
                localAttachmentPath = attachment?.localFilePath,
                timerDurationSeconds = row.timerDurationSeconds,
                expiresAt = row.expiresAt
            )
        }
        val queued = normalizedDao.pendingQueue(userId)
            .filter { it.conversationId == conversationId && it.operation in setOf("SEND_MESSAGE", "SEND_PDF_ATTACHMENT") }
            .mapNotNull { runCatching { cacheJson.decodeFromString<ChatMessage>(it.payload) }.getOrNull() }
        if (stored.isNotEmpty() || queued.isNotEmpty()) {
            return purgeExpiredLocalMessages(
                userId, conversationId,
                (stored + queued).distinctBy { it.id }.sortedBy { it.createdAt }
            )
        }
        return emptyList()
    }

    private fun isMessageExpired(message: ChatMessage, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val expiryMillis = message.expiresAt?.let {
            runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
        } ?: return false
        return expiryMillis <= nowMillis
    }

    private suspend fun purgeExpiredLocalMessages(
        owner: String,
        conversationId: String,
        items: List<ChatMessage>
    ): List<ChatMessage> {
        val nowMillis = System.currentTimeMillis()
        val expiredNormalizedIds = normalizedDao.messages(owner, conversationId)
            .filter { row ->
                row.expiresAt?.let { expiry ->
                    runCatching { Instant.parse(expiry).toEpochMilli() <= nowMillis }.getOrDefault(false)
                } ?: false
            }
            .map { it.id }
        val expiredIds = (
            items.filter { isMessageExpired(it, nowMillis) }.map { it.id } +
                expiredNormalizedIds
            ).distinct()
        if (expiredIds.isEmpty()) return items
        deleteLocalMessageIds(owner, conversationId, expiredIds)
        val remaining = items.filterNot { it.id in expiredIds }
        val raw = cacheJson.encodeToString(remaining)
        cachePrefs.edit().putString(messagesCacheKey(owner, conversationId), raw).apply()
        writeLocal(localKey(owner, "messages", conversationId), raw)
        return remaining
    }

    private suspend fun deleteLocalMessageIds(owner: String, conversationId: String, messageIds: List<String>) {
        if (messageIds.isEmpty()) return
        removeLocalAttachmentCopies(owner, conversationId, messageIds)
        normalizedDao.deleteMessagesByIds(owner, conversationId, messageIds)
        normalizedDao.deleteAttachmentsByIds(owner, conversationId, messageIds)
        normalizedDao.deleteQueueByIds(owner, messageIds)

        val reactionKey = reactionsCacheKey(owner, conversationId)
        readLocal(reactionKey)?.let { raw ->
            runCatching {
                val kept = cacheJson.decodeFromString<List<ChatMessageReaction>>(raw)
                    .filterNot { it.messageId in messageIds }
                writeLocal(reactionKey, cacheJson.encodeToString(kept))
            }
        }
        val receiptKey = receiptsCacheKey(owner, conversationId)
        readLocal(receiptKey)?.let { raw ->
            runCatching {
                val kept = cacheJson.decodeFromString<Map<String, ChatMessageReceiptStatus>>(raw)
                    .filterKeys { it !in messageIds }
                writeLocal(receiptKey, cacheJson.encodeToString(kept))
            }
        }

        val messageKey = localKey(owner, "messages", conversationId)
        val cachedRaw = readLocal(messageKey)
            ?: cachePrefs.getString(messagesCacheKey(owner, conversationId), null)
        cachedRaw?.let { raw ->
            runCatching {
                val kept = cacheJson.decodeFromString<List<ChatMessage>>(raw)
                    .filterNot { it.id in messageIds }
                val encoded = cacheJson.encodeToString(kept)
                cachePrefs.edit().putString(messagesCacheKey(owner, conversationId), encoded).apply()
                writeLocal(messageKey, encoded)
            }
        }
    }

    suspend fun purgeExpiredLocalMessages(conversationId: String) {
        if (currentUserId() == null) return
        cachedMessages(conversationId)
    }

    suspend fun cachedContacts(): List<ChatLinkedContact> {
        val userId = currentUserId() ?: return emptyList()
        ensureNormalizedBackfill(userId)
        val normalized = normalizedDao.contacts(userId)
        if (normalized.isNotEmpty()) return normalized.map { ChatLinkedContact(it.userId, it.email, it.displayName, it.sources, it.avatarUrl) }
        val raw = readLocal(localKey(userId, "contacts")) ?: return emptyList()
        return runCatching { cacheJson.decodeFromString<List<ChatLinkedContact>>(raw) }.getOrDefault(emptyList())
    }

    /** Resolve a previously synchronized Ledger Online contact without a network request. */
    suspend fun cachedContactForEmail(email: String): ChatLinkedContact? {
        val normalizedEmail = email.trim().lowercase()
        if (normalizedEmail.isBlank()) return null
        return cachedContacts().firstOrNull { it.email.trim().equals(normalizedEmail, ignoreCase = true) }
    }

    private suspend fun saveInboxCache(userId: String, items: List<ChatConversation>) {
        val raw = cacheJson.encodeToString(items)
        cachePrefs.edit().putString(inboxCacheKey(userId), raw).apply()
        writeLocal(localKey(userId, "inbox"), raw)
        persistNormalizedInbox(userId, items)
    }

    private suspend fun saveMessagesCache(userId: String, conversationId: String, items: List<ChatMessage>) {
        val raw = cacheJson.encodeToString(items)
        cachePrefs.edit().putString(messagesCacheKey(userId, conversationId), raw).apply()
        writeLocal(localKey(userId, "messages", conversationId), raw)
        persistNormalizedMessages(userId, conversationId, items)
    }

    suspend fun cachedProfile(userId: String): ChatUserProfile? {
        val owner = currentUserId() ?: return null
        val raw = readLocal(localKey(owner, "profile", userId)) ?: return null
        return runCatching { cacheJson.decodeFromString<ChatUserProfile>(raw) }.getOrNull()
    }

    private suspend fun saveProfileCache(profile: ChatUserProfile) {
        val owner = currentUserId() ?: return
        writeLocal(localKey(owner, "profile", profile.userId), cacheJson.encodeToString(profile))
    }

    suspend fun saveContactsCache(items: List<ChatLinkedContact>) {
        val owner = currentUserId() ?: return
        val raw = cacheJson.encodeToString(items)
        writeLocal(localKey(owner, "contacts"), raw)
        persistNormalizedContacts(owner, items)
    }

    private fun clearMessagesCache(conversationId: String) {
        val userId = currentUserId() ?: return
        cachePrefs.edit().remove(messagesCacheKey(userId, conversationId)).apply()
        kotlinx.coroutines.runBlocking { runCatching { localCacheDao.delete(localKey(userId, "messages", conversationId)) } }
    }

    private fun removeConversationFromCache(conversationId: String) {
        val userId = currentUserId() ?: return
        val inbox = runCatching { cacheJson.decodeFromString<List<ChatConversation>>(cachePrefs.getString(inboxCacheKey(userId), "[]") ?: "[]") }.getOrDefault(emptyList())
        kotlinx.coroutines.runBlocking {
            saveInboxCache(userId, inbox.filterNot { it.id == conversationId })
            runCatching { localCacheDao.delete(localKey(userId, "messages", conversationId)) }
        }
        clearMessagesCache(conversationId)
    }

    suspend fun enqueueOfflineOperation(conversationId: String, operation: String, payload: String, attachmentLocalPath: String? = null): String {
        val owner = currentUserId() ?: error("Authentication required")
        val id = java.util.UUID.randomUUID().toString()
        normalizedDao.enqueue(ChatSyncQueueEntity(id, owner, conversationId, operation, payload, attachmentLocalPath, createdAt = System.currentTimeMillis()))
        return id
    }

    suspend fun pendingOfflineOperations(): List<ChatSyncQueueEntity> {
        val owner = currentUserId() ?: return emptyList()
        return normalizedDao.pendingQueue(owner)
    }

    suspend fun saveChatSyncState(lastSuccessfulSyncAt: Long, lastAttemptAt: Long, cursor: String? = null) {
        val owner = currentUserId() ?: error("Authentication required")
        normalizedDao.putSyncState(ChatSyncStateEntity("$owner:sync", owner, lastSuccessfulSyncAt, lastAttemptAt, cursor))
    }

    suspend fun chatSyncState(): ChatSyncStateEntity? {
        val owner = currentUserId() ?: return null
        return normalizedDao.syncState("$owner:sync")
    }

    suspend fun updateOfflineOperation(id: String, status: String, retryCount: Int, lastError: String? = null) {
        normalizedDao.updateQueueStatus(id, status, retryCount, lastError)
    }

    /**
     * Returns local message IDs that have not been acknowledged by the server yet.
     * FAILED/CANCELLED queue entries are intentionally treated as unsent.
     */
    suspend fun unsentMessageIds(conversationId: String): Set<String> {
        val owner = currentUserId() ?: return emptySet()
        return normalizedDao.unsentMessagePayloads(owner, conversationId)
            .mapNotNull { payload ->
                runCatching { cacheJson.decodeFromString<ChatMessage>(payload).id }.getOrNull()
            }
            .toSet()
    }

    private suspend fun requireUser() {
        com.ledger.app.cloudgroup.CloudOnlineSession.awaitInitialized()
        check(client.auth.currentUserOrNull() != null) { "Connect your Ledger Online account to use Chat." }
    }

    fun currentUserId(): String? = client.auth.currentUserOrNull()?.id

    suspend fun inbox(): List<ChatConversation> {
        requireUser()
        val rows = client.postgrest.rpc("chat_get_inbox", buildJsonObject {}).decodeAs<JsonArray>()
        val items = rows.map { e ->
            val j = e.jsonObject
            ChatConversation(j.str("id"), j.str("type"), j.str("title"), j.str("category"),
                j.str("request_status"), j.str("last_message"), j.str("updated_at"),
                j.str("peer_user_id"), j.bool("is_blocked_by_me"), j.bool("is_blocked_by_peer"), j.str("avatar_url"))
        }
        currentUserId()?.let { saveInboxCache(it, items) }
        return items
    }

    suspend fun myProfile(): ChatUserProfile {
        requireUser()
        val row = client.postgrest.rpc("chat_get_my_profile", buildJsonObject {}).decodeAs<JsonObject>()
        val profile = ChatUserProfile(
            userId = row.str("user_id"),
            email = row.str("email"),
            name = row.str("name"),
            avatarUrl = row.str("avatar_url"),
            status = row.str("status"),
            about = row.str("about")
        )
        saveProfileCache(profile)
        return profile
    }

    suspend fun updateMyProfile(name: String, status: String, about: String, avatarUrl: String) {
        requireUser()
        client.postgrest.rpc("chat_update_my_profile", buildJsonObject {
            put("p_name", name.trim())
            put("p_status", status.trim())
            put("p_about", about.trim())
            put("p_avatar_url", avatarUrl.trim())
        }).decodeAs<Boolean>()

        val owner = currentUserId() ?: return
        val cached = cachedProfile(owner)
        val updated = (cached ?: ChatUserProfile(owner, "", "", "", "", "")).copy(
            name = name.trim(),
            status = status.trim(),
            about = about.trim(),
            avatarUrl = avatarUrl.trim()
        )
        saveProfileCache(updated)
    }


    private fun prepareAvatarImage(uri: Uri): ByteArray {
        val resolver = appContext.contentResolver

        val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) {
                    decoder, info, _ ->
                val width = info.size.width.coerceAtLeast(1)
                val height = info.size.height.coerceAtLeast(1)
                val scale = minOf(1f, 512f / maxOf(width, height).toFloat())

                decoder.setTargetSize(
                    (width * scale).roundToInt().coerceAtLeast(1),
                    (height * scale).roundToInt().coerceAtLeast(1)
                )
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }

            resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            } ?: error("Selected photo could not be opened.")

            require(bounds.outWidth > 0 && bounds.outHeight > 0) {
                "Selected file is not a valid image."
            }

            var sampleSize = 1
            while (
                maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > 1024
            ) {
                sampleSize *= 2
            }

            val orientation = resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL

            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val original = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: error(
                "This image format is not supported on this device. Try a JPG or PNG photo."
            )

            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                    matrix.setScale(-1f, 1f)

                ExifInterface.ORIENTATION_ROTATE_180 ->
                    matrix.setRotate(180f)

                ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                    matrix.setScale(1f, -1f)

                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                }

                ExifInterface.ORIENTATION_ROTATE_90 ->
                    matrix.setRotate(90f)

                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(-90f)
                    matrix.postScale(-1f, 1f)
                }

                ExifInterface.ORIENTATION_ROTATE_270 ->
                    matrix.setRotate(-90f)
            }

            if (orientation == ExifInterface.ORIENTATION_NORMAL ||
                orientation == ExifInterface.ORIENTATION_UNDEFINED
            ) {
                original
            } else {
                Bitmap.createBitmap(
                    original, 0, 0, original.width, original.height, matrix, true
                ).also {
                    if (it !== original) original.recycle()
                }
            }
        }

        val maxDimension = maxOf(decoded.width, decoded.height)
        val resized = if (maxDimension > 512) {
            val scale = 512f / maxDimension.toFloat()
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).roundToInt().coerceAtLeast(1),
                (decoded.height * scale).roundToInt().coerceAtLeast(1),
                true
            ).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        // Flatten transparent PNG/WebP backgrounds before JPEG conversion.
        val rgbBitmap = Bitmap.createBitmap(
            resized.width, resized.height, Bitmap.Config.ARGB_8888
        )
        Canvas(rgbBitmap).apply {
            drawColor(Color.WHITE)
            drawBitmap(resized, 0f, 0f, null)
        }
        if (rgbBitmap !== resized) resized.recycle()

        var result = ByteArray(0)
        for (quality in listOf(88, 80, 72, 64, 56)) {
            val stream = ByteArrayOutputStream()
            rgbBitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
            result = stream.toByteArray()
            if (result.size <= 2 * 1024 * 1024) break
        }

        rgbBitmap.recycle()

        require(result.isNotEmpty() && result.size <= 2 * 1024 * 1024) {
            "Could not optimize this photo. Please select another image."
        }

        return result
    }

    suspend fun uploadMyAvatar(uri: Uri): String {
        requireUser()
        val userId = currentUserId()
            ?: error("Ledger Online account is not connected.")

        val bytes = prepareAvatarImage(uri)
        val path = "$userId/avatar-${System.currentTimeMillis()}.jpg"

        client.storage.from("chat-avatars").upload(path, bytes) {
            upsert = false
            contentType = io.ktor.http.ContentType.parse("image/jpeg")
        }

        return client.storage.from("chat-avatars").publicUrl(path)
    }

    suspend fun uploadGroupAvatar(conversationId: String, uri: Uri): String {
        requireUser()
        val ownerId = currentUserId() ?: error("Ledger Online account is not connected.")
        val bytes = prepareAvatarImage(uri)
        val path = "$ownerId/groups/$conversationId/group-${System.currentTimeMillis()}.jpg"
        client.storage.from("chat-avatars").upload(path, bytes) {
            upsert = false
            contentType = io.ktor.http.ContentType.parse("image/jpeg")
        }
        val url = client.storage.from("chat-avatars").publicUrl(path)
        client.postgrest.rpc("chat_update_group_avatar", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_avatar_url", url)
        }).decodeAs<Boolean>()
        cacheGroupAvatar(conversationId, url)
        return url
    }

    suspend fun removeGroupAvatar(conversationId: String) {
        requireUser()
        client.postgrest.rpc("chat_update_group_avatar", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_avatar_url", JsonNull)
        }).decodeAs<Boolean>()
        cacheGroupAvatar(conversationId, "")
    }

    // Creates a pending direct-chat request without restoring the recipient as a contact.
    suspend fun requestSupportChat(email: String): String {
        requireUser()
        val normalizedEmail = email.trim().lowercase()
        require(normalizedEmail.isNotBlank()) { "Support email is not configured." }

        val supportUser = searchUsers(normalizedEmail).firstOrNull {
            it.email.equals(normalizedEmail, ignoreCase = true)
        } ?: error("Ledger Support account was not found. Please try email support.")

        val result = client.postgrest.rpc(
            "chat_open_direct",
            buildJsonObject { put("p_user_id", supportUser.userId) }
        ).decodeAs<JsonObject>()

        return result.str("conversation_id").takeIf { it.isNotBlank() }
            ?: error("Support request could not be created. Please try again.")
    }

    suspend fun searchUsers(email: String): List<ChatPerson> {
        requireUser()
        val rows = client.postgrest.rpc("chat_search_users", buildJsonObject {
            put("p_email", email.trim().lowercase())
        }).decodeAs<JsonArray>()
        val people = rows.map { e -> val j=e.jsonObject; ChatPerson(j.str("user_id"),j.str("email"),j.str("display_name")) }
        val profiles = userProfiles(people.map { it.userId })
        return people.map { it.copy(avatarUrl = profiles[it.userId]?.avatarUrl.orEmpty()) }
    }

    /** Returns public profile metadata only for users connected to the current account. */
    suspend fun cachedProfiles(userIds: List<String>): Map<String, ChatUserProfile> {
        val ids = userIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return emptyMap()
        return ids.mapNotNull { id ->
            cachedProfile(id)?.let { id to it }
        }.toMap()
    }

    suspend fun userProfiles(userIds: List<String>): Map<String, ChatUserProfile> {
        requireUser()
        val ids = userIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return emptyMap()

        // Load local profiles first. Remote profile data is optional enrichment.
        val cachedProfiles = ids.mapNotNull { id ->
            cachedProfile(id)?.let { id to it }
        }.toMap()

        val rows = try {
            client.postgrest.rpc("chat_get_user_profiles", buildJsonObject {
                put("p_user_ids", JsonArray(ids.map {
                    kotlinx.serialization.json.JsonPrimitive(it)
                }))
            }).decodeAs<JsonArray>()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w(
                "ChatRepository",
                "Profile refresh unavailable; using cached profiles.",
                error
            )
            return cachedProfiles
        }

        val result = rows.mapNotNull { element ->
            val row = element.jsonObject
            val id = row.str("user_id")
            if (id.isBlank()) null else id to ChatUserProfile(
                userId = id,
                email = row.str("email"),
                name = row.str("name"),
                avatarUrl = row.str("avatar_url"),
                status = row.str("status"),
                about = row.str("about"),
                isPremium = row["is_premium"]?.toString()?.toBoolean() ?: false
            )
        }.toMap()

        val mergedProfiles = cachedProfiles + result.mapValues { (id, fresh) ->
            val cached = cachedProfiles[id]
            if (cached == null) fresh else fresh.copy(
                email = fresh.email.ifBlank { cached.email },
                name = fresh.name.ifBlank { cached.name },
                avatarUrl = fresh.avatarUrl.ifBlank { cached.avatarUrl }
            )
        }

        mergedProfiles.values.forEach { profile ->
            runCatching { saveProfileCache(profile) }
                .onFailure {
                    android.util.Log.w(
                        "ChatRepository",
                        "Unable to save profile cache.",
                        it
                    )
                }
        }

        return mergedProfiles
    }

    /**
     * Returns contacts linked through Online Groups, Attendance and Supplier.
     * The server resolves records by authenticated user ID and returns the
     * names already stored by those features.
     */
    suspend fun linkedContacts(): List<ChatLinkedContact> {
        requireUser()
        val contacts = client.postgrest.rpc("chat_get_linked_contacts", buildJsonObject {})
            .decodeAs<JsonArray>()
            .mapNotNull { element ->
                val row = element.jsonObject
                val userId = row.str("user_id")
                if (userId.isBlank()) null else ChatLinkedContact(
                    userId = userId,
                    email = row.str("email"),
                    displayName = row.str("display_name"),
                    sources = row.str("sources")
                )
            }
        val profiles = userProfiles(contacts.map { it.userId })
        val enriched = contacts.map { it.copy(avatarUrl = profiles[it.userId]?.avatarUrl.orEmpty()) }
        saveContactsCache(enriched)
        return enriched
    }

    /** Saves a private contact label visible only to the signed-in account. */
    suspend fun setContactName(userId: String, name: String) {
        requireUser()
        client.postgrest.rpc("chat_set_contact_name", buildJsonObject {
            put("p_user_id", userId)
            put("p_name", name.trim())
        }).decodeAs<Boolean>()
        val cached = cachedContacts()
        if (cached.any { it.userId == userId }) {
            saveContactsCache(cached.map { if (it.userId == userId) it.copy(displayName = name.trim()) else it })
        }
    }

    /** Saves a standalone Contact entry without creating a Chat conversation. */
    suspend fun saveContact(userId: String, displayName: String = "") {
        requireUser()
        require(userId.isNotBlank()) { "Contact details are unavailable. Refresh the inbox." }
        client.postgrest.rpc("chat_save_contact", buildJsonObject {
            put("p_user_id", userId)
            put("p_display_name", displayName.trim())
        }).decodeAs<Boolean>()
        val existing = cachedContacts().firstOrNull { it.userId == userId }
        val item = existing?.copy(
            displayName = displayName.trim().ifBlank { existing.displayName },
            sources = mergeContactSource(existing.sources, "Contact")
        ) ?: ChatLinkedContact(userId, "", displayName.trim(), "Contact")
        saveContactsCache((cachedContacts().filterNot { it.userId == userId } + item).sortedBy { it.displayName.lowercase() })
    }

    /** Removes only the manually saved Contact entry; feature links and chats are untouched. */
    suspend fun removeSavedContact(userId: String) {
        requireUser()
        require(userId.isNotBlank()) { "Contact details are unavailable. Refresh the inbox." }
        client.postgrest.rpc("chat_remove_saved_contact", buildJsonObject {
            put("p_user_id", userId)
        }).decodeAs<Boolean>()
        val updated = cachedContacts().mapNotNull { contact ->
            if (contact.userId != userId) contact else {
                val remaining = contact.sources.split(",").map { it.trim() }
                    .filter { it.isNotBlank() && !it.equals("Contact", true) }
                if (remaining.isEmpty()) null else contact.copy(sources = remaining.joinToString(", "))
            }
        }
        saveContactsCache(updated)
    }

    private fun mergeContactSource(existing: String, source: String): String {
        val values = existing.split(",").map { it.trim() }.filter { it.isNotBlank() }
        return (values + source).distinctBy { it.lowercase() }.joinToString(", ")
    }

    /** Opens or reuses a direct chat; the server immediately accepts both participants. */
    suspend fun openDirect(userId: String): ChatConversation {
        requireUser()
        val result = client.postgrest.rpc("chat_open_direct", buildJsonObject { put("p_user_id", userId) }).decodeAs<JsonObject>()
        client.postgrest.rpc("chat_restore_contact", buildJsonObject { put("p_user_id", userId) }).decodeAs<Boolean>()
        val id = result.str("conversation_id")
        client.postgrest.rpc("chat_restore_hidden_direct", buildJsonObject { put("p_conversation_id", id) }).decodeAs<Boolean>()
        return inbox().firstOrNull { it.id == id } ?: error("Chat could not be found in your inbox. Refresh and try again.")
    }

    /** Return an already accepted local direct chat immediately; create one online only if absent. */
    suspend fun openDirectCachedFirst(userId: String): ChatConversation {
        val cached = cachedInbox().firstOrNull {
            it.type == "direct" && it.peerUserId == userId && it.requestStatus == "accepted"
        }
        return cached ?: openDirect(userId)
    }

    suspend fun openDirectForPdf(userId: String): ChatConversation = openDirectCachedFirst(userId)

    suspend fun createGroup(name: String, memberIds: List<String>): String {
        requireUser()
        val j = client.postgrest.rpc("chat_create_group", buildJsonObject {
            put("p_name", name.trim())
            put("p_member_ids", JsonArray(memberIds.distinct().map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }).decodeAs<JsonObject>()
        return j.str("conversation_id")
    }

    /** Returns the database clock so chat expiry/countdowns do not depend on device clock accuracy. */
    suspend fun serverTimeMillis(): Long {
        requireUser()
        val value = client.postgrest.rpc("chat_get_server_time", buildJsonObject {})
            .decodeAs<JsonPrimitive>().contentOrNull
            ?: error("Server time response was empty")
        return Instant.parse(value).toEpochMilli()
    }

    suspend fun messages(conversationId: String): List<ChatMessage> {
        requireUser()
        val items = client.postgrest.rpc("chat_get_messages", buildJsonObject { put("p_conversation_id", conversationId) })
            .decodeAs<JsonArray>().map { e ->
                val j = e.jsonObject
                ChatMessage(
                    id = j.str("id"),
                    senderId = j.str("sender_id"),
                    body = j.str("body"),
                    createdAt = j.str("created_at"),
                    attachmentPath = j["attachment_path"]?.jsonPrimitive?.contentOrNull,
                    attachmentName = j["attachment_name"]?.jsonPrimitive?.contentOrNull,
                    attachmentSize = j["attachment_size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
                    replyToMessageId = j["reply_to_message_id"]?.jsonPrimitive?.contentOrNull,
                    replyToBody = j["reply_to_body"]?.jsonPrimitive?.contentOrNull,
                    isDeleted = j["is_deleted"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                    isEdited = j["is_edited"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                    timerDurationSeconds = j["timer_duration_seconds"]?.jsonPrimitive?.contentOrNull?.toIntOrNull(),
                    expiresAt = j["expires_at"]?.jsonPrimitive?.contentOrNull
                )
            }
        val owner = currentUserId()
        if (owner != null) {
            ensureNormalizedBackfill(owner)
            val serverIds = items.mapTo(mutableSetOf()) { it.id }
            val pendingIds = normalizedDao.pendingQueue(owner)
                .filter { it.conversationId == conversationId && it.operation in setOf("SEND_MESSAGE", "SEND_PDF_ATTACHMENT") }
                .mapTo(mutableSetOf()) { it.id }
            val staleIds = normalizedDao.messages(owner, conversationId)
                .map { it.id }
                .filter { it !in serverIds && it !in pendingIds }
            if (staleIds.isNotEmpty()) deleteLocalMessageIds(owner, conversationId, staleIds)
            saveMessagesCache(owner, conversationId, items)
            // Re-read from Room so local attachment paths survive an online refresh.
            return cachedMessages(conversationId)
        }
        return items
    }

    /** Saves first to Room, then schedules an idempotent server delivery attempt. */
    suspend fun send(
        conversationId: String,
        body: String,
        replyToMessageId: String? = null,
        replyToBody: String? = null,
        timerDurationSeconds: Int? = null
    ): String {
        requireUser()
        val cleanBody = body.trim()
        require(cleanBody.length in 1..4000) { "Message must be 1-4000 characters" }
        require(timerDurationSeconds == null || timerDurationSeconds in 60..86_400) {
            "Message timer must be between 1 minute and 24 hours."
        }
        val owner = currentUserId() ?: error("Authentication required")
        val messageId = UUID.randomUUID().toString()
        val message = ChatMessage(
            id = messageId, senderId = owner, body = cleanBody, createdAt = Instant.now().toString(),
            replyToMessageId = replyToMessageId, replyToBody = replyToBody,
            timerDurationSeconds = timerDurationSeconds
        )
        val queueItem = ChatSyncQueueEntity(
            id = messageId, ownerUserId = owner, conversationId = conversationId,
            operation = "SEND_MESSAGE", payload = cacheJson.encodeToString(message),
            status = "PENDING", retryCount = 0, createdAt = System.currentTimeMillis()
        )

        // The visible message and its durable delivery job must commit together.
        // Otherwise a process death between the two writes can leave an unsent
        // local message with no WorkManager queue entry.
        normalizedDao.savePendingTextMessage(
            message = ChatMessageEntity(
                id = message.id, ownerUserId = owner, conversationId = conversationId,
                senderId = message.senderId, body = message.body, createdAt = message.createdAt,
                timerDurationSeconds = timerDurationSeconds
            ),
            queueItem = queueItem
        )
        val existing = cachedMessages(conversationId).filterNot { it.id == messageId }
        saveMessagesCache(owner, conversationId, existing + message)
        schedulePendingMessageSync(owner)
        return message.id
    }

    private fun schedulePendingMessageSync(owner: String) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = OneTimeWorkRequestBuilder<ChatMessageSyncWorker>()
            .setConstraints(constraints)
            .setInputData(androidx.work.workDataOf(ChatMessageSyncWorker.KEY_OWNER_ID to owner))
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            "chat-message-sync-$owner", ExistingWorkPolicy.APPEND_OR_REPLACE, request
        )
    }

    /** Called only by WorkManager. Returns false when retry is required. */
    suspend fun flushPendingMessages(expectedOwner: String): Boolean {
        requireUser()
        val owner = currentUserId() ?: return false
        if (owner != expectedOwner) return false
        val pending = normalizedDao.pendingQueue(owner)
        for (item in pending) {
            if (item.operation !in setOf("SEND_MESSAGE", "SEND_PDF_ATTACHMENT")) continue
            val decoded = runCatching { cacheJson.decodeFromString<ChatMessage>(item.payload) }
            if (decoded.isFailure) {
                normalizedDao.updateQueueStatus(item.id, "FAILED", item.retryCount + 1, "Invalid queued message payload")
                continue
            }
            val message = decoded.getOrThrow()
            if (isMessageExpired(message)) {
                removeLocalAttachmentCopies(owner, item.conversationId, listOf(message.id))
                normalizedDao.deleteMessagesByIds(owner, item.conversationId, listOf(message.id))
                normalizedDao.deleteAttachmentsByIds(owner, item.conversationId, listOf(message.id))
                normalizedDao.deleteQueueByIds(owner, listOf(message.id))
                continue
            }
            normalizedDao.updateQueueStatus(item.id, "SENDING", item.retryCount, null)
            try {
                if (item.operation == "SEND_MESSAGE") {
                    client.postgrest.rpc("chat_send_message", buildJsonObject {
                        put("p_conversation_id", item.conversationId)
                        put("p_body", message.body)
                        put("p_client_message_id", message.id)
                        put(
                            "p_reply_to_message_id",
                            message.replyToMessageId?.let { JsonPrimitive(it) } ?: JsonNull
                        )
                        put(
                            "p_timer_duration_seconds",
                            message.timerDurationSeconds?.let { JsonPrimitive(it) } ?: JsonNull
                        )
                    }).decodeAs<JsonObject>()
                } else {
                    val localPath = item.attachmentLocalPath ?: message.localAttachmentPath
                        ?: error("Local PDF file path is missing")
                    val localFile = java.io.File(localPath)
                    require(localFile.isFile && localFile.length() in 1..(15L * 1024L * 1024L)) {
                        "Queued PDF file is missing or exceeds 15 MB"
                    }
                    val objectPath = "${item.conversationId}/$owner/${message.id}.pdf"
                    val bytes = withContext(kotlinx.coroutines.Dispatchers.IO) { localFile.readBytes() }
                    client.storage.from("chat-attachments").upload(objectPath, bytes) {
                        upsert = true
                        contentType = io.ktor.http.ContentType.parse("application/pdf")
                    }
                    client.postgrest.rpc("chat_send_attachment", buildJsonObject {
                        put("p_conversation_id", item.conversationId)
                        put("p_body", message.body)
                        put("p_attachment_path", objectPath)
                        put("p_attachment_name", message.attachmentName ?: localFile.name)
                        put("p_attachment_size", bytes.size)
                        put("p_client_message_id", message.id)
                        put(
                            "p_timer_duration_seconds",
                            message.timerDurationSeconds?.let { JsonPrimitive(it) } ?: JsonNull
                        )
                    }).decodeAs<JsonObject>()
                    normalizedDao.updateAttachmentRemotePath(message.id, objectPath)
                }
                normalizedDao.updateQueueStatus(item.id, "SENT", item.retryCount, null)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                // The RPC may already have reached the server. Restore PENDING
                // so WorkManager can retry safely using the same client message ID.
                withContext(kotlinx.coroutines.NonCancellable) {
                    normalizedDao.updateQueueStatus(
                        item.id,
                        "PENDING",
                        item.retryCount,
                        "Delivery attempt cancelled"
                    )
                }
                throw cancelled
            } catch (error: Exception) {
                val messageText = error.message.orEmpty()
                if (messageText.contains("expired and cannot be resent", ignoreCase = true)) {
                    deleteLocalMessageIds(owner, item.conversationId, listOf(message.id))
                    continue
                }
                normalizedDao.updateQueueStatus(item.id, "PENDING", item.retryCount + 1, messageText.take(500))
                return false
            }
        }
        normalizedDao.putSyncState(ChatSyncStateEntity(
            stateKey = "$owner:sync", ownerUserId = owner,
            lastSuccessfulSyncAt = System.currentTimeMillis(), lastAttemptAt = System.currentTimeMillis(),
            cursor = "messages"
        ))
        return true
    }

    suspend fun sendPdfAttachment(
        conversationId: String,
        body: String,
        file: java.io.File,
        timerDurationSeconds: Int? = null
    ) {
        requireUser()
        val cleanBody = body.trim()
        require(cleanBody.length in 1..4000) { "Message must be 1-4000 characters" }
        require(timerDurationSeconds == null || timerDurationSeconds in 60..86_400) {
            "Message timer must be between 1 minute and 24 hours."
        }
        require(file.isFile && file.length() in 1..(15L * 1024L * 1024L)) {
            "PDF must be between 1 byte and 15 MB."
        }
        require(file.extension.equals("pdf", ignoreCase = true)) { "Only PDF attachments are supported." }
        val owner = currentUserId() ?: error("Authentication required")
        val messageId = UUID.randomUUID().toString()
        val fileName = file.name.take(180).ifBlank { "party-ledger-report.pdf" }
        val attachmentDirectory = java.io.File(appContext.filesDir, "chat_attachments").apply { mkdirs() }
        val localFile = java.io.File(attachmentDirectory, "$messageId.pdf")
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            file.copyTo(localFile, overwrite = false)
        }
        val size = localFile.length()
        val message = ChatMessage(
            id = messageId,
            senderId = owner,
            body = cleanBody,
            createdAt = Instant.now().toString(),
            attachmentName = fileName,
            attachmentSize = size,
            localAttachmentPath = localFile.absolutePath,
            timerDurationSeconds = timerDurationSeconds
        )
        val queueItem = ChatSyncQueueEntity(
            id = messageId,
            ownerUserId = owner,
            conversationId = conversationId,
            operation = "SEND_PDF_ATTACHMENT",
            payload = cacheJson.encodeToString(message),
            attachmentLocalPath = localFile.absolutePath,
            status = "PENDING",
            retryCount = 0,
            createdAt = System.currentTimeMillis()
        )
        try {
            normalizedDao.savePendingPdfMessage(
                ChatMessageEntity(
                    id = messageId, ownerUserId = owner, conversationId = conversationId,
                    senderId = owner, body = cleanBody, createdAt = message.createdAt,
                    timerDurationSeconds = timerDurationSeconds
                ),
                ChatAttachmentEntity(
                    messageId = messageId,
                    ownerUserId = owner,
                    conversationId = conversationId,
                    remotePath = "",
                    displayName = fileName,
                    sizeBytes = size,
                    mimeType = "application/pdf",
                    localFilePath = localFile.absolutePath,
                    isDownloaded = true
                ),
                queueItem
            )
        } catch (error: Exception) {
            localFile.delete()
            throw error
        }
        schedulePendingMessageSync(owner)
    }

    suspend fun editMessage(conversationId: String, messageId: String, body: String) {
        requireUser()
        val clean = body.trim()
        require(clean.length in 1..4000) { "Message must be 1-4000 characters" }
        val owner = currentUserId() ?: error("Authentication required")
        val pending = normalizedDao.queueItem(messageId)
        if (pending != null && pending.ownerUserId == owner && pending.conversationId == conversationId && pending.status == "PENDING") {
            val queued = cacheJson.decodeFromString<ChatMessage>(pending.payload)
            normalizedDao.updateQueuePayload(messageId, cacheJson.encodeToString(queued.copy(body = clean)))
        } else {
            client.postgrest.rpc("chat_edit_message", buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_message_id", messageId)
                put("p_body", clean)
            }).decodeAs<Boolean>()
        }
        val updated = cachedMessages(conversationId).map {
            if (it.id == messageId) it.copy(body = clean, isEdited = pending == null) else it
        }
        saveMessagesCache(owner, conversationId, updated)
    }

    private suspend fun removeLocalAttachmentCopies(owner: String, conversationId: String, messageIds: List<String>) {
        if (messageIds.isEmpty()) return
        val root = java.io.File(appContext.filesDir, "chat_attachments").canonicalFile
        val paths = normalizedDao.attachments(owner, conversationId)
            .filter { it.messageId in messageIds }
            .mapNotNull { it.localFilePath }
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            paths.forEach { path ->
                runCatching {
                    val file = java.io.File(path).canonicalFile
                    if (file.path.startsWith(root.path + java.io.File.separator)) file.delete()
                }
            }
        }
    }

    suspend fun deleteMessagesForMe(conversationId: String, messageIds: List<String>) {
        requireUser()
        if (messageIds.isEmpty()) return
        val owner = currentUserId() ?: error("Authentication required")
        val pending = normalizedDao.pendingQueue(owner).filter {
            it.conversationId == conversationId && it.id in messageIds && it.status == "PENDING"
        }
        pending.forEach { normalizedDao.updateQueueStatus(it.id, "CANCELLED", it.retryCount, "Message deleted locally") }
        val serverIds = messageIds - pending.map { it.id }.toSet()
        if (serverIds.isNotEmpty()) {
            client.postgrest.rpc("chat_delete_messages_for_me", buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_message_ids", kotlinx.serialization.json.buildJsonArray {
                    serverIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                })
            }).decodeAs<Boolean>()
        }
        val updated = cachedMessages(conversationId).filterNot { it.id in messageIds }
        saveMessagesCache(owner, conversationId, updated)
        removeLocalAttachmentCopies(owner, conversationId, messageIds)
        normalizedDao.deleteMessagesByIds(owner, conversationId, messageIds)
        normalizedDao.deleteAttachmentsByIds(owner, conversationId, messageIds)
    }

    suspend fun deleteMessagesForEveryone(conversationId: String, messageIds: List<String>) {
        requireUser()
        if (messageIds.isEmpty()) return
        val owner = currentUserId() ?: error("Authentication required")
        val pending = normalizedDao.pendingQueue(owner).filter {
            it.conversationId == conversationId && it.id in messageIds && it.status == "PENDING"
        }
        pending.forEach { normalizedDao.updateQueueStatus(it.id, "CANCELLED", it.retryCount, "Message deleted before sending") }
        val serverIds = messageIds - pending.map { it.id }.toSet()
        if (serverIds.isNotEmpty()) {
            client.postgrest.rpc("chat_delete_messages_for_everyone", buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_message_ids", kotlinx.serialization.json.buildJsonArray {
                    serverIds.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
                })
            }).decodeAs<Boolean>()
        }
        val pendingIds = pending.map { it.id }.toSet()
        val updated = cachedMessages(conversationId).mapNotNull { message ->
            when {
                message.id in pendingIds -> null
                message.id in messageIds -> message.copy(
                    body = "This message was deleted", attachmentPath = null, attachmentName = null,
                    attachmentSize = null, localAttachmentPath = null, isDeleted = true
                )
                else -> message
            }
        }
        saveMessagesCache(owner, conversationId, updated)
        removeLocalAttachmentCopies(owner, conversationId, messageIds)
        if (pending.isNotEmpty()) {
            normalizedDao.deleteMessagesByIds(owner, conversationId, pending.map { it.id })
        }
        normalizedDao.deleteAttachmentsByIds(owner, conversationId, messageIds)
    }

    suspend fun forwardMessages(sourceConversationId: String, targetConversationId: String, selectedMessages: List<ChatMessage>) {
        requireUser()
        // Keep source chronology regardless of the order in which messages were selected.
        selectedMessages.sortedWith(compareBy<ChatMessage> { it.createdAt }.thenBy { it.id }).forEach { message ->
            require(!message.isDeleted) { "Deleted messages cannot be forwarded." }
            val forwardedBody = if (message.body.isBlank()) "Forwarded attachment" else "Forwarded:\n${message.body}"
            val remotePath = message.attachmentPath.orEmpty()
            if (remotePath.isNotBlank() || !message.localAttachmentPath.isNullOrBlank()) {
                val local = message.localAttachmentPath?.let { java.io.File(it) }?.takeIf { it.isFile }
                    ?: downloadPdfAttachment(
                        // The source conversation is resolved by the caller through the message cache.
                        sourceConversationId,
                        message.id
                    )
                sendPdfAttachment(targetConversationId, forwardedBody, local)
            } else {
                send(targetConversationId, forwardedBody)
            }
        }
    }

    suspend fun disappearingDuration(conversationId: String): Pair<String, Boolean> {
        requireUser()
        val result = client.postgrest.rpc(
            "chat_get_disappearing_duration",
            buildJsonObject { put("p_conversation_id", conversationId) }
        ).decodeAs<JsonObject>()
        val duration = result["duration"]?.jsonPrimitive?.contentOrNull ?: "2_years"
        val canChange = result["can_change"]?.jsonPrimitive?.contentOrNull
            ?.toBooleanStrictOrNull() ?: false
        return duration to canChange
    }

    suspend fun setDisappearingDuration(conversationId: String, duration: String) {
        requireUser()
        require(duration in setOf("24_hours", "7_days", "90_days", "2_years")) {
            "Invalid disappearing-message duration."
        }
        client.postgrest.rpc(
            "chat_set_disappearing_duration",
            buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_duration", duration)
            }
        ).decodeAs<Boolean>()
    }

    suspend fun signedPdfUrl(attachmentPath: String): String {
        requireUser()
        require(!attachmentPath.startsWith("/")) { "Invalid attachment path." }
        return client.storage.from("chat-attachments").createSignedUrl(attachmentPath, 60.seconds)
    }

    suspend fun downloadPdfAttachment(conversationId: String, messageId: String): java.io.File {
        requireUser()
        val owner = currentUserId() ?: error("Authentication required")
        val attachment = normalizedDao.attachment(owner, messageId)
            ?: error("PDF attachment details are not available. Refresh this chat while online.")
        require(attachment.conversationId == conversationId) { "Attachment does not belong to this chat." }
        val remotePath = attachment.remotePath
        require(remotePath.isNotBlank() && !remotePath.startsWith("/") && !remotePath.split('/').contains("..")) {
            "This PDF has not been uploaded to cloud yet."
        }
        val directory = java.io.File(appContext.filesDir, "chat_attachments").apply { mkdirs() }
        val destination = java.io.File(directory, "$messageId.pdf")
        if (destination.isFile && destination.length() > 0L) {
            normalizedDao.updateAttachmentLocalState(owner, messageId, destination.absolutePath, true, null)
            return destination
        }
        val bytes = withContext(kotlinx.coroutines.Dispatchers.IO) {
            client.storage.from("chat-attachments").downloadAuthenticated(remotePath)
        }
        require(bytes.size in 1..(15 * 1024 * 1024)) { "Downloaded PDF is empty or exceeds 15 MB." }
        require(bytes.size >= 5 && String(bytes, 0, 5, Charsets.US_ASCII) == "%PDF-") { "The downloaded file is not a valid PDF." }
        val temporary = java.io.File(directory, "$messageId.pdf.download")
        try {
            withContext(kotlinx.coroutines.Dispatchers.IO) { temporary.writeBytes(bytes) }
            if (destination.exists()) destination.delete()
            check(temporary.renameTo(destination)) { "Could not save PDF to local storage." }
            normalizedDao.updateAttachmentLocalState(owner, messageId, destination.absolutePath, true, null)
            return destination
        } catch (error: Exception) {
            temporary.delete()
            destination.delete()
            throw error
        }
    }

    suspend fun deleteLocalPdfAttachment(conversationId: String, messageId: String) {
        requireUser()
        val owner = currentUserId() ?: error("Authentication required")
        val attachment = normalizedDao.attachment(owner, messageId)
            ?: error("PDF attachment details are not available.")
        require(attachment.conversationId == conversationId) { "Attachment does not belong to this chat." }
        val uploadQueueItem = normalizedDao.queueItem(messageId)
        check(attachment.remotePath.isNotBlank() || uploadQueueItem?.status == "SENT") {
            "This PDF is waiting to upload. Its local copy cannot be deleted yet."
        }
        val directory = java.io.File(appContext.filesDir, "chat_attachments").canonicalFile
        val localPath = attachment.localFilePath
        if (!localPath.isNullOrBlank()) {
            val file = java.io.File(localPath).canonicalFile
            check(file.path.startsWith(directory.path + java.io.File.separator)) { "Invalid local attachment path." }
            withContext(kotlinx.coroutines.Dispatchers.IO) { file.delete() }
        }
        normalizedDao.updateAttachmentLocalState(owner, messageId, null, false, System.currentTimeMillis())
    }


    private suspend fun clearLocalConversationData(conversationId: String, removeConversation: Boolean) {
        val owner = currentUserId() ?: return
        val attachmentRows = normalizedDao.attachments(owner, conversationId)
        val queueRows = normalizedDao.conversationQueue(owner, conversationId)
        val attachmentDirectory = java.io.File(appContext.filesDir, "chat_attachments").canonicalFile

        val localPaths = buildSet {
            attachmentRows.mapNotNullTo(this) { it.localFilePath }
            queueRows.mapNotNullTo(this) { it.attachmentLocalPath }
            queueRows.forEach { queue ->
                runCatching { cacheJson.decodeFromString<ChatMessage>(queue.payload).localAttachmentPath }
                    .getOrNull()?.let { add(it) }
            }
        }
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            localPaths.forEach { path ->
                runCatching {
                    val file = java.io.File(path).canonicalFile
                    if (file.path.startsWith(attachmentDirectory.path + java.io.File.separator)) file.delete()
                }
            }
        }

        normalizedDao.deleteConversationMessages(owner, conversationId)
        normalizedDao.deleteConversationAttachments(owner, conversationId)
        normalizedDao.deleteConversationQueue(owner, conversationId)
        if (removeConversation) {
            normalizedDao.deleteConversation(owner, conversationId)
        } else {
            normalizedDao.clearConversationPreview(owner, conversationId, Instant.now().toString())
        }

        cachePrefs.edit().remove(messagesCacheKey(owner, conversationId)).apply()
        runCatching { localCacheDao.delete(localKey(owner, "messages", conversationId)) }
        runCatching { localCacheDao.delete(receiptsCacheKey(owner, conversationId)) }
        runCatching { localCacheDao.delete(reactionsCacheKey(owner, conversationId)) }

        val currentInbox = cachedInbox()
        val updatedInbox = if (removeConversation) {
            currentInbox.filterNot { it.id == conversationId }
        } else {
            currentInbox.map { item ->
                if (item.id == conversationId) item.copy(lastMessage = "", updatedAt = Instant.now().toString()) else item
            }
        }
        saveInboxCache(owner, updatedInbox)
    }

    suspend fun clearChat(conversationId: String) {
        requireUser()
        client.postgrest.rpc("chat_clear_conversation", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<Boolean>()
        clearLocalConversationData(conversationId, removeConversation = false)
    }

    /** Removes only the Chat Contacts entry; the direct conversation and history remain intact. */
    suspend fun removeChatContact(userId: String) {
        requireUser()
        client.postgrest.rpc("chat_remove_contact", buildJsonObject {
            put("p_user_id", userId)
        }).decodeAs<Boolean>()
    }

    suspend fun deleteContact(conversationId: String) {
        requireUser()
        client.postgrest.rpc("chat_delete_contact", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<Boolean>()
        clearLocalConversationData(conversationId, removeConversation = true)
    }

    /** Hides and clears this chat only for the current user, preserving the saved contact. */
    suspend fun deleteChat(conversationId: String) {
        requireUser()
        client.postgrest.rpc("chat_delete_chat", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<Boolean>()
        clearLocalConversationData(conversationId, removeConversation = true)
    }

    suspend fun renameGroup(conversationId: String, name: String) {
        requireUser()
        client.postgrest.rpc("chat_rename_group", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_name", name.trim())
        }).decodeAs<Boolean>()
    }

    suspend fun deleteGroup(conversationId: String) {
        requireUser()
        client.postgrest.rpc("chat_delete_group", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<Boolean>()
        clearLocalConversationData(conversationId, removeConversation = true)
    }

    suspend fun acceptRequest(conversationId: String) {
        requireUser(); client.postgrest.rpc("chat_accept_request", buildJsonObject { put("p_conversation_id", conversationId) }).decodeAs<Boolean>()
    }

    suspend fun declineRequest(conversationId: String) {
        requireUser(); client.postgrest.rpc("chat_decline_request", buildJsonObject { put("p_conversation_id", conversationId) }).decodeAs<Boolean>()
    }

    suspend fun blockConversation(conversationId: String) {
        requireUser()
        val peer = client.postgrest.rpc("chat_get_direct_peer", buildJsonObject { put("p_conversation_id", conversationId) }).decodeAs<JsonObject>().str("user_id")
        check(peer.isNotBlank()) { "Unable to identify the other participant." }
        client.postgrest.rpc("chat_block_user", buildJsonObject { put("p_user_id", peer) }).decodeAs<Boolean>()
    }

    suspend fun blockedUsers(): List<ChatPerson> {
        requireUser()
        return client.postgrest.rpc("chat_get_blocked_users", buildJsonObject {}).decodeAs<JsonArray>().map { e ->
            val j=e.jsonObject; ChatPerson(j.str("user_id"),j.str("email"),j.str("display_name"))
        }
    }

    suspend fun unblockUser(userId: String) {
        requireUser(); client.postgrest.rpc("chat_unblock_user", buildJsonObject { put("p_user_id", userId) }).decodeAs<Boolean>()
    }

    suspend fun markMessageDelivered(conversationId: String, messageId: String): Boolean {
        requireUser()
        return client.postgrest.rpc("chat_mark_message_delivered", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_message_id", messageId)
        }).decodeAs<Boolean>()
    }

    suspend fun markConversationRead(conversationId: String) {
        requireUser()
        client.postgrest.rpc("chat_mark_conversation_read", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<Boolean>()
    }

    suspend fun messageReceipts(conversationId: String): Map<String, ChatMessageReceiptStatus> {
        requireUser()
        val rows = client.postgrest.rpc("chat_get_message_receipts", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<JsonArray>()
        return rows.mapNotNull { element ->
            val row = element.jsonObject
            val messageId = row["message_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            ChatMessageReceiptStatus(
                recipientCount = row["recipient_count"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                deliveredCount = row["delivered_count"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                readCount = row["read_count"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
            ).let { messageId to it }
        }.toMap()
    }

    suspend fun peerHasReadLatest(conversationId: String): Boolean {
        requireUser()
        val j = client.postgrest.rpc("chat_get_peer_read_status", buildJsonObject { put("p_conversation_id", conversationId) }).decodeAs<JsonObject>()
        return j["peer_has_read_latest"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
    }

    /** App-wide foreground heartbeat; invoked by MainActivity, not only ChatScreen. */
    suspend fun setAppPresence(isOnline: Boolean) {
        requireUser()
        client.postgrest.rpc("chat_set_app_presence", buildJsonObject {
            put("p_is_online", isOnline)
        }).decodeAs<Boolean>()
    }

    suspend fun setTyping(conversationId: String, isTyping: Boolean) {
        requireUser()
        client.postgrest.rpc("chat_set_typing", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_is_typing", isTyping)
        }).decodeAs<Boolean>()
    }

    /** Only other accepted members of this conversation are returned by the server. */
    suspend fun conversationStatus(conversationId: String): ChatConversationStatus {
        requireUser()
        val result = client.postgrest.rpc("chat_get_conversation_status", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<JsonObject>()

        val members = (result["members"] as? JsonArray).orEmpty().mapNotNull { item ->
            val value = item.jsonObject
            val userId = value.str("user_id")
            if (userId.isBlank()) null else ChatPresenceMember(
                userId = userId,
                displayName = value.str("display_name").ifBlank { "Ledger user" },
                isOnline = value["is_online"]?.jsonPrimitive?.contentOrNull
                    ?.toBooleanStrictOrNull() ?: false,
                lastSeenAt = value.str("last_seen_at")
            )
        }
        val typingUsers = (result["typing"] as? JsonArray).orEmpty().mapNotNull { item ->
            item.jsonObject.str("display_name").takeIf { it.isNotBlank() }
        }
        return ChatConversationStatus(members, typingUsers)
    }

    suspend fun cachedGroupDetails(conversationId: String): ChatGroupDetails? {
        val owner = currentUserId() ?: return null
        val raw = readLocal(localKey(owner, "group_details", conversationId)) ?: return null
        return runCatching { cacheJson.decodeFromString<ChatGroupDetails>(raw) }.getOrNull()
    }

    private suspend fun saveGroupDetailsCache(details: ChatGroupDetails) {
        val owner = currentUserId() ?: return
        writeLocal(
            localKey(owner, "group_details", details.conversationId),
            cacheJson.encodeToString(details)
        )
    }

    /** Updates group-photo metadata locally for immediate offline rendering. */
    suspend fun cacheGroupAvatar(conversationId: String, avatarUrl: String) {
        val owner = currentUserId() ?: return
        cachedGroupDetails(conversationId)?.let { details ->
            saveGroupDetailsCache(details.copy(avatarUrl = avatarUrl))
        }
        val raw = readLocal(localKey(owner, "inbox"))
            ?: cachePrefs.getString(inboxCacheKey(owner), null)
            ?: return
        val cachedInbox = runCatching {
            cacheJson.decodeFromString<List<ChatConversation>>(raw)
        }.getOrDefault(emptyList())
        saveInboxCache(owner, cachedInbox.map { item ->
            if (item.id == conversationId) item.copy(avatarUrl = avatarUrl) else item
        })
    }

    suspend fun groupDetails(conversationId: String): ChatGroupDetails {
        requireUser()
        val j = client.postgrest.rpc("chat_get_group_details", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<JsonObject>()
        val members = (j["members"] as? JsonArray).orEmpty().map { item ->
            val m = item.jsonObject
            ChatGroupMember(
                userId = m.str("user_id"),
                email = m.str("email"),
                displayName = m.str("display_name"),
                status = m.str("membership_status"),
                isOwner = m["is_owner"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
            )
        }
        val memberProfiles = runCatching { userProfiles(members.map { it.userId }) }.getOrDefault(emptyMap())
        val membersWithAvatars = members.map { it.copy(avatarUrl = memberProfiles[it.userId]?.avatarUrl.orEmpty()) }
        val details = ChatGroupDetails(
            conversationId = j.str("conversation_id"),
            title = j.str("title"),
            ownerId = j.str("owner_id"),
            currentUserId = j.str("current_user_id"),
            members = membersWithAvatars,
            avatarUrl = j.str("avatar_url")
        )
        saveGroupDetailsCache(details)
        return details
    }

    suspend fun addGroupMembers(conversationId: String, memberIds: List<String>) {
        requireUser()
        client.postgrest.rpc("chat_add_group_members", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_member_ids", JsonArray(memberIds.distinct().map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }).decodeAs<Boolean>()
    }

    suspend fun removeGroupMember(conversationId: String, userId: String) {
        requireUser()
        client.postgrest.rpc("chat_remove_group_member", buildJsonObject {
            put("p_conversation_id", conversationId); put("p_user_id", userId)
        }).decodeAs<Boolean>()
    }

    suspend fun leaveGroup(conversationId: String) {
        requireUser()
        client.postgrest.rpc("chat_leave_group", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<Boolean>()
    }

    /** Emits on INSERTs visible under chat_messages SELECT RLS; channel is removed on cancellation. */
    suspend fun messageReactions(conversationId: String): List<ChatMessageReaction> {
        requireUser()
        val rows = client.postgrest.rpc("chat_get_message_reactions", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<JsonArray>()
        return rows.map { element ->
            val row = element.jsonObject
            ChatMessageReaction(
                messageId = row.str("message_id"),
                userId = row.str("user_id"),
                emoji = row.str("emoji")
            )
        }
    }

    suspend fun toggleMessageReaction(conversationId: String, messageId: String, emoji: String) {
        requireUser()
        client.postgrest.rpc("chat_toggle_message_reaction", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_message_id", messageId)
            put("p_emoji", emoji)
        }).decodeAs<Boolean>()
    }

    fun observeConversationReactions(conversationId: String): Flow<Unit> = flow {
        requireUser()
        val channel = client.channel("chat-reactions-$conversationId")
        val inserts = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "chat_message_reactions"
        }
        val updates = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
            table = "chat_message_reactions"
        }
        val deletes = channel.postgresChangeFlow<PostgresAction.Delete>(schema = "public") {
            table = "chat_message_reactions"
        }
        try {
            channel.subscribe(blockUntilSubscribed = true)
            kotlinx.coroutines.flow.merge(
                inserts.map { Unit },
                updates.map { Unit },
                deletes.map { Unit }
            ).collect {
                emit(Unit)
            }
        } finally {
            client.realtime.removeChannel(channel)
        }
    }

    fun observeConversationMessages(conversationId: String): Flow<Unit> = flow {
        requireUser()
        val channel = client.channel("chat-messages-$conversationId")
        val changes = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "chat_messages"
        }
        try {
            channel.subscribe(blockUntilSubscribed = true)
            changes.collect { action ->
                // Keep this conversation's UI isolated even though this SDK listener
                // subscribes at table level. RLS remains the server-side access boundary.
                val changedConversationId = action.record["conversation_id"]
                    ?.jsonPrimitive?.contentOrNull
                if (changedConversationId == conversationId) emit(Unit)
            }
        } finally {
            client.realtime.removeChannel(channel)
        }
    }

    /** Inbox-level listener. RLS limits events to rows the signed-in user may read. */
    fun observeInboxMessageInserts(): Flow<Unit> = flow {
        requireUser()
        val channel = client.channel("chat-inbox-messages-${currentUserId() ?: "anonymous"}")
        val changes = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
            table = "chat_messages"
        }
        try {
            channel.subscribe(blockUntilSubscribed = true)
            changes.collect { emit(Unit) }
        } finally {
            client.realtime.removeChannel(channel)
        }
    }

    suspend fun transferGroupOwnership(conversationId: String, newOwnerId: String) {
        requireUser()
        client.postgrest.rpc("chat_transfer_group_ownership", buildJsonObject {
            put("p_conversation_id", conversationId); put("p_new_owner_id", newOwnerId)
        }).decodeAs<Boolean>()
    }

    suspend fun setCategory(conversationId: String, category: String) {
        requireUser()
        client.postgrest.rpc("chat_set_category", buildJsonObject {
            put("p_conversation_id", conversationId); put("p_category", category.lowercase())
        }).decodeAs<Boolean>()
    }

    private fun JsonObject.str(key: String): String = this[key]?.jsonPrimitive?.contentOrNull ?: ""
    private fun JsonObject.bool(key: String): Boolean = this[key]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
}
