package com.ledger.app.ui

import androidx.activity.compose.BackHandler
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
import com.ledger.app.supplier.SupplierOrderItemRecord
import com.ledger.app.supplier.SupplierOrderRecord
import com.ledger.app.supplier.SupplierOrderRepository
import com.ledger.app.supplier.SupplierRevisedQuantity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupplyScreen(onBack: () -> Unit) {
    val repository = remember { SupplierOrderRepository() }
    val scope = rememberCoroutineScope()

    var connections by remember { mutableStateOf(emptyList<com.ledger.app.supplier.SupplierConnectionRecord>()) }
    var orders by remember { mutableStateOf(emptyList<SupplierOrderRecord>()) }
    var orderItems by remember { mutableStateOf<Map<String, List<SupplierOrderItemRecord>>>(emptyMap()) }
    var isLoading by remember { mutableStateOf(true) }
    var busyOrderId by remember { mutableStateOf<String?>(null) }
    var expandedOrderId by remember { mutableStateOf<String?>(null) }
    var partialEditingOrderId by remember { mutableStateOf<String?>(null) }
    val revisedQuantities = remember { mutableStateMapOf<String, String>() }
    var screenError by remember { mutableStateOf<String?>(null) }

    suspend fun refreshSupply() {
        isLoading = true
        screenError = null
        try {
            val latestConnections = withContext(Dispatchers.IO) {
                repository.fetchMySupplierConnections()
            }
            val latestOrders = withContext(Dispatchers.IO) {
                repository.fetchMyOrders()
            }
            val latestItems = linkedMapOf<String, List<SupplierOrderItemRecord>>()
            latestOrders.forEach { order ->
                latestItems[order.orderId] = withContext(Dispatchers.IO) {
                    repository.fetchOrderItems(order.orderId)
                }
            }
            connections = latestConnections
            orders = latestOrders
            orderItems = latestItems
        } catch (error: Exception) {
            screenError = error.message ?: "Unable to load Supply."
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { refreshSupply() }
    BackHandler(onBack = onBack)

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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Supply", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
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
        Column(
            Modifier.fillMaxSize().padding(padding)
        ) {
            if (screenError != null) {
                Text(
                    screenError.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            if (isLoading && orders.isEmpty() && connections.isEmpty()) {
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
                    item {
                        Text("CONNECTED SUPPLIERS / BUYERS", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    if (connections.isEmpty()) {
                        item {
                            Text("No accepted supplier connections yet.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        items(connections, key = { "supplier-connection-${it.connectionId}" }) { connection ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(connection.otherName, fontWeight = FontWeight.SemiBold)
                                    Text(connection.otherEmail, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(if (connection.relationship == "buyer") "Supplier" else "Buyer",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }

                    item {
                        Spacer(Modifier.height(4.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(4.dp))
                        Text("PURCHASE ORDERS", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }

                    if (orders.isEmpty()) {
                        item {
                            Text("No purchase orders received or sent yet.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    items(orders, key = { "supplier-order-${it.orderId}" }) { order ->
                        val lines = orderItems[order.orderId].orEmpty()
                        val isExpanded = expandedOrderId == order.orderId
                        val isEditing = partialEditingOrderId == order.orderId
                        val busy = busyOrderId == order.orderId
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(1.dp)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(15.dp),
                                verticalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text("Purchase Order #${order.orderId.take(8).uppercase(Locale.ROOT)}",
                                            fontWeight = FontWeight.Bold)
                                        Text(
                                            if (order.viewerRole == "buyer") "To: ${order.supplierName} · ${order.supplierEmail}"
                                            else "From: ${order.senderName} · ${order.buyerEmail}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            order.createdAt.replace("T", " ").take(16),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        statusLabel(order.status),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (order.note.isNotBlank()) {
                                    Text("Note: ${order.note}", style = MaterialTheme.typography.bodySmall)
                                }
                                OutlinedButton(
                                    onClick = { expandedOrderId = if (isExpanded) null else order.orderId },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) { Text(if (isExpanded) "Hide Items (${lines.size})" else "View Items (${lines.size})") }

                                if (isExpanded) {
                                    lines.forEach { line ->
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(line.itemName, fontWeight = FontWeight.SemiBold)
                                            if (line.description.isNotBlank()) {
                                                Text(line.description, style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            val quantitySummary = when (order.status) {
                                                "awaiting_sender_approval" ->
                                                    "Requested: ${qty(line.requestedQuantity)} ${line.unit}  ·  Supplier proposed: ${qty(line.supplierQuantity)}"
                                                "pending_delivery", "delivered", "cancelled" ->
                                                    "Requested: ${qty(line.requestedQuantity)} ${line.unit}  ·  Approved: ${qty(line.approvedQuantity)}"
                                                else -> "Requested: ${qty(line.requestedQuantity)} ${line.unit}"
                                            }
                                            Text(quantitySummary, style = MaterialTheme.typography.bodySmall)
                                            if (isEditing) {
                                                OutlinedTextField(
                                                    value = revisedQuantities[line.lineId] ?: qty(line.requestedQuantity),
                                                    onValueChange = { value ->
                                                        val cleaned = value.filter { it.isDigit() || it == '.' }
                                                        revisedQuantities[line.lineId] = cleaned
                                                    },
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
                                        Button(
                                            onClick = {
                                                performOrderAction(order) {
                                                    repository.respondToOrder(order.orderId, "accept")
                                                }
                                            },
                                            enabled = !busy,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp)
                                        ) { Text("Accept") }
                                        OutlinedButton(
                                            onClick = {
                                                expandedOrderId = order.orderId
                                                partialEditingOrderId = order.orderId
                                                revisedQuantities.clear()
                                                lines.forEach { revisedQuantities[it.lineId] = qty(it.requestedQuantity) }
                                            },
                                            enabled = !busy && lines.isNotEmpty(),
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp)
                                        ) { Text("Partial") }
                                        OutlinedButton(
                                            onClick = {
                                                performOrderAction(order) {
                                                    repository.respondToOrder(order.orderId, "reject")
                                                }
                                            },
                                            enabled = !busy,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp)
                                        ) { Text("Reject") }
                                    }
                                }

                                if (isEditing) {
                                    Text(
                                        "You can reduce quantities or set an item to 0. Increasing the requested quantity is not allowed.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Button(
                                        onClick = {
                                            val revised = lines.mapNotNull { line ->
                                                val value = (revisedQuantities[line.lineId] ?: "").toDoubleOrNull()
                                                    ?: return@mapNotNull null
                                                SupplierRevisedQuantity(line.lineId, value)
                                            }
                                            if (revised.size != lines.size ||
                                                revised.any { it.quantity < 0.0 } ||
                                                revised.any { revisedLine ->
                                                    val original = lines.first { it.lineId == revisedLine.lineId }.requestedQuantity
                                                    revisedLine.quantity > original
                                                } ||
                                                revised.none { it.quantity > 0.0 }
                                            ) {
                                                screenError = "Enter valid revised quantities. At least one item must remain above zero."
                                            } else {
                                                performOrderAction(order) {
                                                    repository.respondToOrder(order.orderId, "partial", revised)
                                                }
                                            }
                                        },
                                        enabled = !busy,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text(if (busy) "Sending..." else "Send for Sender Approval")
                                    }
                                    OutlinedButton(
                                        onClick = { partialEditingOrderId = null },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text("Cancel") }
                                }

                                if (order.viewerRole == "buyer" && order.status == "awaiting_sender_approval") {
                                    Text("Supplier has proposed lower quantities. Approve the revised order to move it to supplier pending orders.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                performOrderAction(order) {
                                                    repository.approveRevision(order.orderId, true)
                                                }
                                            },
                                            enabled = !busy,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp)
                                        ) { Text("Approve Revision") }
                                        OutlinedButton(
                                            onClick = {
                                                performOrderAction(order) {
                                                    repository.approveRevision(order.orderId, false)
                                                }
                                            },
                                            enabled = !busy,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp)
                                        ) { Text("Reject") }
                                    }
                                }

                                if (order.viewerRole == "supplier" && order.status == "pending_delivery") {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                performOrderAction(order) {
                                                    repository.markOrder(order.orderId, "delivered")
                                                }
                                            },
                                            enabled = !busy,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp)
                                        ) { Text("Delivered") }
                                        OutlinedButton(
                                            onClick = {
                                                performOrderAction(order) {
                                                    repository.markOrder(order.orderId, "cancelled")
                                                }
                                            },
                                            enabled = !busy,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(12.dp)
                                        ) { Text("Cancelled") }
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
