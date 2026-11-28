package com.ledger.app.ui

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ReceiptLong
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
import com.ledger.app.data.PurchaseEntryEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private fun purchaseDateLabel(time: Long): String =
    SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(time))

private fun purchaseMoney(value: Double): String =
    "₹" + String.format(Locale.getDefault(), "%,.2f", value)

private fun salesMonthBounds(time: Long): Pair<Long, Long> {
    val start = Calendar.getInstance().apply {
        timeInMillis = time
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val end = (start.clone() as Calendar).apply {
        set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
        set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
    }
    return start.timeInMillis to end.timeInMillis
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PurchaseEntryScreen(onBack: () -> Unit, onDataChanged: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val database = remember(context) { LedgerDatabaseProvider.get(context) }
    val dao = remember(database) { database.purchaseEntryDao() }
    val scope = rememberCoroutineScope()

    var entries by remember { mutableStateOf(emptyList<PurchaseEntryEntity>()) }
    var editor by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleteTarget by remember { mutableStateOf<PurchaseEntryEntity?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var totalText by rememberSaveable { mutableStateOf("") }
    var gstMode by rememberSaveable { mutableStateOf("PERCENTAGE") }
    var rateText by rememberSaveable {
        mutableStateOf(context.getSharedPreferences("purchase_entry_preferences", android.content.Context.MODE_PRIVATE)
            .getString("last_gst_rate", "18") ?: "18")
    }
    var manualGstText by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var entryDate by rememberSaveable { mutableStateOf(System.currentTimeMillis()) }
    var error by rememberSaveable { mutableStateOf("") }
    var activeFilter by rememberSaveable { mutableStateOf("MONTH") }
    var filterMonth by rememberSaveable { mutableIntStateOf(Calendar.getInstance().get(Calendar.MONTH)) }
    var filterMonthYear by rememberSaveable { mutableIntStateOf(Calendar.getInstance().get(Calendar.YEAR)) }
    var filterYear by rememberSaveable { mutableIntStateOf(Calendar.getInstance().get(Calendar.YEAR)) }
    var showMonthPicker by rememberSaveable { mutableStateOf(false) }
    var showYearPicker by rememberSaveable { mutableStateOf(false) }

    fun reload() { scope.launch { entries = dao.getAll() } }
    fun reset() {
        editingId = null
        title = ""
        totalText = ""
        gstMode = "PERCENTAGE"
        // Keep the last entered GST rate for the next sale.
        manualGstText = ""
        note = ""
        entryDate = System.currentTimeMillis()
        error = ""
    }
    fun edit(item: PurchaseEntryEntity) {
        editingId = item.id
        title = if (item.title == "Today's Purchase") "" else item.title
        totalText = item.totalAmount.toString()
        gstMode = item.gstMode
        rateText = item.gstRate.toString()
        manualGstText = item.gstAmount.toString()
        note = item.note
        entryDate = item.entryDate
        error = ""
        editor = true
    }

    LaunchedEffect(Unit) { reload() }

    val total = totalText.toDoubleOrNull() ?: 0.0
    val rate = rateText.toDoubleOrNull() ?: 0.0
    val previewGst = if (gstMode == "PERCENTAGE") {
        if (rate in 0.0..100.0 && total > 0.0) total * rate / (100.0 + rate) else 0.0
    } else (manualGstText.toDoubleOrNull() ?: 0.0).coerceIn(0.0, total)

    val filterStart: Long
    val filterEnd: Long
    if (activeFilter == "MONTH") {
        val start = Calendar.getInstance().apply {
            set(filterMonthYear, filterMonth, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val end = (start.clone() as Calendar).apply {
            set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
            set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
        }
        filterStart = start.timeInMillis
        filterEnd = end.timeInMillis
    } else {
        val start = Calendar.getInstance().apply {
            set(filterYear, Calendar.JANUARY, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val end = Calendar.getInstance().apply {
            set(filterYear, Calendar.DECEMBER, 31, 23, 59, 59)
            set(Calendar.MILLISECOND, 999)
        }
        filterStart = start.timeInMillis
        filterEnd = end.timeInMillis
    }
    val filteredEntries = entries.filter { it.entryDate in filterStart..filterEnd }
    val monthTotal = filteredEntries.sumOf { it.totalAmount }
    val monthGst = filteredEntries.sumOf { it.gstAmount }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Purchase", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { reset(); editor = true },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text("Today's Purchase", fontWeight = FontWeight.SemiBold) }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.ReceiptLong, contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Spacer(Modifier.width(8.dp))
                            Text("THIS MONTH", style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Text(purchaseMoney(monthTotal), style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        HorizontalDivider(color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.16f))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Purchase entries", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f))
                                Text(filteredEntries.size.toString(), fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("GST paid", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f))
                                Text(purchaseMoney(monthGst), fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(
                        modifier = Modifier.weight(1f),
                        selected = activeFilter == "MONTH",
                        onClick = {
                            if (activeFilter == "MONTH") showMonthPicker = true else activeFilter = "MONTH"
                        },
                        label = {
                            Text(
                                if (activeFilter == "MONTH")
                                    "${java.text.DateFormatSymbols.getInstance().months[filterMonth].take(3)} $filterMonthYear"
                                else "This Month",
                                maxLines = 1
                            )
                        }
                    )
                    FilterChip(
                        modifier = Modifier.weight(1f),
                        selected = activeFilter == "YEAR",
                        onClick = {
                            if (activeFilter == "YEAR") showYearPicker = true else activeFilter = "YEAR"
                        },
                        label = {
                            Text(if (activeFilter == "YEAR") filterYear.toString() else "This Year",
                                maxLines = 1)
                        }
                    )
                }
            }
            if (filteredEntries.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 30.dp, horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.ReceiptLong, contentDescription = null,
                                modifier = Modifier.size(38.dp), tint = MaterialTheme.colorScheme.primary)
                            Text("No purchases recorded yet", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold)
                            Text("Add today's total purchase to start your purchase history.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                items(filteredEntries, key = { it.id }) { item ->
                    Card(
                        modifier = Modifier.fillMaxWidth().combinedClickable(
                            onClick = { edit(item) },
                            onLongClick = { deleteTarget = item }
                        ),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(item.title.ifBlank { purchaseDateLabel(item.entryDate) },
                                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                }
                                Text(purchaseMoney(item.totalAmount), style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Taxable value", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(purchaseMoney(item.taxableAmount), style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("GST", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(purchaseMoney(item.gstAmount), style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium)
                                }
                            }
                            if (item.note.isNotBlank()) {
                                Text(item.note, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                            }
                        }
                    }
                }
            }
        }
    }

    if (editor) {
        val purchaseDialogWindow = (androidx.compose.ui.platform.LocalView.current.parent
            as? androidx.compose.ui.window.DialogWindowProvider)?.window
        SideEffect {
            purchaseDialogWindow?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            )
        }
        Dialog(onDismissRequest = { editor = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).heightIn(max = 720.dp),
                shape = RoundedCornerShape(28.dp),
                color = Color(0xFFFFFFFF),
                contentColor = Color(0xFF171717),
                tonalElevation = 0.dp
            ) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Text(if (editingId == null) "Today's Purchase" else "Edit Purchase",
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        color = Color(0xFF171717))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = title, onValueChange = { title = it },
                            label = { Text("Title (optional)") }, placeholder = { Text("Today's Purchase") },
                            singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(13.dp)
                        )
                        OutlinedTextField(
                            value = note, onValueChange = { note = it },
                            label = { Text("Note") }, placeholder = { Text("Optional") },
                            singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(13.dp)
                        )
                    }
                    OutlinedTextField(
                        value = totalText,
                        onValueChange = { totalText = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Total purchase amount (GST inclusive)") }, placeholder = { Text("0.00") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)
                    )
                    Text("GST calculation", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = gstMode == "PERCENTAGE", onClick = { gstMode = "PERCENTAGE" },
                            label = { Text("GST rate") })
                        FilterChip(selected = gstMode == "MANUAL", onClick = { gstMode = "MANUAL" },
                            label = { Text("Manual GST") })
                    }
                    if (gstMode == "PERCENTAGE") {
                        OutlinedTextField(value = rateText,
                            onValueChange = {
                                val cleaned = it.filter { c -> c.isDigit() || c == '.' }
                                rateText = cleaned
                                context.getSharedPreferences("purchase_entry_preferences", android.content.Context.MODE_PRIVATE)
                                    .edit().putString("last_gst_rate", cleaned).apply()
                            },
                            label = { Text("GST rate (%)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                    } else {
                        OutlinedTextField(value = manualGstText,
                            onValueChange = { manualGstText = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text("GST amount") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFFFFF)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE7E7E7)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Taxable value", color = Color(0xFF303030))
                                Text(purchaseMoney((total - previewGst).coerceAtLeast(0.0)), fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF303030))
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("GST amount", color = Color(0xFF303030))
                                Text(purchaseMoney(previewGst), fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF303030))
                            }
                            HorizontalDivider(color = Color(0xFF303030).copy(alpha = 0.18f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Total sale", fontWeight = FontWeight.Bold,
                                    color = Color(0xFF303030))
                                Text(purchaseMoney(total), fontWeight = FontWeight.Bold,
                                    color = Color(0xFF303030))
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val cal = Calendar.getInstance().apply { timeInMillis = entryDate }
                            DatePickerDialog(context, { _, y, m, d ->
                                entryDate = Calendar.getInstance().apply {
                                    set(y, m, d, 12, 0, 0); set(Calendar.MILLISECOND, 0)
                                }.timeInMillis
                            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
                        },
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Outlined.CalendarMonth, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Purchase date: ${purchaseDateLabel(entryDate)}")
                    }
                    if (error.isNotBlank()) {
                        Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { editor = false }, modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)) { Text("Cancel") }
                        Button(
                            onClick = {
                                val amount = totalText.toDoubleOrNull()
                                val gstRate = if (gstMode == "PERCENTAGE") rateText.toDoubleOrNull() else 0.0
                                val gstAmount = if (gstMode == "PERCENTAGE") {
                                    if (gstRate == null || gstRate !in 0.0..100.0 || amount == null || amount <= 0.0) null
                                    else amount * gstRate / (100.0 + gstRate)
                                } else manualGstText.toDoubleOrNull()
                                when {
                                    amount == null || amount <= 0.0 -> error = "Enter a valid total sale amount."
                                    gstAmount == null || gstAmount < 0.0 || gstAmount > amount ->
                                        error = "Enter a valid GST amount or rate."
                                    else -> {
                                        val oldRecord = entries.firstOrNull { it.id == editingId }
                                        val record = PurchaseEntryEntity(
                                            id = editingId ?: 0L,
                                            title = title.trim(),
                                            totalAmount = amount, gstMode = gstMode, gstRate = gstRate ?: 0.0,
                                            gstAmount = gstAmount, taxableAmount = amount - gstAmount,
                                            entryDate = entryDate, note = note.trim(),
                                            createdAt = oldRecord?.createdAt ?: System.currentTimeMillis()
                                        )
                                        scope.launch {
                                            if (editingId == null) dao.insert(record) else dao.update(record)
                                            entries = dao.getAll()
                                            editor = false
                                            reset()
                                            onDataChanged()
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)
                        ) { Text(if (editingId == null) "Save Purchase" else "Update Purchase") }
                    }
                }
            }
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = Color.White,
            titleContentColor = Color(0xFF171717),
            textContentColor = Color(0xFF444444),
            title = { Text("Delete sale?") },
            text = { Text("Delete '${target.title.ifBlank { "Today's Purchase" }}' from purchase history? This cannot be undone.") },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        dao.delete(target)
                        entries = dao.getAll()
                        deleteTarget = null
                        onDataChanged()
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }
    if (showMonthPicker) {
        val monthNames = java.text.DateFormatSymbols.getInstance().months.take(12)
        AlertDialog(
            onDismissRequest = { showMonthPicker = false },
            containerColor = Color.White,
            titleContentColor = Color(0xFF171717),
            textContentColor = Color(0xFF333333),
            title = { Text("Select month", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { filterMonthYear-- }) { Text("‹") }
                        Text(filterMonthYear.toString(), fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { filterMonthYear++ }) { Text("›") }
                    }
                    monthNames.chunked(3).forEachIndexed { rowIndex, monthRow ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            monthRow.forEachIndexed { colIndex, monthName ->
                                val monthIndex = rowIndex * 3 + colIndex
                                TextButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        filterMonth = monthIndex
                                        activeFilter = "MONTH"
                                        showMonthPicker = false
                                    },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = if (filterMonth == monthIndex) Color(0xFF3157C8) else Color(0xFF333333)
                                    )
                                ) { Text(monthName.take(3)) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showMonthPicker = false }) { Text("Cancel") } }
        )
    }

    if (showYearPicker) {
        val currentYear = Calendar.getInstance().get(Calendar.YEAR)
        val yearOptions = (currentYear - 5..currentYear + 1).toList()
        AlertDialog(
            onDismissRequest = { showYearPicker = false },
            containerColor = Color.White,
            titleContentColor = Color(0xFF171717),
            textContentColor = Color(0xFF333333),
            title = { Text("Select year", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    yearOptions.chunked(3).forEach { yearRow ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            yearRow.forEach { year ->
                                TextButton(
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        filterYear = year
                                        activeFilter = "YEAR"
                                        showYearPicker = false
                                    },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = if (filterYear == year) Color(0xFF3157C8) else Color(0xFF333333)
                                    )
                                ) { Text(year.toString()) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showYearPicker = false }) { Text("Cancel") } }
        )
    }
}
