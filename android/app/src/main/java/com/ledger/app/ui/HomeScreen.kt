package com.ledger.app.ui

import com.ledger.app.property.PropertyRepository
import com.ledger.app.property.PropertyAdminOnlineStats

import com.ledger.app.chat.ChatRepository
import com.ledger.app.chat.ChatLinkedContact

import com.ledger.app.cloudgroup.CloudAuthManager
import com.ledger.app.cloudgroup.CloudAuthenticatedUser
import com.ledger.app.cloudgroup.CloudGroup
import com.ledger.app.cloudgroup.CloudGroupRepository
import com.ledger.app.cloudgroup.CloudGroupCache
import com.ledger.app.onlineparty.OnlinePartyRequest
import com.ledger.app.cloudgroup.CloudGroupBalanceCalculator
import com.ledger.app.cloudgroup.CloudSupabaseRemoteDataSource
import com.ledger.app.attendance.AttendanceOwnerRepository
import com.ledger.app.attendance.AttendanceInviteRecord
import com.ledger.app.attendance.AttendanceRepository
import com.ledger.app.supplier.SupplierOrderRepository
import com.ledger.app.supplier.SupplierInviteRecord
import com.ledger.app.onlineparty.OnlinePartyRepository
import com.ledger.app.onlineparty.OnlinePartyConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import com.ledger.app.data.CurrencySettings
import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.sp
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.width

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import coil.compose.AsyncImage
import androidx.compose.ui.unit.dp
import com.ledger.app.data.PartyEntity
import com.ledger.app.data.StaffEntity
import com.ledger.app.data.SalaryRevisionEntity
import com.ledger.app.data.LedgerDatabaseProvider
import com.ledger.app.data.LedgerRepository
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType

private data class HomeApprovalInboxItem(
    val id: String,
    val source: String,
    val title: String,
    val detail: String,
    val connectionId: String? = null,
    val groupId: String? = null,
    val requestId: String,
    val outgoing: Boolean
)

private fun loadCachedHomeApprovalInbox(
    prefs: android.content.SharedPreferences,
    userId: String?,
    bucket: String
): List<HomeApprovalInboxItem> {
    if (userId.isNullOrBlank()) return emptyList()
    val raw = prefs.getString("user_${userId}_$bucket", null) ?: return emptyList()
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                fun nullableString(key: String): String? =
                    if (item.isNull(key)) null else item.optString(key).takeIf { it.isNotBlank() }
                add(
                    HomeApprovalInboxItem(
                        id = item.getString("id"),
                        source = item.getString("source"),
                        title = item.getString("title"),
                        detail = item.getString("detail"),
                        connectionId = nullableString("connectionId"),
                        groupId = nullableString("groupId"),
                        requestId = item.getString("requestId"),
                        outgoing = item.optBoolean("outgoing", false)
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

private fun saveCachedHomeApprovalInbox(
    prefs: android.content.SharedPreferences,
    userId: String?,
    bucket: String,
    items: List<HomeApprovalInboxItem>
) {
    if (userId.isNullOrBlank()) return
    val array = JSONArray()
    items.forEach { item ->
        array.put(
            JSONObject().apply {
                put("id", item.id)
                put("source", item.source)
                put("title", item.title)
                put("detail", item.detail)
                put("connectionId", item.connectionId ?: JSONObject.NULL)
                put("groupId", item.groupId ?: JSONObject.NULL)
                put("requestId", item.requestId)
                put("outgoing", item.outgoing)
            }
        )
    }
    prefs.edit().putString("user_${userId}_$bucket", array.toString()).apply()
}

@Composable
fun HomeScreen(
    viewModel: LedgerViewModel,
    onPartyClick: (PartyEntity) -> Unit,
    onProfileClick: () -> Unit,
    onReportsClick: () -> Unit,
    onDailyExpenseClick: () -> Unit,
    onCalculateClick: () -> Unit = {},
    onWriteClick: () -> Unit = {},
    onDailyExpenseReportClick: () -> Unit,
    onGroupSharingClick: () -> Unit,
    onGroupClick: (Long) -> Unit,
    onOnlineGroupClick: (String) -> Unit = {},
    onOnlineGroupApprovalClick: (String, String) -> Unit = { groupId, _ -> onOnlineGroupClick(groupId) },
    onOnlineGroupLongClick: (String) -> Unit = {},
    onOnlinePartyClick: () -> Unit = {},
    onOnlinePartyConnectionClick: (String) -> Unit = {},
    isPremium: Boolean,
    premiumPrice: String,
    onUpgradeClick: () -> Unit,

    onDataChanged: () -> Unit,
    onGroupLongClick: (Long) -> Unit = { onGroupClick(it) },
    openSidebarOnLaunch: Boolean = false,
    onSidebarLaunchHandled: () -> Unit = {},
    autoSyncOff: Boolean = false,
    onAutoSyncOff: () -> Unit = {},
    onAutoSyncOn: () -> Unit = {},
    onActivityClick: () -> Unit = {},
    onHelpClick: () -> Unit = {},

    onStaffClick: (Long) -> Unit = {},
    onStaffLongClick: (Long) -> Unit = { onStaffClick(it) },
    onDriveConnectionRequired: () -> Unit = {},
    onAttendanceClick: () -> Unit = {},
    onStaffManagementClick: () -> Unit = {},
    onOnlineAccountSessionReady: (String?) -> Unit = {},
    onAttendanceDataChanged: () -> Unit = {},
    showOwnerAttendanceReport: Boolean = false,
    attendanceTodayPresent: Int = 0,
    attendanceTodayAbsent: Int = 0,
    attendanceTodayTotal: Int = 0,
    hasAttendanceAccess: Boolean = false,
    onStaffAttendanceClick: () -> Unit = {},
    pendingAttendanceInvites: List<AttendanceInviteRecord> = emptyList(),
    attendanceInviteBusy: Boolean = false,
    onAttendanceInviteAccept: (String) -> Unit = {},
    onAttendanceInviteReject: (String) -> Unit = {},
    showAttendanceInvitesInUpdates: Boolean = false,

onSalesClick: () -> Unit = {},
    onPlayClick: () -> Unit = {},
    onSupplyClick: () -> Unit = {},
    onChatClick: () -> Unit = {},
    onFeatureClick: () -> Unit = {},
    navigationSelectedTab: String = "parties",
    hidePartyAndGroupSections: Boolean = false,
    ledgerPartyGroupOnlySections: Boolean = false,
    hideReceivablePayableCards: Boolean = false,
    hideStaffAttendanceCard: Boolean = false,
    hideStaffSection: Boolean = false,
    hideHomeDashboardCards: Boolean = false,
    onLedgerClick: () -> Unit = {},
    onBusinessClick: () -> Unit = {},
    onPropertyClick: () -> Unit = {},
    onReadClick: () -> Unit = {},
    onHomeClick: () -> Unit = {}) {
    var profileName by rememberSaveable {
        mutableStateOf("")
    }

    var partyName by rememberSaveable {
        mutableStateOf("")
    }

    var partyMobile by rememberSaveable {
        mutableStateOf("")
    }
    var partyEmail by rememberSaveable {
        mutableStateOf("")
    }
    var isStudentMode by rememberSaveable {
        mutableStateOf(false)
    }

    var isSavingParty by rememberSaveable {
        mutableStateOf(false)
    }

    val uiState by viewModel.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    var staffMembers by remember { mutableStateOf<List<StaffEntity>>(emptyList()) }
    var showAddStaffDialog by rememberSaveable { mutableStateOf(false) }
    var showAddAttendanceStaffDialog by rememberSaveable { mutableStateOf(false) }
    var attendanceStaffName by rememberSaveable { mutableStateOf("") }
    var attendanceStaffEmail by rememberSaveable { mutableStateOf("") }
    var attendanceStaffError by remember { mutableStateOf<String?>(null) }
    var isSavingAttendanceStaff by remember { mutableStateOf(false) }
    var newStaffName by rememberSaveable { mutableStateOf("") }
    var newStaffMobile by rememberSaveable { mutableStateOf("") }
    var newStaffRole by rememberSaveable { mutableStateOf("") }
    var newStaffSalary by rememberSaveable { mutableStateOf("") }
    var newStaffJoiningDate by rememberSaveable { mutableStateOf(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())) }
    var isSavingStaff by remember { mutableStateOf(false) }
    var attendanceSetupError by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val managementSummaryPrefs = remember(context) {
        context.getSharedPreferences(
            "ledger_home_management_summary",
            android.content.Context.MODE_PRIVATE
        )
    }
    val managementSummaryMonthKey = java.time.YearMonth.now().toString()

    val salesSummaryDatabase = remember(context) {
        LedgerDatabaseProvider.get(context)
    }
    var salesSummaryRefreshTrigger by remember { mutableStateOf(0) }
    var thisMonthSalesTotal by remember(managementSummaryPrefs, managementSummaryMonthKey) {
        mutableStateOf(
            managementSummaryPrefs.getString(
                "sales_total_$managementSummaryMonthKey", null
            )?.toDoubleOrNull() ?: 0.0
        )
    }
    var thisMonthPurchaseTotal by remember(managementSummaryPrefs, managementSummaryMonthKey) {
        mutableStateOf(
            managementSummaryPrefs.getString(
                "purchase_total_$managementSummaryMonthKey", null
            )?.toDoubleOrNull() ?: 0.0
        )
    }
    var stockItemCount by remember(managementSummaryPrefs) {
        mutableStateOf(managementSummaryPrefs.getInt("stock_item_count", 0))
    }
    var lowStockItemCount by remember(managementSummaryPrefs) {
        mutableStateOf(managementSummaryPrefs.getInt("low_stock_item_count", 0))
    }
    val salesSummaryCurrencyFormat = remember {
        java.text.NumberFormat.getCurrencyInstance(java.util.Locale("en", "IN")).apply {
            minimumFractionDigits = 0
            maximumFractionDigits = 0
        }
    }

    val cloudAuthManager = remember(context) {
        CloudAuthManager(context.applicationContext)
    }
    val cloudGroupRepository = remember {
        CloudGroupRepository(CloudSupabaseRemoteDataSource())
    }

    val cloudGroupCache = remember(context) {
        CloudGroupCache(context.applicationContext)
    }
    val cloudUser by com.ledger.app.cloudgroup.CloudOnlineSession.user.collectAsState()
    val onlineSessionResolved by com.ledger.app.cloudgroup.CloudOnlineSession.initialized.collectAsState()
    // Never expose the previous account's group snapshot while auth is restoring.
    val cachedOnlineGroups = remember(cloudGroupCache, onlineSessionResolved, cloudUser?.userId) {
        if (onlineSessionResolved) {
            cloudUser?.userId?.let(cloudGroupCache::loadGroups)
        } else {
            null
        }
    }
    val hasValidatedInternet by remember(context) {
        com.ledger.app.chat.ChatConnectivityMonitor(context).observe()
    }.collectAsState(initial = false)
    val supplierOrderRepository = remember { SupplierOrderRepository() }
    var pendingSupplierInvites by remember { mutableStateOf(emptyList<SupplierInviteRecord>()) }
    var pendingOutgoingSupplierInvites by remember { mutableStateOf(emptyList<SupplierInviteRecord>()) }
    var supplierConnectionCount by remember { mutableStateOf(0) }
    var supplierBuyerCount by remember { mutableStateOf(0) }
    var supplierSupplierCount by remember { mutableStateOf(0) }
    var supplierPendingApprovalCount by remember { mutableStateOf(0) }
    var supplierPendingDeliveryCount by remember { mutableStateOf(0) }
    var pendingBuyerRequestCount by remember { mutableStateOf(0) }
    var pendingOutgoingSupplierRequestCount by remember { mutableStateOf(0) }
    val hasLedgerOnlineAccount = cloudUser != null ||
        (!onlineSessionResolved && cloudAuthManager.currentUser()?.userId?.isNotBlank() == true)
    val supplierSummaryPrefs = remember(context) {
        context.getSharedPreferences("ledger_supplier_home_summary", android.content.Context.MODE_PRIVATE)
    }
    var showAddSupplierDialog by rememberSaveable { mutableStateOf(false) }
    var newSupplierName by rememberSaveable { mutableStateOf("") }
    var newSupplierEmail by rememberSaveable { mutableStateOf("") }
    var supplierDialogError by remember { mutableStateOf<String?>(null) }
    var supplierDialogBusy by remember { mutableStateOf(false) }
    val onlinePartyRepository = remember(context) { OnlinePartyRepository(context) }
    val cachedOnlinePartyUserId = remember { cloudAuthManager.currentUser()?.userId }
    val approvalInboxPrefs = remember(context) {
        context.getSharedPreferences("ledger_home_approval_inbox_cache", android.content.Context.MODE_PRIVATE)
    }
    var onlinePartyConnections by remember(onlinePartyRepository, cachedOnlinePartyUserId) {
        mutableStateOf(cachedOnlinePartyUserId?.let { onlinePartyRepository.cachedConnections(it) }.orEmpty())
    }
    // Keep balance state stable when the connection list is refreshed.
    // The authenticated-session hydration effect updates this state explicitly.
    var onlinePartyBalances by remember(
        onlinePartyRepository,
        cachedOnlinePartyUserId
    ) {
        mutableStateOf(
            cachedOnlinePartyUserId?.let { userId ->
                onlinePartyRepository.cachedBalanceSummariesFromDisk(userId, onlinePartyConnections)
            }.orEmpty()
        )
    }
    var onlinePartyInterestReceivable by remember(
        onlinePartyRepository, cachedOnlinePartyUserId
    ) {
        mutableStateOf(
            onlinePartyConnections
                .filter { it.status == "accepted" }
                .sumOf { connection ->
                    cachedOnlinePartyUserId?.let { userId ->
                        onlinePartyRepository.cachedLedger(userId, connection.id)
                            ?.interestPosition?.remainingReceivable
                    } ?: 0.0
                }
        )
    }
    var onlinePartyInterestPayable by remember(
        onlinePartyRepository, cachedOnlinePartyUserId
    ) {
        mutableStateOf(
            onlinePartyConnections
                .filter { it.status == "accepted" }
                .sumOf { connection ->
                    cachedOnlinePartyUserId?.let { userId ->
                        onlinePartyRepository.cachedLedger(userId, connection.id)
                            ?.interestPosition?.remainingPayable
                    } ?: 0.0
                }
        )
    }
    var onlinePartyNames by remember(onlinePartyRepository, cachedOnlinePartyUserId) {
        mutableStateOf(
            cachedOnlinePartyUserId?.let { userId ->
                onlinePartyRepository.cachedPartyNamesFromDisk(userId, onlinePartyConnections)
            }.orEmpty()
        )
    }
    var onlinePartyAvatars by remember(
        onlinePartyRepository,
        cachedOnlinePartyUserId
    ) {
        mutableStateOf(
            cachedOnlinePartyUserId?.let { userId ->
                onlinePartyRepository.cachedPartyAvatarUrlsFromDisk(
                    userId,
                    onlinePartyConnections
                )
            }.orEmpty()
        )
    }
    var partyAvatarUrls by remember {
        mutableStateOf<Map<String, String>>(emptyMap())
    }
    var onlinePartyUserId by remember { mutableStateOf(cachedOnlinePartyUserId) }
    var onlinePartyUserEmail by remember { mutableStateOf("") }
    var isOnlinePartiesLoading by remember {
        mutableStateOf(cachedOnlinePartyUserId?.let { onlinePartyRepository.cachedConnections(it) == null } ?: false)
    }
    var onlinePartyBalanceLoadingIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var onlinePartyBalanceUnavailableIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var onlinePartiesError by remember { mutableStateOf<String?>(null) }
    var onlinePartyActionBusy by remember { mutableStateOf(false) }
    var onlinePartyInvitationActionIds by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    var onlinePartyRefreshTrigger by remember { mutableStateOf(0) }

    fun runOnlinePartyInvitationAction(
        connection: OnlinePartyConnection,
        newStatus: String,
        fallback: String,
        action: suspend () -> Unit
    ) {
        val connectionId = connection.id
        if (connectionId in onlinePartyInvitationActionIds) return

        onlinePartyInvitationActionIds =
            onlinePartyInvitationActionIds + connectionId
        onlinePartiesError = null

        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }

                // Update the visible card immediately after the server confirms
                // the status transition. Do not wait for the full dashboard refresh.
                val updatedConnections = onlinePartyConnections.map { item ->
                    if (item.id == connectionId) item.copy(status = newStatus)
                    else item
                }

                onlinePartyConnections = updatedConnections

                onlinePartyUserId
                    ?.takeIf { it.isNotBlank() }
                    ?.let { userId ->
                        withContext(Dispatchers.IO) {
                            onlinePartyRepository.cacheConnections(
                                userId,
                                updatedConnections
                            )
                        }
                    }

                onlinePartyRefreshTrigger++
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e

                val details = generateSequence<Throwable>(e) { it.cause }
                    .joinToString(" ") { it.message.orEmpty() }

                val invitationAlreadyResolved =
                    details.contains("no longer pending", ignoreCase = true) ||
                    details.contains("only a pending invitation", ignoreCase = true)

                // The server may already have changed the status (including
                // when the response was delayed). Reconcile from its latest list.
                val latestConnections = runCatching {
                    withContext(Dispatchers.IO) {
                        onlinePartyRepository.loadConnections()
                    }
                }.getOrNull()

                if (latestConnections != null) {
                    onlinePartyConnections = latestConnections

                    onlinePartyUserId
                        ?.takeIf { it.isNotBlank() }
                        ?.let { userId ->
                            withContext(Dispatchers.IO) {
                                onlinePartyRepository.cacheConnections(
                                    userId,
                                    latestConnections
                                )
                            }
                        }
                } else if (invitationAlreadyResolved) {
                    // Do not leave a stale pending card clickable if the
                    // reconciliation request is temporarily unavailable.
                    onlinePartyConnections =
                        onlinePartyConnections.filterNot { it.id == connectionId }
                }

                if (invitationAlreadyResolved) {
                    onlinePartiesError = null
                } else {
                    onlinePartiesError = if (e.isConnectivityError()) {
                        "Connection lost. The invitation status is being refreshed."
                    } else {
                        e.message ?: fallback
                    }
                }

                onlinePartyRefreshTrigger++
            } finally {
                onlinePartyInvitationActionIds =
                    onlinePartyInvitationActionIds - connectionId
            }
        }
    }
    // Resolve the cache key from the restored session as soon as it becomes available.
    // Updates mode must not suppress the local snapshot: render it first, then refresh.
    val approvalInboxCacheUserId = cloudUser?.userId ?: cachedOnlinePartyUserId
    var onlinePartyApprovalInbox by remember(approvalInboxPrefs, approvalInboxCacheUserId) {
        mutableStateOf(loadCachedHomeApprovalInbox(approvalInboxPrefs, approvalInboxCacheUserId, "online_party"))
    }
    var onlineGroupApprovalInbox by remember(approvalInboxPrefs, approvalInboxCacheUserId) {
        mutableStateOf(loadCachedHomeApprovalInbox(approvalInboxPrefs, approvalInboxCacheUserId, "online_groups"))
    }
    var attendanceApprovalInbox by remember(approvalInboxPrefs, approvalInboxCacheUserId) {
        mutableStateOf(loadCachedHomeApprovalInbox(approvalInboxPrefs, approvalInboxCacheUserId, "attendance"))
    }
    var updatesInboxLoading by remember { mutableStateOf(false) }
    var updatesBlueLoading by remember { mutableStateOf(false) }
    var updatesInboxRefreshCompleted by remember { mutableStateOf(0) }
    var updatesInboxError by remember { mutableStateOf<String?>(null) }

    var adminOnlineStats by remember {
        mutableStateOf<PropertyAdminOnlineStats?>(null)
    }

    // Restore the authenticated user's Online Party snapshot immediately after
    // session recovery, without waiting for the remote connection/ledger refresh.
    LaunchedEffect(onlineSessionResolved, cloudUser?.userId) {
        if (!onlineSessionResolved || showAttendanceInvitesInUpdates) return@LaunchedEffect
        val userId = cloudUser?.userId?.takeIf { it.isNotBlank() }
            ?: return@LaunchedEffect
        val cachedSnapshot = withContext(Dispatchers.IO) {
            val connections = onlinePartyRepository.cachedConnections(userId).orEmpty()
            val names = onlinePartyRepository.cachedPartyNamesFromDisk(userId, connections)
            val avatars = onlinePartyRepository.cachedPartyAvatarUrlsFromDisk(userId, connections)
            val balances = onlinePartyRepository.cachedBalanceSummariesFromDisk(userId, connections)
            Triple(connections, names to avatars, balances)
        }
        onlinePartyUserId = userId
        onlinePartyConnections = cachedSnapshot.first
        onlinePartyNames = cachedSnapshot.second.first
        onlinePartyAvatars = cachedSnapshot.second.second
        onlinePartyBalances = cachedSnapshot.third
        isOnlinePartiesLoading = false
    }

    // Resolve names/photos separately from ledger totals so the party cards do
    // not remain stuck on email placeholders while balances are being refreshed.
    LaunchedEffect(onlineSessionResolved, cloudUser?.userId, onlinePartyConnections) {
        if (!onlineSessionResolved || showAttendanceInvitesInUpdates) return@LaunchedEffect
        val userId = cloudUser?.userId?.takeIf { it.isNotBlank() }
            ?: return@LaunchedEffect
        if (onlinePartyConnections.isEmpty()) return@LaunchedEffect
        val profiles = withContext(Dispatchers.IO) {
            onlinePartyRepository.refreshPartyProfiles(userId, onlinePartyConnections)
        }
        onlinePartyNames = onlinePartyNames + profiles.first
        onlinePartyAvatars = onlinePartyAvatars + profiles.second
    }

    LaunchedEffect(
        showAttendanceInvitesInUpdates,
        onlineSessionResolved,
        cloudUser?.userId
    ) {
        adminOnlineStats = null

        if (!showAttendanceInvitesInUpdates || !onlineSessionResolved) {
            return@LaunchedEffect
        }

        val sessionUserId = cloudUser?.userId
            ?: cloudAuthManager.currentUser()?.userId

        if (sessionUserId.isNullOrBlank()) {
            return@LaunchedEffect
        }

        try {
            adminOnlineStats = withContext(Dispatchers.IO) {
                PropertyRepository().getAdminOnlineStats()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            adminOnlineStats = null
        }
    }
    var updatesActionBusyActions by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var onlineGroups by remember(cachedOnlineGroups, onlineSessionResolved, cloudUser?.userId) {
        mutableStateOf(cachedOnlineGroups.orEmpty())
    }
    var isOnlineGroupsLoading by remember(cachedOnlineGroups, onlineSessionResolved) {
        mutableStateOf(onlineSessionResolved && cloudUser?.userId != null && cachedOnlineGroups == null)
    }
    var onlineGroupsError by remember { mutableStateOf<String?>(null) }
    var onlineGroupsLoadTrigger by remember { mutableStateOf(0) }
    val isOnlineConnectionChecking by com.ledger.app.cloudgroup.CloudOnlineSession.checking.collectAsState()

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                onlineGroupsLoadTrigger++
                onlinePartyRefreshTrigger++
            salesSummaryRefreshTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(context, salesSummaryRefreshTrigger) {
        val summary = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val now = java.util.Calendar.getInstance()

            val monthStart = (now.clone() as java.util.Calendar).apply {
                set(java.util.Calendar.DAY_OF_MONTH, 1)
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis

            val monthEnd = (now.clone() as java.util.Calendar).apply {
                set(
                    java.util.Calendar.DAY_OF_MONTH,
                    getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
                )
                set(java.util.Calendar.HOUR_OF_DAY, 23)
                set(java.util.Calendar.MINUTE, 59)
                set(java.util.Calendar.SECOND, 59)
                set(java.util.Calendar.MILLISECOND, 999)
            }.timeInMillis

            val salesTotal = salesSummaryDatabase.salesEntryDao()
                .getTotalBetweenDates(monthStart, monthEnd)

            val purchaseTotal = salesSummaryDatabase.purchaseEntryDao()
                .getTotalBetweenDates(monthStart, monthEnd)

            val stockDao = salesSummaryDatabase.stockItemDao()
            val items = stockDao.getAll()
            var lowCount = 0

            for (item in items) {
                if (stockDao.getCurrentQuantity(item.id) <= item.minimumStock) {
                    lowCount++
                }
            }

            Triple(salesTotal, purchaseTotal, items.size to lowCount)
        }

        thisMonthSalesTotal = summary.first
        thisMonthPurchaseTotal = summary.second
        stockItemCount = summary.third.first
        lowStockItemCount = summary.third.second

        managementSummaryPrefs.edit()
            .putString(
                "sales_total_$managementSummaryMonthKey",
                summary.first.toString()
            )
            .putString(
                "purchase_total_$managementSummaryMonthKey",
                summary.second.toString()
            )
            .putInt("stock_item_count", summary.third.first)
            .putInt("low_stock_item_count", summary.third.second)
            .apply()
    }

    var showCreateOnlineGroupDialog by rememberSaveable {
        mutableStateOf(false)
    }
    var newOnlineGroupName by rememberSaveable { mutableStateOf("") }
    var isCreatingOnlineGroup by remember { mutableStateOf(false) }
    var createOnlineGroupError by remember { mutableStateOf<String?>(null) }

    val homeFilterPrefs = remember(context) {
        context.getSharedPreferences(
            "ledger_home_filter_preferences",
            android.content.Context.MODE_PRIVATE
        )
    }
    var homeFilter by remember(context) {
        mutableStateOf(homeFilterPrefs.getString("selected_filter", "All") ?: "All")
    }

    val sharingGroupDao = remember(context) {
        LedgerDatabaseProvider.get(context).sharingGroupDao()
    }
    var sharingGroups by remember {
        mutableStateOf(emptyList<com.ledger.app.data.SharingGroupEntity>())
    }

    val availableHomeFilters = buildList {
            if (!hidePartyAndGroupSections) {
                if (uiState.parties.isNotEmpty()) add("Parties")
                add("Groups")
            }
            if (!hideStaffSection && !hidePartyAndGroupSections && (
                staffMembers.isNotEmpty() ||
                showOwnerAttendanceReport ||
                hasAttendanceAccess ||
                pendingAttendanceInvites.isNotEmpty()
            )) add("Staff")
        }
        val activeHomeFilter =
            if (hidePartyAndGroupSections) "All"
            else if (homeFilter == "All" || homeFilter in availableHomeFilters) homeFilter
            else "All"

        val visibleGroups = if (
            activeHomeFilter == "All" || activeHomeFilter == "Groups"
        ) sharingGroups else emptyList()

        val visibleOnlineGroups = if (
            activeHomeFilter == "All" || activeHomeFilter == "Groups"
        ) onlineGroups else emptyList()

        val visibleStaff = if (
            !hideStaffSection &&
            !hidePartyAndGroupSections &&
            (activeHomeFilter == "All" || activeHomeFilter == "Staff")
        ) staffMembers else emptyList()

        val visibleParties = if (
            activeHomeFilter == "All" || activeHomeFilter == "Parties"
        ) uiState.filteredParties else emptyList()



    var groupExpenseTotals by remember {
        mutableStateOf(emptyMap<Long, Double>())
    }
    var onlineGroupExpenseTotals by remember {
        mutableStateOf(emptyMap<String, Double>())
    }
    var receivableInterestTotal by remember { mutableStateOf(0.0) }
    var payableInterestTotal by remember { mutableStateOf(0.0) }
    var groupReceivableTotal by remember { mutableStateOf(0.0) }
    var onlineGroupReceivableTotal by remember { mutableStateOf(0.0) }
    var onlineGroupPayableTotal by remember { mutableStateOf(0.0) }
    var totalStaffAdvanceOutstanding by remember { mutableStateOf(0.0) }
    var groupPayableTotal by remember { mutableStateOf(0.0) }
    var totalRemainingStaffSalary by remember(managementSummaryPrefs, managementSummaryMonthKey) {
        mutableStateOf(
            managementSummaryPrefs.getString(
                "staff_remaining_salary_$managementSummaryMonthKey", null
            )?.toDoubleOrNull() ?: 0.0
        )
    }
    var totalMonthlyStaffSalary by remember(managementSummaryPrefs, managementSummaryMonthKey) {
        mutableStateOf(
            managementSummaryPrefs.getString(
                "staff_monthly_salary_$managementSummaryMonthKey", null
            )?.toDoubleOrNull() ?: 0.0
        )
    }
    var receivableEmiTotal by remember { mutableStateOf(0.0) }
    var payableEmiTotal by remember { mutableStateOf(0.0) }
    var partyReceivableEmiBalances by remember { mutableStateOf(emptyMap<Long, Double>()) }
    var partyPayableEmiBalances by remember { mutableStateOf(emptyMap<Long, Double>()) }
    var isReceivableExpanded by rememberSaveable { mutableStateOf(false) }
    var isPayableExpanded by rememberSaveable { mutableStateOf(false) }
    var showCreateGroupDialog by rememberSaveable { mutableStateOf(false) }
    var showAddOptionsDialog by rememberSaveable { mutableStateOf(false) }
    var newGroupName by rememberSaveable { mutableStateOf("") }
    var isSavingGroup by remember { mutableStateOf(false) }
    var showGroupUpgradeDialog by remember { mutableStateOf(false) }

    val receivable = uiState.partyBalances.values
        .filter { it > 0.0 }
        .sum()

    val payable = uiState.partyBalances.values
        .filter { it < 0.0 }
        .sumOf { kotlin.math.abs(it) }

    val headerNameColor = if (payable > receivable) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }

    var showAddPartyDialog by remember {
        mutableStateOf(false)
    }

    var editingParty by remember { mutableStateOf<PartyEntity?>(null) }
    var editPartyName by remember { mutableStateOf("") }
    var editPartyMobile by remember { mutableStateOf("") }
    var editPartyEmail by remember { mutableStateOf("") }
    var isSavingEditedParty by remember { mutableStateOf(false) }
    var deletingEditedParty by remember { mutableStateOf<PartyEntity?>(null) }
    var showDeleteEditedPartyDialog by remember { mutableStateOf(false) }

    var showMenu by remember {
        mutableStateOf(false)
    }

    LaunchedEffect(openSidebarOnLaunch) {
        if (openSidebarOnLaunch) {
            showMenu = true
            onSidebarLaunchHandled()
        }
    }


    var showUpgradeDialog by remember { mutableStateOf(false) }
    val requestAddParty: () -> Unit = {
        if (isPremium || uiState.parties.size < 10) {
            isStudentMode = false
            partyEmail = ""
            showAddPartyDialog = true
        } else {
            showUpgradeDialog = true
        }
    }


    LaunchedEffect(navigationSelectedTab) {
        val loadedStaff = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.IO
        ) {
            LedgerDatabaseProvider.get(context).staffDao().getAllStaff()
        }

        android.util.Log.d(
            "StaffVisibilityDebug",
            "TAB=$navigationSelectedTab | " +
                "hideStaffSection=$hideStaffSection | " +
                "hidePartyAndGroupSections=$hidePartyAndGroupSections | " +
                "ledgerPartyGroupOnlySections=$ledgerPartyGroupOnlySections | " +
                "activeHomeFilter=$activeHomeFilter | " +
                "availableHomeFilters=$availableHomeFilters | " +
                "count=${loadedStaff.size} | " +
                "staff=${loadedStaff.map { it.name }}"
        )

        staffMembers = loadedStaff
    }

    LaunchedEffect(Unit) {
        sharingGroups = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            sharingGroupDao.getAll()
        }
    }

    LaunchedEffect(onlineSessionResolved, cloudUser?.userId, onlineGroupsLoadTrigger) {
        if (!onlineSessionResolved) return@LaunchedEffect

        // Hydrate only the authenticated account's local snapshot before network refresh.
        onlineGroups = cloudUser?.userId?.let { userId ->
            withContext(Dispatchers.IO) { cloudGroupCache.loadGroups(userId) }
        }.orEmpty()
        // Authentication is owned by CloudOnlineSession and is not restored on
        // every Home/Updates resume. This effect only refreshes account-scoped data.
        isOnlineGroupsLoading = cloudUser?.userId != null && onlineGroups.isEmpty()
        onlineGroupsError = null
        onOnlineAccountSessionReady(cloudUser?.userId)

        if (cloudUser == null) {
            pendingSupplierInvites = emptyList()
            pendingOutgoingSupplierInvites = emptyList()
            supplierConnectionCount = 0
            supplierBuyerCount = 0
            supplierSupplierCount = 0
            supplierPendingApprovalCount = 0
            supplierPendingDeliveryCount = 0
            pendingBuyerRequestCount = 0
            pendingOutgoingSupplierRequestCount = 0
            onlineGroups = emptyList()
            isOnlineGroupsLoading = false
            return@LaunchedEffect
        }

        var lastError: Exception? = null
        try {
            repeat(3) { attempt ->
                try {
                    val latestGroups = withContext(Dispatchers.IO) {
                        cloudGroupRepository.loadGroups()
                    }
                    onlineGroups = latestGroups
                    cloudGroupCache.saveGroups(cloudUser!!.userId, latestGroups)
                    onlineGroupsError = null
                    lastError = null
                    return@LaunchedEffect
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    lastError = error
                    if (attempt < 2) kotlinx.coroutines.delay(1000L * (attempt + 1))
                }
            }
            if (lastError != null) {
                onlineGroupsError =
                    "Unable to refresh Online Groups. Check your internet and retry."
            }
        } finally {
            isOnlineGroupsLoading = false
        }
    }

    LaunchedEffect(onlineSessionResolved, cloudUser?.userId, onlinePartyRefreshTrigger) {
        if (showAttendanceInvitesInUpdates) return@LaunchedEffect
        if (!onlineSessionResolved) return@LaunchedEffect

        // Do not attempt Online Party session restoration when no Ledger Online
        // account is connected. Offline/local Ledger use must remain unaffected.
        if (cloudUser?.userId.isNullOrBlank()) {
            onlinePartiesError = null
            isOnlinePartiesLoading = false
            return@LaunchedEffect
        }

        onlinePartiesError = null
        try {
            val userId = withContext(Dispatchers.IO) { onlinePartyRepository.currentUserId() }
            onlinePartyUserId = userId
            val cached = withContext(Dispatchers.IO) { onlinePartyRepository.cachedConnections(userId) }
            if (cached != null) {
                onlinePartyConnections = cached
                onlinePartyNames = withContext(Dispatchers.IO) { onlinePartyRepository.cachedPartyNames(userId, cached) }
                onlinePartyAvatars = onlinePartyAvatars + withContext(Dispatchers.IO) {
                    onlinePartyRepository.cachedPartyAvatarUrls(userId, cached)
                }
                isOnlinePartiesLoading = false
            } else {
                isOnlinePartiesLoading = true
            }
            val result = withContext(Dispatchers.IO) {
                val email = onlinePartyRepository.currentUserEmail()
                val connections = onlinePartyRepository.loadConnections()
                onlinePartyRepository.cacheConnections(userId, connections)
                val refreshedProfiles =
                    onlinePartyRepository.refreshPartyProfiles(userId, connections)
                val names = refreshedProfiles.first
                val avatars = refreshedProfiles.second
                val balances = onlinePartyRepository
                    .cachedBalanceSummariesFromDisk(userId, connections)
                    .toMutableMap()
                val approvalItems = mutableListOf<HomeApprovalInboxItem>()
                var interestReceivable = 0.0
                var interestPayable = 0.0
                val acceptedConnections = connections.filter { it.status == "accepted" }

                // Publish the last known summaries before any network ledger request.
                withContext(Dispatchers.Main.immediate) {
                    onlinePartyBalances = balances.toMap()
                    onlinePartyBalanceLoadingIds = acceptedConnections
                        .map { it.id }
                        .toSet()
                    onlinePartyBalanceUnavailableIds = emptySet()
                }

                acceptedConnections.forEach { connection ->
                    // Fetch the Home-card balance directly from the two source tables.
                    // This query is independent of the full ledger's requests/approvals/
                    // interest queries, any of which may fail without affecting balance.
                    val directBalance = try {
                        onlinePartyRepository.loadHomeBalanceSummary(connection.id, userId)
                    } catch (firstBalanceError: CancellationException) {
                        throw firstBalanceError
                    } catch (firstBalanceError: Exception) {
                        android.util.Log.w(
                            "OnlinePartyBalance",
                            "Direct Home balance query failed for connectionId=${connection.id}; retrying once in 2 seconds",
                            firstBalanceError
                        )
                        kotlinx.coroutines.delay(2_000L)
                        try {
                            onlinePartyRepository.loadHomeBalanceSummary(connection.id, userId)
                        } catch (retryBalanceError: CancellationException) {
                            throw retryBalanceError
                        } catch (retryBalanceError: Exception) {
                            android.util.Log.e(
                                "OnlinePartyBalance",
                                "Direct Home balance query failed after retry: userId=$userId, connectionId=${connection.id}",
                                retryBalanceError
                            )
                            null
                        }
                    }

                    if (directBalance != null) {
                        balances[connection.id] = directBalance
                        onlinePartyRepository.cacheBalanceSummaries(userId, balances)
                        withContext(Dispatchers.Main.immediate) {
                            onlinePartyBalances = balances.toMap()
                            onlinePartyBalanceLoadingIds =
                                onlinePartyBalanceLoadingIds - connection.id
                            onlinePartyBalanceUnavailableIds =
                                onlinePartyBalanceUnavailableIds - connection.id
                        }
                    }

                    // The full ledger is still loaded for pending approvals and interest
                    // totals, but it no longer controls whether the Home balance appears.
                    // Retry one time after a short pause if this ancillary request fails.
                    // request fails. This handles transient session/network/query errors
                    // without requiring the user to switch sections or open the party.
                    val data = try {
                        onlinePartyRepository.loadLedger(connection.id)
                    } catch (firstError: CancellationException) {
                        throw firstError
                    } catch (firstError: Exception) {
                        android.util.Log.w(
                            "OnlinePartyBalance",
                            "First Home ledger attempt failed for connectionId=${connection.id}; retrying once in 2 seconds",
                            firstError
                        )
                        kotlinx.coroutines.delay(2_000L)
                        try {
                            onlinePartyRepository.loadLedger(connection.id)
                        } catch (retryError: CancellationException) {
                            throw retryError
                        } catch (retryError: Exception) {
                            android.util.Log.e(
                                "OnlinePartyBalance",
                                "Home ledger retry also failed: userId=$userId, connectionId=${connection.id}; using disk cache if available",
                                retryError
                            )
                            onlinePartyRepository.cachedLedger(userId, connection.id)
                        }
                    }

                    if (data != null) {
                        onlinePartyRepository.cacheLedger(userId, connection.id, data)
                        interestReceivable += data.interestPosition.remainingReceivable
                        interestPayable += data.interestPosition.remainingPayable
                        val otherUserId = if (connection.inviterUserId == userId) connection.inviteeUserId else connection.inviterUserId
                        val partyTitle = otherUserId?.let { names[it] }
                            ?: if (connection.inviterUserId == userId) connection.inviteeEmail else "Connected party"
                        data.requests.filter { it.status == "pending" }.forEach { request ->
                            val isOutgoing = request.requesterId == userId
                            val hasPendingApproval = data.approvals.any { approval ->
                                approval.requestId == request.id &&
                                    approval.approverId == userId &&
                                    approval.approvalStatus == "pending"
                            }
                            if (isOutgoing || hasPendingApproval) {
                                approvalItems += HomeApprovalInboxItem(
                                    id = "party-${request.id}",
                                    source = "Online Party",
                                    title = partyTitle,
                                    detail = if (isOutgoing) "Awaiting the other party • ${request.requestType}" else "Approval required • ${request.requestType}",
                                    connectionId = connection.id,
                                    requestId = request.id,
                                    outgoing = isOutgoing
                                )
                            }
                        }

                        // Fallback only: normally the direct transactions + settlements
                        // query above has already populated and cached this Home balance.
                        if (directBalance == null) {
                            val receivable = data.transactions.sumOf { transaction ->
                                val direction = if (transaction.createdBy == userId) {
                                    transaction.typeFromCreator
                                } else if (transaction.typeFromCreator == "GAVE") {
                                    "GOT"
                                } else {
                                    "GAVE"
                                }
                                val settled = data.settlements.asSequence()
                                    .filter { it.transactionId == transaction.id }
                                    .sumOf { it.amount }
                                if (direction == "GAVE") {
                                    (transaction.amount - settled).coerceAtLeast(0.0)
                                } else 0.0
                            }
                            val payable = data.transactions.sumOf { transaction ->
                                val direction = if (transaction.createdBy == userId) {
                                    transaction.typeFromCreator
                                } else if (transaction.typeFromCreator == "GAVE") {
                                    "GOT"
                                } else {
                                    "GAVE"
                                }
                                val settled = data.settlements.asSequence()
                                    .filter { it.transactionId == transaction.id }
                                    .sumOf { it.amount }
                                if (direction == "GOT") {
                                    (transaction.amount - settled).coerceAtLeast(0.0)
                                } else 0.0
                            }
                            val net = receivable - payable
                            val label = when {
                                net > 0.000001 -> "You will get"
                                net < -0.000001 -> "You will give"
                                else -> "Settled"
                            }
                            balances[connection.id] = label to kotlin.math.abs(net)
                            onlinePartyRepository.cacheBalanceSummaries(userId, balances)
                        }

                        // Persist and publish each party independently; one slow party
                        // must not delay the balance cards for the remaining parties.
                        onlinePartyRepository.cacheBalanceSummaries(userId, balances)
                        withContext(Dispatchers.Main.immediate) {
                            onlinePartyBalances = balances.toMap()
                            onlinePartyBalanceLoadingIds =
                                onlinePartyBalanceLoadingIds - connection.id
                            onlinePartyBalanceUnavailableIds =
                                onlinePartyBalanceUnavailableIds - connection.id
                        }
                    } else {
                        android.util.Log.w(
                            "OnlinePartyBalance",
                            "No remote or cached ledger available for connectionId=${connection.id}; keeping any existing summary"
                        )
                        withContext(Dispatchers.Main.immediate) {
                            onlinePartyBalanceLoadingIds =
                                onlinePartyBalanceLoadingIds - connection.id
                            if (connection.id !in balances) {
                                onlinePartyBalanceUnavailableIds =
                                    onlinePartyBalanceUnavailableIds + connection.id
                            }
                        }
                    }
                }
                onlinePartyRepository.cacheBalanceSummaries(userId, balances)
                Triple(
                    Pair(Triple(email, connections, names), avatars),
                    balances,
                    Triple(interestReceivable, interestPayable, approvalItems)
                )
            }
            val partyDetails = result.first.first
            val refreshedAvatars = result.first.second

            onlinePartyUserEmail = partyDetails.first
            onlinePartyConnections = partyDetails.second
            onlinePartyNames = onlinePartyNames + partyDetails.third

            // Apply server-refreshed avatar URLs directly to the visible cards.
            onlinePartyAvatars = onlinePartyAvatars + refreshedAvatars

            onlinePartyBalances = result.second
            onlinePartyBalanceLoadingIds = emptySet()
            onlinePartyInterestReceivable = result.third.first
            onlinePartyInterestPayable = result.third.second
            onlinePartyApprovalInbox = result.third.third
            saveCachedHomeApprovalInbox(approvalInboxPrefs, userId, "online_party", result.third.third)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Keep the cached Online Party cards visible during temporary
            // connectivity failures; do not show raw/red network errors on Home.
            val errorMessage = error.message.orEmpty()
            onlinePartiesError = when {
                error.isConnectivityError() ||
                    errorMessage.contains("Please sign in to your Online Account", ignoreCase = true) -> null
                else -> errorMessage.ifBlank { "Unable to load Online Parties." }
            }
        } finally {
            isOnlinePartiesLoading = false
            onlinePartyBalanceLoadingIds = emptySet()
        }
    }


    // Owner attendance mark requests use the same Ledger Online session as Online Groups.
    // Only accounts that own an attendance workplace are allowed into this inbox.
    LaunchedEffect(cloudUser?.userId, onlineSessionResolved, onlinePartyRefreshTrigger) {
        if (showAttendanceInvitesInUpdates) return@LaunchedEffect
        if (!onlineSessionResolved) return@LaunchedEffect

        val userId = cloudUser?.userId
        if (userId.isNullOrBlank()) return@LaunchedEffect

        try {
            val pendingAttendance = withContext(Dispatchers.IO) {
                val repository = AttendanceRepository()
                if (!repository.hasOwnerAttendanceAccess()) {
                    emptyList()
                } else {
                    val requests = repository.fetchOwnerAttendanceRequests()
                    val staffById = repository.fetchOwnerStaff().associateBy { it.id }
                    requests.map { request ->
                        val staffName = staffById[request.staffId]?.displayName
                            ?.takeIf { it.isNotBlank() }
                            ?: "Staff attendance"
                        HomeApprovalInboxItem(
                            id = "attendance-${request.id}",
                            source = "Attendance",
                            title = staffName,
                            detail = "Approval required • ${request.attendanceDate}",
                            requestId = request.id,
                            outgoing = false
                        )
                    }
                }
            }
            attendanceApprovalInbox = pendingAttendance
            saveCachedHomeApprovalInbox(approvalInboxPrefs, userId, "attendance", pendingAttendance)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Keep the last cached approval snapshot visible during temporary failures.
        }
    }

    LaunchedEffect(onlineSessionResolved, onlineGroups, cloudUser?.userId, onlineGroupsLoadTrigger) {
        if (showAttendanceInvitesInUpdates) return@LaunchedEffect
        if (!onlineSessionResolved) return@LaunchedEffect
        val userId = cloudUser?.userId ?: return@LaunchedEffect
        try {
            val items = withContext(Dispatchers.IO) {
                buildList {
                    onlineGroups.forEach { group ->
                        runCatching {
                            val members = cloudGroupRepository.loadMembers(group.id)
                            val currentMember = members.firstOrNull {
                                it.userId == userId && it.status == "joined"
                            } ?: return@runCatching
                            val expenseData = cloudGroupRepository.loadGroupExpenses(group.id)
                            expenseData.pendingRequests.forEach requestLoop@ { request ->
                                if (request.status != "pending") return@requestLoop
                                val isOutgoing = request.createdBy == userId
                                val hasPendingApproval = expenseData.approvals.any { approval ->
                                    approval.requestId == request.id &&
                                        approval.revision == request.revision &&
                                        approval.memberId == currentMember.id &&
                                        approval.approvalStatus == "pending"
                                }
                                if (isOutgoing || hasPendingApproval) {
                                    add(
                                        HomeApprovalInboxItem(
                                            id = "group-${request.id}",
                                            source = "Online Group",
                                            title = group.name,
                                            detail = if (isOutgoing) "Awaiting group approval • ${request.title}" else "Approval required • ${request.title}",
                                            groupId = group.id,
                                            requestId = request.id,
                                            outgoing = isOutgoing
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
            onlineGroupApprovalInbox = items
            saveCachedHomeApprovalInbox(approvalInboxPrefs, userId, "online_groups", items)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Retain the last successful inbox snapshot during temporary network failures.
        }
    }

    // Updates is deliberately independent from Home's cached inboxes and preloaded groups.
    // Every refresh reads the current user's RLS-scoped rows directly from Supabase.
    LaunchedEffect(showAttendanceInvitesInUpdates, onlineSessionResolved, cloudUser?.userId, onlinePartyRefreshTrigger, onlineGroupsLoadTrigger) {
        if (!showAttendanceInvitesInUpdates) return@LaunchedEffect
        // Do not clear the inbox while the app-wide session is still restoring.
        // The persisted cache belongs to the user and must remain visible meanwhile.
        if (!onlineSessionResolved) {
            updatesInboxLoading = false
            return@LaunchedEffect
        }

        val sessionUserId = cloudUser?.userId
            ?: cloudAuthManager.currentUser()?.userId
        if (sessionUserId.isNullOrBlank()) {
            onlinePartyApprovalInbox = emptyList()
            onlineGroupApprovalInbox = emptyList()
            attendanceApprovalInbox = emptyList()
            updatesInboxLoading = false
            updatesInboxError = null
            return@LaunchedEffect
        }

        // Hydrate all inbox caches after session restoration, before contacting Supabase.
        onlinePartyApprovalInbox = loadCachedHomeApprovalInbox(
            approvalInboxPrefs, sessionUserId, "online_party"
        )
        onlineGroupApprovalInbox = loadCachedHomeApprovalInbox(
            approvalInboxPrefs, sessionUserId, "online_groups"
        )
        attendanceApprovalInbox = loadCachedHomeApprovalInbox(
            approvalInboxPrefs, sessionUserId, "attendance"
        )

        updatesInboxLoading = true
        updatesInboxError = null
        var inboxRefreshFinished = false
        try {
            val result = withContext(Dispatchers.IO) {
                val userId = onlinePartyRepository.currentUserId()

                val partyItems = buildList {
                    val connections = onlinePartyRepository.loadConnections()
                    val cachedPartyNames = onlinePartyRepository.cachedPartyNames(userId, connections)
                    connections.filter { it.status == "accepted" }.forEach { connection ->
                        val ledger = onlinePartyRepository.loadLedger(connection.id)
                        val otherUserId = if (connection.inviterUserId == userId) connection.inviteeUserId else connection.inviterUserId
                        val otherParty = otherUserId?.let { cachedPartyNames[it] }
                            ?.takeIf { it.isNotBlank() }
                            ?: if (connection.inviterUserId == userId) connection.inviteeEmail else "Connected party"
                        ledger.requests.filter { it.status == "pending" }.forEach { request ->
                            val outgoing = request.requesterId == userId
                            val hasMyPendingApproval = ledger.approvals.any { approval ->
                                approval.requestId == request.id &&
                                    approval.approverId == userId &&
                                    approval.approvalStatus == "pending"
                            }
                            if (outgoing || hasMyPendingApproval) {
                                val amount = request.proposedData["amount"]?.toString()?.trim('"')
                                val note = request.proposedData["note"]?.toString()?.trim('"')
                                val summary = buildList {
                                    add(request.requestType.replace('_', ' ').replaceFirstChar { it.uppercase() })
                                    amount?.toDoubleOrNull()?.let {
                                        add(CurrencySettings.symbol + java.text.NumberFormat.getNumberInstance(java.util.Locale("en", "IN")).format(it))
                                    }
                                    note?.takeIf { it.isNotBlank() && it != "null" }?.let { add(it) }
                                }.joinToString(" • ")
                                add(HomeApprovalInboxItem(
                                    id = "updates-party-${request.id}",
                                    source = "Online Party",
                                    title = otherParty,
                                    detail = if (outgoing) "Sent request • $summary" else "Your approval required • $summary",
                                    connectionId = connection.id,
                                    requestId = request.id,
                                    outgoing = outgoing
                                ))
                            }
                        }
                    }
                }

                val groupItems = buildList {
                    val groups = cloudGroupRepository.loadGroups()
                    groups.forEach { group ->
                        val members = cloudGroupRepository.loadMembers(group.id)
                        val myMember = members.firstOrNull { it.userId == userId && it.status == "joined" }
                            ?: return@forEach
                        val expenseData = cloudGroupRepository.loadGroupExpenses(group.id)
                        expenseData.pendingRequests.filter { it.status == "pending" }.forEach { request ->
                            val outgoing = request.createdBy == userId
                            val hasMyPendingApproval = expenseData.approvals.any { approval ->
                                approval.requestId == request.id &&
                                    approval.revision == request.revision &&
                                    approval.memberId == myMember.id &&
                                    approval.approvalStatus == "pending"
                            }
                            if (outgoing || hasMyPendingApproval) {
                                val amount = CurrencySettings.symbol + java.text.NumberFormat.getNumberInstance(java.util.Locale("en", "IN")).format(request.amount)
                                val actionText = if (outgoing) "Sent request • Awaiting group approval" else "Your approval required"
                                add(HomeApprovalInboxItem(
                                    id = "updates-group-${request.id}",
                                    source = "Online Group",
                                    title = group.name,
                                    detail = "$actionText • ${request.title} • $amount",
                                    groupId = group.id,
                                    requestId = request.id,
                                    outgoing = outgoing
                                ))
                            }
                        }
                    }
                }

                val attendanceRepository = AttendanceRepository()
                val myStaffById = try {
                    attendanceRepository.fetchMyStaff().associateBy { it.id }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyMap()
                }
                val myRequests = attendanceRepository.fetchMyAttendanceRequests()
                    .filter { it.status == "pending" && it.requestedByUserId == userId }
                val ownerRequests = if (attendanceRepository.hasOwnerAttendanceAccess()) {
                    attendanceRepository.fetchOwnerAttendanceRequests()
                } else emptyList()
                val staffById = if (ownerRequests.isNotEmpty()) {
                    attendanceRepository.fetchOwnerStaff().associateBy { it.id }
                } else emptyMap()
                val attendanceItems = buildList {
                    myRequests.forEach { request ->
                        val staffName = myStaffById[request.staffId]?.displayName ?: "My attendance"
                        add(HomeApprovalInboxItem(
                            id = "updates-attendance-sent-${request.id}",
                            source = "Attendance",
                            title = staffName,
                            detail = "Sent attendance request • ${request.attendanceDate}",
                            requestId = request.id,
                            outgoing = true
                        ))
                    }
                    ownerRequests.filterNot { it.requestedByUserId == userId }.forEach { request ->
                        val staffName = staffById[request.staffId]?.displayName?.takeIf { it.isNotBlank() } ?: "Staff attendance"
                        add(HomeApprovalInboxItem(
                            id = "updates-attendance-owner-${request.id}",
                            source = "Attendance",
                            title = staffName,
                            detail = "Approval required • ${request.attendanceDate}",
                            requestId = request.id,
                            outgoing = false
                        ))
                    }
                }
                Triple(partyItems, groupItems, attendanceItems)
            }
            onlinePartyApprovalInbox = result.first
            onlineGroupApprovalInbox = result.second
            attendanceApprovalInbox = result.third
            saveCachedHomeApprovalInbox(approvalInboxPrefs, sessionUserId, "online_party", result.first)
            saveCachedHomeApprovalInbox(approvalInboxPrefs, sessionUserId, "online_groups", result.second)
            saveCachedHomeApprovalInbox(approvalInboxPrefs, sessionUserId, "attendance", result.third)
            inboxRefreshFinished = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Keep the cached inbox visible; a temporary refresh failure must not
            // turn a previously populated Updates screen into an empty one.
            updatesInboxError = "Couldn't refresh updates. Check your internet connection and try again."
            inboxRefreshFinished = true
        } finally {
            updatesInboxLoading = false
            if (inboxRefreshFinished) {
                updatesInboxRefreshCompleted++
            }
        }
    }

    // After the gold header animation completes, show a second blue sweep
    // over the same header border to cover the final Updates list refresh.
    LaunchedEffect(updatesInboxRefreshCompleted, updatesInboxLoading, showAttendanceInvitesInUpdates) {
        if (!showAttendanceInvitesInUpdates || updatesInboxRefreshCompleted == 0 || updatesInboxLoading) {
            updatesBlueLoading = false
            return@LaunchedEffect
        }
        try {
            kotlinx.coroutines.delay(1_000L)
            if (updatesInboxLoading) return@LaunchedEffect
            updatesBlueLoading = true
            kotlinx.coroutines.delay(3_000L)
        } finally {
            updatesBlueLoading = false
        }
    }

    LaunchedEffect(Unit) {
        // Synchronous local preference reads are intentionally tiny; this lets
        // Home paint the cached Supply card before session/network refresh completes.
        val cachedUserId = cloudAuthManager.currentUser()?.userId
        if (!cachedUserId.isNullOrBlank()) {
            val cachedKey = "user_${cachedUserId}_"
            if (supplierSummaryPrefs.contains("${cachedKey}connections")) {
                supplierConnectionCount = supplierSummaryPrefs.getInt("${cachedKey}connections", 0)
                supplierBuyerCount = supplierSummaryPrefs.getInt("${cachedKey}buyers", 0)
                supplierSupplierCount = supplierSummaryPrefs.getInt("${cachedKey}suppliers", 0)
                supplierPendingApprovalCount = supplierSummaryPrefs.getInt("${cachedKey}approval", 0)
                supplierPendingDeliveryCount = supplierSummaryPrefs.getInt("${cachedKey}delivery", 0)
                pendingBuyerRequestCount = supplierSummaryPrefs.getInt("${cachedKey}buyer_requests", 0)
                pendingOutgoingSupplierRequestCount = supplierSummaryPrefs.getInt("${cachedKey}outgoing_requests", 0)
            }
        }
    }

    LaunchedEffect(cloudUser?.userId, onlineSessionResolved) {
        val userId = cloudUser?.userId
        if (userId.isNullOrBlank()) {
            if (!onlineSessionResolved) return@LaunchedEffect
            pendingSupplierInvites = emptyList()
            pendingOutgoingSupplierInvites = emptyList()
            supplierConnectionCount = 0
            supplierBuyerCount = 0
            supplierSupplierCount = 0
            supplierPendingApprovalCount = 0
            supplierPendingDeliveryCount = 0
            pendingBuyerRequestCount = 0
            pendingOutgoingSupplierRequestCount = 0
            return@LaunchedEffect
        }

        // Paint cached values first; refresh the summary independently in the background.
        val cacheKey = "user_${userId}_"
        if (supplierSummaryPrefs.contains("${cacheKey}connections")) {
            supplierConnectionCount = supplierSummaryPrefs.getInt("${cacheKey}connections", 0)
            supplierBuyerCount = supplierSummaryPrefs.getInt("${cacheKey}buyers", 0)
            supplierSupplierCount = supplierSummaryPrefs.getInt("${cacheKey}suppliers", 0)
            supplierPendingApprovalCount = supplierSummaryPrefs.getInt("${cacheKey}approval", 0)
            supplierPendingDeliveryCount = supplierSummaryPrefs.getInt("${cacheKey}delivery", 0)
            pendingBuyerRequestCount = supplierSummaryPrefs.getInt("${cacheKey}buyer_requests", 0)
            pendingOutgoingSupplierRequestCount = supplierSummaryPrefs.getInt("${cacheKey}outgoing_requests", 0)
        }

        try {
            val latestConnections = withContext(Dispatchers.IO) {
                supplierOrderRepository.fetchMySupplierConnections()
            }
            val latestIncoming = withContext(Dispatchers.IO) {
                supplierOrderRepository.fetchMySupplierInvites()
            }
            val latestOutgoing = withContext(Dispatchers.IO) {
                supplierOrderRepository.fetchMyOutgoingSupplierInvites()
            }
            val latestOrders = withContext(Dispatchers.IO) {
                supplierOrderRepository.fetchMyOrders()
            }

            val buyers = latestConnections.count { it.relationship != "buyer" }
            val suppliers = latestConnections.count { it.relationship == "buyer" }
            val approvalCount = latestOrders.count {
                it.status == "sent" || it.status == "awaiting_sender_approval"
            }
            val deliveryCount = latestOrders.count { it.status == "pending_delivery" }

            pendingSupplierInvites = latestIncoming
            pendingOutgoingSupplierInvites = latestOutgoing
            supplierConnectionCount = latestConnections.size
            supplierBuyerCount = buyers
            supplierSupplierCount = suppliers
            supplierPendingApprovalCount = approvalCount
            supplierPendingDeliveryCount = deliveryCount
            pendingBuyerRequestCount = latestIncoming.size
            pendingOutgoingSupplierRequestCount = latestOutgoing.size

            supplierSummaryPrefs.edit()
                .putInt("${cacheKey}connections", latestConnections.size)
                .putInt("${cacheKey}buyers", buyers)
                .putInt("${cacheKey}suppliers", suppliers)
                .putInt("${cacheKey}approval", approvalCount)
                .putInt("${cacheKey}delivery", deliveryCount)
                .putInt("${cacheKey}buyer_requests", latestIncoming.size)
                .putInt("${cacheKey}outgoing_requests", latestOutgoing.size)
                .apply()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Keep cached values visible when the network is unavailable.
        }
    }

    LaunchedEffect(sharingGroups) {
        groupExpenseTotals = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.IO
        ) {
            val expenseDao = LedgerDatabaseProvider.get(context).groupExpenseDao()
            sharingGroups.associate { group ->
                group.id to expenseDao.getByGroup(group.id).sumOf { it.amount }
            }
        }
    }

    LaunchedEffect(onlineGroups, cloudUser?.userId) {
        val userId = cloudUser?.userId?.takeIf { it.isNotBlank() }
        if (userId == null) {
            onlineGroupExpenseTotals = emptyMap()
            onlineGroupReceivableTotal = 0.0
            onlineGroupPayableTotal = 0.0
            return@LaunchedEffect
        }
        onlineGroupExpenseTotals = onlineGroups.associate { group ->
            group.id to (
                cloudGroupCache.loadDetail(userId, group.id)
                    ?.expenseData?.expenses
                    ?.filterNot { it.title.trim().equals("Settled", ignoreCase = true) }
                    ?.sumOf { it.amount }
                    ?: onlineGroupExpenseTotals[group.id]
                    ?: 0.0
            )
        }

        fun memberBalanceFromCache(group: CloudGroup): Pair<Double, Double> {
            val detail = cloudGroupCache.loadDetail(userId, group.id)
                ?: return 0.0 to 0.0
            val userId = detail.currentUserId
                ?: return 0.0 to 0.0
            val member = detail.members.firstOrNull {
                it.userId == userId && it.status == "joined"
            } ?: return 0.0 to 0.0
            val data = detail.expenseData ?: return 0.0 to 0.0

            val balancePaise = CloudGroupBalanceCalculator.calculate(
                members = detail.members,
                splits = data.splits,
                payments = data.payments,
                settlements = data.settlements
            )[member.id]?.remainingBalancePaise ?: 0L

            return if (balancePaise < 0L) {
                -balancePaise / 100.0 to 0.0
            } else {
                0.0 to balancePaise / 100.0
            }
        }

        val balancesByGroup = onlineGroups.associate { group ->
            group.id to memberBalanceFromCache(group)
        }.toMutableMap()

        fun publishOnlineGroupBalances() {
            onlineGroupReceivableTotal =
                balancesByGroup.values.sumOf { it.first }
            onlineGroupPayableTotal =
                balancesByGroup.values.sumOf { it.second }
        }

        // Show cached balances immediately, including when offline.
        publishOnlineGroupBalances()

        if (userId != null) {
            for (group in onlineGroups) {
                try {
                    val result = withContext(Dispatchers.IO) {
                        val members = cloudGroupRepository.loadMembers(group.id)
                        val expenseData = cloudGroupRepository.loadGroupExpenses(group.id)
                        members to expenseData
                    }

                    val members = result.first
                    val expenseData = result.second

                    cloudGroupCache.saveDetail(
                        userId = userId,
                        groupId = group.id,
                        group = group,
                        members = members,
                        currentUserId = userId,
                        expenseData = expenseData
                    )

                    val accountMember = members.firstOrNull {
                        it.userId == userId && it.status == "joined"
                    }

                    val balancePaise = if (accountMember != null) {
                        CloudGroupBalanceCalculator.calculate(
                            members = members,
                            splits = expenseData.splits,
                            payments = expenseData.payments,
                            settlements = expenseData.settlements
                        )[accountMember.id]?.remainingBalancePaise ?: 0L
                    } else {
                        0L
                    }

                    balancesByGroup[group.id] = if (balancePaise < 0L) {
                        -balancePaise / 100.0 to 0.0
                    } else {
                        0.0 to balancePaise / 100.0
                    }

                    onlineGroupExpenseTotals =
                        onlineGroupExpenseTotals + (
                            group.id to expenseData.expenses
                                .filterNot {
                                    it.title.trim().equals("Settled", ignoreCase = true)
                                }
                                .sumOf { it.amount }
                        )

                    publishOnlineGroupBalances()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Preserve cached balance for groups that cannot be refreshed.
                }
            }
        }
    }

    LaunchedEffect(staffMembers) {
        totalStaffAdvanceOutstanding =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val dao = LedgerDatabaseProvider.get(context).staffDao()

                dao.getAllStaff().sumOf { staff ->
                    val advances = dao.getStaffAdvanceTransactions(staff.id)
                    val given = advances
                        .filter { it.transactionType == "GIVE" }
                        .sumOf { it.amount }
                    val adjusted = advances
                        .filter { it.transactionType == "ADJUST" }
                        .sumOf { it.amount }

                    (given - adjusted).coerceAtLeast(0.0)
                }
            }
    }

    LaunchedEffect(staffMembers, salesSummaryRefreshTrigger, managementSummaryMonthKey) {
        val totals = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val dao = LedgerDatabaseProvider.get(context).staffDao()
            val month = java.time.YearMonth.now()
            val monthKey = month.toString()
            val zone = java.time.ZoneId.systemDefault()

            fun monthOf(timestamp: Long): java.time.YearMonth =
                java.time.Instant.ofEpochMilli(timestamp)
                    .atZone(zone)
                    .toLocalDate()
                    .let { java.time.YearMonth.from(it) }

            fun dayOf(timestamp: Long): Int =
                java.time.Instant.ofEpochMilli(timestamp)
                    .atZone(zone)
                    .dayOfMonth
                    .coerceAtMost(30)

            dao.getAllStaff()
                .filter { it.isActive }
                .fold(0.0 to 0.0) { totals, staff ->
                    val revisions = dao.getSalaryRevisions(staff.id)
                    val payments = dao.getSalaryPayments(staff.id)
                    val advances = dao.getStaffAdvanceTransactions(staff.id)
                    val deductions = dao.getStaffSalaryDeductions(staff.id)

                    val joiningMonth = monthOf(staff.joiningDate)
                    val firstEligibleDay =
                        if (month == joiningMonth) dayOf(staff.joiningDate) else 1

                    val salaryForMonth =
                        if (month < joiningMonth || firstEligibleDay > 30) {
                            0.0
                        } else {
                            (firstEligibleDay..30).sumOf { payrollDay ->
                                val revision = revisions
                                    .filter {
                                        val revisionMonth = monthOf(it.effectiveDate)
                                        revisionMonth < month ||
                                            (revisionMonth == month &&
                                                dayOf(it.effectiveDate) <= payrollDay)
                                    }
                                    .maxWithOrNull(
                                        compareBy<com.ledger.app.data.SalaryRevisionEntity> {
                                            monthOf(it.effectiveDate)
                                        }.thenBy {
                                            dayOf(it.effectiveDate)
                                        }.thenBy {
                                            it.id
                                        }
                                    )

                                (revision?.amount ?: 0.0) / 30.0
                            }
                        }

                    val alreadyPaid = payments
                        .filter { it.salaryMonth == monthKey }
                        .sumOf { it.amount }

                    val adjustedAdvances = advances
                        .filter {
                            it.transactionType == "ADJUST" &&
                                it.salaryMonth == monthKey
                        }
                        .sumOf { it.amount }

                    val totalDeductions = deductions
                        .filter { it.salaryMonth == monthKey }
                        .sumOf { it.amount }

                    val remaining = salaryForMonth - alreadyPaid -
                        adjustedAdvances - totalDeductions

                    val normalizedRemaining =
                        if (kotlin.math.abs(remaining) < 0.005) 0.0 else remaining

                    (totals.first + salaryForMonth) to
                        (totals.second + normalizedRemaining)
                }
        }

        totalMonthlyStaffSalary = totals.first
        totalRemainingStaffSalary = totals.second

        managementSummaryPrefs.edit()
            .putString(
                "staff_monthly_salary_$managementSummaryMonthKey",
                totals.first.toString()
            )
            .putString(
                "staff_remaining_salary_$managementSummaryMonthKey",
                totals.second.toString()
            )
            .apply()
    }

    LaunchedEffect(context) {
        val totals = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val database = LedgerDatabaseProvider.get(context)
            val repository = LedgerRepository(database)
            val asOf = System.currentTimeMillis()

            val partyInterestPositions = repository.getParties().map { party ->
                val entries = repository.getEntries(party.id)
                val emiTransactionIds = database.emiScheduleDao()
                    .getByPartyId(party.id)
                    .mapTo(mutableSetOf()) { it.transactionId }
                val nonEmiEntries = entries.filterNot { it.id in emiTransactionIds }
                val partySettlements = database.transactionSettlementDao()
                    .getByPartyId(party.id)

                com.ledger.app.data.calculateInterestAccountPosition(
                    transactions = nonEmiEntries,
                    records = repository.getInterestAccountEntries(party.id),
                    asOf = asOf,
                    settlements = partySettlements
                )
            }
            val interestTotal = partyInterestPositions.sumOf { it.receivable }
            val payableInterest = partyInterestPositions.sumOf { it.payable }

            val memberDao = database.sharingMemberDao()
            val expenseDao = database.groupExpenseDao()
            val splitDao = database.groupExpenseSplitDao()
            val paymentDao = database.groupExpensePaymentDao()
            val settlementDao = database.groupSettlementDao()

            val groupTotals = database.sharingGroupDao().getAll().fold(0.0 to 0.0) { totals, group ->
                val members = memberDao.getByGroup(group.id)
                    .filterNot { it.name.trim().equals("You", ignoreCase = true) }
                val expenses = expenseDao.getByGroup(group.id)
                val splitsByExpense = expenses.associate { expense ->
                    expense.id to splitDao.getByExpense(expense.id)
                }
                val paymentsByExpense = expenses.associate { expense ->
                    expense.id to paymentDao.getByExpense(expense.id)
                }
                val settlements = settlementDao.getByGroup(group.id)

                val balances = members.map { member ->
                    val spent = splitsByExpense.values.asSequence()
                        .flatten()
                        .filter { it.memberId == member.id }
                        .sumOf { it.amount }
                    val paid = paymentsByExpense.values.asSequence()
                        .flatten()
                        .filter { it.memberId == member.id }
                        .sumOf { it.amount }
                    val received = settlements.asSequence()
                        .filter { it.memberId == member.id }
                        .sumOf { it.amount }
                    spent - paid - received
                }

                (totals.first + balances.sumOf { it.coerceAtLeast(0.0) }) to
                    (totals.second + balances.sumOf { (-it).coerceAtLeast(0.0) })
            }
            Triple(interestTotal, payableInterest, groupTotals.first) to groupTotals.second
        }

        receivableInterestTotal = totals.first.first
        payableInterestTotal = totals.first.second
        groupReceivableTotal = totals.first.third
        groupPayableTotal = totals.second
    }

    LaunchedEffect(uiState.parties, uiState.partyBalances, isReceivableExpanded, isPayableExpanded) {
        val totals = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.IO
        ) {
                val database = LedgerDatabaseProvider.get(context)
                val repository = LedgerRepository(database)
                var receivableTotal = 0.0
                var payableTotal = 0.0
                val receivableByParty = mutableMapOf<Long, Double>()
                val payableByParty = mutableMapOf<Long, Double>()

                fun remainingEmi(
                    entry: com.ledger.app.data.LedgerEntryEntity,
                    schedules: List<com.ledger.app.data.EmiScheduleEntity>,
                    settlements: List<com.ledger.app.data.EmiChargeSettlementEntity>
                ): Double {
                    val matching = schedules
                        .filter { it.transactionId == entry.id }
                        .sortedBy { it.installmentNumber }
                    if (matching.isEmpty()) return 0.0

                    val history = settlements.filter { it.transactionId == entry.id }
                    val settledEmiAmountTotal =
                        history.sumOf { it.emiAmount.coerceAtLeast(0.0) }
                    val settledInterestAmountTotal =
                        history.sumOf { it.interestAmount.coerceAtLeast(0.0) }

                    val baseDate = java.util.Calendar.getInstance().apply {
                        timeInMillis = entry.transactionDate
                        add(java.util.Calendar.MONTH, 1)
                    }
                    fun localDate(millis: Long): java.time.LocalDate {
                        val c = java.util.Calendar.getInstance().apply {
                            timeInMillis = millis
                        }
                        return java.time.LocalDate.of(
                            c.get(java.util.Calendar.YEAR),
                            c.get(java.util.Calendar.MONTH) + 1,
                            c.get(java.util.Calendar.DAY_OF_MONTH)
                        )
                    }

                    val delayDays = java.time.temporal.ChronoUnit.DAYS.between(
                        localDate(baseDate.timeInMillis),
                        localDate(matching.first().dueDate)
                    ).coerceAtLeast(0L)
                    val delayInterest = kotlin.math.round(
                        kotlin.math.abs(entry.amount) *
                            entry.interestRate.coerceAtLeast(0.0) *
                            delayDays / 36500.0 * 100.0
                    ) / 100.0

                    // Pending already contains the unpaid part of partial EMIs.
                    val pending = matching.filter { !it.isPaid }
                        .sumOf { (it.amount - it.paidAmount).coerceAtLeast(0.0) }
                    val partial = matching.filter {
                        it.paidAmount > 0.0 && it.paidAmount < it.amount
                    }
                    val partialRemaining = partial.sumOf {
                        (it.amount - it.paidAmount).coerceAtLeast(0.0)
                    }

                    val today = java.util.Calendar.getInstance().apply {
                        set(java.util.Calendar.HOUR_OF_DAY, 0)
                        set(java.util.Calendar.MINUTE, 0)
                        set(java.util.Calendar.SECOND, 0)
                        set(java.util.Calendar.MILLISECOND, 0)
                    }.timeInMillis

                    val overdueInterest = partial.sumOf { emi ->
                        val dueStart = java.util.Calendar.getInstance().apply {
                            timeInMillis = emi.dueDate
                            set(java.util.Calendar.HOUR_OF_DAY, 0)
                            set(java.util.Calendar.MINUTE, 0)
                            set(java.util.Calendar.SECOND, 0)
                            set(java.util.Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        val days = if (today > dueStart) {
                            (today - dueStart) / 86_400_000L
                        } else 0L
                        (emi.amount - emi.paidAmount).coerceAtLeast(0.0) *
                            entry.interestRate.coerceAtLeast(0.0) * days / 36500.0
                    }

                    val settledEmiOverdueInterest = history.sumOf { settlement ->
                        val settlementStart = java.util.Calendar.getInstance().apply {
                            timeInMillis = settlement.settlementDate
                            set(java.util.Calendar.HOUR_OF_DAY, 0)
                            set(java.util.Calendar.MINUTE, 0)
                            set(java.util.Calendar.SECOND, 0)
                            set(java.util.Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        val days = ((today - settlementStart) / 86_400_000L)
                            .coerceAtLeast(0L)
                        kotlin.math.round(
                            settlement.emiAmount.coerceAtLeast(0.0) *
                                entry.interestRate.coerceAtLeast(0.0) *
                                days / 36500.0 * 100.0
                        ) / 100.0
                    }

                    val adjustedOverdueInterest =
                        (overdueInterest - settledEmiOverdueInterest).coerceAtLeast(0.0)
                    val adjustedPartialRemaining =
                        (partialRemaining - settledEmiAmountTotal).coerceAtLeast(0.0)

                    return (
                        pending +
                            delayInterest.coerceAtLeast(0.0) +
                            adjustedPartialRemaining +
                            adjustedOverdueInterest -
                            settledInterestAmountTotal
                    ).coerceAtLeast(0.0)
                }
                uiState.parties.forEach { party ->
                    val entries = repository.getEntries(party.id)
                    val schedules = database.emiScheduleDao().getByPartyId(party.id)
                    val emiSettlements = schedules
                        .map { it.transactionId }
                        .distinct()
                        .flatMap { transactionId ->
                            database.emiChargeSettlementDao()
                                .getByTransactionId(transactionId)
                        }

                    entries.filter {
                        it.type == com.ledger.app.data.EntryType.CREDIT
                    }.forEach { entry ->
                        val amount = remainingEmi(entry, schedules, emiSettlements)
                        receivableTotal += amount
                        receivableByParty[party.id] =
                            (receivableByParty[party.id] ?: 0.0) + amount
                    }
                    entries.filter {
                        it.type == com.ledger.app.data.EntryType.DEBIT
                    }.forEach { entry ->
                        val amount = remainingEmi(entry, schedules, emiSettlements)
                        payableTotal += amount
                        payableByParty[party.id] =
                            (payableByParty[party.id] ?: 0.0) + amount
                    }
                }
                Triple(receivableTotal to payableTotal, receivableByParty, payableByParty)
        }
        receivableEmiTotal = totals.first.first
        payableEmiTotal = totals.first.second
        partyReceivableEmiBalances = totals.second
        partyPayableEmiBalances = totals.third
    }

    LaunchedEffect(Unit) {
        viewModel.loadParties()

        val database = LedgerDatabaseProvider.get(
            context.applicationContext as android.app.Application
        )
        val repository = LedgerRepository(database)
        profileName = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.IO
        ) {
            repository.getProfile()?.name?.trim().orEmpty()
        }
    }


    var showAutoSyncOffDialog by remember { mutableStateOf(false) }
    var openFooterSettingsFromSidebar by remember { mutableStateOf(false) }
    var showSidebarCurrencyMenu by remember { mutableStateOf(false) }
    var sidebarCurrencyRefresh by remember { mutableStateOf(0) }
    val sidebarCurrencyLabel = remember(sidebarCurrencyRefresh) {
        "${CurrencySettings.selectedOption.label} (${CurrencySettings.symbol})"
    }

    if (showAutoSyncOffDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showAutoSyncOffDialog = false },
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    Modifier.border(
                        width = 1.dp,
                        color = Color(0xFFE5E7EB),
                        shape = RoundedCornerShape(28.dp)
                    )
                ),
            shape = RoundedCornerShape(28.dp),
            containerColor = Color.White,
            tonalElevation = 0.dp,
            title = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("☁️", fontSize = 30.sp)
                    Text(
                        text = "Turn Auto Sync Off?",
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1F2937),
                        style = MaterialTheme.typography.titleLarge
                    )
                }
            },
            text = {
                Text(
                    text = "You can turn Auto Sync off temporarily if you want to Add, Edit, and Delete many transactions without syncing again and again.",
                    color = Color(0xFF4B5563),
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 22.sp
                )
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    onClick = {
                        showAutoSyncOffDialog = false
                        onAutoSyncOff()
                    },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2563EB),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.height(40.dp)
                ) {
                    Text(
                        "Turn Auto Sync Off",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.OutlinedButton(
                    onClick = { showAutoSyncOffDialog = false },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        Color(0xFFD1D5DB)
                    ),
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                        contentColor = Color(0xFF374151)
                    ),
                    modifier = Modifier.height(40.dp)
                ) {
                    Text("Cancel", fontWeight = FontWeight.Medium, fontSize = 12.sp)
                }
            },
            titleContentColor = Color(0xFF1F2937),
            textContentColor = Color(0xFF4B5563)
        )
    }


    val updatesBorderTransition = rememberInfiniteTransition(label = "updates-gold-border")
    val updatesBorderRotation by updatesBorderTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing)
        ),
        label = "updates-gold-border-rotation"
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding(),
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
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(60.dp)
                            .drawWithContent {
                                drawContent()
                                if ((showAttendanceInvitesInUpdates && updatesInboxLoading) || onlinePartyBalanceLoadingIds.isNotEmpty()) {
                                    val borderPath = Path().apply {
                                        addRoundRect(
                                            RoundRect(
                                                left = 1.5.dp.toPx(),
                                                top = 1.5.dp.toPx(),
                                                right = size.width - 1.5.dp.toPx(),
                                                bottom = size.height - 1.5.dp.toPx(),
                                                cornerRadius = CornerRadius(16.dp.toPx())
                                            )
                                        )
                                    }
                                    val pathMeasure = PathMeasure().apply {
                                        setPath(borderPath, false)
                                    }
                                    val perimeter = pathMeasure.length

                                    if (perimeter > 0f) {
                                        val startDistance =
                                            (updatesBorderRotation / 360f) * perimeter
                                        val segmentLength = perimeter * 0.14f
                                        val endDistance = startDistance + segmentLength
                                        val lightPath = Path()

                                        if (endDistance <= perimeter) {
                                            pathMeasure.getSegment(
                                                startDistance,
                                                endDistance,
                                                lightPath,
                                                true
                                            )
                                        } else {
                                            pathMeasure.getSegment(
                                                startDistance,
                                                perimeter,
                                                lightPath,
                                                true
                                            )
                                            pathMeasure.getSegment(
                                                0f,
                                                endDistance - perimeter,
                                                lightPath,
                                                true
                                            )
                                        }

                                        drawPath(
                                            path = lightPath,
                                            color = Color(0xFFD4AF37).copy(alpha = 0.22f),
                                            style = Stroke(
                                                width = 3.5.dp.toPx(),
                                                cap = StrokeCap.Round
                                            )
                                        )
                                        drawPath(
                                            path = lightPath,
                                            brush = Brush.linearGradient(
                                                colors = listOf(
                                                    Color(0xFFB8860B),
                                                    Color(0xFFFFD76A),
                                                    Color(0xFFFFF4D6),
                                                    Color(0xFFD4AF37),
                                                    Color(0xFFFFE8A3)
                                                )
                                            ),
                                            style = Stroke(
                                                width = 1.5.dp.toPx(),
                                                cap = StrokeCap.Round
                                            )
                                        )
                                    }
                                } else if (showAttendanceInvitesInUpdates && updatesBlueLoading) {
                                    val borderPath = Path().apply {
                                        addRoundRect(
                                            RoundRect(
                                                left = 1.5.dp.toPx(),
                                                top = 1.5.dp.toPx(),
                                                right = size.width - 1.5.dp.toPx(),
                                                bottom = size.height - 1.5.dp.toPx(),
                                                cornerRadius = CornerRadius(16.dp.toPx())
                                            )
                                        )
                                    }
                                    val pathMeasure = PathMeasure().apply {
                                        setPath(borderPath, false)
                                    }
                                    val perimeter = pathMeasure.length

                                    if (perimeter > 0f) {
                                        val startDistance =
                                            (updatesBorderRotation / 360f) * perimeter
                                        val segmentLength = perimeter * 0.14f
                                        val endDistance = startDistance + segmentLength
                                        val lightPath = Path()

                                        if (endDistance <= perimeter) {
                                            pathMeasure.getSegment(
                                                startDistance,
                                                endDistance,
                                                lightPath,
                                                true
                                            )
                                        } else {
                                            pathMeasure.getSegment(
                                                startDistance,
                                                perimeter,
                                                lightPath,
                                                true
                                            )
                                            pathMeasure.getSegment(
                                                0f,
                                                endDistance - perimeter,
                                                lightPath,
                                                true
                                            )
                                        }

                                        drawPath(
                                            path = lightPath,
                                            color = Color(0xFF2196F3).copy(alpha = 0.22f),
                                            style = Stroke(
                                                width = 3.5.dp.toPx(),
                                                cap = StrokeCap.Round
                                            )
                                        )
                                        drawPath(
                                            path = lightPath,
                                            brush = Brush.linearGradient(
                                                colors = listOf(
                                                    Color(0xFF1565C0),
                                                    Color(0xFF42A5F5),
                                                    Color(0xFFE3F2FD),
                                                    Color(0xFF2196F3),
                                                    Color(0xFF90CAF9)
                                                )
                                            ),
                                            style = Stroke(
                                                width = 1.5.dp.toPx(),
                                                cap = StrokeCap.Round
                                            )
                                        )
                                    }
                                }
                            }
                    ) {
                    OutlinedTextField(
                        value = uiState.searchQuery,
                        onValueChange = viewModel::setSearchQuery,
                        modifier = Modifier.fillMaxWidth().height(60.dp),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = "Search"
                            )
                        },
                        placeholder = {
                            Text("Search", fontSize = 14.sp, lineHeight = 16.sp)
                        },
                        trailingIcon = {
                            if (hasValidatedInternet) {
                                val connectionLabel = when {
                                    !onlineSessionResolved ||
                                        isOnlineConnectionChecking ||
                                        attendanceInviteBusy -> "Checking"
                                    onlineGroupsError != null -> "Retry"
                                    cloudUser != null -> "Online"
                                    else -> "Not connected"
                                }
                                val connectionTint = when (connectionLabel) {
                                    "Online" -> Color(0xFF2E7D32)
                                    "Retry" -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Row(
                                    modifier = Modifier.padding(end = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = connectionLabel,
                                        fontSize = 10.sp,
                                        color = connectionTint,
                                        maxLines = 1
                                    )
                                    IconButton(
                                        onClick = {
                                            if (cloudUser == null) {
                                                onProfileClick()
                                            } else {
                                                onlineGroupsLoadTrigger++
                                            }
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        if (!onlineSessionResolved ||
                                            isOnlineConnectionChecking ||
                                            attendanceInviteBusy
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Outlined.CloudDone,
                                                contentDescription = "Check Ledger Online connection",
                                                tint = connectionTint,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Box {
                        Surface(
                            modifier = Modifier.size(46.dp),
                            shape = CircleShape,
                            color = Color.White,
                            shadowElevation = 1.dp
                        ) {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreVert,
                                    contentDescription = "Open navigation sidebar"
                                )
                            }
                        }
                    }

                    if (showMenu) {
                        Dialog(
                            onDismissRequest = { showMenu = false },
                            properties = androidx.compose.ui.window.DialogProperties(
                                usePlatformDefaultWidth = false
                            )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.42f))
                            ) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = true,
                                        modifier = Modifier
                                            .width(300.dp)
                                            .fillMaxSize(),
                                        enter = androidx.compose.animation.slideInHorizontally(
                                            initialOffsetX = { -it }
                                        ) + androidx.compose.animation.fadeIn(),
                                        exit = androidx.compose.animation.slideOutHorizontally(
                                            targetOffsetX = { -it }
                                        ) + androidx.compose.animation.fadeOut()
                                    ) {
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clickable(enabled = false) {},
                                            shape = RoundedCornerShape(
                                                topEnd = 24.dp,
                                                bottomEnd = 24.dp
                                            ),
                                            color = Color(0xFFFFFEFA),
                                            shadowElevation = 12.dp
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .statusBarsPadding()
                                                    .navigationBarsPadding()
                                                .verticalScroll(rememberScrollState())
                                                    .padding(
                                                        horizontal = 18.dp,
                                                        vertical = 18.dp
                                                    ),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(bottom = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Surface(
                                                        modifier = Modifier.size(44.dp),
                                                        shape = RoundedCornerShape(14.dp),
                                                        color = Color(0xFFFFE7A3)
                                                    ) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            Icon(
                                                                imageVector = Icons.Outlined.Storage,
                                                                contentDescription = null,
                                                                tint = Color(0xFF805B00)
                                                            )
                                                        }
                                                    }
                                                    Column(
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .padding(start = 12.dp)
                                                    ) {
                                                        Text(
                                                            text = "Ledger",
                                                            style = MaterialTheme.typography.titleLarge,
                                                            fontWeight = FontWeight.Bold,
                                                            color = Color(0xFF242424)
                                                        )
                                                        Text(
                                                            text = profileName.ifBlank {
                                                                "Personal Finance"
                                                            },
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = Color(0xFF77736A),
                                                            maxLines = 1
                                                        )
                                                    }
                                                    IconButton(
                                                        onClick = { showMenu = false }
                                                    ) {
                                                        Text("✕", color = Color(0xFF686868))
                                                    }
                                                }

                                                androidx.compose.material3.HorizontalDivider(
                                                    color = Color(0xFFECE5D5)
                                                )





                                                Surface(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            showMenu = false
                                                            onProfileClick()
                                                        },
                                                    shape = RoundedCornerShape(13.dp),
                                                    color = Color.Transparent
                                                ) {
                                                    Row(
                                                modifier = Modifier.padding(
                                                    horizontal = 14.dp,
                                                    vertical = 13.dp
                                                ),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.AccountCircle,
                                                    contentDescription = null,
                                                    tint = Color(0xFF6D6557)
                                                )
                                                Text(
                                                    text = "Profile & Settings",
                                                    modifier = Modifier.padding(start = 12.dp),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = Color(0xFF303030)
                                                )
                                            }
                                                }

                                                Surface(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            showMenu = false
                                                            onReportsClick()
                                                        },
                                                    shape = RoundedCornerShape(13.dp),
                                                    color = Color.Transparent
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(
                                                            horizontal = 14.dp,
                                                            vertical = 13.dp
                                                        ),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Outlined.Storage,
                                                            contentDescription = null,
                                                            tint = Color(0xFF6D6557)
                                                        )
                                                        Text(
                                                            text = "Reports",
                                                            modifier = Modifier.padding(start = 12.dp),
                                                            style = MaterialTheme.typography.titleSmall,
                                                            color = Color(0xFF303030)
                                                        )
                                                    }
                                                }

                                                Surface(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable {
                                                            showMenu = false
                                                            showAddOptionsDialog = true
                                                        },
                                                    shape = RoundedCornerShape(13.dp),
                                                    color = Color(0xFFEDE7F6)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(
                                                            horizontal = 14.dp,
                                                            vertical = 13.dp
                                                        ),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Outlined.Add,
                                                            contentDescription = null,
                                                            tint = Color(0xFF6A3FA0)
                                                        )
                                                        Text(
                                                            text = "Add",
                                                            modifier = Modifier.padding(start = 12.dp),
                                                            style = MaterialTheme.typography.titleSmall,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = Color(0xFF6A3FA0)
                                                        )
                                                    }
                                                }



                                    

                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                showMenu = false
                                                if (autoSyncOff) {
                                                    onAutoSyncOn()
                                                } else {
                                                    showAutoSyncOffDialog = true
                                                }
                                            },
                                        shape = RoundedCornerShape(13.dp),
                                        color = if (autoSyncOff)
                                            Color(0xFFE4F7E9)
                                        else
                                            Color(0xFFEAF2FF)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(
                                                horizontal = 14.dp,
                                                vertical = 13.dp
                                            ),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = if (autoSyncOff) "🔄" else "☁️",
                                                fontSize = 20.sp
                                            )
                                            Text(
                                                text = if (autoSyncOff)
                                                    "Auto sync on"
                                                else
                                                    "Auto sync off",
                                                modifier = Modifier.padding(start = 12.dp),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (autoSyncOff)
                                                    Color(0xFF176B35)
                                                else
                                                    Color(0xFF234E8A)
                                            )
                                        }
                                    }

                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { showSidebarCurrencyMenu = true },
                                            shape = RoundedCornerShape(13.dp),
                                            color = Color(0xFFE8F5E9)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("💱", fontSize = 20.sp)
                                                Column(modifier = Modifier.padding(start = 12.dp)) {
                                                    Text(
                                                        text = "Currency Settings",
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = Color(0xFF23613A)
                                                    )
                                                    Text(
                                                        text = sidebarCurrencyLabel,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = Color(0xFF39764E)
                                                    )
                                                }
                                            }
                                        }
                                        androidx.compose.material3.DropdownMenu(
                                            expanded = showSidebarCurrencyMenu,
                                            onDismissRequest = { showSidebarCurrencyMenu = false },
                                            modifier = Modifier.background(Color.White)
                                        ) {
                                            CurrencySettings.options.forEach { option ->
                                                androidx.compose.material3.DropdownMenuItem(
                                                    text = { Text("${option.label} (${option.symbol})") },
                                                    onClick = {
                                                        CurrencySettings.setCurrency(context, option.code) { }
                                                        sidebarCurrencyRefresh++
                                                        showSidebarCurrencyMenu = false
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                showMenu = false
                                                openFooterSettingsFromSidebar = true
                                            },
                                        shape = RoundedCornerShape(13.dp),
                                        color = Color(0xFFEFF6FF)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("⚙️", fontSize = 20.sp)
                                            Text(
                                                text = "Footer Settings",
                                                modifier = Modifier.padding(start = 12.dp),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFF234E8A)
                                            )
                                        }
                                    }

                                    
Surface(
    modifier = Modifier
        .fillMaxWidth()
        .clickable {
            showMenu = false
            onActivityClick()
        },
    shape = RoundedCornerShape(13.dp),
    color = Color(0xFFE8F5E9)
) {
    Row(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("🕘", fontSize = 20.sp)
        Text(
            text = "Activity",
            modifier = Modifier.padding(start = 12.dp),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF176B35)
        )
    }
}


Surface(
    modifier = Modifier
        .fillMaxWidth()
        .clickable {
            showMenu = false
            onHelpClick()
        },
    shape = RoundedCornerShape(13.dp),
    color = Color(0xFFF1F5F9)
) {
    Row(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("❔", fontSize = 20.sp)
        Text(
            text = "Help",
            modifier = Modifier.padding(start = 12.dp),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF303030)
        )
    }
}

Surface(
    modifier = Modifier
        .fillMaxWidth()
        .clickable {
            showMenu = false
            val shareText = "Manage your accounts easily with Ledger. Download the app: https://play.google.com/store/apps/details?id=in.alignos.ledger&pcampaignid=web_share"
            val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, shareText)
            }
            context.startActivity(
                android.content.Intent.createChooser(shareIntent, "Share Ledger")
            )
        },
    shape = RoundedCornerShape(13.dp),
    color = Color(0xFFEFF6FF)
) {
    Row(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("📤", fontSize = 20.sp)
        Text(
            text = "Share",
            modifier = Modifier.padding(start = 12.dp),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF234E8A)
        )
    }
}

Spacer(Modifier.height(8.dp))
Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }

                                    Spacer(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxSize()
                                            .clickable { showMenu = false }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            LedgerBottomNavigation(
                selectedTab = navigationSelectedTab,
                isPremium = isPremium,
                openFooterSettings = openFooterSettingsFromSidebar,
                onFooterSettingsRequestHandled = { openFooterSettingsFromSidebar = false },
                onPartiesClick = onHomeClick,
                onExpensesClick = onDailyExpenseClick,
                onGroupSharingClick = onGroupSharingClick,
                onCalculateClick = onCalculateClick,
                onWriteClick = onWriteClick
            ,
onSalesClick = onSalesClick,
                onPlayClick = onPlayClick,
                onChatClick = onChatClick, onFeatureClick = onFeatureClick,
                onLedgerClick = onLedgerClick,
                onBusinessClick = onBusinessClick,
                onPropertyClick = onPropertyClick, onReadClick = onReadClick)
        },
        floatingActionButton = {
            if (!hideHomeDashboardCards) {
                Surface(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable {
                            showAddOptionsDialog = true
                        },
                    shape = RoundedCornerShape(18.dp),
                    color = if (isPremium) Color(0xFFFFC247)
                        else MaterialTheme.colorScheme.primary,
                    contentColor = if (isPremium) Color(0xFF302000)
                        else MaterialTheme.colorScheme.onPrimary,
                    shadowElevation = 6.dp
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PersonAdd,
                            contentDescription = "Add party"
                        )
                    }
                }
            }
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                top = 6.dp,
                bottom = 110.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            if (showAttendanceInvitesInUpdates && pendingAttendanceInvites.isNotEmpty()) {
                items(
                    items = pendingAttendanceInvites,
                    key = { "attendance-invite-${it.staffId}" }
                ) { invite ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.PersonAdd,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = "Attendance Invitation",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "You are invited as ${invite.displayName}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "From ${invite.ownerName}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = invite.ownerEmail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = "Accept this request to enable Staff Attendance on your Home screen.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        onAttendanceInviteReject(invite.staffId)
                                    },
                                    enabled = !attendanceInviteBusy,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Reject")
                                }

                                Button(
                                    onClick = {
                                        onAttendanceInviteAccept(invite.staffId)
                                    },
                                    enabled = !attendanceInviteBusy,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (attendanceInviteBusy) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text("Accept Invitation")
                                }
                            }
                        }
                    }
                }
            }

            if (!ledgerPartyGroupOnlySections && !hideStaffAttendanceCard && hasAttendanceAccess && (activeHomeFilter == "All" || activeHomeFilter == "Staff")) {
                item(key = "staff-attendance-entry") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onStaffAttendanceClick),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 17.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            androidx.compose.material3.Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                androidx.compose.material3.Icon(
                                    imageVector = Icons.Outlined.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Staff Attendance",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Mark attendance and view your records",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }




item {
                if (!hideHomeDashboardCards && !hideReceivablePayableCards) {
                val onlinePartyReceivable = onlinePartyBalances.values
                    .filter { it.first == "You will get" }
                    .sumOf { it.second }
                val onlinePartyPayable = onlinePartyBalances.values
                    .filter { it.first == "You will give" }
                    .sumOf { it.second }

                val receivableDetails = listOf(
                    "Party" to receivable,
                    "Party Int." to receivableInterestTotal,
                    "Party EMIs" to receivableEmiTotal,
                    "Online Party" to onlinePartyReceivable,
                    "Online Party Int." to onlinePartyInterestReceivable,
                    "Offline Group" to groupReceivableTotal,
                    "Online Group" to onlineGroupReceivableTotal,
                    "Advanced Salary" to totalStaffAdvanceOutstanding
                ).filter { kotlin.math.abs(it.second) >= 0.01 }

                val payableDetails = listOf(
                    "Party" to payable,
                    "Party Int." to payableInterestTotal,
                    "Party EMIs" to payableEmiTotal,
                    "Online Party" to onlinePartyPayable,
                    "Online Party Int." to onlinePartyInterestPayable,
                    "Offline Group" to groupPayableTotal,
                    "Online Group" to onlineGroupPayableTotal,
                    "Salaries" to totalRemainingStaffSalary
                ).filter { kotlin.math.abs(it.second) >= 0.01 }

                // Grand totals are derived from the exact category rows shown below.
                val receivableTotal = receivableDetails.sumOf { it.second }
                val payableTotal = payableDetails.sumOf { it.second }

                val showReceivable = receivableTotal >= 0.01
                val showPayable = payableTotal >= 0.01

                if (showReceivable || showPayable) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (showReceivable) {
                            BalanceSummaryCard(
                                title = "Receivable",
                                amount = receivableTotal,
                                modifier = Modifier.weight(if (showPayable) 1f else 2f),
                                amountColor = Color(0xFFC62828),
                                expanded = isReceivableExpanded,
                                onClick = {
                                    isReceivableExpanded = !isReceivableExpanded
                                },
                                details = receivableDetails
                            )
                        }

                        if (showPayable) {
                            BalanceSummaryCard(
                                title = "Payable",
                                amount = payableTotal,
                                modifier = Modifier.weight(if (showReceivable) 1f else 2f),
                                amountColor = Color(0xFF2E7D32),
                                expanded = isPayableExpanded,
                                onClick = {
                                    isPayableExpanded = !isPayableExpanded
                                },
                                details = payableDetails
                            )
                        }
                    }
                }
            
                }}

            item {

            }


            item {
                if (!hideHomeDashboardCards && availableHomeFilters.size >= 2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        (listOf("All") + availableHomeFilters).forEach { filter ->
                            val selected = activeHomeFilter == filter
                            val label = when (filter) {
                                "All" -> "All"
                                "Parties" -> "Parties"
                                "Groups" -> "Groups"
                                else -> "Staff"
                            }
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        homeFilter = filter
                                        homeFilterPrefs.edit()
                                            .putString("selected_filter", filter)
                                            .apply()
                                    },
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
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.Bold
                                            else FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!hideHomeDashboardCards && !ledgerPartyGroupOnlySections && showOwnerAttendanceReport && (activeHomeFilter == "All" || activeHomeFilter == "Staff")) {
                item(key = "owner-attendance-report-entry") {
                    val attendancePercent = if (attendanceTodayTotal > 0) {
                        (attendanceTodayPresent * 100 / attendanceTodayTotal).coerceIn(0, 100)
                    } else 0
                    val attendanceNotMarked = (
                        attendanceTodayTotal - attendanceTodayPresent - attendanceTodayAbsent
                    ).coerceAtLeast(0)

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onAttendanceClick),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF172554)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 5.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "ATTENDANCE OVERVIEW",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFB8C7F5)
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "Today's Attendance",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        "$attendanceTodayPresent of $attendanceTodayTotal staff",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        color = Color(0xFFE0E7FF)
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        "$attendancePercent%",
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color.White
                                    )
                                    Text(
                                        "Present",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFCBD5E1)
                                    )
                                }
                            }

                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { attendancePercent / 100f },
                                modifier = Modifier.fillMaxWidth().height(9.dp).clip(RoundedCornerShape(20.dp)),
                                color = Color(0xFF6EE7B7),
                                trackColor = Color(0xFF344675)
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SupplyNetworkMetric("Present", attendanceTodayPresent, Color(0xFF6EE7B7), Modifier.weight(1f))
                                SupplyNetworkMetric("Absent", attendanceTodayAbsent, Color(0xFFFCA5A5), Modifier.weight(1f))
                                SupplyNetworkMetric("Not marked", attendanceNotMarked, Color(0xFFFDE68A), Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            if (navigationSelectedTab == "business" && !hideHomeDashboardCards && staffMembers.isNotEmpty()) {
                item(key = "business-staff-management-entry") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onStaffManagementClick),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF102A43)
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 5.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFF243765)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.AccountCircle,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.padding(10.dp).size(24.dp)
                                    )
                                }

                                Spacer(Modifier.width(10.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "STAFF MANAGEMENT",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFD5DDF2)
                                    )
                                    Text(
                                        "Staff",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }

                                Icon(
                                    imageVector = Icons.Outlined.Person,
                                    contentDescription = "Open staff list",
                                    tint = Color(0xFFD5DDF2)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SalesManagementMetric(
                                    label = "Monthly Salaries",
                                    value = salesSummaryCurrencyFormat.format(totalMonthlyStaffSalary),
                                    tint = Color(0xFF86EFAC),
                                    modifier = Modifier.weight(1f)
                                )

                                SalesManagementMetric(
                                    label = "Remaining Salaries",
                                    value = salesSummaryCurrencyFormat.format(totalRemainingStaffSalary),
                                    tint = Color(0xFFFDE68A),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            if (navigationSelectedTab == "business" && !hideHomeDashboardCards) {
                item(key = "business-sales-management-entry") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onSalesClick),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF102A43)
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 5.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFF244B68)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ReceiptLong,
                                        contentDescription = null,
                                        tint = Color(0xFF7DD3FC),
                                        modifier = Modifier.padding(10.dp).size(25.dp)
                                    )
                                }

                                Spacer(Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "SALES MANAGEMENT",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFD5DDF2)
                                    )
                                    Text(
                                        "Sales & Inventory",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SalesManagementMetric(
                                    "This Month Sales",
                                    salesSummaryCurrencyFormat.format(thisMonthSalesTotal),
                                    Color(0xFF7DD3FC),
                                    Modifier.weight(1f)
                                )
                                SalesManagementMetric(
                                    "Purchase Total",
                                    salesSummaryCurrencyFormat.format(thisMonthPurchaseTotal),
                                    Color(0xFFFDE68A),
                                    Modifier.weight(1f)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SalesManagementMetric(
                                    "Stock Items",
                                    stockItemCount.toString(),
                                    Color(0xFF6EE7B7),
                                    Modifier.weight(1f)
                                )
                                SalesManagementMetric(
                                    "Low Stock Items",
                                    lowStockItemCount.toString(),
                                    Color(0xFFFCA5A5),
                                    Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
            if (
                !hideHomeDashboardCards &&
                !ledgerPartyGroupOnlySections &&
                activeHomeFilter == "All" &&
                hasLedgerOnlineAccount &&
                (
                    supplierConnectionCount > 0 ||
                    pendingBuyerRequestCount > 0 ||
                    pendingOutgoingSupplierRequestCount > 0
                )
            ) {
                item(key = "supply-home-entry") {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable(onClick = onSupplyClick),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF102A43)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 5.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFF244B68)
                                ) {
                                    Icon(
                                        Icons.Outlined.Storage,
                                        contentDescription = null,
                                        tint = Color(0xFF7DD3FC),
                                        modifier = Modifier.padding(12.dp).size(25.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        "SUPPLY NETWORK",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF7DD3FC)
                                    )
                                    Text(
                                        "Buyers & Suppliers",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Text(
                                        "$supplierConnectionCount business connection(s)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFCBD5E1)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SupplyNetworkMetric(
                                    "Suppliers", supplierSupplierCount,
                                    Color(0xFF7DD3FC), Modifier.weight(1f)
                                )
                                SupplyNetworkMetric(
                                    "Buyers", supplierBuyerCount,
                                    Color(0xFF86EFAC), Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SupplyNetworkMetric(
                                    "For Approval", supplierPendingApprovalCount,
                                    Color(0xFFFDE68A), Modifier.weight(1f)
                                )
                                SupplyNetworkMetric(
                                    "For Delivery", supplierPendingDeliveryCount,
                                    Color(0xFFA5B4FC), Modifier.weight(1f)
                                )
                            }
                            if (pendingBuyerRequestCount > 0 || pendingOutgoingSupplierRequestCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFF713F12)
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            buildString {
                                                if (pendingBuyerRequestCount > 0) {
                                                    append("$pendingBuyerRequestCount incoming buyer request(s)")
                                                }
                                                if (pendingBuyerRequestCount > 0 && pendingOutgoingSupplierRequestCount > 0) {
                                                    append(" · ")
                                                }
                                                if (pendingOutgoingSupplierRequestCount > 0) {
                                                    append("$pendingOutgoingSupplierRequestCount outgoing request(s) pending")
                                                }
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color(0xFFFDE68A),
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }



            // Keep supplier/order requests visible when the general Supply Network
            // summary card is hidden on the Home page.
            if (
                hideHomeDashboardCards &&
                !ledgerPartyGroupOnlySections &&
                hasLedgerOnlineAccount &&
                (
                    pendingBuyerRequestCount > 0 ||
                    pendingOutgoingSupplierRequestCount > 0 ||
                    supplierPendingApprovalCount > 0 ||
                    supplierPendingDeliveryCount > 0
                )
            ) {
                item(key = "home-pending-supplier-requests") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onSupplyClick),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Business Requests",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            if (pendingBuyerRequestCount > 0) {
                                Text("Incoming supplier/buyer requests: $pendingBuyerRequestCount")
                            }
                            if (pendingOutgoingSupplierRequestCount > 0) {
                                Text("Outgoing connection requests: $pendingOutgoingSupplierRequestCount")
                            }
                            if (supplierPendingApprovalCount > 0) {
                                Text("Orders awaiting approval: $supplierPendingApprovalCount")
                            }
                            if (supplierPendingDeliveryCount > 0) {
                                Text("Orders pending delivery: $supplierPendingDeliveryCount")
                            }
                            Text(
                                text = "Tap to review",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            if (!hideHomeDashboardCards && !hidePartyAndGroupSections) items(
                items = visibleGroups,
                key = { "sharing-group-${it.id}" }
            ) { group ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { onGroupClick(group.id) },
                            onLongClick = { onGroupLongClick(group.id) }
                        ),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            modifier = Modifier.size(46.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.Group,
                                    contentDescription = "Group",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = group.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(5.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Total Expense",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = CurrencySettings.symbol + java.text.NumberFormat.getNumberInstance(
                                        CurrencySettings.selectedOption.locale
                                    ).apply {
                                        maximumFractionDigits = 0
                                        roundingMode = java.math.RoundingMode.DOWN
                                    }.format(groupExpenseTotals[group.id] ?: 0.0),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF1565C0)
                                )
                            }
                        }
                    }
                }
            }

            if (showAttendanceInvitesInUpdates) {
                val allUpdates = onlinePartyApprovalInbox + onlineGroupApprovalInbox + attendanceApprovalInbox
                // Keep Attendance requests first; move Online Party and Online Group
                // requests to the bottom of each Updates list.
                val incoming = allUpdates.filterNot { it.outgoing }.sortedBy {
                    if (it.source == "Online Party" || it.source == "Online Group") 1 else 0
                }
                val outgoing = allUpdates.filter { it.outgoing }.sortedBy {
                    if (it.source == "Online Party" || it.source == "Online Group") 1 else 0
                }
                item(key = "updates-live-inbox") {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        adminOnlineStats?.let { stats ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surface
                                ),
                                border = BorderStroke(1.dp, Color(0xFFD8BC78))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Text(
                                        text = "Ledger Online Overview",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = "Total Users",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = stats.totalUsers.toString(),
                                                style = MaterialTheme.typography.headlineMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }

                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = "Premium Users",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = stats.totalPremiumUsers.toString(),
                                                style = MaterialTheme.typography.headlineMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFD8BC78)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (updatesInboxError != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = updatesInboxError.orEmpty(),
                                    modifier = Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                TextButton(
                                    onClick = { onlinePartyRefreshTrigger++ },
                                    enabled = !updatesInboxLoading
                                ) {
                                    Text("Retry")
                                }
                            }
                        }
                        @androidx.compose.runtime.Composable
                        fun AttendanceUpdateCard(request: HomeApprovalInboxItem) {
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    if (request.outgoing) onStaffAttendanceClick() else onAttendanceClick()
                                },
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Outlined.ReceiptLong, contentDescription = null, tint = Color(0xFF0F766E), modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(7.dp))
                                        Text("Attendance request", style = MaterialTheme.typography.labelMedium, color = Color(0xFF0F766E), fontWeight = FontWeight.SemiBold)
                                        Spacer(Modifier.weight(1f))
                                        Text(if (request.outgoing) "Pending" else "Needs approval", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(request.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(request.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }

                        @androidx.compose.runtime.Composable
                        fun OnlinePartyUpdateCard(request: HomeApprovalInboxItem) {
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    val connectionId = request.connectionId
                                    if (connectionId != null) {
                                        onOnlinePartyConnectionClick(connectionId)
                                    } else {
                                        onOnlinePartyClick()
                                    }
                                },
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Text(
                                        "ONLINE PARTY",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        request.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        request.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        @androidx.compose.runtime.Composable
                        fun OnlineGroupUpdateCard(request: HomeApprovalInboxItem) {
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    request.groupId?.let { groupId ->
                                        onOnlineGroupApprovalClick(groupId, request.requestId)
                                    }
                                },
                                shape = RoundedCornerShape(18.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    Text(
                                        "ONLINE GROUP",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        request.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        request.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        @androidx.compose.runtime.Composable
                        fun RenderUpdatesCard(request: HomeApprovalInboxItem) {
                            when (request.source) {
                                "Online Party" -> OnlinePartyUpdateCard(request)
                                "Online Group" -> OnlineGroupUpdateCard(request)
                                else -> AttendanceUpdateCard(request)
                            }
                        }
                        if (incoming.isNotEmpty()) {
                            Text("Action Required (${incoming.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            incoming.forEach { RenderUpdatesCard(it) }
                        }
                        if (outgoing.isNotEmpty()) {
                            Text("Sent Requests – Pending (${outgoing.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                            outgoing.forEach { RenderUpdatesCard(it) }
                        }
                    }
                }
            } else if (!hidePartyAndGroupSections && !ledgerPartyGroupOnlySections) {
                val approvalInboxItems = onlinePartyApprovalInbox + onlineGroupApprovalInbox + attendanceApprovalInbox
                if (approvalInboxItems.isNotEmpty()) {
                    item(key = "home-approval-inbox") {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val incoming = approvalInboxItems.filterNot { it.outgoing }
                            val outgoing = approvalInboxItems.filter { it.outgoing }
                            if (incoming.isNotEmpty()) {
                                Text("Action Required (${incoming.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                incoming.forEach { request ->
                                    Card(
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            when {
                                                request.source == "Attendance" -> onAttendanceClick()
                                                request.groupId != null -> onOnlineGroupApprovalClick(request.groupId, request.requestId)
                                                else -> request.connectionId?.let(onOnlinePartyConnectionClick)
                                            }
                                        },
                                        shape = RoundedCornerShape(18.dp),
                                        colors = CardDefaults.cardColors(containerColor = Color.White),
                                        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                                        border = BorderStroke(1.dp, Color(0xFFE8EDF4))
                                    ) {
                                        Column(
                                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                                            verticalArrangement = Arrangement.spacedBy(7.dp)
                                        ) {
                                            Surface(
                                                color = Color(0xFFF1F5F9),
                                                shape = RoundedCornerShape(50)
                                            ) {
                                                Text(
                                                    request.source.uppercase(),
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                    color = Color(0xFF475569),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            Text(request.title, color = Color(0xFF172033), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                                            Text(request.detail, style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                                        }
                                    }
                                }
                            }
                            if (outgoing.isNotEmpty()) {
                                Text("Sent Requests – Pending (${outgoing.size})", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                outgoing.forEach { request ->
                                    Card(
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            when {
                                                request.source == "Attendance" -> onAttendanceClick()
                                                request.groupId != null -> onOnlineGroupApprovalClick(request.groupId, request.requestId)
                                                else -> request.connectionId?.let(onOnlinePartyConnectionClick)
                                            }
                                        },
                                        shape = RoundedCornerShape(18.dp),
                                        colors = CardDefaults.cardColors(containerColor = Color.White),
                                        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                                        border = BorderStroke(1.dp, Color(0xFFE8EDF4))
                                    ) {
                                        Column(
                                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                                            verticalArrangement = Arrangement.spacedBy(7.dp)
                                        ) {
                                            Surface(
                                                color = Color(0xFFF1F5F9),
                                                shape = RoundedCornerShape(50)
                                            ) {
                                                Text(
                                                    request.source.uppercase(),
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                    color = Color(0xFF475569),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            Text(request.title, color = Color(0xFF172033), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                                            Text(request.detail, style = MaterialTheme.typography.bodySmall, color = Color(0xFF64748B))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (!hidePartyAndGroupSections && (activeHomeFilter == "All" || activeHomeFilter == "Groups")) {

                items(
                    items = visibleOnlineGroups,
                    key = { "online-group-${it.id}" }
                ) { group ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onOnlineGroupClick(group.id) },
                                onLongClick = { onOnlineGroupLongClick(group.id) }
                            ),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                modifier = Modifier.size(46.dp),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Outlined.Group,
                                        contentDescription = "Online Group",
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = group.name,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Outlined.CloudDone,
                                        contentDescription = "Online Group",
                                        modifier = Modifier.size(17.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Spacer(Modifier.height(5.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Total Expense",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = CurrencySettings.symbol + java.text.NumberFormat.getNumberInstance(
                                            CurrencySettings.selectedOption.locale
                                        ).apply {
                                            maximumFractionDigits = 0
                                            roundingMode = java.math.RoundingMode.DOWN
                                        }.format(
                                            onlineGroupExpenseTotals[group.id] ?: 0.0
                                        ),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF1565C0)
                                    )
                                }
                            }
                        }
                    }
                }
            }


            android.util.Log.d(
                "StaffRenderDebug",
                "TAB=$navigationSelectedTab | " +
                    "staffCount=${staffMembers.size} | " +
                    "visibleStaffCount=${visibleStaff.size} | " +
                    "hideStaffSection=$hideStaffSection | " +
                    "activeFilter=$activeHomeFilter"
            )

            if (!hideStaffSection && !hidePartyAndGroupSections && staffMembers.isNotEmpty()) {
                items(items = visibleStaff, key = { "staff-${it.id}" }) { staff ->
                    android.util.Log.d(
                        "StaffItemDebug",
                        "COMPOSED STAFF ITEM: id=${staff.id}, name=${staff.name}"
                    )
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onStaffClick(staff.id) },
                                onLongClick = { onStaffLongClick(staff.id) }
                            ),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                modifier = Modifier.size(46.dp),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Outlined.AccountCircle,
                                        contentDescription = "Staff"
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(staff.name, fontWeight = FontWeight.SemiBold)
                                Text(
                                    listOf(staff.role, staff.mobile)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" • ").ifBlank { "Staff member" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (uiState.isLoading) {
                item {
                    LoadingState()
                }
            } else if (
                !hideHomeDashboardCards &&
                !hidePartyAndGroupSections &&
                visibleParties.isEmpty() &&
                visibleGroups.isEmpty() &&
                visibleOnlineGroups.isEmpty() &&
                (hideStaffSection || visibleStaff.isEmpty()) &&
                !isOnlineGroupsLoading &&
                uiState.searchQuery.isNotBlank()
            ) {
                item {
                    EmptyPartyState(
                        hasSearch = uiState.searchQuery.isNotBlank(),
                        onAddParty = {
                            requestAddParty()
                        }
                    )
                }
            } else if (!hideHomeDashboardCards && !hidePartyAndGroupSections) {
                items(items = visibleParties,
                    key = {
                        it.id
                    }
                ) { party ->
                    PartyCard(
                        party = party,
                        avatarUrl = party.email.trim().lowercase().let {
                            partyAvatarUrls[it].orEmpty()
                        },
                        balance = uiState.partyBalances[party.id] ?: 0.0,
                        receivableEmiBalance = partyReceivableEmiBalances[party.id] ?: 0.0,
                        payableEmiBalance = partyPayableEmiBalances[party.id] ?: 0.0,
                        isPremium = isPremium,
                        onClick = {
                            onPartyClick(party)
                        },
                        onLongClick = {
                            editPartyName = party.name
                            editPartyMobile = party.mobile
                            editPartyEmail = party.email
                            editingParty = party
                        }
                    )
                }
            }

            if (!hidePartyAndGroupSections && (activeHomeFilter == "All" || activeHomeFilter == "Parties")) {
                if (onlinePartiesError != null) {
                    item(key = "online-party-load-error") {
                        Text(
                            text = onlinePartiesError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                if (isOnlinePartiesLoading) {
                    item(key = "online-party-loading") {
                        CircularProgressIndicator(
                            modifier = Modifier.padding(12.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }
                items(
                    items = onlinePartyConnections,
                    key = { "online-party-${it.id}" }
                ) { connection ->
                    val incoming = connection.inviteeUserId == onlinePartyUserId ||
                        (connection.inviteeUserId == null &&
                            connection.inviteeEmail.equals(onlinePartyUserEmail, ignoreCase = true))
                    val otherUserId = if (connection.inviterUserId == onlinePartyUserId) {
                        connection.inviteeUserId
                    } else {
                        connection.inviterUserId
                    }
                    val partyTitle = otherUserId?.let { onlinePartyNames[it] }
                        ?.takeIf { it.isNotBlank() }
                        ?: if (connection.inviterUserId == onlinePartyUserId) connection.inviteeEmail else "Connected party"

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {
                                    if (connection.status == "accepted") {
                                        onOnlinePartyConnectionClick(connection.id)
                                    }
                                },
                                onLongClick = {
                                    if (connection.status == "accepted") {
                                        onOnlinePartyConnectionClick(connection.id)
                                    }
                                }
                            ),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val avatarUrl = otherUserId?.let { onlinePartyAvatars[it] }.orEmpty()
                                Surface(
                                    modifier = Modifier.size(44.dp),
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    if (avatarUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = avatarUrl,
                                            contentDescription = "$partyTitle profile photo",
                                            modifier = Modifier.fillMaxSize().clip(CircleShape),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = partyTitle.trim().firstOrNull()?.uppercase() ?: "U",
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                fontWeight = FontWeight.Bold,
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = partyTitle,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                        )
                                        if (connection.status == "accepted") {
                                            Icon(
                                                imageVector = Icons.Outlined.CloudDone,
                                                contentDescription = "Online",
                                                modifier = Modifier
                                                    .padding(start = 8.dp)
                                                    .size(18.dp),
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    if (connection.status == "accepted") {
                                        val balance = onlinePartyBalances[connection.id]
                                        if (balance != null) {
                                            val statusColor = when (balance.first) {
                                                "You will get" -> Color(0xFFC62828)
                                                "You will give" -> Color(0xFF2E7D32)
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = balance.first,
                                                    modifier = Modifier.weight(1f),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = statusColor
                                                )
                                                if (balance.first != "Settled") {
                                                    Text(
                                                        text = CurrencySettings.symbol + java.text.DecimalFormat(
                                                            "#,##0.##",
                                                            java.text.DecimalFormatSymbols(java.util.Locale.US)
                                                        ).format(balance.second),
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = statusColor
                                                    )
                                                }
                                            }
                                        } else {
                                            Text(
                                                text = when {
                                                    connection.id in onlinePartyBalanceLoadingIds -> "Loading balance…"
                                                    connection.id in onlinePartyBalanceUnavailableIds -> "Balance unavailable • Open to retry"
                                                    else -> "Balance not available yet"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = when (connection.status) {
                                                    "pending" -> if (incoming) "Invitation received" else "Invitation sent"
                                                    "rejected" -> "Rejected"
                                                    "cancelled" -> "Cancelled"
                                                    else -> connection.status
                                                },
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (connection.status == "pending") {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )

                                            if (connection.status == "pending" && !incoming) {
                                                IconButton(
                                                    enabled = !onlinePartyActionBusy &&
                                                        connection.id !in onlinePartyInvitationActionIds,
                                                    onClick = {
                                                        runOnlinePartyInvitationAction(
                                                            connection = connection,
                                                            newStatus = "cancelled",
                                                            fallback = "Unable to cancel invitation."
                                                        ) {
                                                            onlinePartyRepository.cancelInvitation(connection.id)
                                                        }
                                                    },
                                                    modifier = Modifier.size(40.dp)
                                                ) {
                                                    if (onlinePartyActionBusy ||
                                                        connection.id in onlinePartyInvitationActionIds) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(16.dp),
                                                            strokeWidth = 2.dp
                                                        )
                                                    } else {
                                                        Icon(
                                                            imageVector = Icons.Outlined.Close,
                                                            contentDescription = "Cancel invitation",
                                                            tint = MaterialTheme.colorScheme.error,
                                                            modifier = Modifier.size(20.dp)
                                                        )
                                                    }
                                                }
                                            } else if (
                                                connection.status == "rejected" ||
                                                    connection.status == "cancelled"
                                            ) {
                                                IconButton(
                                                    enabled = !onlinePartyActionBusy,
                                                    onClick = {
                                                        scope.launch {
                                                            onlinePartyActionBusy = true
                                                            try {
                                                                withContext(Dispatchers.IO) {
                                                                    val userId = onlinePartyUserId
                                                                        ?.takeIf { it.isNotBlank() }
                                                                        ?: onlinePartyRepository.currentUserId()
                                                                    onlinePartyRepository.removeInactiveInvitation(connection.id)
                                                                    onlinePartyRepository.removeConnectionFromCache(userId, connection.id)
                                                                }
                                                                onlinePartyConnections = onlinePartyConnections.filterNot {
                                                                    it.id == connection.id
                                                                }
                                                                onlinePartyBalances = onlinePartyBalances - connection.id
                                                                onlinePartyRefreshTrigger++
                                                            } catch (error: Exception) {
                                                                onlinePartiesError = if (error.isConnectivityError()) {
                                                                    "Connection lost. Check your internet connection and try again."
                                                                } else {
                                                                    error.message ?: "Unable to delete invitation."
                                                                }
                                                            } finally {
                                                                onlinePartyActionBusy = false
                                                            }
                                                        }
                                                    },
                                                    modifier = Modifier.size(40.dp)
                                                ) {
                                                    if (onlinePartyActionBusy) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(16.dp),
                                                            strokeWidth = 2.dp
                                                        )
                                                    } else {
                                                        Icon(
                                                            imageVector = Icons.Outlined.Delete,
                                                            contentDescription = "Delete invitation",
                                                            tint = MaterialTheme.colorScheme.error,
                                                            modifier = Modifier.size(20.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (connection.status == "pending" && incoming) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f),
                                        enabled = !onlinePartyActionBusy &&
                                            connection.id !in onlinePartyInvitationActionIds,
                                        onClick = {
                                            runOnlinePartyInvitationAction(
                                                connection = connection,
                                                newStatus = "rejected",
                                                fallback = "Unable to reject invitation."
                                            ) {
                                                onlinePartyRepository.respondInvitation(connection.id, false)
                                            }
                                        }
                                    ) { Text("Reject") }
                                    Button(
                                        modifier = Modifier.weight(1f),
                                        enabled = !onlinePartyActionBusy &&
                                            connection.id !in onlinePartyInvitationActionIds,
                                        onClick = {
                                            runOnlinePartyInvitationAction(
                                                connection = connection,
                                                newStatus = "accepted",
                                                fallback = "Unable to accept invitation."
                                            ) {
                                                onlinePartyRepository.respondInvitation(connection.id, true)
                                            }
                                        }
                                    ) {
                                        if (onlinePartyActionBusy ||
                                            connection.id in onlinePartyInvitationActionIds) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(15.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text("Accept")
                                    }
                                }
                        }
                    }
                }
            }

        }
    }

    if (showAddOptionsDialog) {
        val isBusinessAddSection = navigationSelectedTab.contains("business", ignoreCase = true)
        val pageTitle = if (isBusinessAddSection) "Business" else "Ledger"
        val pageSubtitle = if (isBusinessAddSection) {
            "Build your team and manage supplier connections"
        } else {
            "Manage parties and shared groups"
        }

        Dialog(
            onDismissRequest = { showAddOptionsDialog = false },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false
            )
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color(0xFFF7F8FC)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White)
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            modifier = Modifier.size(42.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFFF0F2F8)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                IconButton(onClick = { showAddOptionsDialog = false }) {
                                    Text("‹", fontSize = 30.sp, color = Color(0xFF252B3B))
                                }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 13.dp)
                        ) {
                            Text(
                                "What would you like to add?",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = Color(0xFF20243A)
                            )
                            Text(
                                "$pageTitle · $pageSubtitle",
                                fontSize = 12.sp,
                                color = Color(0xFF73798A)
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 18.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            if (isBusinessAddSection) "BUSINESS" else "LEDGER",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF858B9B),
                            letterSpacing = 1.2.sp
                        )

                        if (isBusinessAddSection) {
                            AddActionCard(
                                title = "Add Staff",
                                description = "Add an employee and set role, salary and joining details.",
                                icon = Icons.Outlined.PersonAdd,
                                accent = Color(0xFF246BCE),
                                onClick = {
                                    showAddOptionsDialog = false
                                    newStaffName = ""
                                    newStaffMobile = ""
                                    newStaffRole = ""
                                    newStaffSalary = ""
                                    attendanceSetupError = null
                                    newStaffJoiningDate =
                                        java.text.SimpleDateFormat(
                                            "yyyy-MM-dd",
                                            java.util.Locale.US
                                        ).format(java.util.Date())
                                    showAddStaffDialog = true
                                }
                            )
                            AddActionCard(
                                title = "Attendance",
                                description = "Connect a staff member to your online attendance workspace.",
                                icon = Icons.Outlined.CloudDone,
                                accent = Color(0xFF16845B),
                                onClick = {
                                    showAddOptionsDialog = false
                                    if (!hasLedgerOnlineAccount) {
                                        onProfileClick()
                                    } else {
                                        attendanceStaffName = ""
                                        attendanceStaffEmail = ""
                                        attendanceStaffError = null
                                        showAddAttendanceStaffDialog = true
                                    }
                                }
                            )
                            AddActionCard(
                                title = "Add Supplier",
                                description = "Send a connection request to a supplier using their Ledger Gmail.",
                                icon = Icons.Outlined.Storage,
                                accent = Color(0xFF8B5BC7),
                                onClick = {
                                    showAddOptionsDialog = false
                                    if (cloudUser == null) {
                                        onProfileClick()
                                    } else {
                                        newSupplierName = ""
                                        newSupplierEmail = ""
                                        supplierDialogError = null
                                        showAddSupplierDialog = true
                                    }
                                }
                            )
                        } else {
                            AddActionCard(
                                title = "Add Party",
                                description = "Create a party account to record transactions and balances.",
                                icon = Icons.Outlined.PersonAdd,
                                accent = Color(0xFF246BCE),
                                onClick = {
                                    showAddOptionsDialog = false
                                    requestAddParty()
                                }
                            )
                            AddActionCard(
                                title = "Add Online Party",
                                description = "Connect with another Ledger user and manage online party records.",
                                icon = Icons.Outlined.PersonAdd,
                                accent = Color(0xFF16845B),
                                onClick = {
                                    showAddOptionsDialog = false
                                    onOnlinePartyClick()
                                }
                            )
                            AddActionCard(
                                title = "Create Group",
                                description = "Create a group to split expenses and track member balances.",
                                icon = Icons.Outlined.Group,
                                accent = Color(0xFF8B5BC7),
                                onClick = {
                                    showAddOptionsDialog = false
                                    if (isPremium || sharingGroups.size < 4) {
                                        newGroupName = ""
                                        showCreateGroupDialog = true
                                    } else {
                                        showGroupUpgradeDialog = true
                                    }
                                }
                            )
                            AddActionCard(
                                title = "Create Online Group",
                                description = "Create a shared online group and collaborate with members.",
                                icon = Icons.Outlined.CloudDone,
                                accent = Color(0xFF087E91),
                                onClick = {
                                    showAddOptionsDialog = false
                                    if (cloudUser == null) {
                                        onProfileClick()
                                    } else {
                                        newOnlineGroupName = ""
                                        createOnlineGroupError = null
                                        showCreateOnlineGroupDialog = true
                                    }
                                }
                            )
                        }

                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }

    if (showAddSupplierDialog) {
        AlertDialog(
            onDismissRequest = { if (!supplierDialogBusy) showAddSupplierDialog = false },
            containerColor = Color.White,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Add Supplier", fontWeight = FontWeight.Bold, color = Color(0xFF20243A)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "A connection request will be sent to the Ledger account registered with this Gmail.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF555555)
                    )
                    OutlinedTextField(
                        value = newSupplierName,
                        onValueChange = { newSupplierName = it; supplierDialogError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Supplier Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = newSupplierEmail,
                        onValueChange = { newSupplierEmail = it.trim(); supplierDialogError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Supplier Gmail") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        shape = RoundedCornerShape(12.dp)
                    )
                    supplierDialogError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanName = newSupplierName.trim()
                        val cleanEmail = newSupplierEmail.trim().lowercase()
                        if (cleanName.isBlank()) {
                            supplierDialogError = "Enter supplier name."
                        } else if (!android.util.Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches() || !cleanEmail.endsWith("@gmail.com")) {
                            supplierDialogError = "Enter a valid Gmail address."
                        } else {
                            scope.launch {
                                supplierDialogBusy = true
                                supplierDialogError = null
                                try {
                                    withContext(Dispatchers.IO) {
                                        supplierOrderRepository.createSupplierInvite(cleanName, cleanEmail)
                                    }
                                    pendingOutgoingSupplierInvites = withContext(Dispatchers.IO) {
                                        supplierOrderRepository.fetchMyOutgoingSupplierInvites()
                                    }
                                    pendingOutgoingSupplierRequestCount = pendingOutgoingSupplierInvites.size
                                    supplierSummaryPrefs.edit()
                                        .putInt("user_${cloudUser?.userId.orEmpty()}_outgoing_requests", pendingOutgoingSupplierRequestCount)
                                        .apply()
                                    newSupplierName = ""
                                    newSupplierEmail = ""
                                    showAddSupplierDialog = false
                                    android.widget.Toast.makeText(context, "Supplier request sent to $cleanEmail.", android.widget.Toast.LENGTH_LONG).show()
                                } catch (error: Exception) {
                                    supplierDialogError = error.message ?: "Unable to send supplier request."
                                } finally {
                                    supplierDialogBusy = false
                                }
                            }
                        }
                    },
                    enabled = !supplierDialogBusy
                ) {
                    if (supplierDialogBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text("Send Request")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddSupplierDialog = false }, enabled = !supplierDialogBusy) { Text("Cancel") }
            }
        )
    }

    if (showAddAttendanceStaffDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isSavingAttendanceStaff) showAddAttendanceStaffDialog = false
            },
            containerColor = Color.White,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    "Add Attendance Staff",
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF20243A)
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "Enter the staff member's name and Ledger Online Gmail.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF555555)
                    )
                    OutlinedTextField(
                        value = attendanceStaffName,
                        onValueChange = {
                            attendanceStaffName = it
                            attendanceStaffError = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Staff Name") },
                        singleLine = true,
                        enabled = !isSavingAttendanceStaff
                    )
                    OutlinedTextField(
                        value = attendanceStaffEmail,
                        onValueChange = {
                            attendanceStaffEmail = it
                            attendanceStaffError = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Staff Gmail") },
                        placeholder = { Text("name@gmail.com") },
                        singleLine = true,
                        enabled = !isSavingAttendanceStaff,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                    )
                    attendanceStaffError?.let {
                        Text(
                            it,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val name = attendanceStaffName.trim()
                        val email = attendanceStaffEmail.trim()
                        if (name.isBlank()) {
                            attendanceStaffError = "Enter staff name."
                        } else if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches() || !email.endsWith("@gmail.com", ignoreCase = true)) {
                            attendanceStaffError = "Enter a valid Gmail address."
                        } else {
                            isSavingAttendanceStaff = true
                            attendanceStaffError = null
                            scope.launch {
                                try {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        AttendanceOwnerRepository().registerStaff(
                                            localStaffId = null,
                                            displayName = name,
                                            email = email
                                        )
                                    }
                                    showAddAttendanceStaffDialog = false
                                    attendanceStaffName = ""
                                    attendanceStaffEmail = ""
                                    attendanceStaffError = null
                                    onAttendanceDataChanged()
                                    android.widget.Toast.makeText(
                                        context,
                                        "Attendance invitation sent to $email.",
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                } catch (error: Exception) {
                                    attendanceStaffError =
                                        error.localizedMessage ?: "Unable to send attendance invitation."
                                } finally {
                                    isSavingAttendanceStaff = false
                                }
                            }
                        }
                    },
                    enabled = !isSavingAttendanceStaff
                ) {
                    if (isSavingAttendanceStaff) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text("Send Invitation")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAddAttendanceStaffDialog = false },
                    enabled = !isSavingAttendanceStaff
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showAddStaffDialog) {
        StaffFormDialog(
            title = "Add Staff",
            initialName = newStaffName,
            initialMobile = newStaffMobile,
            initialRole = newStaffRole,
            initialSalary = newStaffSalary,
            showAttendanceEmail = false,
            attendanceSetupError = null,
            initialJoiningDate = runCatching {
                java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .apply { isLenient = false }
                    .parse(newStaffJoiningDate)?.time
            }.getOrNull() ?: System.currentTimeMillis(),
            showSalary = true,
            saving = isSavingStaff,
            onDismiss = { if (!isSavingStaff) showAddStaffDialog = false },
            onSave = { name, mobile, role, date, salaryText, _ ->
                isSavingStaff = true
                val salary = salaryText.toDoubleOrNull() ?: 0.0
                scope.launch {
                    try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val dao = LedgerDatabaseProvider.get(context).staffDao()
                            val id = dao.insertStaff(
                                StaffEntity(
                                    name = name,
                                    mobile = mobile,
                                    role = role,
                                    joiningDate = date
                                )
                            )
                            if (salary > 0.0) {
                                dao.insertSalaryRevision(
                                    SalaryRevisionEntity(
                                        staffId = id,
                                        amount = salary,
                                        effectiveDate = date,
                                        note = "Starting salary"
                                    )
                                )
                            }
                        }

                        staffMembers = kotlinx.coroutines.withContext(
                            kotlinx.coroutines.Dispatchers.IO
                        ) {
                            LedgerDatabaseProvider.get(context).staffDao().getAllStaff()
                        }
                        showAddStaffDialog = false
                        newStaffName = ""
                        newStaffMobile = ""
                        newStaffRole = ""
                        newStaffSalary = ""
                        newStaffJoiningDate = java.text.SimpleDateFormat(
                            "yyyy-MM-dd", java.util.Locale.US
                        ).format(java.util.Date())
                        onDataChanged()
                    } catch (error: Exception) {
                        android.util.Log.e("LedgerStaff", "Unable to save local staff", error)
                        android.widget.Toast.makeText(
                            context,
                            error.localizedMessage ?: "Unable to save staff.",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    } finally {
                        isSavingStaff = false
                    }
                }
            }
        )
    }

    editingParty?.let { targetParty ->
        EditPartyDialog(
            name = editPartyName,
            mobile = editPartyMobile,
            email = editPartyEmail,
            onNameChange = { editPartyName = it },
            onMobileChange = { if (it.length <= 15) editPartyMobile = it },
            onEmailChange = { editPartyEmail = it },
            onDismiss = { editingParty = null },
            onSave = {
                scope.launch {
                    val saved = viewModel.updateParty(
                        party = targetParty,
                        name = editPartyName,
                        mobile = editPartyMobile,
                        email = editPartyEmail
                    )
                    if (saved) editingParty = null
                }
            },
            onDelete = {
                deletingEditedParty = targetParty
                editingParty = null
                showDeleteEditedPartyDialog = true
            }
        )
    }

    if (showDeleteEditedPartyDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteEditedPartyDialog = false },
                        containerColor = androidx.compose.ui.graphics.Color.White,
title = { Text("Delete Party?") },
            text = {
                Text(
                    "This will permanently delete ${deletingEditedParty?.name.orEmpty()} and all ledger entries for this party."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targetParty = deletingEditedParty
                        if (targetParty != null) {
                            scope.launch {
                                viewModel.deleteParty(targetParty)
                                showDeleteEditedPartyDialog = false
                                deletingEditedParty = null
                            }
                        }
                    }
                ) {
                    Text(
                        "Delete",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDeleteEditedPartyDialog = false
                        deletingEditedParty = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }


    val contactPickerContext = androidx.compose.ui.platform.LocalContext.current
    val linkedContactRepository = remember(contactPickerContext) {
        ChatRepository(contactPickerContext)
    }
    var showLedgerContactsPicker by remember { mutableStateOf(false) }
    var ledgerContacts by remember { mutableStateOf<List<ChatLinkedContact>>(emptyList()) }
    var isLoadingLedgerContacts by remember { mutableStateOf(false) }
    var ledgerContactsError by remember { mutableStateOf<String?>(null) }
    var ledgerContactsSearch by rememberSaveable { mutableStateOf("") }

    fun loadLedgerContacts() {
        showLedgerContactsPicker = true
        ledgerContactsSearch = ""
        ledgerContactsError = null
        isLoadingLedgerContacts = true
        scope.launch {
            try {
                val contacts = linkedContactRepository.linkedContacts()
                ledgerContacts = contacts.sortedWith(
                    compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName.ifBlank { it.email } }
                )
                partyAvatarUrls = contacts
                    .filter { it.email.isNotBlank() && it.avatarUrl.isNotBlank() }
                    .associate { it.email.trim().lowercase() to it.avatarUrl }
            } catch (error: Exception) {
                ledgerContactsError = error.message?.takeIf { it.isNotBlank() }
                    ?: "Could not load Ledger contacts. Please try again."
            } finally {
                isLoadingLedgerContacts = false
            }
        }
    }

    LaunchedEffect(cloudUser?.userId) {
        if (cloudUser != null) {
            try {
                val contacts = withContext(Dispatchers.IO) {
                    linkedContactRepository.linkedContacts()
                }
                partyAvatarUrls = contacts
                    .filter { it.email.isNotBlank() && it.avatarUrl.isNotBlank() }
                    .associate { it.email.trim().lowercase() to it.avatarUrl }
            } catch (_: Exception) {
                // Keep initials when contacts or profile photos are unavailable.
            }
        } else {
            partyAvatarUrls = emptyMap()
        }
    }

    if (showLedgerContactsPicker) {
        val filteredContacts = ledgerContacts.filter { contact ->
            val query = ledgerContactsSearch.trim()
            query.isBlank() || contact.displayName.contains(query, ignoreCase = true) ||
                contact.email.contains(query, ignoreCase = true)
        }
        Dialog(onDismissRequest = { showLedgerContactsPicker = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth(0.94f),
                shape = RoundedCornerShape(24.dp),
                color = Color.White
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    Text(
                        text = "Ledger Contacts",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = ledgerContactsSearch,
                        onValueChange = { ledgerContactsSearch = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Search name or Gmail") },
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, contentDescription = null)
                        },
                        shape = RoundedCornerShape(14.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    when {
                        isLoadingLedgerContacts -> {
                            Box(
                                modifier = Modifier.fillMaxWidth().height(150.dp),
                                contentAlignment = Alignment.Center
                            ) { CircularProgressIndicator() }
                        }
                        ledgerContactsError != null -> {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(ledgerContactsError!!, color = MaterialTheme.colorScheme.error)
                                Spacer(modifier = Modifier.height(8.dp))
                                TextButton(onClick = { loadLedgerContacts() }) { Text("Retry") }
                            }
                        }
                        filteredContacts.isEmpty() -> {
                            Box(
                                modifier = Modifier.fillMaxWidth().height(120.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    if (ledgerContacts.isEmpty()) "No linked Ledger contacts found."
                                    else "No contacts match your search.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        else -> {
                            LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                                items(filteredContacts, key = { it.userId }) { contact ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                partyName = contact.displayName.ifBlank { contact.email }
                                                partyEmail = contact.email.trim().lowercase()
                                                showLedgerContactsPicker = false
                                            }
                                            .padding(vertical = 12.dp)
                                    ) {
                                        Text(
                                            contact.displayName.ifBlank { contact.email },
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (contact.email.isNotBlank()) {
                                            Text(
                                                contact.email,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    androidx.compose.material3.HorizontalDivider()
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showLedgerContactsPicker = false }) { Text("Close") }
                    }
                }
            }
        }
    }

    if (showAddPartyDialog) {
        Dialog(
            onDismissRequest = {
                if (!isSavingParty) {
                    showAddPartyDialog = false
                }
            },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false
            )
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(28.dp),
                color = androidx.compose.ui.graphics.Color.White,
                tonalElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isStudentMode) "Add Student" else "Add Party",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Row(
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Spacer(modifier = Modifier.width(6.dp))
                            androidx.compose.material3.Switch(
                                checked = isStudentMode,
                                onCheckedChange = { isStudentMode = it },
                                enabled = !isSavingParty
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    Text(
                        text = if (isStudentMode) "STUDENT DETAILS" else "PARTY DETAILS",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    if (!isStudentMode) {
                        OutlinedButton(
                            onClick = { loadLedgerContacts() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                horizontal = 8.dp,
                                vertical = 0.dp
                            ),
                            enabled = !isSavingParty,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PersonAdd,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                "Add from Contacts",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    OutlinedTextField(
                        value = partyName,
                        onValueChange = {
                            partyName = it
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !isSavingParty,
                        label = {
                            Text(if (isStudentMode) "Student name" else "Party name")
                        },
                        placeholder = {
                            Text(if (isStudentMode) "e.g. Rahul Sharma" else "e.g. Sharma Traders")
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.PersonAdd,
                                contentDescription = null
                            )
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            focusedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    OutlinedTextField(
                        value = partyMobile,
                        onValueChange = {
                            if (it.length <= 15) {
                                partyMobile = it
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !isSavingParty,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone),
                        label = {
                            Text("Mobile number")
                        },
                        placeholder = {
                            Text("Optional")
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Phone,
                                contentDescription = null
                            )
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            focusedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )

                    if (!isStudentMode) {
                        Spacer(modifier = Modifier.height(14.dp))

                        OutlinedTextField(
                            value = partyEmail,
                            onValueChange = { partyEmail = it.take(254) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            enabled = !isSavingParty,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = androidx.compose.ui.text.input.KeyboardType.Email,
                                capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
                                autoCorrect = false
                            ),
                            label = { Text("Gmail (optional)") },
                            placeholder = { Text("example@gmail.com") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Email,
                                    contentDescription = null
                                )
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                focusedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(28.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                showAddPartyDialog = false
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                horizontal = 6.dp,
                                vertical = 0.dp
                            ),
                            enabled = !isSavingParty,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(
                                text = "Cancel",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        Button(
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = if (isPremium) Color(0xFFFFC247)
                                    else MaterialTheme.colorScheme.primary,
                                contentColor = if (isPremium) Color(0xFF302000)
                                    else MaterialTheme.colorScheme.onPrimary
                            ),
                            onClick = {
                                if (partyName.isNotBlank()) {
                                    isSavingParty = true

                                    scope.launch {
                                        viewModel.addParty(
                                            partyName.trim(),
                                            partyMobile.trim(),
                                            isStudent = isStudentMode,
                                            email = if (isStudentMode) "" else partyEmail.trim()
                                        )

                                        partyName = ""
                                        partyMobile = ""
                                        partyEmail = ""
                                        isSavingParty = false
                                        showAddPartyDialog = false
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                horizontal = 6.dp,
                                vertical = 0.dp
                            ),
                            enabled = partyName.isNotBlank() && !isSavingParty,
                            shape = RoundedCornerShape(14.dp),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                Color(0xFFCBD5E1)
                            )
                        ) {
                            if (isSavingParty) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text(
                                    text = "Add",
                                    maxLines = 1,
                                    softWrap = false,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }


    if (showGroupUpgradeDialog) {
        AlertDialog(
            onDismissRequest = { showGroupUpgradeDialog = false },
            containerColor = Color.White,
            shape = RoundedCornerShape(28.dp),
            title = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("👑", style = MaterialTheme.typography.headlineLarge)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Subscribe to Premium",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF171B3A)
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        "The Free plan allows up to 4 groups. Upgrade to create unlimited groups.",
                        color = Color(0xFF55566A)
                    )
                    Surface(
                        color = Color(0xFFFFFBF1),
                        shape = RoundedCornerShape(18.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFD782))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "✦  PREMIUM BENEFITS",
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF8B5A08)
                            )
                            Text("✓  Unlimited groups", color = Color(0xFF202238))
                            Text("✓  Unlimited group members", color = Color(0xFF202238))
                            Text("✓  Google Drive backup & sync", color = Color(0xFF202238))
                        }
                    }
                }
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { showGroupUpgradeDialog = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Not now", maxLines = 1, softWrap = false)
                    }
                    androidx.compose.material3.Button(
                        onClick = {
                            showGroupUpgradeDialog = false
                            onUpgradeClick()
                        },
                        modifier = Modifier.weight(1.7f),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 6.dp,
                            vertical = 10.dp
                        ),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFFFC247),
                            contentColor = Color(0xFF302000)
                        ),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            "Subscribe to Premium",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            },
            dismissButton = {}
        )
    }

    if (showCreateOnlineGroupDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isCreatingOnlineGroup) {
                    showCreateOnlineGroupDialog = false
                }
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = {
                Text(
                    text = "Create Online Group",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF20243A)
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "This group will be stored in the cloud and shared with its members.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = newOnlineGroupName,
                        onValueChange = {
                            newOnlineGroupName = it.take(16)
                            createOnlineGroupError = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isCreatingOnlineGroup,
                        singleLine = true,
                        label = { Text("Group name") },
                        placeholder = { Text("e.g. Trip, Flatmates") },
                        leadingIcon = {
                            Icon(Icons.Outlined.CloudDone, contentDescription = null)
                        },
                        shape = RoundedCornerShape(15.dp)
                    )
                    createOnlineGroupError?.let {
                        Text(
                            text = it,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    androidx.compose.material3.OutlinedButton(
                        enabled = !isCreatingOnlineGroup,
                        onClick = { showCreateOnlineGroupDialog = false },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            Color(0xFFD8DCE5)
                        )
                    ) {
                        Text(
                            "Cancel",
                            color = Color(0xFF42485A),
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Button(
                        enabled = newOnlineGroupName.isNotBlank() &&
                            newOnlineGroupName.trim().length <= 120 &&
                            !isCreatingOnlineGroup,
                        onClick = {
                            scope.launch {
                                isCreatingOnlineGroup = true
                                createOnlineGroupError = null
                                try {
                                    val created = withContext(Dispatchers.IO) {
                                        cloudGroupRepository.createGroup(newOnlineGroupName)
                                    }
                                    onlineGroups = listOf(created) + onlineGroups
                                    cloudUser?.userId?.let { userId ->
                                        cloudGroupCache.saveGroups(userId, onlineGroups)
                                    }
                                    newOnlineGroupName = ""
                                    showCreateOnlineGroupDialog = false
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    android.util.Log.e(
                                        "CloudGroupDebug",
                                        "Create Online Group failed",
                                        error
                                    )
                                    createOnlineGroupError = error.message
                                        ?: "Could not create Online Group."
                                } finally {
                                    isCreatingOnlineGroup = false
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (isCreatingOnlineGroup) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Text(
                                "Create",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            },
            dismissButton = {}
        )
    }

    if (showCreateGroupDialog) {
        AlertDialog(
            containerColor = Color.White,
            onDismissRequest = {
                if (!isSavingGroup) showCreateGroupDialog = false
            },
            shape = RoundedCornerShape(28.dp),
            title = {
                Text(
                    text = "Create Group",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                OutlinedTextField(
                    value = newGroupName,
                    onValueChange = { newGroupName = it.take(16) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !isSavingGroup,
                    label = { Text("Group name") },
                    placeholder = { Text("e.g. Trip, Flatmates") },
                    leadingIcon = {
                        Icon(Icons.Outlined.Group, contentDescription = null)
                    },
                    shape = RoundedCornerShape(15.dp)
                )
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { showCreateGroupDialog = false },
                        enabled = !isSavingGroup,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            Color(0xFFCBD5E1)
                        )
                    ) {
                        Text("Cancel", maxLines = 1)
                    }

                    Button(
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = if (isPremium) Color(0xFFFFC247)
                        else MaterialTheme.colorScheme.primary,
                    contentColor = if (isPremium) Color(0xFF302000)
                        else MaterialTheme.colorScheme.onPrimary
                ),

                        enabled = newGroupName.isNotBlank() && !isSavingGroup,
                        onClick = {
                            val name = newGroupName.trim()
                            if (name.isNotEmpty()) {
                                isSavingGroup = true
                                scope.launch {
                                    val latestGroups =
                                        kotlinx.coroutines.withContext(
                                            kotlinx.coroutines.Dispatchers.IO
                                        ) {
                                            val existing = sharingGroupDao.getAll()
                                            if (!isPremium && existing.size >= 4) {
                                                null
                                            } else {
                                                sharingGroupDao.insert(
                                                    com.ledger.app.data.SharingGroupEntity(name = name)
                                                )
                                                sharingGroupDao.getAll()
                                            }
                                        }
                                    if (latestGroups == null) {
                                        isSavingGroup = false
                                        showGroupUpgradeDialog = true
                                    } else {
                                        onDataChanged()
                                        sharingGroups = latestGroups
                                        newGroupName = ""
                                        isSavingGroup = false
                                        showCreateGroupDialog = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        if (isSavingGroup) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(
                                text = "Create Group",
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        )
    }

    if (showUpgradeDialog) {
        androidx.compose.material3.AlertDialog(
            containerColor = androidx.compose.ui.graphics.Color.White,
            onDismissRequest = { showUpgradeDialog = false },
            shape = RoundedCornerShape(28.dp),
            title = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    androidx.compose.material3.Text("👑", style = MaterialTheme.typography.headlineLarge)
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.Text(
                        "Subscribe to Premium",
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF171B3A)
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    androidx.compose.material3.Text(
                        "You've reached the Free plan limit of 10 parties.",
                        color = Color(0xFF55566A)
                    )
                    Surface(
                        color = Color(0xFFFFFBF1),
                        shape = RoundedCornerShape(18.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFFFD782))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            androidx.compose.material3.Text(
                                "✦  PREMIUM BENEFITS",
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF8B5A08)
                            )
                            androidx.compose.material3.Text("✓  Unlimited parties & expenses", color = Color(0xFF202238))
                            androidx.compose.material3.Text("✓  Unlimited groups & members", color = Color(0xFF202238))
                            androidx.compose.material3.Text("✓  Google Drive backup & sync", color = Color(0xFF202238))
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.Button(
                    onClick = {
                        showUpgradeDialog = false
                        onUpgradeClick()
                    },
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFFC247),
                        contentColor = Color(0xFF302000)
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    androidx.compose.material3.Text(
                        if (premiumPrice.isBlank()) "Subscribe to Premium"
                        else "Subscribe yearly · $premiumPrice/year"
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { showUpgradeDialog = false }
                ) {
                    androidx.compose.material3.Text("Not now")
                }
            }
        )
    }

    }
}

@Composable
private fun SalesManagementMetric(
    label: String,
    value: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF243765))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFD5DDF2),
            maxLines = 1
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = tint,
            maxLines = 1
        )
    }
}

@Composable
private fun SupplyNetworkMetric(
    label: String,
    count: Int,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF243765))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFD5DDF2),
            maxLines = 1
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = tint
        )
    }
}

@Composable
private fun AttendanceSummaryPill(
    label: String,
    count: Int,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF243765))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = tint
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFD5DDF2),
            maxLines = 1
        )
    }
}

@Composable
private fun BalanceSummaryCard(
    title: String,
    amount: Double,
    modifier: Modifier = Modifier,
    amountColor: Color,
    expanded: Boolean = false,
    onClick: (() -> Unit)? = null,
    details: List<Pair<String, Double>> = emptyList()
) {
    Card(
        modifier = modifier.then(
            if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
        ),
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (title == "Receivable") Color(0xFFE8A09A)
            else Color(0xFF91C9A0)
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (title == "Receivable") {
                Color(0xFFFFF1F0)
            } else {
                Color(0xFFF0F9F1)
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "${CurrencySettings.symbol}${formatAmount(amount)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = amountColor
            )

            if (expanded && details.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))

                androidx.compose.material3.HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant
                )

                Spacer(modifier = Modifier.height(8.dp))

                details.forEach { (label, value) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${CurrencySettings.symbol}${formatAmount(value)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = amountColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PartyCard(
    party: PartyEntity,
    avatarUrl: String = "",
    balance: Double,
    receivableEmiBalance: Double,
    payableEmiBalance: Double,
    isPremium: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val cardBackground = MaterialTheme.colorScheme.surface
    val cardBorder = when {
        balance > 0.0 -> Color(0xFFEBCACA)
        balance < 0.0 -> Color(0xFFC8E5CE)
        else -> Color(0xFFE9D8A8)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = cardBackground
        ),
        border = androidx.compose.foundation.BorderStroke(1.dp, cardBorder),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 1.dp
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(17.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val initials = party.name
                .trim()
                .split(" ")
                .filter {
                    it.isNotBlank()
                }
                .take(2)
                .joinToString("") {
                    it.first().uppercase()
                }

            Surface(
                modifier = Modifier.size(50.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(
                    contentAlignment = Alignment.Center
                ) {
                    if (avatarUrl.isNotBlank() && !party.isStudent) {
                        AsyncImage(
                            model = avatarUrl,
                            contentDescription = "${party.name} profile photo",
                            modifier = Modifier.fillMaxSize().clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                    } else if (party.isStudent) {
                        Icon(
                            imageVector = Icons.Outlined.School,
                            contentDescription = "Student",
                            modifier = Modifier.size(23.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            text = initials.ifBlank { "P" },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(
                modifier = Modifier.size(14.dp)
            )

            Column(
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = party.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(
                    modifier = Modifier.height(4.dp)
                )

                if (balance > 0.0) {
                    Text(
                        text = if (party.isStudent) "Pending" else "You will get",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFC62828)
                    )
                } else if (balance < 0.0) {
                    Text(
                        text = if (party.isStudent) "Excess Paid" else "You will give",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF2E7D32)
                    )
                } else {
                    val hasReceivableEmi = receivableEmiBalance > 0.000001
                    val hasPayableEmi = payableEmiBalance > 0.000001
                    if (hasReceivableEmi) {
                        Text(
                            text = "Receivable EMI: ${CurrencySettings.symbol}${formatAmount(receivableEmiBalance)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFC62828)
                        )
                    }
                    if (hasPayableEmi) {
                        Text(
                            text = "Payable EMI: ${CurrencySettings.symbol}${formatAmount(payableEmiBalance)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF2E7D32)
                        )
                    }
                }
            }

            if (balance != 0.0) {
                Text(
                    text = "${CurrencySettings.symbol}${formatAmount(kotlin.math.abs(balance))}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (balance > 0.0) {
                        Color(0xFFC62828)
                    } else {
                        Color(0xFF2E7D32)
                    }
                )
            }
        }
    }
}

@Composable
private fun LoadingState() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            strokeWidth = 3.dp
        )
    }
}

@Composable
private fun EmptyPartyState(
    hasSearch: Boolean,
    onAddParty: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                modifier = Modifier.size(66.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Box(
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (hasSearch) {
                            Icons.Outlined.Search
                        } else {
                            Icons.Outlined.Group
                        },
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Spacer(
                modifier = Modifier.height(16.dp)
            )

            Text(
                text = if (hasSearch) {
                    "No matching parties"
                } else {
                    "Your ledger is empty"
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Spacer(
                modifier = Modifier.height(7.dp)
            )

            Text(
                text = if (hasSearch) {
                    "Try another name or mobile number."
                } else {
                    "Add your first customer or supplier to get started."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!hasSearch) {
                Spacer(
                    modifier = Modifier.height(18.dp)
                )

                Button(
                    onClick = onAddParty,
                    shape = RoundedCornerShape(13.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PersonAdd,
                        contentDescription = null
                    )

                    Spacer(
                        modifier = Modifier.size(7.dp)
                    )

                    Text("Add party")
                }
            }
        }
    }
}

@Composable
private fun AddPartyDialog(
    onDismiss: () -> Unit,
    onAdd: (String, String) -> Unit,
    errorMessage: String
) {
    var name by remember {
        mutableStateOf("")
    }

    var mobile by remember {
        mutableStateOf("")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = {
            Column {
                Text(
                    text = "Add Party",
                    style = MaterialTheme.typography.headlineSmall
                )

                Spacer(
                    modifier = Modifier.height(5.dp)
                )

                Text(
                    text = "Create a customer or supplier ledger.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = {
                        Text("Party name")
                    },
                    shape = RoundedCornerShape(15.dp)
                )

                OutlinedTextField(
                    value = mobile,
                    onValueChange = {
                        mobile = it
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone),
                    label = {
                        Text("Mobile number")
                    },
                    shape = RoundedCornerShape(15.dp)
                )

                if (errorMessage.isNotBlank()) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onAdd(name, mobile)
                },
                enabled = name.trim().isNotEmpty(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Create party")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss
            ) {
                Text("Cancel")
            }
        }
    )
}



@Composable
private fun AddActionCard(
    title: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = Color.White,
        tonalElevation = 1.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFE9ECF3))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 17.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(50.dp),
                shape = RoundedCornerShape(16.dp),
                color = accent.copy(alpha = 0.10f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(25.dp)
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 14.dp, end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF20243A)
                )
                Text(
                    text = description,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = Color(0xFF747B8D)
                )
            }
            Text(
                text = "›",
                fontSize = 28.sp,
                color = Color(0xFF9AA1B1)
            )
        }
    }
}

private fun Throwable.isConnectivityError(): Boolean {
    val chain = generateSequence(this) { it.cause }.toList()
    if (chain.any { error ->
            error is java.io.IOException ||
                error is java.net.UnknownHostException ||
                error is java.net.ConnectException ||
                error is java.net.NoRouteToHostException ||
                error is java.net.SocketException ||
                error is java.net.SocketTimeoutException
        }) return true

    val messages = chain.mapNotNull { it.message }.joinToString(" ").lowercase()
    return listOf(
        "unable to resolve host",
        "no address associated with hostname",
        "network is unreachable",
        "failed to connect",
        "connection refused",
        "connection reset",
        "connection aborted",
        "software caused connection abort",
        "timed out",
        "timeout",
        "no internet",
        "network error",
        "offline"
    ).any { it in messages }
}
