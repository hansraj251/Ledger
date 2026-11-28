package com.ledger.app.ui

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.*
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ledger.app.data.LedgerDatabaseProvider
import com.ledger.app.data.StockItemEntity
import com.ledger.app.data.StockMovementEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private fun stockDateLabel(time: Long): String =
    SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(time))

private fun stockQuantity(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString()
    else String.format(Locale.getDefault(), "%.3f", value).trimEnd('0').trimEnd('.')

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun StockManagementScreen(onBack: () -> Unit, onDataChanged: () -> Unit = {}) {
    val context = LocalContext.current
    val database = remember(context) { LedgerDatabaseProvider.get(context) }
    val itemDao = remember(database) { database.stockItemDao() }
    val movementDao = remember(database) { database.stockMovementDao() }
    val scope = rememberCoroutineScope()

    var stockItems by remember { mutableStateOf(emptyList<StockItemEntity>()) }
    var quantities by remember { mutableStateOf<Map<Long, Double>>(emptyMap()) }
    var selectedItem by remember { mutableStateOf<StockItemEntity?>(null) }
    var movements by remember { mutableStateOf(emptyList<StockMovementEntity>()) }

    var itemDialog by rememberSaveable { mutableStateOf(false) }
    var editingItemId by rememberSaveable { mutableStateOf<Long?>(null) }
    var itemName by rememberSaveable { mutableStateOf("") }
    var itemDescription by rememberSaveable { mutableStateOf("") }
    var itemUnit by rememberSaveable { mutableStateOf("Pcs") }
    var minimumText by rememberSaveable { mutableStateOf("0") }
    var openingText by rememberSaveable { mutableStateOf("") }
    var itemError by rememberSaveable { mutableStateOf("") }

    var movementDialog by rememberSaveable { mutableStateOf(false) }
    var movementType by rememberSaveable { mutableStateOf("IN") }
    var editingMovementId by rememberSaveable { mutableStateOf<Long?>(null) }
    var movementQuantityText by rememberSaveable { mutableStateOf("") }
    var movementDate by rememberSaveable { mutableStateOf(System.currentTimeMillis()) }
    var movementNote by rememberSaveable { mutableStateOf("") }
    var movementError by rememberSaveable { mutableStateOf("") }

    var itemDeleteTarget by remember { mutableStateOf<StockItemEntity?>(null) }
    var movementDeleteTarget by remember { mutableStateOf<StockMovementEntity?>(null) }

    fun reloadItems() {
        scope.launch {
            val all = itemDao.getAll()
            stockItems = all
            quantities = all.associate { it.id to itemDao.getCurrentQuantity(it.id) }
        }
    }
    fun reloadMovements(itemId: Long) {
        scope.launch {
            movements = movementDao.getByItemId(itemId)
            quantities = quantities + (itemId to itemDao.getCurrentQuantity(itemId))
            stockItems = itemDao.getAll()
        }
    }
    fun resetItem() {
        editingItemId = null; itemName = ""; itemDescription = ""; itemUnit = "Pcs"
        minimumText = "0"; openingText = ""; itemError = ""
    }
    fun editItem(item: StockItemEntity) {
        editingItemId = item.id; itemName = item.name; itemDescription = item.description
        itemUnit = item.unit; minimumText = item.minimumStock.toString()
        openingText = ""; itemError = ""; itemDialog = true
    }
    fun resetMovement(type: String) {
        movementType = type; editingMovementId = null; movementQuantityText = ""
        movementDate = System.currentTimeMillis(); movementNote = ""; movementError = ""
        movementDialog = true
    }
    fun editMovement(movement: StockMovementEntity) {
        editingMovementId = movement.id; movementType = movement.movementType
        movementQuantityText = movement.quantity.toString(); movementDate = movement.movementDate
        movementNote = movement.note; movementError = ""; movementDialog = true
    }

    LaunchedEffect(Unit) { reloadItems() }
    BackHandler(onBack = {
        if (selectedItem != null) { selectedItem = null; movements = emptyList() } else onBack()
    })
    val activeItem = selectedItem?.let { chosen -> stockItems.firstOrNull { it.id == chosen.id } ?: chosen }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(activeItem?.name ?: "Stock", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (activeItem != null) { selectedItem = null; movements = emptyList() } else onBack()
                    }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (activeItem != null) {
                        IconButton(onClick = { editItem(activeItem) }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Edit item")
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (activeItem == null) ExtendedFloatingActionButton(
                onClick = { resetItem(); itemDialog = true },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text("Add Item", fontWeight = FontWeight.SemiBold) }
            )
        }
    ) { padding ->
        if (activeItem == null) {
            val lowCount = stockItems.count { (quantities[it.id] ?: 0.0) <= it.minimumStock }
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 100.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Inventory2, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                Spacer(Modifier.width(8.dp))
                                Text("STOCK OVERVIEW", style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            Text(stockItems.size.toString(), style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text("Total items", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f))
                            HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.16f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Low stock items", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f))
                                    Text(lowCount.toString(), fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("Tracking", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f))
                                    Text("IN / OUT", fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                            }
                        }
                    }
                }
                if (stockItems.isEmpty()) {
                    item {
                        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Column(Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Outlined.Inventory2, contentDescription = null,
                                    modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                                Text("No stock items yet", style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold)
                                Text("Add an item to start tracking your stock.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    items(stockItems, key = { it.id }) { item ->
                        val balance = quantities[item.id] ?: 0.0
                        val low = balance <= item.minimumStock
                        Card(
                            modifier = Modifier.fillMaxWidth().combinedClickable(
                                onClick = { selectedItem = item; reloadMovements(item.id) },
                                onLongClick = { itemDeleteTarget = item }
                            ),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(item.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                        if (item.description.isNotBlank()) Text(item.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("${stockQuantity(balance)} ${item.unit}",
                                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                            color = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                                        if (low) Text("Low stock", style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error)
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                                Text("Minimum: ${stockQuantity(item.minimumStock)} ${item.unit}  ·  Tap to view history, hold to delete",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        } else {
            val item = activeItem
            val balance = quantities[item.id] ?: 0.0
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                item {
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("CURRENT STOCK", style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text("${stockQuantity(balance)} ${item.unit}", style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text("Minimum level: ${stockQuantity(item.minimumStock)} ${item.unit}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { resetMovement("IN") }, modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)) {
                            Icon(Icons.Outlined.Add, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Stock IN")
                        }
                        OutlinedButton(onClick = { resetMovement("OUT") }, modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)) {
                            Icon(Icons.Outlined.Remove, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Stock OUT")
                        }
                    }
                }
                item { Text("Stock History", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                if (movements.isEmpty()) {
                    item {
                        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Text("No stock movements recorded.", modifier = Modifier.padding(20.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    items(movements, key = { it.id }) { movement ->
                        Card(
                            modifier = Modifier.fillMaxWidth().combinedClickable(
                                onClick = { editMovement(movement) },
                                onLongClick = { movementDeleteTarget = movement }
                            ),
                            shape = RoundedCornerShape(17.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                        ) {
                            Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(if (movement.movementType == "IN") Icons.Outlined.Add else Icons.Outlined.Remove,
                                    contentDescription = null,
                                    tint = if (movement.movementType == "IN") Color(0xFF16834A) else MaterialTheme.colorScheme.error)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(if (movement.movementType == "IN") "Stock IN" else "Stock OUT", fontWeight = FontWeight.SemiBold)
                                    Text(stockDateLabel(movement.movementDate), style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (movement.note.isNotBlank()) Text(movement.note,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                                }
                                Text((if (movement.movementType == "IN") "+" else "−") +
                                    "${stockQuantity(movement.quantity)} ${item.unit}",
                                    fontWeight = FontWeight.Bold,
                                    color = if (movement.movementType == "IN") Color(0xFF16834A) else MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (itemDialog) {
        val win = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        SideEffect { win?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)) }
        Dialog(onDismissRequest = { itemDialog = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth().padding(horizontal = 18.dp).heightIn(max = 700.dp),
                shape = RoundedCornerShape(28.dp), color = Color.White, contentColor = Color(0xFF171717), tonalElevation = 0.dp) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Text(if (editingItemId == null) "Add Stock Item" else "Edit Stock Item",
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color(0xFF171717))
                    OutlinedTextField(itemName, { itemName = it }, label = { Text("Item name") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                    OutlinedTextField(itemDescription, { itemDescription = it }, label = { Text("Description (optional)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(itemUnit, { itemUnit = it }, label = { Text("Unit") },
                            placeholder = { Text("Pcs / Kg / Box") }, singleLine = true,
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(minimumText, { minimumText = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text("Minimum stock") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp))
                    }
                    if (editingItemId == null) OutlinedTextField(openingText,
                        { openingText = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Opening stock (optional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                    if (itemError.isNotBlank()) Text(itemError, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { itemDialog = false }, modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)) { Text("Cancel") }
                        Button(onClick = {
                            val min = minimumText.toDoubleOrNull()
                            val opening = openingText.toDoubleOrNull() ?: 0.0
                            when {
                                itemName.isBlank() -> itemError = "Enter an item name."
                                itemUnit.isBlank() -> itemError = "Enter a unit."
                                min == null || min < 0.0 -> itemError = "Enter a valid minimum stock."
                                opening < 0.0 -> itemError = "Opening stock cannot be negative."
                                else -> scope.launch {
                                    try {
                                        if (editingItemId == null) {
                                            val newId = itemDao.insert(StockItemEntity(
                                                name = itemName.trim(), description = itemDescription.trim(),
                                                unit = itemUnit.trim(), minimumStock = min))
                                            if (opening > 0.0) movementDao.insert(StockMovementEntity(
                                                itemId = newId, movementType = "IN", quantity = opening,
                                                movementDate = System.currentTimeMillis(), note = "Opening stock"))
                                        } else {
                                            val old = stockItems.firstOrNull { it.id == editingItemId }
                                            val movementCount = itemDao.movementCount(editingItemId!!)
                                            if (old != null && old.unit != itemUnit.trim() && movementCount > 0) {
                                                itemError = "Unit cannot be changed after stock movements have been recorded."
                                                return@launch
                                            }
                                            itemDao.update(StockItemEntity(
                                                id = editingItemId!!, name = itemName.trim(),
                                                description = itemDescription.trim(), unit = itemUnit.trim(),
                                                minimumStock = min, createdAt = old?.createdAt ?: System.currentTimeMillis()))
                                        }
                                        itemDialog = false; reloadItems()
                                        selectedItem?.id?.let { reloadMovements(it) }
                                        onDataChanged()
                                    } catch (e: Exception) {
                                        itemError = if (e.message.orEmpty().contains("UNIQUE", true))
                                            "An item with this name already exists."
                                        else "Unable to save item. Please check the details."
                                    }
                                }
                            }
                        }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                            Text(if (editingItemId == null) "Save Item" else "Update Item")
                        }
                    }
                }
            }
        }
    }

    if (movementDialog) {
        val win = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        SideEffect { win?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)) }
        Dialog(onDismissRequest = { movementDialog = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth().padding(horizontal = 18.dp).heightIn(max = 680.dp),
                shape = RoundedCornerShape(28.dp), color = Color.White, contentColor = Color(0xFF171717), tonalElevation = 0.dp) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Text(if (editingMovementId == null) if (movementType == "IN") "Add Stock IN" else "Add Stock OUT" else "Edit Stock Movement",
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color(0xFF171717))
                    Text(activeItem?.name.orEmpty(), color = Color(0xFF555555))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = movementType == "IN", onClick = { movementType = "IN" },
                            label = { Text("Stock IN") }, modifier = Modifier.weight(1f))
                        FilterChip(selected = movementType == "OUT", onClick = { movementType = "OUT" },
                            label = { Text("Stock OUT") }, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(movementQuantityText,
                        { movementQuantityText = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Quantity (${activeItem?.unit.orEmpty()})") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                    OutlinedButton(onClick = {
                        val cal = Calendar.getInstance().apply { timeInMillis = movementDate }
                        DatePickerDialog(context, { _, y, m, d ->
                            movementDate = Calendar.getInstance().apply {
                                set(y, m, d, 12, 0, 0); set(Calendar.MILLISECOND, 0)
                            }.timeInMillis
                        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
                    }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Outlined.CalendarMonth, contentDescription = null); Spacer(Modifier.width(8.dp))
                        Text("Date: ${stockDateLabel(movementDate)}")
                    }
                    OutlinedTextField(movementNote, { movementNote = it }, label = { Text("Note (optional)") },
                        modifier = Modifier.fillMaxWidth(), maxLines = 3, shape = RoundedCornerShape(14.dp))
                    if (movementError.isNotBlank()) Text(movementError, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { movementDialog = false }, modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)) { Text("Cancel") }
                        Button(onClick = {
                            val qty = movementQuantityText.toDoubleOrNull()
                            val itemId = activeItem?.id
                            when {
                                itemId == null -> movementError = "Select an item."
                                qty == null || qty <= 0.0 -> movementError = "Enter a valid quantity."
                                else -> scope.launch {
                                    val old = editingMovementId?.let { movementDao.getById(it) }
                                    val current = itemDao.getCurrentQuantity(itemId)
                                    val available = if (old == null) current else
                                        if (old.movementType == "IN") current - old.quantity else current + old.quantity
                                    if (movementType == "OUT" && qty > available + 0.0000001) {
                                        movementError = "Stock OUT cannot exceed available stock (${stockQuantity(available)} ${activeItem?.unit})."
                                    } else {
                                        val record = StockMovementEntity(
                                            id = editingMovementId ?: 0L, itemId = itemId, movementType = movementType,
                                            quantity = qty, movementDate = movementDate, note = movementNote.trim(),
                                            createdAt = old?.createdAt ?: System.currentTimeMillis())
                                        if (editingMovementId == null) movementDao.insert(record) else movementDao.update(record)
                                        movementDialog = false; reloadMovements(itemId); reloadItems(); onDataChanged()
                                    }
                                }
                            }
                        }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                            Text(if (editingMovementId == null) "Save" else "Update")
                        }
                    }
                }
            }
        }
    }

    itemDeleteTarget?.let { target ->
        AlertDialog(onDismissRequest = { itemDeleteTarget = null }, containerColor = Color.White,
            titleContentColor = Color(0xFF171717), textContentColor = Color(0xFF444444),
            title = { Text("Delete stock item?") },
            text = { Text("Delete '${target.name}'? Items with stock movement history cannot be deleted.") },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        if (itemDao.movementCount(target.id) == 0) {
                            itemDao.delete(target); reloadItems(); onDataChanged()
                        }
                        itemDeleteTarget = null
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { itemDeleteTarget = null }) { Text("Cancel") } })
    }

    movementDeleteTarget?.let { target ->
        AlertDialog(onDismissRequest = { movementDeleteTarget = null }, containerColor = Color.White,
            titleContentColor = Color(0xFF171717), textContentColor = Color(0xFF444444),
            title = { Text("Delete stock movement?") },
            text = { Text("This movement will be removed and the current stock balance will be recalculated.") },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        movementDao.delete(target)
                        activeItem?.id?.let { reloadMovements(it); reloadItems() }
                        movementDeleteTarget = null; onDataChanged()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { movementDeleteTarget = null }) { Text("Cancel") } })
    }
}
