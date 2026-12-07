package com.ledger.app.ui.property

import androidx.compose.ui.draw.clip

import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.View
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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

    Scaffold(bottomBar = bottomBar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.surface)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 20.dp),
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("👁 ${views} Views", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.weight(1f))
                        reviewSummary?.let {
                            Text(
                                "★ ${"%.1f".format(Locale.ROOT, it.averageRating)} (${it.reviewCount})",
                                color = Color(0xFFB7791F),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }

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
                    if (location != null) {
                        OutlinedButton(
                            onClick = {
                                val pin = location!!
                                val mapsUri = Uri.parse(
                                    "https://www.google.com/maps/search/?api=1&query=${pin.latitude}%2C${pin.longitude}"
                                )
                                context.startActivity(Intent(Intent.ACTION_VIEW, mapsUri))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.LocationOn, null)
                            Spacer(Modifier.width(8.dp))
                            Text("View exact location in Google Maps")
                        }
                    }

                    if (item.youtubeVideoIds.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { showMoreDetails = !showMoreDetails },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (showMoreDetails) "Hide More Details" else "More Details")
                        }
                        if (showMoreDetails) {
                            Text("Service videos", fontWeight = FontWeight.SemiBold)
                            item.youtubeVideoIds.forEachIndexed { index, videoId ->
                                Text("Video ${index + 1}", style = MaterialTheme.typography.labelMedium)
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

                    if (!isOwner) {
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
}

@Composable
private fun YouTubeServicePlayer(videoId: String) {
    if (!videoId.matches(Regex("^[A-Za-z0-9_-]{11}$"))) {
        Text("This video link is invalid.", color = MaterialTheme.colorScheme.error)
        return
    }

    var showPlayer by remember(videoId) { mutableStateOf(false) }

    if (!showPlayer) {
        // Show the official YouTube thumbnail first. This gives users a real
        // preview instead of an empty/black WebView before playback starts.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black)
                .clickable { showPlayer = true },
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
                "Tap to play",
                modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium
            )
        }
    } else {
        key(videoId) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false

                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadsImagesAutomatically = true
                        settings.mediaPlaybackRequiresUserGesture = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

                        // YouTube's IFrame player uses cross-site cookies/storage in
                        // some playback flows. Keep this enabled only for this WebView.
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                // The HTML is fixed and contains only a validated YouTube ID.
                                // Permit the player and its subframes; prevent the top-level
                                // WebView from navigating away to arbitrary websites.
                                if (request == null || !request.isForMainFrame) return false
                                val host = request.url.host?.lowercase().orEmpty()
                                val isYouTubeHost = host == "youtube.com" ||
                                    host.endsWith(".youtube.com") ||
                                    host == "youtube-nocookie.com" ||
                                    host.endsWith(".youtube-nocookie.com")
                                return !isYouTubeHost
                            }
                        }

                        val html = """
                            <!doctype html>
                            <html>
                              <head>
                                <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
                                <meta name="referrer" content="strict-origin-when-cross-origin">
                                <style>
                                  html, body { margin:0; padding:0; width:100%; height:100%;
                                    overflow:hidden; background:#000; }
                                  #player { position:absolute; inset:0; width:100%; height:100%; }
                                  #player iframe { width:100%; height:100%; }
                                  #player-error { display:none; position:absolute; inset:0; padding:18px;
                                    color:#fff; background:#171717; font:14px sans-serif;
                                    text-align:center; }
                                </style>
                                <script>
                                  var player;
                                  function onYouTubeIframeAPIReady() {
                                    player = new YT.Player('player', {
                                      width: '100%',
                                      height: '100%',
                                      videoId: '$videoId',
                                      playerVars: {
                                        autoplay: 0,
                                        controls: 1,
                                        playsinline: 1,
                                        rel: 0,
                                        enablejsapi: 1,
                                        origin: 'https://www.youtube.com'
                                      },
                                      events: {
                                        onError: function(event) {
                                          document.getElementById('player-error').style.display = 'flex';
                                          document.getElementById('player-error').innerText =
                                            'This video cannot be played here. Open it on YouTube instead.';
                                        }
                                      }
                                    });
                                  }
                                </script>
                                <script src="https://www.youtube.com/iframe_api"></script>
                              </head>
                              <body>
                                <div id="player"></div>
                                <div id="player-error"></div>
                              </body>
                            </html>
                        """.trimIndent()

                        // A real HTTPS origin is required by the official IFrame API.
                        loadDataWithBaseURL(
                            "https://www.youtube.com/",
                            html,
                            "text/html",
                            "UTF-8",
                            null
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(14.dp))
            )
        }
    }
}

private fun formatServicePrice(price: Double?): String =
    price?.let { NumberFormat.getCurrencyInstance(Locale("en", "IN")).format(it) } ?: "Contact for price"
