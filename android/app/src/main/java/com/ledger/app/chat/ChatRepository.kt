package com.ledger.app.chat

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
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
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
    val isBlockedByPeer: Boolean = false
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
    val about: String
)

@Serializable
data class ChatMessage(
    val id: String,
    val senderId: String,
    val body: String,
    val createdAt: String,
    val attachmentPath: String? = null,
    val attachmentName: String? = null,
    val attachmentSize: Long? = null
)

data class ChatGroupMember(
    val userId: String,
    val email: String,
    val displayName: String,
    val status: String,
    val isOwner: Boolean,
    val avatarUrl: String = ""
)

data class ChatGroupDetails(
    val conversationId: String,
    val title: String,
    val ownerId: String,
    val currentUserId: String,
    val members: List<ChatGroupMember>
) {
    val isOwner: Boolean get() = ownerId == currentUserId
}

class ChatRepository(context: Context) {
    private val appContext = context.applicationContext
    private val client = CloudSupabaseClient.client
    private val cachePrefs = context.applicationContext.getSharedPreferences("ledger_chat_local_cache", MODE_PRIVATE)
    private val cacheJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val localCacheDao = LedgerDatabaseProvider.get(appContext).chatLocalCacheDao()
    private fun localKey(userId: String, kind: String, itemId: String = "") = "${userId}_${kind}_${itemId}"
    private suspend fun readLocal(key: String): String? = runCatching { localCacheDao.get(key) }.getOrNull()
    private suspend fun writeLocal(key: String, payload: String) { runCatching { localCacheDao.put(ChatLocalCacheEntity(key, payload, System.currentTimeMillis())) } }

    private fun inboxCacheKey(userId: String) = "inbox_$userId"
    private fun messagesCacheKey(userId: String, conversationId: String) = "messages_${userId}_$conversationId"

    suspend fun cachedInbox(): List<ChatConversation> {
        val userId = currentUserId() ?: return emptyList()
        val key = localKey(userId, "inbox")
        val roomRaw = readLocal(key)
        val legacyRaw = cachePrefs.getString(inboxCacheKey(userId), null)
        val raw = roomRaw ?: legacyRaw ?: return emptyList()
        val items = runCatching { cacheJson.decodeFromString<List<ChatConversation>>(raw) }.getOrDefault(emptyList())
        if (roomRaw == null && items.isNotEmpty()) writeLocal(key, raw)
        return items
    }

    suspend fun cachedMessages(conversationId: String): List<ChatMessage> {
        val userId = currentUserId() ?: return emptyList()
        val key = localKey(userId, "messages", conversationId)
        val roomRaw = readLocal(key)
        val legacyRaw = cachePrefs.getString(messagesCacheKey(userId, conversationId), null)
        val raw = roomRaw ?: legacyRaw ?: return emptyList()
        val items = runCatching { cacheJson.decodeFromString<List<ChatMessage>>(raw) }.getOrDefault(emptyList())
        if (roomRaw == null && items.isNotEmpty()) writeLocal(key, raw)
        return items
    }

    suspend fun cachedContacts(): List<ChatLinkedContact> {
        val userId = currentUserId() ?: return emptyList()
        val raw = readLocal(localKey(userId, "contacts")) ?: return emptyList()
        return runCatching { cacheJson.decodeFromString<List<ChatLinkedContact>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun cachedProfile(userId: String): ChatUserProfile? {
        val owner = currentUserId() ?: return null
        val raw = readLocal(localKey(owner, "profile", userId)) ?: return null
        return runCatching { cacheJson.decodeFromString<ChatUserProfile>(raw) }.getOrNull()
    }

    private suspend fun saveInboxCache(userId: String, items: List<ChatConversation>) {
        val raw = cacheJson.encodeToString(items)
        cachePrefs.edit().putString(inboxCacheKey(userId), raw).apply()
        writeLocal(localKey(userId, "inbox"), raw)
    }

    private suspend fun saveMessagesCache(userId: String, conversationId: String, items: List<ChatMessage>) {
        val raw = cacheJson.encodeToString(items)
        cachePrefs.edit().putString(messagesCacheKey(userId, conversationId), raw).apply()
        writeLocal(localKey(userId, "messages", conversationId), raw)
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

    private suspend fun requireUser() {
        if (client.auth.currentUserOrNull() == null) client.auth.loadFromStorage()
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
                j.str("peer_user_id"), j.bool("is_blocked_by_me"), j.bool("is_blocked_by_peer"))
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
        currentUserId()?.let { writeLocal(localKey(it, "profile", profile.userId), cacheJson.encodeToString(profile)) }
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
    }

    suspend fun uploadMyAvatar(uri: Uri): String {
        requireUser()
        val userId = currentUserId() ?: error("Ledger Online account is not connected.")
        val bytes = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Selected photo could not be opened.")
        require(bytes.isNotEmpty() && bytes.size <= 8 * 1024 * 1024) { "Choose an image smaller than 8 MB." }
        val mime = appContext.contentResolver.getType(uri).orEmpty().lowercase()
        require(mime in setOf("image/jpeg", "image/png", "image/webp")) { "Choose a JPG, PNG or WebP image." }
        val extension = when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> "jpg"
        }
        val path = "$userId/avatar-${System.currentTimeMillis()}.$extension"
        client.storage.from("chat-avatars").upload(path, bytes) {
            upsert = false
            contentType = io.ktor.http.ContentType.parse(mime)
        }
        return client.storage.from("chat-avatars").publicUrl(path)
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
    suspend fun userProfiles(userIds: List<String>): Map<String, ChatUserProfile> {
        requireUser()
        val ids = userIds.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return emptyMap()
        val rows = client.postgrest.rpc("chat_get_user_profiles", buildJsonObject {
            put("p_user_ids", JsonArray(ids.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }).decodeAs<JsonArray>()
        val result = rows.mapNotNull { element ->
            val row = element.jsonObject
            val id = row.str("user_id")
            if (id.isBlank()) null else id to ChatUserProfile(
                userId = id,
                email = row.str("email"),
                name = row.str("name"),
                avatarUrl = row.str("avatar_url"),
                status = row.str("status"),
                about = row.str("about")
            )
        }.toMap()
        val owner = currentUserId()
        if (owner != null) result.values.forEach { profile ->
            writeLocal(localKey(owner, "profile", profile.userId), cacheJson.encodeToString(profile))
        }
        return result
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
        currentUserId()?.let { writeLocal(localKey(it, "contacts"), cacheJson.encodeToString(enriched)) }
        return enriched
    }

    /** Saves a private contact label visible only to the signed-in account. */
    suspend fun setContactName(userId: String, name: String) {
        requireUser()
        client.postgrest.rpc("chat_set_contact_name", buildJsonObject {
            put("p_user_id", userId)
            put("p_name", name.trim())
        }).decodeAs<Boolean>()
    }

    /** Adds/restores this person in the current user's Chat Contacts without changing their name. */
    suspend fun saveContact(userId: String) {
        requireUser()
        require(userId.isNotBlank()) { "Contact details are unavailable. Refresh the inbox." }
        client.postgrest.rpc("chat_restore_contact", buildJsonObject {
            put("p_user_id", userId)
        }).decodeAs<Boolean>()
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

    suspend fun createGroup(name: String, memberIds: List<String>): String {
        requireUser()
        val j = client.postgrest.rpc("chat_create_group", buildJsonObject {
            put("p_name", name.trim())
            put("p_member_ids", JsonArray(memberIds.distinct().map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }).decodeAs<JsonObject>()
        return j.str("conversation_id")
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
                    attachmentSize = j["attachment_size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                )
            }
        currentUserId()?.let { saveMessagesCache(it, conversationId, items) }
        return items
    }

    suspend fun send(conversationId: String, body: String) {
        requireUser()
        client.postgrest.rpc("chat_send_message", buildJsonObject {
            put("p_conversation_id", conversationId); put("p_body", body.trim())
        }).decodeAs<JsonObject>()
    }

    suspend fun sendPdfAttachment(conversationId: String, body: String, file: java.io.File) {
        requireUser()
        require(file.isFile && file.length() in 1..(15L * 1024L * 1024L)) {
            "PDF must be between 1 byte and 15 MB."
        }
        require(file.extension.equals("pdf", ignoreCase = true)) { "Only PDF attachments are supported." }
        val userId = currentUserId() ?: error("Authentication required")
        val fileName = file.name.take(180).ifBlank { "party-ledger-report.pdf" }
        val objectPath = "$conversationId/$userId/${java.util.UUID.randomUUID()}.pdf"
        val bytes = withContext(kotlinx.coroutines.Dispatchers.IO) { file.readBytes() }

        client.storage.from("chat-attachments").upload(objectPath, bytes) {
            upsert = false
            contentType = io.ktor.http.ContentType.parse("application/pdf")
        }

        try {
            client.postgrest.rpc("chat_send_attachment", buildJsonObject {
                put("p_conversation_id", conversationId)
                put("p_body", body.trim())
                put("p_attachment_path", objectPath)
                put("p_attachment_name", fileName)
                put("p_attachment_size", bytes.size)
            }).decodeAs<JsonObject>()
        } catch (error: Exception) {
            runCatching { client.storage.from("chat-attachments").delete(objectPath) }
            throw error
        }
    }

    suspend fun signedPdfUrl(attachmentPath: String): String {
        requireUser()
        require(!attachmentPath.startsWith("/")) { "Invalid attachment path." }
        return client.storage.from("chat-attachments").createSignedUrl(attachmentPath, 60.seconds)
    }


    suspend fun clearChat(conversationId: String) {
        requireUser()
        client.postgrest.rpc("chat_clear_conversation", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<Boolean>()
        clearMessagesCache(conversationId)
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
        removeConversationFromCache(conversationId)
    }

    /** Hides and clears this chat only for the current user, preserving the saved contact. */
    suspend fun deleteChat(conversationId: String) {
        requireUser()
        client.postgrest.rpc("chat_delete_chat", buildJsonObject {
            put("p_conversation_id", conversationId)
        }).decodeAs<Boolean>()
        removeConversationFromCache(conversationId)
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
        removeConversationFromCache(conversationId)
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

    suspend fun peerHasReadLatest(conversationId: String): Boolean {
        requireUser()
        val j = client.postgrest.rpc("chat_get_peer_read_status", buildJsonObject { put("p_conversation_id", conversationId) }).decodeAs<JsonObject>()
        return j["peer_has_read_latest"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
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
        return ChatGroupDetails(
            conversationId = j.str("conversation_id"),
            title = j.str("title"),
            ownerId = j.str("owner_id"),
            currentUserId = j.str("current_user_id"),
            members = membersWithAvatars
        )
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
