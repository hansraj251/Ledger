package com.ledger.app.ui.property

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ledger.app.property.PropertyAdminListing
import com.ledger.app.property.PropertyAdminReport
import com.ledger.app.property.PublicPropertyListing
import com.ledger.app.property.PropertyRepository
import com.ledger.app.service.ServiceRepository
import com.ledger.app.service.ServiceBusiness
import com.ledger.app.service.ServiceListing
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

@Composable
fun PropertyAdminScreen(
    onBack: () -> Unit,
    bottomBar: @Composable () -> Unit = {},
    onPropertyClick: (String) -> Unit = {}
) {
    val repository = remember { PropertyRepository() }
    val serviceRepository = remember { ServiceRepository() }
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<List<PropertyAdminListing>>(emptyList()) }
    var reports by remember { mutableStateOf<List<PropertyAdminReport>>(emptyList()) }
    var reportListings by remember { mutableStateOf<Map<String, PropertyAdminListing>>(emptyMap()) }
    var reportPhotos by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var photos by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var rejectTarget by remember { mutableStateOf<PropertyAdminListing?>(null) }
    var rejectionReason by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf("pending") }
    var pendingServiceBusinesses by remember { mutableStateOf<List<ServiceBusiness>>(emptyList()) }
    var pendingServices by remember { mutableStateOf<List<ServiceListing>>(emptyList()) }
    var servicePhotos by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var serviceRejectTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var isServicesAdmin by remember { mutableStateOf(false) }

    fun load() {
        scope.launch {
            loading = true
            error = null
            runCatching {
                if (!repository.isPropertyAdmin()) error("This account is not an active Property Admin.")
                isServicesAdmin = runCatching { serviceRepository.isServiceAdmin() }.getOrDefault(false)
                if (isServicesAdmin) {
                    pendingServiceBusinesses = serviceRepository.getAdminBusinesses()
                    pendingServices = serviceRepository.getAdminListings()
                    servicePhotos = pendingServices.associate { item ->
                        item.id to runCatching {
                            serviceRepository.getAdminImages(item.id).map { it.second }
                        }.getOrDefault(emptyList())
                    }
                } else {
                    pendingServiceBusinesses = emptyList()
                    pendingServices = emptyList()
                    servicePhotos = emptyMap()
                }
                pending = repository.getAdminPendingListings()
                reports = repository.getAdminReports()
                val listingMap = mutableMapOf<String, PropertyAdminListing>()
                val reportPhotoMap = mutableMapOf<String, String>()
                reports.distinctBy { it.propertyId }.forEach { report ->
                    runCatching {
                        repository.getAdminReportListing(report.propertyId)
                    }.getOrNull()?.let { listing ->
                        listingMap[report.propertyId] = listing
                    }
                    runCatching {
                        repository.getAdminPropertyImages(report.propertyId).firstOrNull()?.second
                    }.getOrNull()?.let { url ->
                        reportPhotoMap[report.propertyId] = url
                    }
                }
                reportListings = listingMap
                reportPhotos = reportPhotoMap
                val loaded = mutableMapOf<String, List<String>>()
                pending.forEach { listing ->
                    loaded[listing.id] = repository.getAdminPropertyImages(listing.id).map { it.second }
                }
                photos = loaded
            }.onFailure { error = it.toPropertyErrorMessage("Unable to load admin dashboard.") }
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

    serviceRejectTarget?.let { target ->
        var reason by remember(target) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { serviceRejectTarget = null },
            title = { Text("Reject ${target.second}") },
            text = {
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it.take(1000) },
                    label = { Text("Rejection reason (minimum 5 characters)") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(enabled = reason.trim().length >= 5, onClick = {
                    val (id, kind) = target
                    val note = reason.trim()
                    serviceRejectTarget = null
                    runAction(id) {
                        if (kind == "business") serviceRepository.reviewBusiness(id, false, note)
                        else serviceRepository.reviewService(id, false, note)
                    }
                }) { Text("Reject", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { serviceRejectTarget = null }) { Text("Cancel") } }
        )
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).background(Color(0xFFF6F7FB)).padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Property Admin",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = ::load, enabled = !loading) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Refresh"
                    )
                }
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close"
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { selectedTab = "pending" },
                    shape = RoundedCornerShape(14.dp),
                    color = if (selectedTab == "pending") {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.White
                    },
                    border = BorderStroke(
                        if (selectedTab == "pending") 1.5.dp else 1.dp,
                        if (selectedTab == "pending") MaterialTheme.colorScheme.primary
                        else Color(0xFFE0E4EB)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 17.dp, horizontal = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Pending: ",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            pending.size.toString(),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { selectedTab = "reports" },
                    shape = RoundedCornerShape(14.dp),
                    color = if (selectedTab == "reports") {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.White
                    },
                    border = BorderStroke(
                        if (selectedTab == "reports") 1.5.dp else 1.dp,
                        if (selectedTab == "reports") MaterialTheme.colorScheme.primary
                        else Color(0xFFE0E4EB)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 17.dp, horizontal = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Reports: ",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            reports.size.toString(),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (isServicesAdmin) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { selectedTab = "services" },
                    shape = RoundedCornerShape(14.dp),
                    color = if (selectedTab == "services") MaterialTheme.colorScheme.primaryContainer else Color.White,
                    border = BorderStroke(
                        if (selectedTab == "services") 1.5.dp else 1.dp,
                        if (selectedTab == "services") MaterialTheme.colorScheme.primary else Color(0xFFE0E4EB)
                    )
                ) {
                    Row(Modifier.padding(13.dp), horizontalArrangement = Arrangement.Center) {
                        Text("Services • Businesses ${pendingServiceBusinesses.size} • Listings ${pendingServices.size}",
                            fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            when {
                loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator() }
                error != null -> PropertyErrorState(
                    message = error.orEmpty(),
                    onRetry = ::load
                )
                selectedTab == "pending" && pending.isEmpty() -> Text("No properties are awaiting approval.")
                selectedTab == "reports" && reports.isEmpty() -> Text("No open property reports.")
                selectedTab == "services" && pendingServiceBusinesses.isEmpty() && pendingServices.isEmpty() ->
                    Text("No service businesses or listings are awaiting approval.")
                selectedTab == "services" -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (pendingServiceBusinesses.isNotEmpty()) {
                        item { Text("Business Profiles", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                        items(pendingServiceBusinesses, key = { "business-${it.id}" }) { business ->
                            Surface(Modifier.fillMaxWidth(), color = Color.White, shape = MaterialTheme.shapes.large,
                                border = BorderStroke(1.dp, Color(0xFFE7EAF0))) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Text(business.businessName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(listOfNotNull(business.locality, business.city, business.state).joinToString(", "))
                                    Text(business.businessType.orEmpty(), style = MaterialTheme.typography.bodySmall)
                                    Text(business.businessDescription, style = MaterialTheme.typography.bodySmall)
                                    if (busyId == business.id) CircularProgressIndicator()
                                    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = { runAction(business.id) { serviceRepository.reviewBusiness(business.id, true) } }) { Text("Approve") }
                                        TextButton(onClick = { serviceRejectTarget = business.id to "business" }) {
                                            Text("Reject", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (pendingServices.isNotEmpty()) {
                        item { Text("Service Listings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                        items(pendingServices, key = { "service-${it.id}" }) { item ->
                            Surface(Modifier.fillMaxWidth(), color = Color.White, shape = MaterialTheme.shapes.large,
                                border = BorderStroke(1.dp, Color(0xFFE7EAF0))) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Text(item.serviceName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text("${item.categorySlug.replace('_', ' ')} • ${item.city}, ${item.state}")
                                    Text(when (item.pricingType) {
                                        "quote" -> "Contact for price"
                                        "starting_from" -> "Starting from ₹${item.price ?: 0.0}"
                                        "per_unit" -> "₹${item.price ?: 0.0} / ${item.priceUnit.orEmpty()}"
                                        else -> "₹${item.price ?: 0.0}"
                                    })
                                    Text(item.description, style = MaterialTheme.typography.bodySmall)
                                    val urls = servicePhotos[item.id].orEmpty()
                                    if (urls.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(urls) { url ->
                                            AsyncImage(model = url, contentDescription = "Service photo",
                                                modifier = Modifier.height(112.dp).width(120.dp))
                                        }
                                    } else Text("No service photos available", color = MaterialTheme.colorScheme.error)
                                    if (busyId == item.id) CircularProgressIndicator()
                                    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = { runAction(item.id) { serviceRepository.reviewService(item.id, true) } }) { Text("Approve") }
                                        TextButton(onClick = { serviceRejectTarget = item.id to "service" }) {
                                            Text("Reject", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                selectedTab == "pending" -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(pending, key = { it.id }) { item ->
                        Surface(Modifier.fillMaxWidth(), color = Color.White, shape = MaterialTheme.shapes.large,
                            border = BorderStroke(1.dp, Color(0xFFE7EAF0))) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text(item.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    if (item.listingKind == "item") "ITEM • ${item.propertyType}"
                                    else "${item.listingType.uppercase()} • ${item.propertyCategory} • ${item.propertyType}",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Text(
                                    NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(item.price) +
                                        if (item.listingKind != "item" && item.listingType == "rent") " / month" else ""
                                )
                                Text(listOfNotNull(item.locality, item.city, item.state).joinToString(", "))
                                if (item.listingKind != "item") Text("Publisher: ${item.publisherType}")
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
                        val property = reportListings[report.propertyId]
                        Surface(
                            Modifier.fillMaxWidth(),
                            color = Color.White,
                            shape = MaterialTheme.shapes.large,
                            border = BorderStroke(1.dp, Color(0xFFE7EAF0))
                        ) {
                            Column(
                                Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onPropertyClick(report.propertyId) },
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    reportPhotos[report.propertyId]?.let { photoUrl ->
                                        AsyncImage(
                                            model = photoUrl,
                                            contentDescription = "Reported property",
                                            modifier = Modifier
                                                .height(84.dp)
                                                .width(96.dp)
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            property?.title ?: "Property details unavailable",
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (property != null) {
                                            Text(
                                                listOfNotNull(property.locality, property.city, property.state)
                                                    .filter { it.isNotBlank() }
                                                    .joinToString(", "),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            Text(
                                                if (property.listingKind == "item") "Item • ${property.propertyType}"
                                                else "${property.listingType.replaceFirstChar { it.uppercase() }} • ${property.propertyType}",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        } else {
                                            Text(
                                                "Property ID: ${report.propertyId}",
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        Text(
                                            "View property details",
                                            color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }

                                HorizontalDivider()

                                Text(
                                    "Report: ${report.reason.replace('_', ' ')}",
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (!report.details.isNullOrBlank()) {
                                    Text(report.details.orEmpty())
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (report.status == "on_hold") {
                                        OutlinedButton(
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 3.dp, vertical = 0.dp),
                                            modifier = Modifier.weight(1f),
                                            enabled = busyId != report.id,
                                            onClick = {
                                                runAction(report.id) {
                                                    repository.holdAdminReport(report.id, false)
                                                }
                                            }
                                        ) { Text("Resume", fontSize = 11.sp, maxLines = 1) }
                                    } else {
                                        if (report.status == "open") {
                                            OutlinedButton(
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 3.dp, vertical = 0.dp),
                                                modifier = Modifier.weight(1f),
                                                enabled = busyId != report.id,
                                                onClick = {
                                                    runAction(report.id) {
                                                        repository.updateAdminReport(report.id, "reviewing")
                                                    }
                                                }
                                            ) { Text("Review", fontSize = 11.sp, maxLines = 1) }
                                        }
                                        OutlinedButton(
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 3.dp, vertical = 0.dp),
                                            modifier = Modifier.weight(1f),
                                            enabled = busyId != report.id,
                                            onClick = {
                                                runAction(report.id) {
                                                    repository.holdAdminReport(report.id, true)
                                                }
                                            }
                                        ) { Text("Hold", fontSize = 11.sp, maxLines = 1) }
                                        OutlinedButton(
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 3.dp, vertical = 0.dp),
                                            modifier = Modifier.weight(1f),
                                            enabled = busyId != report.id,
                                            onClick = {
                                                runAction(report.id) {
                                                    repository.updateAdminReport(report.id, "resolved")
                                                }
                                            }
                                        ) { Text("Resolve", fontSize = 11.sp, maxLines = 1) }
                                        OutlinedButton(
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 3.dp, vertical = 0.dp),
                                            modifier = Modifier.weight(1f),
                                            enabled = busyId != report.id,
                                            onClick = {
                                                runAction(report.id) {
                                                    repository.updateAdminReport(report.id, "dismissed")
                                                }
                                            }
                                        ) { Text("Dismiss", fontSize = 11.sp, maxLines = 1) }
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
