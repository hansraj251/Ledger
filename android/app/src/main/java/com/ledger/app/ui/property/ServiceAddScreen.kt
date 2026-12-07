package com.ledger.app.ui.property

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddBusiness
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MiscellaneousServices
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.ledger.app.service.ServiceBusiness
import com.ledger.app.service.ServiceCategory
import com.ledger.app.service.ServiceRepository
import com.ledger.app.service.ServiceListing
import com.ledger.app.service.parseYouTubeVideoIds
import kotlinx.coroutines.launch
import android.net.Uri

@Composable
fun ServiceAddScreen(
    onBack: () -> Unit,
    onSubmitted: () -> Unit,
    onServiceDetail: (String) -> Unit = {},
    bottomBar: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val repository = remember { ServiceRepository() }
    val scope = rememberCoroutineScope()
    var businesses by remember { mutableStateOf<List<ServiceBusiness>>(emptyList()) }
    var myServices by remember { mutableStateOf<List<com.ledger.app.service.ServiceListing>>(emptyList()) }
    var categories by remember { mutableStateOf<List<ServiceCategory>>(emptyList()) }
    var selectedBusiness by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }

    var showBusinessForm by remember { mutableStateOf(false) }
    var editingBusiness by remember { mutableStateOf<ServiceBusiness?>(null) }
    var editingService by remember { mutableStateOf<ServiceListing?>(null) }
    var deletingBusiness by remember { mutableStateOf<ServiceBusiness?>(null) }
    var deletingService by remember { mutableStateOf<ServiceListing?>(null) }
    var photoManagerService by remember { mutableStateOf<ServiceListing?>(null) }
    var servicePhotoItems by remember { mutableStateOf<List<Pair<com.ledger.app.service.ServiceImage, String>>>(emptyList()) }
    var photoManagerLoading by remember { mutableStateOf(false) }
    var photoManagerError by remember { mutableStateOf<String?>(null) }
    var editingServiceLatitude by remember { mutableStateOf<Double?>(null) }
    var editingServiceLongitude by remember { mutableStateOf<Double?>(null) }
    var businessName by remember { mutableStateOf("") }
    var businessDescription by remember { mutableStateOf("") }
    var businessType by remember { mutableStateOf("") }
    var website by remember { mutableStateOf("") }
    var state by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("") }
    var locality by remember { mutableStateOf("") }
    var pincode by remember { mutableStateOf("") }
    var latitude by remember { mutableStateOf<Double?>(null) }
    var longitude by remember { mutableStateOf<Double?>(null) }

    var categorySlug by remember { mutableStateOf("") }
    var categoryMenu by remember { mutableStateOf(false) }
    var serviceName by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var pricingType by remember { mutableStateOf("quote") }
    var price by remember { mutableStateOf("") }
    var priceUnit by remember { mutableStateOf("") }
    var serviceMode by remember { mutableStateOf("at_customer") }
    var serviceRadius by remember { mutableStateOf("25") }
    var youtubeLinks by remember { mutableStateOf("") }
    var photos by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var locationStatus by remember { mutableStateOf("Location not selected") }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { selected ->
        photos = (photos + selected).distinct().take(10)
    }

    fun reload() {
        scope.launch {
            loading = true
            runCatching {
                categories = repository.getCategories()
                businesses = repository.getMyBusinesses()
                myServices = repository.getMyListings()
            }.onFailure { error = it.message ?: "Unable to load service setup." }
            if (categorySlug.isBlank()) categorySlug = categories.firstOrNull()?.slug.orEmpty()
            if (businesses.none {
                    it.id == selectedBusiness && it.deletedAt == null
                }) {
                selectedBusiness = businesses.firstOrNull {
                    it.deletedAt == null
                }?.id.orEmpty()
            }
            loading = false
        }
    }

    val editPhotoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris ->
        val target = photoManagerService
        if (target != null && uris.isNotEmpty()) {
            scope.launch {
                busy = true
                photoManagerError = null
                runCatching { repository.addServicePhotos(context, target.id, uris.take(10)) }
                    .onSuccess {
                        info = "Photos updated. The service has been sent for admin re-approval."
                        servicePhotoItems = repository.refreshMyServiceImages(context, target.id)
                        reload()
                    }
                    .onFailure { photoManagerError = it.message ?: "Unable to upload photos." }
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            fetchCurrentServiceLocation(context) { loc ->
                if (loc != null) {
                    if (editingService != null) {
                        editingServiceLatitude = loc.latitude
                        editingServiceLongitude = loc.longitude
                    } else {
                        latitude = loc.latitude
                        longitude = loc.longitude
                    }
                    locationStatus = "Location selected"
                } else locationStatus = "Could not get location. Try outdoors and retry."
            }
        } else locationStatus = "Location permission was not granted."
    }

    editingBusiness?.let { target ->
        var eName by remember(target.id) { mutableStateOf(target.businessName) }
        var eDescription by remember(target.id) { mutableStateOf(target.businessDescription) }
        var eType by remember(target.id) { mutableStateOf(target.businessType.orEmpty()) }
        var eWebsite by remember(target.id) { mutableStateOf(target.websiteUrl.orEmpty()) }

        AlertDialog(
            onDismissRequest = { if (!busy) editingBusiness = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = androidx.compose.ui.graphics.Color.White,
            title = { Text("Edit Business Profile", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        eName, { eName = it },
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Business name") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        eDescription, { eDescription = it },
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Business description") },
                        minLines = 3
                    )
                    OutlinedTextField(
                        eType, { eType = it },
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Business type (optional)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        eWebsite, { eWebsite = it },
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Website URL (optional)") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy &&
                        eName.trim().length >= 2 &&
                        eDescription.trim().length >= 20,
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            runCatching {
                                repository.updateBusinessDetails(
                                    target.id, eName, eDescription, eType, eWebsite
                                )
                            }.onSuccess {
                                info = "Business profile updated."
                                editingBusiness = null
                                reload()
                            }.onFailure {
                                error = it.message ?: "Unable to update business."
                            }
                            busy = false
                        }
                    }
                ) {
                    Text(if (busy) "Saving…" else "Save changes")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { editingBusiness = null },
                    enabled = !busy
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    editingService?.let { target ->
        var eCategory by remember(target.id) { mutableStateOf(target.categorySlug) }
        var eName by remember(target.id) { mutableStateOf(target.serviceName) }
        var eDescription by remember(target.id) { mutableStateOf(target.description) }
        var ePricing by remember(target.id) { mutableStateOf(target.pricingType) }
        var ePrice by remember(target.id) { mutableStateOf(target.price?.toString().orEmpty()) }
        var eUnit by remember(target.id) { mutableStateOf(target.priceUnit.orEmpty()) }
        var eMode by remember(target.id) { mutableStateOf(target.serviceMode) }
        var eState by remember(target.id) { mutableStateOf(target.state) }
        var eCity by remember(target.id) { mutableStateOf(target.city) }
        var eLocality by remember(target.id) { mutableStateOf(target.locality.orEmpty()) }
        var eRadius by remember(target.id) { mutableStateOf(target.serviceRadiusKm?.toInt()?.toString() ?: "25") }
        var eYoutubeLinks by remember(target.id) {
            mutableStateOf(target.youtubeVideoIds.joinToString("\n") { "https://www.youtube.com/watch?v=$it" })
        }
        LaunchedEffect(target.id) {
            editingServiceLatitude = target.latitude
            editingServiceLongitude = target.longitude
        }
        var eCategoryExpanded by remember(target.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!busy) editingService = null },
            shape = RoundedCornerShape(26.dp),
            containerColor = androidx.compose.ui.graphics.Color.White,
            tonalElevation = 6.dp,
            title = { Text("Edit Service Listing", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Changes to an approved service will require admin re-approval.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(
                        onClick = { eCategoryExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(categories.firstOrNull { it.slug == eCategory }?.name ?: "Select category")
                    }
                    OutlinedTextField(eName, { eName = it }, Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Service name") }, singleLine = true)
                    OutlinedTextField(eDescription, { eDescription = it }, Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Description") }, minLines = 3)
                    OutlinedTextField(
                        value = eYoutubeLinks,
                        onValueChange = { eYoutubeLinks = it },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("YouTube video links (optional, up to 5)") },
                        supportingText = { Text("Enter one HTTPS YouTube video URL per line. Other websites are not accepted.") },
                        minLines = 2,
                        maxLines = 5
                    )
                    Text("Pricing", fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("quote" to "Quote", "fixed" to "Fixed",
                            "starting_from" to "From", "per_unit" to "Per unit").forEach { (value, label) ->
                            FilterChip(selected = ePricing == value, onClick = { ePricing = value }, label = { Text(label) })
                        }
                    }
                    Text("Service delivery", fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("at_customer" to "At customer", "at_business" to "At business",
                            "both" to "Both", "online" to "Online").forEach { (value, label) ->
                            FilterChip(selected = eMode == value, onClick = { eMode = value }, label = { Text(label) })
                        }
                    }
                    if (ePricing != "quote") {
                        OutlinedTextField(ePrice, { ePrice = it.filter { c -> c.isDigit() || c == '.' } },
                            Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                            label = { Text("Price (INR)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                    if (ePricing == "per_unit") {
                        OutlinedTextField(eUnit, { eUnit = it }, Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            label = { Text("Price unit") }, singleLine = true)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(eState, {
                            eState = it
                            if (it != target.state) {
                                editingServiceLatitude = null
                                editingServiceLongitude = null
                            }
                        }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                            label = { Text("State") }, singleLine = true)
                        OutlinedTextField(eCity, {
                            eCity = it
                            if (it != target.city) {
                                editingServiceLatitude = null
                                editingServiceLongitude = null
                            }
                        }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                            label = { Text("City") }, singleLine = true)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(eLocality, {
                            eLocality = it
                            if (it != target.locality.orEmpty()) {
                                editingServiceLatitude = null
                                editingServiceLongitude = null
                            }
                        }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                            label = { Text("Locality") }, singleLine = true)
                        if (eMode == "at_customer" || eMode == "both") {
                            OutlinedTextField(eRadius, { eRadius = it.filter(Char::isDigit).take(4) },
                                Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                                label = { Text("Radius (Km)") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                    if (eMode != "online") {
                        OutlinedButton(onClick = {
                            permissionLauncher.launch(arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            ))
                        }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Outlined.LocationOn, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Update GPS Location")
                        }
                        Text(
                            if (editingServiceLatitude != null && editingServiceLongitude != null)
                                "GPS location selected"
                            else
                                "GPS location not selected",
                            color = if (editingServiceLatitude != null && editingServiceLongitude != null)
                                androidx.compose.ui.graphics.Color(0xFF2E7D32) else androidx.compose.ui.graphics.Color.Gray,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy && eName.trim().length >= 3 && eDescription.trim().length >= 20 &&
                        eState.trim().length >= 2 && eCity.trim().length >= 2 &&
                        (ePricing == "quote" || ePrice.toDoubleOrNull() != null) &&
                        (ePricing != "per_unit" || eUnit.isNotBlank()) &&
                        (eMode !in listOf("at_customer", "both") || (eRadius.toDoubleOrNull() ?: 0.0) > 0) &&
                        (eMode == "online" || (editingServiceLatitude != null && editingServiceLongitude != null)) &&
                        runCatching { parseYouTubeVideoIds(eYoutubeLinks) }.isSuccess,
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            runCatching {
                                repository.updateServiceDetails(
                                    target.id, eCategory, eName, eDescription, ePricing,
                                    if (ePricing == "quote") null else ePrice.toDoubleOrNull(),
                                    eUnit.ifBlank { null }, eMode, eState, eCity, eLocality.ifBlank { null },
                                    if (eMode in listOf("at_customer", "both")) eRadius.toDoubleOrNull() else null,
                                    if (eMode == "online") null else editingServiceLatitude,
                                    if (eMode == "online") null else editingServiceLongitude,
                                    eYoutubeLinks
                                )
                            }.onSuccess {
                                info = if (target.status == "active")
                                    "Service updated and sent for admin approval."
                                else "Service details updated."
                                editingService = null
                                reload()
                            }.onFailure { error = it.message ?: "Unable to update service." }
                            busy = false
                        }
                    }
                ) { Text(if (busy) "Saving…" else "Save changes") }
            },
            dismissButton = {
                TextButton(onClick = { editingService = null }, enabled = !busy) { Text("Cancel") }
            }
        )
        if (eCategoryExpanded) {
            AlertDialog(
                onDismissRequest = { eCategoryExpanded = false },
                shape = RoundedCornerShape(26.dp),
                containerColor = androidx.compose.ui.graphics.Color.White,
                tonalElevation = 6.dp,
                title = { Text("Select category", fontWeight = FontWeight.Bold) },
                text = {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        categories.forEach { category ->
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    eCategory = category.slug
                                    eCategoryExpanded = false
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (eCategory == category.slug)
                                    androidx.compose.ui.graphics.Color(0xFFFFF8E7)
                                else androidx.compose.ui.graphics.Color(0xFFF7F8FA),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (eCategory == category.slug)
                                        androidx.compose.ui.graphics.Color(0xFFD4AF37)
                                    else androidx.compose.ui.graphics.Color(0xFFE8EAF0)
                                )
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(category.name, modifier = Modifier.weight(1f),
                                        fontWeight = if (eCategory == category.slug) FontWeight.SemiBold else FontWeight.Normal)
                                    if (eCategory == category.slug) {
                                        Text("Selected", color = androidx.compose.ui.graphics.Color(0xFF9A741C),
                                            style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { eCategoryExpanded = false }) { Text("Close") }
                }
            )
        }
    }

    deletingBusiness?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingBusiness = null },
            shape = RoundedCornerShape(26.dp),
            containerColor = androidx.compose.ui.graphics.Color.White,
            tonalElevation = 6.dp,
            title = { Text("Permanently delete business?", fontWeight = FontWeight.Bold) },
            text = { Text("Permanently delete “${target.businessName}”, all its service listings and their photos? This action cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        busy = true
                        runCatching { repository.deleteBusiness(target.id) }
                            .onSuccess {
                                deletingBusiness = null
                                if (selectedBusiness == target.id) selectedBusiness = ""
                                info = "Business and all its service listings have been permanently deleted."
                                reload()
                            }.onFailure { error = it.message ?: "Unable to remove business." }
                        busy = false
                    }
                }, enabled = !busy) { Text("Delete permanently", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deletingBusiness = null }) { Text("Cancel") } }
        )
    }

    deletingService?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingService = null },
            shape = RoundedCornerShape(26.dp),
            containerColor = androidx.compose.ui.graphics.Color.White,
            tonalElevation = 6.dp,
            title = { Text("Remove service listing?", fontWeight = FontWeight.Bold) },
            text = { Text("“${target.serviceName}” will be archived and hidden from the public marketplace. Its record and photos will be retained.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        busy = true
                        runCatching { repository.deleteService(target.id) }
                            .onSuccess {
                                deletingService = null
                                info = "Service listing removed from the marketplace."
                                reload()
                            }.onFailure { error = it.message ?: "Unable to remove service." }
                        busy = false
                    }
                }, enabled = !busy) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deletingService = null }) { Text("Cancel") } }
        )
    }

    photoManagerService?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!busy) photoManagerService = null },
            shape = RoundedCornerShape(26.dp),
            containerColor = androidx.compose.ui.graphics.Color.White,
            tonalElevation = 6.dp,
            title = { Text("Manage service photos", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Changing photos sends an approved service back for admin re-approval.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (photoManagerLoading) {
                        Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else if (servicePhotoItems.isEmpty()) {
                        Text("No service photos found.")
                    } else {
                        servicePhotoItems.forEach { (image, signedUrl) ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(signedUrl)
                                        .memoryCacheKey("service-photo:${image.storagePath}")
                                        .diskCacheKey("service-photo:${image.storagePath}")
                                        .crossfade(true)
                                        .build(),
                                    contentDescription = null,
                                    modifier = Modifier.size(72.dp)
                                )
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(if (image.isCover) "Cover photo" else "Service photo",
                                        fontWeight = FontWeight.SemiBold)
                                    Text("Photo ${image.displayOrder + 1}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(
                                    enabled = !busy && servicePhotoItems.size > 1,
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            photoManagerError = null
                                            runCatching { repository.removeServicePhoto(target.id, image) }
                                                .onSuccess {
                                                    servicePhotoItems = repository.refreshMyServiceImages(context, target.id)
                                                    info = "Photo removed successfully."
                                                    reload()
                                                }
                                                .onFailure { photoManagerError = it.message ?: "Unable to remove photo." }
                                            busy = false
                                        }
                                    }
                                ) {
                                    Icon(Icons.Outlined.DeleteOutline, "Remove photo",
                                        tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            editPhotoPicker.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        },
                        enabled = !busy && servicePhotoItems.size < 10,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.PhotoLibrary, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Add photos (${servicePhotoItems.size}/10)")
                    }
                    photoManagerError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { photoManagerService = null }, enabled = !busy) { Text("Done") }
            }
        )
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).background(androidx.compose.ui.graphics.Color(0xFFF6F7FB))
                .verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Services Marketplace", style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold)
                    Text("Manage your business profiles and service listings",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onBack) { Icon(Icons.Outlined.Close, "Close") }
            }

            if (loading) {
                Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                if (businesses.none { it.deletedAt == null } || showBusinessForm) {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = androidx.compose.ui.graphics.Color.White
                        ),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp, androidx.compose.ui.graphics.Color(0xFFE8EAF0)
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Business Profile", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f))
                                if (businesses.isNotEmpty()) TextButton(onClick = { showBusinessForm = false }) { Text("Cancel") }
                            }
                            Text("Business information", style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(businessName, { businessName = it }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text("Business name") }, singleLine = true)
                            OutlinedTextField(businessDescription, { businessDescription = it }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text("Business description (min. 20 characters)") }, minLines = 3)
                            OutlinedTextField(businessType, { businessType = it }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text("Business type (optional)") }, singleLine = true)
                            OutlinedTextField(website, { website = it }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text("Website URL (optional)") }, singleLine = true)
                            Button(
                                enabled = !busy && businessName.trim().length >= 2 &&
                                    businessDescription.trim().length >= 20,
                                onClick = {
                                    scope.launch {
                                        busy = true; error = null; info = null
                                        runCatching {
                                            repository.createBusinessAndSubmit(
                                                businessName, businessDescription, businessType, website
                                            )
                                        }.onSuccess {
                                            info = "Business profile created. You can now add service listings."
                                            showBusinessForm = false
                                            reload()
                                        }.onFailure { error = it.message ?: "Unable to submit business." }
                                        busy = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { if (busy) CircularProgressIndicator(Modifier.size(18.dp)) else Text("Create Business Profile") }
                        }
                    }
                }

                if (businesses.any { it.deletedAt == null } && !showBusinessForm) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Your Businesses", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { showBusinessForm = true }) {
                            Icon(Icons.Outlined.AddBusiness, null)
                            Text("Add Business")
                        }
                    }
                    businesses.filter { it.deletedAt == null }.forEach { business ->
                        val isSelected = selectedBusiness == business.id

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !busy) {
                                    selectedBusiness = business.id
                                },
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = androidx.compose.ui.graphics.Color.White
                            ),
                            elevation = CardDefaults.cardElevation(
                                defaultElevation = if (isSelected) 4.dp else 2.dp
                            ),
                            border = androidx.compose.foundation.BorderStroke(
                                if (isSelected) 2.dp else 1.dp,
                                if (isSelected)
                                    androidx.compose.ui.graphics.Color(0xFFD4AF37)
                                else
                                    androidx.compose.ui.graphics.Color(0xFFE8E4DA)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = androidx.compose.ui.graphics.Color(0xFFFFF8E7)
                                ) {
                                    Icon(
                                        Icons.Outlined.AddBusiness,
                                        contentDescription = null,
                                        tint = androidx.compose.ui.graphics.Color(0xFFB28A25),
                                        modifier = Modifier.padding(11.dp)
                                    )
                                }

                                Spacer(Modifier.width(12.dp))

                                Text(
                                    business.businessName,
                                    modifier = Modifier.weight(1f),
                                    fontWeight = FontWeight.SemiBold,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = androidx.compose.ui.graphics.Color(0xFF252525)
                                )

                                IconButton(
                                    onClick = { editingBusiness = business },
                                    enabled = !busy
                                ) {
                                    Icon(Icons.Outlined.Edit, "Edit business")
                                }

                                IconButton(
                                    onClick = { deletingBusiness = business },
                                    enabled = !busy
                                ) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        "Remove business",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                    if (myServices.any { it.deletedAt == null }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Your Service Listings", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("${myServices.count { it.deletedAt == null }} listings",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        myServices.filter { it.deletedAt == null }.forEach { service ->
                            Card(
                                Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = androidx.compose.ui.graphics.Color.White
                                ),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp, MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Outlined.MiscellaneousServices, null,
                                            tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.width(9.dp))
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(service.serviceName, fontWeight = FontWeight.SemiBold)
                                            Text("${service.city}, ${service.state}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        ServiceStatusPill(
                                            status = if (service.deletedAt != null) "deleted" else service.status ?: "unknown"
                                        )
                                    }
                                    if (!service.rejectionReason.isNullOrBlank()) {
                                        Text("Review note: ${service.rejectionReason}",
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (service.deletedAt == null &&
                                            service.status in listOf("rejected", "paused", "expired") &&
                                            businesses.any { it.id == service.businessId && it.deletedAt == null }) {
                                            TextButton(onClick = {
                                                scope.launch {
                                                    busy = true
                                                    runCatching { repository.resubmitService(service.id) }
                                                        .onSuccess { info = "Service resubmitted for admin approval."; reload() }
                                                        .onFailure { error = it.message ?: "Unable to resubmit service." }
                                                    busy = false
                                                }
                                            }) { Text("Resubmit for approval") }
                                        }
                                        TextButton(
                                            onClick = { onServiceDetail(service.id) },
                                            enabled = service.deletedAt == null && !busy
                                        ) {
                                            Text("View")
                                        }
                                        TextButton(
                                            onClick = {
                                                photoManagerService = service
                                                servicePhotoItems = repository.getCachedMyServiceImages(context, service.id)
                                                photoManagerLoading = servicePhotoItems.isEmpty()
                                                photoManagerError = null
                                                scope.launch {
                                                    runCatching { repository.refreshMyServiceImages(context, service.id) }
                                                        .onSuccess { servicePhotoItems = it }
                                                        .onFailure { failure ->
                                                            if (servicePhotoItems.isEmpty()) {
                                                                photoManagerError = failure.message ?: "Unable to load service photos."
                                                            }
                                                        }
                                                    photoManagerLoading = false
                                                }
                                            },
                                            enabled = service.deletedAt == null && !busy
                                        ) {
                                            Icon(Icons.Outlined.PhotoLibrary, null)
                                            Text("Photos")
                                        }
                                        Spacer(Modifier.weight(1f))
                                        IconButton(
                                            onClick = {
                                                editingServiceLatitude = service.latitude
                                                editingServiceLongitude = service.longitude
                                                editingService = service
                                            },
                                            enabled = service.deletedAt == null && !busy
                                        ) { Icon(Icons.Outlined.Edit, "Edit service") }
                                        IconButton(
                                            onClick = { deletingService = service },
                                            enabled = service.deletedAt == null && !busy
                                        ) { Icon(Icons.Outlined.DeleteOutline, "Remove service",
                                            tint = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                    }

                    if (businesses.none { it.deletedAt == null }) {
                        Text("Create a Business Profile before adding a service listing.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = androidx.compose.ui.graphics.Color.White
                            ),
                            elevation = CardDefaults.cardElevation(
                                defaultElevation = 3.dp
                            ),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                androidx.compose.ui.graphics.Color(0xFFE8E4DA)
                            )
                        ) {
                            Column(
                                Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.MiscellaneousServices, null,
                                tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text("Create a service listing", style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold)
                                Text("Describe one service per listing",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        OutlinedButton(
                            onClick = { categoryMenu = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(categories.firstOrNull { it.slug == categorySlug }?.name ?: "Select category")
                        }
                        if (categoryMenu) {
                            AlertDialog(
                                onDismissRequest = { categoryMenu = false },
                                shape = RoundedCornerShape(26.dp),
                                containerColor = androidx.compose.ui.graphics.Color.White,
                                tonalElevation = 6.dp,
                                title = { Text("Select category", fontWeight = FontWeight.Bold) },
                                text = {
                                    Column(
                                        Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        categories.forEach { category ->
                                            Surface(
                                                modifier = Modifier.fillMaxWidth().clickable {
                                                    categorySlug = category.slug
                                                    categoryMenu = false
                                                },
                                                shape = RoundedCornerShape(14.dp),
                                                color = if (categorySlug == category.slug)
                                                    androidx.compose.ui.graphics.Color(0xFFFFF8E7)
                                                else androidx.compose.ui.graphics.Color(0xFFF7F8FA),
                                                border = androidx.compose.foundation.BorderStroke(
                                                    1.dp,
                                                    if (categorySlug == category.slug)
                                                        androidx.compose.ui.graphics.Color(0xFFD4AF37)
                                                    else androidx.compose.ui.graphics.Color(0xFFE8EAF0)
                                                )
                                            ) {
                                                Row(
                                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(category.name, modifier = Modifier.weight(1f),
                                                        fontWeight = if (categorySlug == category.slug) FontWeight.SemiBold else FontWeight.Normal)
                                                    if (categorySlug == category.slug) {
                                                        Text("Selected", color = androidx.compose.ui.graphics.Color(0xFF9A741C),
                                                            style = MaterialTheme.typography.labelMedium)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                                confirmButton = {
                                    TextButton(onClick = { categoryMenu = false }) { Text("Close") }
                                }
                            )
                        }
                        OutlinedTextField(serviceName, { serviceName = it }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text("Service name") }, singleLine = true)
                        OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text("Service description (min. 20 characters)") }, minLines = 3)
                        OutlinedTextField(
                            value = youtubeLinks,
                            onValueChange = { youtubeLinks = it },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            label = { Text("YouTube video links (optional, up to 5)") },
                            supportingText = { Text("Enter one HTTPS YouTube video URL per line. Only YouTube links are accepted.") },
                            minLines = 2,
                            maxLines = 5
                        )
                        Text("Pricing", fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("quote" to "Get Quote", "fixed" to "Fixed",
                                "starting_from" to "From", "per_unit" to "Per unit").forEach { (value, label) ->
                                FilterChip(selected = pricingType == value, onClick = { pricingType = value }, label = { Text(label) })
                            }
                        }
                        Text("Service delivery", fontWeight = FontWeight.SemiBold)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("at_customer" to "At customer", "at_business" to "At business",
                                "both" to "Both", "online" to "Online").forEach { (value, label) ->
                                FilterChip(selected = serviceMode == value, onClick = { serviceMode = value }, label = { Text(label) })
                            }
                        }
                        if (pricingType != "quote") {
                            OutlinedTextField(price, { price = it.filter { c -> c.isDigit() || c == '.' } },
                                Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                                label = { Text("Price (INR)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        }
                        if (pricingType == "per_unit") {
                            OutlinedTextField(priceUnit, { priceUnit = it }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), label = { Text("Price unit (e.g. hour, visit)") }, singleLine = true)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(state, { state = it }, Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp), label = { Text("State") }, singleLine = true)
                            OutlinedTextField(city, { city = it }, Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp), label = { Text("City") }, singleLine = true)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(locality, { locality = it }, Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp), label = { Text("Locality") }, singleLine = true)
                            if (serviceMode == "at_customer" || serviceMode == "both") {
                                OutlinedTextField(serviceRadius, { serviceRadius = it.filter(Char::isDigit).take(4) },
                                    Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                                    label = { Text("Radius (Km)") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                        if (serviceMode != "online") {
                            OutlinedButton(onClick = {
                                permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Outlined.LocationOn, null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (latitude == null) "Use current service location" else "Service location selected")
                            }
                        }
                        OutlinedButton(onClick = {
                            photoPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text("Add service photos (${photos.size}/10)")
                        }
                        if (photos.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                photos.forEach { uri ->
                                    Box(
                                        modifier = Modifier.size(76.dp),
                                        contentAlignment = Alignment.TopEnd
                                    ) {
                                        AsyncImage(
                                            model = uri,
                                            contentDescription = "Selected service photo",
                                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp))
                                        )
                                        Surface(
                                            modifier = Modifier.padding(3.dp),
                                            shape = RoundedCornerShape(50),
                                            color = androidx.compose.ui.graphics.Color.White,
                                            shadowElevation = 3.dp
                                        ) {
                                            IconButton(
                                                onClick = { photos = photos.filterNot { it == uri } },
                                                modifier = Modifier.size(26.dp)
                                            ) {
                                                Icon(
                                                    Icons.Outlined.Close,
                                                    contentDescription = "Remove photo",
                                                    modifier = Modifier.size(16.dp),
                                                    tint = androidx.compose.ui.graphics.Color(0xFFB3261E)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Button(
                            enabled = !busy && selectedBusiness.isNotBlank() &&
                                serviceName.trim().length >= 3 && description.trim().length >= 20 &&
                                state.trim().length >= 2 && city.trim().length >= 2 &&
                                photos.isNotEmpty() && (pricingType == "quote" || price.toDoubleOrNull() != null) &&
                                (serviceMode == "online" || latitude != null) &&
                                (serviceMode !in listOf("at_customer", "both") || (serviceRadius.toDoubleOrNull() ?: 0.0) > 0) &&
                                runCatching { parseYouTubeVideoIds(youtubeLinks) }.isSuccess,
                            onClick = {
                                scope.launch {
                                    busy = true; error = null; info = null
                                    runCatching {
                                        repository.createServiceAndSubmit(
                                            context, selectedBusiness, categorySlug, serviceName, description,
                                            pricingType, if (pricingType == "quote") null else price.toDoubleOrNull(),
                                            priceUnit.ifBlank { null }, serviceMode, state, city, locality.ifBlank { null },
                                            serviceRadius.toDoubleOrNull(), latitude, longitude, photos, youtubeLinks
                                        )
                                    }.onSuccess {
                                        info = "Service submitted for admin approval."
                                        serviceName = ""; description = ""; youtubeLinks = ""; photos = emptyList()
                                        onSubmitted()
                                    }.onFailure { error = it.message ?: "Unable to submit service." }
                                    busy = false
                                }
                            }, modifier = Modifier.fillMaxWidth()
                        ) { if (busy) CircularProgressIndicator(Modifier.size(18.dp)) else Text("Submit Service for Approval") }
                            }
                        }
                    }
                }
            }
            info?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}


@Composable
private fun ServiceStatusPill(status: String) {
    val normalized = status.lowercase().replace('_', ' ')
    val color = when (status) {
        "approved", "active" -> MaterialTheme.colorScheme.primary
        "pending_approval" -> MaterialTheme.colorScheme.tertiary
        "rejected" -> MaterialTheme.colorScheme.error
        "deleted" -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = color.copy(alpha = 0.10f),
        contentColor = color,
        shape = RoundedCornerShape(50)
    ) {
        Text(
            normalized.replaceFirstChar { it.uppercase() },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@SuppressLint("MissingPermission")
private fun fetchCurrentServiceLocation(context: Context, onResult: (Location?) -> Unit) {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
    val last = providers.firstNotNullOfOrNull { provider ->
        runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching {
            manager.getCurrentLocation(LocationManager.NETWORK_PROVIDER, null, context.mainExecutor) { location ->
                onResult(location ?: last)
            }
        }.onFailure { onResult(last) }
    } else onResult(last)
}
