package com.ledger.app.ui.property

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ledger.app.property.MyPropertyRow
import com.ledger.app.property.PropertyRepository
import com.ledger.app.property.PublicPropertyListing
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

@Composable
fun PropertyAccountScreen(
    saved: Boolean,
    onBack: () -> Unit,
    onPropertyClick: (String) -> Unit,
    onEditClick: (String) -> Unit = {},
    bottomBar: @Composable () -> Unit = {}
) {
    val repository = remember { PropertyRepository() }
    val scope = rememberCoroutineScope()
    var savedItems by remember { mutableStateOf<List<PublicPropertyListing>>(emptyList()) }
    var myItems by remember { mutableStateOf<List<MyPropertyRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyPropertyId by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<MyPropertyRow?>(null) }

    fun load() {
        scope.launch {
            loading = true
            error = null
            runCatching {
                if (saved) savedItems = repository.getSavedProperties()
                else myItems = repository.getMyProperties()
            }.onFailure { error = it.message ?: "Unable to load properties." }
            loading = false
        }
    }
    LaunchedEffect(saved) { load() }

    fun runOwnerAction(propertyId: String, action: suspend () -> Unit) {
        scope.launch {
            busyPropertyId = propertyId
            error = null
            runCatching { action() }
                .onFailure { error = it.message ?: "Unable to update this listing." }
            load()
            busyPropertyId = null
        }
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete property?") },
            text = { Text("'${item.title}' will be permanently deleted, including its property photos. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    runOwnerAction(item.id) { repository.deleteOwnedProperty(item.id) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
        )
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).background(Color(0xFFF6F7FB)).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← Back") }
                Text(if (saved) "Saved Properties" else "My Properties", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))
            when {
                loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator() }
                error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = ::load) { Text("Retry") }
                }
                saved && savedItems.isEmpty() -> Text("You have not saved any properties yet.")
                !saved && myItems.isEmpty() -> Text("You have not added any properties yet.")
                saved -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(savedItems, key = { it.id }) { item ->
                        PropertyAccountCard(item.title, item.listingType, item.price, "${item.city}, ${item.state}", "Saved") { onPropertyClick(item.id) }
                    }
                }
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(myItems, key = { it.id }) { item ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PropertyAccountCard(
                                item.title, item.listingType, item.price,
                                "${item.locality?.let { "$it, " }.orEmpty()}${item.city}, ${item.state}",
                                item.status.replace('_', ' ').uppercase(), item.rejectionReason,
                                enabled = item.status == "active"
                            ) { onPropertyClick(item.id) }
                            if (busyPropertyId == item.id) {
                                CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (item.status in setOf("draft", "pending_approval", "rejected", "paused", "expired", "active")) {
                                        TextButton(onClick = { onEditClick(item.id) }) { Text("Edit") }
                                    }
                                    when (item.status) {
                                        "active" -> {
                                            TextButton(onClick = { runOwnerAction(item.id) { repository.updateOwnerStatus(item.id, "paused") } }) { Text("Pause") }
                                            TextButton(onClick = { runOwnerAction(item.id) { repository.updateOwnerStatus(item.id, "rented") } }) { Text("Mark Rented") }
                                            TextButton(onClick = { runOwnerAction(item.id) { repository.updateOwnerStatus(item.id, "sold") } }) { Text("Mark Sold") }
                                        }
                                        "rejected", "paused", "expired", "draft" -> {
                                            TextButton(onClick = { runOwnerAction(item.id) { repository.resubmitProperty(item.id) } }) { Text("Submit for Review") }
                                        }
                                    }
                                    if (item.status != "pending_approval") {
                                        TextButton(onClick = { pendingDelete = item }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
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

@Composable
private fun PropertyAccountCard(
    title: String,
    listingType: String,
    price: Double,
    location: String,
    status: String,
    reason: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(Modifier.fillMaxWidth().then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier), color = Color.White,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, Color(0xFFE7EAF0))) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(price) + if (listingType == "rent") " / month" else "")
            Text(location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(status, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            reason?.takeIf { it.isNotBlank() }?.let { Text("Reason: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
