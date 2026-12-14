package com.ledger.app.chat

import android.util.Base64

import androidx.compose.foundation.clickable

import androidx.compose.foundation.layout.*

import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.material3.*

import androidx.compose.runtime.*

import androidx.compose.ui.Alignment

import androidx.compose.ui.Modifier

import androidx.compose.ui.draw.clip

import androidx.compose.ui.layout.ContentScale

import androidx.compose.ui.text.font.FontWeight

import androidx.compose.ui.text.style.TextOverflow

import androidx.compose.ui.unit.dp

import androidx.compose.ui.window.Dialog

import coil.compose.AsyncImage

import com.ledger.app.read.ReadRepository

import kotlinx.coroutines.launch

import kotlinx.serialization.Serializable

import kotlinx.serialization.encodeToString

import kotlinx.serialization.decodeFromString

import kotlinx.serialization.json.Json

@Serializable

data class ChatSharedItem(

    val version: Int = 1,

    val itemType: String,

    val itemId: String,

    val title: String,

    val price: String,

    val location: String,

    val imageUrl: String = ""

)

object ChatSharedItemCodec {

    private const val PREFIX = "LEDGER_SHARED_ITEM_V1:"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(item: ChatSharedItem): String {

        require(item.itemType in setOf("property", "service", "book"))

        require(item.itemId.isNotBlank() && item.title.isNotBlank())

        val raw = json.encodeToString(item)

        return PREFIX + Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    }

    fun decode(body: String): ChatSharedItem? {

        if (!body.startsWith(PREFIX)) return null

        return runCatching {

            val raw = Base64.decode(body.removePrefix(PREFIX), Base64.NO_WRAP)

                .toString(Charsets.UTF_8)

            json.decodeFromString<ChatSharedItem>(raw).takeIf {

                it.version == 1 && it.itemType in setOf("property", "service", "book") &&

                    it.itemId.isNotBlank() && it.title.isNotBlank()

            }

        }.getOrNull()

    }

    fun preview(item: ChatSharedItem): String =

        "Shared ${when (item.itemType) { "property" -> "property"; "book" -> "book"; else -> "service" }}: ${item.title} · ${item.price}"

}

@Composable

fun ChatShareContactPicker(

    item: ChatSharedItem,

    onDismiss: () -> Unit,

    onSent: (Int) -> Unit,

 ) {

    val context = androidx.compose.ui.platform.LocalContext.current

    val repository = remember(context) { ChatRepository(context) }

    val scope = rememberCoroutineScope()

    var contacts by remember { mutableStateOf<List<ChatLinkedContact>>(emptyList()) }

    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }

    var loading by remember { mutableStateOf(true) }

    var sending by remember { mutableStateOf(false) }

    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {

        runCatching { repository.linkedContacts() }

            .onSuccess { contacts = it }

            .onFailure { error = it.message ?: "Unable to load Ledger contacts." }

        loading = false

    }

    Dialog(onDismissRequest = { if (!sending) onDismiss() }) {

        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {

            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {

                Text("Share in Ledger Chat", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

                Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)

                when {

                    loading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }

                    contacts.isEmpty() -> Text(error ?: "No linked Ledger contacts found.", color = MaterialTheme.colorScheme.onSurfaceVariant)

                    else -> Column(Modifier.heightIn(max = 360.dp)) {

                        contacts.forEach { contact ->

                            Row(

                                Modifier.fillMaxWidth().clickable {

                                    selected = if (contact.userId in selected) selected - contact.userId else selected + contact.userId

                                }.padding(vertical = 7.dp),

                                verticalAlignment = Alignment.CenterVertically

                            ) {

                                Checkbox(checked = contact.userId in selected, onCheckedChange = { checked ->

                                    selected = if (checked) selected + contact.userId else selected - contact.userId

                                })

                                Column(Modifier.weight(1f)) {

                                    Text(contact.displayName.ifBlank { contact.email }, fontWeight = FontWeight.SemiBold)

                                    if (contact.email.isNotBlank() && contact.displayName.isNotBlank()) {

                                        Text(contact.email, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                                    }

                                }

                            }

                        }

                    }

                }

                error?.takeIf { !loading && contacts.isNotEmpty() }?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {

                    TextButton(onClick = onDismiss, enabled = !sending) { Text("Cancel") }

                    Button(

                        enabled = selected.isNotEmpty() && !sending && !loading,

                        onClick = {

                            scope.launch {

                                sending = true

                                error = null

                                var sent = 0

                                try {

                                    val body = ChatSharedItemCodec.encode(item)

                                    contacts.filter { it.userId in selected }.forEach { contact ->

                                        val conversation = repository.openDirect(contact.userId)

                                        repository.send(conversation.id, body)

                                        sent++

                                    }

                                    onSent(sent)

                                } catch (e: Exception) {

                                    error = e.message ?: "The item could not be shared with all selected contacts."

                                } finally {

                                    sending = false

                                }

                            }

                        }

                    ) {

                        if (sending) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)

                        else Text("Send${if (selected.isNotEmpty()) " (${selected.size})" else ""}")

                    }

                }

            }

        }

    }

}

@Composable

fun ChatSharedItemCard(item: ChatSharedItem, onClick: () -> Unit) {

    val bookCoverUrl by produceState<String?>(initialValue = null, item.itemId, item.itemType) {

        value = if (item.itemType == "book") {

            runCatching { ReadRepository().getCoverUrl(item.itemId) }.getOrNull()

        } else null

    }

    val cardImageUrl = item.imageUrl.takeIf { it.isNotBlank() } ?: bookCoverUrl.orEmpty()

    Surface(

        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),

        shape = RoundedCornerShape(12.dp),

        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),

        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

    ) {

        Column {

            if (cardImageUrl.isNotBlank()) {

                AsyncImage(

                    model = cardImageUrl,

                    contentDescription = item.title,

                    modifier = Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)),

                    contentScale = ContentScale.Crop

                )

            }

            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {

                Text(when (item.itemType) { "property" -> "PROPERTY"; "book" -> "BOOK"; else -> "SERVICE" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)

                Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)

                Text(item.price, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)

                if (item.location.isNotBlank()) Text(item.location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)

                Text("Tap to view details", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)

            }

        }

    }

}
