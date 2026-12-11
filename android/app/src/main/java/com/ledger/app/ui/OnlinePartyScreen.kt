package com.ledger.app.ui

import androidx.compose.material3.OutlinedButton
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import android.app.DatePickerDialog
import java.util.Calendar
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ledger.app.data.CurrencySettings
import com.ledger.app.onlineparty.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

private data class OnlinePartyDeleteCheck(
    val netPrincipal: Double,
    val remainingReceivableInterest: Double,
    val remainingPayableInterest: Double,
    val pendingRequestCount: Int
) {
    val principalSettled: Boolean get() = kotlin.math.abs(netPrincipal) <= 0.01
    val interestSettled: Boolean get() =
        remainingReceivableInterest <= 0.01 && remainingPayableInterest <= 0.01
    val hasPendingRequests: Boolean get() = pendingRequestCount > 0
    val canDelete: Boolean get() = principalSettled && interestSettled && !hasPendingRequests
}

private data class PartyEntryDraft(
    val kind: String,
    val targetId: String? = null,
    val transactionId: String? = null,
    val creatorId: String? = null,
    val amount: String = "",
    val direction: String = "GAVE",
    val rate: String = "0",
    val date: String = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString(),
    val note: String = ""
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlinePartyScreen(
    onBack: () -> Unit,
    initialConnectionId: String? = null,
    openInviteOnStart: Boolean = false
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val repository = remember(context) { OnlinePartyRepository(context) }
    val scope = rememberCoroutineScope()
    var resumeRefreshTrigger by remember { mutableStateOf(0) }

    // OnlinePartyScreen can remain on top while HomeScreen is not composed.
    // Own the resume refresh here so lock/unlock restores auth before member reads.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeRefreshTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val snackbarHostState = remember { androidx.compose.material3.SnackbarHostState() }
    var currentUserId by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<OnlinePartyConnection?>(null) }
    var partyDisplayName by remember { mutableStateOf<String?>(null) }
    var partyDisplayEmail by remember { mutableStateOf<String?>(null) }
    var ledger by remember { mutableStateOf<OnlinePartyLedgerData?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var errorIsNetwork by remember { mutableStateOf(false) }
    var errorIsFriendly by remember { mutableStateOf(false) }
    var retryAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var loadRetryToken by remember { mutableStateOf(0) }
    var lastInitialConnectionId by remember { mutableStateOf(initialConnectionId) }
    var inviteDialog by remember { mutableStateOf(openInviteOnStart) }
    var inviteEmail by remember { mutableStateOf("") }
    var entryDraft by remember { mutableStateOf<PartyEntryDraft?>(null) }
    var responseNote by remember { mutableStateOf("") }
    var respondingToRequestId by remember { mutableStateOf<String?>(null) }
    var showInterestAccount by remember { mutableStateOf(false) }
    var selectedTransaction by remember { mutableStateOf<OnlinePartyTransaction?>(null) }
    var editingTransaction by remember { mutableStateOf<OnlinePartyTransaction?>(null) }
    var settlementDraft by remember { mutableStateOf<PartyEntryDraft?>(null) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showAutoApprovalSettings by remember { mutableStateOf(false) }
    var autoApprovalEnabled by remember { mutableStateOf(false) }
    var autoApprovalLoading by remember { mutableStateOf(false) }

    fun clearOnlinePartyError() {
        error = null
        errorIsNetwork = false
        errorIsFriendly = false
        retryAction = null
    }

    fun handleOnlinePartyError(
        exception: Throwable,
        fallback: String,
        retry: (() -> Unit)? = null
    ) {
        // A stale persisted auth session can occur after the app has been idle.
        // Suppress only this known restore failure; keep all other errors visible.
        val message = exception.message.orEmpty().trim()
        if (message.equals(
                "Your online Account session could not be restored. Please reconnect and try again.",
                ignoreCase = true
            )
        ) {
            clearOnlinePartyError()
            return
        }
        val networkFailure = isOnlinePartyNetworkError(exception)
        val friendlyValidation = friendlyOnlinePartyValidationMessage(exception)
        errorIsNetwork = networkFailure
        errorIsFriendly = networkFailure || friendlyValidation != null
        error = when {
            networkFailure ->
                "Connection lost. Check your internet connection, then tap Retry to refresh the latest status."
            friendlyValidation != null -> friendlyValidation
            else -> exception.message ?: fallback
        }
        retryAction = if (networkFailure) retry else null
    }

    fun retryOnlinePartyAction() {
        val action = retryAction
        clearOnlinePartyError()
        if (action != null) action() else loadRetryToken += 1
    }

    fun refreshLedger(connection: OnlinePartyConnection) {
        scope.launch {
            loading = true
            clearOnlinePartyError()
            try {
                ledger = withContext(Dispatchers.IO) { repository.loadLedger(connection.id) }
            } catch (e: Exception) {
                handleOnlinePartyError(e, "Unable to load this party ledger.") {
                    refreshLedger(connection)
                }
            } finally {
                loading = false
            }
        }
    }

    fun submitEntry(updated: PartyEntryDraft) {
        val connection = selected ?: return
        scope.launch {
            busy = true
            clearOnlinePartyError()
            try {
                val dateMs = LocalDate.parse(updated.date).atStartOfDay(ZoneId.of("Asia/Kolkata"))
                    .toInstant().toEpochMilli()
                val creatorDirection = if (updated.creatorId != null && updated.creatorId != currentUserId) {
                    if (updated.direction == "GAVE") "GOT" else "GAVE"
                } else updated.direction
                val payload = repository.payload {
                    when (updated.kind) {
                        "transaction" -> {
                            put("amount", updated.amount.toDouble())
                            put("type_from_creator", creatorDirection)
                            put("annual_interest_rate", updated.rate.toDouble())
                            put("transaction_date_ms", dateMs)
                            put("note", updated.note)
                        }
                        "interest" -> {
                            put("amount", updated.amount.toDouble())
                            put("type_from_creator", creatorDirection)
                            put("transaction_date_ms", dateMs)
                            put("note", updated.note)
                        }
                        "settlement" -> {
                            if (updated.targetId == null) put("transaction_id", updated.transactionId!!)
                            put("amount", updated.amount.toDouble())
                            put("settlement_date_ms", dateMs)
                            put("note", updated.note)
                        }
                    }
                }
                val (requestType, target) = when (updated.kind) {
                    "transaction" -> (if (updated.targetId == null) "transaction_add" else "transaction_edit") to updated.targetId
                    "interest" -> (if (updated.targetId == null) "interest_add" else "interest_edit") to updated.targetId
                    "settlement" -> (if (updated.targetId == null) "settlement_add" else "settlement_edit") to updated.targetId
                    "delete_transaction" -> "transaction_delete" to updated.targetId
                    "delete_interest" -> "interest_delete" to updated.targetId
                    "delete_settlement" -> "settlement_delete" to updated.targetId
                    else -> error("Unsupported Online Party entry kind: ${updated.kind}")
                }
                val finalPayload = if (requestType.endsWith("_delete")) repository.payload { } else payload
                withContext(Dispatchers.IO) {
                    repository.submitRequest(connection.id, requestType, target, finalPayload)
                }
                entryDraft = null
                refreshLedger(connection)
            } catch (e: Exception) {
                android.util.Log.e(
                    "OnlinePartyDebug",
                    "submitEntry failed: kind=${updated.kind}, targetId=${updated.targetId}",
                    e
                )
                handleOnlinePartyError(e, "Could not submit request.") {
                    refreshLedger(connection)
                }
            } finally {
                busy = false
            }
        }
    }

    fun retrySendInvitation() {
        scope.launch {
            busy = true
            clearOnlinePartyError()
            try {
                withContext(Dispatchers.IO) {
                    repository.sendInvitation(inviteEmail)
                }
                inviteDialog = false
                inviteEmail = ""
                onBack()
            } catch (retryError: Exception) {
                if (isAlreadyAddedOnlinePartyError(retryError)) {
                    error = "Already added."
                    errorIsNetwork = false
                    errorIsFriendly = true
                    retryAction = null
                } else {
                    handleOnlinePartyError(retryError, "Could not send the invitation.") {
                        retrySendInvitation()
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    fun retryConnectionAfterDelete(connection: OnlinePartyConnection) {
        scope.launch {
            loading = true
            clearOnlinePartyError()
            try {
                val refreshedConnections = withContext(Dispatchers.IO) {
                    repository.loadConnections().also {
                        repository.cacheConnections(currentUserId.orEmpty(), it)
                    }
                }
                val refreshedConnection = refreshedConnections.firstOrNull {
                    it.id == connection.id && it.status == "accepted"
                }
                if (refreshedConnection == null) {
                    withContext(Dispatchers.IO) {
                        repository.removeConnectionFromCache(currentUserId.orEmpty(), connection.id)
                    }
                    selected = null
                    ledger = null
                    showDeleteDialog = false
                    onBack()
                } else {
                    selected = refreshedConnection
                    ledger = withContext(Dispatchers.IO) {
                        repository.loadLedger(refreshedConnection.id)
                    }
                }
            } catch (retryError: Exception) {
                handleOnlinePartyError(retryError, "Unable to refresh this Online Party.") {
                    retryConnectionAfterDelete(connection)
                }
            } finally {
                loading = false
            }
        }
    }

    suspend fun returnHomeIfConnectionUnavailable(connectionId: String, userId: String): Boolean {
        val stillAccepted = withContext(Dispatchers.IO) {
            repository.loadConnections().any { it.id == connectionId && it.status == "accepted" }
        }
        if (stillAccepted) return false

        withContext(Dispatchers.IO) {
            repository.removeConnectionFromCache(userId, connectionId)
        }
        selected = null
        ledger = null
        showDeleteDialog = false
        clearOnlinePartyError()
        onBack()
        return true
    }

    // Resolve the requested connection and fetch its ledger in one background
    // operation. Do not publish an intermediate connections-list state.
    LaunchedEffect(initialConnectionId, openInviteOnStart, loadRetryToken, resumeRefreshTrigger) {
        if (initialConnectionId == null) {
            loading = false
        } else {
            loading = true
            clearOnlinePartyError()
            if (loadRetryToken == 0 || lastInitialConnectionId != initialConnectionId) {
                selected = null
                ledger = null
                lastInitialConnectionId = initialConnectionId
            }
            try {
                // Restore the persisted Supabase session before any Online Party
                // REST request. This avoids a transient anon-role request on resume.
                val resolvedUserId = withContext(Dispatchers.IO) {
                    repository.restoreAuthenticatedSession()
                }
                currentUserId = resolvedUserId
                val cachedLedger = withContext(Dispatchers.IO) {
                    repository.cachedLedger(resolvedUserId, initialConnectionId)
                }
                val cachedConnection = withContext(Dispatchers.IO) {
                    repository.cachedConnections(resolvedUserId)?.firstOrNull { it.id == initialConnectionId && it.status == "accepted" }
                }
                if (cachedConnection != null) {
                    val cachedNames = withContext(Dispatchers.IO) {
                        repository.cachedPartyNames(resolvedUserId, listOf(cachedConnection))
                    }
                    val cachedOtherUserId = if (cachedConnection.inviterUserId == resolvedUserId) {
                        cachedConnection.inviteeUserId
                    } else {
                        cachedConnection.inviterUserId
                    }
                    partyDisplayName = cachedOtherUserId?.let { cachedNames[it] }
                    partyDisplayEmail = repository.cachedPartyEmail(resolvedUserId, cachedConnection)
                }
                if (cachedConnection != null && cachedLedger != null) {
                    selected = cachedConnection
                    ledger = cachedLedger
                    loading = false
                }
                val result = withContext(Dispatchers.IO) {
                    val connections = repository.loadConnections()
                    repository.cacheConnections(resolvedUserId, connections)
                    val connection = connections.firstOrNull { it.id == initialConnectionId && it.status == "accepted" }
                    val loadedLedger = connection?.let { repository.loadLedger(it.id) }
                    val names = if (connection == null) emptyMap() else repository.refreshPartyNames(resolvedUserId, listOf(connection))
                    Triple(connection, loadedLedger, names)
                }
                // Copy nullable public Pair/Triple properties into local vals so
                // Kotlin can safely smart-cast them across module boundaries.
                val refreshedConnection = result.first
                val refreshedLedger = result.second
                val refreshedNames = result.third
                if (refreshedConnection == null) {
                    // The other participant may have permanently deleted this
                    // connection while this screen was open. Remove stale local
                    // state and return directly to Home instead of showing an RLS error.
                    withContext(Dispatchers.IO) {
                        repository.removeConnectionFromCache(resolvedUserId, initialConnectionId)
                    }
                    selected = null
                    ledger = null
                    clearOnlinePartyError()
                    onBack()
                } else if (refreshedLedger == null) {
                    error = "This Online Party could not be opened. Please retry. If it still cannot be opened, return to Ledger Home."
                    errorIsNetwork = false
                    errorIsFriendly = false
                    retryAction = null
                } else {
                    repository.cacheLedger(resolvedUserId, initialConnectionId, refreshedLedger)
                    val refreshedOtherUserId = if (refreshedConnection.inviterUserId == resolvedUserId) {
                        refreshedConnection.inviteeUserId
                    } else {
                        refreshedConnection.inviterUserId
                    }
                    partyDisplayName = refreshedOtherUserId?.let { refreshedNames[it] } ?: partyDisplayName
                    partyDisplayEmail = repository.cachedPartyEmail(resolvedUserId, refreshedConnection)
                    ledger = refreshedLedger
                    selected = refreshedConnection
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val returnedHome = if (isOnlinePartyDeletedAccessError(e)) {
                    try {
                        returnHomeIfConnectionUnavailable(initialConnectionId, currentUserId.orEmpty())
                    } catch (checkError: Exception) {
                        if (checkError is kotlinx.coroutines.CancellationException) throw checkError
                        false
                    }
                } else {
                    false
                }
                if (!returnedHome) {
                    handleOnlinePartyError(e, "Unable to open this Online Party.") {
                        loadRetryToken += 1
                    }
                }
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(selected?.id, currentUserId) {
        val connectionId = selected?.id ?: return@LaunchedEffect
        currentUserId ?: return@LaunchedEffect
        autoApprovalLoading = true
        try {
            autoApprovalEnabled = withContext(Dispatchers.IO) {
                repository.getAutoApproval(connectionId)
            }
        } catch (e: Exception) {
            handleOnlinePartyError(e, "Unable to load Auto Approval setting.")
        } finally {
            autoApprovalLoading = false
        }
    }

    LaunchedEffect(selected?.id, ledger?.autoApprovalPermissions) {
        val connectionId = selected?.id ?: return@LaunchedEffect
        if (ledger == null) return@LaunchedEffect
        try {
            autoApprovalEnabled = withContext(Dispatchers.IO) {
                repository.getAutoApproval(connectionId)
            }
        } catch (_: Exception) {
            // The primary ledger refresh reports actionable network/auth errors.
        }
    }

    // Keep an already-open Online Party route aware of permanent deletion by
    // the other participant. Network failures are ignored here; the next poll
    // retries, while a confirmed missing/non-accepted connection returns Home.
    LaunchedEffect(initialConnectionId, currentUserId) {
        val connectionId = initialConnectionId ?: return@LaunchedEffect
        val userId = currentUserId ?: return@LaunchedEffect

        while (true) {
            kotlinx.coroutines.delay(12_000L)
            try {
                val stillAccepted = withContext(Dispatchers.IO) {
                    repository.loadConnections().any {
                        it.id == connectionId && it.status == "accepted"
                    }
                }
                if (!stillAccepted) {
                    withContext(Dispatchers.IO) {
                        repository.removeConnectionFromCache(userId, connectionId)
                    }
                    selected = null
                    ledger = null
                    showDeleteDialog = false
                    clearOnlinePartyError()
                    onBack()
                    return@LaunchedEffect
                }
            } catch (pollError: Exception) {
                if (pollError is kotlinx.coroutines.CancellationException) throw pollError
                // A transient/offline failure is not proof of deletion.
            }
        }
    }

    BackHandler(enabled = selectedTransaction != null || editingTransaction != null || settlementDraft != null || showInterestAccount) {
        when {
            settlementDraft != null -> settlementDraft = null
            editingTransaction != null -> editingTransaction = null
            selectedTransaction != null -> selectedTransaction = null
            showInterestAccount -> showInterestAccount = false
            else -> onBack()
        }
    }

    val userId = currentUserId
    val activeConnection = selected
    val autoApprovalActive = autoApprovalEnabled &&
        ledger?.autoApprovalPermissions.orEmpty().any {
            it.requesterId == userId && it.status == "approved"
        }
    val deleteCheck = ledger?.let { data ->
        val viewerId = userId.orEmpty()
        val receivable = data.transactions.sumOf { transaction ->
            val direction = viewerDirection(transaction.createdBy, transaction.typeFromCreator, viewerId)
            val settled = data.settlements.asSequence()
                .filter { it.transactionId == transaction.id }
                .sumOf { it.amount }
            if (direction == "GAVE") (transaction.amount - settled).coerceAtLeast(0.0) else 0.0
        }
        val payable = data.transactions.sumOf { transaction ->
            val direction = viewerDirection(transaction.createdBy, transaction.typeFromCreator, viewerId)
            val settled = data.settlements.asSequence()
                .filter { it.transactionId == transaction.id }
                .sumOf { it.amount }
            if (direction == "GOT") (transaction.amount - settled).coerceAtLeast(0.0) else 0.0
        }
        OnlinePartyDeleteCheck(
            netPrincipal = receivable - payable,
            remainingReceivableInterest = data.interestPosition.remainingReceivable,
            remainingPayableInterest = data.interestPosition.remainingPayable,
            pendingRequestCount = data.requests.count { it.status == "pending" }
        )
    }

    // A direct connection route must never compose the generic Online Party
    // page or toolbar. Resolve the connection and ledger off-screen first.
    if (initialConnectionId != null && (activeConnection?.id != initialConnectionId || ledger == null)) {
        if (!loading) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val routeError = error
                Text(
                    routeError ?: "This Online Party could not be opened.",
                    color = MaterialTheme.colorScheme.error
                )
                Button(
                    onClick = {
                        clearOnlinePartyError()
                        loadRetryToken += 1
                    },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Retry")
                }
                TextButton(
                    onClick = onBack,
                    enabled = !loading
                ) {
                    Text("Back to Ledger Home")
                }
            }
        } else {
            // Show a centered loader while the first server lookup is in progress.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = Color(0xFF38BDF8),
                    strokeWidth = 3.dp
                )
            }
        }
        return
    }

    if (editingTransaction != null) {
        OnlinePartyTransactionEditPage(
            transaction = editingTransaction!!,
            currentUserId = userId.orEmpty(),
            busy = busy,
            autoApprovalActive = autoApprovalActive,
            onBack = { editingTransaction = null },
            onSave = { draft -> submitEntry(draft); editingTransaction = null },
            onDelete = { id -> submitEntry(PartyEntryDraft(kind = "delete_transaction", targetId = id)); editingTransaction = null }
        )
        return
    }

    if (settlementDraft != null) {
        OnlinePartySettlementEditPage(
            draft = settlementDraft!!,
            transactions = ledger?.transactions.orEmpty(),
            settlements = ledger?.settlements.orEmpty(),
            busy = busy,
            autoApprovalActive = autoApprovalActive,
            onBack = { settlementDraft = null },
            onSave = { updated -> submitEntry(updated); settlementDraft = null },
            onDelete = { id -> submitEntry(PartyEntryDraft(kind = "delete_settlement", targetId = id)); settlementDraft = null }
        )
        return
    }

    if (selectedTransaction != null) {
        OnlinePartySettlementPage(
            transaction = selectedTransaction!!,
            settlements = ledger?.settlements.orEmpty().filter { it.transactionId == selectedTransaction!!.id },
            currentUserId = userId.orEmpty(),
            busy = busy,
            errorMessage = error,
            errorIsNetwork = errorIsNetwork,
            errorIsFriendly = errorIsFriendly,
            onRetry = { retryOnlinePartyAction() },
            onBack = { selectedTransaction = null },
            onAdd = { settlementDraft = PartyEntryDraft(kind = "settlement", transactionId = selectedTransaction!!.id) },
            onEdit = { settlement -> settlementDraft = PartyEntryDraft(
                kind = "settlement", targetId = settlement.id, transactionId = settlement.transactionId,
                amount = settlement.amount.toString(), date = formatPartyDateInput(settlement.settlementDateMs), note = settlement.note
            ) },
            onDelete = { settlementId -> submitEntry(PartyEntryDraft(kind = "delete_settlement", targetId = settlementId)) }
        )
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            androidx.compose.material3.SnackbarHost(hostState = snackbarHostState)
        },
        topBar = {
            Column {
                TopAppBar(
                title = {
                    Column {
                        Text(
                            text = if (showInterestAccount) {
                                "Interest Account"
                            } else {
                                partyDisplayName?.takeIf { it.isNotBlank() }
                                    ?: activeConnection?.let { partyTitle(it, userId) }
                                    ?: if (openInviteOnStart) "Add Online Party" else "Online Party"
                            },
                            maxLines = 1,
                            softWrap = false,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )

                        if (showInterestAccount && activeConnection != null) {
                            Text(
                                partyDisplayName?.takeIf { it.isNotBlank() }
                                    ?: partyTitle(activeConnection, userId),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        } else if (!partyDisplayEmail.isNullOrBlank()) {
                            Text(
                                text = partyDisplayEmail.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (showInterestAccount) {
                            showInterestAccount = false
                        } else onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (activeConnection != null) {
                        IconButton(
                            enabled = !busy && !loading,
                            onClick = { refreshLedger(activeConnection) }
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Refresh Online Party")
                        }
                        IconButton(
                            enabled = !busy && !loading && ledger != null,
                            onClick = {
                                clearOnlinePartyError()
                                showDeleteDialog = true
                            }
                        ) {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = "Delete Online Party",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                        IconButton(
                            enabled = !busy && !loading,
                            onClick = { showAutoApprovalSettings = true }
                        ) {
                            Icon(Icons.Outlined.Settings, contentDescription = "Auto Approval Settings")
                        }
                    }
                }
                )
                if (loading) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = Color(0xFF38BDF8),
                        trackColor = Color.Transparent
                    )
                }
            }
        },
    ) { padding ->
        val contentModifier = Modifier.fillMaxSize().padding(padding).padding(top = 12.dp).padding(horizontal = 16.dp)
        if (showInterestAccount && activeConnection != null && ledger != null && userId != null) {
            OnlinePartyInterestAccountPage(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(padding),
                partyTitle = partyDisplayName?.takeIf { it.isNotBlank() } ?: partyTitle(activeConnection, userId),
                data = ledger!!,
                currentUserId = userId,
                busy = busy,
                autoApprovalActive = autoApprovalActive,
                errorMessage = error,
                errorIsNetwork = errorIsNetwork,
                errorIsFriendly = errorIsFriendly,
                onRetry = { retryOnlinePartyAction() },
                onAdd = { draft -> submitEntry(draft) },
                onEdit = { draft -> entryDraft = draft },
                onDelete = { id -> entryDraft = PartyEntryDraft(kind = "delete_interest", targetId = id) }
            )
        } else Column(
            modifier = if (activeConnection != null) contentModifier.verticalScroll(rememberScrollState())
            else contentModifier,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            error?.let { message ->
                if (errorIsNetwork || errorIsFriendly) {
                    OnlinePartyMessageBanner(
                        message = message,
                        showRetry = errorIsNetwork,
                        onRetry = { retryOnlinePartyAction() }
                    )
                } else {
                    Text(message, color = MaterialTheme.colorScheme.error)
                }
            }
            if (loading && (activeConnection == null || ledger == null)) {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            } else if (activeConnection == null) {
                if (!openInviteOnStart) {
                    Text("Open an Online Party from Ledger Home.")
                    TextButton(onClick = onBack) {
                        Text("Back to Ledger Home")
                    }
                }
            } else if (ledger != null) {
                val data = ledger!!
                val viewerId = userId.orEmpty()
                val hasAutoApprovalConsent = data.autoApprovalPermissions.any {
                    it.requesterId == viewerId && it.status == "approved"
                }
                val position = data.interestPosition
                val receivablePrincipal = data.transactions.sumOf { transaction ->
                    val direction = viewerDirection(transaction.createdBy, transaction.typeFromCreator, viewerId)
                    val settled = data.settlements.filter { it.transactionId == transaction.id }.sumOf { it.amount }
                    if (direction == "GAVE") (transaction.amount - settled).coerceAtLeast(0.0) else 0.0
                }
                val payablePrincipal = data.transactions.sumOf { transaction ->
                    val direction = viewerDirection(transaction.createdBy, transaction.typeFromCreator, viewerId)
                    val settled = data.settlements.filter { it.transactionId == transaction.id }.sumOf { it.amount }
                    if (direction == "GOT") (transaction.amount - settled).coerceAtLeast(0.0) else 0.0
                }
                val netPrincipal = receivablePrincipal - payablePrincipal
                val hasReceivable = netPrincipal > 0.000001
                val hasPayable = netPrincipal < -0.000001
                val balanceLabel = when {
                    hasReceivable -> "Receivable"
                    hasPayable -> "Payable"
                    else -> "Settled"
                }
                val balanceValue = kotlin.math.abs(netPrincipal)
                val hasInterest = data.interestEntries.isNotEmpty() ||
                    data.transactions.any { it.annualInterestRate > 0.0 } ||
                    position.remainingReceivable > 0.000001 ||
                    position.remainingPayable > 0.000001
                val hasReceivableInterest = position.remainingReceivable > 0.000001
                val hasPayableInterest = position.remainingPayable > 0.000001
                val balanceAccent = when {
                    hasReceivable -> MaterialTheme.colorScheme.error
                    hasPayable -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.primary
                }

                // Main balance card follows the visual hierarchy of the Offline Party ledger.
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(26.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                balanceLabel,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = balanceAccent
                            )
                            if (hasInterest) {
                                OutlinedButton(
                                    onClick = { showInterestAccount = true },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 5.dp)
                                ) {
                                    Text("Int.", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        Text(
                            money(balanceValue),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = balanceAccent
                        )
                        if (hasReceivableInterest || hasPayableInterest) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                if (hasReceivableInterest) {
                                    Column {
                                        Text("Receivable Int.", style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(money(position.remainingReceivable), fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.error)
                                    }
                                }
                                if (hasPayableInterest) {
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("Payable Int.", style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(money(position.remainingPayable), fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.tertiary)
                                    }
                                }
                            }
                        }
                    }
                }

                OnlinePartyTransactionComposer(
                    busy = busy,
                    autoApprovalConsentActive = hasAutoApprovalConsent,
                    autoApprovalEnabled = autoApprovalEnabled,
                    onSubmit = { draft -> submitEntry(draft) },
                    onApprovalStatusClick = { showAutoApprovalSettings = true }
                )

                val myPendingRequests = data.requests.filter {
                    it.requesterId == userId && it.status == "pending"
                }
                if (myPendingRequests.isNotEmpty()) {
                    Text("Awaiting the other party", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    myPendingRequests.forEach { request ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, Color(0xFF8AA7D8).copy(alpha = 0.65f)),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    request.requestType.replace('_', ' ').replaceFirstChar { it.uppercase() },
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text("Pending approval", color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium)
                                Text(requestSummary(request), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                val pendingForMe = data.requests.filter { request ->
                    request.status == "pending" && data.approvals.any {
                        it.requestId == request.id && it.approverId == userId && it.approvalStatus == "pending"
                    }
                }
                if (pendingForMe.isNotEmpty()) {
                    Text("Approval required from you", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    itemsForApprovals(
                        pending = pendingForMe,
                        respondingToRequestId = respondingToRequestId,
                        onRespond = { requestId, approve ->
                            // Lock synchronously before launching network work.
                            // A rapid second tap, including the opposite action, is ignored.
                            if (respondingToRequestId == null) {
                                respondingToRequestId = requestId
                                scope.launch {
                                    busy = true
                                    clearOnlinePartyError()
                                    try {
                                        withContext(Dispatchers.IO) {
                                            repository.respondRequest(requestId, approve, responseNote)
                                        }
                                        // Keep the request locked until the refreshed data arrives.
                                        ledger = withContext(Dispatchers.IO) {
                                            repository.loadLedger(activeConnection.id)
                                        }
                                    } catch (e: Exception) {
                                        val alreadyResolved = generateSequence<Throwable>(e) { it.cause }
                                            .any {
                                                it.message.orEmpty().contains(
                                                    "This request is no longer pending",
                                                    ignoreCase = true
                                                )
                                            }

                                        if (alreadyResolved) {
                                            // Another action already processed this request.
                                            // Refresh silently instead of showing a duplicate-action error.
                                            clearOnlinePartyError()
                                            try {
                                                ledger = withContext(Dispatchers.IO) {
                                                    repository.loadLedger(activeConnection.id)
                                                }
                                            } catch (refreshError: Exception) {
                                                handleOnlinePartyError(
                                                    refreshError,
                                                    "Unable to refresh this party ledger."
                                                ) {
                                                    refreshLedger(activeConnection)
                                                }
                                            }
                                        } else {
                                            val interestLimitMessage = interestApprovalLimitMessage(e)
                                        if (interestLimitMessage != null) {
                                            clearOnlinePartyError()
                                            snackbarHostState.showSnackbar(
                                                message = interestLimitMessage,
                                                withDismissAction = true,
                                                duration = androidx.compose.material3.SnackbarDuration.Long
                                            )
                                        } else {
                                            if (isOnlinePartyNetworkError(e)) {
                                                handleOnlinePartyError(e, "Could not process the approval.") {
                                                    refreshLedger(activeConnection)
                                                }
                                            } else {
                                                val mappedMessage = settlementApprovalErrorMessage(e)
                                                error = mappedMessage
                                                errorIsNetwork = false
                                                errorIsFriendly = isFriendlyOnlinePartyValidationError(e)
                                                retryAction = null
                                            }
                                        }
                                        }
                                    } finally {
                                        busy = false
                                        responseNote = ""
                                        respondingToRequestId = null
                                    }
                                }
                            }
                        }
                    )
                }

                val permissionRows = data.autoApprovalPermissions
                val incomingAutoApproval = permissionRows.filter {
                    it.approverId == userId && it.status == "pending"
                }
                val outgoingAutoApproval = permissionRows.filter {
                    it.requesterId == userId && it.status == "pending"
                }


                incomingAutoApproval.forEach { permission ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, Color(0xFF8AA7D8).copy(alpha = 0.65f)),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Auto Approval permission requested",
                                fontWeight = FontWeight.SemiBold)
                            Text("The other party wants their own eligible changes to be applied automatically. Allow only if you agree.")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        if (!busy) scope.launch {
                                            busy = true
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    repository.respondAutoApprovalRequest(permission.id, true)
                                                }
                                                ledger = withContext(Dispatchers.IO) {
                                                    repository.loadLedger(activeConnection.id)
                                                }
                                                autoApprovalEnabled = withContext(Dispatchers.IO) {
                                                    repository.getAutoApproval(activeConnection.id)
                                                }
                                            } catch (e: Exception) {
                                                if (isAutoApprovalRequestAlreadyResolved(e)) {
                                                    clearOnlinePartyError()
                                                    try {
                                                        ledger = withContext(Dispatchers.IO) {
                                                            repository.loadLedger(activeConnection.id)
                                                        }
                                                        autoApprovalEnabled = withContext(Dispatchers.IO) {
                                                            repository.getAutoApproval(activeConnection.id)
                                                        }
                                                        snackbarHostState.showSnackbar(
                                                            message = "Action already taken. This request has already been processed.",
                                                            withDismissAction = true,
                                                            duration = androidx.compose.material3.SnackbarDuration.Long
                                                        )
                                                    } catch (refreshError: Exception) {
                                                        handleOnlinePartyError(
                                                            refreshError,
                                                            "Unable to refresh this party ledger."
                                                        ) {
                                                            refreshLedger(activeConnection)
                                                        }
                                                    }
                                                } else {
                                                    handleOnlinePartyError(e, "Unable to allow Auto Approval.")
                                                }
                                            } finally { busy = false }
                                        }
                                    }
                                ) { Text("Allow") }
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = {
                                        if (!busy) scope.launch {
                                            busy = true
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    repository.respondAutoApprovalRequest(permission.id, false)
                                                }
                                                ledger = withContext(Dispatchers.IO) {
                                                    repository.loadLedger(activeConnection.id)
                                                }
                                            } catch (e: Exception) {
                                                if (isAutoApprovalRequestAlreadyResolved(e)) {
                                                    clearOnlinePartyError()
                                                    try {
                                                        ledger = withContext(Dispatchers.IO) {
                                                            repository.loadLedger(activeConnection.id)
                                                        }
                                                        autoApprovalEnabled = withContext(Dispatchers.IO) {
                                                            repository.getAutoApproval(activeConnection.id)
                                                        }
                                                        snackbarHostState.showSnackbar(
                                                            message = "Action already taken. This request has already been processed.",
                                                            withDismissAction = true,
                                                            duration = androidx.compose.material3.SnackbarDuration.Long
                                                        )
                                                    } catch (refreshError: Exception) {
                                                        handleOnlinePartyError(
                                                            refreshError,
                                                            "Unable to refresh this party ledger."
                                                        ) {
                                                            refreshLedger(activeConnection)
                                                        }
                                                    }
                                                } else {
                                                    handleOnlinePartyError(e, "Unable to reject Auto Approval.")
                                                }
                                            } finally { busy = false }
                                        }
                                    }
                                ) { Text("Reject") }
                            }
                        }
                    }
                }

                outgoingAutoApproval.forEach { permission ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, Color(0xFF8AA7D8).copy(alpha = 0.65f)),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                when (permission.status) {
                                    "pending" -> "Auto Approval request awaiting consent"
                                    else -> "Auto Approval request rejected"
                                },
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                when (permission.status) {
                                    "pending" -> "Auto Approval remains OFF until the other party allows it."
                                    else -> "The other party did not allow Auto Approval. Your setting remains OFF."
                                },
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }


                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()) {
                    Text("${data.transactions.size} records", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (data.transactions.isEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        Text("No transactions yet. Add the first transaction above.",
                            Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                data.transactions.forEach { transaction ->
                    val viewerType = viewerDirection(transaction.createdBy, transaction.typeFromCreator, viewerId)
                    val settledAmount = data.settlements
                        .filter { it.transactionId == transaction.id }
                        .sumOf { it.amount }
                    val outstandingPrincipal = (transaction.amount - settledAmount).coerceAtLeast(0.0)
                    val fullySettled = outstandingPrincipal <= 0.000001
                    val transactionAccent = if (viewerType == "GAVE") MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.tertiary
                    val transactionBorder = when {
                        fullySettled -> Color(0xFFFFC107)
                        viewerType == "GAVE" -> Color(0xFFE57373)
                        else -> Color(0xFF43A047)
                    }
                    Card(
                        Modifier.fillMaxWidth().combinedClickable(
                            onClick = { selectedTransaction = transaction },
                            onLongClick = { editingTransaction = transaction }
                        ),
                        shape = RoundedCornerShape(19.dp),
                        border = BorderStroke(1.dp, transactionBorder),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                modifier = Modifier.size(42.dp),
                                shape = CircleShape,
                                color = transactionAccent.copy(alpha = 0.11f)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (viewerType == "GAVE") Icons.Outlined.ReceiptLong else Icons.Outlined.Payments,
                                        contentDescription = null,
                                        tint = transactionAccent
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.Top) {
                                    Text(if (viewerType == "GAVE") "You Gave" else "You Got",
                                        Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.titleMedium)
                                    Text(money(transaction.amount), style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold, color = transactionAccent)
                                }
                                val transactionSettlements = data.settlements.filter {
                                    it.transactionId == transaction.id && it.recordStatus == "active"
                                }
                                val transactionInterestBalance = calculateOnlinePartyTransactionInterest(
                                    transaction = transaction,
                                    settlements = transactionSettlements
                                )
                                if (transactionSettlements.isNotEmpty() || transaction.annualInterestRate > 0.0) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (transactionSettlements.isNotEmpty()) {
                                            Text("Settled ${money(settledAmount)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Spacer(Modifier.weight(1f))
                                        if (transaction.annualInterestRate > 0.0) {
                                            Text("Int. ${String.format(java.util.Locale.US, "%.2f", transaction.annualInterestRate).trimEnd('0').trimEnd('.')}% p.a.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (transactionSettlements.isNotEmpty()) {
                                            Text("Remaining ${money(outstandingPrincipal)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Spacer(Modifier.weight(1f))
                                        if (transaction.annualInterestRate > 0.0) {
                                            Text(money(transactionInterestBalance),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (transaction.note.isNotBlank()) {
                                        Text(transaction.note,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    } else {
                                        Spacer(Modifier.weight(1f))
                                    }
                                    Text(formatPartyDate(transaction.transactionDateMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                val recentMyRequests = data.requests.filter {
                    it.status != "pending" &&
                        !it.autoApproved
                }
                if (recentMyRequests.isNotEmpty()) {
                    recentMyRequests.forEach { request ->
                        val requestBorder = when (request.status.lowercase()) {
                            "approved" -> Color(0xFF2E9B57)
                            "rejected" -> Color(0xFFE05252)
                            else -> MaterialTheme.colorScheme.outlineVariant
                        }
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, requestBorder),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(request.requestType.replace('_', ' ').replaceFirstChar { it.uppercase() },
                                        Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                    Text(request.status.replaceFirstChar { it.uppercase() },
                                        color = if (request.status == "rejected") MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.tertiary,
                                        style = MaterialTheme.typography.labelMedium)
                                }
                                Text(requestSummary(request), style = MaterialTheme.typography.bodySmall)
                                Text(
                                    if (request.requesterId == userId) {
                                        "Created by You"
                                    } else {
                                        "Created by ${partyDisplayName?.takeIf { it.isNotBlank() } ?: "Other Party"}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                request.rejectionReason?.takeIf { it.isNotBlank() }?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
                val autoApprovedUpdates = data.requests.filter { it.autoApproved }
                val revokedAutoApprovalPermissions = permissionRows.filter {
                    it.requesterId == userId && it.status == "revoked"
                }
                val rejectedAutoApprovalRequests = permissionRows.filter {
                    it.requesterId == userId && it.status == "rejected"
                }
                if (
                    autoApprovedUpdates.isNotEmpty() ||
                    revokedAutoApprovalPermissions.isNotEmpty() ||
                    rejectedAutoApprovalRequests.isNotEmpty()
                ) {

                    rejectedAutoApprovalRequests.forEach { permission ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, Color(0xFFE05252).copy(alpha = 0.65f)),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Column(
                                Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    "Auto Approval request rejected",
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFB91C1C)
                                )
                                val rejectedDate = permission.decidedAt?.let { rawDate ->
                                    runCatching {
                                        formatPartyDate(Instant.parse(rawDate).toEpochMilli())
                                    }.getOrDefault(rawDate)
                                } ?: "Date unavailable"
                                Text(
                                    "Rejected on $rejectedDate",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    revokedAutoApprovalPermissions.forEach { permission ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, Color(0xFFE05252).copy(alpha = 0.65f)),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Column(
                                Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    "Auto Approval permission revoked",
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFB91C1C)
                                )
                                val revokedDate = permission.revokedAt?.let { rawDate ->
                                    runCatching {
                                        formatPartyDate(Instant.parse(rawDate).toEpochMilli())
                                    }.getOrDefault(rawDate)
                                } ?: "Date unavailable"
                                Text(
                                    "Revoked on $revokedDate",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    autoApprovedUpdates.take(10).forEach { request ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        request.requestType.replace('_', ' ').replaceFirstChar { it.uppercase() },
                                        Modifier.weight(1f), fontWeight = FontWeight.SemiBold
                                    )
                                    Text("Auto-approved", color = MaterialTheme.colorScheme.tertiary,
                                        style = MaterialTheme.typography.labelMedium)
                                }
                                Text(requestSummary(request), style = MaterialTheme.typography.bodySmall)
                                Text(
                                    if (request.requesterId == userId) "Created by You" else "Created by ${partyDisplayName?.takeIf { it.isNotBlank() } ?: "Other Party"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(76.dp))
            } else if (loading) {
                CircularProgressIndicator()
            }
        }
    }

    if (showAutoApprovalSettings) {
        val permissionToRevoke = ledger?.autoApprovalPermissions?.firstOrNull {
            it.approverId == currentUserId && it.status == "approved"
        }

        AlertDialog(
            onDismissRequest = {
                if (!autoApprovalLoading && !busy) showAutoApprovalSettings = false
            },
            shape = RoundedCornerShape(28.dp),
            containerColor = Color.White,
            tonalElevation = 8.dp,
            titleContentColor = Color(0xFF172033),
            textContentColor = Color(0xFF64748B),
            title = {
                Text("Auto Approval", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !autoApprovalLoading && !busy,
                        onClick = {
                            val connection = selected ?: return@Button
                            scope.launch {
                                busy = true
                                autoApprovalLoading = true
                                try {
                                    if (autoApprovalEnabled) {
                                        autoApprovalEnabled = withContext(Dispatchers.IO) {
                                            repository.setAutoApproval(connection.id, false)
                                        }
                                    } else {
                                        val hasApprovedConsent = ledger?.autoApprovalPermissions?.any {
                                            it.requesterId == currentUserId && it.status == "approved"
                                        } == true

                                        if (hasApprovedConsent) {
                                            autoApprovalEnabled = withContext(Dispatchers.IO) {
                                                repository.setAutoApproval(connection.id, true)
                                            }
                                        } else {
                                            withContext(Dispatchers.IO) {
                                                repository.requestAutoApproval(connection.id)
                                            }
                                            autoApprovalEnabled = false
                                        }
                                    }

                                    ledger = withContext(Dispatchers.IO) {
                                        repository.loadLedger(connection.id)
                                    }
                                    showAutoApprovalSettings = false
                                } catch (e: Exception) {
                                    handleOnlinePartyError(e, "Unable to update Auto Approval.")
                                } finally {
                                    autoApprovalLoading = false
                                    busy = false
                                }
                            }
                        }
                    ) {
                        Text(if (autoApprovalEnabled) "Disable Auto Approval" else "Enable Auto Approval")
                    }

                    permissionToRevoke?.let { permission ->
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !autoApprovalLoading && !busy,
                            onClick = {
                                val connection = selected ?: return@OutlinedButton
                                scope.launch {
                                    busy = true
                                    autoApprovalLoading = true
                                    try {
                                        withContext(Dispatchers.IO) {
                                            repository.revokeAutoApproval(
                                                connection.id,
                                                permission.requesterId
                                            )
                                        }
                                        ledger = withContext(Dispatchers.IO) {
                                            repository.loadLedger(connection.id)
                                        }
                                        autoApprovalEnabled = withContext(Dispatchers.IO) {
                                            repository.getAutoApproval(connection.id)
                                        }
                                    } catch (e: Exception) {
                                        handleOnlinePartyError(e, "Unable to revoke Auto Approval.")
                                    } finally {
                                        autoApprovalLoading = false
                                        busy = false
                                    }
                                }
                            }
                        ) {
                            Text("Revoke Permission")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showAutoApprovalSettings = false },
                    enabled = !autoApprovalLoading && !busy
                ) {
                    Text("Close")
                }
            }
        )
    }

    if (inviteDialog) {
        AlertDialog(
            onDismissRequest = { onBack() },
            shape = RoundedCornerShape(28.dp),
            containerColor = Color.White,
            tonalElevation = 8.dp,
            titleContentColor = Color(0xFF172033),
            textContentColor = Color(0xFF64748B),
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(
                        modifier = Modifier.size(52.dp),
                        shape = RoundedCornerShape(17.dp),
                        color = Color(0xFFEAF2FF)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.PersonAdd,
                                contentDescription = null,
                                tint = Color(0xFF2563EB),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Text(
                        "Add Online Party",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF172033)
                    )
                    Text(
                        "Connect with another Ledger user using their Gmail address.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF64748B)
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!error.isNullOrBlank() && (errorIsNetwork || errorIsFriendly)) {
                        OnlinePartyMessageBanner(
                            message = error.orEmpty(),
                            showRetry = errorIsNetwork,
                            onRetry = { retryOnlinePartyAction() }
                        )
                    }
                    Text(
                        "Gmail address",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF334155)
                    )
                    OutlinedTextField(
                        value = inviteEmail,
                        onValueChange = { inviteEmail = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("name@gmail.com") },
                        singleLine = true,
                        shape = RoundedCornerShape(15.dp)
                    )
                    Text(
                        "An invitation will be sent to this email address.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF94A3B8)
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = inviteEmail.contains("@") && !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            clearOnlinePartyError()
                            try {
                                withContext(Dispatchers.IO) { repository.sendInvitation(inviteEmail) }
                                inviteDialog = false
                                inviteEmail = ""
                                onBack()
                            } catch (e: Exception) {
                                if (isAlreadyAddedOnlinePartyError(e)) {
                                    error = "Already added."
                                    errorIsNetwork = false
                                    errorIsFriendly = true
                                    retryAction = null
                                } else {
                                    handleOnlinePartyError(e, "Could not send the invitation.") {
                                        retrySendInvitation()
                                    }
                                }
                            } finally { busy = false }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2563EB),
                        contentColor = Color.White
                    )
                ) {
                    Text(if (busy) "Sending..." else "Send invitation", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { onBack() }) {
                    Text("Cancel", color = Color(0xFF64748B))
                }
            }
        )
    }

    if (showDeleteDialog && activeConnection != null) {
        val check = deleteCheck
        Dialog(
            onDismissRequest = { if (!busy) showDeleteDialog = false },
            properties = DialogProperties(
                dismissOnBackPress = !busy,
                dismissOnClickOutside = !busy,
                usePlatformDefaultWidth = false
            )
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.92f),
                shape = RoundedCornerShape(28.dp),
                color = Color.White,
                shadowElevation = 18.dp,
                border = BorderStroke(1.dp, Color(0xFFE5E7EB))
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            modifier = Modifier.size(44.dp),
                            shape = CircleShape,
                            color = Color(0xFFFEE2E2)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = null,
                                    tint = Color(0xFFDC2626)
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Delete Online Party?",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF111827)
                            )
                            Text(
                                "Permanent deletion",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFDC2626)
                            )
                        }
                    }

                    Text(
                        "This will permanently delete this shared Online Party and its complete ledger history for both participants. This action cannot be undone.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF4B5563)
                    )

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xFFF8FAFC),
                        border = BorderStroke(1.dp, Color(0xFFE2E8F0))
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "Balance verification",
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF111827)
                            )
                            val principalOk = check?.principalSettled == true
                            val interestOk = check?.interestSettled == true
                            val requestsOk = check?.hasPendingRequests == false
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Principal balance", Modifier.weight(1f), color = Color(0xFF475569))
                                Text(
                                    if (principalOk) "Settled" else check?.let { money(kotlin.math.abs(it.netPrincipal)) } ?: "Checking",
                                    color = if (principalOk) Color(0xFF15803D) else Color(0xFFB91C1C),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Interest balance", Modifier.weight(1f), color = Color(0xFF475569))
                                Text(
                                    if (interestOk) "Settled" else check?.let {
                                        money(it.remainingReceivableInterest + it.remainingPayableInterest)
                                    } ?: "Checking",
                                    color = if (interestOk) Color(0xFF15803D) else Color(0xFFB91C1C),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Pending requests", Modifier.weight(1f), color = Color(0xFF475569))
                                Text(
                                    if (requestsOk) "None" else "${check?.pendingRequestCount ?: 0} pending",
                                    color = if (requestsOk) Color(0xFF15803D) else Color(0xFFB91C1C),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    if (check?.canDelete != true) {
                        Text(
                            when {
                                check == null -> "Balance information is not available. Refresh the ledger and try again."
                                !check.principalSettled -> "Deletion blocked: the principal balance must be fully settled first."
                                !check.interestSettled -> "Deletion blocked: all accrued and recorded interest must be fully settled first."
                                check.hasPendingRequests -> "Deletion blocked: resolve all pending requests first."
                                else -> "Deletion is not available."
                            },
                            color = Color(0xFFB91C1C),
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        Text(
                            "Principal and interest are settled. The server will verify the balances again before deletion.",
                            color = Color(0xFF15803D),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    error?.takeIf { showDeleteDialog }?.let { message ->
                        if (errorIsNetwork || errorIsFriendly) {
                            OnlinePartyMessageBanner(
                                message = message,
                                showRetry = errorIsNetwork,
                                onRetry = { retryOnlinePartyAction() }
                            )
                        } else {
                            Text(message, color = Color(0xFFB91C1C), style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            enabled = !busy,
                            onClick = { showDeleteDialog = false }
                        ) {
                            Text("Cancel", color = Color(0xFF64748B))
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            enabled = !busy && check?.canDelete == true,
                            onClick = {
                                scope.launch {
                                    busy = true
                                    clearOnlinePartyError()
                                    try {
                                        withContext(Dispatchers.IO) {
                                            repository.deleteConnection(activeConnection.id)
                                            repository.removeConnectionFromCache(userId.orEmpty(), activeConnection.id)
                                        }
                                        showDeleteDialog = false
                                        selected = null
                                        ledger = null
                                        onBack()
                                    } catch (e: Exception) {
                                        handleOnlinePartyError(e, "Unable to permanently delete this Online Party.") {
                                            retryConnectionAfterDelete(activeConnection)
                                        }
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFDC2626),
                                contentColor = Color.White,
                                disabledContainerColor = Color(0xFFFCA5A5),
                                disabledContentColor = Color.White
                            )
                        ) {
                            Text(
                                if (busy) "Deleting..." else "Delete permanently",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    entryDraft?.let { draft ->
        PartyEntryDialog(
            draft = draft,
            transactions = ledger?.transactions.orEmpty(),
            busy = busy,
            autoApprovalActive = autoApprovalActive,
            errorMessage = error,
            errorIsNetwork = errorIsNetwork,
            errorIsFriendly = errorIsFriendly,
            onRetry = { retryOnlinePartyAction() },
            onDismiss = { entryDraft = null },
            onSave = { updated -> submitEntry(updated) },
            onDelete = { id -> entryDraft = PartyEntryDraft(kind = "delete_interest", targetId = id) }
        )
    }

}

@Composable
private fun OnlinePartyTransactionComposer(
    busy: Boolean,
    autoApprovalConsentActive: Boolean,
    autoApprovalEnabled: Boolean,
    onSubmit: (PartyEntryDraft) -> Unit,
    onApprovalStatusClick: () -> Unit
) {
    var amount by remember { mutableStateOf("") }
    var direction by remember { mutableStateOf("GAVE") }
    var rate by remember { mutableStateOf("0") }
    var date by remember { mutableStateOf(LocalDate.now(ZoneId.of("Asia/Kolkata")).toString()) }
    var note by remember { mutableStateOf("") }
    val amountValue = amount.toDoubleOrNull()
    val rateValue = rate.toDoubleOrNull()
    val validDate = runCatching { LocalDate.parse(date) }.isSuccess
    val canSubmit = !busy && amountValue != null && amountValue > 0.0 &&
        rateValue != null && rateValue >= 0.0 && validDate

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(19.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("New transaction", modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                val badgeBackground = when {
                    autoApprovalConsentActive && autoApprovalEnabled -> Color(0xFFDCFCE7)
                    autoApprovalConsentActive -> Color(0xFFFEE2E2)
                    else -> MaterialTheme.colorScheme.primaryContainer
                }
                val badgeTextColor = when {
                    autoApprovalConsentActive && autoApprovalEnabled -> Color(0xFF166534)
                    autoApprovalConsentActive -> Color(0xFFB91C1C)
                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                }
                Surface(
                    modifier = Modifier.clickable(
                        enabled = !busy,
                        onClick = onApprovalStatusClick
                    ),
                    shape = RoundedCornerShape(50),
                    color = badgeBackground
                ) {
                    Text(
                        if (autoApprovalConsentActive) "Auto-approved" else "Approval required",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeTextColor
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { direction = "GAVE" }, modifier = Modifier.weight(1f),
                    colors = if (direction == "GAVE") androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                    ) else androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                ) { Text("You Gave") }
                Button(
                    onClick = { direction = "GOT" }, modifier = Modifier.weight(1f),
                    colors = if (direction == "GOT") androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                    ) else androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                ) { Text("You Got") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(amount, { amount = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    modifier = Modifier.weight(1.25f), label = { Text("Amount") }, singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(rate, { rate = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    modifier = Modifier.weight(0.75f), label = { Text("Rate (%)") }, singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OnlinePartyDateField(date, { date = it }, modifier = Modifier.weight(1f))
                OutlinedTextField(note, { note = it }, modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("Note") }, singleLine = true)
            }
            Button(
                onClick = {
                    onSubmit(PartyEntryDraft(kind = "transaction", amount = amount, direction = direction,
                        rate = rate, date = date, note = note))
                    amount = ""
                    note = ""
                },
                modifier = Modifier.fillMaxWidth(), enabled = canSubmit
            ) { Text(
                    when {
                        busy -> "Submitting..."
                        autoApprovalConsentActive && autoApprovalEnabled -> "Add"
                        else -> "Send for Approval"
                    }
                ) }
        }
    }
}

@Composable
private fun OnlinePartyInterestAccountPage(
    modifier: Modifier,
    partyTitle: String,
    data: OnlinePartyLedgerData,
    currentUserId: String,
    busy: Boolean,
    autoApprovalActive: Boolean,
    errorMessage: String?,
    errorIsNetwork: Boolean,
    errorIsFriendly: Boolean,
    onRetry: () -> Unit,
    onAdd: (PartyEntryDraft) -> Unit,
    onEdit: (PartyEntryDraft) -> Unit,
    onDelete: (String) -> Unit
) {
    var amount by remember { mutableStateOf("") }
    var direction by remember { mutableStateOf("GAVE") }
    var date by remember { mutableStateOf(LocalDate.now(ZoneId.of("Asia/Kolkata")).toString()) }
    var note by remember { mutableStateOf("") }
    val position = data.interestPosition
    val maximum = if (direction == "GOT") position.remainingReceivable else position.remainingPayable

    // Match the two-decimal amount displayed to the user.
    val maximumForEntry = kotlin.math.round(maximum * 100.0) / 100.0

    // Auto-fill on page opening and whenever the selected direction/balance changes.
    androidx.compose.runtime.LaunchedEffect(direction, maximum) {
        amount = if (maximumForEntry > 0.0) {
            String.format(java.util.Locale.US, "%.2f", maximumForEntry)
        } else ""
    }

    val amountValue = amount.toDoubleOrNull()
    val canSubmit = !busy && amountValue != null && amountValue > 0.0 &&
        amountValue <= maximumForEntry + 0.0000001 &&
        runCatching { LocalDate.parse(date) }.isSuccess

    LazyColumn(
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!errorMessage.isNullOrBlank()) {
            item {
                if (errorIsNetwork || errorIsFriendly) {
                    OnlinePartyMessageBanner(
                        message = errorMessage,
                        showRetry = errorIsNetwork,
                        onRetry = onRetry
                    )
                } else {
                    Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        run {
            val hasTotalReceivable = position.accruedReceivable > 0.000001
            val hasReceived = position.interestYouGot > 0.000001
            val hasReceivable = position.remainingReceivable > 0.000001
            if (hasTotalReceivable || hasReceived) {
                item {
                    if (hasTotalReceivable && hasReceived) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            InterestMetricCard("Total Receivable Int.", money(position.accruedReceivable), MaterialTheme.colorScheme.error, Modifier.weight(1f))
                            InterestMetricCard("Total Int. Received", money(position.interestYouGot), MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                        }
                    } else if (hasTotalReceivable) {
                        InterestMetricCard("Total Receivable Int.", money(position.accruedReceivable), MaterialTheme.colorScheme.error, Modifier.fillMaxWidth())
                    } else {
                        InterestMetricCard("Total Int. Received", money(position.interestYouGot), MaterialTheme.colorScheme.tertiary, Modifier.fillMaxWidth())
                    }
                }
            }
            if (hasReceivable) {
                item {
                    InterestMetricCard("Receivable Int.", money(position.remainingReceivable), MaterialTheme.colorScheme.error, Modifier.fillMaxWidth())
                }
            }

            val hasTotalPayable = position.accruedPayable > 0.000001
            val hasPaid = position.interestYouGave > 0.000001
            val hasPayable = position.remainingPayable > 0.000001
            if (hasTotalPayable || hasPaid) {
                item {
                    if (hasTotalPayable && hasPaid) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            InterestMetricCard("Total Payable Int.", money(position.accruedPayable), MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                            InterestMetricCard("Total Int. Paid", money(position.interestYouGave), MaterialTheme.colorScheme.error, Modifier.weight(1f))
                        }
                    } else if (hasTotalPayable) {
                        InterestMetricCard("Total Payable Int.", money(position.accruedPayable), MaterialTheme.colorScheme.tertiary, Modifier.fillMaxWidth())
                    } else {
                        InterestMetricCard("Total Int. Paid", money(position.interestYouGave), MaterialTheme.colorScheme.error, Modifier.fillMaxWidth())
                    }
                }
            }
            if (hasPayable) {
                item {
                    InterestMetricCard("Payable Int.", money(position.remainingPayable), MaterialTheme.colorScheme.tertiary, Modifier.fillMaxWidth())
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Add Interest Record", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                direction = "GAVE"
                                amount = if (position.remainingPayable > 0.0) {
                                    String.format(java.util.Locale.US, "%.2f", position.remainingPayable)
                                } else ""
                            },
                            modifier = Modifier.weight(1f),
                            colors = if (direction == "GAVE") androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ) else androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                        ) { Text("Int. You Gave") }
                        Button(
                            onClick = {
                                direction = "GOT"
                                amount = if (position.remainingReceivable > 0.0) {
                                    String.format(java.util.Locale.US, "%.2f", position.remainingReceivable)
                                } else ""
                            },
                            modifier = Modifier.weight(1f),
                            colors = if (direction == "GOT") androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                            ) else androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                        ) { Text("Int. You Got") }
                    }
                    OutlinedTextField(
                        value = amount,
                        onValueChange = { amount = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Interest amount (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = RoundedCornerShape(15.dp)
                    )
                    Text("Maximum allowed: ${money(maximum)}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OnlinePartyDateField(date, { date = it }, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = note, onValueChange = { note = it },
                            modifier = Modifier.weight(1f), label = { Text("Note") }, singleLine = true,
                            shape = RoundedCornerShape(15.dp))
                    }
                    Button(
                        onClick = {
                            onAdd(PartyEntryDraft(kind = "interest", amount = amount, direction = direction, date = date, note = note))
                            amount = ""
                            note = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = canSubmit
                    ) { Text(
                        when {
                            busy -> "Submitting..."
                            autoApprovalActive -> "Add"
                            else -> "Send for Approval"
                        }
                    ) }
                }
            }
        }
        if (data.interestEntries.isEmpty()) {
            item { Text("No interest account entries yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(data.interestEntries, key = { it.id }) { entry ->
            val viewerType = viewerDirection(entry.createdBy, entry.typeFromCreator, currentUserId)
            val accent = if (viewerType == "GOT") MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
            Card(
                modifier = Modifier.fillMaxWidth().clickable {
                    onEdit(PartyEntryDraft(
                        kind = "interest",
                        targetId = entry.id,
                        creatorId = entry.createdBy,
                        amount = entry.amount.toString(),
                        direction = viewerType,
                        date = formatPartyDateInput(entry.transactionDateMs),
                        note = entry.note
                    ))
                },
                shape = RoundedCornerShape(19.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (viewerType == "GOT") "Int. You Got" else "Int. You Gave",
                            Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = accent)
                        Text(money(entry.amount), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold, color = accent)
                    }
                    Text(formatPartyDate(entry.transactionDateMs), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (entry.note.isNotBlank()) Text(entry.note, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun InterestMetricCard(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = accent)
        }
    }
}

private fun viewerDirection(createdBy: String, creatorDirection: String, viewerId: String): String =
    if (createdBy == viewerId) creatorDirection else if (creatorDirection == "GAVE") "GOT" else "GAVE"


@Composable
private fun itemsForApprovals(
    pending: List<OnlinePartyRequest>,
    respondingToRequestId: String?,
    onRespond: (String, Boolean) -> Unit
) {
    pending.forEach { request ->
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, Color(0xFF8AA7D8).copy(alpha = 0.65f)),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(request.requestType.replace('_', ' ').replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.SemiBold)
                Text(requestSummary(request), style = MaterialTheme.typography.bodySmall)
                Row {
                    val isProcessing = respondingToRequestId == request.id
                    TextButton(
                        enabled = respondingToRequestId == null,
                        onClick = { onRespond(request.id, true) }
                    ) {
                        Text(if (isProcessing) "Processing…" else "Approve")
                    }
                    TextButton(
                        enabled = respondingToRequestId == null,
                        onClick = { onRespond(request.id, false) }
                    ) {
                        Text("Reject")
                    }
                }
            }
        }
    }
}

@Composable
private fun PartyEntryDialog(
    draft: PartyEntryDraft,
    transactions: List<OnlinePartyTransaction>,
    busy: Boolean,
    autoApprovalActive: Boolean,
    errorMessage: String?,
    errorIsNetwork: Boolean,
    errorIsFriendly: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (PartyEntryDraft) -> Unit,
    onDelete: (String) -> Unit = {}
) {
    var amount by remember(draft) { mutableStateOf(draft.amount) }
    var direction by remember(draft) { mutableStateOf(draft.direction) }
    var rate by remember(draft) { mutableStateOf(draft.rate) }
    var date by remember(draft) { mutableStateOf(draft.date) }
    var note by remember(draft) { mutableStateOf(draft.note) }
    val isDelete = draft.kind.startsWith("delete_")
    val isInterestEdit = draft.kind == "interest" && draft.targetId != null
    val isInterestDelete = draft.kind == "delete_interest"
    val isInterestModal = isInterestEdit || isInterestDelete
    val isSettlement = draft.kind == "settlement"
    val isTransaction = draft.kind == "transaction"
    val title = when {
        isDelete -> "Request deletion"
        isSettlement -> if (draft.targetId == null) "Add settlement" else "Edit settlement"
        isTransaction -> if (draft.targetId == null) "Add transaction" else "Edit transaction"
        else -> if (draft.targetId == null) "Add Interest Account entry" else "Edit interest entry"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = if (isInterestModal) RoundedCornerShape(28.dp) else RoundedCornerShape(24.dp),
        containerColor = if (isInterestModal) Color.White else MaterialTheme.colorScheme.surface,
        tonalElevation = if (isInterestModal) 8.dp else 6.dp,
        titleContentColor = if (isInterestModal) Color(0xFF172033) else MaterialTheme.colorScheme.onSurface,
        textContentColor = if (isInterestModal) Color(0xFF64748B) else MaterialTheme.colorScheme.onSurface,
        title = {
            Text(
                when {
                    isInterestDelete -> if (autoApprovalActive) "Delete Interest Entry?" else "Request Interest Deletion"
                    isInterestEdit -> "Edit Interest Entry"
                    else -> title
                },
                fontWeight = if (isInterestModal) FontWeight.Bold else FontWeight.Normal
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!errorMessage.isNullOrBlank() && (errorIsNetwork || errorIsFriendly)) {
                    OnlinePartyMessageBanner(
                        message = errorMessage,
                        showRetry = errorIsNetwork,
                        onRetry = onRetry
                    )
                } else if (!errorMessage.isNullOrBlank()) {
                    Text(errorMessage, color = MaterialTheme.colorScheme.error)
                }
                if (isDelete) {
                    Text(
                        if (isInterestDelete) {
                            if (autoApprovalActive)
                                "This interest entry will be deleted automatically. No further approval is required."
                            else
                                "This interest entry will be sent to the other party for approval. It will be removed only after approval."
                        } else {
                            "This change will take effect only after the other party approves it."
                        }
                    )
                } else {
                    OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' } },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Amount") }, singleLine = true,
                        shape = RoundedCornerShape(15.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    if (!isSettlement) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { direction = "GAVE" }) {
                                Text(if (direction == "GAVE") "✓ You Gave" else "You Gave")
                            }
                            TextButton(onClick = { direction = "GOT" }) {
                                Text(if (direction == "GOT") "✓ You Got" else "You Got")
                            }
                        }
                    }
                    if (isTransaction) {
                        OutlinedTextField(rate, { rate = it.filter { c -> c.isDigit() || c == '.' } },
                            modifier = Modifier.fillMaxWidth(), label = { Text("Annual interest rate (%)") }, singleLine = true,
                            shape = RoundedCornerShape(15.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                    OnlinePartyDateField(date, { date = it })
                    OutlinedTextField(note, { note = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Note") }, shape = RoundedCornerShape(15.dp))
                    if (isSettlement) {
                        Text("Linked transaction: ${transactions.firstOrNull { it.id == draft.transactionId }?.let { money(it.amount) } ?: draft.transactionId}")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && (isDelete || (amount.toDoubleOrNull() ?: 0.0) > 0.0) &&
                    (isDelete || runCatching { LocalDate.parse(date) }.isSuccess) &&
                    (!isTransaction || (rate.toDoubleOrNull() ?: -1.0) >= 0.0),
                onClick = {
                    onSave(draft.copy(
                        amount = amount,
                        direction = direction,
                        rate = rate,
                        date = date,
                        note = note
                    ))
                }
            ) {
                Text(
                    when {
                        isInterestDelete -> if (autoApprovalActive) "Delete" else "Send delete request"
                        isDelete -> "Submit delete request"
                        autoApprovalActive -> if (draft.targetId == null) "Add" else "Update"
                        isInterestEdit -> "Send for Approval"
                        else -> "Submit for approval"
                    }
                )
            }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isInterestEdit && draft.targetId != null) {
                    TextButton(
                        enabled = !busy,
                        onClick = { onDelete(draft.targetId) }
                    ) {
                        Text("Delete", color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = if (isInterestModal) Color(0xFF64748B) else MaterialTheme.colorScheme.primary)
                }
            }
        }
    )
}


@Composable
private fun OnlinePartyDateField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val initialDate = runCatching { LocalDate.parse(value) }.getOrElse {
        LocalDate.now(ZoneId.of("Asia/Kolkata"))
    }
    val displayDate = remember(value) {
        runCatching {
            LocalDate.parse(value).format(
                DateTimeFormatter.ofPattern("dd MMM yyyy", java.util.Locale.getDefault())
            )
        }.getOrDefault(value)
    }

    Box(modifier = modifier) {
        OutlinedTextField(
            value = displayDate,
            onValueChange = {},
            modifier = Modifier.fillMaxWidth(),
            readOnly = true,
            label = { Text("Date") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp)
        )
        Box(
            modifier = Modifier.matchParentSize().clickable {
                DatePickerDialog(
                    context,
                    { _, year, month, day ->
                        onValueChange(LocalDate.of(year, month + 1, day).toString())
                    },
                    initialDate.year, initialDate.monthValue - 1, initialDate.dayOfMonth
                ).show()
            }
        )
    }
}

private fun requestSummary(request: OnlinePartyRequest): String {
    val data = request.proposedData
    val parts = mutableListOf<String>()

    data["amount"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.let {
        parts += "Amount: ${money(it)}"
    }
    data["type_from_creator"]?.jsonPrimitive?.contentOrNull?.let {
        parts += "Creator direction: $it"
    }
    data["annual_interest_rate"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.let {
        parts += "Interest rate: ${String.format(java.util.Locale.US, "%.2f", it)}%"
    }

    val dateValue = data["transaction_date_ms"]?.jsonPrimitive?.contentOrNull
        ?: data["settlement_date_ms"]?.jsonPrimitive?.contentOrNull
    dateValue?.toLongOrNull()?.let {
        parts += "Date: ${formatPartyDate(it)}"
    }

    data["note"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
        parts += "Note: $it"
    }

    return parts.joinToString(" · ").ifBlank { "No additional details" }
}

/** Mirrors the Online Party SQL interest engine for one transaction, using Asia/Kolkata day boundaries. */
private fun calculateOnlinePartyTransactionInterest(
    transaction: OnlinePartyTransaction,
    settlements: List<OnlinePartySettlement>,
    asOfMillis: Long = System.currentTimeMillis()
): Double {
    if (transaction.amount <= 0.0 || transaction.annualInterestRate <= 0.0 || transaction.transactionDateMs <= 0L) {
        return 0.0
    }
    val zone = ZoneId.of("Asia/Kolkata")
    fun localDay(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    val startDay = localDay(transaction.transactionDateMs)
    val asOfDay = localDay(asOfMillis)
    var segmentDay = startDay
    var principal = transaction.amount
    var interest = 0.0

    settlements.asSequence()
        .filter { it.amount > 0.0 }
        .map { it to localDay(it.settlementDateMs) }
        .filter { (_, day) -> !day.isBefore(startDay) && day.isBefore(asOfDay) }
        .sortedWith(compareBy<Pair<OnlinePartySettlement, LocalDate>> { it.second }.thenBy { it.first.id })
        .forEach { (settlement, settlementDay) ->
            if (principal > 0.0) {
                val days = java.time.temporal.ChronoUnit.DAYS.between(segmentDay, settlementDay).coerceAtLeast(0L)
                interest += principal * transaction.annualInterestRate * days / (365.0 * 100.0)
                principal = (principal - settlement.amount).coerceAtLeast(0.0)
                segmentDay = settlementDay
            }
        }

    if (principal > 0.0 && segmentDay.isBefore(asOfDay)) {
        val days = java.time.temporal.ChronoUnit.DAYS.between(segmentDay, asOfDay).coerceAtLeast(0L)
        interest += principal * transaction.annualInterestRate * days / (365.0 * 100.0)
    }
    return interest
}

private fun partyTitle(connection: OnlinePartyConnection, userId: String?): String =
    if (connection.inviterUserId == userId) connection.inviteeEmail else "Online Party"

private fun money(value: Double): String {
    val formatted = java.text.DecimalFormat(
        "#,##0.##",
        java.text.DecimalFormatSymbols(java.util.Locale.US)
    ).format(value)
    return CurrencySettings.symbol + formatted
}

private fun formatPartyDate(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.of("Asia/Kolkata"))
        .format(DateTimeFormatter.ofPattern("dd MMM yyyy"))

private fun formatPartyDateInput(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.of("Asia/Kolkata")).toLocalDate().toString()


@Composable
private fun OnlinePartyTransactionEditPage(
    transaction: OnlinePartyTransaction,
    currentUserId: String,
    busy: Boolean,
    autoApprovalActive: Boolean,
    onBack: () -> Unit,
    onSave: (PartyEntryDraft) -> Unit,
    onDelete: (String) -> Unit
) {
    var amount by remember(transaction.id) { mutableStateOf(transaction.amount.toString()) }
    var rate by remember(transaction.id) { mutableStateOf(transaction.annualInterestRate.toString()) }
    val originalDirection = remember(transaction.id) {
        viewerDirection(transaction.createdBy, transaction.typeFromCreator, currentUserId)
    }
    var direction by remember(transaction.id) { mutableStateOf(originalDirection) }
    val originalDate = remember(transaction.id) { formatPartyDateInput(transaction.transactionDateMs) }
    var date by remember(transaction.id) { mutableStateOf(originalDate) }
    var note by remember(transaction.id) { mutableStateOf(transaction.note) }
    var confirmDelete by remember { mutableStateOf(false) }

    val amountValue = amount.toDoubleOrNull()
    val rateValue = rate.toDoubleOrNull()
    val valid = amountValue != null && amountValue > 0.0 &&
        rateValue != null && rateValue >= 0.0 &&
        runCatching { LocalDate.parse(date) }.isSuccess
    val hasChanges =
        (amountValue != null && kotlin.math.abs(amountValue - transaction.amount) > 0.000001) ||
        (rateValue != null && kotlin.math.abs(rateValue - transaction.annualInterestRate) > 0.000001) ||
        direction != originalDirection ||
        date != originalDate ||
        note != transaction.note

    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(usePlatformDefaultWidth = true)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = Color.White,
            tonalElevation = 10.dp
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                Text(
                    "Edit Transaction",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF172033)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { direction = "GAVE" },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = if (direction == "GAVE") {
                            androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFE8EEF9),
                                contentColor = Color(0xFF1D3B70)
                            )
                        } else {
                            androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFF1F3F6),
                                contentColor = Color(0xFF475569)
                            )
                        }
                    ) { Text(if (direction == "GAVE") "✓ You Gave" else "You Gave") }
                    Button(
                        onClick = { direction = "GOT" },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = if (direction == "GOT") {
                            androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFE8EEF9),
                                contentColor = Color(0xFF1D3B70)
                            )
                        } else {
                            androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFF1F3F6),
                                contentColor = Color(0xFF475569)
                            )
                        }
                    ) { Text(if (direction == "GOT") "✓ You Got" else "You Got") }
                }
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter { c -> c.isDigit() || c == '.' } },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Amount") },
                    singleLine = true,
                    shape = RoundedCornerShape(15.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = rate,
                    onValueChange = { rate = it.filter { c -> c.isDigit() || c == '.' } },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Annual interest rate (%)") },
                    singleLine = true,
                    shape = RoundedCornerShape(15.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OnlinePartyDateField(date, { date = it }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Note (optional)") },
                    shape = RoundedCornerShape(15.dp),
                    maxLines = 3
                )
                TextButton(
                    onClick = { confirmDelete = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Delete Transaction", color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = onBack,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Cancel") }
                    Button(
                        onClick = {
                            onSave(PartyEntryDraft(
                                kind = "transaction",
                                targetId = transaction.id,
                                creatorId = transaction.createdBy,
                                amount = amount,
                                direction = direction,
                                rate = rate,
                                date = date,
                                note = note
                            ))
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !busy && valid && hasChanges,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            when {
                                busy -> "Sending..."
                                autoApprovalActive -> "Update"
                                else -> "Send for Approval"
                            }
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = Color.White,
            tonalElevation = 10.dp,
            titleContentColor = Color(0xFF172033),
            textContentColor = Color(0xFF64748B),
            title = {
                Text(if (autoApprovalActive) "Delete transaction?" else "Request transaction deletion?", fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    if (autoApprovalActive)
                        "This transaction will be deleted automatically. No further approval is required."
                    else
                        "This transaction will be deleted only after the connected party approves the request."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete(transaction.id)
                    },
                    enabled = !busy
                ) {
                    Text(if (autoApprovalActive) "Delete" else "Send Delete Request", color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Cancel", color = Color(0xFF64748B))
                }
            }
        )
    }
}

@Composable
private fun OnlinePartySettlementPage(
    transaction: OnlinePartyTransaction,
    settlements: List<OnlinePartySettlement>,
    currentUserId: String,
    busy: Boolean,
    errorMessage: String?,
    errorIsNetwork: Boolean,
    errorIsFriendly: Boolean,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (OnlinePartySettlement) -> Unit,
    onDelete: (String) -> Unit
) {
    val settled = settlements.sumOf { it.amount }
    val remaining = (transaction.amount - settled).coerceAtLeast(0.0)
    Column(
        Modifier.fillMaxSize()
            .background(Color.White)
            .padding(top = 24.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        if (!errorMessage.isNullOrBlank()) {
            if (errorIsNetwork || errorIsFriendly) {
                OnlinePartyMessageBanner(
                    message = errorMessage,
                    showRetry = errorIsNetwork,
                    onRetry = onRetry
                )
            } else {
                Text(errorMessage, color = MaterialTheme.colorScheme.error)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Settlement", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Transaction amount", style = MaterialTheme.typography.labelLarge)
                    Text(money(transaction.amount), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Already settled", style = MaterialTheme.typography.labelSmall)
                            Text(money(settled), fontWeight = FontWeight.SemiBold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Remaining", style = MaterialTheme.typography.labelSmall)
                            Text(money(remaining), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            Button(onClick = onAdd, modifier = Modifier.fillMaxWidth().height(50.dp), enabled = !busy && remaining > 0.0) {
                Text("Add Settlement")
            }
            if (settlements.isEmpty()) {
                Text("No settlements recorded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                settlements.sortedByDescending { it.settlementDateMs }.forEach { item ->
                    Card(Modifier.fillMaxWidth().clickable { onEdit(item) },
                        shape = RoundedCornerShape(19.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            val viewerType = viewerDirection(
                                transaction.createdBy, transaction.typeFromCreator, currentUserId
                            )
                            val settlementLabel = if (viewerType == "GAVE") "Received" else "Paid"
                            val settlementAccent = if (settlementLabel == "Received") {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(settlementLabel, color = settlementAccent,
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.labelLarge)
                                    Text(formatPartyDate(item.settlementDateMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(money(item.amount), fontWeight = FontWeight.Bold, color = settlementAccent)
                            }
                            if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun OnlinePartySettlementEditPage(
    draft: PartyEntryDraft,
    transactions: List<OnlinePartyTransaction>,
    settlements: List<OnlinePartySettlement>,
    busy: Boolean,
    autoApprovalActive: Boolean,
    onBack: () -> Unit,
    onSave: (PartyEntryDraft) -> Unit,
    onDelete: (String) -> Unit
) {
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var amount by remember(draft) { mutableStateOf(draft.amount) }
    var date by remember(draft) { mutableStateOf(draft.date) }
    var note by remember(draft) { mutableStateOf(draft.note) }

    val linked = transactions.firstOrNull { it.id == draft.transactionId }
    val alreadySettledExcludingCurrent = settlements
        .filter { it.transactionId == draft.transactionId && it.id != draft.targetId }
        .sumOf { it.amount }
    val remainingAllowed = linked?.let {
        (it.amount - alreadySettledExcludingCurrent).coerceAtLeast(0.0)
    } ?: 0.0
    val amountValue = amount.toDoubleOrNull()
    val exceedsRemaining = amountValue != null && amountValue > remainingAllowed + 0.000001
    val valid = amountValue != null && amountValue > 0.0 &&
        !exceedsRemaining && runCatching { LocalDate.parse(date) }.isSuccess
    val hasChanges = draft.targetId == null ||
        (amountValue != null && kotlin.math.abs(amountValue - (draft.amount.toDoubleOrNull() ?: 0.0)) > 0.000001) ||
        date != draft.date ||
        note != draft.note

    Dialog(onDismissRequest = onBack) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = Color.White,
            tonalElevation = 10.dp
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    if (draft.targetId == null) "Add Settlement" else "Edit Settlement",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF172033)
                )
                Text(
                    "Remaining amount: ${money(remainingAllowed)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF64748B)
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.filter { c -> c.isDigit() || c == '.' } },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Settlement amount") },
                    singleLine = true,
                    shape = RoundedCornerShape(15.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                if (exceedsRemaining) {
                    Text(
                        "Amount cannot exceed the remaining balance of ${money(remainingAllowed)}.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                OnlinePartyDateField(date, { date = it }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Note (optional)") },
                    shape = RoundedCornerShape(15.dp),
                    maxLines = 3
                )
                if (linked != null) {
                    Text(
                        "Transaction amount: ${money(linked.amount)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF64748B)
                    )
                }
                if (draft.targetId != null) {
                    TextButton(
                        onClick = { showDeleteConfirmation = true },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Delete", color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold)
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = onBack,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text("Cancel") }
                    Button(
                        onClick = { onSave(draft.copy(amount = amount, date = date, note = note)) },
                        modifier = Modifier.weight(1f),
                        enabled = !busy && valid && hasChanges,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            when {
                                busy -> "Sending..."
                                autoApprovalActive -> "Update"
                                else -> "Send for Approval"
                            }
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirmation && draft.targetId != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = Color.White,
            tonalElevation = 10.dp,
            titleContentColor = Color(0xFF172033),
            textContentColor = Color(0xFF64748B),
            title = {
                Text(if (autoApprovalActive) "Delete settlement?" else "Request settlement deletion?", fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    if (autoApprovalActive)
                        "This settlement will be deleted automatically. No further approval is required."
                    else
                        "This settlement will be sent to the connected party for approval. It will be removed only after approval."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmation = false
                        onDelete(draft.targetId)
                    },
                    enabled = !busy
                ) {
                    Text(if (autoApprovalActive) "Delete" else "Send Delete Request", color = Color(0xFFDC2626), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }) {
                    Text("Cancel", color = Color(0xFF64748B))
                }
            }
        )
    }
}

@Composable
private fun OnlinePartyMessageBanner(
    message: String,
    showRetry: Boolean,
    onRetry: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                message,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall
            )
            if (showRetry) {
                TextButton(onClick = onRetry) {
                    Text("Retry", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private fun isOnlinePartyDeletedAccessError(error: Throwable): Boolean {
    val messages = generateSequence(error) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
        .lowercase()
    return "permission denied" in messages &&
        ("online_party_requests" in messages || "42501" in messages)
}

private fun isOnlinePartyNetworkError(error: Throwable): Boolean {
    val chain = generateSequence(error) { it.cause }.toList()
    if (chain.any {
            it is java.io.IOException ||
                it.javaClass.name.contains("HttpRequestTimeout", ignoreCase = true) ||
                it.javaClass.name.contains("ConnectTimeout", ignoreCase = true) ||
                it.javaClass.name.contains("SocketTimeout", ignoreCase = true)
        }) return true

    val messages = chain.mapNotNull { it.message }
        .joinToString(" ")
        .lowercase()

    return listOf(
        "unable to resolve host",
        "no address associated with hostname",
        "failed to connect",
        "connection refused",
        "connection reset",
        "connection aborted",
        "network is unreachable",
        "software caused connection abort",
        "unexpected end of stream",
        "socket timeout",
        "timed out",
        "timeout",
        "no internet",
        "network error",
        "offline"
    ).any { it in messages }
}

private fun isAutoApprovalRequestAlreadyResolved(error: Throwable): Boolean =
    generateSequence(error) { it.cause }
        .mapNotNull { it.message }
        .any {
            it.contains(
                "This Auto Approval request is no longer pending",
                ignoreCase = true
            )
        }

private fun friendlyOnlinePartyValidationMessage(error: Throwable): String? {
    val messages = generateSequence(error) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
        .lowercase()

    return when {
        "edited principal cannot be lower than active settlements" in messages ->
            "The principal amount cannot be lower than the total of active settlements. Please increase the principal amount or review the existing settlements."

        "a matching pending change already exists" in messages ||
        "idempotency key was already used" in messages ->
            "A request for this Settlement is already pending. Please wait for the existing request to be approved or rejected before submitting another change."

        "active settlement not found in this connection" in messages ||
        "cannot delete transaction with active settlements" in messages ||
        "transaction has active settlements" in messages ->
            "This transaction has active settlements. Delete those settlements first, then try deleting the transaction."

        else -> null
    }
}

private fun isFriendlyOnlinePartyValidationError(error: Throwable): Boolean =
    friendlyOnlinePartyValidationMessage(error) != null

/**
 * Converts server-side interest-limit validation into a user-facing message.
 * The request remains pending because the approval transaction is rolled back.
 */
private fun interestApprovalLimitMessage(error: Throwable): String? {
    val messages = generateSequence(error) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")

    val normalized = messages.lowercase()
    val isInterestLimitError =
        "interest amount exceeds the remaining available balance" in normalized ||
        "edited interest amount exceeds the remaining available balance" in normalized

    if (!isInterestLimitError) return null

    val maximum = Regex("""(?i)maximum allowed:\s*([0-9]+(?:\.[0-9]+)?)""")
        .find(messages)
        ?.groupValues
        ?.getOrNull(1)
        ?.toDoubleOrNull()

    return if (maximum != null) {
        "Approval not completed. The remaining interest balance is ${money(maximum)}. " +
            "This request is still pending. Please review the latest balance or reject the request."
    } else {
        "Approval not completed because this request exceeds the remaining interest balance. " +
            "This request is still pending. Please review the latest balance or reject the request."
    }
}

/**
 * Converts the server-side outstanding-principal validation into a clear
 * approval message. Other errors are preserved for troubleshooting.
 */
private fun settlementApprovalErrorMessage(error: Throwable): String {
    val messages = generateSequence(error) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
        .lowercase()

    return when {
        "edited principal cannot be lower than active settlements" in messages ->
            "The principal amount cannot be lower than the total of active settlements. Please increase the principal amount or review the existing settlements."
        "settlement amount exceeds the outstanding principal" in messages ||
            "edited settlement exceeds the outstanding principal" in messages ->
            "This settlement cannot be approved because another approved settlement has already reduced the outstanding balance. Please review the latest balance. This request is still pending; you can reject it if it is no longer valid."
        else -> error.message ?: "Could not process the approval. Please try again."
    }
}

private fun isAlreadyAddedOnlinePartyError(error: Throwable): Boolean {
    val messages = generateSequence(error) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
        .lowercase()

    return listOf(
        "already added",
        "already connected",
        "already exists",
        "connection already exists",
        "active or pending online party connection",
        "pending invitation already exists",
        "duplicate key value violates unique constraint"
    ).any { it in messages }
}

