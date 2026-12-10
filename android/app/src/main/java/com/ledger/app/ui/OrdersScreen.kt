package com.ledger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ledger.app.supplier.SupplierOrderItemRecord
import com.ledger.app.supplier.SupplierOrderRecord
import com.ledger.app.supplier.SupplierOrderRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrdersScreen(
    onBack: () -> Unit,
    initialOrderId: String? = null
) {
    val repository = remember { SupplierOrderRepository() }
    val scope = rememberCoroutineScope()
    var orders by remember { mutableStateOf(emptyList<SupplierOrderRecord>()) }
    var orderItems by remember { mutableStateOf<Map<String, List<SupplierOrderItemRecord>>>(emptyMap()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isOnlineAccountConnected by remember { mutableStateOf(true) }
    var selectedFilter by remember { mutableStateOf("All") }
    var expandedOrderId by remember { mutableStateOf<String?>(null) }

    suspend fun refreshOrders() {
        isLoading = true
        errorMessage = null
        try {
            val connected = withContext(Dispatchers.IO) {
                repository.isOnlineAccountConnected()
            }
            isOnlineAccountConnected = connected

            if (!connected) {
                orders = emptyList()
                orderItems = emptyMap()
                return
            }

            val latestOrders = withContext(Dispatchers.IO) { repository.fetchMyOrders() }
            val latestItems = linkedMapOf<String, List<SupplierOrderItemRecord>>()
            latestOrders.forEach { order ->
                latestItems[order.orderId] = withContext(Dispatchers.IO) {
                    repository.fetchOrderItems(order.orderId)
                }
            }
            orders = latestOrders
            orderItems = latestItems
        } catch (error: Exception) {
            errorMessage = error.message ?: "Unable to load orders."
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { refreshOrders() }

    LaunchedEffect(initialOrderId, orders) {
        val targetOrderId = initialOrderId
        if (!targetOrderId.isNullOrBlank() && orders.any { it.orderId == targetOrderId }) {
            selectedFilter = "All"
            expandedOrderId = targetOrderId
        }
    }

    BackHandler(onBack = onBack)

    val filteredOrders = orders.filter { order ->
        when (selectedFilter) {
            "Awaiting" -> order.status == "sent" || order.status == "awaiting_sender_approval"
            "Accepted" -> order.status == "pending_delivery"
            "Completed" -> order.status == "delivered"
            "Rejected" -> order.status == "rejected" || order.status == "cancelled"
            else -> true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Orders", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { scope.launch { refreshOrders() } }, enabled = !isLoading) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (errorMessage != null) {
                Text(
                    errorMessage.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            if (isLoading && orders.isEmpty()) {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(10.dp))
                    Text("Loading orders...")
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Text(
                            "ORDER STATUS",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf("All", "Awaiting", "Accepted", "Completed", "Rejected").forEach { filter ->
                                FilterChip(
                                    selected = selectedFilter == filter,
                                    onClick = { selectedFilter = filter },
                                    label = { Text(filter) }
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }

                    if (filteredOrders.isEmpty()) {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                                    Text(
                                        when {
                                            !isOnlineAccountConnected -> "Ledger Online account not connected"
                                            orders.isEmpty() -> "No orders yet"
                                            else -> "No orders in this status"
                                        },
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        when {
                                            !isOnlineAccountConnected -> "Connect your Ledger Online account to view purchase orders."
                                            orders.isEmpty() -> "Purchase orders sent to you or sent by you will appear here."
                                            else -> "Choose another status filter to view more orders."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    items(filteredOrders, key = { it.orderId }) { order ->
                        val expanded = expandedOrderId == order.orderId
                        val lines = orderItems[order.orderId].orEmpty()
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable {
                                expandedOrderId = if (expanded) null else order.orderId
                            },
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(15.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(
                                            "Order #${order.orderId.take(8).uppercase(Locale.ROOT)}",
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            if (order.viewerRole == "buyer") "Supplier: ${order.supplierName} · ${order.supplierEmail}"
                                            else "From: ${order.senderName} · ${order.buyerEmail}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        statusLabel(order.status),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusColor(order.status),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    order.createdAt.replace("T", " ").take(16),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (order.note.isNotBlank()) {
                                    Text(order.note, style = MaterialTheme.typography.bodySmall)
                                }
                                if (expanded) {
                                    HorizontalDivider()
                                    Text("ITEMS", style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                    if (lines.isEmpty()) {
                                        Text("No item details available.", style = MaterialTheme.typography.bodySmall)
                                    } else {
                                        lines.forEach { line ->
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(line.itemName, fontWeight = FontWeight.SemiBold)
                                                if (line.description.isNotBlank()) {
                                                    Text(line.description, style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                                Text("Requested: ${formatOrderQty(line.requestedQuantity)} ${line.unit}",
                                                    style = MaterialTheme.typography.bodySmall)
                                                if (order.status != "sent") {
                                                    Text("Supplier quantity: ${formatOrderQty(line.supplierQuantity)} ${line.unit}",
                                                        style = MaterialTheme.typography.bodySmall)
                                                }
                                                if (line.approvedQuantity > 0.0) {
                                                    Text("Approved: ${formatOrderQty(line.approvedQuantity)} ${line.unit}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        fontWeight = FontWeight.Medium)
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                        }
                                    }
                                    Text("Tap to collapse", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else {
                                    Text("Tap to view items and quantities", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary)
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
    "sent" -> "Awaiting Supplier"
    "awaiting_sender_approval" -> "Awaiting Your Approval"
    "pending_delivery" -> "Pending Delivery"
    "rejected" -> "Rejected"
    "delivered" -> "Delivered"
    "cancelled" -> "Cancelled"
    else -> status.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

@Composable
private fun statusColor(status: String) = when (status) {
    "delivered" -> MaterialTheme.colorScheme.primary
    "rejected", "cancelled" -> MaterialTheme.colorScheme.error
    "awaiting_sender_approval", "sent" -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.onSurface
}

private fun formatOrderQty(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString()
    else String.format(Locale.getDefault(), "%.3f", value).trimEnd('0').trimEnd('.')
