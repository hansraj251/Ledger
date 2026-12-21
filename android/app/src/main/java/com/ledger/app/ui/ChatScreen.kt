package com.ledger.app.ui

import android.util.Patterns
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.content.FileProvider
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.WorkOutline
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Forward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import com.ledger.app.chat.ChatConversation
import com.ledger.app.chat.ChatGroupDetails
import com.ledger.app.chat.ChatGroupMember
import com.ledger.app.chat.ChatMessage
import com.ledger.app.chat.ChatSharedItemCodec
import com.ledger.app.chat.ChatSharedItemCard
import com.ledger.app.chat.ChatMessageReceiptStatus
import com.ledger.app.chat.ChatMessageReaction
import com.ledger.app.chat.ChatPerson
import com.ledger.app.chat.ChatLinkedContact
import com.ledger.app.chat.ChatUserProfile
import com.ledger.app.chat.ChatRepository
import com.ledger.app.chat.ChatPresenceMember
import com.ledger.app.chat.ChatConnectivityMonitor
import com.ledger.app.cloudgroup.CloudAuthManager
import com.ledger.app.cloudgroup.ChatNotificationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import coil.compose.AsyncImage
import coil.request.ImageRequest

private val ChatCardShape = RoundedCornerShape(20.dp)

private fun chatExpiryMillis(value: String?): Long? = value?.let {
    runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
}

private fun chatTimerRemainingLabel(expiresAt: String, nowMillis: Long): String {
    val remaining = ((chatExpiryMillis(expiresAt) ?: nowMillis) - nowMillis).coerceAtLeast(0L) / 1000L
    val hours = remaining / 3600
    val minutes = (remaining % 3600) / 60
    val seconds = remaining % 60
    return if (hours > 0) "%02d:%02d:%02d".format(hours, minutes, seconds)
    else "%02d:%02d".format(minutes, seconds)
}

private fun chatTimerDurationLabel(seconds: Int): String {
    val minutes = seconds / 60
    val hours = minutes / 60
    val remainingMinutes = minutes % 60
    return when {
        hours > 0 && remainingMinutes > 0 -> "$hours hr $remainingMinutes min"
        hours > 0 -> "$hours hr"
        else -> "$minutes min"
    }
}

private data class ChatForwardTarget(
    val key: String,
    val title: String,
    val subtitle: String,
    val avatarUrl: String,
    val isGroup: Boolean,
    val conversationId: String = "",
    val userId: String = ""
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    onBack: () -> Unit,
    onExpensesClick: () -> Unit = {},
    onGroupSharingClick: () -> Unit = {},
    onCalculateClick: () -> Unit = {},
    onWriteClick: () -> Unit = {},
    onSalesClick: () -> Unit = {},
    onPlayClick: () -> Unit = {},
    onFeatureClick: () -> Unit = {},
    onLedgerClick: () -> Unit = {},
    onBusinessClick: () -> Unit = {},
    onPropertyClick: () -> Unit = {},
    onReadClick: () -> Unit = {},
    onMenuClick: () -> Unit = {},
    onProfileClick: () -> Unit = {},
    isPremium: Boolean = false,
    isLedgerOnline: Boolean = false,
    isOnlineChecking: Boolean = false,
    initialConversationId: String? = null,
    initialMessageDraft: String? = null,
    onInitialConversationHandled: () -> Unit = {},
    onSharedItemClick: (String, String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val repository = remember(context) { ChatRepository(context) }
    val cloudAuthManager = remember(context) { CloudAuthManager(context) }
    val connectivityMonitor = remember(context) { ChatConnectivityMonitor(context) }
    val scope = rememberCoroutineScope()
    val messageInputFocusRequester = remember { FocusRequester() }
    var conversations by remember { mutableStateOf<List<ChatConversation>>(emptyList()) }
    var selectedConversationIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var bulkActionMenuOpen by remember { mutableStateOf(false) }
    var confirmBulkClear by remember { mutableStateOf(false) }
    var confirmBulkDelete by remember { mutableStateOf(false) }
    var bulkActionBusy by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ChatConversation?>(null) }
    DisposableEffect(selected?.id) {
        ChatNotificationState.setActiveConversation(context, selected?.id)
        onDispose {
            ChatNotificationState.setActiveConversation(context, null)
        }
    }
    var contactsOpen by remember { mutableStateOf(false) }
    var openedFromContacts by remember { mutableStateOf(false) }
    var contacts by remember { mutableStateOf<List<ChatLinkedContact>>(emptyList()) }
    var contactsLoading by remember { mutableStateOf(false) }
    var contactsError by remember { mutableStateOf<String?>(null) }
    var selectedContactIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDeleteSelectedContacts by remember { mutableStateOf(false) }
    var deletingSelectedContacts by remember { mutableStateOf(false) }
    var messages by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    // null means the local send queue has not been checked for the selected conversation yet.
    var unsentMessageIds by remember { mutableStateOf<Set<String>?>(null) }
    var messageReceipts by remember { mutableStateOf<Map<String, ChatMessageReceiptStatus>>(emptyMap()) }
    var messageReactions by remember { mutableStateOf<List<ChatMessageReaction>>(emptyList()) }
    var reactionTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var reactingMessageIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var peerHasReadLatest by remember { mutableStateOf(false) }
    var conversationPresence by remember { mutableStateOf<List<ChatPresenceMember>>(emptyList()) }
    var typingNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var presenceLoaded by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf("All") }
    var searchEmail by remember { mutableStateOf("") }
    var searchName by remember { mutableStateOf("") }
    var searchChecking by remember { mutableStateOf(false) }
    var searchChecked by remember { mutableStateOf(false) }
    var inboxSearch by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ChatPerson>>(emptyList()) }
    var searchOpen by remember { mutableStateOf(false) }
    var groupOpen by remember { mutableStateOf(false) }
    var groupName by remember { mutableStateOf("") }
    var messageText by remember { mutableStateOf("") }
    var messageTimerSeconds by remember { mutableStateOf<Int?>(null) }
    var timerPickerOpen by remember { mutableStateOf(false) }
    var timerMinutesDraft by remember { mutableStateOf(1) }
    LaunchedEffect(selected?.id) {
        messageTimerSeconds = null
        timerPickerOpen = false
    }
    var busy by remember { mutableStateOf(false) }
    var conversationLoading by remember { mutableStateOf(false) }
    var conversationLoadGeneration by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedMessageIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var replyTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var editMessageTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var messageDeleteDialogOpen by remember { mutableStateOf(false) }
    var messageDeleteBusy by remember { mutableStateOf(false) }
    var forwardDialogOpen by remember { mutableStateOf(false) }
    var forwardBusy by remember { mutableStateOf(false) }
    var forwardTargets by remember { mutableStateOf<List<ChatForwardTarget>>(emptyList()) }
    var selectedForwardTargetKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var groupManageOpen by remember { mutableStateOf(false) }
    var groupAddMembersOpen by remember { mutableStateOf(false) }
    var groupDetails by remember { mutableStateOf<ChatGroupDetails?>(null) }
    var groupAvatarUploading by remember { mutableStateOf(false) }
    var groupEditName by remember { mutableStateOf("") }
    var manageSearchEmail by remember { mutableStateOf("") }
    var manageSearchResults by remember { mutableStateOf<List<ChatPerson>>(emptyList()) }
    var manageSearchChecked by remember { mutableStateOf(false) }
    var confirmLeaveGroup by remember { mutableStateOf(false) }
    var removeMemberTarget by remember { mutableStateOf<ChatGroupMember?>(null) }
    var confirmDeleteGroup by remember { mutableStateOf(false) }
    var confirmDeleteChat by remember { mutableStateOf(false) }
    var confirmClearChat by remember { mutableStateOf(false) }
    var transferTarget by remember { mutableStateOf<ChatPerson?>(null) }
    var profileOpen by remember { mutableStateOf(false) }
    var profileName by remember { mutableStateOf("") }
    var profileIsSavedContact by remember { mutableStateOf(false) }
    var profileContactSaving by remember { mutableStateOf(false) }
    var peerProfile by remember { mutableStateOf<ChatUserProfile?>(null) }
    var peerProfileLoading by remember { mutableStateOf(false) }
    var profilesByUserId by remember { mutableStateOf<Map<String, ChatUserProfile>>(emptyMap()) }
    var profileSaving by remember { mutableStateOf(false) }
    var myProfileOpen by remember { mutableStateOf(false) }
    var myProfile by remember { mutableStateOf<ChatUserProfile?>(null) }
    var myProfileName by remember { mutableStateOf("") }
    var myProfileStatus by remember { mutableStateOf("") }
    var myProfileAbout by remember { mutableStateOf("") }
    var myProfileAvatar by remember { mutableStateOf("") }
    var myProfileSaving by remember { mutableStateOf(false) }
    var myAvatarUploading by remember { mutableStateOf(false) }
    val chatDrawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            myAvatarUploading = true
            try {
                myProfileAvatar = repository.uploadMyAvatar(uri)
            } catch (e: Exception) { error = e.message ?: "Profile photo could not be uploaded." }
            finally { myAvatarUploading = false }
        }
    }
    val groupAvatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val conversationId = groupDetails?.conversationId
        if (uri != null && conversationId != null) scope.launch {
            groupAvatarUploading = true
            error = null
            try {
                val uploadedAvatarUrl = repository.uploadGroupAvatar(conversationId, uri)
                groupDetails = groupDetails?.copy(avatarUrl = uploadedAvatarUrl)
                conversations = conversations.map { item ->
                    if (item.id == conversationId) item.copy(avatarUrl = uploadedAvatarUrl) else item
                }
                selected = selected?.takeIf { it.id == conversationId }?.copy(avatarUrl = uploadedAvatarUrl)
                    ?: selected
                val latestInbox = repository.inbox()
                conversations = latestInbox
                selected = latestInbox.firstOrNull { it.id == conversationId }
            } catch (e: Exception) {
                error = e.message ?: "Group photo could not be uploaded."
            } finally {
                groupAvatarUploading = false
            }
        }
    }
    // Internet availability and Ledger Online authentication are separate states.
    // Chat data loading uses chatOnline; the search badge uses this account state.
    var chatOnline by remember { mutableStateOf(false) }
    val sharedLedgerOnlineUser by com.ledger.app.cloudgroup.CloudOnlineSession.user.collectAsState()
    val chatLedgerAccountOnline = sharedLedgerOnlineUser != null
    val chatLedgerAccountChecking by com.ledger.app.cloudgroup.CloudOnlineSession.checking.collectAsState()
    var chatOnlineRetry by remember { mutableStateOf(false) }

    LaunchedEffect(connectivityMonitor) {
        connectivityMonitor.observe().collect { available ->
            chatOnline = available
        }
    }
    val tabs = listOf("All", "Groups", "Work", "Personal")

    fun refresh() {
        scope.launch {
            runCatching { repository.cachedInbox() }.getOrNull()?.let { cached ->
                conversations = cached
                val ids = cached.filter { it.type == "direct" }
                    .map { it.peerUserId }.filter { it.isNotBlank() }.distinct()
                val cachedProfiles = ids.mapNotNull { id ->
                    repository.cachedProfile(id)?.let { id to it }
                }.toMap()
                profilesByUserId = profilesByUserId + cachedProfiles
            }
            if (!chatOnline) return@launch
            try {
                val latestInbox = repository.inbox()
                conversations = latestInbox
                val directUserIds = latestInbox.filter { it.type == "direct" }
                    .map { it.peerUserId }.filter { it.isNotBlank() }.distinct()

                val cachedProfiles = directUserIds.mapNotNull { id ->
                    repository.cachedProfile(id)?.let { id to it }
                }.toMap()
                profilesByUserId = profilesByUserId + cachedProfiles

                runCatching { repository.userProfiles(directUserIds) }
                    .onSuccess { profilesByUserId = profilesByUserId + it }
                error = null
            } catch (_: Exception) {
                // Keep the last cached inbox visible. Background refresh failure
                // is not a user-action error.
            }
        }
    }

    fun loadContacts() {
        scope.launch {
            contactsLoading = true
            contactsError = null

            val cachedContacts = runCatching { repository.cachedContacts() }
                .getOrDefault(emptyList())
                .map { contact ->
                    val visibleSources = contact.sources.split(",")
                        .map { it.trim() }
                        .filter { it.isNotBlank() && !it.equals("Chat", ignoreCase = true) }
                    contact.copy(
                        sources = visibleSources.ifEmpty { listOf("Contact") }.joinToString(", ")
                    )
                }

            // Render the local snapshot immediately in both online and
            // offline modes. In online mode the server refresh below updates
            // this list in the background when the authoritative response arrives.
            contacts = cachedContacts

            if (!chatOnline) {
                contactsLoading = false
                return@launch
            }

            try {
                // linkedContacts() already fetches/enriches profiles and saves
                // the verified contacts cache. Avoid a separate inbox request,
                // duplicate profile request, and duplicate cache write here.
                val linked = repository.linkedContacts()

                val latestContacts = linked.map { contact ->
                    val visibleSources = contact.sources.split(",")
                        .map { it.trim() }
                        .filter { it.isNotBlank() && !it.equals("Chat", ignoreCase = true) }
                    contact.copy(
                        sources = visibleSources.ifEmpty { listOf("Contact") }.joinToString(", ")
                    )
                }.sortedBy { it.displayName.lowercase() }

                contacts = latestContacts
            } catch (_: Exception) {
                // If refresh fails, retain the last known snapshot.
                contacts = cachedContacts
            } finally {
                contactsLoading = false
            }
        }
    }

    suspend fun toggleMessageReactionWithCache(
        conversationId: String,
        messageId: String,
        emoji: String
    ) {
        val owner = repository.currentUserId() ?: error("Authentication required")
        val previous = messageReactions
        val optimistic = repository.updateMessageReactionCache(
            conversationId = conversationId,
            messageId = messageId,
            userId = owner,
            emoji = emoji,
            current = previous
        )
        if (selected?.id == conversationId) messageReactions = optimistic

        try {
            repository.toggleMessageReaction(conversationId, messageId, emoji)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            repository.saveMessageReactionsCache(conversationId, previous)
            if (selected?.id == conversationId) messageReactions = previous
            throw error
        }

        // If this follow-up fetch fails, retain the optimistic snapshot until
        // polling or realtime obtains the authoritative server state.
        try {
            val latest = repository.messageReactions(conversationId)
            repository.saveMessageReactionsCache(conversationId, latest)
            if (selected?.id == conversationId) messageReactions = latest
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep optimistic cache.
        }
    }

    fun loadMessages(item: ChatConversation, fromContacts: Boolean = false, initialDraft: String? = null) {
        val loadGeneration = conversationLoadGeneration + 1
        conversationLoadGeneration = loadGeneration
        conversationLoading = true
        openedFromContacts = fromContacts
        contactsOpen = false
        scope.launch {
            selected = item
            selectedMessageIds = emptySet()
            replyTarget = null
            editMessageTarget = null
            messageText = ""
            error = null
            messages = repository.cachedMessages(item.id)
            messageReceipts = repository.cachedMessageReceipts(item.id)
            messageReactions = repository.cachedMessageReactions(item.id)
            peerHasReadLatest = false
            if (item.type == "direct" && item.peerUserId.isNotBlank()) {
                repository.cachedProfile(item.peerUserId)?.let { cached ->
                    profilesByUserId = profilesByUserId + (item.peerUserId to cached)
                }
            }
            if (!chatOnline) {
                messageText = initialDraft.orEmpty()
                if (conversationLoadGeneration == loadGeneration) conversationLoading = false
                return@launch
            }
            messageText = ""
            try {
                if (item.type == "direct" && item.peerUserId.isNotBlank()) {
                    runCatching { repository.userProfiles(listOf(item.peerUserId)) }
                        .onSuccess { profilesByUserId = profilesByUserId + it }
                }
                if (item.type == "group" && item.requestStatus != "accepted") {
                    messages = emptyList()
                    messageReactions = emptyList()
                } else {
                    messages = repository.messages(item.id)
                    if (item.requestStatus == "accepted") {
                        val latestReactions = repository.messageReactions(item.id)
                        messageReactions = latestReactions
                        repository.saveMessageReactionsCache(item.id, latestReactions)
                        runCatching { repository.markConversationRead(item.id) }
                        runCatching { repository.messageReceipts(item.id) }.onSuccess { latestReceipts ->
                            messageReceipts = latestReceipts
                            runCatching { repository.saveMessageReceiptsCache(item.id, latestReceipts) }
                        }
                    } else {
                        messageReceipts = emptyMap()
                    }
                    if (item.type == "direct" && item.requestStatus == "accepted") {
                        peerHasReadLatest = runCatching { repository.peerHasReadLatest(item.id) }.getOrDefault(false)
                    }
                }
            } catch (_: Exception) {
                // Keep cached messages visible when a background server refresh fails.
            } finally {
                if (conversationLoadGeneration == loadGeneration) {
                    if (initialDraft != null) messageText = initialDraft
                    conversationLoading = false
                }
            }
        }
    }

    fun closeConversation() {
        // Clear conversation-scoped errors before returning to the inbox.
        // Otherwise an error hidden inside the conversation can flash in the inbox
        // during Android's predictive/edge-back transition.
        error = null
        selectedMessageIds = emptySet()
        replyTarget = null
        editMessageTarget = null
        messageText = ""
        selected = null
        peerHasReadLatest = false
        val returnToContacts = openedFromContacts
        openedFromContacts = false
        contactsOpen = returnToContacts
        refresh()
    }

    BackHandler(enabled = contactsOpen && selected == null) {
        contactsOpen = false
        selectedContactIds = emptySet()
    }

    BackHandler(enabled = contactsOpen && selected == null && selectedContactIds.isNotEmpty()) {
        selectedContactIds = emptySet()
    }

    BackHandler(enabled = selected != null) {
        if (selectedMessageIds.isNotEmpty()) selectedMessageIds = emptySet()
        else closeConversation()
    }

    BackHandler(enabled = profileOpen) {
        profileOpen = false
    }

    BackHandler(enabled = groupManageOpen) {
        groupManageOpen = false
    }

    fun checkLedgerOnlineConnection() {
        scope.launch {
            try {
                com.ledger.app.cloudgroup.CloudOnlineSession.revalidate(context)
                chatOnlineRetry = false
                if (chatOnline) refresh()
            } catch (_: Exception) {
                // Keep the last known account identity on transient failures.
                chatOnlineRetry = true
            }
        }
    }

    LaunchedEffect(contactsOpen) {
        if (contactsOpen && selected == null) loadContacts()
    }

    LaunchedEffect(Unit) {
        try {
            conversations = repository.cachedInbox()
        } catch (_: Exception) { }
        runCatching { repository.cachedProfile(repository.currentUserId().orEmpty()) }
            .getOrNull()?.let { profile ->
                myProfile = profile
                myProfileName = profile.name
                myProfileStatus = profile.status
                myProfileAbout = profile.about
                myProfileAvatar = profile.avatarUrl
            }
        refresh()
        runCatching { repository.myProfile() }.onSuccess { profile ->
            myProfile = profile
            myProfileName = profile.name
            myProfileStatus = profile.status
            myProfileAbout = profile.about
            myProfileAvatar = profile.avatarUrl
        }
    }

    LaunchedEffect(initialConversationId, chatOnline) {
        val conversationId = initialConversationId?.takeIf { it.isNotBlank() }
            ?: return@LaunchedEffect

        android.util.Log.i("PropertyChatFlow", "ChatScreen received conversationId=$conversationId, chatOnline=$chatOnline")

        val cachedInbox = runCatching { repository.cachedInbox() }
            .getOrDefault(emptyList())

        android.util.Log.i("PropertyChatFlow", "Cached inbox IDs=${cachedInbox.map { it.id }}")
        var target = cachedInbox.firstOrNull { it.id == conversationId }
        android.util.Log.i("PropertyChatFlow", "Cached inbox match=${target != null}")

        if (target == null && !chatOnline) return@LaunchedEffect

        if (chatOnline) {
            try {
                val latestInbox = repository.inbox()
                conversations = latestInbox
                android.util.Log.i("PropertyChatFlow", "Server inbox IDs=${latestInbox.map { it.id }}")
                target = latestInbox.firstOrNull { it.id == conversationId }
                android.util.Log.i("PropertyChatFlow", "Server inbox match=${target != null}")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                error = e.message ?: "Unable to load the requested conversation."
            }
        }

        if (target != null) {
            android.util.Log.i("PropertyChatFlow", "Opening conversation id=${target.id}")
            loadMessages(target, initialDraft = initialMessageDraft)
            onInitialConversationHandled()
        } else if (chatOnline) {
            error = "The requested property chat was not found in your inbox. Please try again."
        }
    }

    LaunchedEffect(chatOnline) {
        if (chatOnline) {
            refresh()
            if (contactsOpen) loadContacts()
        }
    }

    LaunchedEffect(searchOpen, searchEmail) {
        val email = searchEmail.trim()
        results = emptyList()
        searchChecked = false
        if (!searchOpen || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            searchChecking = false
            return@LaunchedEffect
        }
        delay(450)
        searchChecking = true
        try {
            results = repository.searchUsers(email)
            searchChecked = true
        } catch (e: Exception) {
            error = e.message ?: "Unable to check this email."
        } finally {
            searchChecking = false
        }
    }

    LaunchedEffect(selected?.id) {
        if (selected == null) {
            // Prevent stale conversation-only banners from appearing in the inbox
            // when returning with the system edge-back gesture.
            error = null
            try {
                repository.observeInboxMessageInserts().collect { conversations = repository.inbox() }
            } catch (_: kotlinx.coroutines.CancellationException) {
                throw kotlinx.coroutines.CancellationException()
            } catch (_: Exception) {
                // Realtime is best-effort. Keep the cached inbox visible.
            }
        }
    }

    if (selected != null) {
        val chat = selected!!

        var selectedMessageMonth by remember(chat.id) {
            mutableStateOf<java.time.YearMonth?>(null)
        }
        var monthPickerOpen by remember(chat.id) { mutableStateOf(false) }
        var messageSearchOpen by remember(chat.id) { mutableStateOf(false) }
        var messageSearchQuery by remember(chat.id) { mutableStateOf("") }
        var countdownNowMillis by remember(chat.id) { mutableStateOf(System.currentTimeMillis()) }
        var serverTimeOffsetMillis by remember(chat.id) { mutableStateOf(0L) }
        var retentionDialogOpen by remember(chat.id) { mutableStateOf(false) }
        var retentionLoading by remember(chat.id) { mutableStateOf(false) }
        var retentionSaving by remember(chat.id) { mutableStateOf(false) }
        var retentionDuration by remember(chat.id) { mutableStateOf("2_years") }
        var retentionSettingsLoaded by remember(chat.id) { mutableStateOf(false) }
        var canChangeRetention by remember(chat.id) { mutableStateOf(false) }

        LaunchedEffect(chat.id) {
            // Calibrate against the database clock. Use the request midpoint to reduce
            // network-latency bias, then refresh periodically to handle clock drift.
            suspend fun refreshServerClockOffset() {
                try {
                    val requestStartedAt = System.currentTimeMillis()
                    val serverNowMillis = repository.serverTimeMillis()
                    val requestFinishedAt = System.currentTimeMillis()
                    val estimatedLocalMidpoint = requestStartedAt +
                        (requestFinishedAt - requestStartedAt) / 2L
                    serverTimeOffsetMillis = serverNowMillis - estimatedLocalMidpoint
                    countdownNowMillis = System.currentTimeMillis() + serverTimeOffsetMillis
                } catch (_: Exception) {
                    // Keep the last known offset (or local time on first failure).
                }
            }

            refreshServerClockOffset()
            var lastClockSyncAt = System.currentTimeMillis()
            while (isActive) {
                delay(1_000)
                val localNow = System.currentTimeMillis()
                if (localNow - lastClockSyncAt >= 30_000L) {
                    refreshServerClockOffset()
                    lastClockSyncAt = localNow
                }
                countdownNowMillis = System.currentTimeMillis() + serverTimeOffsetMillis
                if (messages.any { message ->
                        chatExpiryMillis(message.expiresAt)?.let { it <= countdownNowMillis } == true
                    }
                ) {
                    messages = repository.cachedMessages(chat.id)
                }
            }
        }

        // Search, month and server-supplied expiry filtering are combined.
        val visibleMessages = remember(messages, selectedMessageMonth, messageSearchQuery, countdownNowMillis) {
            messages.filter { message ->
                val notExpired = chatExpiryMillis(message.expiresAt)?.let { it > countdownNowMillis } ?: true
                val matchesMonth = selectedMessageMonth?.let { month ->
                    runCatching {
                        val date = java.time.Instant.parse(message.createdAt)
                            .atZone(java.time.ZoneId.systemDefault())
                        java.time.YearMonth.from(date) == month
                    }.getOrDefault(false)
                } ?: true
                val query = messageSearchQuery.trim()
                val matchesSearch = query.isBlank() ||
                    message.body.contains(query, ignoreCase = true) ||
                    message.attachmentName.orEmpty().contains(query, ignoreCase = true)
                notExpired && matchesMonth && matchesSearch
            }
        }

        if (timerPickerOpen) {
            AlertDialog(
                onDismissRequest = { timerPickerOpen = false },
                shape = RoundedCornerShape(28.dp),
                containerColor = Color.White,
                tonalElevation = 0.dp,
                titleContentColor = Color(0xFF101828),
                textContentColor = Color(0xFF475467),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(13.dp),
                            color = Color(0xFFEFF4FF)
                        ) {
                            Icon(
                                Icons.Outlined.AccessTime,
                                contentDescription = null,
                                tint = Color(0xFF175CD3),
                                modifier = Modifier.padding(10.dp).size(21.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Set message timer", fontWeight = FontWeight.Bold)
                            Text(
                                "Choose when this message disappears",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF667085)
                            )
                        }
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            "The message is permanently deleted when this timer ends, or earlier if the conversation retention expires first.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF475467)
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = Color(0xFFF5F8FF),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFD6E4FF))
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    "MESSAGE LIFETIME",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF667085),
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    chatTimerDurationLabel(timerMinutesDraft * 60),
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF175CD3)
                                )
                            }
                        }
                        Slider(
                            value = timerMinutesDraft.toFloat(),
                            onValueChange = { timerMinutesDraft = it.roundToInt().coerceIn(1, 1_440) },
                            valueRange = 1f..1_440f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF175CD3),
                                activeTrackColor = Color(0xFF175CD3),
                                inactiveTrackColor = Color(0xFFD0D5DD)
                            )
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("1 minute", style = MaterialTheme.typography.labelSmall, color = Color(0xFF667085))
                            Text("24 hours", style = MaterialTheme.typography.labelSmall, color = Color(0xFF667085))
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            messageTimerSeconds = timerMinutesDraft * 60
                            timerPickerOpen = false
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF175CD3))
                    ) {
                        Text("Apply timer", fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (messageTimerSeconds != null) {
                            TextButton(
                                onClick = {
                                    messageTimerSeconds = null
                                    timerPickerOpen = false
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFB42318))
                            ) { Text("Remove") }
                        }
                        TextButton(
                            onClick = { timerPickerOpen = false },
                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF475467))
                        ) { Text("Cancel") }
                    }
                }
            )
        }

        if (retentionDialogOpen) {
            val options = listOf(
                "24_hours" to "24 Hours",
                "7_days" to "7 Days",
                "90_days" to "90 Days",
                "2_years" to "2 Years"
            )
            AlertDialog(
                onDismissRequest = { if (!retentionSaving) retentionDialogOpen = false },
                shape = RoundedCornerShape(28.dp),
                containerColor = Color.White,
                tonalElevation = 0.dp,
                titleContentColor = Color(0xFF101828),
                textContentColor = Color(0xFF475467),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(13.dp),
                            color = Color(0xFFEFF4FF)
                        ) {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = null,
                                tint = Color(0xFF175CD3),
                                modifier = Modifier.padding(10.dp).size(21.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Disappearing messages", fontWeight = FontWeight.Bold)
                            Text(
                                "Conversation retention",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF667085)
                            )
                        }
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(
                            "Messages in this conversation are permanently deleted after:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF475467)
                        )
                        options.forEach { (value, label) ->
                            val selectedOption = retentionSettingsLoaded && retentionDuration == value
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (retentionSettingsLoaded && canChangeRetention) Modifier.clickable {
                                            retentionDuration = value
                                        } else Modifier
                                    ),
                                shape = RoundedCornerShape(14.dp),
                                color = if (selectedOption) Color(0xFFEFF4FF) else Color.White,
                                border = androidx.compose.foundation.BorderStroke(
                                    if (selectedOption) 1.5.dp else 1.dp,
                                    if (selectedOption) Color(0xFF84ADFF) else Color(0xFFE4E7EC)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = selectedOption,
                                        onClick = { if (retentionSettingsLoaded && canChangeRetention) retentionDuration = value },
                                        enabled = retentionSettingsLoaded && canChangeRetention,
                                        colors = RadioButtonDefaults.colors(
                                            selectedColor = Color(0xFF175CD3),
                                            unselectedColor = Color(0xFF98A2B3)
                                        )
                                    )
                                    Text(
                                        label,
                                        modifier = Modifier.weight(1f),
                                        color = Color(0xFF182230),
                                        fontWeight = if (selectedOption) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                    if (selectedOption) {
                                        Icon(
                                            Icons.Outlined.Check,
                                            contentDescription = "Selected",
                                            tint = Color(0xFF175CD3),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (!retentionSettingsLoaded && !retentionLoading) {
                            Text(
                                "Current retention setting is unavailable offline. Connect to the internet to load the existing setting and make changes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF667085)
                            )
                        } else if (retentionSettingsLoaded && !canChangeRetention) {
                            Text(
                                "Only the group owner can change this setting.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF667085)
                            )
                        }
                        if (retentionLoading) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = Color(0xFF175CD3),
                                trackColor = Color(0xFFE4E7EC)
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = retentionSettingsLoaded && canChangeRetention && !retentionSaving && !retentionLoading,
                        onClick = {
                            scope.launch {
                                retentionSaving = true
                                try {
                                    repository.setDisappearingDuration(chat.id, retentionDuration)
                                    messages = repository.messages(chat.id)
                                    conversations = repository.inbox()
                                    retentionDialogOpen = false
                                } catch (e: Exception) {
                                    error = e.message ?: "Disappearing-message setting could not be saved."
                                } finally {
                                    retentionSaving = false
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF175CD3))
                    ) {
                        Text(if (retentionSaving) "Saving…" else "Save changes", fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { retentionDialogOpen = false },
                        enabled = !retentionSaving,
                        colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF475467))
                    ) {
                        Text("Close")
                    }
                }
            )
        }

        if (monthPickerOpen) {
            ChatMonthPickerDialog(
                selectedMonth = selectedMessageMonth,
                onDismiss = { monthPickerOpen = false },
                onApply = { month ->
                    selectedMessageMonth = month
                    selectedMessageIds = emptySet()
                    monthPickerOpen = false
                }
            )
        }

        DisposableEffect(chat.id) {
            onDispose {
                scope.launch { runCatching { repository.setTyping(chat.id, false) } }
            }
        }

        val peerPresence = conversationPresence.firstOrNull()
        val groupTypingLabel = when (typingNames.size) {
            0 -> ""
            1 -> "${typingNames[0]} is typing…"
            2 -> "${typingNames[0]}, ${typingNames[1]} are typing…"
            else -> "${typingNames[0]}, ${typingNames[1]} and ${typingNames.size - 2} " +
                (if (typingNames.size - 2 == 1) "other are typing…" else "others are typing…")
        }
        val headerSubtitle = when {
            chat.type == "group" && chat.requestStatus == "pending" -> "Group invitation pending"
            chat.type == "group" && groupTypingLabel.isNotBlank() -> groupTypingLabel
            chat.type == "group" -> "Tap to view group settings"
            chat.requestStatus != "accepted" -> "Invitation pending"
            typingNames.isNotEmpty() -> "typing…"
            !presenceLoaded -> "Checking status…"
            peerPresence?.isOnline == true -> "Online"
            !peerPresence?.lastSeenAt.isNullOrBlank() -> formatChatLastSeen(peerPresence!!.lastSeenAt)
            else -> "Offline"
        }
        val headerIsOnline = chat.type == "direct" &&
            typingNames.isEmpty() && peerPresence?.isOnline == true

        // reverseLayout keeps the newest message at the bottom immediately.
        // Keep scroll position independent for each conversation.
        val messageListState = key(chat.id) {
            rememberLazyListState()
        }

        // After the initial conversation load completes, show the latest message.
        LaunchedEffect(chat.id, conversationLoading, selectedMessageMonth) {
            if (!conversationLoading && visibleMessages.isNotEmpty()) {
                messageListState.scrollToItem(0)
            }
        }

        LaunchedEffect(chat.id, chatOnline, chat.requestStatus) {
            conversationPresence = emptyList()
            typingNames = emptyList()
            presenceLoaded = false
            if (!chatOnline || chat.requestStatus != "accepted") return@LaunchedEffect

            while (isActive) {
                runCatching { repository.conversationStatus(chat.id) }
                    .onSuccess { status ->
                        if (selected?.id == chat.id) {
                            conversationPresence = status.members
                            typingNames = status.typingUsers
                            presenceLoaded = true
                        }
                    }
                delay(4_000)
            }
        }

        // Track local queued sends independently of network message refresh.
        // This also works offline and notices when WorkManager changes PENDING to SENT.
        LaunchedEffect(chat.id) {
            unsentMessageIds = null
            while (isActive) {
                runCatching { repository.unsentMessageIds(chat.id) }
                    .onSuccess { latest ->
                        if (selected?.id == chat.id) unsentMessageIds = latest
                    }
                delay(2_000)
            }
        }

        LaunchedEffect(chat.id, chat.type, chat.requestStatus, chatOnline) {
            if (chat.type == "group" && chat.requestStatus != "accepted") {
                return@LaunchedEffect
            }

            if (!chatOnline) return@LaunchedEffect

            // Prevent simultaneous refreshes from Realtime and polling.
            val refreshMutex = Mutex()

            suspend fun refreshConversation(
                refreshInbox: Boolean = false,
                refreshReadStatus: Boolean = false
            ) {
                if (!chatOnline || selected?.id != chat.id) return
                if (!refreshMutex.tryLock()) return

                try {
                    val latestMessages = repository.messages(chat.id)
                    val latestReactions = repository.messageReactions(chat.id)

                    // Ignore results if the user has switched conversations.
                    if (selected?.id != chat.id) return

                    if (messageReactions != latestReactions) {
                        messageReactions = latestReactions
                        repository.saveMessageReactionsCache(chat.id, latestReactions)
                    }
                    if (messages != latestMessages) {
                        val previousIds = messages.mapTo(mutableSetOf()) { it.id }
                        val hasNewIncoming = latestMessages.any {
                            it.senderId != repository.currentUserId() && it.id !in previousIds
                        }
                        messages = latestMessages
                        if (chat.requestStatus == "accepted" && hasNewIncoming) {
                            runCatching { repository.markConversationRead(chat.id) }
                        }
                    }

                    if (chat.requestStatus == "accepted") {
                        runCatching { repository.messageReceipts(chat.id) }.onSuccess { latestReceipts ->
                            messageReceipts = latestReceipts
                            runCatching { repository.saveMessageReceiptsCache(chat.id, latestReceipts) }
                        }
                    }

                    if (
                        refreshReadStatus &&
                        chat.type == "direct" &&
                        chat.requestStatus == "accepted"
                    ) {
                        peerHasReadLatest = runCatching {
                            repository.peerHasReadLatest(chat.id)
                        }.getOrDefault(false)
                    }

                    if (refreshInbox && selected?.id == chat.id) {
                        conversations = repository.inbox()
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Keep cached messages visible. Polling will retry.
                } finally {
                    refreshMutex.unlock()
                }
            }

            // Refresh per-message delivery/read receipts for direct and group chats.
            if (chat.requestStatus == "accepted") {
                launch {
                    while (isActive) {
                        delay(5_000)
                        runCatching { repository.messageReceipts(chat.id) }.onSuccess { latestReceipts ->
                            messageReceipts = latestReceipts
                            runCatching { repository.saveMessageReceiptsCache(chat.id, latestReceipts) }
                        }
                    }
                }
            }

            // Fallback polling: fetch messages every 3 seconds.
            launch {
                while (isActive) {
                    delay(3_000)
                    refreshConversation()
                }
            }

            // Reaction Realtime listener; polling above remains the fallback.
            launch {
                while (isActive) {
                    try {
                        repository.observeConversationReactions(chat.id).collect {
                            if (selected?.id == chat.id) {
                                runCatching { repository.messageReactions(chat.id) }
                                    .onSuccess { latest ->
                                        repository.saveMessageReactionsCache(chat.id, latest)
                                        if (selected?.id == chat.id) messageReactions = latest
                                    }
                            }
                        }
                        delay(1_000)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        delay(3_000)
                    }
                }
            }

            // Realtime listener with automatic reconnection.
            while (isActive) {
                try {
                    repository.observeConversationMessages(chat.id).collect {
                        refreshConversation(
                            refreshInbox = true,
                            refreshReadStatus = true
                        )
                    }

                    // Retry if the Flow completes unexpectedly.
                    delay(1_000)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Polling remains active while Realtime reconnects.
                    delay(3_000)
                }
            }
        }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                if (selectedMessageIds.isNotEmpty()) {
                    val selectedMessages = messages.filter { it.id in selectedMessageIds }
                    ChatMessageSelectionHeader(
                        count = selectedMessageIds.size,
                        canForward = selectedMessages.isNotEmpty() && selectedMessages.none { it.isDeleted },
                        canReply = selectedMessages.size == 1 && !selectedMessages.single().isDeleted,
                        canEdit = selectedMessages.size == 1 && selectedMessages.single().senderId == repository.currentUserId() && !selectedMessages.single().isDeleted,
                        onCancel = { selectedMessageIds = emptySet() },
                        onReply = {
                            selectedMessages.singleOrNull()?.let {
                                replyTarget = it
                                editMessageTarget = null
                                selectedMessageIds = emptySet()
                            }
                        },
                        onEdit = {
                            selectedMessages.singleOrNull()?.let {
                                editMessageTarget = it
                                replyTarget = null
                                messageText = it.body
                                selectedMessageIds = emptySet()
                                messageInputFocusRequester.requestFocus()
                            }
                        },
                        onDelete = { messageDeleteDialogOpen = true },
                        onForward = {
                            scope.launch {
                                forwardBusy = true
                                try {
                                    val linked = if (chatOnline) {
                                        runCatching { repository.linkedContacts() }.getOrElse { repository.cachedContacts() }
                                    } else repository.cachedContacts()
                                    val inbox = if (chatOnline) {
                                        runCatching { repository.inbox() }.getOrElse { repository.cachedInbox() }
                                    } else repository.cachedInbox()
                                    val mergedContacts = linked.associateBy { it.userId }.toMutableMap()
                                    inbox.filter { it.type == "direct" && it.requestStatus == "accepted" && it.peerUserId.isNotBlank() }
                                        .forEach { direct ->
                                            if (direct.peerUserId !in mergedContacts) {
                                                mergedContacts[direct.peerUserId] = ChatLinkedContact(
                                                    userId = direct.peerUserId,
                                                    email = "",
                                                    displayName = direct.title.ifBlank { "Ledger contact" },
                                                    sources = "Chat",
                                                    avatarUrl = profilesByUserId[direct.peerUserId]?.avatarUrl.orEmpty()
                                                )
                                            }
                                        }
                                    val groups = inbox.filter { it.type == "group" && it.requestStatus == "accepted" }
                                    forwardTargets = mergedContacts.values.map {
                                        ChatForwardTarget(
                                            key = "contact:${it.userId}",
                                            title = it.displayName.ifBlank { it.email },
                                            subtitle = it.email.ifBlank { it.sources },
                                            avatarUrl = it.avatarUrl,
                                            isGroup = false,
                                            userId = it.userId
                                        )
                                    } + groups.map {
                                        ChatForwardTarget(
                                            key = "group:${it.id}",
                                            title = it.title,
                                            subtitle = "Group",
                                            avatarUrl = "",
                                            isGroup = true,
                                            conversationId = it.id
                                        )
                                    }
                                    selectedForwardTargetKeys = emptySet()
                                    forwardDialogOpen = true
                                } catch (e: Exception) {
                                    error = e.message ?: "Forward recipients could not be loaded."
                                } finally {
                                    forwardBusy = false
                                }
                            }
                        }
                    )
                } else {
                    ChatConversationHeader(
                        title = chat.title,
                        isGroup = chat.type == "group",
                        canOpenIdentity = chat.type == "direct" || chat.requestStatus == "accepted",
                        isPendingInvitation = chat.type == "group" && chat.requestStatus == "pending",
                        avatarUrl = if (chat.type == "direct") profilesByUserId[chat.peerUserId]?.avatarUrl.orEmpty() else chat.avatarUrl,
                        subtitle = headerSubtitle,
                        isOnline = headerIsOnline,
                        onBack = { closeConversation() },
                        onSearchClick = {
                            messageSearchOpen = !messageSearchOpen
                            if (!messageSearchOpen) messageSearchQuery = ""
                        },
                        messageSearchOpen = messageSearchOpen,
                        messageSearchQuery = messageSearchQuery,
                        onMessageSearchQueryChange = { messageSearchQuery = it },
                        onCloseSearch = {
                            messageSearchOpen = false
                            messageSearchQuery = ""
                        },
                        onMonthClick = { monthPickerOpen = true },
                        monthFilterActive = selectedMessageMonth != null,
                        showRetentionSettings = chat.requestStatus == "accepted",
                        onRetentionClick = {
                            // Open immediately; fetch authoritative settings in the background.
                            retentionSettingsLoaded = false
                            retentionDialogOpen = true
                            scope.launch {
                                retentionLoading = true
                                try {
                                    val settings = repository.disappearingDuration(chat.id)
                                    retentionDuration = settings.first
                                    canChangeRetention = settings.second
                                    retentionSettingsLoaded = true
                                } catch (_: Exception) {
                                    // Passive refresh failure is not a chat action error.
                                } finally {
                                    retentionLoading = false
                                }
                            }
                        },
                        onIdentityClick = {
                            if (chat.type == "direct") {
                                profileName = chat.title
                                profileIsSavedContact = contacts.any { it.userId == chat.peerUserId }
                                peerProfile = null
                                profileOpen = true
                                peerProfileLoading = true
                                scope.launch {
                                    try {
                                        repository.cachedProfile(chat.peerUserId)?.let { peerProfile = it }
                                        if (chatOnline) {
                                            repository.userProfiles(listOf(chat.peerUserId))[chat.peerUserId]?.let { peerProfile = it }
                                            val latestContacts = repository.linkedContacts()
                                            contacts = latestContacts
                                            profileIsSavedContact = latestContacts.any { it.userId == chat.peerUserId }
                                        }
                                    } catch (_: Exception) {
                                        // Preserve cached profile data if the network refresh fails.
                                    } finally {
                                        peerProfileLoading = false
                                    }
                                }
                            } else if (chat.requestStatus == "accepted") {
                                scope.launch {
                                    val cachedDetails = runCatching {
                                        repository.cachedGroupDetails(chat.id)
                                    }.getOrNull()
                                    if (cachedDetails != null) {
                                        groupDetails = cachedDetails
                                        groupEditName = cachedDetails.title.ifBlank { chat.title }
                                        groupManageOpen = true
                                    }

                                    if (!chatOnline) return@launch

                                    try {
                                        val latestDetails = repository.groupDetails(chat.id)
                                        groupDetails = latestDetails
                                        groupEditName = latestDetails.title.ifBlank { chat.title }
                                        groupManageOpen = true
                                    } catch (_: Exception) {
                                        // Keep cached details and the open modal on refresh failure.
                                    }
                                }
                            }
                        }
                    )
                }
            },
            bottomBar = {
                Column {
                    if (chat.requestStatus == "accepted" && !chat.isBlockedByMe && !chat.isBlockedByPeer) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding(),
                            color = Color.White,
                            tonalElevation = 3.dp
                        ) {
                            Column {
                                if (editMessageTarget != null) {
                                    val target = editMessageTarget!!
                                    Row(
                                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f).background(Color(0xFFEAF2FF), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 7.dp)) {
                                            Text("Editing message", style = MaterialTheme.typography.labelSmall, color = Color(0xFF175CD3), fontWeight = FontWeight.SemiBold)
                                            Text(target.body, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Color(0xFF475467))
                                        }
                                        IconButton(onClick = { editMessageTarget = null; messageText = "" }) { Icon(Icons.Outlined.Close, contentDescription = "Cancel edit") }
                                    }
                                } else {
                                    replyTarget?.let { target ->
                                        Row(
                                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f).background(Color(0xFFF2F4F7), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 7.dp)) {
                                                Text("Replying to message", style = MaterialTheme.typography.labelSmall, color = Color(0xFF175CD3), fontWeight = FontWeight.SemiBold)
                                                Text(target.body.ifBlank { target.attachmentName ?: "Attachment" }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Color(0xFF475467))
                                            }
                                            IconButton(onClick = { replyTarget = null }) { Icon(Icons.Outlined.Close, contentDescription = "Cancel reply") }
                                        }
                                    }
                                }
                                Row(
                                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 7.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp)
                            ) {
                                OutlinedTextField(
                                    value = messageText,
                                    onValueChange = { value ->
                                        messageText = value
                                        // Debounce RPCs; the server expires typing rows after 10 seconds.
                                        scope.launch {
                                            delay(350)
                                            if (selected?.id == chat.id && messageText == value) {
                                                runCatching {
                                                    repository.setTyping(chat.id, value.isNotBlank())
                                                }
                                                if (value.isNotBlank()) {
                                                    delay(3_000)
                                                    if (selected?.id == chat.id && messageText == value) {
                                                        runCatching { repository.setTyping(chat.id, false) }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f).height(56.dp).focusRequester(messageInputFocusRequester),
                                    placeholder = { Text(if (editMessageTarget != null) "Edit message…" else "Write a message…") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(22.dp),
                                    trailingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .padding(end = 5.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable(enabled = editMessageTarget == null) {
                                                    timerMinutesDraft = ((messageTimerSeconds ?: 60) / 60)
                                                        .coerceIn(1, 1_440)
                                                    timerPickerOpen = true
                                                }
                                                .padding(horizontal = 7.dp, vertical = 5.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(
                                                    Icons.Outlined.AccessTime,
                                                    contentDescription = if (messageTimerSeconds == null) {
                                                        "Set message timer"
                                                    } else {
                                                        "Message timer: ${chatTimerDurationLabel(messageTimerSeconds!!)}"
                                                    },
                                                    tint = if (messageTimerSeconds != null) Color(0xFF175CD3)
                                                    else Color(0xFF667085),
                                                    modifier = Modifier.size(19.dp)
                                                )
                                                if (messageTimerSeconds != null) {
                                                    Text(
                                                        chatTimerDurationLabel(messageTimerSeconds!!),
                                                        fontSize = 10.sp,
                                                        color = Color(0xFF175CD3),
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        unfocusedContainerColor = Color(0xFFF7F8FA),
                                        focusedContainerColor = Color.White
                                    )
                                )
                                FilledIconButton(
                                    onClick = {
                                        val body = messageText.trim()
                                        scope.launch {
                                            busy = true
                                            try {
                                                val editing = editMessageTarget
                                                if (editing != null) {
                                                    repository.editMessage(chat.id, editing.id, body)
                                                    messages = repository.messages(chat.id)
                                                    editMessageTarget = null
                                                } else {
                                                    val replyingTo = replyTarget
                                                    repository.send(
                                                        chat.id, body, replyingTo?.id, replyingTo?.body,
                                                        timerDurationSeconds = messageTimerSeconds
                                                    ).also {
                                                        // Refresh the queue snapshot after the durable enqueue.
                                                        // This prevents a stale empty snapshot from briefly
                                                        // painting an offline/queued message as Sent (blue).
                                                        unsentMessageIds = repository.unsentMessageIds(chat.id)
                                                    }
                                                    messages = repository.cachedMessages(chat.id)
                                                }
                                                messageText = ""
                                                if (editing == null) messageTimerSeconds = null
                                                replyTarget = null
                                                // Do not keep the Send button disabled while waiting for
                                                // the non-essential typing-status RPC to finish.
                                                scope.launch {
                                                    runCatching { repository.setTyping(chat.id, false) }
                                                }

                                                if (messages.isNotEmpty() && editing == null) {
                                                    messageListState.animateScrollToItem(0)
                                                }
                                                conversations = repository.cachedInbox()
                                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                                throw cancelled
                                            } catch (e: Exception) {
                                                if (selected?.id == chat.id) {
                                                    error = e.message
                                                        ?: if (editMessageTarget != null) {
                                                            "Message could not be edited."
                                                        } else {
                                                            "Message could not be sent."
                                                        }
                                                }
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                    enabled = messageText.isNotBlank() && !busy,
                                    modifier = Modifier.size(50.dp),
                                    shape = CircleShape,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = Color(0xFF175CD3),
                                        contentColor = Color.White,
                                        disabledContainerColor = Color(0xFF175CD3),
                                        disabledContentColor = Color.White
                                    )
                                ) {
                                    if (busy) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(21.dp),
                                            color = Color.White,
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(
                                            if (editMessageTarget != null) Icons.Outlined.Check
                                            else Icons.AutoMirrored.Filled.Send,
                                            contentDescription = if (editMessageTarget != null)
                                                "Save edited message" else "Send message",
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                }
                                }
                            }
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
                error?.takeUnless { it.contains("messaging is unavailable for this conversation", ignoreCase = true) }
                    ?.let { ChatInlineMessage(it, isError = true) }
                if (visibleMessages.isEmpty() && !conversationLoading && chat.requestStatus == "accepted") {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ChatAvatar(
                                chat.title,
                                isGroup = chat.type == "group",
                                size = 68,
                                avatarUrl = if (chat.type == "group") chat.avatarUrl else profilesByUserId[chat.peerUserId]?.avatarUrl.orEmpty()
                            )
                            Text(
                                when {
                                    messageSearchQuery.isNotBlank() -> "No matching messages"
                                    selectedMessageMonth != null -> "No messages in this month"
                                    else -> "Start the conversation"
                                },
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                if (selectedMessageMonth != null) "Choose another month or select All months."
                                else "Send a message to get things moving.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = messageListState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        reverseLayout = true
                    ) {
                        items(visibleMessages.asReversed(), key = { it.id }) { msg ->
                            val mine = msg.senderId == repository.currentUserId()
                            val receipt = if (mine && !msg.isDeleted) messageReceipts[msg.id] else null
                            val receiptBorder = when {
                                receipt?.readByAll == true -> Color(0xFF2EAD68).copy(alpha = 0.68f)
                                receipt?.deliveredToAll == true -> Color(0xFFF2A33A).copy(alpha = 0.72f)
                                mine && !msg.isDeleted && unsentMessageIds?.contains(msg.id) == false ->
                                    Color(0xFF175CD3).copy(alpha = 0.72f)
                                else -> null
                            }
                            val attachmentPath = msg.attachmentPath.orEmpty()
                            val localAttachmentFile = msg.localAttachmentPath?.let { java.io.File(it) }
                                ?.takeIf { it.isFile }
                            val hasAttachment = !msg.isDeleted && (attachmentPath.isNotBlank() || localAttachmentFile != null)
                            val swipeOffset = remember(msg.id) { Animatable(0f) }
                            val hapticFeedback = LocalHapticFeedback.current
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                                if (reactionTarget?.id == msg.id) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                                        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(28.dp),
                                            color = Color.White,
                                            shadowElevation = 8.dp,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE4E7EC))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                listOf("👍", "❤️", "😂", "😮", "😢", "🙏").forEach { emoji ->
                                                    val selectedEmoji = messageReactions.any {
                                                        it.messageId == msg.id &&
                                                            it.userId == repository.currentUserId() &&
                                                            it.emoji == emoji
                                                    }
                                                    Surface(
                                                        modifier = Modifier
                                                            .size(40.dp)
                                                            .clip(CircleShape)
                                                            .clickable(
                                                                enabled = chatOnline && msg.id !in reactingMessageIds
                                                            ) {
                                                                scope.launch {
                                                                    reactingMessageIds = reactingMessageIds + msg.id
                                                                    try {
                                                                        toggleMessageReactionWithCache(chat.id, msg.id, emoji)
                                                                        reactionTarget = null
                                                                        selectedMessageIds = emptySet()
                                                                    } catch (e: Exception) {
                                                                        error = e.message ?: "Reaction could not be updated."
                                                                    } finally {
                                                                        reactingMessageIds = reactingMessageIds - msg.id
                                                                    }
                                                                }
                                                            },
                                                        shape = CircleShape,
                                                        color = if (selectedEmoji) Color(0xFFEAF2FF) else Color.Transparent,
                                                        border = if (selectedEmoji) androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF84ADFF)) else null
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            Text(emoji, fontSize = 24.sp)
                                                        }
                                                    }
                                                }

                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AnimatedVisibility(
                                        visible = swipeOffset.value > 8f,
                                        enter = fadeIn(animationSpec = tween(100)) + scaleIn(animationSpec = tween(100)),
                                        exit = fadeOut(animationSpec = tween(100))
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Outlined.Reply,
                                            contentDescription = "Reply",
                                            tint = Color(0xFF175CD3),
                                            modifier = Modifier.padding(horizontal = 7.dp).size(20.dp)
                                        )
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .offset { IntOffset(swipeOffset.value.roundToInt(), 0) }
                                            .widthIn(min = 112.dp, max = 300.dp)
                                            .combinedClickable(
                                                onClick = {
                                                    if (selectedMessageIds.isNotEmpty()) {
                                                        selectedMessageIds = if (msg.id in selectedMessageIds) selectedMessageIds - msg.id else selectedMessageIds + msg.id
                                                    } else if (reactionTarget != null) {
                                                        reactionTarget = null
                                                    }
                                                },
                                                onLongClick = {
                                                    if (selectedMessageIds.isNotEmpty()) {
                                                        selectedMessageIds = if (msg.id in selectedMessageIds) selectedMessageIds - msg.id else selectedMessageIds + msg.id
                                                        reactionTarget = null
                                                    } else {
                                                        selectedMessageIds = setOf(msg.id)
                                                        reactionTarget = msg.takeIf { !it.isDeleted && chat.requestStatus == "accepted" }
                                                    }
                                                }
                                            )
                                            .pointerInput(msg.id, selectedMessageIds.isEmpty(), msg.isDeleted) {
                                                val replyThreshold = 64.dp.toPx()
                                                val maxSwipe = 88.dp.toPx()
                                                var dragDistance = 0f
                                                var hapticTriggered = false
                                                detectHorizontalDragGestures(
                                                    onHorizontalDrag = { change, dragAmount ->
                                                        if (selectedMessageIds.isEmpty() && !msg.isDeleted && dragAmount > 0f) {
                                                            dragDistance = (dragDistance + dragAmount).coerceIn(0f, maxSwipe)
                                                            scope.launch { swipeOffset.snapTo(dragDistance) }
                                                            if (dragDistance >= replyThreshold && !hapticTriggered) {
                                                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                hapticTriggered = true
                                                            }
                                                        } else if (dragAmount < 0f) {
                                                            dragDistance = (dragDistance + dragAmount).coerceAtLeast(0f)
                                                            scope.launch { swipeOffset.snapTo(dragDistance) }
                                                        }
                                                        change.consume()
                                                    },
                                                    onDragEnd = {
                                                        if (
                                                            dragDistance >= replyThreshold &&
                                                            selectedMessageIds.isEmpty() &&
                                                            !msg.isDeleted
                                                        ) {
                                                            replyTarget = msg
                                                            editMessageTarget = null
                                                        }
                                                        scope.launch {
                                                            swipeOffset.animateTo(
                                                                targetValue = 0f,
                                                                animationSpec = tween(durationMillis = 180)
                                                            )
                                                        }
                                                        dragDistance = 0f
                                                        hapticTriggered = false
                                                    },
                                                    onDragCancel = {
                                                        scope.launch {
                                                            swipeOffset.animateTo(
                                                                targetValue = 0f,
                                                                animationSpec = tween(durationMillis = 180)
                                                            )
                                                        }
                                                        dragDistance = 0f
                                                        hapticTriggered = false
                                                    }
                                                )
                                            },
                                        color = if (msg.id in selectedMessageIds) Color(0xFFEAF2FF) else if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                        shape = if (mine) RoundedCornerShape(20.dp, 20.dp, 5.dp, 20.dp) else RoundedCornerShape(20.dp, 20.dp, 20.dp, 5.dp),
                                        shadowElevation = if (mine) 0.dp else 1.dp,
                                        border = when {
                                            msg.id in selectedMessageIds -> androidx.compose.foundation.BorderStroke(2.dp, Color(0xFF175CD3))
                                            mine && receiptBorder != null -> androidx.compose.foundation.BorderStroke(1.dp, receiptBorder)
                                            mine -> null
                                            else -> androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                                        }
                                    ) {
                                    Column(Modifier.widthIn(max = 300.dp).padding(horizontal = 14.dp, vertical = 10.dp)) {
                                        if (msg.replyToMessageId != null) {
                                            Surface(
                                                modifier = Modifier.fillMaxWidth().clickable {
                                                    val originalIndex = messages.indexOfFirst { it.id == msg.replyToMessageId }
                                                    if (originalIndex >= 0) {
                                                        val reverseIndex = messages.size - 1 - originalIndex
                                                        scope.launch { messageListState.animateScrollToItem(reverseIndex) }
                                                    }
                                                },
                                                color = if (mine) Color(0x1A175CD3) else Color(0xFFF2F4F7),
                                                shape = RoundedCornerShape(9.dp)
                                            ) {
                                                Column(Modifier.padding(horizontal = 9.dp, vertical = 6.dp)) {
                                                    Text("Reply", color = Color(0xFF175CD3), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                                                    Text(msg.replyToBody ?: "Original message is unavailable", maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Color(0xFF475467))
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                        }
                                        if (msg.body.isNotBlank()) {
                                            val sharedItem = if (msg.isDeleted) null else ChatSharedItemCodec.decode(msg.body)
                                            if (sharedItem != null) {
                                                ChatSharedItemCard(sharedItem) {
                                                    if (selectedMessageIds.isEmpty()) onSharedItemClick(sharedItem.itemType, sharedItem.itemId)
                                                }
                                            } else {
                                                Text(
                                                    text = if (msg.isDeleted) "This message was deleted" else msg.body,
                                                    color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                                    fontSize = 16.sp,
                                                    lineHeight = 22.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    fontStyle = if (msg.isDeleted) androidx.compose.ui.text.font.FontStyle.Italic else androidx.compose.ui.text.font.FontStyle.Normal
                                                )
                                            }
                                            if (msg.isEdited && !msg.isDeleted) Text("Edited", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (hasAttachment) {
                                            Spacer(Modifier.height(8.dp))
                                            Surface(
                                                modifier = Modifier.fillMaxWidth().then(if (selectedMessageIds.isEmpty() && !msg.isDeleted) Modifier.clickable {
                                                    scope.launch {
                                                        try {
                                                            val intent = if (localAttachmentFile != null) {
                                                                val localUri = FileProvider.getUriForFile(
                                                                    context,
                                                                    "${context.packageName}.fileprovider",
                                                                    localAttachmentFile
                                                                )
                                                                Intent(Intent.ACTION_VIEW).apply {
                                                                    setDataAndType(localUri, "application/pdf")
                                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                                }
                                                            } else {
                                                                val url = repository.signedPdfUrl(attachmentPath)
                                                                Intent(Intent.ACTION_VIEW).apply {
                                                                    setDataAndType(Uri.parse(url), "application/pdf")
                                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                                }
                                                            }
                                                            context.startActivity(intent)
                                                        } catch (e: Exception) {
                                                            error = e.message ?: "PDF could not be opened."
                                                        }
                                                    }
                                                } else Modifier),
                                                color = if (mine) Color(0x1A175CD3) else Color(0xFFF2F4F7),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Row(
                                                    Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text("PDF", color = Color(0xFFB42318), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                                    Column(Modifier.weight(1f)) {
                                                        Text(
                                                            msg.attachmentName ?: "Party ledger report.pdf",
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                            style = MaterialTheme.typography.bodySmall
                                                        )
                                                        Text(
                                                            if (attachmentPath.isBlank()) "Waiting for internet to send" else "Tap to open",
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            style = MaterialTheme.typography.labelSmall
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(chatMessageClock(msg.createdAt), style = MaterialTheme.typography.labelSmall, color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.End))
                                        if (msg.timerDurationSeconds != null && !msg.isDeleted) {
                                            val expiry = msg.expiresAt
                                            Row(
                                                modifier = Modifier.align(Alignment.End),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Icon(
                                                    Icons.Outlined.AccessTime,
                                                    contentDescription = "Message expiry timer",
                                                    modifier = Modifier.size(11.dp),
                                                    tint = if (mine) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f) else Color(0xFF667085)
                                                )
                                                Text(
                                                    if (expiry != null) chatTimerRemainingLabel(expiry, countdownNowMillis)
                                                    else "Starts when sent",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (mine) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f) else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        val reactionsForMessage = messageReactions.filter { it.messageId == msg.id }
                                        if (!msg.isDeleted && chat.requestStatus == "accepted") {
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                reactionsForMessage.groupBy { it.emoji }.forEach { (emoji, entries) ->
                                                    val reactedByMe = entries.any { it.userId == repository.currentUserId() }
                                                    Surface(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(50))
                                                            .clickable(enabled = chatOnline && msg.id !in reactingMessageIds) {
                                                                scope.launch {
                                                                    reactingMessageIds = reactingMessageIds + msg.id
                                                                    try {
                                                                        toggleMessageReactionWithCache(chat.id, msg.id, emoji)
                                                                    } catch (e: Exception) {
                                                                        error = e.message ?: "Reaction could not be updated."
                                                                    } finally {
                                                                        reactingMessageIds = reactingMessageIds - msg.id
                                                                    }
                                                                }
                                                            },
                                                        color = if (reactedByMe) Color(0xFFEAF2FF) else MaterialTheme.colorScheme.surface,
                                                        shape = RoundedCornerShape(50),
                                                        border = androidx.compose.foundation.BorderStroke(
                                                            1.dp,
                                                            if (reactedByMe) Color(0xFF84ADFF) else MaterialTheme.colorScheme.outlineVariant
                                                        )
                                                    ) {
                                                        Text(
                                                            "$emoji ${entries.size}",
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                            style = MaterialTheme.typography.labelMedium
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (messageDeleteDialogOpen) {
            val chosen = messages.filter { it.id in selectedMessageIds }
            val canDeleteEveryone = chosen.isNotEmpty() &&
                chosen.all { it.senderId == repository.currentUserId() && !it.isDeleted }
            Dialog(
                onDismissRequest = { if (!messageDeleteBusy) messageDeleteDialogOpen = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp),
                    shape = RoundedCornerShape(26.dp),
                    color = Color.White,
                    shadowElevation = 22.dp
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(13.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Surface(shape = CircleShape, color = Color(0xFFFFF1F0), modifier = Modifier.size(46.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.Delete, contentDescription = null, tint = Color(0xFFB42318), modifier = Modifier.size(22.dp))
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Delete ${chosen.size} message${if (chosen.size == 1) "" else "s"}?",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF182230)
                                )
                                Text("Choose where to remove these messages", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                            }
                        }
                        Text(
                            "Delete for me removes the selected messages only from your chat. Delete for everyone removes your messages for all participants.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF475467)
                        )
                        OutlinedButton(
                            enabled = !messageDeleteBusy && chosen.isNotEmpty(),
                            onClick = {
                                scope.launch {
                                    messageDeleteBusy = true
                                    try {
                                        repository.deleteMessagesForMe(chat.id, chosen.map { it.id })
                                        messages = repository.cachedMessages(chat.id)
                                        selectedMessageIds = emptySet()
                                        messageDeleteDialogOpen = false
                                    } catch (e: Exception) {
                                        error = e.message ?: "Messages could not be deleted for you."
                                    } finally { messageDeleteBusy = false }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF344054)),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE4E7EC))
                        ) {
                            Text("Delete for me", fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            enabled = !messageDeleteBusy && canDeleteEveryone,
                            onClick = {
                                scope.launch {
                                    messageDeleteBusy = true
                                    try {
                                        repository.deleteMessagesForEveryone(chat.id, chosen.map { it.id })
                                        messages = repository.messages(chat.id)
                                        selectedMessageIds = emptySet()
                                        messageDeleteDialogOpen = false
                                    } catch (e: Exception) {
                                        error = e.message ?: "Messages could not be deleted for everyone."
                                    } finally { messageDeleteBusy = false }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFB42318),
                                contentColor = Color.White,
                                disabledContainerColor = Color(0xFFF2F4F7),
                                disabledContentColor = Color(0xFF98A2B3)
                            )
                        ) {
                            Text("Delete for everyone", fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(
                            onClick = { messageDeleteDialogOpen = false },
                            enabled = !messageDeleteBusy,
                            modifier = Modifier.align(Alignment.End)
                        ) { Text("Cancel", color = Color(0xFF667085)) }
                    }
                }
            }
        }

        if (forwardDialogOpen) {
            Dialog(onDismissRequest = { if (!forwardBusy) forwardDialogOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    shape = RoundedCornerShape(24.dp),
                    color = Color.White,
                    shadowElevation = 18.dp
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Forward to", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                        Text("${selectedMessageIds.size} selected message(s)", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                        if (forwardTargets.isEmpty()) {
                            Text("No saved Ledger contacts or accepted groups are available.", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF667085))
                        } else {
                            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                items(forwardTargets, key = { it.key }) { target ->
                                    val checked = target.key in selectedForwardTargetKeys
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                                            .background(if (checked) Color(0xFFEAF2FF) else Color(0xFFF8FAFC))
                                            .clickable {
                                                selectedForwardTargetKeys = if (checked) selectedForwardTargetKeys - target.key else selectedForwardTargetKeys + target.key
                                            }.padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ChatAvatar(target.title, isGroup = target.isGroup, size = 40, avatarUrl = target.avatarUrl)
                                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                            Text(target.title, fontWeight = FontWeight.SemiBold, color = Color(0xFF182230), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(target.subtitle, style = MaterialTheme.typography.labelSmall, color = Color(0xFF667085), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Checkbox(checked = checked, onCheckedChange = {
                                            selectedForwardTargetKeys = if (it) selectedForwardTargetKeys + target.key else selectedForwardTargetKeys - target.key
                                        })
                                    }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { forwardDialogOpen = false }, enabled = !forwardBusy) { Text("Cancel") }
                            Button(
                                enabled = selectedForwardTargetKeys.isNotEmpty() && !forwardBusy,
                                onClick = {
                                    val destinations = forwardTargets.filter { it.key in selectedForwardTargetKeys }
                                    val sourceMessages = messages.filter { it.id in selectedMessageIds }
                                    scope.launch {
                                        forwardBusy = true
                                        try {
                                            destinations.forEach { destination ->
                                                val destinationId = if (destination.isGroup) destination.conversationId
                                                    else repository.openDirect(destination.userId).id
                                                repository.forwardMessages(chat.id, destinationId, sourceMessages)
                                            }
                                            forwardDialogOpen = false
                                            selectedMessageIds = emptySet()
                                            conversations = repository.cachedInbox()
                                        } catch (e: Exception) {
                                            error = e.message ?: "Messages could not be forwarded."
                                        } finally { forwardBusy = false }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp)
                            ) { Text(if (forwardBusy) "Forwarding…" else "Forward") }
                        }
                    }
                }
            }
        }

        if (groupManageOpen && groupDetails != null) {
            val details = groupDetails!!
            Dialog(onDismissRequest = { groupManageOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(0.dp),
                    color = Color.White,
                    shadowElevation = 0.dp
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { groupManageOpen = false }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = Color(0xFF344054))
                            }
                            ChatAvatar(details.title, isGroup = true, size = 46, avatarUrl = details.avatarUrl)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text("Group settings", fontWeight = FontWeight.Bold, color = Color(0xFF182230), style = MaterialTheme.typography.titleLarge)
                                Text(details.title, color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        HorizontalDivider(color = Color(0xFFEAECF0))
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ChatAvatar(details.title, isGroup = true, size = 112, avatarUrl = details.avatarUrl)
                                if (details.isOwner) {
                                    Button(onClick = { groupAvatarPicker.launch("image/*") }, enabled = !groupAvatarUploading && !busy) {
                                        Text(when {
                                            groupAvatarUploading -> "Uploading…"
                                            details.avatarUrl.isBlank() -> "Add group photo"
                                            else -> "Change group photo"
                                        })
                                    }
                                    if (details.avatarUrl.isNotBlank()) {
                                        TextButton(onClick = {
                                            scope.launch {
                                                groupAvatarUploading = true
                                                error = null
                                                try {
                                                    repository.removeGroupAvatar(details.conversationId)
                                                    groupDetails = groupDetails?.copy(avatarUrl = "")
                                                    conversations = conversations.map { item ->
                                                        if (item.id == details.conversationId) item.copy(avatarUrl = "") else item
                                                    }
                                                    selected = selected?.takeIf { it.id == details.conversationId }?.copy(avatarUrl = "")
                                                        ?: selected
                                                    val latestInbox = repository.inbox()
                                                    conversations = latestInbox
                                                    selected = latestInbox.firstOrNull { it.id == details.conversationId }
                                                } catch (e: Exception) {
                                                    error = e.message ?: "Group photo could not be removed."
                                                } finally {
                                                    groupAvatarUploading = false
                                                }
                                            }
                                        }, enabled = !groupAvatarUploading) {
                                            Text("Remove photo", color = Color(0xFFB42318))
                                        }
                                    }
                                } else {
                                    Text("Group photo", color = Color(0xFF667085), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            if (details.isOwner) {
                            OutlinedTextField(
                                value = groupEditName,
                                onValueChange = { groupEditName = it },
                                label = { Text("Group name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            )
                            Button(
                                enabled = groupEditName.isNotBlank() && groupEditName.trim() != details.title && !busy,
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        try {
                                            repository.renameGroup(chat.id, groupEditName)
                                            val updated = repository.inbox()
                                            conversations = updated
                                            selected = updated.firstOrNull { it.id == chat.id }
                                            groupDetails = repository.groupDetails(chat.id)
                                            groupEditName = groupDetails?.title ?: groupEditName
                                        } catch (e: Exception) { error = e.message ?: "Group name could not be updated." }
                                        finally { busy = false }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text(if (busy) "Saving…" else "Save group name") }
                        } else {
                            Text(details.title, fontWeight = FontWeight.SemiBold, color = Color(0xFF182230), style = MaterialTheme.typography.titleMedium)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Members (${details.members.size})", fontWeight = FontWeight.SemiBold, color = Color(0xFF182230), modifier = Modifier.weight(1f))
                            if (details.isOwner) {
                                OutlinedButton(onClick = { error = null; manageSearchEmail = ""; manageSearchResults = emptyList(); manageSearchChecked = false; groupAddMembersOpen = true }, shape = RoundedCornerShape(13.dp)) {
                                    Icon(Icons.Outlined.GroupAdd, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Add members")
                                }
                            }
                        }
                        LazyColumn(Modifier.heightIn(max = 250.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(details.members, key = { it.userId }) { member ->
                                Surface(color = Color(0xFFF8FAFC), shape = RoundedCornerShape(14.dp)) {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        ChatAvatar(member.displayName.ifBlank { member.email }, size = 38, avatarUrl = member.avatarUrl)
                                        Column(Modifier.weight(1f).padding(start = 9.dp)) {
                                            Text(member.displayName.ifBlank { member.email }, fontWeight = FontWeight.SemiBold, color = Color(0xFF182230), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (member.isOwner) "Owner" else if (member.status == "pending") "Invitation pending" else "Member", color = Color(0xFF667085), style = MaterialTheme.typography.labelSmall)
                                        }
                                        if (details.isOwner && member.userId != details.currentUserId) {
                                            if (member.status == "accepted") {
                                                IconButton(onClick = { transferTarget = ChatPerson(member.userId, member.email, member.displayName) }) {
                                                    Icon(Icons.Outlined.SwapHoriz, contentDescription = "Transfer ownership", tint = Color(0xFF475467))
                                                }
                                            }
                                            IconButton(onClick = { removeMemberTarget = member }) {
                                                Icon(Icons.Outlined.Delete, contentDescription = "Remove member", tint = Color(0xFFB42318))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        error?.let { Text(it, color = Color(0xFFB42318), style = MaterialTheme.typography.bodySmall) }
                        if (details.isOwner) {
                            OutlinedButton(onClick = { confirmDeleteGroup = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFB42318))) {
                                Icon(Icons.Outlined.Delete, contentDescription = null)
                                Spacer(Modifier.width(7.dp))
                                Text("Delete group")
                            }
                        } else {
                            OutlinedButton(onClick = { confirmLeaveGroup = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text("Leave group") }
                        }
                        }
                    }
                }
            }
        }

        if (groupAddMembersOpen && groupDetails != null) {
            Dialog(onDismissRequest = { groupAddMembersOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp), shape = RoundedCornerShape(26.dp), color = Color.White, shadowElevation = 18.dp) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Add group members", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                        Text("Find an existing Ledger account by its exact email. The person will receive a group invitation.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                        OutlinedTextField(value = manageSearchEmail, onValueChange = { manageSearchEmail = it.trim(); manageSearchResults = emptyList(); manageSearchChecked = false }, label = { Text("Gmail / Email address") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                        Button(enabled = Patterns.EMAIL_ADDRESS.matcher(manageSearchEmail.trim()).matches() && !busy, onClick = {
                            scope.launch {
                                busy = true
                                try { manageSearchResults = repository.searchUsers(manageSearchEmail); manageSearchChecked = true }
                                catch (e: Exception) { error = e.message ?: "Account search failed." }
                                finally { busy = false }
                            }
                        }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text(if (busy) "Checking…" else "Find account") }
                        manageSearchResults.filter { candidate -> groupDetails?.members?.none { it.userId == candidate.userId } == true }.forEach { person ->
                            Surface(color = Color(0xFFF7F9FC), shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
                                    ChatAvatar(person.displayName.ifBlank { person.email }, size = 40, avatarUrl = person.avatarUrl)
                                    Column(Modifier.weight(1f).padding(start = 9.dp)) {
                                        Text(person.displayName.ifBlank { person.email }, fontWeight = FontWeight.SemiBold, color = Color(0xFF182230))
                                        Text(person.email, style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                                    }
                                    TextButton(onClick = {
                                        scope.launch {
                                            busy = true
                                            try {
                                                repository.addGroupMembers(chat.id, listOf(person.userId))
                                                groupDetails = repository.groupDetails(chat.id)
                                                manageSearchResults = emptyList()
                                                manageSearchEmail = ""
                                                manageSearchChecked = false
                                                error = null
                                                groupAddMembersOpen = false
                                                refresh()
                                            } catch (e: Exception) { error = e.message ?: "Invitation could not be sent." }
                                            finally { busy = false }
                                        }
                                    }, enabled = !busy) { Text("Invite") }
                                }
                            }
                        }
                        if (manageSearchChecked && manageSearchResults.isEmpty()) {
                            Text("No existing Ledger account was found for this email.", color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                        } else if (manageSearchEmail.isNotBlank() && !Patterns.EMAIL_ADDRESS.matcher(manageSearchEmail.trim()).matches()) {
                            Text("Enter a valid email address.", color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                        }
                        error?.let { Text(it, color = Color(0xFFB42318), style = MaterialTheme.typography.bodySmall) }
                        TextButton(onClick = { groupAddMembersOpen = false }, modifier = Modifier.align(Alignment.End)) { Text("Close") }
                    }
                }
            }
        }
        if (removeMemberTarget != null) {
            val member = removeMemberTarget!!
            Dialog(onDismissRequest = { removeMemberTarget = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp),
                    shape = RoundedCornerShape(26.dp),
                    color = Color.White,
                    shadowElevation = 20.dp
                ) {
                    Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Remove member?", color = Color(0xFF182230), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                        Text("${member.displayName.ifBlank { member.email }} will be removed from this group.", color = Color(0xFF667085), style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { removeMemberTarget = null }) { Text("Cancel", color = Color(0xFF475467)) }
                            Button(
                                onClick = {
                                    removeMemberTarget = null
                                    scope.launch {
                                        try {
                                            repository.removeGroupMember(chat.id, member.userId)
                                            groupDetails = repository.groupDetails(chat.id)
                                            refresh()
                                        } catch (e: Exception) { error = e.message ?: "Member could not be removed." }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318)),
                                shape = RoundedCornerShape(13.dp)
                            ) { Text("Remove") }
                        }
                    }
                }
            }
        }

        if (transferTarget != null) {
            val target = transferTarget!!
            Dialog(onDismissRequest = { transferTarget = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp), shape = RoundedCornerShape(26.dp), color = Color.White, shadowElevation = 20.dp) {
                    Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Transfer group ownership?", color = Color(0xFF182230), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                        Text("${target.displayName.ifBlank { target.email }} will become the group owner. You will remain a member.", color = Color(0xFF667085), style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { transferTarget = null }) { Text("Cancel", color = Color(0xFF475467)) }
                            Button(onClick = {
                                transferTarget = null
                                scope.launch { try { repository.transferGroupOwnership(chat.id, target.userId); groupDetails = repository.groupDetails(chat.id); refresh() } catch (e: Exception) { error = e.message } }
                            }, shape = RoundedCornerShape(13.dp)) { Text("Transfer") }
                        }
                    }
                }
            }
        }
        if (confirmDeleteGroup) {
            Dialog(onDismissRequest = { confirmDeleteGroup = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp), shape = RoundedCornerShape(26.dp), color = Color.White, shadowElevation = 20.dp) {
                    Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Delete group?", color = Color(0xFF182230), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                        Text("This permanently deletes the group and its messages for every member. This cannot be undone.", color = Color(0xFF667085), style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { confirmDeleteGroup = false }) { Text("Cancel", color = Color(0xFF475467)) }
                            Button(onClick = {
                                confirmDeleteGroup = false
                                scope.launch {
                                    try {
                                        repository.deleteGroup(chat.id)
                                        groupManageOpen = false
                                        groupDetails = null
                                        selected = null
                                        messages = emptyList()
                                        refresh()
                                    } catch (e: Exception) { error = e.message ?: "Group could not be deleted." }
                                }
                            }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318)), shape = RoundedCornerShape(13.dp)) { Text("Delete group") }
                        }
                    }
                }
            }
        }
        if (confirmLeaveGroup) {
            Dialog(onDismissRequest = { confirmLeaveGroup = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 26.dp), shape = RoundedCornerShape(26.dp), color = Color.White, shadowElevation = 20.dp) {
                    Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Leave group?", color = Color(0xFF182230), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                        Text("You will no longer see this group or its messages.", color = Color(0xFF667085), style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { confirmLeaveGroup = false }) { Text("Cancel", color = Color(0xFF475467)) }
                            Button(onClick = {
                                confirmLeaveGroup = false
                                scope.launch { try { repository.leaveGroup(chat.id); groupManageOpen = false; selected = null; messages = emptyList(); refresh() } catch (e: Exception) { error = e.message } }
                            }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318)), shape = RoundedCornerShape(13.dp)) { Text("Leave group") }
                        }
                    }
                }
            }
        }
        if (profileOpen && chat.type == "direct") {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = Color(0xFFF4F7FB),
                topBar = {
                    Surface(
                        modifier = Modifier.fillMaxWidth().statusBarsPadding(),
                        color = Color.White,
                        shadowElevation = 2.dp
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { profileOpen = false }, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                            }
                            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                                Text("Contact Profile", fontWeight = FontWeight.Bold, color = Color(0xFF182230), style = MaterialTheme.typography.titleLarge)
                                Text("Contact details and chat controls", color = Color(0xFF667085), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            ) { profilePadding ->
                Column(
                    Modifier.fillMaxSize().padding(profilePadding).verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(26.dp),
                        color = Color.White,
                        shadowElevation = 2.dp
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(contentAlignment = Alignment.BottomEnd) {
                                ChatProfileAvatar(peerProfile?.avatarUrl.orEmpty(), chat.title, 116)
                                Surface(shape = CircleShape, color = Color(0xFFEAF2FF), modifier = Modifier.size(30.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Outlined.PersonOutline, contentDescription = null, tint = Color(0xFF175CD3), modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                            Text(peerProfile?.name?.ifBlank { chat.title } ?: chat.title, fontWeight = FontWeight.Bold, color = Color(0xFF182230), style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (peerProfile?.name.orEmpty().isNotBlank() && peerProfile?.name != chat.title) {
                                Text("Saved as: ${chat.title}", color = Color(0xFF667085), style = MaterialTheme.typography.labelSmall)
                            }
                            Text(peerProfile?.email.orEmpty(), color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                            if (peerProfileLoading) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                            if (peerProfile?.status.orEmpty().isNotBlank()) {
                                Surface(shape = RoundedCornerShape(50), color = Color(0xFFEAF7EF)) {
                                    Text(peerProfile?.status.orEmpty(), modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = Color(0xFF16803D), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            if (peerProfile?.about.orEmpty().isNotBlank()) {
                                Text(peerProfile?.about.orEmpty(), color = Color(0xFF475467), style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                            Text("LEDGER CONTACT", color = Color(0xFF98A2B3), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        color = Color.White
                    ) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Contact details", color = Color(0xFF182230), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(
                                value = profileName,
                                onValueChange = { profileName = it },
                                label = { Text("Contact name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            )
                            Text("Chat category", style = MaterialTheme.typography.labelMedium, color = Color(0xFF667085))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("personal", "work").forEach { category ->
                                    FilterChip(
                                        selected = chat.category == category,
                                        onClick = {
                                            scope.launch {
                                                try {
                                                    repository.setCategory(chat.id, category)
                                                    val updated = repository.inbox()
                                                    conversations = updated
                                                    selected = updated.firstOrNull { it.id == chat.id } ?: chat.copy(category = category)
                                                } catch (e: Exception) { error = e.message ?: "Unable to update category." }
                                            }
                                        },
                                        label = { Text(category.replaceFirstChar { it.uppercase() }) }
                                    )
                                }
                            }
                            if (chat.isBlockedByMe) {
                                Text("This contact is blocked by you.", color = Color(0xFFB42318), style = MaterialTheme.typography.bodySmall)
                            } else if (chat.isBlockedByPeer) {
                                Text("This contact has blocked you.", color = Color(0xFFB42318), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    profileSaving = true
                                    try {
                                        if (chat.peerUserId.isBlank()) throw IllegalStateException("Contact details are unavailable. Refresh the inbox.")
                                        repository.setContactName(chat.peerUserId, profileName)
                                        val updated = repository.inbox()
                                        conversations = updated
                                        selected = updated.firstOrNull { it.id == chat.id } ?: chat
                                    } catch (e: Exception) { error = e.message ?: "Name could not be saved." }
                                    finally { profileSaving = false }
                                }
                            },
                            enabled = !profileSaving && profileName.isNotBlank() && profileName.length <= 60,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text(if (profileSaving) "Updating…" else "Update Name") }

                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    profileContactSaving = true
                                    try {
                                        if (chat.peerUserId.isBlank()) {
                                            throw IllegalStateException("Contact details are unavailable. Refresh the inbox.")
                                        }
                                        if (profileIsSavedContact) {
                                            repository.removeSavedContact(chat.peerUserId)
                                        } else {
                                            repository.saveContact(chat.peerUserId, profileName)
                                        }
                                        val latestContacts = repository.linkedContacts()
                                        contacts = latestContacts
                                        profileIsSavedContact = latestContacts.any { it.userId == chat.peerUserId }
                                        contactsError = null
                                    } catch (e: Exception) {
                                        error = e.message ?: "Contact action could not be completed."
                                    } finally {
                                        profileContactSaving = false
                                    }
                                }
                            },
                            enabled = !profileSaving && !profileContactSaving
                                && profileName.isNotBlank() && profileName.length <= 60,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (profileIsSavedContact) Color(0xFFB42318) else Color(0xFF175CD3)
                            )
                        ) {
                            Text(
                                when {
                                    profileContactSaving -> if (profileIsSavedContact) "Deleting…" else "Saving…"
                                    profileIsSavedContact -> "Delete Contact"
                                    else -> "Save Contact"
                                }
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { confirmClearChat = true },
                            enabled = !profileSaving && chat.requestStatus == "accepted",
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Clear chat")
                        }
                        Button(
                            onClick = { confirmDeleteChat = true },
                            enabled = !profileSaving && chat.requestStatus == "accepted",
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318))
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Delete chat")
                        }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    profileSaving = true
                                    try {
                                        if (chat.peerUserId.isBlank()) throw IllegalStateException("Contact details are unavailable. Refresh the inbox.")
                                        else if (chat.isBlockedByMe) repository.unblockUser(chat.peerUserId)
                                        else repository.blockConversation(chat.id)
                                        val updated = repository.inbox()
                                        conversations = updated
                                        selected = updated.firstOrNull { it.id == chat.id } ?: chat.copy(isBlockedByMe = !chat.isBlockedByMe)
                                    } catch (e: Exception) { error = e.message ?: "Block status could not be updated." }
                                    finally { profileSaving = false }
                                }
                            },
                            enabled = !profileSaving,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (chat.isBlockedByMe) Color(0xFF16803D) else Color(0xFFB42318))
                        ) { Text(if (chat.isBlockedByMe) "Unblock" else "Block") }
                    }
                    error?.let { ChatInlineMessage(it, isError = true) }
                    Spacer(Modifier.height(18.dp))
                }
            }
        }
        if (confirmClearChat) {
            Dialog(
                onDismissRequest = { if (!profileSaving) confirmClearChat = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                    shape = RoundedCornerShape(26.dp),
                    color = Color.White,
                    shadowElevation = 22.dp
                ) {
                    Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Surface(shape = CircleShape, color = Color(0xFFFFF7E6), modifier = Modifier.size(46.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.Delete, contentDescription = null, tint = Color(0xFFB7791F), modifier = Modifier.size(22.dp))
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text("Clear this chat?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                                Text("Only your chat history will be cleared", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                            }
                        }
                        Text(
                            "Messages will be cleared from your account only. The other participant will still see their chat history.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF475467)
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { confirmClearChat = false }, enabled = !profileSaving,
                                modifier = Modifier.weight(1f), shape = RoundedCornerShape(13.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF344054)),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE4E7EC))
                            ) { Text("Cancel", fontWeight = FontWeight.SemiBold) }
                            Button(
                                onClick = {
                                    confirmClearChat = false
                                    scope.launch {
                                        profileSaving = true
                                        try {
                                            repository.clearChat(chat.id)
                                            messages = emptyList()
                                            messageReceipts = emptyMap()
                                            conversations = repository.inbox()
                                            profileOpen = false
                                        } catch (e: Exception) { error = e.message ?: "Chat could not be cleared." }
                                        finally { profileSaving = false }
                                    }
                                }, enabled = !profileSaving,
                                modifier = Modifier.weight(1f), shape = RoundedCornerShape(13.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB7791F), contentColor = Color.White)
                            ) { Text(if (profileSaving) "Clearing…" else "Clear chat", fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            }
        }
        if (confirmDeleteChat) {
            Dialog(
                onDismissRequest = { if (!profileSaving) confirmDeleteChat = false },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                    shape = RoundedCornerShape(26.dp),
                    color = Color.White,
                    shadowElevation = 22.dp
                ) {
                    Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Surface(shape = CircleShape, color = Color(0xFFFFF1F0), modifier = Modifier.size(46.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.Delete, contentDescription = null, tint = Color(0xFFB42318), modifier = Modifier.size(22.dp))
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text("Delete chat?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                                Text("Remove this conversation from your Chat list", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                            }
                        }
                        Text(
                            "This clears your chat history and removes the conversation from the Chat section. The contact will remain in Contacts, and the other person’s history will not be deleted.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF475467)
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { confirmDeleteChat = false }, enabled = !profileSaving,
                                modifier = Modifier.weight(1f), shape = RoundedCornerShape(13.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF344054)),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE4E7EC))
                            ) { Text("Cancel", fontWeight = FontWeight.SemiBold) }
                            Button(
                                onClick = {
                                    confirmDeleteChat = false
                                    scope.launch {
                                        profileSaving = true
                                        try {
                                            repository.deleteChat(chat.id)
                                            messages = emptyList()
                                            messageReceipts = emptyMap()
                                            profileOpen = false
                                            closeConversation()
                                        } catch (e: Exception) { error = e.message ?: "Chat could not be deleted." }
                                        finally { profileSaving = false }
                                    }
                                }, enabled = !profileSaving,
                                modifier = Modifier.weight(1f), shape = RoundedCornerShape(13.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB42318), contentColor = Color.White)
                            ) { Text(if (profileSaving) "Deleting…" else "Delete chat", fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            }
        }
        return
    }

    val filtered = conversations.filter { c ->
        val matchesSearch = inboxSearch.isBlank() || c.title.contains(inboxSearch, ignoreCase = true) || c.lastMessage.contains(inboxSearch, ignoreCase = true)
        matchesSearch && when (tab) {
            "Groups" -> c.type == "group"
            "Work" -> c.type == "direct" && c.category.equals("work", ignoreCase = true)
            "Personal" -> c.type == "direct" && !c.category.equals("work", ignoreCase = true)
            else -> true
        }
    }
    val selectedConversations = conversations.filter { it.id in selectedConversationIds }
    val hasSelection = selectedConversationIds.isNotEmpty()
    val bulkDeleteEnabled = selectedConversations.isNotEmpty() && selectedConversations.all { it.type == "direct" }

    fun toggleConversationSelection(conversationId: String) {
        selectedConversationIds = if (conversationId in selectedConversationIds) {
            selectedConversationIds - conversationId
        } else {
            selectedConversationIds + conversationId
        }
    }

    BackHandler(enabled = hasSelection && !contactsOpen && selected == null) {
        selectedConversationIds = emptySet()
        bulkActionMenuOpen = false
    }

    ModalNavigationDrawer(
        drawerState = chatDrawerState,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.width(316.dp),
                drawerContainerColor = Color.White,
                drawerContentColor = Color(0xFF182230)
            ) {
                Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 18.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                            .clickable {
                                scope.launch { chatDrawerState.close() }
                                scope.launch {
                                    runCatching { repository.myProfile() }.onSuccess { profile ->
                                        myProfile = profile
                                        myProfileName = profile.name
                                        myProfileStatus = profile.status
                                        myProfileAbout = profile.about
                                        myProfileAvatar = profile.avatarUrl
                                    }.onFailure { error = it.message ?: "Profile could not be loaded." }
                                    myProfileOpen = true
                                }
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ChatProfileAvatar(myProfileAvatar, myProfileName.ifBlank { "Ledger user" }, 54)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(myProfileName.ifBlank { myProfile?.email?.substringBefore('@') ?: "Your profile" }, fontWeight = FontWeight.Bold, color = Color(0xFF182230), maxLines = 1)
                            Text(myProfileStatus.ifBlank { "Set your status" }, color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            Text("View and edit profile", color = Color(0xFF175CD3), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Color(0xFFEAECF0))
                    Text("CHATS", modifier = Modifier.padding(start = 12.dp, bottom = 8.dp), color = Color(0xFF98A2B3), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    NavigationDrawerItem(
                        modifier = Modifier.height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("All conversations", fontSize = 13.sp, fontWeight = if (tab == "All") FontWeight.SemiBold else FontWeight.Medium) }, selected = tab == "All",
                        onClick = { tab = "All"; scope.launch { chatDrawerState.close() } },
                        icon = { Icon(Icons.Outlined.ChatBubbleOutline, null, modifier = Modifier.size(18.dp)) },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent, selectedContainerColor = Color(0xFFEAF2FF), selectedTextColor = Color(0xFF175CD3), selectedIconColor = Color(0xFF175CD3))
                    )
                    NavigationDrawerItem(
                        modifier = Modifier.height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("Groups", fontSize = 13.sp, fontWeight = if (tab == "Groups") FontWeight.SemiBold else FontWeight.Medium) }, selected = tab == "Groups",
                        onClick = { tab = "Groups"; scope.launch { chatDrawerState.close() } },
                        icon = { Icon(Icons.Outlined.Groups, null, modifier = Modifier.size(18.dp)) },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent, selectedContainerColor = Color(0xFFEAF2FF), selectedTextColor = Color(0xFF175CD3), selectedIconColor = Color(0xFF175CD3))
                    )
                    NavigationDrawerItem(
                        modifier = Modifier.height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("Work", fontSize = 13.sp, fontWeight = if (tab == "Work") FontWeight.SemiBold else FontWeight.Medium) }, selected = tab == "Work",
                        onClick = { tab = "Work"; scope.launch { chatDrawerState.close() } },
                        icon = { Icon(Icons.Outlined.WorkOutline, null, modifier = Modifier.size(18.dp)) },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent, selectedContainerColor = Color(0xFFEAF2FF), selectedTextColor = Color(0xFF175CD3), selectedIconColor = Color(0xFF175CD3))
                    )
                    NavigationDrawerItem(
                        modifier = Modifier.height(42.dp),
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("Personal", fontSize = 13.sp, fontWeight = if (tab == "Personal") FontWeight.SemiBold else FontWeight.Medium) }, selected = tab == "Personal",
                        onClick = { tab = "Personal"; scope.launch { chatDrawerState.close() } },
                        icon = { Icon(Icons.Outlined.PersonOutline, null, modifier = Modifier.size(18.dp)) },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent, selectedContainerColor = Color(0xFFEAF2FF), selectedTextColor = Color(0xFF175CD3), selectedIconColor = Color(0xFF175CD3))
                    )
                    HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color(0xFFEAECF0))
                    NavigationDrawerItem(
                        label = { Text("Contacts") }, selected = contactsOpen,
                        onClick = { contactsOpen = true; scope.launch { chatDrawerState.close() } },
                        icon = { Icon(Icons.Outlined.PersonOutline, null) },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent)
                    )
                    NavigationDrawerItem(
                        label = { Text("Create a group") }, selected = false,
                        onClick = { groupOpen = true; scope.launch { chatDrawerState.close() } },
                        icon = { Icon(Icons.Outlined.GroupAdd, null) },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent)
                    )
                    NavigationDrawerItem(
                        label = { Text("Refresh conversations") }, selected = false,
                        onClick = { refresh(); scope.launch { chatDrawerState.close() } },
                        icon = { Icon(Icons.Outlined.Refresh, null) },
                        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent)
                    )
                    Spacer(Modifier.weight(1f))
                    if (!chatLedgerAccountOnline && !chatLedgerAccountChecking) {
                    NavigationDrawerItem(
                        modifier = Modifier.height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("Sign in", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
                        selected = false,
                        onClick = {
                            scope.launch { chatDrawerState.close() }
                            onProfileClick()
                        },
                        icon = { Icon(Icons.Outlined.PersonOutline, contentDescription = null, modifier = Modifier.size(19.dp)) },
                        colors = NavigationDrawerItemDefaults.colors(
                            unselectedContainerColor = Color(0xFFEAF2FF),
                            unselectedTextColor = Color(0xFF175CD3),
                            unselectedIconColor = Color(0xFF175CD3)
                        )
                    )
                    }
                }
            }
        }
    ) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (contactsOpen) {
                Surface(Modifier.fillMaxWidth().statusBarsPadding(), color = Color.Transparent) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { contactsOpen = false }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                        Text(
                            if (selectedContactIds.isNotEmpty()) "${selectedContactIds.size} selected" else "Contacts",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF182230)
                        )
                        Spacer(Modifier.weight(1f))
                        if (selectedContactIds.isNotEmpty()) {
                            IconButton(
                                onClick = { confirmDeleteSelectedContacts = true },
                                enabled = !deletingSelectedContacts
                            ) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Remove selected saved contacts", tint = Color(0xFFB42318))
                            }
                            IconButton(onClick = { selectedContactIds = emptySet() }, enabled = !deletingSelectedContacts) {
                                Icon(Icons.Outlined.Close, contentDescription = "Cancel selection")
                            }
                        } else {
                            IconButton(onClick = { loadContacts() }) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh contacts")
                            }
                        }
                    }
                }
            } else {
                ChatHeader(
                    searchValue = inboxSearch,
                    onSearchChange = { inboxSearch = it },
                    onMenuClick = { scope.launch { chatDrawerState.open() } },
                    selectionCount = selectedConversationIds.size,
                    onClearSelection = { selectedConversationIds = emptySet(); bulkActionMenuOpen = false },
                    onBulkDeleteClick = { bulkActionMenuOpen = true },
                    showSelectionEdit = selectedConversationIds.size == 1,
                    onSelectionEditClick = {
                        val item = conversations.firstOrNull { it.id in selectedConversationIds }
                        if (item != null) {
                            selectedConversationIds = emptySet()
                            selected = item
                            if (item.type == "direct") {
                                profileName = item.title
                                profileIsSavedContact = contacts.any { it.userId == item.peerUserId }
                                peerProfile = null
                                profileOpen = true
                                peerProfileLoading = true
                                scope.launch {
                                    try {
                                        repository.cachedProfile(item.peerUserId)?.let { peerProfile = it }
                                        if (chatOnline) {
                                            repository.userProfiles(listOf(item.peerUserId))[item.peerUserId]?.let { peerProfile = it }
                                            val latestContacts = repository.linkedContacts()
                                            contacts = latestContacts
                                            profileIsSavedContact = latestContacts.any { it.userId == item.peerUserId }
                                        }
                                    } catch (_: Exception) {
                                        // Preserve cached profile data if the network refresh fails.
                                    } finally {
                                        peerProfileLoading = false
                                    }
                                }
                            } else {
                                groupEditName = item.title
                                scope.launch {
                                    try { groupDetails = repository.groupDetails(item.id); groupManageOpen = true }
                                    catch (e: Exception) { error = e.message ?: "Unable to load group details." }
                                }
                            }
                        }
                    },
                    isLedgerOnline = chatLedgerAccountOnline,
                    isOnlineChecking = chatLedgerAccountChecking,
                    onCheckOnlineClick = { checkLedgerOnlineConnection() },
                    showRetry = chatOnlineRetry && chatLedgerAccountOnline
                )
            }
        },
        bottomBar = {
            LedgerBottomNavigation(
                selectedTab = "chat",
                isPremium = isPremium,
                onPartiesClick = onBack,
                onExpensesClick = onExpensesClick,
                onGroupSharingClick = onGroupSharingClick,
                onCalculateClick = onCalculateClick,
                onWriteClick = onWriteClick,
                onSalesClick = onSalesClick,
                onPlayClick = onPlayClick,
                onChatClick = {},
                onFeatureClick = onFeatureClick,
                onLedgerClick = onLedgerClick,
                onBusinessClick = onBusinessClick,
                onPropertyClick = onPropertyClick,
                onReadClick = onReadClick
            )
        },
        floatingActionButton = {
            if (!contactsOpen) {
                Surface(
                    modifier = Modifier.size(58.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { contactsOpen = true },
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xFFFFC247),
                    shadowElevation = 7.dp
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.PersonAdd, contentDescription = "Contacts", tint = Color(0xFF302000), modifier = Modifier.size(25.dp))
                    }
                }
            }
        }
    ) { padding ->
        if (contactsOpen) {
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { searchOpen = true }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Outlined.PersonAdd, contentDescription = null)
                        Spacer(Modifier.width(7.dp))
                        Text("Add People")
                    }
                    OutlinedButton(onClick = { groupOpen = true }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Outlined.GroupAdd, contentDescription = null)
                        Spacer(Modifier.width(7.dp))
                        Text("Group")
                    }
                }
                contactsError?.let { ChatInlineMessage(it, isError = true) }
                when {
                    contactsLoading && contacts.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    contacts.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(28.dp)) {
                            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(72.dp)) {
                                Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.PersonOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp)) }
                            }
                            Text("No contacts yet", style = MaterialTheme.typography.titleMedium)
                            Text("Add a Ledger account or connect people through Expense Groups, Attendance, Supplier or Online Party.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(contacts, key = { it.userId }) { contact ->
                            val isContactSelected = contact.userId in selectedContactIds
                            Surface(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(17.dp))
                                    .combinedClickable(
                                        onClick = {
                                            if (selectedContactIds.isNotEmpty()) {
                                                selectedContactIds = if (isContactSelected) selectedContactIds - contact.userId else selectedContactIds + contact.userId
                                            } else {
                                                scope.launch {
                                                    busy = true
                                                    try {
                                                        val existing = conversations.firstOrNull { it.type == "direct" && it.peerUserId == contact.userId && it.requestStatus == "accepted" }
                                                        val item = existing ?: repository.openDirectCachedFirst(contact.userId)
                                                        loadMessages(item, fromContacts = true)
                                                    } catch (e: Exception) {
                                                        contactsError = e.message ?: "Chat could not be opened."
                                                    } finally {
                                                        busy = false
                                                    }
                                                }
                                            }
                                        },
                                        onLongClick = {
                                            selectedContactIds = if (isContactSelected) selectedContactIds - contact.userId else selectedContactIds + contact.userId
                                        }
                                    ),
                                color = if (isContactSelected) Color(0xFFFFF5D9) else Color.White,
                                shape = RoundedCornerShape(17.dp),
                                shadowElevation = 1.dp,
                                border = if (isContactSelected) androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFFE2A323)) else null
                            ) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    ChatAvatar(contact.displayName.ifBlank { contact.email }, size = 48, avatarUrl = contact.avatarUrl)
                                    Column(Modifier.weight(1f).padding(start = 11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(contact.displayName.ifBlank { contact.email.substringBefore('@').ifBlank { "Ledger contact" } }, fontWeight = FontWeight.SemiBold, color = Color(0xFF182230), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (contact.email.isNotBlank()) Text(contact.email, style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(contact.sources.ifBlank { "Contact" }, style = MaterialTheme.typography.labelSmall, color = Color(0xFF175CD3), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (isContactSelected) {
                                        Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = Color(0xFFB7791F))
                                    } else {
                                        Icon(Icons.Outlined.Forward, contentDescription = "Open contact", tint = Color(0xFF175CD3))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                tabs.forEach { name ->
                    val selected = tab == name
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { tab = name },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) Color(0xFFFFC247)
                            else MaterialTheme.colorScheme.surface,
                        contentColor = if (selected) Color(0xFF302000)
                            else MaterialTheme.colorScheme.onSurface,
                        border = androidx.compose.foundation.BorderStroke(
                            if (selected) 1.5.dp else 1.dp,
                            if (selected) Color(0xFFE2A323)
                            else MaterialTheme.colorScheme.outlineVariant
                        ),
                        shadowElevation = if (selected) 2.dp else 0.dp
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = name,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold
                                    else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(28.dp)) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(72.dp)) {
                            Box(contentAlignment = Alignment.Center) { Text(if (tab == "Groups") "▦" else "✦", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary) }
                        }
                        Text(if (tab == "Groups") "No groups yet" else "No conversations yet", style = MaterialTheme.typography.titleMedium)
                        Text(if (tab == "Groups") "Create a group to start a shared conversation." else "Start a direct chat or create a group to begin.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { contactsOpen = true }) { Text("Open Contacts") }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    items(filtered, key = { it.id }) { item ->
                        ChatConversationCard(
                            item = item,
                            avatarUrl = profilesByUserId[item.peerUserId]?.avatarUrl.orEmpty(),
                            isPeerPremium = item.type == "direct" &&
                                profilesByUserId[item.peerUserId]?.isPremium == true,
                            isSelected = item.id in selectedConversationIds,
                            selectionMode = hasSelection,
                            onClick = {
                                if (hasSelection) toggleConversationSelection(item.id) else loadMessages(item)
                            },
                            onLongClick = { toggleConversationSelection(item.id) }
                        )
                    }
                }
            }
        }
        }
    }
    }

    if (bulkActionMenuOpen) {
        AlertDialog(
            onDismissRequest = { bulkActionMenuOpen = false },
            title = { Text("Chat actions") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { bulkActionMenuOpen = false; confirmBulkClear = true }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Delete, contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Text("Clear Chat", modifier = Modifier.weight(1f))
                        }
                    }
                    TextButton(
                        onClick = { bulkActionMenuOpen = false; confirmBulkDelete = true },
                        enabled = bulkDeleteEnabled,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Delete, contentDescription = null, tint = if (bulkDeleteEnabled) Color(0xFFB42318) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
                            Spacer(Modifier.width(10.dp))
                            Text("Delete Chat", modifier = Modifier.weight(1f), color = if (bulkDeleteEnabled) Color(0xFFB42318) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { bulkActionMenuOpen = false }) { Text("Cancel", color = Color(0xFF475467)) } },
            shape = RoundedCornerShape(26.dp),
            containerColor = Color.White,
            tonalElevation = 0.dp,
            titleContentColor = Color(0xFF182230)
        )
    }

    if (confirmBulkClear) {
        AlertDialog(
            onDismissRequest = { if (!bulkActionBusy) confirmBulkClear = false },
            title = { Text("Clear selected chats?") },
            text = { Text("Messages will be cleared from your view in all ${selectedConversationIds.size} selected conversations. The conversations will remain in Chat.") },
            confirmButton = {
                TextButton(enabled = !bulkActionBusy, onClick = {
                    confirmBulkClear = false
                    scope.launch {
                        bulkActionBusy = true
                        val targets = selectedConversationIds.toList()
                        try {
                            targets.forEach { repository.clearChat(it) }
                            messages = emptyList()
                            selectedConversationIds = emptySet()
                            refresh()
                        } catch (e: Exception) {
                            error = e.message ?: "Selected chats could not be cleared."
                        } finally { bulkActionBusy = false }
                    }
                }) { Text("Clear Chat") }
            },
            dismissButton = { TextButton(enabled = !bulkActionBusy, onClick = { confirmBulkClear = false }) { Text("Cancel", color = Color(0xFF475467)) } },
            shape = RoundedCornerShape(26.dp),
            containerColor = Color.White,
            tonalElevation = 0.dp,
            titleContentColor = Color(0xFF182230),
            textContentColor = Color(0xFF475467)
        )
    }

    if (confirmBulkDelete) {
        AlertDialog(
            onDismissRequest = { if (!bulkActionBusy) confirmBulkDelete = false },
            title = { Text("Delete selected chats?") },
            text = { Text("${selectedConversationIds.size} person chats will be cleared and removed from your Chat list. Contacts will remain in Contacts.") },
            confirmButton = {
                TextButton(enabled = !bulkActionBusy && bulkDeleteEnabled, onClick = {
                    confirmBulkDelete = false
                    scope.launch {
                        bulkActionBusy = true
                        val targets = selectedConversations.filter { it.type == "direct" }.map { it.id }
                        try {
                            targets.forEach { repository.deleteChat(it) }
                            selectedConversationIds = emptySet()
                            refresh()
                        } catch (e: Exception) {
                            error = e.message ?: "Selected chats could not be deleted."
                        } finally { bulkActionBusy = false }
                    }
                }) { Text("Delete Chat", color = Color(0xFFB42318)) }
            },
            dismissButton = { TextButton(enabled = !bulkActionBusy, onClick = { confirmBulkDelete = false }) { Text("Cancel", color = Color(0xFF475467)) } },
            shape = RoundedCornerShape(26.dp),
            containerColor = Color.White,
            tonalElevation = 0.dp,
            titleContentColor = Color(0xFF182230),
            textContentColor = Color(0xFF475467)
        )
    }

    if (myProfileOpen) {
        Dialog(onDismissRequest = { if (!myProfileSaving && !myAvatarUploading) myProfileOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth().padding(horizontal = 20.dp), shape = RoundedCornerShape(28.dp), color = Color.White, shadowElevation = 20.dp) {
                Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("My profile", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        ChatProfileAvatar(myProfileAvatar, myProfileName.ifBlank { "You" }, 76)
                        Column(Modifier.weight(1f)) {
                            Text(myProfile?.email.orEmpty(), style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085), maxLines = 1)
                            OutlinedButton(onClick = { avatarPicker.launch("image/*") }, enabled = !myAvatarUploading) {
                                if (myAvatarUploading) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp) else Text("Change photo")
                            }
                        }
                    }
                    OutlinedTextField(value = myProfileName, onValueChange = { myProfileName = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                    OutlinedTextField(value = myProfileStatus, onValueChange = { myProfileStatus = it.take(80) }, label = { Text("Status") }, placeholder = { Text("Available, Busy, At work…") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                    OutlinedTextField(value = myProfileAbout, onValueChange = { myProfileAbout = it.take(160) }, label = { Text("About") }, placeholder = { Text("A little about you") }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 3, shape = RoundedCornerShape(14.dp))
                    Text("Your name is shown to other people in direct chats and group member lists.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                    error?.let { Text(it, color = Color(0xFFB42318), style = MaterialTheme.typography.bodySmall) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { myProfileOpen = false }, modifier = Modifier.weight(1f), enabled = !myProfileSaving && !myAvatarUploading) { Text("Cancel") }
                        Button(onClick = {
                            scope.launch {
                                myProfileSaving = true
                                try {
                                    repository.updateMyProfile(myProfileName, myProfileStatus, myProfileAbout, myProfileAvatar)
                                    myProfile = repository.myProfile()
                                    myProfileOpen = false
                                    refresh()
                                } catch (e: Exception) { error = e.message ?: "Profile could not be saved." }
                                finally { myProfileSaving = false }
                            }
                        }, enabled = myProfileName.trim().length >= 2 && !myProfileSaving && !myAvatarUploading, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                            if (myProfileSaving) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp, color = Color.White) else Text("Save profile")
                        }
                    }
                }
            }
        }
    }

    if (searchOpen) {
        Dialog(onDismissRequest = { searchOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp),
                shape = RoundedCornerShape(28.dp),
                color = Color.White,
                shadowElevation = 18.dp
            ) {
                Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Text("Add People", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                    Text("Save an existing Ledger account to Contacts. This will not start a chat. If no account is found, you can invite them by SMS.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                    OutlinedTextField(
                        value = searchName,
                        onValueChange = { searchName = it },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = Color(0xFFF8FAFC),
                            focusedContainerColor = Color.White,
                            focusedBorderColor = Color(0xFFB7C7DD),
                            unfocusedBorderColor = Color(0xFFE4E7EC),
                            focusedLabelColor = Color(0xFF175CD3),
                            unfocusedLabelColor = Color(0xFF667085)
                        )
                    )
                    OutlinedTextField(
                        value = searchEmail,
                        onValueChange = { searchEmail = it.trim() },
                        label = { Text("Gmail / Email address") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = Color(0xFFF8FAFC),
                            focusedContainerColor = Color.White,
                            focusedBorderColor = Color(0xFFB7C7DD),
                            unfocusedBorderColor = Color(0xFFE4E7EC),
                            focusedLabelColor = Color(0xFF175CD3),
                            unfocusedLabelColor = Color(0xFF667085)
                        )
                    )
                    when {
                        searchChecking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                            Text("Checking account…", color = Color(0xFF667085), style = MaterialTheme.typography.bodySmall)
                        }
                        results.isNotEmpty() -> {
                            Text("Account found", color = Color(0xFF16803D), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                            results.forEach { person ->
                                Surface(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable {
                                    scope.launch {
                                        try {
                                            repository.saveContact(person.userId, searchName.trim())
                                            searchOpen = false
                                            searchEmail = ""
                                            searchName = ""
                                            contactsError = null
                                            loadContacts()
                                        }
                                        catch (e: Exception) { contactsError = e.message ?: "Contact could not be saved." }
                                    }
                                }, color = Color(0xFFF7F9FC), shape = RoundedCornerShape(16.dp)) {
                                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        ChatAvatar(person.displayName.ifBlank { person.email }, size = 42, avatarUrl = person.avatarUrl)
                                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                            Text(person.displayName.ifBlank { person.email }, fontWeight = FontWeight.SemiBold, color = Color(0xFF182230))
                                            Text(person.email, style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                                        }
                                        Text("Save", color = Color(0xFF175CD3), fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        searchChecked && results.isEmpty() -> {
                            Text(
                                "No Align Ledger account is registered with this email.",
                                color = Color(0xFF667085),
                                style = MaterialTheme.typography.bodySmall
                            )
                            OutlinedButton(
                                onClick = {
                                    val inviteMessage = "Hi! Join me on Align Ledger. Register with your Gmail account to connect with me and manage your ledger activities."
                                    try {
                                        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
                                            .putExtra("sms_body", inviteMessage)
                                        context.startActivity(intent)
                                    } catch (e: Exception) {
                                        error = e.message ?: "SMS app could not be opened."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Outlined.PersonAdd, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Invite")
                            }
                            Text(
                                "Enter the mobile number in your SMS app and send the invitation.",
                                color = Color(0xFF98A2B3),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        else -> Text("Enter a valid email address. We will check whether the account exists.", color = Color(0xFF98A2B3), style = MaterialTheme.typography.bodySmall)
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    TextButton(onClick = { searchOpen = false }) { Text("Close", color = Color(0xFF475467)) }
                }
            }
        }
    }

    if (confirmDeleteSelectedContacts) {
        Dialog(
            onDismissRequest = {
                if (!deletingSelectedContacts) confirmDeleteSelectedContacts = false
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp),
                shape = RoundedCornerShape(28.dp),
                color = Color.White,
                shadowElevation = 18.dp
            ) {
                Column(
                    Modifier.padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    Text(
                        "Remove selected saved contacts?",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF182230)
                    )

                    Text(
                        "This removes only manually saved Contact entries. Their Expense Group, Attendance, Supplier, Online Party and other feature connections will remain in Contacts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF667085)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { confirmDeleteSelectedContacts = false },
                            enabled = !deletingSelectedContacts,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Cancel", color = Color(0xFF475467))
                        }

                        Button(
                            enabled = !deletingSelectedContacts,
                            onClick = {
                                confirmDeleteSelectedContacts = false
                                scope.launch {
                                    deletingSelectedContacts = true
                                    var removedCount = 0
                                    var failedCount = 0
                                    var skippedCount = 0
                                    try {
                                        val targets = contacts.filter { it.userId in selectedContactIds }
                                        targets.forEach { contact ->
                                            val hasSavedContactSource = contact.sources.split(",")
                                                .any { it.trim().equals("Contact", ignoreCase = true) }
                                            if (hasSavedContactSource) {
                                                try {
                                                    repository.removeSavedContact(contact.userId)
                                                    removedCount++
                                                } catch (_: Exception) {
                                                    failedCount++
                                                }
                                            } else {
                                                skippedCount++
                                            }
                                        }
                                        selectedContactIds = emptySet()
                                        loadContacts()
                                        contactsError = when {
                                            failedCount > 0 -> "$removedCount saved contact(s) removed; $failedCount could not be removed."
                                            removedCount == 0 && skippedCount > 0 -> "Only manually saved contacts can be removed here. Feature-linked contacts remain available."
                                            else -> null
                                        }
                                    } catch (e: Exception) {
                                        contactsError = e.message ?: "Selected contacts could not be deleted."
                                    } finally {
                                        deletingSelectedContacts = false
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFB42318)
                            )
                        ) {
                            Text(if (deletingSelectedContacts) "Removing…" else "Remove")
                        }
                    }
                }
            }
        }
    }

    if (groupOpen) {
        Dialog(onDismissRequest = { groupOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp), shape = RoundedCornerShape(28.dp), color = Color.White, shadowElevation = 18.dp) {
                Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Text("Create a group", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color(0xFF182230))
                    Text("Set a name for your group. You can add members from Group settings after creation.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF667085))
                    OutlinedTextField(value = groupName, onValueChange = { groupName = it }, label = { Text("Group name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                    error?.let { Text(it, color = Color(0xFFB42318), style = MaterialTheme.typography.bodySmall) }
                    Button(enabled = groupName.isNotBlank() && !busy, onClick = {
                        scope.launch {
                            busy = true
                            try {
                                val id = repository.createGroup(groupName, emptyList())
                                groupName = ""
                                groupOpen = false
                                refresh()
                                val item = repository.inbox().firstOrNull { it.id == id }
                                if (item != null) loadMessages(item, fromContacts = contactsOpen)
                            } catch (e: Exception) { error = e.message ?: "Group could not be created." }
                            finally { busy = false }
                        }
                    }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text(if (busy) "Creating…" else "Create group") }
                    TextButton(onClick = { groupOpen = false; groupName = "" }, modifier = Modifier.align(Alignment.End)) { Text("Cancel") }
                }
            }
        }
    }


}

@Composable
private fun ChatHeader(
    searchValue: String,
    onSearchChange: (String) -> Unit,
    onMenuClick: () -> Unit,
    selectionCount: Int = 0,
    onClearSelection: () -> Unit = {},
    onBulkDeleteClick: () -> Unit = {},
    showSelectionEdit: Boolean = false,
    onSelectionEditClick: () -> Unit = {},
    isLedgerOnline: Boolean,
    isOnlineChecking: Boolean,
    onCheckOnlineClick: () -> Unit,
    showRetry: Boolean = false,
    showBack: Boolean = false,
    onBack: () -> Unit = {}
) {
    Surface(
        modifier = Modifier.fillMaxWidth().statusBarsPadding(),
        color = Color.Transparent,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showBack) {
                Surface(shape = CircleShape, color = Color.White, shadowElevation = 1.dp) {
                    IconButton(onClick = onBack, modifier = Modifier.size(46.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                }
                Spacer(Modifier.width(7.dp))
            }
            OutlinedTextField(
                value = searchValue,
                onValueChange = onSearchChange,
                modifier = Modifier.weight(1f).height(60.dp),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = "Search") },
                placeholder = { Text("Search", fontSize = 14.sp) },
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = Color.White,
                    focusedContainerColor = Color.White
                )
            )
            Spacer(Modifier.width(8.dp))
            if (selectionCount > 0) {
                Text("$selectionCount", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color(0xFF175CD3), maxLines = 1)
                Spacer(Modifier.width(4.dp))
                if (!showSelectionEdit) {
                    Surface(shape = CircleShape, color = Color.White, shadowElevation = 1.dp) {
                        IconButton(onClick = onClearSelection, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear selection")
                        }
                    }
                }
                if (showSelectionEdit) {
                    Spacer(Modifier.width(3.dp))
                    Surface(shape = CircleShape, color = Color.White, shadowElevation = 1.dp) {
                        IconButton(onClick = onSelectionEditClick, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Outlined.Edit, contentDescription = "Edit selected chat", tint = Color(0xFF175CD3))
                        }
                    }
                }
                Spacer(Modifier.width(5.dp))
                Surface(shape = CircleShape, color = Color.White, shadowElevation = 1.dp) {
                    IconButton(onClick = onBulkDeleteClick, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Chat actions", tint = Color(0xFFB42318))
                    }
                }
            } else {
                Surface(shape = CircleShape, color = Color.White, shadowElevation = 1.dp) {
                    IconButton(onClick = onMenuClick, modifier = Modifier.size(46.dp)) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "Open navigation sidebar")
                    }
                }
            }
        }
    }
}

private fun formatChatLastSeen(rawTimestamp: String): String {
    return runCatching {
        val instant = java.time.Instant.parse(rawTimestamp)
        val zone = java.time.ZoneId.systemDefault()
        val seen = instant.atZone(zone)
        val today = java.time.LocalDate.now(zone)
        val time = seen.format(
            java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.getDefault())
        )
        when (seen.toLocalDate()) {
            today -> "Today at $time"
            today.minusDays(1) -> "Yesterday at $time"
            else -> "${seen.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.getDefault()))} at $time"
        }
    }.getOrDefault("Offline")
}

@Composable
private fun ChatMessageSelectionHeader(
    count: Int,
    canForward: Boolean,
    canReply: Boolean,
    canEdit: Boolean,
    onCancel: () -> Unit,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onForward: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().statusBarsPadding(),
        color = Color.White,
        shadowElevation = 2.dp
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(onClick = onCancel) {
                Icon(Icons.Outlined.Close, contentDescription = "Exit message selection")
            }
            Text("$count selected", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = Color(0xFF182230))
            if (canReply) {
                IconButton(onClick = onReply) {
                    Icon(Icons.AutoMirrored.Outlined.Reply, contentDescription = "Reply to selected message", tint = Color(0xFF175CD3))
                }
            }
            if (canEdit) {
                IconButton(onClick = onEdit) {
                    Icon(Icons.Outlined.Edit, contentDescription = "Edit selected message", tint = Color(0xFF175CD3))
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete selected messages", tint = Color(0xFFB42318))
            }
            IconButton(onClick = onForward, enabled = canForward) {
                Icon(Icons.Outlined.Forward, contentDescription = "Forward selected messages", tint = if (canForward) Color(0xFF175CD3) else Color(0xFF98A2B3))
            }
        }
    }
}

@Composable
private fun ChatMonthPickerDialog(
    selectedMonth: java.time.YearMonth?,
    onDismiss: () -> Unit,
    onApply: (java.time.YearMonth?) -> Unit
) {
    var displayedYear by remember(selectedMonth) {
        mutableIntStateOf(selectedMonth?.year ?: java.time.YearMonth.now().year)
    }
    var draftMonth by remember(selectedMonth) {
        mutableStateOf(selectedMonth ?: java.time.YearMonth.now())
    }
    val monthRows = java.time.Month.values().toList().chunked(4)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            shape = RoundedCornerShape(26.dp),
            color = Color.White,
            shadowElevation = 22.dp
        ) {
            Column(
                Modifier.fillMaxWidth().padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFFEAF2FF),
                        modifier = Modifier.size(46.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.AccessTime,
                                contentDescription = null,
                                tint = Color(0xFF175CD3),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Filter by month",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF182230)
                        )
                        Text(
                            "Choose a month to view its messages",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF667085)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { displayedYear-- }) { Text("‹ Previous") }
                    Text(
                        displayedYear.toString(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF182230)
                    )
                    TextButton(onClick = { displayedYear++ }) { Text("Next ›") }
                }

                monthRows.forEach { rowMonths ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        rowMonths.forEach { month ->
                            val candidate = java.time.YearMonth.of(displayedYear, month)
                            val isSelected = draftMonth == candidate
                            Surface(
                                modifier = Modifier.weight(1f).height(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { draftMonth = candidate },
                                color = if (isSelected) Color(0xFFEAF2FF) else Color(0xFFF2F4F7),
                                shape = RoundedCornerShape(10.dp),
                                border = if (isSelected)
                                    androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF84ADFF))
                                else null
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        month.getDisplayName(
                                            java.time.format.TextStyle.SHORT,
                                            java.util.Locale.getDefault()
                                        ),
                                        color = if (isSelected) Color(0xFF175CD3) else Color(0xFF344054),
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF344054)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE4E7EC)),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 10.dp)
                    ) { Text("Cancel", fontWeight = FontWeight.SemiBold, maxLines = 1) }
                    OutlinedButton(
                        onClick = { onApply(null) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF344054)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE4E7EC)),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 10.dp)
                    ) { Text("All months", fontWeight = FontWeight.SemiBold, maxLines = 1) }
                    Button(
                        onClick = { onApply(draftMonth) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF175CD3),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 10.dp)
                    ) { Text("Apply", fontWeight = FontWeight.SemiBold, maxLines = 1) }
                }
            }
        }
    }
}

@Composable
private fun ChatConversationHeader(
    title: String,
    isGroup: Boolean,
    canOpenIdentity: Boolean,
    isPendingInvitation: Boolean,
    avatarUrl: String = "",
    subtitle: String,
    isOnline: Boolean = false,
    onBack: () -> Unit,
    onSearchClick: () -> Unit = {},
    messageSearchOpen: Boolean = false,
    messageSearchQuery: String = "",
    onMessageSearchQueryChange: (String) -> Unit = {},
    onCloseSearch: () -> Unit = {},
    onMonthClick: () -> Unit = {},
    monthFilterActive: Boolean = false,
    showRetentionSettings: Boolean = true,
    onRetentionClick: () -> Unit = {},
    onIdentityClick: () -> Unit
) {
    var moreMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth().statusBarsPadding(),
        color = Color.White,
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(42.dp)) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = Color(0xFF344054))
            }
            if (messageSearchOpen) {
                OutlinedTextField(
                    value = messageSearchQuery,
                    onValueChange = onMessageSearchQueryChange,
                    modifier = Modifier.weight(1f).height(54.dp),
                    singleLine = true,
                    placeholder = { Text("Search messages…", maxLines = 1) },
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, contentDescription = null, tint = Color(0xFF667085))
                    },
                    trailingIcon = {
                        IconButton(onClick = onCloseSearch) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close message search")
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = Color(0xFFF7F8FA),
                        focusedContainerColor = Color.White
                    )
                )
            } else {
                Row(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .then(if (canOpenIdentity) Modifier.clickable(onClick = onIdentityClick) else Modifier)
                        .padding(horizontal = 3.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ChatAvatar(title, isGroup = isGroup, size = 44, avatarUrl = avatarUrl)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = Color(0xFF182230))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (isOnline) {
                                Box(
                                    Modifier.size(7.dp).clip(CircleShape)
                                        .background(Color(0xFF12B76A))
                                )
                            }
                            Text(
                                subtitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isOnline || subtitle == "typing…") {
                                    Color(0xFF12A05C)
                                } else {
                                    Color(0xFF667085)
                                }
                            )
                        }
                    }
                }
            }
            IconButton(
                onClick = onSearchClick,
                modifier = Modifier.size(42.dp)
            ) {
                Icon(
                    Icons.Outlined.Search,
                    contentDescription = if (messageSearchOpen) "Close message search" else "Search within chat",
                    tint = if (messageSearchOpen || messageSearchQuery.isNotBlank()) Color(0xFF175CD3)
                    else Color(0xFF344054)
                )
            }
            if (showRetentionSettings) {
                Box {
                    IconButton(
                        onClick = { moreMenuExpanded = true },
                        modifier = Modifier.size(42.dp)
                    ) {
                        Icon(
                            Icons.Outlined.MoreVert,
                            contentDescription = "More chat options",
                            tint = Color(0xFF344054)
                        )
                    }

                    DropdownMenu(
                        expanded = moreMenuExpanded,
                        onDismissRequest = { moreMenuExpanded = false },
                        shape = RoundedCornerShape(0.dp),
                        modifier = Modifier.background(Color.White, RoundedCornerShape(0.dp))
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Disappearing Message",
                                    color = Color(0xFF182230),
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = null,
                                    tint = Color(0xFF475467)
                                )
                            },
                            onClick = {
                                moreMenuExpanded = false
                                onRetentionClick()
                            },
                            contentPadding = PaddingValues(
                                horizontal = 16.dp,
                                vertical = 10.dp
                            )
                        )

                        HorizontalDivider(color = Color(0xFFF2F4F7))

                        DropdownMenuItem(
                            text = {
                                Text(
                                    "Monthly Chat Filter",
                                    color = Color(0xFF182230),
                                    fontWeight = FontWeight.SemiBold
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.CalendarMonth,
                                    contentDescription = null,
                                    tint = Color(0xFF475467)
                                )
                            },
                            onClick = {
                                moreMenuExpanded = false
                                onMonthClick()
                            },
                            contentPadding = PaddingValues(
                                horizontal = 16.dp,
                                vertical = 10.dp
                            )
                        )
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatConversationCard(
    item: ChatConversation,
    avatarUrl: String = "",
    isPeerPremium: Boolean = false,
    isSelected: Boolean = false,
    selectionMode: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
) {
    val pending = item.requestStatus == "pending"
    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick
        ),
        shape = ChatCardShape,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) Color(0xFFEAF2FF) else MaterialTheme.colorScheme.surface
        ),
        border = when {
            isSelected -> androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF175CD3))
            isPeerPremium -> androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFD8BC78))
            else -> null
        },
        elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 2.dp else 1.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            ChatAvatar(
                item.title,
                isGroup = item.type == "group",
                size = 52,
                avatarUrl = if (item.type == "group") item.avatarUrl else avatarUrl
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.title.ifBlank { "Ledger user" }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(chatListClock(item.updatedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(item.lastMessage.ifBlank { if (item.type == "group") "Group conversation" else "Start a conversation" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (item.isBlockedByMe || item.isBlockedByPeer || pending) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (pending) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = when {
                                item.isBlockedByMe -> "BLOCKED"
                                item.isBlockedByPeer -> "UNAVAILABLE"
                                else -> "REQUEST"
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (pending) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            if (selectionMode) {
                Spacer(Modifier.width(10.dp))
                Surface(
                    shape = CircleShape,
                    color = if (isSelected) Color(0xFF175CD3) else Color.Transparent,
                    border = if (isSelected) null else androidx.compose.foundation.BorderStroke(1.5.dp, Color(0xFF98A2B3)),
                    modifier = Modifier.size(25.dp)
                ) {
                    if (isSelected) Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = Color.White, modifier = Modifier.size(17.dp))
                    }
                }
            } else if (pending) {
                Spacer(Modifier.width(8.dp))
                Text("NEW", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ChatProfileAvatar(url: String, name: String, size: Int) {
    Surface(shape = CircleShape, color = Color(0xFFEAF2FF), modifier = Modifier.size(size.dp)) {
        if (url.isNotBlank()) {
            AsyncImage(model = url, contentDescription = "Profile photo", modifier = Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
        } else {
            Box(contentAlignment = Alignment.Center) {
                Text(name.trim().firstOrNull()?.uppercase() ?: "U", color = Color(0xFF175CD3), fontWeight = FontWeight.Bold, fontSize = (size / 2.5).sp)
            }
        }
    }
}

@Composable
private fun ChatAvatar(name: String, isGroup: Boolean = false, size: Int = 44, avatarUrl: String = "") {
    val initials = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "A" }
    val context = LocalContext.current
    val avatarRequest = remember(context, avatarUrl) {
        if (avatarUrl.isBlank()) null else ImageRequest.Builder(context)
            .data(avatarUrl)
            .memoryCacheKey("chat-group-avatar:$avatarUrl")
            .diskCacheKey("chat-group-avatar:$avatarUrl")
            .crossfade(true)
            .build()
    }
    Surface(
        modifier = Modifier.size(size.dp),
        shape = CircleShape,
        color = if (isGroup) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer
    ) {
        if (avatarUrl.isNotBlank()) {
            AsyncImage(
                model = avatarRequest,
                contentDescription = "$name profile photo",
                modifier = Modifier.fillMaxSize().clip(CircleShape),
                contentScale = ContentScale.Crop
            )
        } else {
            Box(contentAlignment = Alignment.Center) {
                Text(if (isGroup) initials.take(1) else initials, color = if (isGroup) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold, style = if (size >= 50) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall)
            }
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

private fun chatMessageClock(value: String): String {
    if (value.isBlank()) return ""

    return runCatching {
        java.time.Instant.parse(value)
            .atZone(java.time.ZoneId.systemDefault())
            .format(
                java.time.format.DateTimeFormatter.ofPattern(
                    "h:mm a",
                    java.util.Locale.getDefault()
                )
            )
    }.getOrDefault(value)
}

private fun chatListClock(value: String): String {
    if (value.isBlank()) return ""

    return runCatching {
        val zone = java.time.ZoneId.systemDefault()
        val localTime = java.time.Instant.parse(value).atZone(zone)
        val today = java.time.LocalDate.now(zone)

        when (localTime.toLocalDate()) {
            today -> localTime.format(
                java.time.format.DateTimeFormatter.ofPattern(
                    "h:mm a",
                    java.util.Locale.getDefault()
                )
            )
            today.minusDays(1) -> "Yesterday"
            else -> localTime.format(
                java.time.format.DateTimeFormatter.ofPattern(
                    "d MMM",
                    java.util.Locale.getDefault()
                )
            )
        }
    }.getOrDefault(value)
}
