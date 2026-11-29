package com.ledger.app.ui

import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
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
import com.ledger.app.data.LedgerRepository
import com.ledger.app.supplier.SupplierOrderRepository
import com.ledger.app.supplier.SupplierConnectionRecord
import com.ledger.app.supplier.SupplierOrderDraftItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    var showOrderPage by rememberSaveable { mutableStateOf(false) }
    var showOrderPreview by rememberSaveable { mutableStateOf(false) }
    var orderSearch by rememberSaveable { mutableStateOf("") }
    var orderQuantities by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var orderNote by rememberSaveable { mutableStateOf("") }
    var orderPdfFile by remember { mutableStateOf<File?>(null) }

    val supplierRepository = remember { SupplierOrderRepository() }
    var supplierConnections by remember { mutableStateOf(emptyList<SupplierConnectionRecord>()) }
    var selectedSupplierConnectionId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSupplierPicker by rememberSaveable { mutableStateOf(false) }
    var showAddSupplierDialog by rememberSaveable { mutableStateOf(false) }
    var newSupplierName by rememberSaveable { mutableStateOf("") }
    var newSupplierEmail by rememberSaveable { mutableStateOf("") }
    var supplierBusy by remember { mutableStateOf(false) }
    var supplierDialogError by remember { mutableStateOf<String?>(null) }

    val createOrderDocument = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri: Uri? ->
        val file = orderPdfFile
        if (uri != null && file != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    file.inputStream().use { input -> input.copyTo(output) }
                } ?: error("Unable to open destination")
                Toast.makeText(context, "Purchase Order PDF downloaded", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Unable to save PDF", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun selectedOrderLines(): List<Pair<StockItemEntity, Double>> =
        stockItems.mapNotNull { item ->
            val quantity = orderQuantities[item.id]?.toDoubleOrNull()
            if (quantity != null && quantity > 0.0) item to quantity else null
        }

    fun buildPurchaseOrderPdf(
        lines: List<Pair<StockItemEntity, Double>>,
        note: String,
        supplierName: String = "",
        supplierEmail: String = ""
    ): File {
        val document = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 42f
        val tableRight = pageWidth - margin
        val contentBottom = 755f
        val contentWidth = 310f

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(24, 42, 69)
            textSize = 25f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(105, 119, 139)
            textSize = 10f
        }
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 10f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(37, 48, 65)
            textSize = 11f
        }
        val boldPaint = Paint(bodyPaint).apply {
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        val descriptionPaint = Paint(subtitlePaint).apply {
            textSize = 9f
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(224, 230, 238)
            strokeWidth = 1f
        }
        val bluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(36, 99, 160)
        }

        val dateText = SimpleDateFormat(
            "dd MMM yyyy", Locale.getDefault()
        ).format(Date())

        fun wrapText(paint: Paint, text: String, maxWidth: Float): List<String> {
            if (text.isBlank()) return emptyList()

            val result = mutableListOf<String>()
            var current = ""

            for (word in text.trim().split(Regex("\\s+"))) {
                val candidate = if (current.isEmpty()) word else "$current $word"

                if (paint.measureText(candidate) <= maxWidth) {
                    current = candidate
                } else {
                    if (current.isNotEmpty()) result.add(current)

                    if (paint.measureText(word) <= maxWidth) {
                        current = word
                    } else {
                        var part = ""
                        for (character in word) {
                            if (paint.measureText(part + character) > maxWidth && part.isNotEmpty()) {
                                result.add(part)
                                part = character.toString()
                            } else {
                                part += character
                            }
                        }
                        current = part
                    }
                }
            }

            if (current.isNotEmpty()) result.add(current)
            return result
        }

        fun startPage(pageNumber: Int): Pair<PdfDocument.Page, Float> {
            val page = document.startPage(
                PdfDocument.PageInfo.Builder(
                    pageWidth, pageHeight, pageNumber
                ).create()
            )
            val canvas = page.canvas

            canvas.drawColor(android.graphics.Color.WHITE)
            canvas.drawRect(0f, 0f, pageWidth.toFloat(), 9f, bluePaint)
            canvas.drawText("PURCHASE ORDER", margin, 66f, titlePaint)
            canvas.drawText("ITEM-WISE ORDER", margin, 86f, subtitlePaint)
            canvas.drawText(
                "Order date: $dateText",
                tableRight,
                66f,
                Paint(subtitlePaint).apply { textAlign = Paint.Align.RIGHT }
            )
            val hasSupplier = supplierName.isNotBlank()
            if (hasSupplier) {
                canvas.drawText("Supplier: $supplierName", margin, 104f, subtitlePaint)
                canvas.drawText(
                    supplierEmail,
                    tableRight,
                    104f,
                    Paint(subtitlePaint).apply { textAlign = Paint.Align.RIGHT }
                )
            }
            val dividerY = if (hasSupplier) 120f else 108f
            canvas.drawLine(margin, dividerY, tableRight, dividerY, linePaint)

            val tableTop = if (hasSupplier) 144f else 132f
            canvas.drawRoundRect(
                margin, tableTop, tableRight, tableTop + 30f,
                7f, 7f, bluePaint
            )
            canvas.drawText("S.No.", margin + 12f, tableTop + 19f, headerPaint)
            canvas.drawText("ITEM DESCRIPTION", margin + 62f, tableTop + 19f, headerPaint)
            canvas.drawText("QUANTITY", tableRight - 112f, tableTop + 19f, headerPaint)
            canvas.drawText("UNIT", tableRight - 48f, tableTop + 19f, headerPaint)

            return page to (tableTop + 55f)
        }

        fun finishPage(page: PdfDocument.Page, pageNumber: Int) {
            val canvas = page.canvas
            canvas.drawLine(margin, 790f, tableRight, 790f, linePaint)
            canvas.drawText("Generated by Align Ledger", margin, 810f, subtitlePaint)
            canvas.drawText(
                "Page $pageNumber",
                tableRight,
                810f,
                Paint(subtitlePaint).apply { textAlign = Paint.Align.RIGHT }
            )
            document.finishPage(page)
        }

        var pageNumber = 1
        var pageAndY = startPage(pageNumber)
        var page = pageAndY.first
        var y = pageAndY.second

        try {
            lines.forEachIndexed { index, pair ->
                val (item, quantity) = pair

                val nameLines = wrapText(boldPaint, item.name, contentWidth)
                val descriptionLines = wrapText(
                    descriptionPaint, item.description.trim(), contentWidth
                )

                val rowTextLines = mutableListOf<Triple<String, Paint, Float>>()

                nameLines.forEach {
                    rowTextLines.add(Triple(it, boldPaint, 14f))
                }
                descriptionLines.forEach {
                    rowTextLines.add(Triple(it, descriptionPaint, 12f))
                }

                var lineIndex = 0
                var firstChunk = true

                while (lineIndex < rowTextLines.size || firstChunk) {

                    if (y + 34f > contentBottom) {
                        finishPage(page, pageNumber)
                        pageNumber++
                        pageAndY = startPage(pageNumber)
                        page = pageAndY.first
                        y = pageAndY.second
                    }

                    val canvas = page.canvas
                    val chunkStartY = y

                    if (firstChunk) {
                        canvas.drawText(
                            (index + 1).toString(),
                            margin + 12f,
                            y,
                            bodyPaint
                        )
                        canvas.drawText(
                            stockQuantity(quantity),
                            tableRight - 112f,
                            y,
                            boldPaint
                        )
                        canvas.drawText(
                            item.unit,
                            tableRight - 48f,
                            y,
                            bodyPaint
                        )
                    } else {
                        canvas.drawText(
                            "${index + 1} (cont.)",
                            margin + 8f,
                            y,
                            descriptionPaint
                        )
                    }

                    var drewText = false

                    while (lineIndex < rowTextLines.size) {
                        val (line, paint, lineHeight) = rowTextLines[lineIndex]

                        if (y + lineHeight > contentBottom) break

                        canvas.drawText(line, margin + 62f, y, paint)
                        y += lineHeight
                        lineIndex++
                        drewText = true
                    }

                    if (!drewText && lineIndex < rowTextLines.size) {
                        finishPage(page, pageNumber)
                        pageNumber++
                        pageAndY = startPage(pageNumber)
                        page = pageAndY.first
                        y = pageAndY.second
                        continue
                    }

                    y = maxOf(y, chunkStartY + 34f)
                    y += 5f
                    canvas.drawLine(margin, y, tableRight, y, linePaint)
                    y += 5f

                    firstChunk = false

                    if (lineIndex < rowTextLines.size) {
                        finishPage(page, pageNumber)
                        pageNumber++
                        pageAndY = startPage(pageNumber)
                        page = pageAndY.first
                        y = pageAndY.second
                    }
                }
            }

            if (y + 24f > contentBottom) {
                finishPage(page, pageNumber)
                pageNumber++
                pageAndY = startPage(pageNumber)
                page = pageAndY.first
                y = pageAndY.second
            }

            page.canvas.drawText(
                "Total line items: ${lines.size}",
                margin,
                y + 5f,
                boldPaint
            )
            y += 30f

            if (note.isNotBlank()) {
                if (y + 30f > contentBottom) {
                    finishPage(page, pageNumber)
                    pageNumber++
                    pageAndY = startPage(pageNumber)
                    page = pageAndY.first
                    y = pageAndY.second
                }

                page.canvas.drawText("NOTE", margin, y, boldPaint)
                y += 20f

                val noteLines = wrapText(bodyPaint, note, pageWidth - 2 * margin)

                noteLines.forEach { line ->
                    if (y + 16f > contentBottom) {
                        finishPage(page, pageNumber)
                        pageNumber++
                        pageAndY = startPage(pageNumber)
                        page = pageAndY.first
                        y = pageAndY.second
                        page.canvas.drawText("NOTE (CONTINUED)", margin, y, boldPaint)
                        y += 20f
                    }

                    page.canvas.drawText(line, margin, y, bodyPaint)
                    y += 16f
                }
            }

            finishPage(page, pageNumber)

            val output = File(
                context.cacheDir,
                "purchase_order_${System.currentTimeMillis()}.pdf"
            )
            try {
                FileOutputStream(output).use { document.writeTo(it) }
            } catch (e: Exception) {
                output.delete()
                throw e
            }

            return output
        } finally {
            document.close()
        }
    }

    fun sharePurchaseOrderPdf(file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share Purchase Order"))
        }.onFailure {
            Toast.makeText(context, "Unable to share PDF", Toast.LENGTH_LONG).show()
        }
    }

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
    LaunchedEffect(showOrderPage) {
        if (showOrderPage) {
            runCatching {
                withContext(Dispatchers.IO) {
                    supplierRepository.fetchMySupplierConnections().filter {
                        it.relationship == "buyer"
                    }
                }
            }.onSuccess { supplierConnections = it }
                .onFailure {
                    Toast.makeText(
                        context,
                        it.message ?: "Unable to load connected suppliers.",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }
    }
    BackHandler(onBack = {
        when {
            showOrderPreview -> showOrderPreview = false
            showOrderPage -> showOrderPage = false
            selectedItem != null -> { selectedItem = null; movements = emptyList() }
            else -> onBack()
        }
    })
    val activeItem = selectedItem?.let { chosen -> stockItems.firstOrNull { it.id == chosen.id } ?: chosen }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(if (showOrderPreview) "Order Preview" else if (showOrderPage) "Create Purchase Order" else activeItem?.name ?: "Stock", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = {
                        when {
                            showOrderPreview -> showOrderPreview = false
                            showOrderPage -> showOrderPage = false
                            activeItem != null -> { selectedItem = null; movements = emptyList() }
                            else -> onBack()
                        }
                    }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    if (!showOrderPage && !showOrderPreview && activeItem != null) {
                        IconButton(onClick = { editItem(activeItem) }) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Edit item")
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (activeItem == null && !showOrderPage && !showOrderPreview) ExtendedFloatingActionButton(
                onClick = { resetItem(); itemDialog = true },
                icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                text = { Text("Add Item", fontWeight = FontWeight.SemiBold) }
            )
        }
    ) { padding ->
        if (showOrderPreview) {
            val lines = selectedOrderLines()
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(2.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("ALIGN LEDGER", color = Color(0xFF2463A0), style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold)
                        Text("PURCHASE ORDER", color = Color(0xFF182A45), style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.ExtraBold)
                        Text("Order date: ${stockDateLabel(System.currentTimeMillis())}",
                            color = Color(0xFF69778B), style = MaterialTheme.typography.bodySmall)
                        supplierConnections.firstOrNull {
                            it.connectionId == selectedSupplierConnectionId
                        }?.let { supplier ->
                            Text("Supplier: ${supplier.otherName}", color = Color(0xFF253041),
                                fontWeight = FontWeight.SemiBold)
                            Text(supplier.otherEmail, color = Color(0xFF69778B),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider(color = Color(0xFFE0E6EE))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("ITEM", color = Color(0xFF69778B), style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold)
                            Text("QUANTITY", color = Color(0xFF69778B), style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold)
                        }
                        lines.forEachIndexed { index, pair ->
                            val (item, quantity) = pair
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("${index + 1}. ${item.name}", color = Color(0xFF253041),
                                        fontWeight = FontWeight.SemiBold)
                                    if (item.description.isNotBlank()) {
                                        Text(item.description, color = Color(0xFF69778B),
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(item.unit, color = Color(0xFF69778B), style = MaterialTheme.typography.bodySmall)
                                }
                                Text(stockQuantity(quantity), color = Color(0xFF182A45), fontWeight = FontWeight.Bold)
                            }
                            HorizontalDivider(color = Color(0xFFE9EDF2))
                        }
                        Text("Total items: ${lines.size}", color = Color(0xFF182A45), fontWeight = FontWeight.Bold)
                        if (orderNote.isNotBlank()) {
                            Text("NOTE", color = Color(0xFF69778B), style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold)
                            Text(orderNote, color = Color(0xFF253041), style = MaterialTheme.typography.bodyMedium)
                        }
                        Text("Generated by Align Ledger", color = Color(0xFF9AA5B4),
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
                Button(
                    onClick = {
                        val selectedSupplier = supplierConnections.firstOrNull {
                            it.connectionId == selectedSupplierConnectionId
                        }
                        orderPdfFile = buildPurchaseOrderPdf(
                            lines,
                            orderNote,
                            selectedSupplier?.otherName.orEmpty(),
                            selectedSupplier?.otherEmail.orEmpty()
                        )
                        createOrderDocument.launch("Purchase_Order_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())}.pdf")
                    },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp)
                ) { Text("Download PDF", fontWeight = FontWeight.SemiBold) }
                OutlinedButton(
                    onClick = {
                        val selectedSupplier = supplierConnections.firstOrNull {
                            it.connectionId == selectedSupplierConnectionId
                        }
                        val file = buildPurchaseOrderPdf(
                            lines,
                            orderNote,
                            selectedSupplier?.otherName.orEmpty(),
                            selectedSupplier?.otherEmail.orEmpty()
                        )
                        orderPdfFile = file
                        sharePurchaseOrderPdf(file)
                    },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp)
                ) { Text("Share PDF") }
                Button(
                    onClick = {
                        val supplier = supplierConnections.firstOrNull {
                            it.connectionId == selectedSupplierConnectionId
                        }
                        if (supplier == null) {
                            Toast.makeText(context, "Select an accepted supplier first.", Toast.LENGTH_LONG).show()
                        } else {
                            scope.launch {
                                supplierBusy = true
                                try {
                                    val senderName = withContext(Dispatchers.IO) {
                                        LedgerRepository(database).getProfile()?.name.orEmpty()
                                    }
                                    val orderItems = lines.map { (item, quantity) ->
                                        SupplierOrderDraftItem(
                                            name = item.name,
                                            description = item.description,
                                            unit = item.unit,
                                            quantity = quantity
                                        )
                                    }
                                    supplierRepository.sendPurchaseOrder(
                                        connectionId = supplier.connectionId,
                                        senderName = senderName,
                                        note = orderNote,
                                        items = orderItems
                                    )
                                    Toast.makeText(context, "Purchase Order sent to ${supplier.otherName}.", Toast.LENGTH_LONG).show()
                                    orderQuantities = emptyMap()
                                    orderNote = ""
                                    selectedSupplierConnectionId = null
                                    showOrderPreview = false
                                    showOrderPage = false
                                } catch (error: Exception) {
                                    Toast.makeText(
                                        context,
                                        error.message ?: "Unable to send Purchase Order.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                } finally {
                                    supplierBusy = false
                                }
                            }
                        }
                    },
                    enabled = selectedSupplierConnectionId != null && !supplierBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(15.dp)
                ) {
                    if (supplierBusy) {
                        CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (supplierBusy) "Sending..." else "Send to Supplier", fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(onClick = { showOrderPreview = false },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp)) { Text("Back to Order") }
            }
        } else if (showOrderPage) {
            val filteredItems = stockItems.filter { it.name.contains(orderSearch, ignoreCase = true) ||
                it.description.contains(orderSearch, ignoreCase = true) }
            val selectedCount = selectedOrderLines().size
            Column(Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        val selectedSupplier = supplierConnections.firstOrNull {
                            it.connectionId == selectedSupplierConnectionId
                        }
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(17.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("SUPPLIER", style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                if (selectedSupplier != null) {
                                    Text(selectedSupplier.otherName, fontWeight = FontWeight.SemiBold)
                                    Text(selectedSupplier.otherEmail, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else {
                                    Text(
                                        if (supplierConnections.isEmpty())
                                            "No connected supplier. Add a supplier and wait for acceptance."
                                        else "Select the supplier for this purchase order.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { showSupplierPicker = true },
                                        enabled = supplierConnections.isNotEmpty(),
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text(if (selectedSupplier == null) "Select Supplier" else "Change Supplier") }
                                    Button(
                                        onClick = {
                                            supplierDialogError = null
                                            showAddSupplierDialog = true
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text("Add Supplier") }
                                }
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            runCatching {
                                                withContext(Dispatchers.IO) {
                                                    supplierRepository.fetchMySupplierConnections()
                                                        .filter { it.relationship == "buyer" }
                                                }
                                            }.onSuccess { supplierConnections = it }
                                                .onFailure {
                                                    Toast.makeText(context, it.message ?: "Unable to refresh suppliers.", Toast.LENGTH_LONG).show()
                                                }
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) { Text("Refresh supplier list") }
                            }
                        }
                    }
                    item {
                        OutlinedTextField(
                            value = orderSearch, onValueChange = { orderSearch = it },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Search stock items") },
                            shape = RoundedCornerShape(14.dp)
                        )
                    }
                    if (filteredItems.isEmpty()) {
                        item {
                            Text(if (stockItems.isEmpty()) "Add stock items first to create an order."
                                else "No matching items found.", modifier = Modifier.padding(18.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        items(filteredItems, key = { it.id }) { item ->
                            val currentText = orderQuantities[item.id].orEmpty()
                            Card(
                                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(17.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                elevation = CardDefaults.cardElevation(1.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(item.name, fontWeight = FontWeight.SemiBold,
                                            style = MaterialTheme.typography.titleSmall)
                                        Text("Available: ${stockQuantity(quantities[item.id] ?: 0.0)} ${item.unit}",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.labelSmall)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        OutlinedTextField(
                                            value = currentText,
                                            onValueChange = { value ->
                                                val cleaned = value.filter { it.isDigit() || it == '.' }
                                                orderQuantities = orderQuantities + (item.id to cleaned)
                                            },
                                            modifier = Modifier.width(112.dp),
                                            label = { Text("Quantity") },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                        Text(item.unit, color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                    item {
                        OutlinedTextField(
                            value = orderNote, onValueChange = { orderNote = it },
                            modifier = Modifier.fillMaxWidth(), label = { Text("Note (optional)") },
                            minLines = 2, maxLines = 4, shape = RoundedCornerShape(14.dp)
                        )
                    }
                }
                Surface(shadowElevation = 8.dp, color = MaterialTheme.colorScheme.surface) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("$selectedCount items selected", fontWeight = FontWeight.Bold)
                            Text("Only entered quantities are included",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall)
                        }
                        Button(
                            onClick = {
                                if (selectedCount == 0) {
                                    Toast.makeText(context, "Enter quantity for at least one item", Toast.LENGTH_SHORT).show()
                                } else showOrderPreview = true
                            },
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Preview PDF") }
                    }
                }
            }
        } else if (activeItem == null) {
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
                                Button(
                                    onClick = {
                                        orderQuantities = emptyMap()
                                        orderNote = ""
                                        orderSearch = ""
                                        showOrderPage = true
                                        showOrderPreview = false
                                    },
                                    shape = RoundedCornerShape(13.dp),
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
                                ) { Text("Order", fontWeight = FontWeight.SemiBold) }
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

    if (showAddSupplierDialog) {
        AlertDialog(
            onDismissRequest = { if (!supplierBusy) showAddSupplierDialog = false },
            containerColor = Color.White,
            title = { Text("Add Supplier", color = Color(0xFF171717), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("A connection request will be sent to the Ledger account registered with this Gmail.",
                        color = Color(0xFF555555), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = newSupplierName,
                        onValueChange = { newSupplierName = it; supplierDialogError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Supplier Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = newSupplierEmail,
                        onValueChange = { newSupplierEmail = it.trim(); supplierDialogError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Supplier Gmail") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        shape = RoundedCornerShape(12.dp)
                    )
                    supplierDialogError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanName = newSupplierName.trim()
                        val cleanEmail = newSupplierEmail.trim().lowercase()
                        if (cleanName.isBlank()) {
                            supplierDialogError = "Enter supplier name."
                        } else if (!android.util.Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches() ||
                            !cleanEmail.endsWith("@gmail.com")
                        ) {
                            supplierDialogError = "Enter a valid Gmail address."
                        } else {
                            scope.launch {
                                supplierBusy = true
                                supplierDialogError = null
                                try {
                                    supplierRepository.createSupplierInvite(cleanName, cleanEmail)
                                    Toast.makeText(context, "Supplier request sent to $cleanEmail.", Toast.LENGTH_LONG).show()
                                    newSupplierName = ""
                                    newSupplierEmail = ""
                                    showAddSupplierDialog = false
                                } catch (error: Exception) {
                                    supplierDialogError = error.message ?: "Unable to send supplier request."
                                } finally {
                                    supplierBusy = false
                                }
                            }
                        }
                    },
                    enabled = !supplierBusy
                ) {
                    if (supplierBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text("Send Request")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddSupplierDialog = false }, enabled = !supplierBusy) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showSupplierPicker) {
        AlertDialog(
            onDismissRequest = { showSupplierPicker = false },
            containerColor = Color.White,
            title = { Text("Select Supplier", color = Color(0xFF171717), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    supplierConnections.forEach { supplier ->
                        OutlinedButton(
                            onClick = {
                                selectedSupplierConnectionId = supplier.connectionId
                                showSupplierPicker = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(supplier.otherName, fontWeight = FontWeight.SemiBold)
                                Text(supplier.otherEmail, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSupplierPicker = false }) { Text("Close") }
            }
        )
    }
}
