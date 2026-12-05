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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ledger.app.property.PropertyRepository
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.outlined.AddPhotoAlternate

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
        val uniqueSelected = selected.distinct().filterNot { it in photos }
        val remaining = 10 - photos.size
        photos.addAll(uniqueSelected.take(remaining))
        if (uniqueSelected.size > remaining) {
            error = "You can select a maximum of 10 photos."
        }
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).background(Color(0xFFF6F7FB)).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                Text("Add Property", style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = onBack, enabled = !busy) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                }
            }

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

            if (publisherType == "agent") {
                AddPropertyField("Agency name (optional)", agencyName) { agencyName = it }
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
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    AddPropertyField(
                        if (listingType == "rent") "Monthly rent" else "Asking price",
                        price,
                        KeyboardType.Decimal
                    ) { price = it }
                }
                Column(Modifier.weight(1f)) {
                    AddPropertyField("Area (optional)", area, KeyboardType.Decimal) { area = it }
                }
            }
            if (listingType == "rent") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        AddPropertyField("Security deposit", deposit, KeyboardType.Decimal) { deposit = it }
                    }
                    Column(Modifier.weight(1f)) {
                        AddPropertyField("Maintenance", maintenance, KeyboardType.Decimal) { maintenance = it }
                    }
                }
            }
            Text("Area unit", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("sq_ft", "sq_yd", "marla", "kanal", "acre").forEach { value ->
                    FilterChip(
                        selected = areaUnit == value,
                        onClick = { areaUnit = value },
                        label = {
                            Text(value, style = MaterialTheme.typography.labelSmall)
                        }
                    )
                }
            }
            if (category == "residential") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) { AddPropertyField("Bedrooms", bedrooms, KeyboardType.Number) { bedrooms = it } }
                    Column(Modifier.weight(1f)) { AddPropertyField("Bathrooms", bathrooms, KeyboardType.Number) { bathrooms = it } }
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
                    AddPropertyField("State", state) { state = it }
                }
                Column(Modifier.weight(1f)) {
                    AddPropertyField("City", city) { city = it }
                }
            }
            AddPropertyField("Locality (optional)", locality) { locality = it }
            IconButton(
                onClick = { photoPicker.launch("image/*") },
                enabled = !busy
            ) {
                Icon(
                    Icons.Outlined.AddPhotoAlternate,
                    contentDescription = "Choose photos",
                    modifier = Modifier.size(28.dp)
                )
            }
            if (photos.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    photos.chunked(4).forEach { photoRow ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            photoRow.forEach { uri ->
                                Box(
                                    Modifier.weight(1f).height(82.dp)
                                ) {
                                    AsyncImage(
                                        model = uri,
                                        contentDescription = "Selected property photo",
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    IconButton(
                                        onClick = { photos.remove(uri) },
                                        enabled = !busy,
                                        modifier = Modifier
                                            .align(androidx.compose.ui.Alignment.TopEnd)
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
                Text("${photos.size}/10 photos selected", style = MaterialTheme.typography.bodySmall)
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
        shape = RoundedCornerShape(12.dp),
        singleLine = true,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType)
    )
}
