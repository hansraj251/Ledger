package com.ledger.app.chat

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import com.ledger.app.cloudgroup.CloudSupabaseClient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

data class ChatConversation(
    val id: String,
    val type: String,
    val title: String,
    val category: String,
    val requestStatus: String,
    val lastMessage: String,
    val updatedAt: String
)

data class ChatPerson(val userId: String, val email: String, val displayName: String)

data class ChatMessage(val id: String, val senderId: String, val body: String, val createdAt: String)

data class ChatGroupMember(
    val userId: String,
    val email: String,
    val displayName: String,
    val status: String,
    val isOwner: Boolean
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

class ChatRepository {
    private val client = CloudSupabaseClient.client

    private suspend fun requireUser() {
        if (client.auth.currentUserOrNull() == null) client.auth.loadFromStorage()
        check(client.auth.currentUserOrNull() != null) { "Connect your Ledger Online account to use Chat." }
    }

    fun currentUserId(): String? = client.auth.currentUserOrNull()?.id

    suspend fun inbox(): List<ChatConversation> {
        requireUser()
        val rows = client.postgrest.rpc("chat_get_inbox", buildJsonObject {}).decodeAs<JsonArray>()
        return rows.map { e ->
            val j = e.jsonObject
            ChatConversation(j.str("id"), j.str("type"), j.str("title"), j.str("category"),
                j.str("request_status"), j.str("last_message"), j.str("updated_at"))
        }
    }

    suspend fun searchUsers(email: String): List<ChatPerson> {
        requireUser()
        val rows = client.postgrest.rpc("chat_search_users", buildJsonObject {
            put("p_email", email.trim().lowercase())
        }).decodeAs<JsonArray>()
        return rows.map { e -> val j=e.jsonObject; ChatPerson(j.str("user_id"),j.str("email"),j.str("display_name")) }
    }

    /** Always resolves the server's membership state; never assumes a new search result is accepted. */
    suspend fun openDirect(userId: String): ChatConversation {
        requireUser()
        val result = client.postgrest.rpc("chat_open_direct", buildJsonObject { put("p_user_id", userId) }).decodeAs<JsonObject>()
        val id = result.str("conversation_id")
        return inbox().firstOrNull { it.id == id } ?: error("Chat request could not be found in your inbox. Refresh and try again.")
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
        return client.postgrest.rpc("chat_get_messages", buildJsonObject { put("p_conversation_id", conversationId) })
            .decodeAs<JsonArray>().map { e -> val j=e.jsonObject; ChatMessage(j.str("id"),j.str("sender_id"),j.str("body"),j.str("created_at")) }
    }

    suspend fun send(conversationId: String, body: String) {
        requireUser()
        client.postgrest.rpc("chat_send_message", buildJsonObject {
            put("p_conversation_id", conversationId); put("p_body", body.trim())
        }).decodeAs<JsonObject>()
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
        return ChatGroupDetails(
            conversationId = j.str("conversation_id"),
            title = j.str("title"),
            ownerId = j.str("owner_id"),
            currentUserId = j.str("current_user_id"),
            members = members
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
}
