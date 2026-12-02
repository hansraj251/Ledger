package com.ledger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.PointOfSale
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.ledger.app.data.LedgerDatabaseProvider
import com.ledger.app.data.SalesEntryEntity
import com.ledger.app.data.PurchaseEntryEntity
import com.ledger.app.data.StockItemEntity
import java.util.Calendar
import java.util.Locale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)

@Composable
fun SalesDashboardScreen(
    onBack: () -> Unit,
    onSectionBack: () -> Unit = onBack,
    isPremium: Boolean = false,
    onPartiesClick: () -> Unit = onBack,
    onExpensesClick: () -> Unit = {},
    onGroupSharingClick: () -> Unit = {},
    onCalculateClick: () -> Unit = {},
    onWriteClick: () -> Unit = {},
    onDataChanged: () -> Unit = {},
    onPlayClick: () -> Unit = {},
    onChatClick: () -> Unit = {},
    onFeatureClick: () -> Unit = {},
    onLedgerClick: () -> Unit = {},
    onBusinessClick: () -> Unit = {},
    createOrderForSupplierConnectionId: String? = null,
    onSupplierOrderScreenOpened: () -> Unit = {}
) {
    var showSalesEntries by rememberSaveable { mutableStateOf(false) }
    var showPurchaseEntries by rememberSaveable { mutableStateOf(false) }
    var showStockManagement by rememberSaveable { mutableStateOf(false) }
    var pendingSupplierOrderId by rememberSaveable { mutableStateOf<String?>(null) }
    var showOrdersScreen by rememberSaveable { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val database = remember(context) { LedgerDatabaseProvider.get(context) }
    var salesEntries by remember { mutableStateOf(emptyList<SalesEntryEntity>()) }

    LaunchedEffect(createOrderForSupplierConnectionId) {
        val supplierId = createOrderForSupplierConnectionId
        if (!supplierId.isNullOrBlank()) {
            pendingSupplierOrderId = supplierId
            showStockManagement = true
            onSupplierOrderScreenOpened()
        }
    }

    LaunchedEffect(showSalesEntries) {
        if (!showSalesEntries) salesEntries = database.salesEntryDao().getAll()
    }
    var purchaseEntries by remember { mutableStateOf(emptyList<PurchaseEntryEntity>()) }
    LaunchedEffect(showPurchaseEntries) {
        if (!showPurchaseEntries) purchaseEntries = database.purchaseEntryDao().getAll()
    }
    var stockItems by remember { mutableStateOf(emptyList<StockItemEntity>()) }
    var stockBalances by remember { mutableStateOf<Map<Long, Double>>(emptyMap()) }
    LaunchedEffect(showStockManagement) {
        if (!showStockManagement) {
            val allItems = database.stockItemDao().getAll()
            stockItems = allItems
            stockBalances = allItems.associate { it.id to database.stockItemDao().getCurrentQuantity(it.id) }
        }
    }
    val now = Calendar.getInstance()
    val monthStart = (now.clone() as Calendar).apply {
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val monthEnd = (now.clone() as Calendar).apply {
        set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
        set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
    }.timeInMillis
    val thisMonthSales = salesEntries.filter { it.entryDate in monthStart..monthEnd }
    val thisMonthTotal = thisMonthSales.sumOf { it.totalAmount }
    val thisMonthGst = thisMonthSales.sumOf { it.gstAmount }
    val thisMonthPurchases = purchaseEntries.filter { it.entryDate in monthStart..monthEnd }
    val thisMonthPurchaseTotal = thisMonthPurchases.sumOf { it.totalAmount }
    val thisMonthPurchaseGst = thisMonthPurchases.sumOf { it.gstAmount }
    val lowStockCount = stockItems.count { (stockBalances[it.id] ?: 0.0) <= it.minimumStock }
    val currencyFormat = remember { java.text.NumberFormat.getCurrencyInstance(Locale("en", "IN")) }
    fun money(value: Double): String = currencyFormat.format(value)

    if (showSalesEntries) {
        SalesEntryScreen(onBack = { showSalesEntries = false }, onDataChanged = onDataChanged)
    } else if (showPurchaseEntries) {
        PurchaseEntryScreen(onBack = { showPurchaseEntries = false }, onDataChanged = onDataChanged)
    } else if (showStockManagement) {
        StockManagementScreen(
            onBack = { showStockManagement = false },
            onDataChanged = onDataChanged,
            initialSupplierConnectionId = pendingSupplierOrderId,
            onInitialSupplierLoaded = { pendingSupplierOrderId = null }
        )
    } else if (showOrdersScreen) {
        OrdersScreen(onBack = { showOrdersScreen = false })
    } else {
        BackHandler(onBack = onSectionBack)
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Sales & Inventory", fontWeight = FontWeight.SemiBold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, contentDescription = "Back") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                )
            },
            bottomBar = {
                LedgerBottomNavigation(
                    selectedTab = "sales", isPremium = isPremium,
                    onPartiesClick = onPartiesClick, onExpensesClick = onExpensesClick,
                    onGroupSharingClick = onGroupSharingClick, onCalculateClick = onCalculateClick,
                    onWriteClick = onWriteClick, onSalesClick = {}, onPlayClick = onPlayClick, onChatClick = onChatClick,
                onFeatureClick = onFeatureClick,
                    onLedgerClick = onLedgerClick, onBusinessClick = onBusinessClick
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(innerPadding).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { showSalesEntries = true },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Icon(Icons.Outlined.PointOfSale, contentDescription = null,
                                modifier = Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Sales", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        Text("This Month", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold)
    }
    Text("Record and review sales entries",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        softWrap = false)
}
                        }
                        Divider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(money(thisMonthTotal), style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Sales entries", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(thisMonthSales.size.toString(), fontWeight = FontWeight.SemiBold)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("GST collected", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(money(thisMonthGst), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { showPurchaseEntries = true },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Icon(Icons.Outlined.ShoppingCart, contentDescription = null,
                                modifier = Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Purchase", style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold)
        Text("This Month", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold)
    }
    Text("Record and review purchase entries",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        softWrap = false)
}
                        }
                        Divider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(money(thisMonthPurchaseTotal), style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Purchase entries", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(thisMonthPurchases.size.toString(), fontWeight = FontWeight.SemiBold)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("GST paid", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(money(thisMonthPurchaseGst), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { showStockManagement = true },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Icon(Icons.Outlined.Inventory2, contentDescription = null,
                                modifier = Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text("Stock", style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold)
                                Text("Manage items and stock movements",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Divider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Total items", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(stockItems.size.toString(), fontWeight = FontWeight.SemiBold)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Low stock", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(lowStockCount.toString(), fontWeight = FontWeight.SemiBold,
                                    color = if (lowStockCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { showOrdersScreen = true },
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            Icons.Outlined.ReceiptLong,
                            contentDescription = null,
                            modifier = Modifier.size(30.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Orders", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold)
                            Text("Track sent and received purchase orders and their status",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: (() -> Unit)? = null
) {
    val clickModifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Card(
        modifier = Modifier.fillMaxWidth().then(clickModifier),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
