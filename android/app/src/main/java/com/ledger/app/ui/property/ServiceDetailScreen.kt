package com.ledger.app.ui.property

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ledger.app.service.ServiceListing
import com.ledger.app.service.ServiceRepository
import java.text.NumberFormat
import java.util.Locale

@Composable
fun ServiceDetailScreen(
    serviceId: String,
    onBack: () -> Unit,
    onEnquire: () -> Unit,
    bottomBar: @Composable () -> Unit = {}
) {
    val repository = remember { ServiceRepository() }
    var service by remember(serviceId) { mutableStateOf<ServiceListing?>(null) }
    var images by remember(serviceId) { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember(serviceId) { mutableStateOf(true) }
    var error by remember(serviceId) { mutableStateOf<String?>(null) }

    LaunchedEffect(serviceId) {
        runCatching {
            service = repository.getPublicListing(serviceId)
            if (service != null) images = repository.getPublicImages(serviceId).map { it.second }
        }.onFailure { error = it.message ?: "Unable to load service details." }
        loading = false
    }

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.surface)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back") }
                Text("Service Details", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            when {
                loading -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null -> Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                service == null -> Text("This service is no longer available.")
                else -> {
                    val item = service!!
                    if (images.isNotEmpty()) {
                        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(images.size) { index ->
                                AsyncImage(images[index], "Service photo",
                                    Modifier.width(280.dp).height(210.dp),
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            }
                        }
                    }
                    Text(item.serviceName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("${item.businessName.orEmpty()} • ${item.categoryName.orEmpty()}",
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    Text(
                        when (item.pricingType) {
                            "quote" -> "Contact for price"
                            "starting_from" -> "Starting from ${formatServicePrice(item.price)}"
                            "per_unit" -> "${formatServicePrice(item.price)} / ${item.priceUnit.orEmpty()}"
                            else -> formatServicePrice(item.price)
                        },
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold
                    )
                    Text(item.description)
                    HorizontalDivider()
                    Text("Service location", fontWeight = FontWeight.SemiBold)
                    Text(listOfNotNull(item.locality, item.city, item.state).joinToString(", "))
                    Text(
                        when (item.serviceMode) {
                            "online" -> "Online service"
                            "at_business" -> "Available at business"
                            "both" -> "At business and customer location"
                            else -> "Available at customer location"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (item.serviceRadiusKm != null) Text("Customer visit radius: ${item.serviceRadiusKm} km")
                    Button(onClick = onEnquire, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.Chat, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Enquire via Ledger Chat")
                    }
                }
            }
        }
    }
}

private fun formatServicePrice(price: Double?): String =
    price?.let { NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(it) } ?: "Contact for price"
