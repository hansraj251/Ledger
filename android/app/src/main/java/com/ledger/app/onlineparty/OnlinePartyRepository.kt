package com.ledger.app.onlineparty

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import com.ledger.app.cloudgroup.CloudSupabaseClient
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

data class OnlinePartyLedgerData(
    val transactions: List<OnlinePartyTransaction>,
    val settlements: List<OnlinePartySettlement>,
    val interestEntries: List<OnlinePartyInterestEntry>,
    val requests: List<OnlinePartyRequest>,
    val approvals: List<OnlinePartyApproval>,
    val interestPosition: OnlinePartyInterestPosition
)

class OnlinePartyRepository {
    private val client = CloudSupabaseClient.client

    suspend fun currentUserId(): String =
        client.auth.currentUserOrNull()?.id
            ?: error("Please sign in to your Online Account.")

    suspend fun currentUserEmail(): String =
        client.auth.currentUserOrNull()?.email.orEmpty()

    suspend fun loadConnections(): List<OnlinePartyConnection> =
        client.from("online_party_connections").select()
            .decodeList<OnlinePartyConnection>()
            .sortedByDescending { it.createdAt }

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

    suspend fun loadLedger(connectionId: String): OnlinePartyLedgerData {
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
            position
        )
    }

    suspend fun submitRequest(
        connectionId: String,
        requestType: String,
        targetRecordId: String? = null,
        payload: kotlinx.serialization.json.JsonObject
    ): String = client.postgrest.rpc(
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

    suspend fun respondRequest(requestId: String, approve: Boolean, note: String = ""): String =
        client.postgrest.rpc(
            "respond_online_party_request",
            buildJsonObject {
                put("p_request_id", requestId)
                put("p_approve", approve)
                put("p_response_note", note)
            }
        ).decodeAs<String>()

    fun payload(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
        buildJsonObject(block)
}
