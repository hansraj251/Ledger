package com.ledger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Storage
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ledger.app.cloudgroup.CloudAuthManager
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
import org.json.JSONArray
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SupplyScreen(
    onBack: () -> Unit,
    onCreatePurchaseOrder: (String) -> Unit = {}
) {
    val repository = remember { SupplierOrderRepository() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cachePrefs = remember(context) {
        context.getSharedPreferences("ledger_supplier_screen_cache", android.content.Context.MODE_PRIVATE)
    }
    val cacheUserId = remember(context) {
        CloudAuthManager(context.applicationContext).currentUser()?.userId.orEmpty()
    }
    val cachedScreen = remember(cachePrefs, cacheUserId) {
        readSupplyScreenCache(cachePrefs, cacheUserId)
    }

    var connections by remember { mutableStateOf(cachedScreen?.connections.orEmpty()) }
    var connectionStats by remember { mutableStateOf(cachedScreen?.stats.orEmpty()) }
    var cachedBuyerRequestCount by remember { mutableStateOf(cachedScreen?.buyerRequests ?: 0) }
    var cachedOutgoingRequestCount by remember { mutableStateOf(cachedScreen?.outgoingRequests ?: 0) }
    var incomingInvites by remember { mutableStateOf(emptyList<SupplierInviteRecord>()) }
    var outgoingInvites by remember { mutableStateOf(emptyList<SupplierInviteRecord>()) }
    var orders by remember { mutableStateOf(emptyList<SupplierOrderRecord>()) }
    var orderItems by remember { mutableStateOf<Map<String, List<SupplierOrderItemRecord>>>(emptyMap()) }
    var loadingOrderItemIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isLoading by remember { mutableStateOf(cachedScreen == null) }
    var isRefreshing by remember { mutableStateOf(false) }
    var hasFreshOrders by remember { mutableStateOf(false) }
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
        isRefreshing = true
        if (cachedScreen == null && connections.isEmpty() && incomingInvites.isEmpty() && outgoingInvites.isEmpty()) {
            isLoading = true
        }
        screenError = null
        try {
            val latestConnections = withContext(Dispatchers.IO) { repository.fetchMySupplierConnections() }
            val latestIncoming = withContext(Dispatchers.IO) { repository.fetchMySupplierInvites() }
            val latestOutgoing = withContext(Dispatchers.IO) { repository.fetchMyOutgoingSupplierInvites() }
            val latestOrders = withContext(Dispatchers.IO) { repository.fetchMyOrders() }
            val latestStats = latestConnections.associate { connection ->
                val linkedOrders = latestOrders.filter { it.connectionId == connection.connectionId }
                connection.connectionId to SupplyConnectionStats(
                    approval = linkedOrders.count {
                        it.status == "sent" || it.status == "awaiting_sender_approval"
                    },
                    delivery = linkedOrders.count { it.status == "pending_delivery" },
                    total = linkedOrders.size
                )
            }
            val previousOrdersById = orders.associateBy { it.orderId }
            val changedOrderIds = latestOrders
                .filter { latest -> previousOrdersById[latest.orderId]?.updatedAt != latest.updatedAt }
                .map { it.orderId }
                .toSet()
            connections = latestConnections
            connectionStats = latestStats
            incomingInvites = latestIncoming
            outgoingInvites = latestOutgoing
            cachedBuyerRequestCount = latestIncoming.size
            cachedOutgoingRequestCount = latestOutgoing.size
            orders = latestOrders
            if (changedOrderIds.isNotEmpty()) {
                orderItems = orderItems - changedOrderIds
            }
            hasFreshOrders = true
            if (cacheUserId.isNotBlank()) {
                saveSupplyScreenCache(
                    cachePrefs, cacheUserId, latestConnections, latestStats,
                    latestIncoming.size, latestOutgoing.size
                )
            }
            // Keep unchanged loaded lines; changed orders were invalidated above.
            orderItems = orderItems.filterKeys { id -> latestOrders.any { it.orderId == id } }
            loadingOrderItemIds = loadingOrderItemIds.intersect(latestOrders.map { it.orderId }.toSet())
        } catch (error: Exception) {
            screenError = error.message ?: "Unable to load Supply."
        } finally {
            isLoading = false
            isRefreshing = false
        }
    }

    fun ensureOrderItemsLoaded(orderId: String) {
        if (orderItems.containsKey(orderId) || orderId in loadingOrderItemIds) return
        loadingOrderItemIds = loadingOrderItemIds + orderId
        scope.launch {
            try {
                val loadedLines = withContext(Dispatchers.IO) {
                    repository.fetchOrderItems(orderId)
                }
                orderItems = orderItems + (orderId to loadedLines)
            } catch (error: Exception) {
                screenError = error.message ?: "Unable to load order items."
            } finally {
                loadingOrderItemIds = loadingOrderItemIds - orderId
            }
        }
    }

    LaunchedEffect(Unit) { refreshSupply() }

    // Preload item lines as soon as a connection's orders are opened. This
    // prevents an actionable order from briefly displaying a misleading (0).
    LaunchedEffect(selectedConnectionId, orders) {
        val connectionId = selectedConnectionId ?: return@LaunchedEffect
        orders.asSequence()
            .filter { it.connectionId == connectionId }
            .forEach { order -> ensureOrderItemsLoaded(order.orderId) }
    }

    val latestOrdersForPolling by rememberUpdatedState(orders)
    val latestItemsForPolling by rememberUpdatedState(orderItems)
    LaunchedEffect(selectedConnectionId) {
        if (selectedConnectionId != null) {
            while (true) {
                delay(10_000)
                try {
                    val refreshedOrders = withContext(Dispatchers.IO) {
                        repository.fetchMyOrders()
                    }
                    val oldById = latestOrdersForPolling.associateBy { it.orderId }
                    val changedIds = refreshedOrders
                        .filter { refreshed -> oldById[refreshed.orderId]?.updatedAt != refreshed.updatedAt }
                        .map { it.orderId }
                        .toSet()
                    orders = refreshedOrders
                    if (changedIds.isNotEmpty()) {
                        orderItems = latestItemsForPolling - changedIds
                    }
                } catch (_: Exception) {
                    // Keep the currently displayed order state; the next poll retries.
                }
            }
        }
    }

    BackHandler {
        if (selectedConnectionId != null) selectedConnectionId = null else onBack()
    }

    fun performOrderAction(order: SupplierOrderRecord, action: suspend () -> Unit) {
        scope.launch {
            busyOrderId = order.orderId
            screenError = null
            try {
                action()
                orderItems = orderItems - order.orderId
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
                    IconButton(onClick = { scope.launch { refreshSupply() } }, enabled = !isRefreshing) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        },
        floatingActionButton = {
            if (selectedConnection?.relationship == "buyer") {
                androidx.compose.material3.FloatingActionButton(
                    onClick = { onCreatePurchaseOrder(selectedConnection.connectionId) },
                    containerColor = MaterialTheme.colorScheme.primary
                ) {
                    Icon(
                        Icons.Outlined.Add,
                        contentDescription = "Create Purchase Order"
                    )
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (isRefreshing && connections.isNotEmpty()) {
                androidx.compose.material3.LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp)
                )
            }
            if (screenError != null) {
                Text(
                    screenError.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedConnectionId == null) {
                        if (isLoading && connections.isEmpty()) {
                            item(key = "supply-first-load") {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFFEFF6FF))
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Text(
                                            "Loading your buyers and suppliers…",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = Color(0xFF1E3A8A)
                                        )
                                    }
                                }
                            }
                        }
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
                            val stats = connectionStats[connection.connectionId]
                            val connectionOrders = orders.filter { it.connectionId == connection.connectionId }
                            val pendingApproval = if (hasFreshOrders) {
                                connectionOrders.count {
                                    it.status == "sent" || it.status == "awaiting_sender_approval"
                                }
                            } else stats?.approval ?: 0
                            val pendingDelivery = if (hasFreshOrders) {
                                connectionOrders.count { it.status == "pending_delivery" }
                            } else stats?.delivery ?: 0
                            val totalOrders = if (hasFreshOrders) connectionOrders.size else stats?.total ?: 0
                            val statusBorderColor = when {
                                pendingApproval > 0 && pendingDelivery > 0 -> Color(0xFFB91C1C)
                                pendingApproval > 0 -> Color(0xFFFCA5A5)
                                pendingDelivery > 0 -> Color(0xFFFDBA74)
                                else -> Color(0xFFBBF7D0)
                            }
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
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                border = androidx.compose.foundation.BorderStroke(1.5.dp, statusBorderColor),
                                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        androidx.compose.material3.Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = Color(0xFFEFF6FF)
                                        ) {
                                            Icon(
                                                Icons.Outlined.Storage,
                                                contentDescription = null,
                                                tint = Color(0xFF2563EB),
                                                modifier = Modifier.padding(11.dp).size(23.dp)
                                            )
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(
                                                if (connection.relationship == "buyer") "SUPPLIER" else "BUYER",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF64748B)
                                            )
                                            Text(
                                                connection.otherName,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF0F172A)
                                            )
                                            Text(
                                                connection.otherEmail,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color(0xFF64748B)
                                            )
                                        }
                                        Text("›", style = MaterialTheme.typography.headlineSmall, color = Color(0xFF64748B))
                                    }
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        SupplyMetricTile(
                                            "For Approval", pendingApproval,
                                            Color(0xFFDC2626), Modifier.weight(1f)
                                        )
                                        SupplyMetricTile(
                                            "For Delivery", pendingDelivery,
                                            Color(0xFFEA580C), Modifier.weight(1f)
                                        )
                                        SupplyMetricTile(
                                            "Orders", totalOrders,
                                            Color(0xFF2563EB), Modifier.weight(1f)
                                        )
                                    }
                                    Text(
                                        "Tap to view orders  ·  Long press to manage connection",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF64748B)
                                    )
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
                                itemsLoaded = orderItems.containsKey(order.orderId),
                                itemsLoading = order.orderId in loadingOrderItemIds,
                                expanded = expandedOrderId == order.orderId,
                                editing = partialEditingOrderId == order.orderId,
                                busy = busyOrderId == order.orderId,
                                revisedQuantities = revisedQuantities,
                                onToggleExpanded = {
                                    if (expandedOrderId == order.orderId) {
                                        expandedOrderId = null
                                    } else {
                                        expandedOrderId = order.orderId
                                        ensureOrderItemsLoaded(order.orderId)
                                    }
                                },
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

    editingConnection?.let { connection ->
        val editingSupplier = connection.relationship == "buyer"
        AlertDialog(
            onDismissRequest = { if (busyConnectionId == null) editingConnection = null },
            shape = RoundedCornerShape(28.dp),
            containerColor = Color.White,
            titleContentColor = Color(0xFF172033),
            textContentColor = Color(0xFF64748B),
            tonalElevation = 10.dp,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (editingSupplier) "SUPPLIER DETAILS" else "BUYER DETAILS",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF64748B)
                    )
                    Text(
                        if (editingSupplier) "Edit Supplier" else "Edit Buyer",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF172033)
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Update the display name used for this business connection.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF64748B)
                    )
                    OutlinedTextField(
                        value = connectionNameDraft,
                        onValueChange = { connectionNameDraft = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Business name") },
                        placeholder = { Text("Enter name") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = Color(0xFF172033),
                            fontWeight = FontWeight.SemiBold
                        ),
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color(0xFF172033),
                            unfocusedTextColor = Color(0xFF172033),
                            focusedContainerColor = Color.White,
                            unfocusedContainerColor = Color.White,
                            focusedBorderColor = Color(0xFF2563EB),
                            unfocusedBorderColor = Color(0xFFCBD5E1),
                            focusedLabelColor = Color(0xFF2563EB),
                            unfocusedLabelColor = Color(0xFF64748B),
                            cursorColor = Color(0xFF2563EB)
                        )
                    )
                }
            },
            confirmButton = {
                androidx.compose.material3.Button(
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
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF1D4ED8),
                        contentColor = Color.White,
                        disabledContainerColor = Color(0xFFCBD5E1),
                        disabledContentColor = Color.White
                    )
                ) {
                    if (busyConnectionId == connection.connectionId) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.size(8.dp))
                    }
                    Text(if (busyConnectionId == connection.connectionId) "Saving..." else "Save changes")
                }
            },
            dismissButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = busyConnectionId == null,
                        onClick = { editingConnection = null; deletingConnection = connection }
                    ) {
                        Text("Delete", color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { editingConnection = null }, enabled = busyConnectionId == null) {
                        Text("Cancel", color = Color(0xFF475569))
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

private data class SupplyConnectionStats(
    val approval: Int,
    val delivery: Int,
    val total: Int
)

private data class SupplyScreenCache(
    val connections: List<SupplierConnectionRecord>,
    val stats: Map<String, SupplyConnectionStats>,
    val buyerRequests: Int,
    val outgoingRequests: Int
)

private fun readSupplyScreenCache(
    prefs: android.content.SharedPreferences,
    userId: String
): SupplyScreenCache? {
    if (userId.isBlank()) return null
    return try {
        val raw = prefs.getString("user_$userId", null) ?: return null
        val root = JSONObject(raw)
        val connectionArray = root.optJSONArray("connections") ?: JSONArray()
        val cachedConnections = buildList<SupplierConnectionRecord> {
            for (index in 0 until connectionArray.length()) {
                val item = connectionArray.optJSONObject(index) ?: continue
                val id = item.optString("id")
                if (id.isNotBlank()) {
                    add(
                        SupplierConnectionRecord(
                            connectionId = id,
                            otherUserId = item.optString("otherUserId"),
                            otherName = item.optString("name"),
                            otherEmail = item.optString("email"),
                            relationship = item.optString("relationship"),
                            createdAt = item.optString("createdAt")
                        )
                    )
                }
            }
        }
        val statsArray = root.optJSONArray("stats") ?: JSONArray()
        val cachedStats = buildMap {
            for (index in 0 until statsArray.length()) {
                val item = statsArray.optJSONObject(index) ?: continue
                val id = item.optString("id")
                if (id.isNotBlank()) {
                    put(
                        id,
                        SupplyConnectionStats(
                            item.optInt("approval"),
                            item.optInt("delivery"),
                            item.optInt("total")
                        )
                    )
                }
            }
        }
        SupplyScreenCache(
            cachedConnections,
            cachedStats,
            root.optInt("buyerRequests"),
            root.optInt("outgoingRequests")
        )
    } catch (_: Exception) {
        null
    }
}

private fun saveSupplyScreenCache(
    prefs: android.content.SharedPreferences,
    userId: String,
    connections: List<SupplierConnectionRecord>,
    stats: Map<String, SupplyConnectionStats>,
    buyerRequests: Int,
    outgoingRequests: Int
) {
    if (userId.isBlank()) return
    val root = JSONObject()
    val connectionArray = JSONArray()
    connections.forEach { connection ->
        connectionArray.put(
            JSONObject()
                .put("id", connection.connectionId)
                .put("otherUserId", connection.otherUserId)
                .put("createdAt", connection.createdAt)
                .put("relationship", connection.relationship)
                .put("name", connection.otherName)
                .put("email", connection.otherEmail)
        )
    }
    val statsArray = JSONArray()
    stats.forEach { (id, value) ->
        statsArray.put(
            JSONObject()
                .put("id", id)
                .put("approval", value.approval)
                .put("delivery", value.delivery)
                .put("total", value.total)
        )
    }
    root.put("connections", connectionArray)
    root.put("stats", statsArray)
    root.put("buyerRequests", buyerRequests)
    root.put("outgoingRequests", outgoingRequests)
    prefs.edit().putString("user_$userId", root.toString()).apply()
}

@Composable
private fun SupplyMetricTile(
    label: String,
    value: Int,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .clip(RoundedCornerShape(13.dp))
            .background(Color(0xFFF8FAFC), RoundedCornerShape(13.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            value.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
            color = tint
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF64748B),
            maxLines = 1
        )
    }
}

@Composable
private fun SupplierPurchaseOrderCard(
    order: SupplierOrderRecord,
    repository: SupplierOrderRepository,
    lines: List<SupplierOrderItemRecord>,
    itemsLoaded: Boolean,
    itemsLoading: Boolean,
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
                Text(statusLabel(order.status, order.viewerRole), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
            if (order.note.isNotBlank()) Text("Note: ${order.note}", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(
                onClick = onToggleExpanded,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    when {
                        expanded && itemsLoaded -> "Hide Items (${lines.size})"
                        itemsLoading -> "Loading items…"
                        itemsLoaded -> "View Items (${lines.size})"
                        else -> "View Items"
                    }
                )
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
                        enabled = !busy && !editing, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp)) { Text("Accept") }
                    OutlinedButton(onClick = { onStartPartial(lines) }, enabled = !busy && !editing && lines.isNotEmpty(),
                        modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp)) { Text("Partial") }
                    OutlinedButton(onClick = { onAction { repository.respondToOrder(order.orderId, "reject") } },
                        enabled = !busy && !editing, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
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
                        val requestedByLineId = lines.associate { it.lineId to it.requestedQuantity }
                        val hasActualReduction = revised.any { revisedLine ->
                            revisedLine.quantity < (requestedByLineId[revisedLine.lineId] ?: Double.NEGATIVE_INFINITY)
                        }
                        if (revised.size != lines.size || revised.any { it.quantity < 0.0 } ||
                            revised.any { line -> line.quantity > (requestedByLineId[line.lineId] ?: Double.NEGATIVE_INFINITY) } ||
                            revised.none { it.quantity > 0.0 } || !hasActualReduction) {
                            onError(
                                if (!hasActualReduction) {
                                    "Reduce at least one item quantity before sending for approval."
                                } else {
                                    "Enter valid revised quantities. At least one item must remain above zero."
                                }
                            )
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

private fun statusLabel(status: String, viewerRole: String): String = when (status) {
    // The same database status is described from the current viewer's perspective.
    "sent" -> if (viewerRole == "buyer") "Sent · Awaiting Supplier" else "Awaiting Your Response"
    "awaiting_sender_approval" -> if (viewerRole == "buyer") "Awaiting Your Approval" else "Awaiting Buyer Approval"
    "pending_delivery" -> if (viewerRole == "buyer") "Accepted · Awaiting Delivery" else "Accepted · Ready to Deliver"
    "rejected" -> if (viewerRole == "buyer") "Rejected by Supplier" else "You Rejected"
    "delivered" -> if (viewerRole == "buyer") "Delivered by Supplier" else "You Delivered"
    "cancelled" -> "Cancelled"
    else -> status.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun qty(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString()
    else String.format(Locale.getDefault(), "%.3f", value).trimEnd('0').trimEnd('.')
