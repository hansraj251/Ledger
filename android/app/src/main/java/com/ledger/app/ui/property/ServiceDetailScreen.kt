package com.ledger.app.ui.property

import com.ledger.app.chat.ChatShareContactPicker

import androidx.compose.ui.draw.clip

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import coil.compose.AsyncImage
import com.ledger.app.service.ServiceListing
import com.ledger.app.service.ServiceRepository
import com.ledger.app.service.ServiceReview
import com.ledger.app.service.ServiceReviewContext
import com.ledger.app.service.ServiceReviewSummary
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

@Composable
fun ServiceDetailScreen(
    serviceId: String,
    onBack: () -> Unit,
    onEnquire: () -> Unit,
    bottomBar: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val repository = remember { ServiceRepository() }
    val scope = rememberCoroutineScope()
    var service by remember(serviceId) { mutableStateOf<ServiceListing?>(null) }
    var images by remember(serviceId) { mutableStateOf<List<String>>(emptyList()) }
    var location by remember(serviceId) { mutableStateOf<com.ledger.app.service.ServiceLocation?>(null) }
    var isOwner by remember(serviceId) { mutableStateOf(false) }
    var views by remember(serviceId) { mutableStateOf(0L) }
    var reviews by remember(serviceId) { mutableStateOf<List<ServiceReview>>(emptyList()) }
    var reviewSummary by remember(serviceId) { mutableStateOf<ServiceReviewSummary?>(null) }
    var reviewContext by remember(serviceId) { mutableStateOf<ServiceReviewContext?>(null) }
    var selectedRating by remember(serviceId) { mutableIntStateOf(0) }
    var reviewText by remember(serviceId) { mutableStateOf("") }
    var reviewBusy by remember(serviceId) { mutableStateOf(false) }
    var reviewMessage by remember(serviceId) { mutableStateOf<String?>(null) }
    var showMoreDetails by remember(serviceId) { mutableStateOf(false) }
    var loading by remember(serviceId) { mutableStateOf(true) }
    var error by remember(serviceId) { mutableStateOf<String?>(null) }
    var showShareDialog by remember(serviceId) { mutableStateOf(false) }

    LaunchedEffect(serviceId) {
        runCatching {
            val ownListing = runCatching { repository.getMyListing(serviceId) }.getOrNull()
            isOwner = ownListing != null
            service = repository.getPublicListing(serviceId) ?: ownListing
            val item = service
            if (item != null) {
                images = if (isOwner) {
                    runCatching { repository.getMyServiceImages(serviceId).map { it.second } }
                        .getOrElse { repository.getPublicImages(serviceId).map { it.second } }
                } else {
                    repository.getPublicImages(serviceId).map { it.second }
                }
                location = runCatching { repository.getServiceLocation(serviceId) }.getOrNull()
                views = runCatching { repository.registerServiceView(serviceId) }.getOrDefault(0L)
                reviews = runCatching { repository.getServiceReviews(serviceId) }.getOrDefault(emptyList())
                reviewSummary = runCatching { repository.getServiceReviewSummary(serviceId) }.getOrNull()
                reviewContext = runCatching { repository.getServiceReviewContext(serviceId) }.getOrNull()
                reviewContext?.let {
                    selectedRating = it.myRating ?: 0
                    reviewText = it.myReview.orEmpty()
                }
            }
        }.onFailure { error = it.message ?: "Unable to load service details." }
        loading = false
    }

    Scaffold(
        bottomBar = {
            Column {
                if (!loading && service != null && !isOwner) {
                    Button(
                        onClick = onEnquire,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Outlined.Chat, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Enquire via Ledger Chat")
                    }
                }
                bottomBar()
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.surface),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back") }
                Text("Service Details", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (service != null) {
                    IconButton(onClick = { showShareDialog = true }) {
                        Icon(Icons.Outlined.Share, contentDescription = "Share service in Ledger Chat")
                    }
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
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
                                AsyncImage(
                                    images[index],
                                    "Service photo",
                                    Modifier.width(280.dp).height(210.dp),
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                                )
                            }
                        }
                    }
                    Text(item.serviceName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "${item.businessName.orEmpty()} • ${item.categoryName.orEmpty()}".trim(' ', '•'),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        when (item.pricingType) {
                            "quote" -> "Contact for price"
                            "starting_from" -> "Starting from ${formatServicePrice(item.price)}"
                            "per_unit" -> "${formatServicePrice(item.price)} / ${item.priceUnit.orEmpty()}"
                            else -> formatServicePrice(item.price)
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(item.description)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        reviewSummary?.let {
                            Text(
                                "★ ${"%.1f".format(Locale.ROOT, it.averageRating)} (${it.reviewCount})",
                                color = Color(0xFFB7791F),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text("${views} Views", style = MaterialTheme.typography.labelLarge)
                    }

                    HorizontalDivider()
                    Text("Location", fontWeight = FontWeight.SemiBold)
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
                    if (location != null || item.youtubeVideoIds.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (item.youtubeVideoIds.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { showMoreDetails = !showMoreDetails }
                                ) {
                                    Text(if (showMoreDetails) "Hide More Details" else "More Details")
                                }
                            }

                            Spacer(Modifier.weight(1f))

                            if (location != null) {
                                IconButton(
                                    onClick = {
                                        val pin = location!!
                                        val mapsUri = Uri.parse(
                                            "https://www.google.com/maps/search/?api=1&query=${pin.latitude}%2C${pin.longitude}"
                                        )
                                        context.startActivity(Intent(Intent.ACTION_VIEW, mapsUri))
                                    }
                                ) {
                                    Icon(
                                        Icons.Outlined.LocationOn,
                                        contentDescription = "Open location in Google Maps"
                                    )
                                }
                            }
                        }

                        if (showMoreDetails && item.youtubeVideoIds.isNotEmpty()) {
                            item.youtubeVideoIds.forEach { videoId ->
                                YouTubeServicePlayer(videoId)
                            }
                        }
                    }

                    HorizontalDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Ratings & Reviews", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (reviewSummary == null || reviewSummary?.reviewCount == 0L) {
                            Text("No reviews yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text(
                                "★ ${"%.1f".format(Locale.ROOT, reviewSummary!!.averageRating)} out of 5 · ${reviewSummary!!.reviewCount} reviews",
                                color = Color(0xFFB7791F),
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        when {
                            isOwner -> Text(
                                "You are the service provider. You cannot review your own service.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                            reviewContext?.canReview == true -> {
                                Text(
                                    if (reviewContext?.myRating != null) "Update your review" else "Write a review",
                                    fontWeight = FontWeight.SemiBold
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    (1..5).forEach { star ->
                                        Text(
                                            if (star <= selectedRating) "★" else "☆",
                                            color = Color(0xFFB7791F),
                                            style = MaterialTheme.typography.headlineMedium,
                                            modifier = Modifier.clickable { selectedRating = star }
                                        )
                                    }
                                }
                                OutlinedTextField(
                                    value = reviewText,
                                    onValueChange = { reviewText = it.take(1000) },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Your review") },
                                    placeholder = { Text("Share your experience with this service") },
                                    minLines = 3,
                                    maxLines = 5
                                )
                                Button(
                                    enabled = !reviewBusy && selectedRating in 1..5 && reviewText.trim().length >= 3,
                                    onClick = {
                                        scope.launch {
                                            reviewBusy = true
                                            reviewMessage = null
                                            runCatching {
                                                repository.submitServiceReview(serviceId, selectedRating, reviewText)
                                                reviews = repository.getServiceReviews(serviceId)
                                                reviewSummary = repository.getServiceReviewSummary(serviceId)
                                                reviewContext = repository.getServiceReviewContext(serviceId)
                                            }.onSuccess {
                                                reviewMessage = "Your review has been saved."
                                            }.onFailure {
                                                reviewMessage = it.message ?: "Unable to save your review."
                                            }
                                            reviewBusy = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (reviewBusy) "Saving…" else if (reviewContext?.myRating != null) "Update Review" else "Submit Review")
                                }
                                reviewMessage?.let {
                                    Text(it, color = if (it.contains("saved", true)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                                }
                            }
                            reviewContext != null -> Text(
                                "Only customers who have sent an enquiry message for this service through Ledger Chat can leave a review.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                            else -> Text(
                                "Sign in to Ledger Online to check review eligibility.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                        reviews.forEach { review ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(review.reviewerName, fontWeight = FontWeight.SemiBold)
                                Text("★".repeat(review.rating) + "☆".repeat(5 - review.rating), color = Color(0xFFB7791F))
                                Text(review.reviewText)
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }

                }
            }
            }
        }
    }
    if (showShareDialog && service != null) {
        val item = service!!
        ChatShareContactPicker(
            item = com.ledger.app.chat.ChatSharedItem(
                itemType = "service",
                itemId = item.id,
                title = item.serviceName,
                price = when (item.pricingType) {
                    "quote" -> "Contact for price"
                    "starting_from" -> "Starting from ${formatServicePrice(item.price)}"
                    "per_unit" -> "${formatServicePrice(item.price)} / ${item.priceUnit.orEmpty()}"
                    else -> formatServicePrice(item.price)
                },
                location = listOfNotNull(item.locality, item.city, item.state).joinToString(", "),
                imageUrl = images.firstOrNull().orEmpty()
            ),
            onDismiss = { showShareDialog = false },
            onSent = { count ->
                showShareDialog = false
                android.widget.Toast.makeText(context, "Service shared with $count contact${if (count == 1) "" else "s"}.", android.widget.Toast.LENGTH_SHORT).show()
            }
        )
    }

}

@Composable
private fun YouTubeServicePlayer(videoId: String) {
    if (!videoId.matches(Regex("^[A-Za-z0-9_-]{11}$"))) {
        Text("This video link is invalid.", color = MaterialTheme.colorScheme.error)
        return
    }

    val context = LocalContext.current
    val videoUrl = "https://www.youtube.com/watch?v=$videoId"

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
            .clickable {
                val youtubeIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(videoUrl)
                ).apply {
                    setPackage("com.google.android.youtube")
                }

                try {
                    context.startActivity(youtubeIntent)
                } catch (_: android.content.ActivityNotFoundException) {
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(videoUrl))
                        )
                    } catch (_: android.content.ActivityNotFoundException) {
                        android.widget.Toast.makeText(
                            context,
                            "No app available to play this video.",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            contentDescription = "YouTube video preview",
            modifier = Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop
        )

        Surface(
            color = Color.Black.copy(alpha = 0.78f),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(
                "▶",
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                color = Color.White,
                style = MaterialTheme.typography.headlineMedium
            )
        }

        Text(
            "Tap to play on YouTube",
            modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium
        )
    }



}

private fun formatServicePrice(price: Double?): String =
    price?.let { NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(it) } ?: "Contact for price"
