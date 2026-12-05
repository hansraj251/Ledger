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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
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
import androidx.compose.ui.unit.sp
import com.ledger.app.property.MyPropertyRow
import com.ledger.app.property.PropertyRepository
import com.ledger.app.property.PublicPropertyListing
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.BookmarkRemove
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale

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
        Dialog(onDismissRequest = { pendingDelete = null }) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.92f),
                shape = RoundedCornerShape(26.dp),
                color = Color.White,
                border = BorderStroke(1.dp, Color(0xFFE9EDF3)),
                shadowElevation = 20.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(62.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Color(0xFFFFF1F1)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(29.dp),
                            tint = Color(0xFFD64545)
                        )
                    }

                    Spacer(Modifier.height(18.dp))

                    Text(
                        text = if (item.listingKind == "item") "Delete Listing?" else "Delete Property?",
                        color = Color(0xFF172033),
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    )

                    Spacer(Modifier.height(9.dp))

                    Text(
                        text = item.title,
                        color = Color(0xFF263247),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )

                    Spacer(Modifier.height(10.dp))

                    Text(
                        text = if (item.listingKind == "item")
                            "This item and its uploaded photos will be permanently deleted. This action cannot be undone."
                        else
                            "This property and its uploaded photos will be permanently deleted. This action cannot be undone.",
                        color = Color(0xFF687386),
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )

                    Spacer(Modifier.height(22.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            onClick = { pendingDelete = null },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Text(
                                "Cancel",
                                color = Color(0xFF536174),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }

                        Button(
                            onClick = {
                                pendingDelete = null
                                runOwnerAction(item.id) {
                                    repository.deleteOwnedProperty(item.id)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFC83D3D),
                                contentColor = Color.White
                            ),
                            elevation = ButtonDefaults.buttonElevation(
                                defaultElevation = 0.dp,
                                pressedElevation = 1.dp
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.size(7.dp))
                            Text(
                                "Delete",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).background(Color(0xFFF6F7FB)).padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (saved) "Saved Listings" else "My Listings",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onBack) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }
            Spacer(Modifier.height(12.dp))
            when {
                loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator() }
                error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = ::load) { Text("Retry") }
                }
                saved && savedItems.isEmpty() -> Text("You have not saved any listings yet.")
                !saved && myItems.isEmpty() -> Text("You have not added any listings yet.")
                saved -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(savedItems, key = { it.id }) { item ->
                        SavedPropertyCard(
                            item = item,
                            repository = repository,
                            onClick = { onPropertyClick(item.id) },
                            removing = busyPropertyId == item.id,
                            onUnsave = {
                                scope.launch {
                                    busyPropertyId = item.id
                                    error = null
                                    runCatching {
                                        repository.setFavorite(item.id, false)
                                    }.onSuccess {
                                        savedItems = savedItems.filterNot { it.id == item.id }
                                    }.onFailure {
                                        error = it.message ?: "Unable to remove saved property."
                                    }
                                    busyPropertyId = null
                                }
                            }
                        )
                    }
                }
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(myItems, key = { it.id }) { item ->
                        MyPropertyCard(
                            item = item,
                            repository = repository,
                            busy = busyPropertyId == item.id,
                            onClick = { onPropertyClick(item.id) },
                            onEdit = { onEditClick(item.id) },
                            onPause = { runOwnerAction(item.id) { repository.updateOwnerStatus(item.id, "paused") } },
                            onRented = { runOwnerAction(item.id) { repository.updateOwnerStatus(item.id, "rented") } },
                            onSold = { runOwnerAction(item.id) { repository.updateOwnerStatus(item.id, "sold") } },
                            onResubmit = { runOwnerAction(item.id) { repository.resubmitProperty(item.id) } },
                            onDelete = { pendingDelete = item }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MyPropertyCard(
    item: MyPropertyRow,
    repository: PropertyRepository,
    busy: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onPause: () -> Unit,
    onRented: () -> Unit,
    onSold: () -> Unit,
    onResubmit: () -> Unit,
    onDelete: () -> Unit
) {
    var imageUrl by remember(item.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(item.id) {
        runCatching {
            repository.getOwnerPropertyImages(item.id).firstOrNull()?.second
        }.onSuccess {
            imageUrl = it
        }
    }

    val amount = remember(item.price) {
        NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(item.price)
    }
    val location = listOfNotNull(item.locality, item.city, item.state)
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(", ")
    val statusLabel = item.status.replace('_', ' ').uppercase()

    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(19.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE9ECF2)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (imageUrl != null) {
                    AsyncImage(
                        model = imageUrl,
                        contentDescription = if (item.listingKind == "item") "Item photo" else "Property photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(104.dp, 112.dp).clip(RoundedCornerShape(14.dp))
                    )
                } else {
                    Surface(
                        modifier = Modifier.size(104.dp, 112.dp),
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFF0F5FF)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(if (item.listingKind == "item") "Item" else "Property", color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (item.listingKind == "item") "FOR SALE"
                                else if (item.listingType == "rent") "FOR RENT" else "FOR SALE",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.weight(1f))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = when (item.status) {
                                "active" -> Color(0xFFE7F5EC)
                                "rejected" -> Color(0xFFFFEBEE)
                                "sold", "rented" -> Color(0xFFECEFF1)
                                else -> Color(0xFFFFF4DF)
                            }
                        ) {
                            Text(
                                statusLabel,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                    Text(
                        item.title,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2
                    )
                    if (item.listingKind == "item") {
                        Text(
                            item.propertyType,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1
                        )
                    }
                    Text(
                        location,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2
                    )
                    Text(
                        amount + if (item.listingKind != "item" && item.listingType == "rent") " / month" else "",
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (!item.rejectionReason.isNullOrBlank()) {
                Surface(
                    color = Color(0xFFFFF4F2),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        "Rejection reason: ${item.rejectionReason}",
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.CenterHorizontally).size(24.dp)
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (item.status in setOf("draft", "pending_approval", "rejected", "paused", "expired", "active")) {
                        IconButton(
                            onClick = onEdit,
                            modifier = Modifier.size(40.dp).background(Color(0xFFEAF1FF), RoundedCornerShape(12.dp))
                        ) {
                            Icon(
                                Icons.Outlined.Edit,
                                contentDescription = if (item.listingKind == "item") "Edit listing" else "Edit property",
                                tint = Color(0xFF2457A6)
                            )
                        }
                    }

                    if (item.status == "active") {
                        IconButton(
                            onClick = onPause,
                            modifier = Modifier.size(40.dp).background(Color(0xFFFFF4DF), RoundedCornerShape(12.dp))
                        ) {
                            Icon(
                                Icons.Outlined.Pause,
                                contentDescription = "Pause listing",
                                tint = Color(0xFF9A6700)
                            )
                        }
                    }

                    if (item.status != "pending_approval") {
                        Spacer(Modifier.weight(1f))
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(40.dp).background(Color(0xFFFFEBEE), RoundedCornerShape(12.dp))
                        ) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = if (item.listingKind == "item") "Delete listing" else "Delete property",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                if (item.status == "active") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start
                    ) {
                        FilledTonalButton(
                            onClick = if (item.listingType == "rent") onRented else onSold,
                            enabled = !busy
                        ) {
                            Icon(
                                if (item.listingType == "rent") Icons.Outlined.CheckCircleOutline
                                else Icons.Outlined.Sell,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.size(6.dp))
                            Text(
                                if (item.listingKind == "item") "Mark Sold"
                                else if (item.listingType == "rent") "Mark Rented" else "Mark Sold"
                            )
                        }
                    }
                } else if (item.status in setOf("rejected", "paused", "expired", "draft")) {
                    FilledTonalButton(
                        onClick = onResubmit,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Submit for Review")
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedPropertyCard(
    item: PublicPropertyListing,
    repository: PropertyRepository,
    onClick: () -> Unit,
    removing: Boolean,
    onUnsave: () -> Unit
) {
    var imageUrl by remember(item.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(item.id) {
        runCatching {
            repository.getPublicImages(item.id).firstOrNull()?.second
        }.onSuccess {
            imageUrl = it
        }
    }

    val amount = remember(item.price) {
        NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(item.price)
    }

    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(19.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE9ECF2)),
        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (imageUrl != null) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = if (item.listingKind == "item") "Item photo" else "Property photo",
                    modifier = Modifier.size(104.dp, 112.dp).clip(RoundedCornerShape(14.dp))
                )
            } else {
                Surface(
                    modifier = Modifier.size(104.dp, 112.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFF0F5FF)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(if (item.listingKind == "item") "Item" else "Property", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f).padding(start = 12.dp, end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    if (item.listingKind == "item") "FOR SALE"
                                else if (item.listingType == "rent") "FOR RENT" else "FOR SALE",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    item.title,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2
                )
                if (item.listingKind == "item") {
                    Text(
                        item.propertyType,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Text(
                    listOfNotNull(item.locality, item.city, item.state).joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2
                )
                Text(
                    amount + if (item.listingKind != "item" && item.listingType == "rent") " / month" else "",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            if (removing) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp))
            } else {
                IconButton(onClick = onUnsave) {
                    Icon(
                        Icons.Outlined.BookmarkRemove,
                        contentDescription = if (item.listingKind == "item") "Remove saved listing" else "Remove saved property",
                        tint = MaterialTheme.colorScheme.error
                    )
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
