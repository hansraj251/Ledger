package com.ledger.app.ui.property

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ledger.app.property.PropertyAdminListing
import com.ledger.app.property.PropertyAdminReport
import com.ledger.app.property.PropertyRepository
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

@Composable
fun PropertyAdminScreen(
    onBack: () -> Unit,
    bottomBar: @Composable () -> Unit = {}
) {
    val repository = remember { PropertyRepository() }
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<List<PropertyAdminListing>>(emptyList()) }
    var reports by remember { mutableStateOf<List<PropertyAdminReport>>(emptyList()) }
    var photos by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var rejectTarget by remember { mutableStateOf<PropertyAdminListing?>(null) }
    var rejectionReason by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf("pending") }

    fun load() {
        scope.launch {
            loading = true
            error = null
            runCatching {
                if (!repository.isPropertyAdmin()) error("This account is not an active Property Admin.")
                pending = repository.getAdminPendingListings()
                reports = repository.getAdminReports()
                val loaded = mutableMapOf<String, List<String>>()
                pending.forEach { listing ->
                    loaded[listing.id] = repository.getAdminPropertyImages(listing.id).map { it.second }
                }
                photos = loaded
            }.onFailure { error = it.message ?: "Unable to load admin dashboard." }
            loading = false
        }
    }
    LaunchedEffect(Unit) { load() }

    fun runAction(id: String, action: suspend () -> Unit) {
        scope.launch {
            busyId = id
            error = null
            runCatching { action() }.onFailure { error = it.message ?: "Action failed." }
            load()
            busyId = null
        }
    }

    rejectTarget?.let { listing ->
        AlertDialog(
            onDismissRequest = { rejectTarget = null; rejectionReason = "" },
            title = { Text("Reject property") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(listing.title, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = rejectionReason,
                        onValueChange = { rejectionReason = it.take(1000) },
                        label = { Text("Rejection reason (minimum 5 characters)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = rejectionReason.trim().length >= 5, onClick = {
                    val reason = rejectionReason.trim()
                    rejectTarget = null
                    rejectionReason = ""
                    runAction(listing.id) { repository.reviewProperty(listing.id, false, reason) }
                }) { Text("Reject", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { rejectTarget = null; rejectionReason = "" }) { Text("Cancel") } }
        )
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).background(Color(0xFFF6F7FB)).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onBack) { Text("← Back") }
                Text("Property Admin", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = ::load) { Text("Refresh") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { selectedTab = "pending" }) { Text("Pending (${pending.size})") }
                TextButton(onClick = { selectedTab = "reports" }) { Text("Reports (${reports.size})") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            when {
                loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator() }
                selectedTab == "pending" && pending.isEmpty() -> Text("No properties are awaiting approval.")
                selectedTab == "reports" && reports.isEmpty() -> Text("No open property reports.")
                selectedTab == "pending" -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(pending, key = { it.id }) { item ->
                        Surface(Modifier.fillMaxWidth(), color = Color.White, shape = MaterialTheme.shapes.large,
                            border = BorderStroke(1.dp, Color(0xFFE7EAF0))) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text("${item.listingType.uppercase()} • ${item.propertyCategory} • ${item.propertyType}", style = MaterialTheme.typography.labelMedium)
                                Text(NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(item.price) + if (item.listingType == "rent") " / month" else "")
                                Text(listOfNotNull(item.locality, item.city, item.state).joinToString(", "))
                                Text("Publisher: ${item.publisherType}")
                                Text(item.description, style = MaterialTheme.typography.bodySmall)
                                val urls = photos[item.id].orEmpty()
                                if (urls.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(urls) { url -> AsyncImage(model = url, contentDescription = "Property photo", modifier = Modifier.height(112.dp).fillMaxWidth(0.42f)) }
                                } else Text("No photos available", color = MaterialTheme.colorScheme.error)
                                if (busyId == item.id) CircularProgressIndicator()
                                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { runAction(item.id) { repository.reviewProperty(item.id, true) } }) { Text("Approve") }
                                    TextButton(onClick = { rejectTarget = item }) { Text("Reject", color = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                }
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(reports, key = { it.id }) { report ->
                        Surface(Modifier.fillMaxWidth(), color = Color.White, shape = MaterialTheme.shapes.large,
                            border = BorderStroke(1.dp, Color(0xFFE7EAF0))) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Report: ${report.reason.replace('_', ' ')}", fontWeight = FontWeight.SemiBold)
                                Text(report.details.orEmpty())
                                Text("Property ID: ${report.propertyId}", style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (report.status == "open") TextButton(onClick = { runAction(report.id) { repository.updateAdminReport(report.id, "reviewing") } }) { Text("Reviewing") }
                                    TextButton(onClick = { runAction(report.id) { repository.updateAdminReport(report.id, "resolved") } }) { Text("Resolve") }
                                    TextButton(onClick = { runAction(report.id) { repository.updateAdminReport(report.id, "dismissed") } }) { Text("Dismiss") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
