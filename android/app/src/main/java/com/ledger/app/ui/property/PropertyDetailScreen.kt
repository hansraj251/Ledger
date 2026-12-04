package com.ledger.app.ui.property

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
                TextButton(onClick = onBack) { Text("← Back") }
                Text("Property details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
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
                                        modifier = Modifier.fillParentMaxWidth().height(230.dp),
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
                                Text("Property details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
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
                        Spacer(Modifier.height(16.dp))
                        Text("Description", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(item.description, style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(18.dp))
                        TextButton(onClick = {
                            if (CloudSupabaseClient.client.auth.currentUserOrNull() == null) onFavoriteLoginRequired()
                            else scope.launch {
                                favoriteBusy = true
                                runCatching { repository.setFavorite(propertyId, !isFavorite) }
                                    .onSuccess { isFavorite = !isFavorite }
                                    .onFailure { Toast.makeText(context, it.message ?: "Could not update saved property.", Toast.LENGTH_LONG).show() }
                                favoriteBusy = false
                            }
                        }, modifier = Modifier.fillMaxWidth(), enabled = !favoriteBusy) {
                            Text(if (isFavorite) "✓ Saved property" else "♡ Save property")
                        }
                        Button(onClick = onContactClick, modifier = Modifier.fillMaxWidth()) { Text("Contact publisher") }
                        Spacer(Modifier.height(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.Medium)
    }
}
