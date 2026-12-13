package com.ledger.app.read

import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.net.Uri
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadScreen(
    isPremium: Boolean,
    onBack: () -> Unit,
    bottomBar: @Composable () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { ReadRepository() }
    val adminRepository = remember { ReadAdminRepository() }

    var query by rememberSaveable { mutableStateOf("") }
    var books by remember { mutableStateOf<List<ReadBook>>(emptyList()) }
    var loading by rememberSaveable { mutableStateOf(true) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var reloadKey by rememberSaveable { mutableStateOf(0) }
    var openingBookId by remember { mutableStateOf<String?>(null) }
    var sampleError by remember { mutableStateOf<String?>(null) }
    var isAdmin by remember { mutableStateOf(false) }
    var showAdmin by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        isAdmin = adminRepository.isAdmin()
    }

    LaunchedEffect(reloadKey) {
        loading = true
        error = null
        try {
            books = repository.getPublishedBooks()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            error = t.message ?: "Unable to load the reading library."
        } finally {
            loading = false
        }
    }

    if (showAdmin && isAdmin) {
        ReadAdminScreen(onBack = { showAdmin = false })
        return
    }

    val filteredBooks = books.filter { book ->
        query.isBlank() || listOf(book.title, book.author, book.category, book.description)
            .any { it.contains(query.trim(), ignoreCase = true) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        placeholder = { Text("Search books") }
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (isAdmin) {
                        IconButton(onClick = { showAdmin = true }) {
                            Icon(Icons.Outlined.AdminPanelSettings, contentDescription = "Book administration")
                        }
                    }
                }
            )
        },
        bottomBar = bottomBar
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (sampleError != null) item {
                Text(sampleError.orEmpty(), color = MaterialTheme.colorScheme.error)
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
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    androidx.compose.material3.TextButton(onClick = { reloadKey++ }) { Text("Try again") }
                }
            } else if (filteredBooks.isEmpty()) item {
                Text(
                    if (books.isEmpty()) "No books have been published yet." else "No books match your search.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                items(filteredBooks, key = { it.id }) { book ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            if (!book.coverPath.isNullOrBlank()) {
                                val coverBitmap = produceState<android.graphics.Bitmap?>(initialValue = null, book.id, book.coverPath) {
                                    value = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val coverUrl = repository.getCoverUrl(book.id)
                                            val connection = URL(coverUrl).openConnection().apply {
                                                connectTimeout = 10_000
                                                readTimeout = 15_000
                                            }
                                            connection.getInputStream().use { BitmapFactory.decodeStream(it) }
                                        }.getOrNull()
                                    }
                                }.value
                                if (coverBitmap != null) {
                                    Image(
                                        bitmap = coverBitmap.asImageBitmap(),
                                        contentDescription = "${book.title} cover",
                                        modifier = Modifier.fillMaxWidth().height(190.dp)
                                    )
                                }
                            }
                            Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("by ${book.author}", style = MaterialTheme.typography.bodyMedium)
                            if (book.description.isNotBlank()) {
                                Text(book.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(book.category, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(book.language.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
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
                                                sampleError = t.message ?: "Unable to open this sample."
                                            } finally { openingBookId = null }
                                        }
                                    },
                                    enabled = openingBookId == null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (openingBookId == book.id) CircularProgressIndicator() else Text("Sample")
                                }
                                OutlinedButton(
                                    onClick = {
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
                                                sampleError = t.message ?: "Unable to open the full book."
                                            } finally { openingBookId = null }
                                        }
                                    },
                                    enabled = openingBookId == null,
                                    modifier = Modifier.weight(1f)
                                ) { Text("Read Full · Premium") }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(4.dp)) }
        }
    }
}
