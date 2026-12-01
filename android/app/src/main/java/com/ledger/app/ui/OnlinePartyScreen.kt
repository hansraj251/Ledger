package com.ledger.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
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
    val repository = remember(context) { OnlinePartyRepository(context) }
    val scope = rememberCoroutineScope()
    var currentUserId by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<OnlinePartyConnection?>(null) }
    var partyDisplayName by remember { mutableStateOf<String?>(null) }
    var ledger by remember { mutableStateOf<OnlinePartyLedgerData?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var inviteDialog by remember { mutableStateOf(openInviteOnStart) }
    var inviteEmail by remember { mutableStateOf("") }
    var entryDraft by remember { mutableStateOf<PartyEntryDraft?>(null) }
    var responseNote by remember { mutableStateOf("") }
    var showInterestAccount by remember { mutableStateOf(false) }

    fun refreshLedger(connection: OnlinePartyConnection) {
        scope.launch {
            loading = true
            error = null
            try {
                ledger = withContext(Dispatchers.IO) { repository.loadLedger(connection.id) }
            } catch (e: Exception) {
                error = e.message ?: "Unable to load this party ledger."
            } finally {
                loading = false
            }
        }
    }

    fun submitEntry(updated: PartyEntryDraft) {
        val connection = selected ?: return
        scope.launch {
            busy = true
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
                    else -> "settlement_delete" to updated.targetId
                }
                val finalPayload = if (requestType.endsWith("_delete")) repository.payload { } else payload
                withContext(Dispatchers.IO) {
                    repository.submitRequest(connection.id, requestType, target, finalPayload)
                }
                entryDraft = null
                refreshLedger(connection)
            } catch (e: Exception) {
                error = e.message ?: "Could not submit request."
            } finally {
                busy = false
            }
        }
    }

    // Resolve the requested connection and fetch its ledger in one background
    // operation. Do not publish an intermediate connections-list state.
    LaunchedEffect(initialConnectionId, openInviteOnStart) {
        if (initialConnectionId == null) {
            loading = false
        } else {
            loading = true
            error = null
            selected = null
            ledger = null
            try {
                val resolvedUserId = withContext(Dispatchers.IO) { repository.currentUserId() }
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
                if (refreshedConnection == null || refreshedLedger == null) {
                    if (cachedConnection == null || cachedLedger == null) {
                        error = "This Online Party could not be opened. It may no longer be available."
                    }
                } else {
                    repository.cacheLedger(resolvedUserId, initialConnectionId, refreshedLedger)
                    val refreshedOtherUserId = if (refreshedConnection.inviterUserId == resolvedUserId) {
                        refreshedConnection.inviteeUserId
                    } else {
                        refreshedConnection.inviterUserId
                    }
                    partyDisplayName = refreshedOtherUserId?.let { refreshedNames[it] } ?: partyDisplayName
                    ledger = refreshedLedger
                    selected = refreshedConnection
                }
            } catch (e: Exception) {
                error = e.message ?: "Unable to open this Online Party."
            } finally {
                loading = false
            }
        }
    }

    BackHandler {
        if (showInterestAccount) {
            showInterestAccount = false
        } else {
            onBack()
        }
    }

    val userId = currentUserId
    val activeConnection = selected

    // A direct connection route must never compose the generic Online Party
    // page or toolbar. Resolve the connection and ledger off-screen first.
    if (initialConnectionId != null && (activeConnection?.id != initialConnectionId || ledger == null)) {
        if (!loading) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    error ?: "This Online Party could not be opened.",
                    color = MaterialTheme.colorScheme.error
                )
                TextButton(onClick = onBack) { Text("Back to Ledger Home") }
            }
        } else {
            // Keep the destination surface stable while background lookup runs.
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        }
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(if (showInterestAccount) "Interest Account" else partyDisplayName?.takeIf { it.isNotBlank() } ?: activeConnection?.let { partyTitle(it, userId) } ?: if (openInviteOnStart) "Add Online Party" else "Online Party")
                        if (showInterestAccount && activeConnection != null) {
                            Text(partyTitle(activeConnection, userId), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    }
                }
            )
        },
    ) { padding ->
        val contentModifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)
        if (showInterestAccount && activeConnection != null && ledger != null && userId != null) {
            OnlinePartyInterestAccountPage(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(padding),
                partyTitle = partyDisplayName?.takeIf { it.isNotBlank() } ?: partyTitle(activeConnection, userId),
                data = ledger!!,
                currentUserId = userId,
                busy = busy,
                errorMessage = error,
                onAdd = { draft -> submitEntry(draft) },
                onEdit = { draft -> entryDraft = draft },
                onDelete = { id -> entryDraft = PartyEntryDraft(kind = "delete_interest", targetId = id) }
            )
        } else Column(
            modifier = if (activeConnection != null) contentModifier.verticalScroll(rememberScrollState())
            else contentModifier,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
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
                val balanceAccent = when {
                    hasReceivable -> MaterialTheme.colorScheme.error
                    hasPayable -> MaterialTheme.colorScheme.tertiary
                    else -> MaterialTheme.colorScheme.primary
                }

                Text(
                    "All amounts are shared with the connected party only after approval.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Main balance card follows the visual hierarchy of the Offline Party ledger.
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(26.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    balanceLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = balanceAccent
                                )
                                Text(
                                    "Current balance",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { showInterestAccount = true }) {
                                Text("Int.")
                            }
                        }
                        Text(
                            money(balanceValue),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = balanceAccent
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text("Receivable Int.", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(money(position.remainingReceivable), fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.error)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Payable Int.", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(money(position.remainingPayable), fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.tertiary)
                            }
                        }
                    }
                }

                OnlinePartyTransactionComposer(
                    busy = busy,
                    onSubmit = { draft -> submitEntry(draft) }
                )

                val myPendingRequests = data.requests.filter {
                    it.requesterId == userId && it.status == "pending"
                }
                if (myPendingRequests.isNotEmpty()) {
                    Text("Awaiting the other party", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    myPendingRequests.forEach { request ->
                        Card(
                            Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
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
                    OutlinedTextField(
                        value = responseNote,
                        onValueChange = { responseNote = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Response note (optional)") },
                        singleLine = true
                    )
                    itemsForApprovals(
                        pending = pendingForMe,
                        onRespond = { requestId, approve ->
                            scope.launch {
                                busy = true
                                try {
                                    withContext(Dispatchers.IO) {
                                        repository.respondRequest(requestId, approve, responseNote)
                                    }
                                    refreshLedger(activeConnection)
                                } catch (e: Exception) { error = e.message }
                                finally { busy = false; responseNote = "" }
                            }
                        }
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Transactions", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.weight(1f))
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
                        Modifier.fillMaxWidth(),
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
                                Text("Int. ${transaction.annualInterestRate}% p.a.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (settledAmount > 0.0) {
                                    Text("Settled ${money(settledAmount)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Remaining ${money(outstandingPrincipal)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(formatPartyDate(transaction.transactionDateMs),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (transaction.note.isNotBlank()) Text(transaction.note, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    TextButton(onClick = {
                                        entryDraft = PartyEntryDraft(
                                            kind = "transaction", targetId = transaction.id,
                                            creatorId = transaction.createdBy, amount = transaction.amount.toString(),
                                            direction = viewerType, rate = transaction.annualInterestRate.toString(),
                                            date = formatPartyDateInput(transaction.transactionDateMs), note = transaction.note
                                        )
                                    }) { Text("Request edit") }
                                    TextButton(onClick = {
                                        entryDraft = PartyEntryDraft(kind = "delete_transaction", targetId = transaction.id)
                                    }) { Text("Request delete", color = MaterialTheme.colorScheme.error) }
                                    TextButton(onClick = {
                                        entryDraft = PartyEntryDraft(kind = "settlement", transactionId = transaction.id)
                                    }) { Text("Add settlement") }
                                }
                                data.settlements.filter { it.transactionId == transaction.id }.forEach { settlement ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("Settlement ${money(settlement.amount)} · ${formatPartyDate(settlement.settlementDateMs)}",
                                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                        TextButton(onClick = {
                                            entryDraft = PartyEntryDraft(
                                                kind = "settlement", targetId = settlement.id,
                                                transactionId = settlement.transactionId, amount = settlement.amount.toString(),
                                                date = formatPartyDateInput(settlement.settlementDateMs), note = settlement.note
                                            )
                                        }) { Text("Edit") }
                                        TextButton(onClick = {
                                            entryDraft = PartyEntryDraft(kind = "delete_settlement", targetId = settlement.id)
                                        }) { Text("Delete") }
                                    }
                                }
                            }
                        }
                    }
                }

                val recentMyRequests = data.requests.filter {
                    it.requesterId == userId && it.status != "pending"
                }.take(5)
                if (recentMyRequests.isNotEmpty()) {
                    Text("Recent request updates", fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium)
                    recentMyRequests.forEach { request ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(request.requestType.replace('_', ' ').replaceFirstChar { it.uppercase() },
                                        Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                    Text(request.status.replaceFirstChar { it.uppercase() },
                                        color = if (request.status == "rejected") MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.tertiary,
                                        style = MaterialTheme.typography.labelMedium)
                                }
                                Text(requestSummary(request), style = MaterialTheme.typography.bodySmall)
                                request.rejectionReason?.takeIf { it.isNotBlank() }?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error)
                                }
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
                            try {
                                withContext(Dispatchers.IO) { repository.sendInvitation(inviteEmail) }
                                inviteDialog = false
                                inviteEmail = ""
                                onBack()
                            } catch (e: Exception) { error = e.message }
                            finally { busy = false }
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

    entryDraft?.let { draft ->
        PartyEntryDialog(
            draft = draft,
            transactions = ledger?.transactions.orEmpty(),
            busy = busy,
            onDismiss = { entryDraft = null },
            onSave = { updated -> submitEntry(updated) }
        )
    }
}

@Composable
private fun OnlinePartyTransactionComposer(
    busy: Boolean,
    onSubmit: (PartyEntryDraft) -> Unit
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
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("New transaction", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Record money received or paid", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Approval required", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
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
                    modifier = Modifier.weight(1.25f), label = { Text("Amount") }, singleLine = true)
                OutlinedTextField(rate, { rate = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    modifier = Modifier.weight(0.75f), label = { Text("Rate (%)") }, singleLine = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(date, { date = it }, modifier = Modifier.weight(1f),
                    label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(note, { note = it }, modifier = Modifier.weight(1f),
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
            ) { Text(if (busy) "Submitting..." else "Request Approval") }
            Text("The transaction enters the confirmed ledger only after the other party approves it.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    errorMessage: String?,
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
    val amountValue = amount.toDoubleOrNull()
    val canSubmit = !busy && amountValue != null && amountValue > 0.0 &&
        amountValue <= maximum + 0.0000001 && runCatching { LocalDate.parse(date) }.isSuccess

    LazyColumn(
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!errorMessage.isNullOrBlank()) {
            item { Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InterestMetricCard("Total Receivable Int.", money(position.accruedReceivable), MaterialTheme.colorScheme.error, Modifier.weight(1f))
                InterestMetricCard("Total Int. Received", money(position.interestYouGot), MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
            }
        }
        item {
            InterestMetricCard("Receivable Int.", money(position.remainingReceivable), MaterialTheme.colorScheme.error, Modifier.fillMaxWidth())
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                InterestMetricCard("Total Payable Int.", money(position.accruedPayable), MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                InterestMetricCard("Total Int. Paid", money(position.interestYouGave), MaterialTheme.colorScheme.error, Modifier.weight(1f))
            }
        }
        item {
            InterestMetricCard("Payable Int.", money(position.remainingPayable), MaterialTheme.colorScheme.tertiary, Modifier.fillMaxWidth())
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
                            onClick = { direction = "GAVE" },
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
                            onClick = { direction = "GOT" },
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
                        singleLine = true
                    )
                    Text("Maximum allowed: ${money(maximum)}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(value = date, onValueChange = { date = it },
                            modifier = Modifier.weight(1f), label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
                        OutlinedTextField(value = note, onValueChange = { note = it },
                            modifier = Modifier.weight(1f), label = { Text("Note") }, singleLine = true)
                    }
                    Button(
                        onClick = {
                            onAdd(PartyEntryDraft(kind = "interest", amount = amount, direction = direction, date = date, note = note))
                            amount = ""
                            note = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = canSubmit
                    ) { Text(if (busy) "Submitting..." else "Request Interest Approval") }
                    Text("The other party must approve this entry before it is recorded.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Text("Interest History", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        if (data.interestEntries.isEmpty()) {
            item { Text("No interest account entries yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(data.interestEntries, key = { it.id }) { entry ->
            val viewerType = viewerDirection(entry.createdBy, entry.typeFromCreator, currentUserId)
            val accent = if (viewerType == "GOT") MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error
            Card(
                modifier = Modifier.fillMaxWidth(),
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
                    Row {
                        TextButton(onClick = {
                            onEdit(PartyEntryDraft(kind = "interest", targetId = entry.id, creatorId = entry.createdBy,
                                amount = entry.amount.toString(), direction = viewerType,
                                date = formatPartyDateInput(entry.transactionDateMs), note = entry.note))
                        }) { Text("Request edit") }
                        TextButton(onClick = { onDelete(entry.id) }) { Text("Request delete", color = MaterialTheme.colorScheme.error) }
                    }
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
    onRespond: (String, Boolean) -> Unit
) {
    pending.forEach { request ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(request.requestType.replace('_', ' ').replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.SemiBold)
                Text(requestSummary(request), style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { onRespond(request.id, true) }) { Text("Approve") }
                    TextButton(onClick = { onRespond(request.id, false) }) { Text("Reject") }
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
    onDismiss: () -> Unit,
    onSave: (PartyEntryDraft) -> Unit
) {
    var amount by remember(draft) { mutableStateOf(draft.amount) }
    var direction by remember(draft) { mutableStateOf(draft.direction) }
    var rate by remember(draft) { mutableStateOf(draft.rate) }
    var date by remember(draft) { mutableStateOf(draft.date) }
    var note by remember(draft) { mutableStateOf(draft.note) }
    val isDelete = draft.kind.startsWith("delete_")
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
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isDelete) {
                    Text("This change will take effect only after the other party approves it.")
                } else {
                    OutlinedTextField(amount, { amount = it }, label = { Text("Amount") }, singleLine = true)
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
                        OutlinedTextField(rate, { rate = it }, label = { Text("Annual interest rate (%)") }, singleLine = true)
                    }
                    OutlinedTextField(date, { date = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
                    OutlinedTextField(note, { note = it }, label = { Text("Note") })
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
            ) { Text(if (isDelete) "Submit delete request" else "Submit for approval") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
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

private fun partyTitle(connection: OnlinePartyConnection, userId: String?): String =
    if (connection.inviterUserId == userId) connection.inviteeEmail else "Connected party"

private fun money(value: Double): String =
    CurrencySettings.symbol + String.format(java.util.Locale.US, "%,.2f", value)

private fun formatPartyDate(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.of("Asia/Kolkata"))
        .format(DateTimeFormatter.ofPattern("dd MMM yyyy"))

private fun formatPartyDateInput(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.of("Asia/Kolkata")).toLocalDate().toString()
