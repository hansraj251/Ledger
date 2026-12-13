package com.ledger.app.read

import androidx.activity.compose.BackHandler

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.BitmapFactory
import java.net.URL

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadAdminScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { ReadAdminRepository() }

    var books by remember { mutableStateOf<List<ReadAdminBook>>(emptyList()) }
    var assets by remember { mutableStateOf<List<ReadStorageAsset>>(emptyList()) }
    var covers by remember { mutableStateOf<List<ReadStorageAsset>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var statusFilter by rememberSaveable { mutableStateOf("all") }
    var selectedBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var isCreating by rememberSaveable { mutableStateOf(false) }

    var title by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("General") }
    var language by rememberSaveable { mutableStateOf("en") }
    var fullPath by rememberSaveable { mutableStateOf("") }
    var samplePath by rememberSaveable { mutableStateOf("") }
    var coverPath by rememberSaveable { mutableStateOf("") }
    var showFullMenu by remember { mutableStateOf(false) }
    var showSampleMenu by remember { mutableStateOf(false) }
    var showCoverPicker by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ReadAdminBook?>(null) }
    var deleteNewDraft by remember { mutableStateOf(false) }

    fun clearEditor() {
        selectedBookId = null
        isCreating = false
        title = ""; author = ""; description = ""; category = "General"; language = "en"
        fullPath = ""; samplePath = ""; coverPath = ""
        message = null
    }

    fun openBook(book: ReadAdminBook) {
        selectedBookId = book.id
        isCreating = false
        title = book.title
        author = book.author
        description = book.description
        category = book.category
        language = book.language
        fullPath = book.fullEpubPath.orEmpty()
        samplePath = book.sampleEpubPath
        coverPath = book.coverPath.orEmpty()
        error = null
        message = null
    }

    fun startNewBook() {
        selectedBookId = null
        isCreating = true
        title = ""; author = ""; description = ""; category = "General"; language = "en"
        fullPath = ""; samplePath = ""; coverPath = ""
        error = null
        message = null
    }

    suspend fun refresh() {
        loading = true
        error = null
        try {
            books = repository.listBooks()
            val storage = repository.listAssets()
            assets = storage.first
            covers = storage.second
        } catch (t: Throwable) {
            error = readConnectionMessage(t, repository.hasOnlineAccount())
        } finally {
            loading = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    if (deleteTarget != null || deleteNewDraft) {
        val target = deleteTarget
        AlertDialog(
            onDismissRequest = { deleteTarget = null; deleteNewDraft = false },
            title = { Text("Delete book?") },
            text = { Text("${target?.title ?: "This book"} will be removed from the catalogue. EPUB and cover files in Supabase Storage will remain.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    deleteNewDraft = false
                    if (target != null) scope.launch {
                        busy = true
                        try {
                            repository.deleteBook(target.id)
                            clearEditor()
                            refresh()
                        } catch (t: Throwable) { error = readConnectionMessage(t, repository.hasOnlineAccount()) }
                        finally { busy = false }
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null; deleteNewDraft = false }) { Text("Cancel") }
            }
        )
    }

    val selectedBook = books.firstOrNull { it.id == selectedBookId }
    val inEditor = isCreating || selectedBook != null

    // Handle Android system back / edge-swipe navigation at the correct level.
    BackHandler(enabled = true) {
        if (inEditor) {
            clearEditor()
        } else {
            onBack()
        }
    }
    val visibleBooks = books.filter {
        statusFilter == "all" || it.status.equals(statusFilter, ignoreCase = true)
    }

    if (showCoverPicker) {
        AlertDialog(
            onDismissRequest = { showCoverPicker = false },
            title = { Text("Choose cover") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (covers.isEmpty()) {
                        Text(
                            "No cover images found in read-books/covers. Upload JPG, PNG or WebP files to that folder in Supabase, then tap Refresh.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        covers.forEach { cover ->
                            TextButton(
                                onClick = {
                                    coverPath = cover.path
                                    showCoverPicker = false
                                    error = null
                                    message = "Cover selected: ${cover.name}"
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(cover.name, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            covers = repository.listAssets().second
                            error = null
                        } catch (t: Throwable) {
                            error = readConnectionMessage(t, repository.hasOnlineAccount())
                        }
                    }
                }) { Text("Refresh") }
            },
            dismissButton = {
                TextButton(onClick = { showCoverPicker = false }) { Text("Close") }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (inEditor) "Book details" else "Book management") },
                navigationIcon = {
                    IconButton(onClick = {
                        if (inEditor) clearEditor() else onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (!inEditor) {
                        IconButton(
                            onClick = { startNewBook() },
                            enabled = !busy
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = "Add book")
                        }
                        IconButton(onClick = { scope.launch { refresh() } }, enabled = !busy && !loading) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Refresh")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            error?.let { ReadConnectionNotice(message = it, onRetry = { scope.launch { refresh() } }) }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            if (!inEditor) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        Triple("all", "All", 1.0f),
                        Triple("draft", "Draft", 1.1f),
                        Triple("published", "Published", 1.45f),
                        Triple("unpublished", "Unpublished", 1.75f)
                    ).forEach { (value, label, widthWeight) ->
                        FilterChip(
                            selected = statusFilter == value,
                            onClick = { statusFilter = value },
                            modifier = Modifier.weight(widthWeight).heightIn(min = 34.dp),
                            label = {
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        label,
                                        maxLines = 1,
                                        softWrap = false,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        )
                    }
                }

                if (loading) {
                    CircularProgressIndicator()
                } else if (visibleBooks.isEmpty()) {
                    Text(
                        if (books.isEmpty()) "No books added yet. Tap Add book to create a draft."
                        else "No ${statusFilter} books.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    visibleBooks.forEach { book ->
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { openBook(book) },
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFE8ECF2)),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val coverBitmap = produceState<android.graphics.Bitmap?>(
                                    initialValue = null, book.id, book.coverPath
                                ) {
                                    value = if (book.coverPath.isNullOrBlank()) null else withContext(Dispatchers.IO) {
                                        runCatching {
                                            val coverUrl = repository.getCoverUrl(book.coverPath)
                                            URL(coverUrl).openConnection().apply {
                                                connectTimeout = 10_000
                                                readTimeout = 15_000
                                            }.getInputStream().use { BitmapFactory.decodeStream(it) }
                                        }.getOrNull()
                                    }
                                }.value
                                if (coverBitmap != null) {
                                    Image(
                                        bitmap = coverBitmap.asImageBitmap(),
                                        contentDescription = "${book.title} cover",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(76.dp, 104.dp).clip(RoundedCornerShape(10.dp))
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.size(76.dp, 104.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0xFFF0F2F6)),
                                        contentAlignment = Alignment.Center
                                    ) { Text("No cover", style = MaterialTheme.typography.labelSmall) }
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text(book.author, style = MaterialTheme.typography.bodyMedium)
                                    Text(book.category, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                StatusLabel(book.status)
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        title, { title = it }, label = { Text("Title") },
                        modifier = Modifier.weight(1f), singleLine = true,
                        shape = RoundedCornerShape(14.dp)
                    )
                    OutlinedTextField(
                        author, { author = it }, label = { Text("Author") },
                        modifier = Modifier.weight(1f), singleLine = true,
                        shape = RoundedCornerShape(14.dp)
                    )
                }
                OutlinedTextField(
                    description, { description = it }, label = { Text("Description") },
                    modifier = Modifier.fillMaxWidth(), minLines = 3,
                    shape = RoundedCornerShape(14.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        category, { category = it }, label = { Text("Category") },
                        modifier = Modifier.weight(1f), singleLine = true,
                        shape = RoundedCornerShape(14.dp)
                    )
                    OutlinedTextField(
                        language, { language = it }, label = { Text("Language") },
                        modifier = Modifier.weight(1f), singleLine = true,
                        shape = RoundedCornerShape(14.dp)
                    )
                }

                Divider()
                Text("Book files", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        OutlinedButton(
                            onClick = { showFullMenu = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(
                                if (fullPath.isBlank()) "Choose Full EPUB (optional)"
                                else "Full: ${fullPath.substringAfterLast('/')}",
                                maxLines = 1
                            )
                        }
                        DropdownMenu(expanded = showFullMenu, onDismissRequest = { showFullMenu = false }) {
                            assets.filter { it.kind == "full" }.forEach { asset ->
                                DropdownMenuItem(text = { Text(asset.name) }, onClick = { fullPath = asset.path; showFullMenu = false })
                            }
                        }
                        if (fullPath.isNotBlank()) {
                            TextButton(onClick = { fullPath = "" }, modifier = Modifier.fillMaxWidth()) {
                                Text("Remove Full EPUB")
                            }
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        OutlinedButton(
                            onClick = { showSampleMenu = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(
                                if (samplePath.isBlank()) "Choose Sample"
                                else "Sample: ${samplePath.substringAfterLast('/')}",
                                maxLines = 1
                            )
                        }
                        DropdownMenu(expanded = showSampleMenu, onDismissRequest = { showSampleMenu = false }) {
                            assets.filter { it.kind == "sample" }.forEach { asset ->
                                DropdownMenuItem(text = { Text(asset.name) }, onClick = { samplePath = asset.path; showSampleMenu = false })
                            }
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            showCoverPicker = true
                            scope.launch {
                                try {
                                    covers = repository.listAssets().second
                                    error = null
                                } catch (t: Throwable) {
                                    error = readConnectionMessage(t, repository.hasOnlineAccount())
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Choose Cover")
                    }
                }

                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            message = null
                            try {
                                repository.saveBook(
                                    selectedBookId, title, author, description, category, language,
                                    fullPath.ifBlank { null }, samplePath, coverPath.ifBlank { null }
                                )
                                message = "Book details saved."
                                clearEditor()
                                refresh()
                            } catch (t: Throwable) {
                                error = readConnectionMessage(t, repository.hasOnlineAccount())
                            } finally { busy = false }
                        }
                    },
                    enabled = !busy && title.isNotBlank() && author.isNotBlank() && samplePath.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    if (busy) CircularProgressIndicator() else Text(if (isCreating) "Save as Draft" else "Save changes")
                }

                if (!isCreating && selectedBook != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when (selectedBook.status.lowercase()) {
                            "draft" -> Button(
                                onClick = { changeStatus(selectedBook.id, true, repository, scope, { busy = it }, { error = it }, { refresh() }) },
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Publish", maxLines = 1) }
                            "published" -> OutlinedButton(
                                onClick = { changeStatus(selectedBook.id, false, repository, scope, { busy = it }, { error = it }, { refresh() }) },
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Unpublish", maxLines = 1) }
                            "unpublished" -> Button(
                                onClick = { changeStatus(selectedBook.id, true, repository, scope, { busy = it }, { error = it }, { refresh() }) },
                                enabled = !busy,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Publish again", maxLines = 1) }
                            else -> Spacer(Modifier.weight(1f))
                        }
                        OutlinedButton(
                            onClick = { deleteTarget = selectedBook },
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = null)
                            Text(" Delete", maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun StatusLabel(status: String) {
    val label = when (status.lowercase()) {
        "published" -> "Published"
        "unpublished" -> "Unpublished"
        else -> "Draft"
    }
    val color = when (status.lowercase()) {
        "published" -> MaterialTheme.colorScheme.primary
        "unpublished" -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.secondary
    }
    Text(label, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
}

private fun changeStatus(
    bookId: String,
    publish: Boolean,
    repository: ReadAdminRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    setBusy: (Boolean) -> Unit,
    setError: (String?) -> Unit,
    refresh: suspend () -> Unit
) {
    scope.launch {
        setBusy(true)
        setError(null)
        try {
            repository.setPublished(bookId, publish)
            refresh()
        } catch (t: Throwable) {
            setError(readConnectionMessage(t, repository.hasOnlineAccount()))
        } finally {
            setBusy(false)
        }
    }
}
