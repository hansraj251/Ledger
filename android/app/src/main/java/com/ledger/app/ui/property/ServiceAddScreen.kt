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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ledger.app.service.ServiceBusiness
import com.ledger.app.service.ServiceCategory
import com.ledger.app.service.ServiceRepository
import com.ledger.app.service.ServiceListing
import kotlinx.coroutines.launch
import android.net.Uri

@Composable
fun ServiceAddScreen(
    onBack: () -> Unit,
    onSubmitted: () -> Unit,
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
    var editingBusinessLatitude by remember { mutableStateOf<Double?>(null) }
    var editingBusinessLongitude by remember { mutableStateOf<Double?>(null) }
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
    var photos by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var locationStatus by remember { mutableStateOf("Location not selected") }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { photos = it.take(10) }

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
                    it.id == selectedBusiness && it.status == "approved" && it.deletedAt == null
                }) {
                selectedBusiness = businesses.firstOrNull {
                    it.status == "approved" && it.deletedAt == null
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
                        servicePhotoItems = repository.getMyServiceImages(target.id)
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
                    when {
                        editingBusiness != null -> {
                            editingBusinessLatitude = loc.latitude
                            editingBusinessLongitude = loc.longitude
                        }
                        editingService != null -> {
                            editingServiceLatitude = loc.latitude
                            editingServiceLongitude = loc.longitude
                        }
                        else -> {
                            latitude = loc.latitude
                            longitude = loc.longitude
                        }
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
        var eState by remember(target.id) { mutableStateOf(target.state) }
        var eCity by remember(target.id) { mutableStateOf(target.city) }
        var eLocality by remember(target.id) { mutableStateOf(target.locality.orEmpty()) }
        var ePincode by remember(target.id) { mutableStateOf(target.pincode.orEmpty()) }
        LaunchedEffect(target.id) {
            editingBusinessLatitude = target.latitude
            editingBusinessLongitude = target.longitude
        }
        AlertDialog(
            onDismissRequest = { if (!busy) editingBusiness = null },
            title = { Text("Edit Business Profile", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Changes to an approved business will be sent for admin review.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(eName, { eName = it }, Modifier.fillMaxWidth(),
                        label = { Text("Business name") }, singleLine = true)
                    OutlinedTextField(eDescription, { eDescription = it }, Modifier.fillMaxWidth(),
                        label = { Text("Business description") }, minLines = 3)
                    OutlinedTextField(eType, { eType = it }, Modifier.fillMaxWidth(),
                        label = { Text("Business type") }, singleLine = true)
                    OutlinedTextField(eWebsite, { eWebsite = it }, Modifier.fillMaxWidth(),
                        label = { Text("Website URL") }, singleLine = true)
                    OutlinedTextField(eState, {
                        eState = it
                        if (it != target.state) {
                            editingBusinessLatitude = null
                            editingBusinessLongitude = null
                        }
                    }, Modifier.fillMaxWidth(), label = { Text("State") }, singleLine = true)
                    OutlinedTextField(eCity, {
                        eCity = it
                        if (it != target.city) {
                            editingBusinessLatitude = null
                            editingBusinessLongitude = null
                        }
                    }, Modifier.fillMaxWidth(), label = { Text("City") }, singleLine = true)
                    OutlinedTextField(eLocality, {
                        eLocality = it
                        if (it != target.locality.orEmpty()) {
                            editingBusinessLatitude = null
                            editingBusinessLongitude = null
                        }
                    }, Modifier.fillMaxWidth(), label = { Text("Locality") }, singleLine = true)
                    OutlinedTextField(ePincode, { ePincode = it.filter(Char::isDigit).take(6) },
                        Modifier.fillMaxWidth(), label = { Text("PIN code") }, singleLine = true)
                    OutlinedButton(onClick = {
                        permissionLauncher.launch(arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ))
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.LocationOn, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (editingBusinessLatitude == null) "Update business GPS location" else "GPS location selected")
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !busy && eName.trim().length >= 2 && eDescription.trim().length >= 20 &&
                        eState.trim().length >= 2 && eCity.trim().length >= 2 &&
                        ((eState == target.state && eCity == target.city &&
                            eLocality == target.locality.orEmpty()) || editingBusinessLatitude != null),
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            runCatching {
                                repository.updateBusinessDetails(
                                    target.id, eName, eDescription, eType, eWebsite,
                                    eState, eCity, eLocality, ePincode.ifBlank { null },
                                    editingBusinessLatitude, editingBusinessLongitude
                                )
                            }.onSuccess {
                                info = if (target.status == "approved")
                                    "Business updated and sent for admin approval."
                                else "Business details updated."
                                editingBusiness = null
                                reload()
                            }.onFailure { error = it.message ?: "Unable to update business." }
                            busy = false
                        }
                    }
                ) { Text(if (busy) "Saving…" else "Save changes") }
            },
            dismissButton = {
                TextButton(onClick = { editingBusiness = null }, enabled = !busy) { Text("Cancel") }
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
        LaunchedEffect(target.id) {
            editingServiceLatitude = target.latitude
            editingServiceLongitude = target.longitude
        }
        var eCategoryExpanded by remember(target.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!busy) editingService = null },
            title = { Text("Edit Service Listing", fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Changes to an approved service will require admin re-approval.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box {
                        OutlinedButton(onClick = { eCategoryExpanded = true },
                            modifier = Modifier.fillMaxWidth()) {
                            Text(categories.firstOrNull { it.slug == eCategory }?.name ?: "Select category")
                        }
                        DropdownMenu(eCategoryExpanded, { eCategoryExpanded = false }) {
                            categories.forEach { category ->
                                DropdownMenuItem(
                                    text = { Text(category.name) },
                                    onClick = { eCategory = category.slug; eCategoryExpanded = false }
                                )
                            }
                        }
                    }
                    OutlinedTextField(eName, { eName = it }, Modifier.fillMaxWidth(),
                        label = { Text("Service name") }, singleLine = true)
                    OutlinedTextField(eDescription, { eDescription = it }, Modifier.fillMaxWidth(),
                        label = { Text("Description") }, minLines = 3)
                    Text("Pricing", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("quote" to "Quote", "fixed" to "Fixed",
                            "starting_from" to "From", "per_unit" to "Per unit").forEach { (value, label) ->
                            FilterChip(selected = ePricing == value, onClick = { ePricing = value }, label = { Text(label) })
                        }
                    }
                    if (ePricing != "quote") {
                        OutlinedTextField(ePrice, { ePrice = it.filter { c -> c.isDigit() || c == '.' } },
                            Modifier.fillMaxWidth(), label = { Text("Price (INR)") }, singleLine = true)
                    }
                    if (ePricing == "per_unit") {
                        OutlinedTextField(eUnit, { eUnit = it }, Modifier.fillMaxWidth(),
                            label = { Text("Price unit") }, singleLine = true)
                    }
                    Text("Service delivery", fontWeight = FontWeight.SemiBold)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("at_customer" to "At customer", "at_business" to "At business",
                            "both" to "Both", "online" to "Online").forEach { (value, label) ->
                            FilterChip(selected = eMode == value, onClick = { eMode = value }, label = { Text(label) })
                        }
                    }
                    OutlinedTextField(eState, {
                        eState = it
                        if (it != target.state) {
                            editingServiceLatitude = null
                            editingServiceLongitude = null
                        }
                    }, Modifier.fillMaxWidth(), label = { Text("State") }, singleLine = true)
                    OutlinedTextField(eCity, {
                        eCity = it
                        if (it != target.city) {
                            editingServiceLatitude = null
                            editingServiceLongitude = null
                        }
                    }, Modifier.fillMaxWidth(), label = { Text("City") }, singleLine = true)
                    OutlinedTextField(eLocality, {
                        eLocality = it
                        if (it != target.locality.orEmpty()) {
                            editingServiceLatitude = null
                            editingServiceLongitude = null
                        }
                    }, Modifier.fillMaxWidth(), label = { Text("Locality") }, singleLine = true)
                    if (eMode == "at_customer" || eMode == "both") {
                        OutlinedTextField(eRadius, { eRadius = it.filter(Char::isDigit).take(4) },
                            Modifier.fillMaxWidth(), label = { Text("Customer visit radius (km)") }, singleLine = true)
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
                            Text(if (editingServiceLatitude == null) "Select service GPS location" else "GPS location selected")
                        }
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
                        (eMode == "online" || (editingServiceLatitude != null && editingServiceLongitude != null)),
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
                                    if (eMode == "online") null else editingServiceLongitude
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
    }

    deletingBusiness?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingBusiness = null },
            title = { Text("Remove business profile?") },
            text = { Text("“${target.businessName}” and all its service listings will be archived and removed from the public marketplace. Existing records and photos will be retained.") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        busy = true
                        runCatching { repository.deleteBusiness(target.id) }
                            .onSuccess {
                                deletingBusiness = null
                                if (selectedBusiness == target.id) selectedBusiness = ""
                                info = "Business and its service listings have been removed from the marketplace."
                                reload()
                            }.onFailure { error = it.message ?: "Unable to remove business." }
                        busy = false
                    }
                }, enabled = !busy) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deletingBusiness = null }) { Text("Cancel") } }
        )
    }

    deletingService?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingService = null },
            title = { Text("Remove service listing?") },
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
                                AsyncImage(signedUrl, contentDescription = null,
                                    modifier = Modifier.size(72.dp))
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
                                                    servicePhotoItems = repository.getMyServiceImages(target.id)
                                                    info = "Photo removed. Service sent for admin re-approval."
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
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Outlined.AddBusiness, null, modifier = Modifier.size(30.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Start with your business profile", fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text("Submit your business for review. Once approved, you can publish individual services.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }

            if (loading) {
                Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                if (businesses.isEmpty() || showBusinessForm) {
                    Card(shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Business Profile", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f))
                                if (businesses.isNotEmpty()) TextButton(onClick = { showBusinessForm = false }) { Text("Cancel") }
                            }
                            Text("Business information", style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(businessName, { businessName = it }, Modifier.fillMaxWidth(), label = { Text("Business name") }, singleLine = true)
                            OutlinedTextField(businessDescription, { businessDescription = it }, Modifier.fillMaxWidth(), label = { Text("Business description (min. 20 characters)") }, minLines = 3)
                            OutlinedTextField(businessType, { businessType = it }, Modifier.fillMaxWidth(), label = { Text("Business type (optional)") }, singleLine = true)
                            OutlinedTextField(website, { website = it }, Modifier.fillMaxWidth(), label = { Text("Website URL (optional)") }, singleLine = true)
                            HorizontalDivider()
                            Text("Business address", style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(state, { state = it }, Modifier.fillMaxWidth(), label = { Text("State") }, singleLine = true)
                            OutlinedTextField(city, { city = it }, Modifier.fillMaxWidth(), label = { Text("City") }, singleLine = true)
                            OutlinedTextField(locality, { locality = it }, Modifier.fillMaxWidth(), label = { Text("Locality (optional)") }, singleLine = true)
                            OutlinedTextField(pincode, { pincode = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth(), label = { Text("PIN code") }, singleLine = true)
                            Text("Business location", style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            OutlinedButton(onClick = {
                                permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Outlined.LocationOn, null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (latitude == null) "Use current business location" else "Business location selected")
                            }
                            Text(locationStatus, style = MaterialTheme.typography.bodySmall)
                            Button(
                                enabled = !busy && businessName.trim().length >= 2 &&
                                    businessDescription.trim().length >= 20 &&
                                    state.trim().length >= 2 && city.trim().length >= 2,
                                onClick = {
                                    scope.launch {
                                        busy = true; error = null; info = null
                                        runCatching {
                                            repository.createBusinessAndSubmit(
                                                businessName, businessDescription, businessType, website,
                                                state, city, locality, pincode.ifBlank { null },
                                                latitude, longitude
                                            )
                                        }.onSuccess {
                                            info = "Business profile submitted for admin approval. You can add services after approval."
                                            showBusinessForm = false
                                            reload()
                                        }.onFailure { error = it.message ?: "Unable to submit business." }
                                        busy = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { if (busy) CircularProgressIndicator(Modifier.size(18.dp)) else Text("Submit Business for Approval") }
                        }
                    }
                }

                if (businesses.isNotEmpty() && !showBusinessForm) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Your Businesses", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { showBusinessForm = true }) {
                            Icon(Icons.Outlined.AddBusiness, null)
                            Text("Add Business")
                        }
                    }
                    businesses.forEach { business ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (selectedBusiness == business.id)
                                    MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surface
                            ),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp, MaterialTheme.colorScheme.outlineVariant
                            )
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.AddBusiness, null,
                                        tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(9.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(business.businessName, fontWeight = FontWeight.SemiBold)
                                        Text("${business.city}, ${business.state}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    ServiceStatusPill(
                                        status = if (business.deletedAt != null) "deleted" else business.status
                                    )
                                }
                                if (!business.rejectionReason.isNullOrBlank()) {
                                    Text("Review note: ${business.rejectionReason}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    if (business.status == "approved" && business.deletedAt == null) {
                                        FilledTonalButton(
                                            onClick = { selectedBusiness = business.id },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(if (selectedBusiness == business.id) "Selected for service" else "Select business")
                                        }
                                    } else if (business.status in listOf("rejected", "paused") &&
                                        business.deletedAt == null) {
                                        TextButton(onClick = {
                                            scope.launch {
                                                busy = true
                                                runCatching { repository.resubmitBusiness(business.id) }
                                                    .onSuccess { info = "Business resubmitted for approval."; reload() }
                                                    .onFailure { error = it.message ?: "Unable to resubmit business." }
                                                busy = false
                                            }
                                        }) { Text("Resubmit") }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    IconButton(
                                        onClick = {
                                            editingBusinessLatitude = business.latitude
                                            editingBusinessLongitude = business.longitude
                                            editingBusiness = business
                                        },
                                        enabled = business.deletedAt == null && !busy
                                    ) { Icon(Icons.Outlined.Edit, "Edit business") }
                                    IconButton(
                                        onClick = { deletingBusiness = business },
                                        enabled = business.deletedAt == null && !busy
                                    ) { Icon(Icons.Outlined.DeleteOutline, "Remove business",
                                        tint = MaterialTheme.colorScheme.error) }
                                }
                            }
                        }
                    }
                    if (myServices.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Your Service Listings", style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("${myServices.count { it.deletedAt == null }} listings",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        myServices.forEach { service ->
                            Card(
                                Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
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
                                            businesses.any { it.id == service.businessId && it.status == "approved" && it.deletedAt == null }) {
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
                                            onClick = {
                                                photoManagerService = service
                                                photoManagerLoading = true
                                                photoManagerError = null
                                                scope.launch {
                                                    runCatching { repository.getMyServiceImages(service.id) }
                                                        .onSuccess { servicePhotoItems = it }
                                                        .onFailure { photoManagerError = it.message ?: "Unable to load service photos." }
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

                    if (businesses.none { it.status == "approved" && it.deletedAt == null }) {
                        Text("No approved business profile is available yet. Service submission will unlock after approval.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                        Box {
                            OutlinedButton(onClick = { categoryMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                Text(categories.firstOrNull { it.slug == categorySlug }?.name ?: "Select category")
                            }
                            DropdownMenu(categoryMenu, { categoryMenu = false }) {
                                categories.forEach { category ->
                                    DropdownMenuItem(text = { Text(category.name) }, onClick = {
                                        categorySlug = category.slug; categoryMenu = false
                                    })
                                }
                            }
                        }
                        OutlinedTextField(serviceName, { serviceName = it }, Modifier.fillMaxWidth(), label = { Text("Service name") }, singleLine = true)
                        OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth(), label = { Text("Service description (min. 20 characters)") }, minLines = 3)
                        Text("Pricing", fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("quote" to "Get Quote", "fixed" to "Fixed", "starting_from" to "Starting from", "per_unit" to "Per unit").forEach { (value, label) ->
                                FilterChip(selected = pricingType == value, onClick = { pricingType = value }, label = { Text(label) })
                            }
                        }
                        if (pricingType != "quote") {
                            OutlinedTextField(price, { price = it.filter { c -> c.isDigit() || c == '.' } },
                                Modifier.fillMaxWidth(), label = { Text("Price (INR)") }, singleLine = true)
                        }
                        if (pricingType == "per_unit") {
                            OutlinedTextField(priceUnit, { priceUnit = it }, Modifier.fillMaxWidth(), label = { Text("Price unit (e.g. hour, visit)") }, singleLine = true)
                        }
                        Text("Service delivery", fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("at_customer" to "At customer", "at_business" to "At business", "both" to "Both", "online" to "Online").forEach { (value, label) ->
                                FilterChip(selected = serviceMode == value, onClick = { serviceMode = value }, label = { Text(label) })
                            }
                        }
                        OutlinedTextField(state, { state = it }, Modifier.fillMaxWidth(), label = { Text("State") }, singleLine = true)
                        OutlinedTextField(city, { city = it }, Modifier.fillMaxWidth(), label = { Text("City") }, singleLine = true)
                        OutlinedTextField(locality, { locality = it }, Modifier.fillMaxWidth(), label = { Text("Locality") }, singleLine = true)
                        if (serviceMode != "online") {
                            OutlinedButton(onClick = {
                                permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Outlined.LocationOn, null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (latitude == null) "Use current service location" else "Service location selected")
                            }
                        }
                        if (serviceMode == "at_customer" || serviceMode == "both") {
                            OutlinedTextField(serviceRadius, { serviceRadius = it.filter(Char::isDigit).take(4) },
                                Modifier.fillMaxWidth(), label = { Text("Customer visit radius (km)") }, singleLine = true)
                        }
                        OutlinedButton(onClick = {
                            photoPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text("Add service photos (${photos.size}/10)")
                        }
                        if (photos.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                photos.take(4).forEach { uri ->
                                    AsyncImage(uri, null, Modifier.size(64.dp))
                                }
                            }
                        }
                        Button(
                            enabled = !busy && selectedBusiness.isNotBlank() &&
                                serviceName.trim().length >= 3 && description.trim().length >= 20 &&
                                state.trim().length >= 2 && city.trim().length >= 2 &&
                                photos.isNotEmpty() && (pricingType == "quote" || price.toDoubleOrNull() != null) &&
                                (serviceMode == "online" || latitude != null) &&
                                (serviceMode !in listOf("at_customer", "both") || (serviceRadius.toDoubleOrNull() ?: 0.0) > 0),
                            onClick = {
                                scope.launch {
                                    busy = true; error = null; info = null
                                    runCatching {
                                        repository.createServiceAndSubmit(
                                            context, selectedBusiness, categorySlug, serviceName, description,
                                            pricingType, if (pricingType == "quote") null else price.toDoubleOrNull(),
                                            priceUnit.ifBlank { null }, serviceMode, state, city, locality.ifBlank { null },
                                            serviceRadius.toDoubleOrNull(), latitude, longitude, photos
                                        )
                                    }.onSuccess {
                                        info = "Service submitted for admin approval."
                                        serviceName = ""; description = ""; photos = emptyList()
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
