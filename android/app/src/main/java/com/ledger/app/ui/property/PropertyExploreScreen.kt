package com.ledger.app.ui.property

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ledger.app.property.PropertyRepository
import com.ledger.app.property.PublicPropertyListing
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

@Composable
fun PropertyExploreScreen(
    onPropertyClick: (String) -> Unit = {},
    onAddPropertyClick: () -> Unit = {},
    onSavedClick: () -> Unit = {},
    onMyPropertiesClick: () -> Unit = {},
    onAdminClick: () -> Unit = {},
    onNotificationsClick: () -> Unit = {},
    bottomBar: @Composable () -> Unit = {}
) {
    val repository = remember { PropertyRepository() }
    val scope = rememberCoroutineScope()
    var listings by remember { mutableStateOf<List<PublicPropertyListing>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var listingType by remember { mutableStateOf("all") }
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

    fun refresh() {
        scope.launch {
            loading = true
            error = null
            runCatching { repository.getPublicListings() }
                .onSuccess { listings = it }
                .onFailure { error = it.message ?: "Unable to load properties." }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        refresh()
        runCatching { repository.isPropertyAdmin() }.onSuccess { isAdmin = it }
    }

    val filtered = listings.filter { item ->
        val query = search.trim()
        val matchesQuery = query.isBlank() || listOfNotNull(
            item.title, item.propertyType, item.city, item.state, item.locality, item.description
        ).any { it.contains(query, ignoreCase = true) }
        val matchesType = listingType == "all" || item.listingType == listingType
        val matchesCategory = category == "all" || item.propertyCategory == category
        val matchesState = stateFilter.isBlank() || item.state.contains(stateFilter.trim(), true)
        val matchesCity = cityFilter.isBlank() || item.city.contains(cityFilter.trim(), true)
        val matchesPropertyType = propertyTypeFilter.isBlank() ||
            item.propertyType.contains(propertyTypeFilter.trim(), true)
        val min = minPrice.toDoubleOrNull()
        val max = maxPrice.toDoubleOrNull()
        val matchesMin = min == null || item.price >= min
        val matchesMax = max == null || item.price <= max
        val beds = bedroomsFilter.toIntOrNull()
        val matchesBeds = beds == null || (item.bedrooms ?: 0) >= beds
        matchesQuery && matchesType && matchesCategory && matchesState && matchesCity &&
            matchesPropertyType && matchesMin && matchesMax && matchesBeds
    }.let { rows ->
        when (sortOrder) {
            "price_low" -> rows.sortedBy { it.price }
            "price_high" -> rows.sortedByDescending { it.price }
            else -> rows.sortedByDescending { it.createdAt }
        }
    }

    fun clearFilters() {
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
    }

    Scaffold(bottomBar = bottomBar) { scaffoldPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(scaffoldPadding)
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Property", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Explore properties across India", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = onAddPropertyClick) { Text("+ Add") }
                    Row {
                        TextButton(onClick = onNotificationsClick) { Text("Alerts") }
                        TextButton(onClick = onSavedClick) { Text("Saved") }
                        TextButton(onClick = onMyPropertiesClick) { Text("My listings") }
                        if (isAdmin) TextButton(onClick = onAdminClick) { Text("Admin") }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Search city, locality or property") }
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChoice("All", listingType == "all") { listingType = "all" }
                FilterChoice("Rent", listingType == "rent") { listingType = "rent" }
                FilterChoice("Buy", listingType == "sale") { listingType = "sale" }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { showFilters = !showFilters }) {
                    Text(if (showFilters) "Hide filters" else "More filters")
                }
            }
            if (showFilters) {
                Column(
                    Modifier.fillMaxWidth().background(
                        MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp)
                    ).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text("Category", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChoice("All", category == "all") { category = "all" }
                        FilterChoice("Residential", category == "residential") { category = "residential" }
                        FilterChoice("Commercial", category == "commercial") { category = "commercial" }
                        FilterChoice("Land", category == "land") { category = "land" }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(stateFilter, { stateFilter = it }, Modifier.weight(1f),
                            singleLine = true, label = { Text("State") })
                        OutlinedTextField(cityFilter, { cityFilter = it }, Modifier.weight(1f),
                            singleLine = true, label = { Text("City") })
                    }
                    OutlinedTextField(propertyTypeFilter, { propertyTypeFilter = it },
                        Modifier.fillMaxWidth(), singleLine = true, label = { Text("Property type (e.g. Flat, House, Shop)") })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(minPrice, { minPrice = it.filter { c -> c.isDigit() || c == '.' } },
                            Modifier.weight(1f), singleLine = true, label = { Text("Min price (INR)") })
                        OutlinedTextField(maxPrice, { maxPrice = it.filter { c -> c.isDigit() || c == '.' } },
                            Modifier.weight(1f), singleLine = true, label = { Text("Max price (INR)") })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(bedroomsFilter, { bedroomsFilter = it.filter(Char::isDigit).take(2) },
                            Modifier.weight(1f), singleLine = true, label = { Text("Minimum bedrooms") })
                        Spacer(Modifier.weight(1f))
                    }
                    Text("Sort by", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChoice("Newest", sortOrder == "newest") { sortOrder = "newest" }
                        FilterChoice("Price ↑", sortOrder == "price_low") { sortOrder = "price_low" }
                        FilterChoice("Price ↓", sortOrder == "price_high") { sortOrder = "price_high" }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = ::clearFilters) { Text("Clear all") }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            Text("${filtered.size} properties found", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Could not load properties", fontWeight = FontWeight.SemiBold)
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = ::refresh) { Text("Retry") }
                }
                filtered.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(if (listings.isEmpty()) "No approved properties listed yet." else "No matching properties found.")
                }
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(filtered, key = { it.id }) { listing ->
                        PropertyListingCard(listing = listing, onClick = { onPropertyClick(listing.id) })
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
        shape = RoundedCornerShape(20.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    ) {
        Text(label, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun PropertyListingCard(listing: PublicPropertyListing, onClick: () -> Unit) {
    val amount = remember(listing.price) {
        NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(listing.price)
    }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 1.dp,
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (listing.listingType == "rent") "FOR RENT" else "FOR SALE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(listing.publisherType.replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            Text(listing.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(listOfNotNull(listing.locality, listing.city, listing.state).joinToString(", "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(amount + if (listing.listingType == "rent") " / month" else "",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            val specs = buildList {
                listing.area?.let { add("$it ${listing.areaUnit.orEmpty()}") }
                listing.bedrooms?.let { add("$it bed") }
                listing.bathrooms?.let { add("$it bath") }
            }
            if (specs.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(specs.joinToString("  •  "), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
