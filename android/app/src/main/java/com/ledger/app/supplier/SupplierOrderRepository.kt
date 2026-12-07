package com.ledger.app.supplier

import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.rpc
import com.ledger.app.cloudgroup.CloudSupabaseClient
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put

@Serializable
data class SupplierInviteRecord(
    @SerialName("invite_id") val inviteId: String,
    @SerialName("buyer_name") val buyerName: String,
    @SerialName("buyer_email") val buyerEmail: String,
    @SerialName("supplier_name") val supplierName: String,
    @SerialName("supplier_email") val supplierEmail: String,
    @SerialName("created_at") val createdAt: String
)

@Serializable
data class SupplierConnectionRecord(
    @SerialName("connection_id") val connectionId: String,
    @SerialName("other_user_id") val otherUserId: String,
    @SerialName("other_name") val otherName: String,
    @SerialName("other_email") val otherEmail: String,
    val relationship: String,
    @SerialName("created_at") val createdAt: String
)

@Serializable
data class SupplierOrderRecord(
    @SerialName("order_id") val orderId: String,
    @SerialName("connection_id") val connectionId: String,
    @SerialName("buyer_user_id") val buyerUserId: String,
    @SerialName("supplier_user_id") val supplierUserId: String,
    @SerialName("sender_name") val senderName: String,
    @SerialName("supplier_name") val supplierName: String,
    @SerialName("supplier_email") val supplierEmail: String,
    @SerialName("buyer_email") val buyerEmail: String,
    val note: String,
    val status: String,
    @SerialName("viewer_role") val viewerRole: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String
)

@Serializable
data class SupplierOrderItemRecord(
    @SerialName("line_id") val lineId: String,
    @SerialName("item_name") val itemName: String,
    val description: String,
    val unit: String,
    @SerialName("requested_quantity") val requestedQuantity: Double,
    @SerialName("supplier_quantity") val supplierQuantity: Double,
    @SerialName("approved_quantity") val approvedQuantity: Double
)

data class SupplierOrderDraftItem(
    val name: String,
    val description: String,
    val unit: String,
    val quantity: Double
)

data class SupplierRevisedQuantity(
    val lineId: String,
    val quantity: Double
)

class SupplierOrderRepository {
    private val supabase = CloudSupabaseClient.client

    suspend fun isOnlineAccountConnected(): Boolean =
        supabase.auth.currentUserOrNull() != null

    suspend fun createSupplierInvite(name: String, email: String): String =
        supabase.postgrest.rpc(
            "create_supplier_invite",
            buildJsonObject {
                put("p_supplier_name", name.trim())
                put("p_supplier_email", email.trim().lowercase())
            }
        ).decodeAs<String>()

    suspend fun fetchMySupplierInvites(): List<SupplierInviteRecord> =
        supabase.postgrest.rpc(
            "get_my_supplier_invites",
            buildJsonObject {}
        ).decodeList<SupplierInviteRecord>()

    suspend fun fetchMyOutgoingSupplierInvites(): List<SupplierInviteRecord> =
        supabase.postgrest.rpc(
            "get_my_outgoing_supplier_invites",
            buildJsonObject {}
        ).decodeList<SupplierInviteRecord>()

    suspend fun cancelSupplierInvite(inviteId: String): String =
        supabase.postgrest.rpc(
            "cancel_my_supplier_invite",
            buildJsonObject { put("p_invite_id", inviteId) }
        ).decodeAs<String>()

    suspend fun acceptSupplierInvite(inviteId: String): String =
        supabase.postgrest.rpc(
            "accept_my_supplier_invite",
            buildJsonObject { put("p_invite_id", inviteId) }
        ).decodeAs<String>()

    suspend fun rejectSupplierInvite(inviteId: String): String =
        supabase.postgrest.rpc(
            "reject_my_supplier_invite",
            buildJsonObject { put("p_invite_id", inviteId) }
        ).decodeAs<String>()

    suspend fun fetchMySupplierConnections(): List<SupplierConnectionRecord> =
        supabase.postgrest.rpc(
            "get_my_supplier_connections",
            buildJsonObject {}
        ).decodeList<SupplierConnectionRecord>()

    suspend fun renameSupplierConnection(connectionId: String, name: String): String =
        supabase.postgrest.rpc(
            "rename_my_supplier_connection",
            buildJsonObject {
                put("p_connection_id", connectionId)
                put("p_name", name.trim())
            }
        ).decodeAs<String>()

    suspend fun deleteSupplierConnection(connectionId: String): String =
        supabase.postgrest.rpc(
            "delete_my_supplier_connection",
            buildJsonObject { put("p_connection_id", connectionId) }
        ).decodeAs<String>()

    suspend fun sendPurchaseOrder(
        connectionId: String,
        senderName: String,
        note: String,
        items: List<SupplierOrderDraftItem>
    ): String {
        val jsonItems = buildJsonArray {
            items.forEach { item ->
                add(buildJsonObject {
                    put("name", item.name)
                    put("description", item.description)
                    put("unit", item.unit)
                    put("quantity", item.quantity)
                })
            }
        }
        return supabase.postgrest.rpc(
            "send_supplier_purchase_order",
            buildJsonObject {
                put("p_connection_id", connectionId)
                put("p_sender_name", senderName)
                put("p_note", note)
                put("p_items", jsonItems)
            }
        ).decodeAs<String>()
    }

    suspend fun fetchMyOrders(): List<SupplierOrderRecord> =
        supabase.postgrest.rpc(
            "get_my_supplier_orders",
            buildJsonObject {}
        ).decodeList<SupplierOrderRecord>()

    suspend fun fetchOrderItems(orderId: String): List<SupplierOrderItemRecord> =
        supabase.postgrest.rpc(
            "get_supplier_purchase_order_items",
            buildJsonObject { put("p_order_id", orderId) }
        ).decodeList<SupplierOrderItemRecord>()

    suspend fun respondToOrder(
        orderId: String,
        action: String,
        revisedQuantities: List<SupplierRevisedQuantity> = emptyList()
    ): String {
        val jsonItems = buildJsonArray {
            revisedQuantities.forEach { item ->
                add(buildJsonObject {
                    put("line_id", item.lineId)
                    put("quantity", item.quantity)
                })
            }
        }
        return supabase.postgrest.rpc(
            "respond_supplier_purchase_order",
            buildJsonObject {
                put("p_order_id", orderId)
                put("p_action", action)
                put("p_items", jsonItems)
            }
        ).decodeAs<String>()
    }

    suspend fun approveRevision(orderId: String, approve: Boolean): String =
        supabase.postgrest.rpc(
            "approve_supplier_purchase_order_revision",
            buildJsonObject {
                put("p_order_id", orderId)
                put("p_approve", approve)
            }
        ).decodeAs<String>()

    suspend fun markOrder(orderId: String, status: String): String =
        supabase.postgrest.rpc(
            "mark_supplier_purchase_order",
            buildJsonObject {
                put("p_order_id", orderId)
                put("p_status", status)
            }
        ).decodeAs<String>()
}
