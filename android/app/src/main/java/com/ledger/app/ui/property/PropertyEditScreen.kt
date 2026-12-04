package com.ledger.app.ui.property

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
                    if (success == "Property details saved.") onSaved()
                }
                .onFailure { error = it.message ?: "Action failed." }
            busy = false
        }
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).background(Color(0xFFF6F7FB)).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Edit Property", style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = onBack, enabled = !busy) { Text("Back") }
            }
            if (loading) {
                CircularProgressIndicator()
            } else if (property != null) {
                val current = property!!
                Text("Status: ${current.status.replace('_', ' ').uppercase()}", style = MaterialTheme.typography.labelLarge)
                if (current.status == "active") {
                    Text(
                        "Saving details will send this active listing back for admin approval. Pause the listing before changing photos.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text("Publisher type")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("owner", "agent").forEach { value ->
                        androidx.compose.material3.FilterChip(
                            selected = publisherType == value,
                            onClick = { publisherType = value },
                            label = { Text(value.replaceFirstChar { it.uppercase() }) }
                        )
                    }
                }
                if (publisherType == "agent") EditPropertyField("Agency name", agencyName) { agencyName = it }
                EditPropertyField("Title", title) { title = it }
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Description") },
                    minLines = 3
                )
                EditPropertyField(if (current.listingType == "rent") "Monthly rent (INR)" else "Asking price (INR)", price, KeyboardType.Decimal) { price = it }
                if (current.listingType == "rent") {
                    EditPropertyField("Security deposit (INR)", deposit, KeyboardType.Decimal) { deposit = it }
                    EditPropertyField("Maintenance charges (INR)", maintenance, KeyboardType.Decimal) { maintenance = it }
                }
                EditPropertyField("Area", area, KeyboardType.Decimal) { area = it }
                EditPropertyField("Area unit", areaUnit) { areaUnit = it }
                if (current.propertyCategory == "residential") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) { EditPropertyField("Bedrooms", bedrooms, KeyboardType.Number) { bedrooms = it } }
                        Column(Modifier.weight(1f)) { EditPropertyField("Bathrooms", bathrooms, KeyboardType.Number) { bathrooms = it } }
                    }
                    EditPropertyField("Furnishing", furnishing) { furnishing = it }
                }
                Text("Location", style = MaterialTheme.typography.titleMedium)
                EditPropertyField("State", state) { state = it }
                EditPropertyField("City", city) { city = it }
                EditPropertyField("Locality", locality) { locality = it }

                Text("Property photos (${images.size}/10)", style = MaterialTheme.typography.titleMedium)
                if (current.status == "active") {
                    Text("Pause this listing from My Properties to manage its photos.")
                } else {
                    Button(
                        onClick = { photoPicker.launch("image/*") },
                        enabled = !busy && images.size + selectedPhotos.size < 10
                    ) { Text("Add Photos") }
                }
                selectedPhotos.forEachIndexed { index, uri ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AsyncImage(
                            model = uri,
                            contentDescription = "New property photo",
                            modifier = Modifier.weight(1f).height(100.dp)
                        )
                        Column {
                            Text("New photo ${index + 1}", style = MaterialTheme.typography.bodySmall)
                            TextButton(
                                onClick = { selectedPhotos.remove(uri) },
                                enabled = !busy
                            ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
                if (selectedPhotos.isNotEmpty()) {
                    Text(
                        "${selectedPhotos.size} new photo(s) will upload when you tap Save Changes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                images.forEachIndexed { index, pair ->
                    val image = pair.first
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AsyncImage(model = pair.second, contentDescription = "Property photo", modifier = Modifier.fillMaxWidth().height(150.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (image.isCover) "Cover photo" else "Photo ${index + 1}", modifier = Modifier.weight(1f))
                            TextButton(
                                onClick = { perform({ repository.setOwnedImageCover(image.id ?: error("Image ID missing"), propertyId) }, "Cover photo updated.") },
                                enabled = !busy && current.status != "active" && !image.isCover
                            ) { Text("Set Cover") }
                            TextButton(
                                onClick = { perform({ repository.moveOwnedImage(image.id ?: error("Image ID missing"), propertyId, -1) }, "Photo order updated.") },
                                enabled = !busy && current.status != "active" && index > 0
                            ) { Text("Up") }
                            TextButton(
                                onClick = { perform({ repository.moveOwnedImage(image.id ?: error("Image ID missing"), propertyId, 1) }, "Photo order updated.") },
                                enabled = !busy && current.status != "active" && index < images.lastIndex
                            ) { Text("Down") }
                            TextButton(
                                onClick = { perform({ repository.removeOwnedImage(propertyId, image) }, "Photo removed.") },
                                enabled = !busy && current.status != "active" && images.size > 1
                            ) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
                Button(
                    onClick = {
                        perform({
                            repository.updateOwnedProperty(
                                propertyId, publisherType, agencyName, title, description,
                                requireNotNull(price.toDoubleOrNull()) { "Enter a valid price." },
                                deposit.toDoubleOrNull(), maintenance.toDoubleOrNull(),
                                area.toDoubleOrNull(), areaUnit.takeIf { area.isNotBlank() },
                                bedrooms.toIntOrNull(), bathrooms.toIntOrNull(),
                                furnishing.takeIf { current.propertyCategory == "residential" },
                                state, city, locality
                            )
                            if (selectedPhotos.isNotEmpty()) {
                                repository.addOwnedImages(context, propertyId, selectedPhotos.toList())
                                selectedPhotos.clear()
                            }
                        }, "Property details saved.")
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
                Text(
                    "Photo limit: 10 images. Each image must be 10 MB or smaller. JPG, PNG and WebP are supported.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType)
    )
}
