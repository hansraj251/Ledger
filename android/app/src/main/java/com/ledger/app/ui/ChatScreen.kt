package com.ledger.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import com.ledger.app.chat.ChatConversation
import com.ledger.app.chat.ChatGroupDetails
import com.ledger.app.chat.ChatMessage
import com.ledger.app.chat.ChatPerson
import com.ledger.app.chat.ChatRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val ChatCardShape = RoundedCornerShape(20.dp)
private val ChatBubbleShape = RoundedCornerShape(20.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = remember { ChatRepository() }
    val scope = rememberCoroutineScope()
    var conversations by remember { mutableStateOf<List<ChatConversation>>(emptyList()) }
    var selected by remember { mutableStateOf<ChatConversation?>(null) }
    var messages by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var peerHasReadLatest by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf("All") }
    var searchEmail by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ChatPerson>>(emptyList()) }
    var searchOpen by remember { mutableStateOf(false) }
    var groupOpen by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var groupSearchEmail by remember { mutableStateOf("") }
    var groupSearchResults by remember { mutableStateOf<List<ChatPerson>>(emptyList()) }
    var createGroupMembers by remember { mutableStateOf<List<ChatPerson>>(emptyList()) }
    var messageText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var blockedOpen by remember { mutableStateOf(false) }
    var blockedUsers by remember { mutableStateOf<List<ChatPerson>>(emptyList()) }
    var confirmBlock by remember { mutableStateOf(false) }
    var groupManageOpen by remember { mutableStateOf(false) }
    var groupDetails by remember { mutableStateOf<ChatGroupDetails?>(null) }
    var manageSearchEmail by remember { mutableStateOf("") }
    var manageSearchResults by remember { mutableStateOf<List<ChatPerson>>(emptyList()) }
    var confirmLeaveGroup by remember { mutableStateOf(false) }
    var transferTarget by remember { mutableStateOf<ChatPerson?>(null) }
    var categoryMenu by remember { mutableStateOf(false) }
    val tabs = listOf("All", "Personal", "Groups", "Work", "Requests")

    fun refresh() {
        scope.launch {
            try {
                conversations = repository.inbox()
                error = null
            } catch (e: Exception) {
                error = e.message ?: "Unable to load chats."
            }
        }
    }

    fun loadMessages(item: ChatConversation) {
        scope.launch {
            selected = item
            busy = true
            error = null
            messages = emptyList()
            peerHasReadLatest = false
            messageText = ""
            try {
                messages = repository.messages(item.id)
                if (item.type == "direct" && item.requestStatus == "accepted") {
                    peerHasReadLatest = repository.peerHasReadLatest(item.id)
                }
            } catch (e: Exception) {
                error = e.message ?: "Unable to load messages."
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    LaunchedEffect(selected?.id) {
        if (selected == null) {
            try {
                repository.observeInboxMessageInserts().collect { conversations = repository.inbox() }
            } catch (_: kotlinx.coroutines.CancellationException) {
                throw kotlinx.coroutines.CancellationException()
            } catch (e: Exception) {
                error = e.message ?: "Realtime inbox connection unavailable. Use refresh to reload."
            }
        }
    }

    if (selected != null) {
        val chat = selected!!
        LaunchedEffect(chat.id, chat.type, chat.requestStatus) {
            if (chat.type == "direct" && chat.requestStatus == "accepted") {
                launch {
                    while (isActive) {
                        try { peerHasReadLatest = repository.peerHasReadLatest(chat.id) } catch (_: Exception) { }
                        delay(5_000)
                    }
                }
            }
            try {
                repository.observeConversationMessages(chat.id).collect {
                    messages = repository.messages(chat.id)
                    if (chat.type == "direct" && chat.requestStatus == "accepted") {
                        peerHasReadLatest = repository.peerHasReadLatest(chat.id)
                    }
                    conversations = repository.inbox()
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                throw kotlinx.coroutines.CancellationException()
            } catch (e: Exception) {
                error = e.message ?: "Realtime connection unavailable. Use refresh to reload."
            }
        }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                            ChatAvatar(chat.title, isGroup = chat.type == "group", size = 42)
                            Column {
                                Text(chat.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                Text(if (chat.type == "group") "Group conversation" else "Direct conversation", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { selected = null; refresh() }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        if (chat.type == "group" && chat.requestStatus == "accepted") {
                            TextButton(onClick = {
                                scope.launch {
                                    try { groupDetails = repository.groupDetails(chat.id); groupManageOpen = true }
                                    catch (e: Exception) { error = e.message ?: "Unable to load group details." }
                                }
                            }) { Text("Members") }
                        }
                        if (chat.type == "direct") {
                            if (chat.requestStatus == "accepted") {
                                Box {
                                    TextButton(onClick = { categoryMenu = true }) { Text(chat.category.replaceFirstChar { it.uppercase() }) }
                                    DropdownMenu(expanded = categoryMenu, onDismissRequest = { categoryMenu = false }) {
                                        listOf("personal", "work").forEach { category ->
                                            DropdownMenuItem(text = { Text(category.replaceFirstChar { it.uppercase() }) }, onClick = {
                                                categoryMenu = false
                                                scope.launch { try { repository.setCategory(chat.id, category); refresh() } catch (e: Exception) { error = e.message } }
                                            })
                                        }
                                    }
                                }
                            }
                            TextButton(onClick = { confirmBlock = true }) { Text("Block", color = MaterialTheme.colorScheme.error) }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                )
            },
            bottomBar = {
                if (chat.requestStatus == "accepted") {
                    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
                        Row(
                            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            OutlinedTextField(
                                value = messageText,
                                onValueChange = { messageText = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("Write a message…") },
                                maxLines = 4,
                                shape = RoundedCornerShape(24.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                    focusedContainerColor = MaterialTheme.colorScheme.surface
                                )
                            )
                            FilledIconButton(
                                onClick = {
                                    val body = messageText.trim()
                                    scope.launch {
                                        busy = true
                                        try {
                                            repository.send(chat.id, body)
                                            messageText = ""
                                            messages = repository.messages(chat.id)
                                            if (chat.type == "direct") peerHasReadLatest = repository.peerHasReadLatest(chat.id)
                                            conversations = repository.inbox()
                                        } catch (e: Exception) { error = e.message ?: "Message could not be sent." }
                                        finally { busy = false }
                                    }
                                },
                                enabled = messageText.isNotBlank() && !busy,
                                modifier = Modifier.size(52.dp),
                                shape = CircleShape
                            ) { Text("↑", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (chat.requestStatus == "pending") {
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        shape = ChatCardShape,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (chat.type == "group") "Group invitation" else "Message request", style = MaterialTheme.typography.titleMedium)
                            Text("Accept this request to continue the conversation.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = {
                                    scope.launch { try { repository.declineRequest(chat.id); selected = null; refresh() } catch (e: Exception) { error = e.message } }
                                }) { Text("Decline") }
                                Button(onClick = {
                                    scope.launch {
                                        try {
                                            repository.acceptRequest(chat.id)
                                            refresh()
                                            val updated = repository.inbox().firstOrNull { it.id == chat.id }
                                            if (updated != null) loadMessages(updated)
                                        } catch (e: Exception) { error = e.message }
                                    }
                                }) { Text("Accept request") }
                            }
                        }
                    }
                }
                error?.let { ChatInlineMessage(it, isError = true) }
                if (messages.isEmpty() && !busy && chat.requestStatus == "accepted") {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChatAvatar(chat.title, isGroup = chat.type == "group", size = 68)
                            Text("Start the conversation", style = MaterialTheme.typography.titleMedium)
                            Text("Send a message to get things moving.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        reverseLayout = false
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            val mine = msg.senderId == repository.currentUserId()
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                                Surface(
                                    color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                    shape = if (mine) RoundedCornerShape(20.dp, 20.dp, 5.dp, 20.dp) else RoundedCornerShape(20.dp, 20.dp, 20.dp, 5.dp),
                                    shadowElevation = if (mine) 0.dp else 1.dp,
                                    border = if (mine) null else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                                ) {
                                    Column(Modifier.widthIn(max = 300.dp).padding(horizontal = 14.dp, vertical = 10.dp)) {
                                        Text(msg.body, color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyLarge)
                                        Spacer(Modifier.height(4.dp))
                                        Text(chatClock(msg.createdAt), style = MaterialTheme.typography.labelSmall, color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.End))
                                    }
                                }
                                if (mine && msg == messages.lastOrNull() && peerHasReadLatest) {
                                    Text("Read", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 3.dp, end = 5.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (confirmBlock) {
            AlertDialog(onDismissRequest = { confirmBlock = false }, title = { Text("Block ${chat.title}?") },
                text = { Text("This will prevent further chat between both accounts until you unblock this user.") },
                confirmButton = { TextButton(onClick = {
                    confirmBlock = false
                    scope.launch { try { repository.blockConversation(chat.id); selected = null; messages = emptyList(); peerHasReadLatest = false; messageText = ""; conversations = repository.inbox() } catch (e: Exception) { error = e.message } }
                }) { Text("Block", color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = { confirmBlock = false }) { Text("Cancel") } })
        }
        if (groupManageOpen && groupDetails != null) {
            val details = groupDetails!!
            AlertDialog(
                onDismissRequest = { groupManageOpen = false },
                title = { Text("${details.title} · Members") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Owner: ${details.members.firstOrNull { it.userId == details.ownerId }?.displayName ?: "Group owner"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LazyColumn(Modifier.heightIn(max = 260.dp)) {
                            items(details.members, key = { it.userId }) { member ->
                                ListItem(
                                    leadingContent = { ChatAvatar(member.displayName.ifBlank { member.email }, size = 38) },
                                    headlineContent = { Text(member.displayName.ifBlank { member.email }, fontWeight = FontWeight.SemiBold) },
                                    supportingContent = { Text(if (member.isOwner) "Owner" else member.status.replaceFirstChar { it.uppercase() }) },
                                    trailingContent = {
                                        if (details.isOwner && member.userId != details.currentUserId) {
                                            Row {
                                                if (member.status == "accepted") TextButton(onClick = { transferTarget = ChatPerson(member.userId, member.email, member.displayName) }) { Text("Transfer") }
                                                TextButton(onClick = {
                                                    scope.launch {
                                                        try { repository.removeGroupMember(chat.id, member.userId); groupDetails = repository.groupDetails(chat.id); refresh() }
                                                        catch (e: Exception) { error = e.message }
                                                    }
                                                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                                            }
                                        }
                                    }
                                )
                            }
                        }
                        if (details.isOwner) {
                            OutlinedTextField(value = manageSearchEmail, onValueChange = { manageSearchEmail = it }, label = { Text("Invite by exact email") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), singleLine = true)
                            TextButton(enabled = manageSearchEmail.contains("@") && !busy, onClick = {
                                scope.launch { try { manageSearchResults = repository.searchUsers(manageSearchEmail) } catch (e: Exception) { error = e.message } }
                            }) { Text("Search members") }
                            manageSearchResults.filter { candidate -> details.members.none { it.userId == candidate.userId } }.forEach { person ->
                                TextButton(onClick = {
                                    scope.launch {
                                        try { repository.addGroupMembers(chat.id, listOf(person.userId)); manageSearchResults = emptyList(); manageSearchEmail = ""; groupDetails = repository.groupDetails(chat.id); refresh() }
                                        catch (e: Exception) { error = e.message }
                                    }
                                }) { Text("Invite ${person.displayName.ifBlank { person.email }}") }
                            }
                        } else {
                            Text("You can leave this group at any time.", style = MaterialTheme.typography.bodySmall)
                        }
                        if (!details.isOwner) TextButton(onClick = { confirmLeaveGroup = true }) { Text("Leave group", color = MaterialTheme.colorScheme.error) }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = { TextButton(onClick = { groupManageOpen = false }) { Text("Done") } }
            )
        }
        if (transferTarget != null) {
            val target = transferTarget!!
            AlertDialog(onDismissRequest = { transferTarget = null }, title = { Text("Transfer group ownership?") },
                text = { Text("${target.displayName.ifBlank { target.email }} will become the group owner. You will remain a member.") },
                confirmButton = { TextButton(onClick = {
                    transferTarget = null
                    scope.launch { try { repository.transferGroupOwnership(chat.id, target.userId); groupDetails = repository.groupDetails(chat.id); refresh() } catch (e: Exception) { error = e.message } }
                }) { Text("Transfer") } }, dismissButton = { TextButton(onClick = { transferTarget = null }) { Text("Cancel") } })
        }
        if (confirmLeaveGroup) {
            AlertDialog(onDismissRequest = { confirmLeaveGroup = false }, title = { Text("Leave group?") },
                text = { Text("You will no longer see this group or its messages.") },
                confirmButton = { TextButton(onClick = {
                    confirmLeaveGroup = false
                    scope.launch { try { repository.leaveGroup(chat.id); groupManageOpen = false; selected = null; messages = emptyList(); refresh() } catch (e: Exception) { error = e.message } }
                }) { Text("Leave") } }, dismissButton = { TextButton(onClick = { confirmLeaveGroup = false }) { Text("Cancel") } })
        }
        return
    }

    val filtered = conversations.filter { c ->
        when (tab) {
            "Personal" -> c.type == "direct" && c.category == "personal" && c.requestStatus != "pending"
            "Work" -> c.type == "direct" && c.category == "work" && c.requestStatus != "pending"
            "Groups" -> c.type == "group"
            "Requests" -> c.type == "direct" && c.requestStatus == "pending"
            else -> true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Messages", style = MaterialTheme.typography.titleLarge)
                        Text("Stay connected with your people", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = { refresh() }) { Icon(Icons.Outlined.Refresh, contentDescription = "Refresh") }
                    TextButton(onClick = { scope.launch { try { blockedUsers = repository.blockedUsers(); blockedOpen = true } catch (e: Exception) { error = e.message } } }) { Text("Blocked") }
                    IconButton(onClick = { searchOpen = true }) { Icon(Icons.Outlined.PersonAdd, contentDescription = "Find user") }
                    IconButton(onClick = { groupOpen = true }) { Icon(Icons.Outlined.GroupAdd, contentDescription = "Create group") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Row(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Your conversations", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text("Private chats and group discussions, all in one place.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f))
                    }
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f), modifier = Modifier.size(48.dp)) {
                        Box(contentAlignment = Alignment.Center) { Text(conversations.size.toString(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
                    }
                }
            }

            ScrollableTabRow(
                selectedTabIndex = tabs.indexOf(tab),
                edgePadding = 14.dp,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.primary,
                divider = {}
            ) {
                tabs.forEach { name ->
                    Tab(selected = tab == name, onClick = { tab = name }, text = {
                        Text(name, fontWeight = if (tab == name) FontWeight.SemiBold else FontWeight.Medium)
                    })
                }
            }
            error?.let { ChatInlineMessage(it, isError = true) }
            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(28.dp)) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(72.dp)) {
                            Box(contentAlignment = Alignment.Center) { Text(if (tab == "Requests") "✉" else "✦", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary) }
                        }
                        Text(if (tab == "Requests") "No message requests" else "No conversations yet", style = MaterialTheme.typography.titleMedium)
                        Text(if (tab == "Requests") "New chat requests will appear here." else "Start a direct chat or create a group to begin.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (tab != "Requests") Button(onClick = { searchOpen = true }) { Text("Find people") }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    items(filtered, key = { it.id }) { item ->
                        ChatConversationCard(item = item, onClick = { loadMessages(item) })
                    }
                }
            }
        }
    }

    if (searchOpen) {
        AlertDialog(
            onDismissRequest = { searchOpen = false },
            title = { Text("Find people") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Search for an existing Ledger Online user by their exact email address.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(value = searchEmail, onValueChange = { searchEmail = it }, label = { Text("Email address") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        scope.launch { busy = true; error = null; try { results = repository.searchUsers(searchEmail) } catch (e: Exception) { error = e.message } finally { busy = false } }
                    }, enabled = searchEmail.contains("@") && !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Searching…" else "Search users") }
                    results.forEach { person ->
                        ListItem(
                            leadingContent = { ChatAvatar(person.displayName.ifBlank { person.email }, size = 40) },
                            headlineContent = { Text(person.displayName.ifBlank { person.email }, fontWeight = FontWeight.SemiBold) },
                            supportingContent = { Text(person.email) },
                            modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable {
                                scope.launch { try { val item = repository.openDirect(person.userId); searchOpen = false; refresh(); loadMessages(item) } catch (e: Exception) { error = e.message } }
                            }
                        )
                    }
                    TextButton(onClick = {
                        val body = "Hi! I am using Align Ledger. You can connect with me and chat directly through the app. Download Align Ledger: https://play.google.com/store/apps/details?id=in.alignos.ledger"
                        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).apply { putExtra("sms_body", body) }
                        try { context.startActivity(intent); searchOpen = false } catch (_: Exception) { error = "No SMS app is available on this device." }
                    }) { Text("Invite someone by SMS") }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = { searchOpen = false }) { Text("Close") } }
        )
    }

    if (groupOpen) {
        AlertDialog(
            onDismissRequest = { groupOpen = false },
            title = { Text("Create a group") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    OutlinedTextField(value = groupName, onValueChange = { groupName = it }, label = { Text("Group name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = groupSearchEmail, onValueChange = { groupSearchEmail = it }, label = { Text("Invite by exact email") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(enabled = groupSearchEmail.contains("@") && !busy, onClick = {
                        scope.launch { try { groupSearchResults = repository.searchUsers(groupSearchEmail) } catch (e: Exception) { error = e.message } }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Search members") }
                    groupSearchResults.filter { p -> createGroupMembers.none { it.userId == p.userId } }.forEach { person ->
                        TextButton(onClick = { createGroupMembers = createGroupMembers + person; groupSearchResults = emptyList(); groupSearchEmail = "" }) {
                            Text("+ ${person.displayName.ifBlank { person.email }}")
                        }
                    }
                    if (createGroupMembers.isNotEmpty()) {
                        Text("SELECTED MEMBERS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        createGroupMembers.forEach { person ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ChatAvatar(person.displayName.ifBlank { person.email }, size = 34)
                                Text(person.displayName.ifBlank { person.email }, modifier = Modifier.weight(1f).padding(start = 9.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = { createGroupMembers = createGroupMembers.filterNot { it.userId == person.userId } }) { Text("Remove") }
                            }
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(enabled = groupName.isNotBlank() && !busy, onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val id = repository.createGroup(groupName, createGroupMembers.map { it.userId })
                            groupName = ""; groupSearchEmail = ""; groupSearchResults = emptyList(); createGroupMembers = emptyList(); groupOpen = false
                            refresh(); val item = repository.inbox().firstOrNull { it.id == id }; if (item != null) loadMessages(item)
                        } catch (e: Exception) { error = e.message } finally { busy = false }
                    }
                }) { Text("Create group") }
            },
            dismissButton = { TextButton(onClick = { groupOpen = false; createGroupMembers = emptyList(); groupSearchResults = emptyList() }) { Text("Cancel") } }
        )
    }

    if (blockedOpen) {
        AlertDialog(
            onDismissRequest = { blockedOpen = false },
            title = { Text("Blocked users") },
            text = {
                if (blockedUsers.isEmpty()) Text("You have not blocked anyone.")
                else LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(blockedUsers, key = { it.userId }) { person ->
                        ListItem(
                            leadingContent = { ChatAvatar(person.displayName.ifBlank { person.email }, size = 38) },
                            headlineContent = { Text(person.displayName.ifBlank { person.email }) },
                            supportingContent = { Text(person.email) },
                            trailingContent = {
                                TextButton(onClick = { scope.launch { try { repository.unblockUser(person.userId); blockedUsers = repository.blockedUsers(); refresh() } catch (e: Exception) { error = e.message } } }) { Text("Unblock") }
                            }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { blockedOpen = false }) { Text("Done") } }
        )
    }
}

@Composable
private fun ChatConversationCard(item: ChatConversation, onClick: () -> Unit) {
    val pending = item.requestStatus == "pending"
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = ChatCardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            ChatAvatar(item.title, isGroup = item.type == "group", size = 52)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.title.ifBlank { "Ledger user" }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(chatClock(item.updatedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(item.lastMessage.ifBlank { if (item.type == "group") "Group conversation" else "Start a conversation" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(shape = RoundedCornerShape(50), color = if (pending) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                        Text(
                            text = if (pending) "REQUEST" else if (item.type == "group") "GROUP" else item.category.uppercase().ifBlank { "PERSONAL" },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (pending) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            if (pending) {
                Spacer(Modifier.width(8.dp))
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(8.dp)) { }
            }
        }
    }
}

@Composable
private fun ChatAvatar(name: String, isGroup: Boolean = false, size: Int = 44) {
    val initials = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "A" }
    Surface(
        modifier = Modifier.size(size.dp),
        shape = CircleShape,
        color = if (isGroup) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(if (isGroup) "${initials.take(1)}" else initials, color = if (isGroup) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold, style = if (size >= 50) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun ChatInlineMessage(message: String, isError: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(message, modifier = Modifier.padding(12.dp), color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.bodySmall)
    }
}

private fun chatClock(value: String): String {
    if (value.isBlank()) return ""
    val time = Regex("T(\\d{2}:\\d{2})").find(value)?.groupValues?.getOrNull(1)
    if (time != null) return time
    return value.take(10)
}
