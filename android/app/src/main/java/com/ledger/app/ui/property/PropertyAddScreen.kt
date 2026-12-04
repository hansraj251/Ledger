package com.ledger.app.ui.property

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ledger.app.property.PropertyRepository
import kotlinx.coroutines.launch

@Composable
fun PropertyAddScreen(
    onBack: () -> Unit,
    onSubmitted: (String) -> Unit,
    bottomBar: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { PropertyRepository() }
    val photos = remember { mutableStateListOf<Uri>() }
    var publisherType by remember { mutableStateOf("owner") }
    var listingType by remember { mutableStateOf("rent") }
    var category by remember { mutableStateOf("residential") }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var propertyType by remember { mutableStateOf("house") }
    var price by remember { mutableStateOf("") }
    var deposit by remember { mutableStateOf("") }
    var maintenance by remember { mutableStateOf("") }
    var area by remember { mutableStateOf("") }
    var areaUnit by remember { mutableStateOf("sq_ft") }
    var bedrooms by remember { mutableStateOf("") }
    var bathrooms by remember { mutableStateOf("") }
    var furnishing by remember { mutableStateOf("unfurnished") }
    var agencyName by remember { mutableStateOf("") }
    var state by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("") }
    var locality by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { selected ->
        photos.clear()
        photos.addAll(selected.take(10))
        if (selected.size > 10) error = "Only the first 10 photos were selected."
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).background(Color(0xFFF6F7FB)).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Add property", style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = onBack, enabled = !busy) { Text("Cancel") }
            }
            Text("Publisher type", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = publisherType == "owner", onClick = { publisherType = "owner" }, label = { Text("Owner") })
                FilterChip(selected = publisherType == "agent", onClick = { publisherType = "agent" }, label = { Text("Agent") })
            }
            if (publisherType == "agent") AddPropertyField("Agency name (optional)", agencyName) { agencyName = it }
            Text("Listing type", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = listingType == "rent", onClick = { listingType = "rent" }, label = { Text("Rent") })
                FilterChip(selected = listingType == "sale", onClick = { listingType = "sale" }, label = { Text("Sell") })
            }
            Text("Category", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("residential", "commercial", "land").forEach { value ->
                    FilterChip(selected = category == value, onClick = { category = value }, label = { Text(value.replaceFirstChar { it.uppercase() }) })
                }
            }
            AddPropertyField("Property type (e.g. house, flat, shop, plot)", propertyType) { propertyType = it }
            AddPropertyField("Listing title", title) { title = it }
            OutlinedTextField(value = description, onValueChange = { description = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Description (minimum 20 characters)") }, minLines = 3)
            AddPropertyField(if (listingType == "rent") "Monthly rent (INR)" else "Asking price (INR)", price, KeyboardType.Decimal) { price = it }
            if (listingType == "rent") {
                AddPropertyField("Security deposit (INR, optional)", deposit, KeyboardType.Decimal) { deposit = it }
                AddPropertyField("Maintenance charges (INR, optional)", maintenance, KeyboardType.Decimal) { maintenance = it }
            }
            AddPropertyField("Area (optional)", area, KeyboardType.Decimal) { area = it }
            Text("Area unit", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("sq_ft", "sq_yd", "marla", "kanal", "acre").forEach { value ->
                    FilterChip(selected = areaUnit == value, onClick = { areaUnit = value }, label = { Text(value) })
                }
            }
            if (category == "residential") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) { AddPropertyField("Bedrooms", bedrooms, KeyboardType.Number) { bedrooms = it } }
                    Column(Modifier.weight(1f)) { AddPropertyField("Bathrooms", bathrooms, KeyboardType.Number) { bathrooms = it } }
                }
                Text("Furnishing", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("unfurnished", "semi_furnished", "furnished").forEach { value ->
                        FilterChip(selected = furnishing == value, onClick = { furnishing = value }, label = { Text(value.replace('_', ' ')) })
                    }
                }
            }
            Text("Location", style = MaterialTheme.typography.titleMedium)
            AddPropertyField("State", state) { state = it }
            AddPropertyField("City", city) { city = it }
            AddPropertyField("Locality (optional)", locality) { locality = it }
            Text("Photos (up to 10; first photo is the cover)", style = MaterialTheme.typography.titleMedium)
            Button(onClick = { photoPicker.launch("image/*") }, enabled = !busy) { Text("Choose photos") }
            if (photos.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    photos.take(4).forEach { uri -> AsyncImage(model = uri, contentDescription = "Selected property photo", modifier = Modifier.weight(1f).height(82.dp)) }
                }
                Text("${photos.size} photo(s) selected", style = MaterialTheme.typography.bodySmall)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    error = null
                    scope.launch {
                        busy = true
                        runCatching {
                            repository.createAndSubmit(
                                context = context,
                                publisherType = publisherType,
                                agencyName = agencyName,
                                listingType = listingType,
                                category = category,
                                propertyType = propertyType,
                                title = title,
                                description = description,
                                price = requireNotNull(price.toDoubleOrNull()) { "Enter a valid price." },
                                securityDeposit = deposit.toDoubleOrNull(),
                                maintenance = maintenance.toDoubleOrNull(),
                                area = area.toDoubleOrNull(),
                                areaUnit = areaUnit,
                                bedrooms = bedrooms.toIntOrNull(),
                                bathrooms = bathrooms.toIntOrNull(),
                                furnishing = if (category == "residential") furnishing else null,
                                state = state,
                                city = city,
                                locality = locality,
                                photos = photos.toList()
                            )
                        }.onSuccess { onSubmitted(it) }
                            .onFailure { error = it.message ?: "Could not submit this property." }
                        busy = false
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (busy) CircularProgressIndicator() else Text("Submit for approval")
            }
            Text("Your listing will be visible publicly only after admin approval.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun AddPropertyField(
    label: String,
    value: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType)
    )
}
