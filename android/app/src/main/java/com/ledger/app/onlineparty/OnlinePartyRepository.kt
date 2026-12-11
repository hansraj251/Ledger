package com.ledger.app.onlineparty

import android.content.Context
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import com.ledger.app.cloudgroup.CloudSupabaseClient
import com.ledger.app.cloudgroup.CloudOnlineSession
import com.ledger.app.chat.ChatRepository
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

@Serializable
data class OnlinePartyConnection(
    val id: String,
    @SerialName("inviter_user_id") val inviterUserId: String,
    @SerialName("invitee_user_id") val inviteeUserId: String? = null,
    @SerialName("invitee_email") val inviteeEmail: String,
    val status: String,
    @SerialName("interest_timezone") val interestTimezone: String = "Asia/Kolkata",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("accepted_at") val acceptedAt: String? = null
)

@Serializable
data class OnlinePartyRequest(
    val id: String,
    @SerialName("connection_id") val connectionId: String,
    @SerialName("requester_id") val requesterId: String,
    @SerialName("request_type") val requestType: String,
    @SerialName("target_kind") val targetKind: String? = null,
    @SerialName("target_record_id") val targetRecordId: String? = null,
    @SerialName("proposed_data") val proposedData: kotlinx.serialization.json.JsonObject,
    val status: String,
    val revision: Int = 1,
    @SerialName("resulting_record_id") val resultingRecordId: String? = null,
    @SerialName("rejection_reason") val rejectionReason: String? = null,
    @SerialName("auto_approved") val autoApproved: Boolean = false,
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
data class OnlinePartyApproval(
    val id: String,
    @SerialName("request_id") val requestId: String,
    @SerialName("connection_id") val connectionId: String,
    @SerialName("approver_id") val approverId: String,
    @SerialName("approval_status") val approvalStatus: String,
    @SerialName("rejection_note") val rejectionNote: String? = null
)

@Serializable
data class OnlinePartyTransaction(
    val id: String,
    @SerialName("connection_id") val connectionId: String,
    @SerialName("created_by") val createdBy: String,
    val amount: Double,
    @SerialName("type_from_creator") val typeFromCreator: String,
    @SerialName("annual_interest_rate") val annualInterestRate: Double = 0.0,
    @SerialName("transaction_date_ms") val transactionDateMs: Long,
    val note: String = "",
    @SerialName("record_status") val recordStatus: String = "active"
)

@Serializable
data class OnlinePartySettlement(
    val id: String,
    @SerialName("connection_id") val connectionId: String,
    @SerialName("transaction_id") val transactionId: String,
    @SerialName("created_by") val createdBy: String,
    val amount: Double,
    @SerialName("settlement_date_ms") val settlementDateMs: Long,
    val note: String = "",
    @SerialName("record_status") val recordStatus: String = "active"
)

@Serializable
data class OnlinePartyInterestEntry(
    val id: String,
    @SerialName("connection_id") val connectionId: String,
    @SerialName("created_by") val createdBy: String,
    val amount: Double,
    @SerialName("type_from_creator") val typeFromCreator: String,
    @SerialName("transaction_date_ms") val transactionDateMs: Long,
    val note: String = "",
    @SerialName("record_status") val recordStatus: String = "active"
)

@Serializable
data class OnlinePartyInterestPosition(
    @SerialName("accrued_receivable") val accruedReceivable: Double = 0.0,
    @SerialName("accrued_payable") val accruedPayable: Double = 0.0,
    @SerialName("interest_you_got") val interestYouGot: Double = 0.0,
    @SerialName("interest_you_gave") val interestYouGave: Double = 0.0,
    @SerialName("remaining_receivable") val remainingReceivable: Double = 0.0,
    @SerialName("remaining_payable") val remainingPayable: Double = 0.0
)

@Serializable
data class OnlinePartyAutoApprovalPermission(
    val id: String,
    @SerialName("connection_id") val connectionId: String,
    @SerialName("requester_id") val requesterId: String,
    @SerialName("approver_id") val approverId: String,
    val status: String,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("decided_at") val decidedAt: String? = null,
    @SerialName("revoked_at") val revokedAt: String? = null
)

@Serializable
data class OnlinePartyLedgerData(
    val transactions: List<OnlinePartyTransaction>,
    val settlements: List<OnlinePartySettlement>,
    val interestEntries: List<OnlinePartyInterestEntry>,
    val requests: List<OnlinePartyRequest>,
    val approvals: List<OnlinePartyApproval>,
    val interestPosition: OnlinePartyInterestPosition,
    val autoApprovalPermissions: List<OnlinePartyAutoApprovalPermission> = emptyList()
)

@Serializable
data class OnlinePartyBalanceSummary(
    val status: String,
    val amount: Double
)

class OnlinePartyRepository(context: Context) {
    private val appContext = context.applicationContext
    private val client = CloudSupabaseClient.client
    private val prefs = appContext.getSharedPreferences("ledger_online_party_cache", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val chatRepository = ChatRepository(appContext)

    fun cachedConnections(userId: String): List<OnlinePartyConnection>? {
        val raw = prefs.getString("connections_$userId", null) ?: return null
        return runCatching { json.decodeFromString<List<OnlinePartyConnection>>(raw) }.getOrNull()
    }

    fun cacheConnections(userId: String, connections: List<OnlinePartyConnection>) {
        if (userId.isBlank()) return
        runCatching { prefs.edit().putString("connections_$userId", json.encodeToString(connections)).apply() }
    }

    fun cachedLedger(userId: String, connectionId: String): OnlinePartyLedgerData? {
        val raw = prefs.getString("ledger_${userId}_$connectionId", null) ?: return null
        return runCatching { json.decodeFromString<OnlinePartyLedgerData>(raw) }.getOrNull()
    }

    fun cacheLedger(userId: String, connectionId: String, ledger: OnlinePartyLedgerData) {
        if (userId.isBlank() || connectionId.isBlank()) return
        runCatching { prefs.edit().putString("ledger_${userId}_$connectionId", json.encodeToString(ledger)).apply() }
    }

    /** Reads the last calculated Home-card status and amount before network refresh. */
    fun cachedBalanceSummariesFromDisk(
        userId: String,
        connections: List<OnlinePartyConnection>
    ): Map<String, Pair<String, Double>> {
        if (userId.isBlank()) return emptyMap()
        val raw = prefs.getString("balance_summaries_$userId", null)
        val stored = raw?.let {
            runCatching {
                json.decodeFromString<Map<String, OnlinePartyBalanceSummary>>(it)
            }.getOrDefault(emptyMap())
        }.orEmpty()
        val acceptedIds = connections.asSequence()
            .filter { it.status == "accepted" }
            .map { it.id }
            .toSet()
        val result = stored.filterKeys { it in acceptedIds }
            .mapValues { (_, summary) -> summary.status to summary.amount }
            .toMutableMap()

        // Older app versions cached the ledger rows but not the derived Home summary.
        // Derive the missing summary from that local ledger so the first upgraded launch
        // can still paint the status immediately, before the remote refresh completes.
        (acceptedIds - result.keys).forEach { connectionId ->
            val cachedLedger = cachedLedger(userId, connectionId) ?: return@forEach
            result[connectionId] = calculateHomeBalanceSummary(userId, cachedLedger)
        }
        if (result.isNotEmpty()) cacheBalanceSummaries(userId, result)
        return result
    }

    private fun calculateHomeBalanceSummary(
        userId: String,
        ledger: OnlinePartyLedgerData
    ): Pair<String, Double> {
        val receivable = ledger.transactions.sumOf { transaction ->
            val direction = if (transaction.createdBy == userId) {
                transaction.typeFromCreator
            } else if (transaction.typeFromCreator == "GAVE") {
                "GOT"
            } else {
                "GAVE"
            }
            val settled = ledger.settlements.asSequence()
                .filter { it.transactionId == transaction.id }
                .sumOf { it.amount }
            if (direction == "GAVE") (transaction.amount - settled).coerceAtLeast(0.0) else 0.0
        }
        val payable = ledger.transactions.sumOf { transaction ->
            val direction = if (transaction.createdBy == userId) {
                transaction.typeFromCreator
            } else if (transaction.typeFromCreator == "GAVE") {
                "GOT"
            } else {
                "GAVE"
            }
            val settled = ledger.settlements.asSequence()
                .filter { it.transactionId == transaction.id }
                .sumOf { it.amount }
            if (direction == "GOT") (transaction.amount - settled).coerceAtLeast(0.0) else 0.0
        }
        val net = receivable - payable
        val status = when {
            net > 0.000001 -> "You will get"
            net < -0.000001 -> "You will give"
            else -> "Settled"
        }
        return status to kotlin.math.abs(net)
    }

    /** Persists status and amount together so Home never has to show a mixed cache state. */
    fun cacheBalanceSummaries(
        userId: String,
        balances: Map<String, Pair<String, Double>>
    ) {
        if (userId.isBlank()) return
        val summaries = balances.mapValues { (_, balance) ->
            OnlinePartyBalanceSummary(status = balance.first, amount = balance.second)
        }
        runCatching {
            prefs.edit()
                .putString("balance_summaries_$userId", json.encodeToString(summaries))
                .apply()
        }
    }

    private fun otherPartyUserIds(userId: String, connections: List<OnlinePartyConnection>): List<String> =
        connections.mapNotNull { connection ->
            when (userId) {
                connection.inviterUserId -> connection.inviteeUserId
                connection.inviteeUserId -> connection.inviterUserId
                else -> null
            }
        }.filter { it.isNotBlank() }.distinct()

    /** Synchronous persistent avatar URL cache used during the first Home composition. */
    fun cachedPartyAvatarUrlsFromDisk(
        userId: String,
        connections: List<OnlinePartyConnection>
    ): Map<String, String> {
        if (userId.isBlank()) return emptyMap()

        val raw = prefs.getString("party_avatars_$userId", null) ?: return emptyMap()
        val stored = runCatching {
            json.decodeFromString<Map<String, String>>(raw)
        }.getOrDefault(emptyMap())

        val allowedIds = otherPartyUserIds(userId, connections).toSet()
        return stored.filter { (id, url) ->
            id in allowedIds && url.isNotBlank()
        }
    }

    private fun cachePartyAvatarUrls(userId: String, avatars: Map<String, String>) {
        if (userId.isBlank() || avatars.isEmpty()) return

        val key = "party_avatars_$userId"
        val existing = prefs.getString(key, null)?.let {
            runCatching {
                json.decodeFromString<Map<String, String>>(it)
            }.getOrDefault(emptyMap())
        }.orEmpty()

        val merged = existing + avatars.filterValues { it.isNotBlank() }
        runCatching {
            prefs.edit().putString(key, json.encodeToString(merged)).apply()
        }
    }

    /** Synchronous persistent name cache used during the first Home composition. */
    fun cachedPartyNamesFromDisk(userId: String, connections: List<OnlinePartyConnection>): Map<String, String> {
        if (userId.isBlank()) return emptyMap()
        val raw = prefs.getString("party_names_$userId", null) ?: return emptyMap()
        val stored = runCatching { json.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())
        val allowedIds = otherPartyUserIds(userId, connections).toSet()
        return stored.filter { (id, name) -> id in allowedIds && name.isNotBlank() }
    }

    private fun cachePartyNames(userId: String, names: Map<String, String>) {
        if (userId.isBlank() || names.isEmpty()) return
        val key = "party_names_$userId"
        val existing = prefs.getString(key, null)?.let {
            runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrDefault(emptyMap())
        }.orEmpty()
        val merged = existing + names.filterValues { it.isNotBlank() }
        runCatching { prefs.edit().putString(key, json.encodeToString(merged)).apply() }
    }

    suspend fun cachedPartyNames(userId: String, connections: List<OnlinePartyConnection>): Map<String, String> {
        val ids = otherPartyUserIds(userId, connections)
        if (ids.isEmpty()) return emptyMap()
        val stored = cachedPartyNamesFromDisk(userId, connections)
        val chatCached = ids.mapNotNull { id -> chatRepository.cachedProfile(id)?.name
            ?.takeIf { it.isNotBlank() }?.let { id to it } }.toMap()
        val merged = stored + chatCached
        cachePartyNames(userId, merged)
        return merged
    }

    /** Returns the connected party's email from its authenticated public profile cache. */
    suspend fun cachedPartyEmail(
        userId: String,
        connection: OnlinePartyConnection
    ): String? {
        val otherUserId = otherPartyUserIds(userId, listOf(connection)).firstOrNull()
            ?: return null
        return chatRepository.cachedProfile(otherUserId)?.email
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    suspend fun refreshPartyProfiles(
        userId: String,
        connections: List<OnlinePartyConnection>
    ): Pair<Map<String, String>, Map<String, String>> {
        val ids = otherPartyUserIds(userId, connections)
        if (ids.isEmpty()) return emptyMap<String, String>() to emptyMap()

        val profiles = chatRepository.userProfiles(ids)

        val names = profiles.mapValues { it.value.name }
            .filterValues { it.isNotBlank() }

        val avatars = profiles.mapNotNull { (id, profile) ->
            profile.avatarUrl.takeIf { it.isNotBlank() }?.let { id to it }
        }.toMap()

        cachePartyNames(userId, names)
        cachePartyAvatarUrls(userId, avatars)
        return names to avatars
    }

    suspend fun refreshPartyNames(
        userId: String,
        connections: List<OnlinePartyConnection>
    ): Map<String, String> =
        refreshPartyProfiles(userId, connections).first

    /** Reads avatar URLs from persistent disk cache and the shared Chat profile cache. */
    suspend fun cachedPartyAvatarUrls(
        userId: String,
        connections: List<OnlinePartyConnection>
    ): Map<String, String> {
        val ids = otherPartyUserIds(userId, connections)
        if (ids.isEmpty()) return emptyMap()

        val stored = cachedPartyAvatarUrlsFromDisk(userId, connections)

        val chatCached = ids.mapNotNull { id ->
            chatRepository.cachedProfile(id)?.avatarUrl
                ?.takeIf { it.isNotBlank() }
                ?.let { id to it }
        }.toMap()

        val merged = stored + chatCached
        cachePartyAvatarUrls(userId, merged)
        return merged
    }

    /**
     * Wait for the app-wide Supabase session restoration. The shared Auth plugin
     * owns persistence and automatic refresh; repositories never reload storage.
     */
    suspend fun restoreAuthenticatedSession(): String {
        CloudOnlineSession.awaitInitialized()
        return client.auth.currentUserOrNull()?.id
            ?: error("Your Online Account session could not be restored. Please reconnect and try again.")
    }

    suspend fun currentUserId(): String = restoreAuthenticatedSession()

    suspend fun currentUserEmail(): String {
        restoreAuthenticatedSession()
        return client.auth.currentUserOrNull()?.email.orEmpty()
    }

    suspend fun loadConnections(): List<OnlinePartyConnection> {
        restoreAuthenticatedSession()
        return client.from("online_party_connections").select()
            .decodeList<OnlinePartyConnection>()
            .sortedByDescending { it.createdAt }
    }

    suspend fun sendInvitation(email: String): String =
        client.postgrest.rpc(
            "send_online_party_invitation",
            buildJsonObject { put("p_invitee_email", email.trim().lowercase()) }
        ).decodeAs<String>()

    suspend fun respondInvitation(connectionId: String, accept: Boolean): String =
        client.postgrest.rpc(
            "respond_online_party_invitation",
            buildJsonObject {
                put("p_connection_id", connectionId)
                put("p_accept", accept)
            }
        ).decodeAs<String>()

    suspend fun cancelInvitation(connectionId: String): String =
        client.postgrest.rpc(
            "cancel_online_party_invitation",
            buildJsonObject { put("p_connection_id", connectionId) }
        ).decodeAs<String>()

    /** Permanently removes a rejected or cancelled invitation for either participant. */
    suspend fun removeInactiveInvitation(connectionId: String): String =
        client.postgrest.rpc(
            "remove_inactive_online_party_invitation",
            buildJsonObject { put("p_connection_id", connectionId) }
        ).decodeAs<String>()

    /**
     * Loads only the two database tables required for the Home-card principal balance.
     * This is intentionally independent from requests, approvals, interest entries and
     * the interest-position RPC so an unrelated query failure cannot hide the balance.
     */
    suspend fun loadHomeBalanceSummary(
        connectionId: String,
        expectedUserId: String
    ): Pair<String, Double> {
        val authenticatedUserId = restoreAuthenticatedSession()
        check(authenticatedUserId == expectedUserId) {
            "Online Party account changed while loading Home balance."
        }

        val transactions = client.from("online_party_transactions").select {
            filter { eq("connection_id", connectionId) }
        }.decodeList<OnlinePartyTransaction>()
            .filter { it.recordStatus == "active" }

        val settlements = client.from("online_party_settlements").select {
            filter { eq("connection_id", connectionId) }
        }.decodeList<OnlinePartySettlement>()
            .filter { it.recordStatus == "active" }

        val settledByTransaction = settlements.groupBy { it.transactionId }
            .mapValues { (_, rows) -> rows.sumOf { it.amount } }

        var receivable = 0.0
        var payable = 0.0
        transactions.forEach { transaction ->
            val direction = if (transaction.createdBy == authenticatedUserId) {
                transaction.typeFromCreator
            } else if (transaction.typeFromCreator == "GAVE") {
                "GOT"
            } else {
                "GAVE"
            }
            val outstanding = (transaction.amount - (settledByTransaction[transaction.id] ?: 0.0))
                .coerceAtLeast(0.0)
            when (direction) {
                "GAVE" -> receivable += outstanding
                "GOT" -> payable += outstanding
            }
        }

        val net = receivable - payable
        val status = when {
            net > 0.000001 -> "You will get"
            net < -0.000001 -> "You will give"
            else -> "Settled"
        }
        return status to kotlin.math.abs(net)
    }

    suspend fun loadLedger(connectionId: String): OnlinePartyLedgerData {
        // Always restore/check auth before querying member-only tables, including
        // online_party_request_approvals. Never grant anon access as a workaround.
        restoreAuthenticatedSession()

        val transactions = client.from("online_party_transactions").select {
            filter { eq("connection_id", connectionId) }
        }.decodeList<OnlinePartyTransaction>().filter { it.recordStatus == "active" }

        val settlements = client.from("online_party_settlements").select {
            filter { eq("connection_id", connectionId) }
        }.decodeList<OnlinePartySettlement>().filter { it.recordStatus == "active" }

        val interestEntries = client.from("online_party_interest_entries").select {
            filter { eq("connection_id", connectionId) }
        }.decodeList<OnlinePartyInterestEntry>().filter { it.recordStatus == "active" }

        val requests = client.from("online_party_requests").select {
            filter { eq("connection_id", connectionId) }
        }.decodeList<OnlinePartyRequest>()

        val approvals = client.from("online_party_request_approvals").select {
            filter { eq("connection_id", connectionId) }
        }.decodeList<OnlinePartyApproval>()

        val autoApprovalPermissions = client.from("online_party_auto_approval_permissions").select {
            filter { eq("connection_id", connectionId) }
        }.decodeList<OnlinePartyAutoApprovalPermission>()

        val position = client.postgrest.rpc(
            "get_online_party_interest_position",
            buildJsonObject { put("p_connection_id", connectionId) }
        ).decodeList<OnlinePartyInterestPosition>().firstOrNull()
            ?: OnlinePartyInterestPosition()

        return OnlinePartyLedgerData(
            transactions.sortedByDescending { it.transactionDateMs },
            settlements.sortedByDescending { it.settlementDateMs },
            interestEntries.sortedByDescending { it.transactionDateMs },
            requests.sortedByDescending { it.createdAt },
            approvals,
            position,
            autoApprovalPermissions.sortedByDescending { it.createdAt }
        )
    }


    suspend fun getAutoApproval(connectionId: String): Boolean {
        restoreAuthenticatedSession()
        return client.postgrest.rpc(
            "get_online_party_auto_approval",
            buildJsonObject { put("p_connection_id", connectionId) }
        ).decodeAs<Boolean>()
    }

    suspend fun requestAutoApproval(connectionId: String): String {
        restoreAuthenticatedSession()
        return client.postgrest.rpc(
            "request_online_party_auto_approval",
            buildJsonObject { put("p_connection_id", connectionId) }
        ).decodeAs<String>()
    }

    suspend fun respondAutoApprovalRequest(permissionRequestId: String, approve: Boolean): String {
        restoreAuthenticatedSession()
        return client.postgrest.rpc(
            "respond_online_party_auto_approval_request",
            buildJsonObject {
                put("p_permission_request_id", permissionRequestId)
                put("p_approve", approve)
            }
        ).decodeAs<String>()
    }

    suspend fun revokeAutoApproval(connectionId: String, requesterId: String): Boolean {
        restoreAuthenticatedSession()
        return client.postgrest.rpc(
            "revoke_online_party_auto_approval",
            buildJsonObject {
                put("p_connection_id", connectionId)
                put("p_requester_id", requesterId)
            }
        ).decodeAs<Boolean>()
    }

    suspend fun setAutoApproval(connectionId: String, enabled: Boolean): Boolean {
        restoreAuthenticatedSession()
        return client.postgrest.rpc(
            "set_online_party_auto_approval",
            buildJsonObject {
                put("p_connection_id", connectionId)
                put("p_enabled", enabled)
            }
        ).decodeAs<Boolean>()
    }

    suspend fun submitRequest(
        connectionId: String,
        requestType: String,
        targetRecordId: String? = null,
        payload: kotlinx.serialization.json.JsonObject
    ): String {
        android.util.Log.d(
            "OnlinePartyDebug",
            "connectionId=$connectionId, requestType=$requestType, targetRecordId=$targetRecordId"
        )
        return client.postgrest.rpc(
        "submit_online_party_request",
        buildJsonObject {
            put("p_connection_id", connectionId)
            put("p_request_type", requestType)
            if (targetRecordId == null) put("p_target_record_id", JsonNull)
            else put("p_target_record_id", targetRecordId)
            put("p_proposed_data", payload)
            put("p_idempotency_key", "android-online-party-${UUID.randomUUID()}")
        }
    ).decodeAs<String>()
    }

    suspend fun respondRequest(requestId: String, approve: Boolean, note: String = ""): String =
        client.postgrest.rpc(
            "respond_online_party_request",
            buildJsonObject {
                put("p_request_id", requestId)
                put("p_approve", approve)
                put("p_response_note", note)
            }
        ).decodeAs<String>()

    /**
     * Permanently deletes a fully settled Online Party connection.
     * The database RPC rechecks principal, accrued interest and pending requests
     * under a connection lock before deleting any related records.
     */
    suspend fun deleteConnection(connectionId: String): String =
        client.postgrest.rpc(
            "delete_online_party_connection",
            buildJsonObject { put("p_connection_id", connectionId) }
        ).decodeAs<String>()

    /**
     * Remove this connection from the current device's Online Party cache.
     * The other participant's cache is refreshed from Supabase on next load.
     */
    fun removeConnectionFromCache(userId: String, connectionId: String) {
        if (userId.isBlank() || connectionId.isBlank()) return
        val key = "connections_$userId"
        val updated = cachedConnections(userId)?.filterNot { it.id == connectionId }
        val cachedBalances = cachedBalanceSummariesFromDisk(userId, cachedConnections(userId).orEmpty())
            .toMutableMap()
        cachedBalances.remove(connectionId)
        val editor = prefs.edit()
            .remove("ledger_${userId}_$connectionId")
            .putString(
                "balance_summaries_$userId",
                json.encodeToString(
                    cachedBalances.mapValues { (_, balance) ->
                        OnlinePartyBalanceSummary(balance.first, balance.second)
                    }
                )
            )
        if (updated != null) {
            editor.putString(key, json.encodeToString(updated))
        }
        editor.apply()
    }

    fun payload(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
        buildJsonObject(block)
}
