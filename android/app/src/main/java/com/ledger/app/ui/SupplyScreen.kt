package com.ledger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ledger.app.supplier.SupplierConnectionRecord
import com.ledger.app.supplier.SupplierInviteRecord
import com.ledger.app.supplier.SupplierOrderItemRecord
import com.ledger.app.supplier.SupplierOrderRecord
import com.ledger.app.supplier.SupplierOrderRepository
import com.ledger.app.supplier.SupplierRevisedQuantity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SupplyScreen(onBack: () -> Unit) {
    val repository = remember { SupplierOrderRepository() }
    val scope = rememberCoroutineScope()

    var connections by remember { mutableStateOf(emptyList<SupplierConnectionRecord>()) }
    var incomingInvites by remember { mutableStateOf(emptyList<SupplierInviteRecord>()) }
    var outgoingInvites by remember { mutableStateOf(emptyList<SupplierInviteRecord>()) }
    var orders by remember { mutableStateOf(emptyList<SupplierOrderRecord>()) }
    var orderItems by remember { mutableStateOf<Map<String, List<SupplierOrderItemRecord>>>(emptyMap()) }
    var isLoading by remember { mutableStateOf(true) }
    var busyOrderId by remember { mutableStateOf<String?>(null) }
    var busyInviteId by remember { mutableStateOf<String?>(null) }
    var busyConnectionId by remember { mutableStateOf<String?>(null) }
    var expandedOrderId by remember { mutableStateOf<String?>(null) }
    var partialEditingOrderId by remember { mutableStateOf<String?>(null) }
    val revisedQuantities = remember { mutableStateMapOf<String, String>() }
    var screenError by remember { mutableStateOf<String?>(null) }
    var selectedConnectionId by remember { mutableStateOf<String?>(null) }
    var editingConnection by remember { mutableStateOf<SupplierConnectionRecord?>(null) }
    var connectionNameDraft by remember { mutableStateOf("") }
    var deletingConnection by remember { mutableStateOf<SupplierConnectionRecord?>(null) }

    suspend fun refreshSupply() {
        isLoading = true
        screenError = null
        try {
            val latestConnections = withContext(Dispatchers.IO) { repository.fetchMySupplierConnections() }
            val latestIncoming = withContext(Dispatchers.IO) { repository.fetchMySupplierInvites() }
            val latestOutgoing = withContext(Dispatchers.IO) { repository.fetchMyOutgoingSupplierInvites() }
            val latestOrders = withContext(Dispatchers.IO) { repository.fetchMyOrders() }
            val latestItems = linkedMapOf<String, List<SupplierOrderItemRecord>>()
            latestOrders.forEach { order ->
                latestItems[order.orderId] = withContext(Dispatchers.IO) {
                    repository.fetchOrderItems(order.orderId)
                }
            }
            connections = latestConnections
            incomingInvites = latestIncoming
            outgoingInvites = latestOutgoing
            orders = latestOrders
            orderItems = latestItems
        } catch (error: Exception) {
            screenError = error.message ?: "Unable to load Supply."
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { refreshSupply() }
    BackHandler {
        if (selectedConnectionId != null) selectedConnectionId = null else onBack()
    }

    fun performOrderAction(order: SupplierOrderRecord, action: suspend () -> Unit) {
        scope.launch {
            busyOrderId = order.orderId
            screenError = null
            try {
                action()
                partialEditingOrderId = null
                expandedOrderId = null
                refreshSupply()
            } catch (error: Exception) {
                screenError = error.message ?: "Unable to update purchase order."
            } finally {
                busyOrderId = null
            }
        }
    }

    fun performInviteAction(inviteId: String, action: suspend () -> Unit) {
        scope.launch {
            busyInviteId = inviteId
            screenError = null
            try {
                action()
                refreshSupply()
            } catch (error: Exception) {
                screenError = error.message ?: "Unable to update supplier request."
            } finally {
                busyInviteId = null
            }
        }
    }

    val selectedConnection = connections.firstOrNull { it.connectionId == selectedConnectionId }
    val historyOrders = orders.filter { it.connectionId == selectedConnectionId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (selectedConnection != null) "Orders · ${selectedConnection.otherName}" else "Supply",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selectedConnectionId != null) selectedConnectionId = null else onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { scope.launch { refreshSupply() } }, enabled = !isLoading) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (screenError != null) {
                Text(
                    screenError.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            if (isLoading && connections.isEmpty() && incomingInvites.isEmpty() && outgoingInvites.isEmpty() && orders.isEmpty()) {
                Column(
                    Modifier.fillMaxWidth().weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(10.dp))
                    Text("Loading Supply...")
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedConnectionId == null) {
                        items(incomingInvites, key = { "incoming-${it.inviteId}" }) { invite ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(invite.buyerName, fontWeight = FontWeight.Bold)
                                    Text(invite.buyerEmail, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = { performInviteAction(invite.inviteId) { repository.rejectSupplierInvite(invite.inviteId) } },
                                            enabled = busyInviteId == null,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(11.dp)
                                        ) { Text("Reject") }
                                        Button(
                                            onClick = { performInviteAction(invite.inviteId) { repository.acceptSupplierInvite(invite.inviteId) } },
                                            enabled = busyInviteId == null,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(11.dp)
                                        ) { Text(if (busyInviteId == invite.inviteId) "Please wait..." else "Accept") }
                                    }
                                }
                            }
                        }

                        items(outgoingInvites, key = { "outgoing-${it.inviteId}" }) { invite ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(invite.supplierName, fontWeight = FontWeight.SemiBold)
                                        Text(invite.supplierEmail, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("Pending acceptance", style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.tertiary)
                                    }
                                    OutlinedButton(
                                        onClick = { performInviteAction(invite.inviteId) { repository.cancelSupplierInvite(invite.inviteId) } },
                                        enabled = busyInviteId == null,
                                        shape = RoundedCornerShape(11.dp)
                                    ) { Text("Cancel") }
                                }
                            }
                        }

                        items(connections, key = { "supply-connection-${it.connectionId}" }) { connection ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = { selectedConnectionId = connection.connectionId },
                                        onLongClick = {
                                            connectionNameDraft = connection.otherName
                                            editingConnection = connection
                                        }
                                    ),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                elevation = CardDefaults.cardElevation(1.dp)
                            ) {
                                Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(connection.otherName, fontWeight = FontWeight.SemiBold)
                                    Text(connection.otherEmail, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(if (connection.relationship == "buyer") "Supplier" else "Buyer",
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    } else {
                        if (selectedConnection != null) {
                            item {
                                Text(
                                    selectedConnection.otherEmail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        items(historyOrders, key = { "history-order-${it.orderId}" }) { order ->
                            SupplierPurchaseOrderCard(
                                order = order,
                                repository = repository,
                                lines = orderItems[order.orderId].orEmpty(),
                                expanded = expandedOrderId == order.orderId,
                                editing = partialEditingOrderId == order.orderId,
                                busy = busyOrderId == order.orderId,
                                revisedQuantities = revisedQuantities,
                                onToggleExpanded = { expandedOrderId = if (expandedOrderId == order.orderId) null else order.orderId },
                                onStartPartial = { lines ->
                                    expandedOrderId = order.orderId
                                    partialEditingOrderId = order.orderId
                                    revisedQuantities.clear()
                                    lines.forEach { revisedQuantities[it.lineId] = qty(it.requestedQuantity) }
                                },
                                onCancelPartial = { partialEditingOrderId = null },
                                onError = { screenError = it },
                                onAction = { action -> performOrderAction(order, action) }
                            )
                        }
                    }
                }
            }
        }
    }

    editingConnection?.let { connection ->
        AlertDialog(
            onDismissRequest = { if (busyConnectionId == null) editingConnection = null },
            title = { Text("Edit ${if (connection.relationship == "buyer") "Supplier" else "Buyer"}") },
            text = {
                OutlinedTextField(
                    value = connectionNameDraft,
                    onValueChange = { connectionNameDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
            },
            confirmButton = {
                TextButton(
                    enabled = busyConnectionId == null && connectionNameDraft.trim().isNotEmpty(),
                    onClick = {
                        scope.launch {
                            busyConnectionId = connection.connectionId
                            screenError = null
                            try {
                                repository.renameSupplierConnection(connection.connectionId, connectionNameDraft.trim())
                                editingConnection = null
                                refreshSupply()
                            } catch (error: Exception) {
                                screenError = error.message ?: "Unable to rename connection."
                            } finally {
                                busyConnectionId = null
                            }
                        }
                    }
                ) { Text(if (busyConnectionId == connection.connectionId) "Saving..." else "Save") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        enabled = busyConnectionId == null,
                        onClick = { editingConnection = null; deletingConnection = connection }
                    ) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { editingConnection = null }, enabled = busyConnectionId == null) {
                        Text("Cancel")
                    }
                }
            }
        )
    }

    deletingConnection?.let { connection ->
        AlertDialog(
            onDismissRequest = { if (busyConnectionId == null) deletingConnection = null },
            title = { Text("Delete connection?") },
            text = {
                Text("This will permanently delete ${connection.otherName} and all purchase orders and order items linked to this connection for both accounts. This action cannot be undone.")
            },
            confirmButton = {
                TextButton(
                    enabled = busyConnectionId == null,
                    onClick = {
                        scope.launch {
                            busyConnectionId = connection.connectionId
                            screenError = null
                            try {
                                repository.deleteSupplierConnection(connection.connectionId)
                                if (selectedConnectionId == connection.connectionId) selectedConnectionId = null
                                deletingConnection = null
                                refreshSupply()
                            } catch (error: Exception) {
                                screenError = error.message ?: "Unable to delete connection."
                            } finally {
                                busyConnectionId = null
                            }
                        }
                    }
                ) { Text(if (busyConnectionId == connection.connectionId) "Deleting..." else "Delete permanently", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingConnection = null }, enabled = busyConnectionId == null) { Text("Keep") }
            }
        )
    }
}

@Composable
private fun SupplierPurchaseOrderCard(
    order: SupplierOrderRecord,
    repository: SupplierOrderRepository,
    lines: List<SupplierOrderItemRecord>,
    expanded: Boolean,
    editing: Boolean,
    busy: Boolean,
    revisedQuantities: MutableMap<String, String>,
    onToggleExpanded: () -> Unit,
    onStartPartial: (List<SupplierOrderItemRecord>) -> Unit,
    onCancelPartial: () -> Unit,
    onError: (String) -> Unit,
    onAction: (suspend () -> Unit) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Purchase Order #${order.orderId.take(8).uppercase(Locale.ROOT)}", fontWeight = FontWeight.Bold)
                    Text(
                        if (order.viewerRole == "buyer") "To: ${order.supplierName} · ${order.supplierEmail}"
                        else "From: ${order.senderName} · ${order.buyerEmail}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(order.createdAt.replace("T", " ").take(16), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(statusLabel(order.status), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
            if (order.note.isNotBlank()) Text("Note: ${order.note}", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onToggleExpanded, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Text(if (expanded) "Hide Items (${lines.size})" else "View Items (${lines.size})")
            }
            if (expanded) {
                lines.forEach { line ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(line.itemName, fontWeight = FontWeight.SemiBold)
                        if (line.description.isNotBlank()) Text(line.description, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val quantitySummary = when (order.status) {
                            "awaiting_sender_approval" -> "Requested: ${qty(line.requestedQuantity)} ${line.unit} · Supplier proposed: ${qty(line.supplierQuantity)}"
                            "pending_delivery", "delivered", "cancelled" -> "Requested: ${qty(line.requestedQuantity)} ${line.unit} · Approved: ${qty(line.approvedQuantity)}"
                            else -> "Requested: ${qty(line.requestedQuantity)} ${line.unit}"
                        }
                        Text(quantitySummary, style = MaterialTheme.typography.bodySmall)
                        if (editing) {
                            OutlinedTextField(
                                value = revisedQuantities[line.lineId] ?: qty(line.requestedQuantity),
                                onValueChange = { revisedQuantities[line.lineId] = it.filter { ch -> ch.isDigit() || ch == '.' } },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Revised quantity (max ${qty(line.requestedQuantity)})") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                shape = RoundedCornerShape(12.dp)
                            )
                        }
                    }
                }
            }
            if (order.viewerRole == "supplier" && order.status == "sent") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onAction { repository.respondToOrder(order.orderId, "accept") } },
                        enabled = !busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp)) { Text("Accept") }
                    OutlinedButton(onClick = { onStartPartial(lines) }, enabled = !busy && lines.isNotEmpty(),
                        modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp)) { Text("Partial") }
                    OutlinedButton(onClick = { onAction { repository.respondToOrder(order.orderId, "reject") } },
                        enabled = !busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp)) { Text("Reject") }
                }
            }
            if (editing) {
                Text("You can reduce quantities or set an item to 0. Increasing the requested quantity is not allowed.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(
                    onClick = {
                        val revised = lines.mapNotNull { line ->
                            val value = revisedQuantities[line.lineId]?.toDoubleOrNull() ?: return@mapNotNull null
                            SupplierRevisedQuantity(line.lineId, value)
                        }
                        if (revised.size != lines.size || revised.any { it.quantity < 0.0 } ||
                            revised.any { line -> line.quantity > lines.first { it.lineId == line.lineId }.requestedQuantity } ||
                            revised.none { it.quantity > 0.0 }) {
                            onError("Enter valid revised quantities. At least one item must remain above zero.")
                        } else {
                            onAction { repository.respondToOrder(order.orderId, "partial", revised) }
                        }
                    },
                    enabled = !busy, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
                ) { Text(if (busy) "Sending..." else "Send for Sender Approval") }
                OutlinedButton(onClick = onCancelPartial, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Text("Cancel")
                }
            }
            if (order.viewerRole == "buyer" && order.status == "awaiting_sender_approval") {
                Text("Supplier has proposed lower quantities. Approve the revised order to move it to supplier pending orders.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onAction { repository.approveRevision(order.orderId, true) } },
                        enabled = !busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("Approve Revision") }
                    OutlinedButton(onClick = { onAction { repository.approveRevision(order.orderId, false) } },
                        enabled = !busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("Reject") }
                }
            }
            if (order.viewerRole == "supplier" && order.status == "pending_delivery") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onAction { repository.markOrder(order.orderId, "delivered") } },
                        enabled = !busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("Delivered") }
                    OutlinedButton(onClick = { onAction { repository.markOrder(order.orderId, "cancelled") } },
                        enabled = !busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("Cancelled") }
                }
            }
            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(8.dp))
                    Text("Updating order...", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private fun statusLabel(status: String): String = when (status) {
    "sent" -> "Sent · Awaiting Supplier"
    "awaiting_sender_approval" -> "Awaiting Your Approval"
    "pending_delivery" -> "Accepted · Pending Delivery"
    "rejected" -> "Rejected"
    "delivered" -> "Delivered"
    "cancelled" -> "Cancelled"
    else -> status.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun qty(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString()
    else String.format(Locale.getDefault(), "%.3f", value).trimEnd('0').trimEnd('.')
