package com.ledger.app.read

import com.ledger.app.chat.ChatShareContactPicker

import com.ledger.app.chat.ChatSharedItem

import androidx.compose.ui.platform.LocalContext

import android.content.Intent

import android.net.Uri

import java.util.Locale


import androidx.compose.foundation.Image

import androidx.compose.foundation.layout.heightIn

import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.background

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable

import androidx.compose.foundation.border

import androidx.compose.foundation.layout.Arrangement

import androidx.compose.foundation.layout.Box

import androidx.compose.foundation.layout.BoxWithConstraints

import androidx.compose.foundation.layout.Column

import androidx.compose.foundation.layout.PaddingValues

import androidx.compose.foundation.layout.Row

import androidx.compose.foundation.layout.Spacer

import androidx.compose.foundation.layout.fillMaxSize

import androidx.compose.foundation.layout.fillMaxWidth

import androidx.compose.foundation.layout.height

import androidx.compose.foundation.layout.padding

import androidx.compose.foundation.layout.size

import androidx.compose.foundation.layout.width

import androidx.compose.foundation.lazy.LazyColumn
import kotlinx.coroutines.flow.collect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.rememberLazyListState

import androidx.compose.foundation.lazy.items

import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.material.icons.Icons

import androidx.compose.material.icons.filled.Close

import androidx.compose.material.icons.filled.Favorite

import androidx.compose.material.icons.outlined.FavoriteBorder

import androidx.compose.material.icons.outlined.Share

import androidx.compose.material.icons.outlined.AdminPanelSettings

import androidx.compose.material.icons.outlined.Search

import androidx.compose.material.icons.outlined.FilterList

import androidx.compose.material3.Button

import androidx.compose.material3.OutlinedButton

import androidx.compose.material3.Card

import androidx.compose.material3.CardDefaults

import androidx.compose.material3.CircularProgressIndicator

import androidx.compose.material3.Checkbox

import androidx.compose.material3.ExperimentalMaterial3Api

import androidx.compose.material3.Icon

import androidx.compose.material3.IconButton

import androidx.compose.material3.MaterialTheme

import androidx.compose.material3.OutlinedTextField

import androidx.compose.material3.OutlinedTextFieldDefaults

import androidx.compose.material3.Scaffold

import androidx.compose.material3.Surface

import androidx.compose.material3.Text

import androidx.compose.material3.TextButton

import androidx.compose.runtime.Composable

import androidx.compose.runtime.LaunchedEffect

import androidx.compose.runtime.produceState

import androidx.compose.runtime.getValue

import androidx.compose.runtime.mutableStateOf

import androidx.compose.runtime.remember

import androidx.compose.runtime.rememberCoroutineScope

import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.runtime.setValue

import androidx.compose.ui.Alignment

import androidx.compose.ui.window.DialogProperties

import androidx.compose.ui.window.Dialog

import androidx.compose.ui.Modifier

import androidx.compose.ui.draw.clip

import androidx.compose.ui.graphics.Color

import androidx.compose.ui.graphics.asImageBitmap

import androidx.compose.ui.layout.ContentScale

import androidx.compose.ui.text.font.FontWeight

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import kotlinx.coroutines.CancellationException




import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)

@Composable

fun ReadScreen(

    isPremium: Boolean,

    onBack: () -> Unit,

    onUpgradeClick: () -> Unit,

    bottomBar: @Composable () -> Unit = {},

    initialBookId: String? = null,

    onInitialBookHandled: () -> Unit = {}

) {

    val context = LocalContext.current

    val scope = rememberCoroutineScope()

    val repository = remember { ReadRepository() }

    val adminRepository = remember { ReadAdminRepository() }

    var query by rememberSaveable { mutableStateOf("") }

    val initialCachedBooks = remember { repository.getCachedPublishedBooks(context) }

    var books by remember { mutableStateOf(initialCachedBooks) }
    var visibleBookCount by rememberSaveable { mutableStateOf(10) }

    var loading by rememberSaveable { mutableStateOf(initialCachedBooks.isEmpty()) }

    var error by rememberSaveable { mutableStateOf<String?>(null) }

    var reloadKey by remember { mutableStateOf(0) }

    val supportedCountries = listOf(
        "IN" to "India", "US" to "USA", "GB" to "UK", "CA" to "Canada",
        "AU" to "Australia", "NZ" to "New Zealand", "SG" to "Singapore",
        "AE" to "UAE", "PK" to "Pakistan", "BD" to "Bangladesh"
    )
    val countryPrefs = remember {
        context.getSharedPreferences("read_news_settings", android.content.Context.MODE_PRIVATE)
    }
    var selectedCountryCode by rememberSaveable {
        mutableStateOf(countryPrefs.getString("selected_country", "IN") ?: "IN")
    }
    val selectedCountryName = supportedCountries.firstOrNull { it.first == selectedCountryCode }?.second ?: "India"
    val countryNewsTab = selectedCountryName
    val readTabs = listOf(countryNewsTab, "World", "Business", "Tech", "Sports", "Books")
    var selectedReadTab by rememberSaveable { mutableStateOf("India") }
    var showCountryPicker by rememberSaveable { mutableStateOf(false) }
    var countryLongPressMode by rememberSaveable {
        mutableStateOf(countryPrefs.getBoolean("country_long_press_mode", false))
    }
    LaunchedEffect(countryNewsTab) {
        if (selectedReadTab == "India" || supportedCountries.any { it.second == selectedReadTab }) {
            selectedReadTab = countryNewsTab
        }
    }
    var newsArticles by remember { mutableStateOf<List<ReadNewsArticle>>(emptyList()) }
    var newsLoading by remember { mutableStateOf(false) }
    var newsRefresh by remember { mutableStateOf(0) }
    var newsError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedReadTab, newsRefresh) {
        if (selectedReadTab != "Books") {
            newsLoading = true
            newsError = null
            try {
                newsArticles = ReadNewsRepository.fetch(if (selectedReadTab == countryNewsTab) "India" else if (selectedReadTab == "Tech") "Technology" else selectedReadTab, selectedCountryCode)
            } catch (t: Throwable) {
                newsError = t.message ?: "Unable to load news. Check your internet connection."
                newsArticles = emptyList()
            } finally {
                newsLoading = false
            }
        }
    }

    var openingBookId by remember { mutableStateOf<String?>(null) }

    var sampleError by remember { mutableStateOf<String?>(null) }

    var isAdmin by remember { mutableStateOf(false) }

    var showAdmin by rememberSaveable { mutableStateOf(false) }

    var selectedBook by remember { mutableStateOf<ReadBook?>(null) }

    var ratingSummary by remember { mutableStateOf<ReadBookRatingSummary?>(null) }

    var ratingSummaries by remember { mutableStateOf<Map<String, ReadBookRatingSummary>>(emptyMap()) }

    var ratingsLoaded by remember { mutableStateOf(false) }

    var ratingsUnavailable by remember { mutableStateOf(false) }

    var ratingBusy by remember { mutableStateOf(false) }

    var ratingError by remember { mutableStateOf<String?>(null) }

    var showSharePicker by remember { mutableStateOf(false) }

    var sharingBook by remember { mutableStateOf<ReadBook?>(null) }

    var showPremiumDialog by rememberSaveable { mutableStateOf(false) }

    var favoriteIds by remember { mutableStateOf(repository.getCachedFavoriteIds(context)) }

    var showFavoritesOnly by rememberSaveable { mutableStateOf(false) }

    var showCategoryDialog by rememberSaveable { mutableStateOf(false) }

    var selectedCategories by remember { mutableStateOf<Set<String>>(emptySet()) }

    var draftCategories by remember { mutableStateOf<Set<String>>(emptySet()) }

    val availableCategories = remember(books) {

        books.map { it.category.trim() }

            .filter { it.isNotBlank() }

            .distinctBy { it.lowercase() }

            .sortedBy { it.lowercase() }

    }

    LaunchedEffect(Unit) {

        isAdmin = adminRepository.isAdmin()

        if (repository.hasOnlineAccount()) {

            runCatching { repository.refreshFavoriteIds(context) }

                .onSuccess { favoriteIds = it }

        }

    }

    LaunchedEffect(reloadKey) {
        // Always paint the local snapshot first. The repository contacts Supabase only
        // when the 15-minute catalogue cache expires, or when the user explicitly retries.
        val cached = repository.getCachedPublishedBooks(context)
        if (cached.isNotEmpty()) {
            books = cached
            loading = false
            error = null
        } else {
            loading = true
            error = null
        }

        try {
            val latest = repository.refreshPublishedBooks(context, force = reloadKey > 0)
            books = latest
            error = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            if (cached.isEmpty() || reloadKey > 0) error = readConnectionMessage(t, repository.hasOnlineAccount())
        } finally {
            loading = false
        }
    }

    LaunchedEffect(initialBookId, loading, books) {

        val requestedId = initialBookId

        if (!requestedId.isNullOrBlank() && !loading) {

            val match = books.firstOrNull { it.id == requestedId }

            if (match != null) {

                selectedBook = match

            } else {

                sampleError = "This book is no longer available in the reading library."

            }

            onInitialBookHandled()

        }

    }

    LaunchedEffect(books, loading) {

        if (loading) return@LaunchedEffect

        if (books.isEmpty()) {
            ratingSummaries = emptyMap()
            ratingsLoaded = true
            ratingsUnavailable = false
            return@LaunchedEffect
        }

        ratingsLoaded = false
        ratingsUnavailable = false

        runCatching { repository.getBookRatingSummaries() }
            .onSuccess { summaries -> ratingSummaries = summaries.associateBy { it.bookId } }
            .onFailure {
                ratingSummaries = emptyMap()
                ratingsUnavailable = true
            }

        ratingsLoaded = true
    }

    LaunchedEffect(selectedBook?.id) {

        ratingSummary = null

        ratingError = null

        val bookId = selectedBook?.id ?: return@LaunchedEffect

        runCatching { repository.getBookRatingSummary(bookId) }

            .onSuccess { ratingSummary = it }

            .onFailure { ratingError = readConnectionMessage(it, repository.hasOnlineAccount()) }

    }

    if (showAdmin && isAdmin) {

        ReadAdminScreen(
            onBack = {
                showAdmin = false
                reloadKey += 1
            }
        )

        return

    }

    val filteredBooks = books.filter { book ->

        (!showFavoritesOnly || book.id in favoriteIds) &&

            (selectedCategories.isEmpty() || book.category.trim() in selectedCategories) &&

            (query.isBlank() || listOf(book.title, book.author, book.category, book.description)

                .any { it.contains(query.trim(), ignoreCase = true) })

    }


    // Search uses the full catalogue; only rendering is batched.
    val displayedBooks = filteredBooks.take(visibleBookCount)
    val listState = rememberLazyListState()

    LaunchedEffect(query, showFavoritesOnly, selectedCategories, books) {
        visibleBookCount = 10
        listState.scrollToItem(0)
    }

    LaunchedEffect(listState, visibleBookCount, filteredBooks.size) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.map { it.key }
        }.collect { visibleKeys ->
            val lastVisibleBookIndex = displayedBooks.indexOfLast { book ->
                visibleKeys.contains(book.id)
            }
            if (
                lastVisibleBookIndex >= (displayedBooks.size - 4).coerceAtLeast(0) &&
                displayedBooks.size < filteredBooks.size
            ) {
                visibleBookCount = (visibleBookCount + 10).coerceAtMost(filteredBooks.size)
            }
        }
    }

    Scaffold(

        bottomBar = bottomBar,

        containerColor = Color(0xFFF6F7FB)

    ) { padding ->

        LazyColumn(
            state = listState,

            modifier = Modifier

                .fillMaxSize()

                .padding(padding)

                .background(Color(0xFFF6F7FB)),

            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),

            verticalArrangement = Arrangement.spacedBy(14.dp)

        ) {

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    readTabs.forEach { tab ->
                        val active = selectedReadTab == tab
                        Text(
                            text = tab,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) Color(0xFF315D9B) else Color.White)
                                .border(1.dp, if (active) Color(0xFF315D9B) else Color(0xFFE1E5ED), RoundedCornerShape(12.dp))
                                .combinedClickable(
                                    onClick = {
                                        if (tab == countryNewsTab) {
                                            if (countryLongPressMode) {
                                                selectedReadTab = countryNewsTab
                                            } else {
                                                showCountryPicker = true
                                            }
                                        } else {
                                            selectedReadTab = tab
                                        }
                                    },
                                    onLongClick = {
                                        if (tab == countryNewsTab) showCountryPicker = true
                                    }
                                )
                                .padding(horizontal = 1.dp, vertical = 8.dp),
                            color = if (active) Color.White else Color(0xFF465266),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 9.sp),
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }

            if (selectedReadTab == "Books") {

            item {

                Row(

                    modifier = Modifier

                        .fillMaxWidth()

                        .padding(top = 4.dp),

                    verticalAlignment = Alignment.CenterVertically,

                    horizontalArrangement = Arrangement.spacedBy(8.dp)

                ) {

                    OutlinedTextField(

                        value = query,

                        onValueChange = { query = it },

                        modifier = Modifier.weight(1f),

                        singleLine = true,

                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },

                        placeholder = { Text("Search") },

                        shape = RoundedCornerShape(16.dp),

                        colors = OutlinedTextFieldDefaults.colors(

                            focusedContainerColor = Color.White,

                            unfocusedContainerColor = Color.White,

                            focusedBorderColor = Color(0xFF315D9B),

                            unfocusedBorderColor = Color(0xFFE1E5ED)

                        )

                    )

                    IconButton(

                        onClick = {

                            draftCategories = selectedCategories.toSet()

                            showCategoryDialog = true

                        },

                        modifier = Modifier

                            .size(52.dp)

                            .clip(RoundedCornerShape(16.dp))

                            .background(

                                if (selectedCategories.isNotEmpty()) Color(0xFFEAF1FC)

                                else Color.White

                            )

                            .border(

                                1.dp,

                                if (selectedCategories.isNotEmpty()) Color(0xFF9DB7DF)

                                else Color(0xFFE1E5ED),

                                RoundedCornerShape(16.dp)

                            )

                    ) {

                        Icon(

                            imageVector = Icons.Outlined.FilterList,

                            contentDescription = "Filter by category",

                            tint = if (selectedCategories.isNotEmpty()) {

                                Color(0xFF315D9B)

                            } else {

                                Color(0xFF687386)

                            }

                        )

                    }

                    IconButton(

                        onClick = { showFavoritesOnly = !showFavoritesOnly },

                        modifier = Modifier

                            .size(52.dp)

                            .clip(RoundedCornerShape(16.dp))

                            .background(if (showFavoritesOnly) Color(0xFFFFF0F2) else Color.White)

                            .border(1.dp, Color(0xFFE1E5ED), RoundedCornerShape(16.dp))

                    ) {

                        Icon(

                            imageVector = if (showFavoritesOnly) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,

                            contentDescription = if (showFavoritesOnly) "Show all books" else "Show favorite books",

                            tint = if (showFavoritesOnly) Color(0xFFD84A62) else Color(0xFF687386)

                        )

                    }

                    if (isAdmin) {

                        IconButton(

                            onClick = { showAdmin = true },

                            modifier = Modifier

                                .size(52.dp)

                                .clip(RoundedCornerShape(16.dp))

                                .background(Color.White)

                                .border(1.dp, Color(0xFFE1E5ED), RoundedCornerShape(16.dp))

                        ) {

                            Icon(

                                Icons.Outlined.AdminPanelSettings,

                                contentDescription = "Book administration",

                                tint = Color(0xFF315D9B)

                            )

                        }

                    }

                }

            }

            if (sampleError != null) item {

                ReadConnectionNotice(message = sampleError.orEmpty(), onRetry = { reloadKey++ }, retryLabel = "Reload library")

            }

            if (loading) item {

                Column(

                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),

                    horizontalAlignment = Alignment.CenterHorizontally,

                    verticalArrangement = Arrangement.spacedBy(10.dp)

                ) {

                    CircularProgressIndicator()

                    Text("Loading books…", color = MaterialTheme.colorScheme.onSurfaceVariant)

                }

            } else if (error != null) item {

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {

                    Text("Books could not be loaded", fontWeight = FontWeight.SemiBold)

                    ReadConnectionNotice(message = error.orEmpty(), onRetry = { reloadKey++ })

                }

            } else if (filteredBooks.isEmpty()) item {

                Text(

                    when {

                        books.isEmpty() -> "No books have been published yet."

                        showFavoritesOnly && query.isBlank() && selectedCategories.isEmpty() -> "You have no favorite books yet."

                        else -> "No books match your selected filters."

                    },

                    color = MaterialTheme.colorScheme.onSurfaceVariant

                )

            } else {

                items(displayedBooks, key = { it.id }) { book ->

                    Card(

                        onClick = { selectedBook = book },

                        modifier = Modifier.fillMaxWidth(),

                        shape = RoundedCornerShape(20.dp),

                        colors = CardDefaults.cardColors(containerColor = Color.White),

                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE8ECF2)),

                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)

                    ) {

                        Column(

                            modifier = Modifier.fillMaxWidth().padding(14.dp),

                            verticalArrangement = Arrangement.spacedBy(13.dp)

                        ) {

                            Row(

                                modifier = Modifier.fillMaxWidth(),

                                horizontalArrangement = Arrangement.spacedBy(13.dp),

                                verticalAlignment = Alignment.Top

                            ) {

                                val coverBitmap = produceState<android.graphics.Bitmap?>(

                                    initialValue = null,

                                    book.id,

                                    book.coverPath

                                ) {

                                    value = if (book.coverPath.isNullOrBlank()) {

                                        null

                                    } else {

                                        runCatching {
                                            repository.getCachedCoverBitmap(context, book)
                                        }.getOrNull()

                                    }

                                }.value

                                if (coverBitmap != null) {

                                    Image(

                                        bitmap = coverBitmap.asImageBitmap(),

                                        contentDescription = "${book.title} cover",

                                        contentScale = ContentScale.Crop,

                                        modifier = Modifier

                                            .size(width = 104.dp, height = 142.dp)

                                            .clip(RoundedCornerShape(13.dp))

                                    )

                                } else {

                                    Box(

                                        modifier = Modifier

                                            .size(width = 104.dp, height = 142.dp)

                                            .clip(RoundedCornerShape(13.dp))

                                            .background(Color(0xFFF0F2F6)),

                                        contentAlignment = Alignment.Center

                                    ) {

                                        Text(

                                            "No cover",

                                            style = MaterialTheme.typography.labelSmall,

                                            color = MaterialTheme.colorScheme.onSurfaceVariant

                                        )

                                    }

                                }

                                Column(

                                    modifier = Modifier.weight(1f),

                                    verticalArrangement = Arrangement.spacedBy(6.dp)

                                ) {

                                    Text(

                                        book.title,

                                        style = MaterialTheme.typography.titleMedium,

                                        fontWeight = FontWeight.Bold,

                                        color = Color(0xFF202938)

                                    )

                                    Text(

                                        "by ${book.author}",

                                        style = MaterialTheme.typography.bodySmall,

                                        color = Color(0xFF687386)

                                    )



                                    val cardRating = ratingSummaries[book.id]

                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {

                                        Text("★", color = Color(0xFFE0A52B), style = MaterialTheme.typography.bodySmall)

                                        Text(
                                            text = when {
                                                cardRating != null && cardRating.ratingCount > 0 -> "${"%.1f".format(java.util.Locale.US, cardRating.averageRating)} · ${cardRating.ratingCount} ratings"
                                                ratingsUnavailable -> "Ratings unavailable"
                                                ratingsLoaded -> "No ratings yet"
                                                else -> "Loading rating…"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFF687386)
                                        )
                                    }
Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {

                                        Text(

                                            book.category,

                                            style = MaterialTheme.typography.labelSmall,

                                            color = Color(0xFF315D9B),

                                            fontWeight = FontWeight.SemiBold

                                        )

                                        Text(

                                            book.language.uppercase(),

                                            style = MaterialTheme.typography.labelSmall,

                                            color = Color(0xFF7A8494)

                                        )

                                    }

                                    if (book.description.isNotBlank()) {

                                        Text(

                                            book.description,

                                            style = MaterialTheme.typography.bodySmall,

                                            color = Color(0xFF687386),

                                            maxLines = 3

                                        )

                                    }

                                }

                            }

                            if (!book.hasFullContent) {

                                Row(

                                    modifier = Modifier.fillMaxWidth(),

                                    horizontalArrangement = Arrangement.spacedBy(8.dp),

                                    verticalAlignment = Alignment.CenterVertically

                                ) {

                                    Button(

                                        onClick = {

                                            sampleError = null

                                            openingBookId = book.id

                                            scope.launch {

                                                try {

                                                    val signedUrl = repository.getSampleEpubUrl(book.id)

                                                    context.startActivity(

                                                        Intent(context, EpubReaderActivity::class.java)

                                                            .setData(Uri.parse(signedUrl))

                                                            .putExtra(EpubReaderActivity.EXTRA_BOOK_ID, book.id)

                                                            .putExtra(EpubReaderActivity.EXTRA_EDITION, "sample")

                                                    )

                                                } catch (t: Throwable) {

                                                    sampleError = readConnectionMessage(t, repository.hasOnlineAccount())

                                                } finally {

                                                    openingBookId = null

                                                }

                                            }

                                        },

                                        enabled = openingBookId == null,

                                        modifier = Modifier.weight(1f)

                                    ) {

                                        if (openingBookId == book.id) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)

                                        else Text("Read")

                                    }

                                    ReadFavoriteButton(

                                        isFavorite = book.id in favoriteIds,

                                        onClick = {

                                            val nextFavorite = book.id !in favoriteIds

                                            favoriteIds = if (nextFavorite) favoriteIds + book.id else favoriteIds - book.id

                                            scope.launch {

                                                runCatching { repository.setFavorite(context, book.id, nextFavorite) }

                                                    .onFailure { sampleError = readConnectionMessage(it, repository.hasOnlineAccount()) }

                                            }

                                        }

                                    )


                                    IconButton(
                                        onClick = {
                                            sharingBook = book
                                            showSharePicker = true
                                        },
                                        modifier = Modifier.size(42.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Share,
                                            contentDescription = "Share book",
                                            tint = Color(0xFF315D9B)
                                        )
                                    }

                                }

                            } else {

                                Row(

                                    horizontalArrangement = Arrangement.spacedBy(10.dp),

                                    modifier = Modifier.fillMaxWidth()

                                ) {

                                    OutlinedButton(

                                        onClick = {

                                            sampleError = null

                                            openingBookId = book.id

                                            scope.launch {

                                                try {

                                                    val signedUrl = repository.getSampleEpubUrl(book.id)

                                                    context.startActivity(

                                                        Intent(context, EpubReaderActivity::class.java)

                                                            .setData(Uri.parse(signedUrl))

                                                            .putExtra(EpubReaderActivity.EXTRA_BOOK_ID, book.id)

                                                            .putExtra(EpubReaderActivity.EXTRA_EDITION, "sample")

                                                    )

                                                } catch (t: Throwable) {

                                                    sampleError = readConnectionMessage(t, repository.hasOnlineAccount())

                                                } finally {

                                                    openingBookId = null

                                                }

                                            }

                                        },

                                        enabled = openingBookId == null,

                                        modifier = Modifier.weight(1f)

                                    ) {

                                        if (openingBookId == book.id) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)

                                        else Text("Sample")

                                    }

                                    Button(

                                        onClick = {

                                            if (!isPremium) {

                                                showPremiumDialog = true

                                            } else {

                                                sampleError = null

                                                openingBookId = book.id

                                                scope.launch {

                                                    try {

                                                        val signedUrl = repository.getFullEpubUrl(book.id)

                                                        context.startActivity(

                                                            Intent(context, EpubReaderActivity::class.java)

                                                                .setData(Uri.parse(signedUrl))

                                                                .putExtra(EpubReaderActivity.EXTRA_BOOK_ID, book.id)

                                                                .putExtra(EpubReaderActivity.EXTRA_EDITION, "full")

                                                        )

                                                    } catch (t: Throwable) {

                                                        sampleError = readConnectionMessage(t, repository.hasOnlineAccount())

                                                    } finally {

                                                        openingBookId = null

                                                    }

                                                }

                                            }

                                        },

                                        enabled = openingBookId == null,

                                        modifier = Modifier.weight(1f)

                                    ) { Text("Read") }

                                    ReadFavoriteButton(

                                        isFavorite = book.id in favoriteIds,

                                        onClick = {

                                            val nextFavorite = book.id !in favoriteIds

                                            favoriteIds = if (nextFavorite) favoriteIds + book.id else favoriteIds - book.id

                                            scope.launch {

                                                runCatching { repository.setFavorite(context, book.id, nextFavorite) }

                                                    .onFailure { sampleError = readConnectionMessage(it, repository.hasOnlineAccount()) }

                                            }

                                        }

                                    )


                                    IconButton(
                                        onClick = {
                                            sharingBook = book
                                            showSharePicker = true
                                        },
                                        modifier = Modifier.size(42.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Share,
                                            contentDescription = "Share book",
                                            tint = Color(0xFF315D9B)
                                        )
                                    }

                                }

                            }

                        }

                    }

                }

            }

            item {
                Text(
                    text = if (displayedBooks.size < filteredBooks.size) {
                        "Showing ${displayedBooks.size} of ${filteredBooks.size} books"
                    } else {
                        "Showing all ${filteredBooks.size} books"
                    },
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(4.dp))
            }

            } else {
                if (newsLoading) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 30.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            Text("  Loading ${selectedReadTab.lowercase()} news…", color = Color(0xFF687386))
                        }
                    }
                } else if (newsError != null) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("News could not be loaded", fontWeight = FontWeight.SemiBold)
                            Text(newsError.orEmpty(), color = MaterialTheme.colorScheme.error)
                            OutlinedButton(onClick = { newsRefresh++ }) {
                                Text("Retry")
                            }
                        }
                    }
                } else if (newsArticles.isEmpty()) {
                    item { Text("No headlines are currently available.", color = Color(0xFF687386)) }
                } else {
                    items(newsArticles, key = { it.link }) { article ->
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(article.link)))
                                }
                            },
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE8ECF2)),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(15.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(article.title, style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold, color = Color(0xFF202938))
                                Text(
                                    listOf(article.source, article.published).filter { it.isNotBlank() }.joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall, color = Color(0xFF687386)
                                )
                                if (article.description.isNotBlank()) {
                                    Text(article.description.replace(Regex("<[^>]*>"), "").take(320),
                                        style = MaterialTheme.typography.bodySmall, color = Color(0xFF465266), maxLines = 4)
                                }
                                Text("Open article  ↗", style = MaterialTheme.typography.labelMedium,
                                    color = Color(0xFF315D9B), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    item {
                        Text("Headlines provided by Google News RSS. Tap a story to open the publisher’s page.",
                            style = MaterialTheme.typography.labelSmall, color = Color(0xFF7A8494))
                    }
                }
            }


        }

    }

    if (showCountryPicker) {
        Dialog(onDismissRequest = { showCountryPicker = false }) {
            Surface(shape = RoundedCornerShape(22.dp), color = Color.White) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Choose news country", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Long press to change country",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        androidx.compose.material3.Switch(
                            checked = countryLongPressMode,
                            onCheckedChange = {
                                countryLongPressMode = it
                                countryPrefs.edit()
                                    .putBoolean("country_long_press_mode", it)
                                    .apply()
                            }
                        )
                    }

                    supportedCountries.forEach { (code, name) ->
                        Text(
                            text = if (code == selectedCountryCode) "✓  $name" else name,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedCountryCode = code
                                    countryPrefs.edit().putString("selected_country", code).apply()
                                    selectedReadTab = name
                                    showCountryPicker = false
                                    newsRefresh++
                                }.padding(horizontal = 12.dp, vertical = 10.dp),
                            color = if (code == selectedCountryCode) Color(0xFF315D9B) else Color(0xFF202938)
                        )
                    }
                }
            }
        }
    }

    if (showCategoryDialog) {

        Dialog(

            onDismissRequest = { showCategoryDialog = false },

            properties = DialogProperties(usePlatformDefaultWidth = false)

        ) {

            Surface(

                modifier = Modifier

                    .fillMaxWidth()

                    .padding(horizontal = 24.dp),

                shape = RoundedCornerShape(26.dp),

                color = Color.White,

                shadowElevation = 20.dp

            ) {

                Column(

                    modifier = Modifier

                        .fillMaxWidth()

                        .padding(horizontal = 22.dp, vertical = 22.dp),

                    verticalArrangement = Arrangement.spacedBy(14.dp)

                ) {

                    Row(

                        modifier = Modifier.fillMaxWidth(),

                        verticalAlignment = Alignment.CenterVertically

                    ) {

                        Column(modifier = Modifier.weight(1f)) {

                            Text(

                                "FILTER BOOKS",

                                color = Color(0xFFB98524),

                                style = MaterialTheme.typography.labelMedium,

                                fontWeight = FontWeight.Bold

                            )

                            Text(

                                "Choose categories",

                                color = Color(0xFF202938),

                                style = MaterialTheme.typography.titleLarge,

                                fontWeight = FontWeight.Bold

                            )

                        }

                        IconButton(onClick = { showCategoryDialog = false }) {

                            Icon(

                                Icons.Filled.Close,

                                contentDescription = "Close category filters",

                                tint = Color(0xFF687386)

                            )

                        }

                    }

                    Text(

                        if (draftCategories.isEmpty()) {

                            "All categories"

                        } else {

                            "${draftCategories.size} selected"

                        },

                        color = Color(0xFF687386),

                        style = MaterialTheme.typography.bodySmall

                    )

                    if (availableCategories.isEmpty()) {

                        Text(

                            "No categories available.",

                            color = Color(0xFF687386),

                            modifier = Modifier.padding(vertical = 18.dp)

                        )

                    } else {

                        Column(

                            modifier = Modifier

                                .fillMaxWidth()

                                .heightIn(max = 360.dp)

                                .verticalScroll(rememberScrollState()),

                            verticalArrangement = Arrangement.spacedBy(4.dp)

                        ) {

                            availableCategories.forEach { category ->

                                val checked = category in draftCategories

                                Row(

                                    modifier = Modifier

                                        .fillMaxWidth()

                                        .clip(RoundedCornerShape(12.dp))

                                        .clickable {

                                            draftCategories =

                                                if (checked) draftCategories - category

                                                else draftCategories + category

                                        }

                                        .padding(horizontal = 8.dp, vertical = 5.dp),

                                    verticalAlignment = Alignment.CenterVertically

                                ) {

                                    Text(

                                        category,

                                        modifier = Modifier.weight(1f),

                                        color = Color(0xFF303B4D),

                                        style = MaterialTheme.typography.bodyLarge

                                    )

                                    Checkbox(

                                        checked = checked,

                                        onCheckedChange = { isChecked ->

                                            draftCategories =

                                                if (isChecked) draftCategories + category

                                                else draftCategories - category

                                        }

                                    )

                                }

                            }

                        }

                    }

                    Spacer(

                        Modifier

                            .fillMaxWidth()

                            .height(1.dp)

                            .background(Color(0xFFE8ECF2))

                    )

                    Row(

                        modifier = Modifier.fillMaxWidth(),

                        horizontalArrangement = Arrangement.spacedBy(10.dp),

                        verticalAlignment = Alignment.CenterVertically

                    ) {

                        TextButton(

                            onClick = { draftCategories = emptySet() },

                            modifier = Modifier.weight(1f)

                        ) {

                            Text("Clear", color = Color(0xFF687386))

                        }

                        Button(

                            onClick = {

                                selectedCategories = draftCategories.toSet()

                                showCategoryDialog = false

                            },

                            modifier = Modifier

                                .weight(1.3f)

                                .height(48.dp),

                            shape = RoundedCornerShape(14.dp)

                        ) {

                            Text("Apply")

                        }

                    }

                }

            }

        }

    }

    if (showPremiumDialog) {

        Dialog(

            onDismissRequest = { showPremiumDialog = false },

            properties = DialogProperties(usePlatformDefaultWidth = false)

        ) {

            Box(

                modifier = Modifier

                    .fillMaxWidth()

                    .padding(horizontal = 28.dp),

                contentAlignment = Alignment.Center

            ) {

                Surface(

                    modifier = Modifier.fillMaxWidth(),

                    shape = RoundedCornerShape(28.dp),

                    color = Color.White,

                    shadowElevation = 20.dp

                ) {

                    Column(

                        modifier = Modifier

                            .fillMaxWidth()

                            .padding(horizontal = 24.dp, vertical = 26.dp),

                        horizontalAlignment = Alignment.CenterHorizontally,

                        verticalArrangement = Arrangement.spacedBy(14.dp)

                    ) {

                        Box(

                            modifier = Modifier

                                .size(58.dp)

                                .clip(RoundedCornerShape(18.dp))

                                .background(Color(0xFFFFF5DF)),

                            contentAlignment = Alignment.Center

                        ) {

                            Text(

                                text = "♛",

                                color = Color(0xFFB98524),

                                style = MaterialTheme.typography.headlineMedium,

                                fontWeight = FontWeight.Bold

                            )

                        }

                        Text(

                            text = "PREMIUM ACCESS",

                            color = Color(0xFFB98524),

                            style = MaterialTheme.typography.labelMedium,

                            fontWeight = FontWeight.Bold

                        )

                        Text(

                            text = "Unlock the full book",

                            color = Color(0xFF202938),

                            style = MaterialTheme.typography.titleLarge,

                            fontWeight = FontWeight.Bold

                        )

                        Text(

                            text = "Upgrade to Premium to read the complete book.",

                            color = Color(0xFF687386),

                            style = MaterialTheme.typography.bodyMedium

                        )

                        Button(

                            onClick = {

                                showPremiumDialog = false

                                onUpgradeClick()

                            },

                            modifier = Modifier

                                .fillMaxWidth()

                                .height(50.dp),

                            shape = RoundedCornerShape(15.dp),

                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(

                                containerColor = Color(0xFFB98524),

                                contentColor = Color.White

                            )

                        ) {

                            Text(

                                text = "Upgrade to Premium",

                                fontWeight = FontWeight.SemiBold

                            )

                        }

                        TextButton(

                            onClick = { showPremiumDialog = false }

                        ) {

                            Text(

                                text = "Not now",

                                color = Color(0xFF687386)

                            )

                        }

                    }

                }

            }


        }

    }

    selectedBook?.let { book ->

        Dialog(

            onDismissRequest = { selectedBook = null },

            properties = DialogProperties(usePlatformDefaultWidth = false)

        ) {

            BoxWithConstraints(

                modifier = Modifier

                    .fillMaxWidth()

                    .padding(horizontal = 20.dp),

                contentAlignment = Alignment.Center

            ) {

                val dialogMaxHeight = maxHeight * 0.88f

                Surface(

                    modifier = Modifier

                        .fillMaxWidth()

                        .heightIn(max = dialogMaxHeight),

                    shape = RoundedCornerShape(26.dp),

                    color = Color.White,

                    shadowElevation = 16.dp

                ) {

                    Column(

                        modifier = Modifier

                            .fillMaxWidth()

                            .padding(20.dp),

                        verticalArrangement = Arrangement.spacedBy(12.dp)

                    ) {

                        Row(

                            modifier = Modifier.fillMaxWidth(),

                            verticalAlignment = Alignment.CenterVertically

                        ) {

                            Text(

                                "DESCRIPTION",

                                modifier = Modifier.weight(1f),

                                style = MaterialTheme.typography.titleMedium,

                                color = Color(0xFF315D9B),

                                fontWeight = FontWeight.Bold

                            )

                            IconButton(

                                onClick = { selectedBook = null }

                            ) {

                                Icon(

                                    imageVector = Icons.Filled.Close,

                                    contentDescription = "Close description",

                                    tint = Color(0xFF465266)

                                )

                            }

                        }

                        Spacer(

                            Modifier

                                .fillMaxWidth()

                                .height(1.dp)

                                .background(Color(0xFFE8ECF2))

                        )

                        Row(

                            modifier = Modifier.fillMaxWidth(),

                            verticalAlignment = Alignment.CenterVertically,

                            horizontalArrangement = Arrangement.SpaceBetween

                        ) {

                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {

                                Text("RATE THIS BOOK", style = MaterialTheme.typography.labelSmall,

                                    color = Color(0xFF687386), fontWeight = FontWeight.Bold)

                                Text(

                                    ratingSummary?.let {

                                        "${"%.1f".format(java.util.Locale.US, it.averageRating)} ★ · ${it.ratingCount} ratings"

                                    } ?: if (ratingError != null) "Ratings unavailable" else "Loading ratings…",

                                    style = MaterialTheme.typography.bodySmall,

                                    color = Color(0xFF687386)

                                )

                            }

                            TextButton(onClick = { sharingBook = book; showSharePicker = true }) {

                                Text("Share")

                            }

                        }

                        Row(

                            modifier = Modifier.fillMaxWidth(),

                            verticalAlignment = Alignment.CenterVertically,

                            horizontalArrangement = Arrangement.spacedBy(5.dp)

                        ) {

                            Text("Your rating", style = MaterialTheme.typography.bodySmall,

                                color = Color(0xFF465266))

                            (1..5).forEach { star ->

                                Text(

                                    text = if (star <= (ratingSummary?.myRating ?: 0)) "★" else "☆",

                                    modifier = Modifier

                                        .clickable(enabled = !ratingBusy) {

                                            ratingBusy = true

                                            ratingError = null

                                            scope.launch {

                                                runCatching {

                                                    repository.setBookRating(book.id, star)

                                                    repository.getBookRatingSummary(book.id)

                                                }.onSuccess {

                                                    ratingSummary = it

                                                    if (it != null) ratingSummaries = ratingSummaries + (it.bookId to it)

                                                }.onFailure {

                                                    ratingError = readConnectionMessage(it, repository.hasOnlineAccount())

                                                }

                                                ratingBusy = false

                                            }

                                        }

                                        .padding(horizontal = 2.dp, vertical = 4.dp),

                                    color = Color(0xFFE0A52B),

                                    style = MaterialTheme.typography.titleLarge

                                )

                            }

                            if (ratingBusy) CircularProgressIndicator(

                                modifier = Modifier.size(16.dp), strokeWidth = 2.dp

                            )

                        }

                        ratingError?.let {

                            Text(it, color = MaterialTheme.colorScheme.error,

                                style = MaterialTheme.typography.labelSmall)

                        }

                        Column(

                            modifier = Modifier

                                .fillMaxWidth()

                                .heightIn(

                                    max = (dialogMaxHeight - 90.dp).coerceAtLeast(100.dp)

                                )

                                .verticalScroll(rememberScrollState())

                        ) {

                            Text(

                                text = book.description.ifBlank {

                                    "No description available."

                                },

                                style = MaterialTheme.typography.bodyLarge,

                                color = Color(0xFF465266),

                                lineHeight = MaterialTheme.typography.bodyLarge.lineHeight

                            )

                        }

                    }

                }

            }

        }

    }

    if (showSharePicker) {

        val book = sharingBook

        if (book != null) {

            ChatShareContactPicker(

                item = ChatSharedItem(

                    itemType = "book",

                    itemId = book.id,

                    title = book.title,

                    price = book.author,

                    location = book.category,

                    imageUrl = ""

                ),

                onDismiss = { showSharePicker = false; sharingBook = null },

                onSent = { count ->

                    showSharePicker = false

                    sharingBook = null

                    android.widget.Toast.makeText(

                        context,

                        "Book shared with $count contact${if (count == 1) "" else "s"}.",

                        android.widget.Toast.LENGTH_SHORT

                    ).show()

                }

            )

        }

    }

}

@Composable

private fun ReadFavoriteButton(

    isFavorite: Boolean,

    onClick: () -> Unit

) {

    IconButton(

        onClick = onClick,

        modifier = Modifier.size(42.dp)

    ) {

        Icon(

            imageVector = if (isFavorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,

            contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites",

            tint = if (isFavorite) Color(0xFFD84A62) else Color(0xFF8993A3)

        )

    }

}
