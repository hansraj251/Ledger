package com.ledger.app.ui.property

import com.ledger.app.chat.ChatShareContactPicker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.ledger.app.property.PropertyRepository
import com.ledger.app.property.PublicPropertyListing
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.launch
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import io.github.jan.supabase.auth.auth
import com.ledger.app.cloudgroup.CloudSupabaseClient

@Composable
fun PropertyDetailScreen(
    propertyId: String,
    onBack: () -> Unit,
    onContactClick: () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    onFavoriteLoginRequired: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { PropertyRepository() }
    var listing by remember(propertyId) { mutableStateOf<PublicPropertyListing?>(null) }
    var imageUrls by remember(propertyId) { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember(propertyId) { mutableStateOf(true) }
    var error by remember(propertyId) { mutableStateOf<String?>(null) }
    var isFavorite by remember(propertyId) { mutableStateOf(false) }
    var favoriteBusy by remember(propertyId) { mutableStateOf(false) }
    var previewImageUrl by remember(propertyId) { mutableStateOf<String?>(null) }
    var showReportDialog by remember(propertyId) { mutableStateOf(false) }
    var selectedReportReason by remember(propertyId) { mutableStateOf<String?>(null) }
    var reportDetails by remember(propertyId) { mutableStateOf("") }
    var reportBusy by remember { mutableStateOf(false) }
    var showShareDialog by remember(propertyId) { mutableStateOf(false) }

    val reportReasons = listOf(
        "fake_listing" to "Fake listing",
        "wrong_photos" to "Wrong photos",
        "incorrect_details" to "Incorrect details",
        "spam" to "Spam",
        "duplicate" to "Duplicate listing",
        "other" to "Other"
    )

    LaunchedEffect(propertyId) {
        loading = true
        runCatching {
            val result = requireNotNull(repository.getPublicListing(propertyId)) {
                "This property is no longer available."
            }
            val images = repository.getPublicImages(propertyId)
            isFavorite = repository.isFavorite(propertyId)
            result to images.map { it.second }
        }.onSuccess { (result, urls) ->
            listing = result
            imageUrls = urls
        }.onFailure { error = it.message ?: "Unable to load property details." }
        loading = false
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).background(Color(0xFFF6F7FB))
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                if (listing != null) {
                    IconButton(onClick = { showShareDialog = true }) {
                        Icon(Icons.Outlined.Share, contentDescription = "Share property in Ledger Chat")
                    }
                }
                IconButton(onClick = onBack) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }
            when {
                loading -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                }
                error != null -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onBack) { Text("Back to Explore") }
                }
                listing != null -> {
                    val item = listing!!
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                        if (imageUrls.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(imageUrls) { url ->
                                    AsyncImage(
                                        model = url,
                                        contentDescription = item.title,
                                        modifier = Modifier
                                            .fillParentMaxWidth()
                                            .height(230.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { previewImageUrl = url },
                                        contentScale = ContentScale.Crop
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(if (item.listingType == "rent") "FOR RENT" else "FOR SALE", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Text(item.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(listOfNotNull(item.locality, item.city, item.state).joinToString(", "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Text(NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(item.price) + if (item.listingType == "rent") " / month" else "", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(16.dp))
                        Surface(color = Color.White, shape = RoundedCornerShape(18.dp)) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (item.listingKind == "item") {
                                    DetailLine("Category", item.propertyType)
                                } else {
                                    DetailLine("Type", "${item.propertyCategory.replaceFirstChar { it.uppercase() }} · ${item.propertyType}")
                                    item.area?.let { DetailLine("Area", "$it ${item.areaUnit.orEmpty()}") }
                                    item.bedrooms?.let { DetailLine("Bedrooms", it.toString()) }
                                    item.bathrooms?.let { DetailLine("Bathrooms", it.toString()) }
                                    item.furnishing?.let { DetailLine("Furnishing", it.replace('_', ' ').replaceFirstChar { c -> c.uppercase() }) }
                                    item.parkingAvailable?.let { DetailLine("Parking", if (it) "Available" else "Not available") }
                                    item.floorNumber?.let { DetailLine("Floor", it) }
                                    item.propertyAgeYears?.let { DetailLine("Property age", "$it years") }
                                    item.securityDeposit?.let { DetailLine("Security deposit", NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(it)) }
                                    item.maintenanceCharges?.let { DetailLine("Maintenance", NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(it)) }
                                    DetailLine("Listed by", item.publisherType.replaceFirstChar { it.uppercase() })
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Text("Description", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(item.description, style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(18.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = onContactClick,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Contact")
                            }

                            IconButton(
                                onClick = {
                                    if (CloudSupabaseClient.client.auth.currentUserOrNull() == null) {
                                        onFavoriteLoginRequired()
                                    } else {
                                        scope.launch {
                                            favoriteBusy = true
                                            runCatching { repository.setFavorite(propertyId, !isFavorite) }
                                                .onSuccess { isFavorite = !isFavorite }
                                                .onFailure {
                                                    Toast.makeText(
                                                        context,
                                                        it.message ?: "Could not update saved property.",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                }
                                            favoriteBusy = false
                                        }
                                    }
                                },
                                enabled = !favoriteBusy
                            ) {
                                Icon(
                                    imageVector = if (isFavorite) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                    contentDescription = if (isFavorite) "Remove saved property" else "Save property",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }

                            IconButton(
                                onClick = {
                                    if (CloudSupabaseClient.client.auth.currentUserOrNull() == null) {
                                        onFavoriteLoginRequired()
                                    } else {
                                        selectedReportReason = null
                                        reportDetails = ""
                                        showReportDialog = true
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Flag,
                                    contentDescription = "Report property",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                }
            }
        }
    }

    previewImageUrl?.let { imageUrl ->
        Dialog(
            onDismissRequest = { previewImageUrl = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = "Full screen property photo",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )

                IconButton(
                    onClick = { previewImageUrl = null },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .background(Color.DarkGray.copy(alpha = 0.7f), RoundedCornerShape(50))
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "Close photo preview",
                        tint = Color.White
                    )
                }
            }
        }
    }

    if (showReportDialog) {
            AlertDialog(
                onDismissRequest = {
                    if (!reportBusy) showReportDialog = false
                },
                containerColor = Color.White,
                shape = RoundedCornerShape(24.dp),
                tonalElevation = 8.dp,
                title = {
                    Text(
                        "Report Property",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Why are you reporting this listing?",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        reportReasons.forEach { (value, label) ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = !reportBusy) {
                                        selectedReportReason = value
                                    },
                                color = if (selectedReportReason == value) {
                                    Color(0xFFF0F4FF)
                                } else {
                                    Color(0xFFF8F9FC)
                                },
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (selectedReportReason == value) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color(0xFFE7EAF0)
                                    }
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = selectedReportReason == value,
                                        onClick = {
                                            selectedReportReason = value
                                        },
                                        enabled = !reportBusy
                                    )
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (selectedReportReason == value) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Normal
                                        }
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = reportDetails,
                            onValueChange = { reportDetails = it.take(2000) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Additional details (optional)") },
                            placeholder = { Text("Describe the issue...") },
                            minLines = 2,
                            maxLines = 4,
                            enabled = !reportBusy,
                            shape = RoundedCornerShape(14.dp)
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val reason = selectedReportReason ?: return@Button
                            scope.launch {
                                reportBusy = true
                                runCatching {
                                    repository.submitPropertyReport(
                                        propertyId = propertyId,
                                        reason = reason,
                                        details = reportDetails
                                    )
                                }.onSuccess {
                                    showReportDialog = false
                                    selectedReportReason = null
                                    reportDetails = ""
                                    Toast.makeText(
                                        context,
                                        "Report submitted successfully.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        it.message ?: "Unable to submit report.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                reportBusy = false
                            }
                        },
                        enabled = selectedReportReason != null && !reportBusy
                    ) {
                        Text(if (reportBusy) "Submitting..." else "Submit Report")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { showReportDialog = false },
                        enabled = !reportBusy
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }
    if (showShareDialog && listing != null) {
        val item = listing!!
        ChatShareContactPicker(
            item = com.ledger.app.chat.ChatSharedItem(
                itemType = "property",
                itemId = item.id,
                title = item.title,
                price = NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(item.price) + if (item.listingType == "rent") " / month" else "",
                location = listOfNotNull(item.locality, item.city, item.state).joinToString(", "),
                imageUrl = imageUrls.firstOrNull().orEmpty()
            ),
            onDismiss = { showShareDialog = false },
            onSent = { count ->
                showShareDialog = false
                Toast.makeText(context, "Property shared with $count contact${if (count == 1) "" else "s"}.", Toast.LENGTH_SHORT).show()
            }
        )
    }

}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }



}
