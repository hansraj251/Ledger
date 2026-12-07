package com.ledger.app.ui.property

import android.util.Log
import android.Manifest
import android.content.Context
import android.location.Location
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddHomeWork
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.ListAlt
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.Button

import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ledger.app.property.PropertyRepository
import com.ledger.app.property.PublicPropertyListing
import com.ledger.app.service.ServiceRepository
import com.ledger.app.service.ServiceMarketplaceImageLoader
import com.ledger.app.service.ServiceListing
import com.ledger.app.marketplace.MarketplaceFeedRepository
import com.ledger.app.marketplace.MarketplaceFeedEntry
import com.ledger.app.service.requestServiceDeviceLocation
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import coil.request.ImageRequest

private val PropertyBlue = Color(0xFF246BCE)
private val PropertyText = Color(0xFF172033)
private val PropertyMuted = Color(0xFF697386)

@Composable
fun PropertyExploreScreen(
    onPropertyClick: (String) -> Unit = {},
    onAddPropertyClick: () -> Unit = {},
    onAddAnythingClick: () -> Unit = {},
    onAddServicesClick: () -> Unit = {},
    onServiceClick: (String) -> Unit = {},
    onSavedClick: () -> Unit = {},
    onMyPropertiesClick: () -> Unit = {},
    onAdminClick: () -> Unit = {},
    onNotificationsClick: () -> Unit = {},
    bottomBar: @Composable () -> Unit = {}
) {
    val repository = remember { PropertyRepository() }
    val serviceRepository = remember { ServiceRepository() }
    val marketplaceRepository = remember { MarketplaceFeedRepository() }
    var feedEntries by remember { mutableStateOf<List<MarketplaceFeedEntry>>(emptyList()) }
    var serviceError by remember { mutableStateOf<String?>(null) }
    var nearbyLatitude by remember { mutableStateOf<Double?>(null) }
    var nearbyLongitude by remember { mutableStateOf<Double?>(null) }
    var nearbyEnabled by remember { mutableStateOf(false) }
    var nearbyRadius by remember { mutableStateOf(25f) }
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var hasMore by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadMoreError by remember { mutableStateOf<String?>(null) }
    var loadMoreRetryCounter by remember { mutableStateOf(0) }
    var refreshCounter by remember { mutableStateOf(0) }
    var requestGeneration by remember { mutableStateOf(0) }

    var search by remember { mutableStateOf("") }
    var listingType by remember { mutableStateOf("all") }
    var listingKind by remember { mutableStateOf("all") }
    var category by remember { mutableStateOf("all") }
    var stateFilter by remember { mutableStateOf("") }
    var cityFilter by remember { mutableStateOf("") }
    var propertyTypeFilter by remember { mutableStateOf("") }
    var minPrice by remember { mutableStateOf("") }
    var maxPrice by remember { mutableStateOf("") }
    var bedroomsFilter by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf("newest") }

    var showFilters by remember { mutableStateOf(false) }
    var isAdmin by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var listingKindMenuExpanded by remember { mutableStateOf(false) }

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val pageSize = 10
    val nearbyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            requestServiceDeviceLocation(context) { location ->
                if (location != null) {
                    nearbyLatitude = location.latitude
                    nearbyLongitude = location.longitude
                    nearbyEnabled = true
                    refreshCounter++
                } else {
                    serviceError = "Could not obtain your current location. Try again outdoors."
                    error = serviceError
                }
            }
        } else {
            serviceError = "Location permission was not granted."
            error = serviceError
        }
    }

    LaunchedEffect(Unit) {
        runCatching { repository.isPropertyAdmin() }
            .onSuccess { isAdmin = it }
    }

    LaunchedEffect(
        search, listingKind, listingType, category, stateFilter, cityFilter,
        propertyTypeFilter, minPrice, maxPrice, bedroomsFilter,
        sortOrder, refreshCounter, nearbyEnabled, nearbyLatitude, nearbyLongitude, nearbyRadius
    ) {
        val currentGeneration = ++requestGeneration
        if (search.isNotBlank()) kotlinx.coroutines.delay(350)
        loading = true
        error = null
        serviceError = null
        loadMoreError = null
        loadingMore = false
        feedEntries = emptyList()
        hasMore = true
        listState.requestScrollToItem(0)

        runCatching {
            kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                marketplaceRepository.getPage(
                    offset = 0,
                    pageSize = pageSize,
                    search = search.trim(),
                    state = stateFilter.trim(),
                    city = cityFilter.trim(),
                    listingKind = listingKind,
                    listingType = listingType,
                    category = category,
                    propertyType = propertyTypeFilter,
                    minPrice = minPrice.toDoubleOrNull(),
                    maxPrice = maxPrice.toDoubleOrNull(),
                    minBedrooms = bedroomsFilter.toIntOrNull(),
                    sortOrder = sortOrder,
                    nearbyLatitude = if (nearbyEnabled) nearbyLatitude else null,
                    nearbyLongitude = if (nearbyEnabled) nearbyLongitude else null,
                    nearbyRadiusKm = nearbyRadius.toDouble(),
                )
            } ?: error("Marketplace request timed out after 20 seconds.")
        }.onSuccess { page ->
            if (requestGeneration == currentGeneration) {
                feedEntries = page
                hasMore = page.size == pageSize
            }
        }.onFailure {
            if (requestGeneration == currentGeneration) error = it.message ?: "Unable to load Marketplace listings."
        }
        if (requestGeneration == currentGeneration) loading = false
    }

    LaunchedEffect(
        listState, search, listingKind, listingType, category, stateFilter, cityFilter,
        propertyTypeFilter, minPrice, maxPrice, bedroomsFilter, sortOrder,
        nearbyEnabled, nearbyLatitude, nearbyLongitude, nearbyRadius, loadMoreRetryCounter
    ) {
        snapshotFlow {
            Triple(
                listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,
                feedEntries.size,
                loading
            )
        }.collect { (lastVisibleIndex, currentSize, isLoading) ->
            if (!isLoading && !loadingMore && hasMore && currentSize > 0 &&
                lastVisibleIndex >= currentSize - 3
            ) {
                val pageGeneration = requestGeneration
                loadingMore = true
                loadMoreError = null
                runCatching {
                    marketplaceRepository.getPage(
                        offset = feedEntries.size,
                        pageSize = pageSize,
                        search = search.trim(),
                        state = stateFilter.trim(),
                        city = cityFilter.trim(),
                        listingKind = listingKind,
                        listingType = listingType,
                        category = category,
                        propertyType = propertyTypeFilter,
                        minPrice = minPrice.toDoubleOrNull(),
                        maxPrice = maxPrice.toDoubleOrNull(),
                        minBedrooms = bedroomsFilter.toIntOrNull(),
                        sortOrder = sortOrder,
                        nearbyLatitude = if (nearbyEnabled) nearbyLatitude else null,
                        nearbyLongitude = if (nearbyEnabled) nearbyLongitude else null,
                        nearbyRadiusKm = nearbyRadius.toDouble(),
                    )
                }.onSuccess { page ->
                    if (requestGeneration == pageGeneration) {
                        val existing = feedEntries.mapTo(mutableSetOf()) { "${it::class.simpleName}-${it.id}" }
                        feedEntries = feedEntries + page.filter { existing.add("${it::class.simpleName}-${it.id}") }
                        hasMore = page.size == pageSize
                    }
                }.onFailure {
                    if (requestGeneration == pageGeneration) {
                        loadMoreError = it.message ?: "Unable to load more listings."
                    }
                }
                if (requestGeneration == pageGeneration) loadingMore = false
            }
        }
    }

    fun clearFilters() {
        search = ""
        listingKind = "all"
        listingType = "all"
        category = "all"
        stateFilter = ""
        cityFilter = ""
        propertyTypeFilter = ""
        minPrice = ""
        maxPrice = ""
        bedroomsFilter = ""
        sortOrder = "newest"
        nearbyEnabled = false
        nearbyLatitude = null
        nearbyLongitude = null
        nearbyRadius = 25f
    }

    Scaffold(bottomBar = bottomBar) { scaffoldPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(scaffoldPadding)
                .background(Color(0xFFF6F7FB))
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(when (listingKind) { "item" -> "Search anything"; "services" -> "Search services"; else -> "Search listings" }) },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                        focusedBorderColor = PropertyBlue,
                        unfocusedBorderColor = Color(0xFFE1E5ED)
                    )
                )
                IconButton(onClick = onNotificationsClick) {
                    Icon(
                        Icons.Outlined.NotificationsNone,
                        contentDescription = "Alerts",
                        tint = PropertyText
                    )
                }
                if (isAdmin) {
                    IconButton(onClick = onAdminClick) {
                        Icon(
                            Icons.Outlined.AdminPanelSettings,
                            contentDescription = "Admin",
                            tint = PropertyText
                        )
                    }
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "Property menu", tint = PropertyText)
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = Color.White,
                        tonalElevation = 5.dp,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Add Property") },
                            leadingIcon = { Icon(Icons.Outlined.AddHomeWork, null) },
                            onClick = { menuExpanded = false; onAddPropertyClick() }
                        )
                        DropdownMenuItem(
                            text = { Text("Add Other Items") },
                            leadingIcon = { Icon(Icons.Outlined.Category, null) },
                            onClick = { menuExpanded = false; onAddAnythingClick() }
                        )
                        DropdownMenuItem(
                            text = { Text("Add Services") },
                            leadingIcon = { Icon(Icons.Outlined.Build, null) },
                            onClick = { menuExpanded = false; onAddServicesClick() }
                        )
                        DropdownMenuItem(
                            text = { Text("Saved") },
                            leadingIcon = { Icon(Icons.Outlined.BookmarkBorder, null) },
                            onClick = { menuExpanded = false; onSavedClick() }
                        )
                        DropdownMenuItem(
                            text = { Text("My Listings") },
                            leadingIcon = { Icon(Icons.Outlined.ListAlt, null) },
                            onClick = { menuExpanded = false; onMyPropertiesClick() }
                        )
                        DropdownMenuItem(
                            text = { Text("Alerts") },
                            leadingIcon = { Icon(Icons.Outlined.NotificationsNone, null) },
                            onClick = { menuExpanded = false; onNotificationsClick() }
                        )
                        if (isAdmin) {
                            DropdownMenuItem(
                                text = { Text("Admin") },
                                leadingIcon = { Icon(Icons.Outlined.AdminPanelSettings, null) },
                                onClick = { menuExpanded = false; onAdminClick() }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(7.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { listingKindMenuExpanded = true },
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, Color(0xFFE0E5EE)),
                        shadowElevation = 1.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                when (listingKind) {
                                    "property" -> "Properties"
                                    "item" -> "Other Items"
                                    "services" -> "Services"
                                    else -> "All"
                                },
                                color = PropertyText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text("▾", color = PropertyMuted)
                        }
                    }

                    DropdownMenu(
                        expanded = listingKindMenuExpanded,
                        onDismissRequest = { listingKindMenuExpanded = false },
                        modifier = Modifier.background(Color.White),
                        containerColor = Color.White,
                        tonalElevation = 4.dp,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        DropdownMenuItem(
                            text = { Text("All") },
                            onClick = {
                                listingKindMenuExpanded = false
                                listingKind = "all"
                                showFilters = false

                                // Clear all active filters and search
                                search = ""
                                listingType = "all"
                                category = "all"
                                stateFilter = ""
                                cityFilter = ""
                                propertyTypeFilter = ""
                                minPrice = ""
                                maxPrice = ""
                                bedroomsFilter = ""
                                sortOrder = "newest"

                                // Reset nearby service search
                                nearbyEnabled = false
                                nearbyLatitude = null
                                nearbyLongitude = null
                                nearbyRadius = 25f
                                refreshCounter++
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Properties") },
                            onClick = {
                                listingKindMenuExpanded = false
                                listingKind = "property"
                                listingType = "all"
                                propertyTypeFilter = ""
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Other Items") },
                            onClick = {
                                listingKindMenuExpanded = false
                                listingKind = "item"
                                listingType = "all"
                                category = "all"
                                propertyTypeFilter = ""
                                bedroomsFilter = ""
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Services") },
                            onClick = {
                                listingKindMenuExpanded = false
                                listingKind = "services"
                                listingType = "all"
                                category = "all"
                                propertyTypeFilter = ""
                                bedroomsFilter = ""
                            }
                        )
                    }
                }

                if (listingKind == "all") {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                listingKind = "services"
                                listingType = "all"
                                category = "all"
                                propertyTypeFilter = ""
                                bedroomsFilter = ""
                            },
                        shape = RoundedCornerShape(14.dp),
                        color = Color.White,
                        border = BorderStroke(1.dp, Color(0xFFE0E5EE)),
                        shadowElevation = 1.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "Services",
                                color = PropertyText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text("→", color = PropertyMuted)
                        }
                    }
                }

                if (listingKind == "property") {
                    FilterChoice("Rent", listingType == "rent") { listingType = "rent" }
                    FilterChoice("Buy", listingType == "sale") { listingType = "sale" }
                }
                if (listingKind != "all") {
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = { showFilters = !showFilters },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.size(4.dp))
                        Text(if (showFilters) "Hide" else "Filter")
                    }
                }
            }
            if (showFilters && listingKind != "all") {
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp).background(
                        Color.White, RoundedCornerShape(16.dp)
                    ).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    if (listingKind == "services") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Nearby services", fontWeight = FontWeight.SemiBold)
                                Text(
                                    if (nearbyEnabled) "Showing services within ${nearbyRadius.toInt()} km"
                                    else "Use your location to find nearby providers",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PropertyMuted
                                )
                            }
                            TextButton(onClick = {
                                nearbyPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            }) { Text(if (nearbyEnabled) "Refresh location" else "Use location") }
                        }
                        if (nearbyEnabled) {
                            Slider(
                                value = nearbyRadius,
                                onValueChange = { nearbyRadius = it },
                                valueRange = 1f..100f,
                                onValueChangeFinished = { refreshCounter++ }
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("1 km", style = MaterialTheme.typography.labelSmall)
                                Text("${nearbyRadius.toInt()} km", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                Text("100 km", style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(onClick = {
                                nearbyEnabled = false
                                nearbyLatitude = null
                                nearbyLongitude = null
                                refreshCounter++
                            }) { Text("Turn off nearby search") }
                        }
                        HorizontalDivider()
                    }
                    if (listingKind == "services") {
                        Text("Services are filtered by search, state and city.", style = MaterialTheme.typography.bodySmall, color = PropertyMuted)
                    } else if (listingKind != "item") {
                        Text("Category", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChoice("All", category == "all") { category = "all" }
                            FilterChoice("Residential", category == "residential") { category = "residential" }
                            FilterChoice("Commercial", category == "commercial") { category = "commercial" }
                            FilterChoice("Land", category == "land") { category = "land" }
                        }
                    } else {
                        OutlinedTextField(
                            propertyTypeFilter,
                            { propertyTypeFilter = it },
                            Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            label = { Text("Item category") }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(stateFilter, { stateFilter = it }, Modifier.weight(1f),
                            singleLine = true, shape = RoundedCornerShape(12.dp), label = { Text("State") })
                        OutlinedTextField(cityFilter, { cityFilter = it }, Modifier.weight(1f),
                            singleLine = true, shape = RoundedCornerShape(12.dp), label = { Text("City") })
                    }
                    if (listingKind != "item" && listingKind != "services") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                propertyTypeFilter,
                                { propertyTypeFilter = it },
                                Modifier.weight(1f),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                label = { Text("Property type") }
                            )
                            OutlinedTextField(
                                bedroomsFilter,
                                { bedroomsFilter = it.filter(Char::isDigit).take(2) },
                                Modifier.weight(1f),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                label = { Text("Min Bedrooms") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                            )
                        }
                    }
                    if (listingKind != "services") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(minPrice, { minPrice = it.filter { c -> c.isDigit() || c == '.' } },
                            Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(12.dp), label = { Text("Min price (INR)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        OutlinedTextField(maxPrice, { maxPrice = it.filter { c -> c.isDigit() || c == '.' } },
                            Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(12.dp), label = { Text("Max price (INR)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                    if (listingKind != "services") {
                        Text("Sort by", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChoice("Newest", sortOrder == "newest") { sortOrder = "newest" }
                            FilterChoice("Price ↑", sortOrder == "price_low") { sortOrder = "price_low" }
                            FilterChoice("Price ↓", sortOrder == "price_high") { sortOrder = "price_high" }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = ::clearFilters) { Text("Clear all") }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null -> Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xFFEFF4FB),
                        modifier = Modifier.size(58.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.Search,
                                contentDescription = null,
                                tint = PropertyBlue,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Text(
                        error ?: "You're offline or connection is unavailable",
                        fontWeight = FontWeight.SemiBold,
                        color = PropertyText
                    )
                    Text(
                        "Check your internet connection and try again. Your filters are still saved.",
                        color = PropertyMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        onClick = { refreshCounter++ },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Retry")
                    }
                }
                feedEntries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(when (listingKind) {
                        "item" -> "No matching items found."
                        "services" -> "No matching services found."
                        else -> "No matching listings found."
                    })
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(top = 2.dp, bottom = 18.dp)
                ) {
                    items(feedEntries, key = { "${it::class.simpleName}-${it.id}" }) { entry ->
                        when (entry) {
                            is MarketplaceFeedEntry.Property -> PropertyListingCard(
                                listing = entry.listing,
                                repository = repository,
                                isPremium = entry.isPremium,
                                onClick = { onPropertyClick(entry.listing.id) }
                            )
                            is MarketplaceFeedEntry.Service -> ServiceListingCard(
                                listing = entry.listing,
                                repository = serviceRepository,
                                isPremium = entry.isPremium,
                                onClick = { onServiceClick(entry.listing.id) }
                            )
                        }
                    }

                    if (loadingMore) {
                        item {
                            Box(
                                Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }

                    if (loadMoreError != null) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    loadMoreError.orEmpty(),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                TextButton(
                                    onClick = { loadMoreRetryCounter++ }
                                ) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(13.dp),
        color = if (selected) Color(0xFFE7F0FF) else Color.White,
        border = BorderStroke(1.dp, if (selected) PropertyBlue else Color(0xFFE0E5EE))
    ) {
        Text(label, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            color = if (selected) PropertyBlue else PropertyText,
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun PropertyListingCard(
    listing: PublicPropertyListing,
    repository: PropertyRepository,
    isPremium: Boolean = false,
    onClick: () -> Unit
) {
    var imageUrl by remember(listing.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(listing.id) {
        runCatching {
            repository.getPublicImages(listing.id).firstOrNull()?.second
        }.onSuccess {
            imageUrl = it
        }
    }
    val amount = remember(listing.price) {
        NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(listing.price)
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(19.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, if (isPremium) Color(0xFFD8BC78) else Color(0xFFE9ECF2)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (imageUrl != null) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = "Property photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(104.dp, 112.dp)
                        .clip(RoundedCornerShape(14.dp))
                )
            } else {
                Surface(
                    modifier = Modifier.size(104.dp, 112.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFF0F5FF)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.AddHomeWork,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                            tint = PropertyBlue
                        )
                    }
                }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (listing.listingKind == "item") "FOR SALE"
                        else if (listing.listingType == "rent") "FOR RENT" else "FOR SALE",
                        color = PropertyBlue,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        listing.publisherType.replaceFirstChar { it.uppercase() },
                        color = PropertyMuted,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(listing.title, color = PropertyText, fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleMedium, maxLines = 2)
                Spacer(Modifier.height(3.dp))
                Text(
                    listOfNotNull(listing.locality, listing.city, listing.state).joinToString(", "),
                    color = PropertyMuted,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1
                )
                Spacer(Modifier.height(5.dp))
                Text(amount + if (listing.listingKind != "item" && listing.listingType == "rent") " / month" else "",
                    color = PropertyText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (listing.listingKind == "item") {
                    Text(
                        listing.propertyType,
                        style = MaterialTheme.typography.bodySmall,
                        color = PropertyMuted
                    )
                } else {
                    val specs = buildList {
                        listing.area?.let { add("$it ${listing.areaUnit.orEmpty()}") }
                        listing.bedrooms?.let { add("$it bed") }
                        listing.bathrooms?.let { add("$it bath") }
                    }
                    if (specs.isNotEmpty()) {
                        Spacer(Modifier.height(3.dp))
                        Text(specs.joinToString("  •  "), style = MaterialTheme.typography.bodySmall, color = PropertyMuted)
                    }
                }
            }
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Open property",
                tint = Color(0xFF8792A5), modifier = Modifier.size(21.dp))
        }
    }
}


@Composable
private fun ServiceListingCard(
    listing: ServiceListing,
    repository: ServiceRepository,
    isPremium: Boolean = false,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var photo by remember(listing.id) { mutableStateOf(repository.getCachedPublicPhoto(context, listing.id)) }
    LaunchedEffect(listing.id) {
        runCatching { repository.refreshPublicPhoto(context, listing.id) }
            .onSuccess { refreshed -> if (refreshed != null) photo = refreshed }
    }
    val priceText = when (listing.pricingType) {
        "quote" -> "Contact for price"
        "starting_from" -> "Starting from " + (listing.price?.let {
            NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(it)
        } ?: "Contact for price")
        "per_unit" -> (listing.price?.let {
            NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(it)
        } ?: "Contact for price") + " / " + listing.priceUnit.orEmpty()
        else -> listing.price?.let {
            NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(it)
        } ?: "Contact for price"
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(19.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, if (isPremium) Color(0xFFD8BC78) else Color(0xFFE9ECF2)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (photo != null) {
                AsyncImage(
                    imageLoader = ServiceMarketplaceImageLoader.get(context),
                    model = ImageRequest.Builder(context)
                        .data(photo!!.url)
                        .memoryCacheKey(photo!!.cacheKey)
                        .diskCacheKey(photo!!.cacheKey)
                        .crossfade(false)
                        .build(),
                    contentDescription = "Service photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(104.dp, 112.dp).clip(RoundedCornerShape(14.dp))
                )
            } else {
                Surface(Modifier.size(104.dp, 112.dp), shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFF0F5FF)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Category, null, tint = PropertyBlue, modifier = Modifier.size(28.dp))
                    }
                }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("SERVICE • ${listing.categoryName ?: listing.categorySlug.replace('_', ' ')}",
                        color = PropertyBlue, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                        maxLines = 1, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(3.dp))
                Text(listing.serviceName, color = PropertyText, fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleMedium, maxLines = 2)
                Text(listing.businessName.orEmpty(), color = PropertyMuted,
                    style = MaterialTheme.typography.bodySmall, maxLines = 1)
                Text(listOfNotNull(listing.locality, listing.city, listing.state).joinToString(", "),
                    color = PropertyMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                Spacer(Modifier.height(5.dp))
                Text(priceText, color = PropertyText, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Open service",
                tint = Color(0xFF8792A5), modifier = Modifier.size(21.dp))
        }
    }
}
