package com.ledger.app.ui.property

import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.clickable

import androidx.compose.material3.AlertDialog

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ledger.app.property.PropertyAdminListing
import com.ledger.app.property.PropertyRepository
import com.ledger.app.property.PublicPropertyImage
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

@Composable
fun PropertyEditScreen(
    propertyId: String,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    bottomBar: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val repository = remember { PropertyRepository() }
    val scope = rememberCoroutineScope()
    val selectedPhotos = remember { mutableStateListOf<Uri>() }
    var property by remember { mutableStateOf<PropertyAdminListing?>(null) }
    var images by remember { mutableStateOf<List<Pair<PublicPropertyImage, String>>>(emptyList()) }
    var publisherType by remember { mutableStateOf("owner") }
    var listingType by remember { mutableStateOf("rent") }
    var category by remember { mutableStateOf("residential") }
    var propertyType by remember { mutableStateOf("house") }
    var showItemCategoryDialog by remember { mutableStateOf(false) }
    var agencyName by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var deposit by remember { mutableStateOf("") }
    var maintenance by remember { mutableStateOf("") }
    var area by remember { mutableStateOf("") }
    var areaUnit by remember { mutableStateOf("sq_ft") }
    var bedrooms by remember { mutableStateOf("") }
    var bathrooms by remember { mutableStateOf("") }
    var furnishing by remember { mutableStateOf("unfurnished") }
    var state by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("") }
    var locality by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    fun load() {
        scope.launch {
            loading = true
            error = null
            runCatching {
                val loaded = repository.getOwnedProperty(propertyId)
                val loadedImages = repository.getOwnedImages(propertyId)
                property = loaded
                images = loadedImages
                publisherType = loaded.publisherType
                listingType = if (loaded.listingKind == "item") "sale" else loaded.listingType
                category = loaded.propertyCategory
                propertyType = loaded.propertyType
                agencyName = loaded.agencyName.orEmpty()
                title = loaded.title
                description = loaded.description
                price = loaded.price.toString()
                deposit = loaded.securityDeposit?.toString().orEmpty()
                maintenance = loaded.maintenanceCharges?.toString().orEmpty()
                area = loaded.area?.toString().orEmpty()
                areaUnit = loaded.areaUnit ?: "sq_ft"
                bedrooms = loaded.bedrooms?.toString().orEmpty()
                bathrooms = loaded.bathrooms?.toString().orEmpty()
                furnishing = loaded.furnishing ?: "unfurnished"
                state = loaded.state
                city = loaded.city
                locality = loaded.locality.orEmpty()
            }.onFailure { error = it.message ?: "Unable to load property." }
            loading = false
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { selected ->
        val remaining = (10 - images.size - selectedPhotos.size).coerceAtLeast(0)
        val accepted = selected.filterNot { it in selectedPhotos }.take(remaining)
        selectedPhotos.addAll(accepted)
        error = when {
            selected.isEmpty() -> null
            accepted.size < selected.size -> "Only 10 photos are allowed. ${accepted.size} photo(s) added to the upload queue."
            else -> null
        }
    }

    LaunchedEffect(propertyId) { load() }

    fun perform(action: suspend () -> Unit, success: String) {
        scope.launch {
            busy = true
            error = null
            info = null
            runCatching { action() }
                .onSuccess {
                    info = success
                    load()
                    if (success == "Property details saved." || success == "Item details saved.") onSaved()
                }
                .onFailure { error = it.message ?: "Action failed." }
            busy = false
        }
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().background(Color(0xFFF6F7FB)).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, enabled = !busy) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }
            if (loading) {
                CircularProgressIndicator()
            } else if (property != null) {
                val current = property!!
                val isItem = current.listingKind == "item"
                Text("Status: ${current.status.replace('_', ' ').uppercase()}", style = MaterialTheme.typography.labelLarge)
                if (current.status == "active") {
                    Text(
                        "Saving details will send this active listing back for admin approval. Pause the listing before changing photos.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (!isItem) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Publisher Type", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(
                                selected = publisherType == "owner",
                                onClick = { publisherType = "owner" },
                                label = { Text("Owner") }
                            )
                            FilterChip(
                                selected = publisherType == "agent",
                                onClick = { publisherType = "agent" },
                                label = { Text("Agent") }
                            )
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Listing Type", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(
                                selected = listingType == "rent",
                                onClick = { listingType = "rent" },
                                label = { Text("Rent") }
                            )
                            FilterChip(
                                selected = listingType == "sale",
                                onClick = { listingType = "sale" },
                                label = { Text("Sell") }
                            )
                        }
                    }
                }
                }

                if (!isItem && publisherType == "agent") {
                    EditPropertyField("Agency name (optional)", agencyName) { agencyName = it }
                }

                if (isItem) {
                    val itemCategories = listOf(
                        "Electronics",
                        "Mobile Phones",
                        "Computers & Laptops",
                        "Furniture",
                        "Home Appliances",
                        "Vehicles",
                        "Clothing & Accessories",
                        "Books & Sports",
                        "Other"
                    )

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            EditPropertyField("Listing title", title) { title = it }
                        }

                        Column(Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showItemCategoryDialog = true }
                            ) {
                                OutlinedTextField(
                                    value = propertyType,
                                    onValueChange = {},
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    label = { Text("Category") },
                                    enabled = false,
                                    singleLine = true
                                )
                            }
                        }
                    }

                    if (showItemCategoryDialog) {
                        AlertDialog(
                            onDismissRequest = { showItemCategoryDialog = false },
                            title = {
                                Text(
                                    "Select category",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                                )
                            },
                            text = {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 420.dp)
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    itemCategories.forEach { option ->
                                        TextButton(
                                            onClick = {
                                                propertyType = option
                                                showItemCategoryDialog = false
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                if (propertyType == option) "✓  $option" else option,
                                                modifier = Modifier.fillMaxWidth(),
                                                color = if (propertyType == option)
                                                    MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { showItemCategoryDialog = false }) {
                                    Text("Close")
                                }
                            },
                            shape = RoundedCornerShape(24.dp),
                            containerColor = Color.White
                        )
                    }
                } else {
                    Text("Category", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("residential", "commercial", "land").forEach { value ->
                            FilterChip(
                                selected = category == value,
                                onClick = { category = value },
                                label = { Text(value.replaceFirstChar { it.uppercase() }) }
                            )
                        }
                    }

                    EditPropertyField("Property type (e.g. house, flat, shop, plot)", propertyType) {
                        propertyType = it
                    }

                    EditPropertyField("Listing title", title) { title = it }
                }

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    label = { Text("Description (minimum 20 characters)") },
                    minLines = 3
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        EditPropertyField(
                            if (isItem) "Item price" else if (listingType == "rent") "Monthly rent" else "Asking price",
                            price,
                            KeyboardType.Decimal
                        ) { price = it }
                    }
                    if (!isItem) {
                        Column(Modifier.weight(1f)) {
                            EditPropertyField("Area (optional)", area, KeyboardType.Decimal) { area = it }
                        }
                    }
                }

                if (!isItem && listingType == "rent") {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            EditPropertyField("Security deposit", deposit, KeyboardType.Decimal) { deposit = it }
                        }
                        Column(Modifier.weight(1f)) {
                            EditPropertyField("Maintenance", maintenance, KeyboardType.Decimal) { maintenance = it }
                        }
                    }
                }

                if (!isItem) {
                Text("Area unit", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("sq_ft", "sq_yd", "marla", "kanal", "acre").forEach { value ->
                        FilterChip(
                            selected = areaUnit == value,
                            onClick = { areaUnit = value },
                            label = { Text(value, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                }

                if (!isItem && category == "residential") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            EditPropertyField("Bedrooms", bedrooms, KeyboardType.Number) { bedrooms = it }
                        }
                        Column(Modifier.weight(1f)) {
                            EditPropertyField("Bathrooms", bathrooms, KeyboardType.Number) { bathrooms = it }
                        }
                    }

                    Text("Furnishing", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("unfurnished", "semi_furnished", "furnished").forEach { value ->
                            FilterChip(
                                selected = furnishing == value,
                                onClick = { furnishing = value },
                                label = {
                                    Text(
                                        value.replace('_', ' ').replaceFirstChar { it.uppercase() },
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            )
                        }
                    }
                }

                Text("Location", style = MaterialTheme.typography.titleMedium)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        EditPropertyField("State", state) { state = it }
                    }
                    Column(Modifier.weight(1f)) {
                        EditPropertyField("City", city) { city = it }
                    }
                }
                EditPropertyField("Locality (optional)", locality) { locality = it }

                Text("Photos (${images.size + selectedPhotos.size}/10)", style = MaterialTheme.typography.titleSmall)

                if (current.status == "active") {
                    Text(
                        "Pause this listing from My Properties to manage its photos.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    IconButton(
                        onClick = { photoPicker.launch("image/*") },
                        enabled = !busy && images.size + selectedPhotos.size < 10
                    ) {
                        Icon(
                            Icons.Outlined.AddPhotoAlternate,
                            contentDescription = "Choose photos",
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                if (images.isNotEmpty() || selectedPhotos.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {

                        images.forEachIndexed { index, pair ->
                            val image = pair.first

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier.size(104.dp)
                                ) {
                                    AsyncImage(
                                        model = pair.second,
                                        contentDescription = "Property photo",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                            .clip(RoundedCornerShape(10.dp))
                                    )

                                    IconButton(
                                        onClick = {
                                            perform(
                                                { repository.removeOwnedImage(propertyId, image) },
                                                "Photo removed."
                                            )
                                        },
                                        enabled = !busy && current.status != "active" && images.size > 1,
                                        modifier = Modifier.align(Alignment.TopEnd)
                                            .offset(x = 7.dp, y = (-7).dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = "Remove photo",
                                            modifier = Modifier.size(21.dp),
                                            tint = Color.Black
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            if (image.isCover) "Cover photo" else "Photo ${index + 1}",
                                            style = MaterialTheme.typography.labelMedium,
                                            modifier = Modifier.weight(1f)
                                        )

                                        TextButton(
                                            onClick = {
                                                perform(
                                                    { repository.setOwnedImageCover(image.id ?: error("Image ID missing"), propertyId) },
                                                    "Cover photo updated."
                                                )
                                            },
                                            enabled = !busy && current.status != "active" && !image.isCover
                                        ) {
                                            Text(
                                                if (image.isCover) "Cover" else "Set Cover",
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = {
                                                perform(
                                                    { repository.moveOwnedImage(image.id ?: error("Image ID missing"), propertyId, -1) },
                                                    "Photo order updated."
                                                )
                                            },
                                            enabled = !busy && current.status != "active" && index > 0
                                        ) {
                                            Icon(
                                                Icons.Outlined.ArrowUpward,
                                                contentDescription = "Move photo up"
                                            )
                                        }

                                        IconButton(
                                            onClick = {
                                                perform(
                                                    { repository.moveOwnedImage(image.id ?: error("Image ID missing"), propertyId, 1) },
                                                    "Photo order updated."
                                                )
                                            },
                                            enabled = !busy && current.status != "active" && index < images.lastIndex
                                        ) {
                                            Icon(
                                                Icons.Outlined.ArrowDownward,
                                                contentDescription = "Move photo down"
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        selectedPhotos.chunked(4).forEach { photoRow ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                photoRow.forEach { uri ->
                                    Box(
                                        modifier = Modifier.weight(1f).aspectRatio(1f)
                                    ) {
                                        AsyncImage(
                                            model = uri,
                                            contentDescription = "New property photo",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                                .clip(RoundedCornerShape(10.dp))
                                        )

                                        IconButton(
                                            onClick = { selectedPhotos.remove(uri) },
                                            enabled = !busy,
                                            modifier = Modifier.align(Alignment.TopEnd)
                                                .offset(x = 7.dp, y = (-7).dp)
                                        ) {
                                            Icon(
                                                Icons.Outlined.Close,
                                                contentDescription = "Remove photo",
                                                modifier = Modifier.size(20.dp),
                                                tint = Color.Black
                                            )
                                        }
                                    }
                                }
                                repeat(4 - photoRow.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        perform({
                            repository.updateOwnedProperty(
                                propertyId,
                                publisherType,
                                if (isItem) "sale" else listingType,
                                if (isItem) "residential" else category,
                                propertyType,
                                agencyName, title, description,
                                requireNotNull(price.toDoubleOrNull()) { "Enter a valid price." },
                                if (isItem) null else deposit.toDoubleOrNull(),
                                if (isItem) null else maintenance.toDoubleOrNull(),
                                if (isItem) null else area.toDoubleOrNull(),
                                if (isItem) null else areaUnit.takeIf { area.isNotBlank() },
                                if (isItem) null else bedrooms.toIntOrNull(),
                                if (isItem) null else bathrooms.toIntOrNull(),
                                if (isItem) null else furnishing.takeIf { current.propertyCategory == "residential" },
                                state, city, locality,
                                listingKind = if (isItem) "item" else "property"
                            )
                            if (selectedPhotos.isNotEmpty()) {
                                repository.addOwnedImages(context, propertyId, selectedPhotos.toList())
                                selectedPhotos.clear()
                            }
                        }, if (isItem) "Item details saved." else "Property details saved.")
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (busy) {
                        CircularProgressIndicator()
                    } else {
                        Text("Save Changes")
                    }
                }
            } else if (!loading && property == null) {
                TextButton(onClick = ::load, enabled = !busy) { Text("Retry loading property") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            info?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

@Composable
private fun EditPropertyField(
    label: String,
    value: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType)
    )
}
