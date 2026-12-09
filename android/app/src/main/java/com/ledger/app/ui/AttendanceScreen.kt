package com.ledger.app.ui

import android.Manifest
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import com.ledger.app.chat.ChatRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.locationbutton.compose.LocationButton
import androidx.core.locationbutton.compose.LocationButtonTextType
import com.ledger.app.attendance.AttendanceRecord
import com.ledger.app.attendance.AttendanceMarkRequest
import com.ledger.app.attendance.AttendanceRepository
import com.ledger.app.attendance.AttendanceStaffRecord
import com.ledger.app.attendance.AttendanceLocationFix
import com.ledger.app.attendance.readAttendanceLocation
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttendanceScreen(onBack: () -> Unit) {
    val repository = remember { AttendanceRepository() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var ownerStaff by remember { mutableStateOf<List<AttendanceStaffRecord>>(emptyList()) }
    var ownerPendingInvites by remember { mutableStateOf<List<AttendanceStaffRecord>>(emptyList()) }
    var ownerRecords by remember { mutableStateOf<List<AttendanceRecord>>(emptyList()) }
    var ownerPendingRequests by remember { mutableStateOf<List<AttendanceMarkRequest>>(emptyList()) }
    var showVerificationSettings by remember { mutableStateOf(false) }
    var ownerVerificationMode by remember { mutableStateOf("owner_approval") }
    var gpsLatitude by remember { mutableStateOf<Double?>(null) }
    var gpsLongitude by remember { mutableStateOf<Double?>(null) }
    var gpsRadiusMeters by remember { mutableStateOf(200f) }
    var gpsAutoApprovalUntil by remember { mutableStateOf("10:00:00") }
    var ownerLoaded by remember { mutableStateOf(false) }
    var selectedStaff by remember { mutableStateOf<AttendanceStaffRecord?>(null) }
    var staffPendingDelete by remember { mutableStateOf<AttendanceStaffRecord?>(null) }
    var deleteMessage by remember { mutableStateOf<String?>(null) }
    var pendingInviteToCancel by remember { mutableStateOf<AttendanceStaffRecord?>(null) }

    val chatRepository = remember(context) {
        ChatRepository(context.applicationContext)
    }

    var staffAvatarUrls by remember {
        mutableStateOf<Map<String, String>>(emptyMap())
    }

    val attendanceProfileUserIds = ownerStaff
        .mapNotNull { it.authUserId?.takeIf(String::isNotBlank) }
        .distinct()

    LaunchedEffect(attendanceProfileUserIds) {
        if (attendanceProfileUserIds.isEmpty()) {
            staffAvatarUrls = emptyMap()
        } else {
            try {
                // First render locally cached profile photos.
                val cachedAvatars = withContext(Dispatchers.IO) {
                    chatRepository.cachedProfiles(attendanceProfileUserIds)
                        .mapNotNull { (userId, profile) ->
                            profile.avatarUrl
                                .takeIf { it.isNotBlank() }
                                ?.let { userId to it }
                        }
                        .toMap()
                }

                staffAvatarUrls = cachedAvatars

                // Then fetch fresh photos and persist them in Chat profile cache.
                val refreshedAvatars = withContext(Dispatchers.IO) {
                    chatRepository.userProfiles(attendanceProfileUserIds)
                        .mapNotNull { (userId, profile) ->
                            profile.avatarUrl
                                .takeIf { it.isNotBlank() }
                                ?.let { userId to it }
                        }
                        .toMap()
                }

                staffAvatarUrls = staffAvatarUrls + refreshedAvatars

            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Keep cached photos or initials if refresh is unavailable.
            }
        }
    }

    suspend fun loadOwnerReport(showInitialLoader: Boolean = true) {
        if (showInitialLoader || ownerStaff.isEmpty()) busy = true
        error = null
        try {
            check(repository.ownerSignedIn()) {
                "Owner Google account is not connected. Connect it from Profile, then reopen Attendance Report."
            }
            val allOwnerStaff = repository.fetchOwnerStaffForReport()
                .filter { it.isActive }
            val ownerWorkplace = repository.fetchOwnerWorkplace()
            val loadedVerificationMode = ownerWorkplace?.verificationMode ?: "owner_approval"
            gpsLatitude = ownerWorkplace?.gpsLatitude
            gpsLongitude = ownerWorkplace?.gpsLongitude
            gpsRadiusMeters = (ownerWorkplace?.attendanceRadiusM ?: 200).toFloat()
            gpsAutoApprovalUntil = ownerWorkplace?.gpsAutoApprovalUntil ?: "10:00:00"
            ownerVerificationMode = loadedVerificationMode

            val refreshedOwnerStaff = allOwnerStaff
                .filter {
                    it.linkStatus == "linked" &&
                        it.approvalStatus == "accepted"
                }
                .sortedBy { it.displayName.lowercase() }
            ownerStaff = refreshedOwnerStaff
            // Persist the last successful owner staff list for instant display
            // the next time Attendance Report is opened.
            val ownerUserId = repository.currentOnlineAccountUserId().orEmpty()
            if (ownerUserId.isNotBlank()) {
                context.getSharedPreferences("attendance_report_cache", android.content.Context.MODE_PRIVATE)
                    .edit()
                    .putString("owner_staff_$ownerUserId", Json.encodeToString(refreshedOwnerStaff))
                    .apply()
            }

            ownerPendingInvites = allOwnerStaff
                .filter {
                    it.linkStatus == "pending" &&
                        it.approvalStatus == "pending"
                }
                .sortedBy { it.displayName.lowercase() }
            ownerRecords = repository.fetchOwnerRecords()
            ownerPendingRequests = repository.fetchOwnerAttendanceRequests()
            ownerLoaded = true
        } catch (e: Exception) {
            error = e.message ?: "Unable to load attendance report."
        } finally {
            busy = false
        }
    }

    suspend fun saveOwnerGpsLocation(fix: AttendanceLocationFix) {
        busy = true
        error = null
        try {
            check(!fix.isMock) { "Mock location cannot be saved as the workplace location." }
            check(fix.accuracyMeters <= 50.0) {
                "GPS accuracy is ${fix.accuracyMeters.toInt()} m. Move to an open area and try again."
            }
            repository.setOwnerGpsSettings(
                fix.latitude,
                fix.longitude,
                gpsRadiusMeters.toInt().coerceIn(50, 300)
            )
            gpsLatitude = fix.latitude
            gpsLongitude = fix.longitude
            // Selecting GPS Auto Approved first reveals setup controls. Activate
            // the server-side mode only after valid workplace coordinates are saved.
            if (ownerVerificationMode == "gps_auto") {
                repository.setOwnerAttendanceVerificationMode("gps_auto")
            }
            error = null
        } catch (e: Exception) {
            error = e.message ?: "Unable to save workplace location."
        } finally {
            busy = false
        }
    }

    suspend fun saveOwnerGpsRadius() {
        val latitude = gpsLatitude
        val longitude = gpsLongitude
        check(latitude != null && longitude != null) {
            "Set the workplace location first."
        }
        repository.setOwnerGpsSettings(
            latitude,
            longitude,
            gpsRadiusMeters.toInt().coerceIn(50, 300)
        )
    }

    suspend fun applyOwnerVerificationMode(mode: String) {
        require(mode == "owner_approval" || mode == "gps_auto")
        busy = true
        error = null
        try {
            if (mode == "gps_auto") {
                val workplace = repository.fetchOwnerWorkplace()
                    ?: error("Attendance workplace was not found for this owner account.")
                val workplaceLatitude = workplace.gpsLatitude
                val workplaceLongitude = workplace.gpsLongitude
                // Keep GPS selected in this dialog so the owner can configure the
                // location. Do not enable it in Supabase until setup is complete.
                if (workplaceLatitude == null || workplaceLongitude == null) {
                    ownerVerificationMode = "gps_auto"
                    return
                }
                check(workplace.attendanceRadiusM in 50..300) {
                    "Set a valid attendance radius between 50 and 300 metres."
                }
                repository.setOwnerGpsSettings(
                    workplaceLatitude,
                    workplaceLongitude,
                    gpsRadiusMeters.toInt().coerceIn(50, 300)
                )
            }
            repository.setOwnerAttendanceVerificationMode(mode)
            ownerVerificationMode = mode
        } catch (e: Exception) {
            error = e.message ?: "Unable to update attendance verification."
        } finally {
            busy = false
        }
    }

    fun selectOwnerVerificationMode(mode: String) {
        scope.launch { applyOwnerVerificationMode(mode) }
    }

    LaunchedEffect(Unit) {
        // Cache-first: render the last known staff list before waiting for Supabase.
        val ownerUserId = runCatching { repository.currentOnlineAccountUserId() }.getOrNull()
        if (!ownerUserId.isNullOrBlank()) {
            val cachedJson = context.getSharedPreferences(
                "attendance_report_cache",
                android.content.Context.MODE_PRIVATE
            ).getString("owner_staff_$ownerUserId", null)
            if (!cachedJson.isNullOrBlank()) {
                runCatching {
                    Json.decodeFromString<List<AttendanceStaffRecord>>(cachedJson)
                }.getOrNull()?.let { cachedStaff ->
                    ownerStaff = cachedStaff
                    ownerLoaded = true
                        }
            }
        }
        loadOwnerReport(showInitialLoader = ownerStaff.isEmpty())
    }

    val activeStaff = selectedStaff

    BackHandler(enabled = selectedStaff != null) {
        selectedStaff = null
    }

    staffPendingDelete?.let { staffToDelete ->
        AlertDialog(
            onDismissRequest = {
                if (!busy) {
                    staffPendingDelete = null
                    deleteMessage = null
                }
            },
            title = { Text("Delete online attendance?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "This will permanently delete ${staffToDelete.displayName}'s online attendance registration and all attendance records from the cloud. The staff member will remain in your local Ledger staff list."
                    )
                    deleteMessage?.let { message ->
                        Text(
                            text = message,
                            color = Color(0xFF9A6700),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            deleteMessage = null
                            try {
                                repository.deleteOwnerAttendanceStaff(staffToDelete.id)
                                staffPendingDelete = null
                                deleteMessage = null
                                selectedStaff = null
                                loadOwnerReport()
                            } catch (e: Exception) {
                                val serverMessage = e.message.orEmpty()
                                deleteMessage = if (
                                    serverMessage.contains(
                                        "attendance request is pending",
                                        ignoreCase = true
                                    )
                                ) {
                                    "This staff member has a pending attendance request. Please approve or reject the request before deleting this staff member."
                                } else {
                                    serverMessage.ifBlank {
                                        "Unable to delete online attendance staff."
                                    }
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { staffPendingDelete = null },
                    enabled = !busy
                ) {
                    Text("Cancel")
                }
            },
            containerColor = Color.White
        )
    }

    pendingInviteToCancel?.let { inviteToCancel ->
        AlertDialog(
            onDismissRequest = { if (!busy) pendingInviteToCancel = null },
            title = { Text("Cancel attendance invitation?") },
            text = {
                Text(
                    "This will cancel the pending online attendance invitation for ${inviteToCancel.displayName}. No attendance records will be deleted."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            error = null
                            try {
                                repository.cancelOwnerAttendanceInvite(inviteToCancel.id)
                                pendingInviteToCancel = null
                                loadOwnerReport()
                            } catch (e: Exception) {
                                error = e.message ?: "Unable to cancel attendance invitation."
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy
                ) {
                    Text("Cancel invitation", color = Color(0xFFB42318))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingInviteToCancel = null },
                    enabled = !busy
                ) {
                    Text("Keep invitation")
                }
            },
            containerColor = Color.White
        )
    }

    if (showVerificationSettings) {
        AlertDialog(
            onDismissRequest = { if (!busy) showVerificationSettings = false },
            title = { Text("Attendance Verification") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (ownerVerificationMode == "gps_auto") {
                        Text("Workplace GPS Location", fontWeight = FontWeight.Bold)
                        Text(
                            if (gpsLatitude != null && gpsLongitude != null)
                                "Location saved · ${"%.5f".format(gpsLatitude)}, ${"%.5f".format(gpsLongitude)}"
                            else "Workplace location not set. Save the current workplace location to enable GPS attendance.",
                            color = Color(0xFF667085),
                            style = MaterialTheme.typography.bodySmall
                        )
                        LocationButton(
                            textType = LocationButtonTextType.UsePreciseLocation,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                            onPermissionResult = { granted ->
                                if (granted) {
                                    scope.launch {
                                        val fix = runCatching { readAttendanceLocation(context) }.getOrNull()
                                        if (fix == null) {
                                            error = "Unable to get workplace location. Enable Location and try again."
                                        } else {
                                            saveOwnerGpsLocation(fix)
                                        }
                                    }
                                } else {
                                    error = "Location access was not granted. Use the location button to set the workplace location."
                                }
                            }
                        )
                        Text("Attendance radius: ${gpsRadiusMeters.toInt()} metres", fontWeight = FontWeight.SemiBold)
                        Slider(
                            value = gpsRadiusMeters,
                            onValueChange = { gpsRadiusMeters = it },
                            onValueChangeFinished = {
                                if (gpsLatitude != null && gpsLongitude != null) {
                                    scope.launch {
                                        busy = true
                                        error = null
                                        try {
                                            saveOwnerGpsRadius()
                                        } catch (e: Exception) {
                                            error = e.message ?: "Unable to save attendance radius."
                                        } finally {
                                            busy = false
                                        }
                                    }
                                }
                            },
                            valueRange = 50f..300f,
                            steps = 24,
                            enabled = !busy && gpsLatitude != null && gpsLongitude != null
                        )
                        Text(
                            if (gpsLatitude != null && gpsLongitude != null)
                                "Radius is saved automatically when you finish adjusting the slider."
                            else "Save workplace location first to configure the radius.",
                            color = Color(0xFF667085),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !busy) {
                            selectOwnerVerificationMode("owner_approval")
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = ownerVerificationMode == "owner_approval",
                            onClick = { selectOwnerVerificationMode("owner_approval") },
                            enabled = !busy
                        )
                        Column {
                            Text("Approval Required", fontWeight = FontWeight.Bold)
                            Text(
                                "Staff requests attendance. It is recorded only after you approve it.",
                                color = Color(0xFF667085),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !busy) {
                            selectOwnerVerificationMode("gps_auto")
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = ownerVerificationMode == "gps_auto",
                            onClick = { selectOwnerVerificationMode("gps_auto") },
                            enabled = !busy
                        )
                        Column {
                            Text("GPS – Auto Approved", fontWeight = FontWeight.Bold)
                            Text(
                                "Inside the saved workplace radius: automatic Present. Outside or uncertain GPS: Approval Required.",
                                color = Color(0xFF667085),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (ownerVerificationMode == "gps_auto") {
                        val cutoff = runCatching {
                            LocalTime.parse(gpsAutoApprovalUntil.take(5))
                        }.getOrDefault(LocalTime.of(10, 0))
                        OutlinedButton(
                            onClick = {
                                TimePickerDialog(
                                    context,
                                    { _, hour, minute ->
                                        val selectedTime = String.format(java.util.Locale.US, "%02d:%02d", hour, minute)
                                        scope.launch {
                                            busy = true
                                            error = null
                                            try {
                                                repository.setOwnerGpsAutoApprovalUntil(selectedTime)
                                                gpsAutoApprovalUntil = "$selectedTime:00"
                                            } catch (e: Exception) {
                                                error = e.message ?: "Unable to save auto-approval cutoff time."
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                    cutoff.hour,
                                    cutoff.minute,
                                    false
                                ).show()
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Auto-approve until · ${cutoff.format(DateTimeFormatter.ofPattern("hh:mm a"))}")
                        }
                        Text(
                            "Inside the workplace radius, attendance is auto-approved until this time. After it, even valid GPS attendance is sent to Owner Approval. Outside or uncertain GPS always requires approval.",
                            color = Color(0xFF667085),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showVerificationSettings = false }, enabled = !busy) {
                    Text("Done")
                }
            },
            containerColor = Color.White
        )
    }

    if (activeStaff != null) {
        OwnerStaffAttendanceScreen(
            staff = activeStaff,
            records = ownerRecords.filter { it.staffId == activeStaff.id },
            busy = busy,
            error = error,
            onBack = { selectedStaff = null },
            onRefresh = { scope.launch { loadOwnerReport() } },
            onSetStatus = { date, status ->
                scope.launch {
                    busy = true
                    error = null
                    try {
                        if (status == "unmarked") {
                            repository.clearOwnerAttendance(activeStaff.id, date.toString())
                        } else {
                            repository.setOwnerAttendance(activeStaff.id, date.toString(), status)
                        }
                        ownerRecords = repository.fetchOwnerRecords()
                    } catch (e: Exception) {
                        error = e.message ?: "Unable to update attendance."
                    } finally {
                        busy = false
                    }
                }
            }
        )
    } else {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Attendance Report") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showVerificationSettings = true },
                            enabled = !busy
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = "Attendance verification settings"
                            )
                        }
                        IconButton(
                            onClick = { scope.launch { loadOwnerReport() } },
                            enabled = !busy
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Refresh attendance report"
                            )
                        }
                    }
                )
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp)
                    .padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (busy && ownerStaff.isEmpty()) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalArrangement = Arrangement.Center
                        ) { CircularProgressIndicator() }
                    }
                } else if (busy && ownerStaff.isNotEmpty()) {
                    item {
                        Text(
                            "Updating staff…",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF667085)
                        )
                    }
                }

                error?.let { message ->
                    item {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFF2B8B5))
                        ) {
                            Text(
                                text = message,
                                modifier = Modifier.padding(14.dp),
                                color = Color(0xFFB42318)
                            )
                        }
                    }
                }

                if (ownerPendingRequests.isNotEmpty()) {
                    item {
                        Text(
                            "Attendance Approval Requests",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF202124)
                        )
                    }
                    items(ownerPendingRequests, key = { "attendance-request-${it.id}" }) { request ->
                        val requestStaff = ownerStaff.firstOrNull { it.id == request.staffId }
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFF2D19B))
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            requestStaff?.displayName ?: "Staff member",
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF202124)
                                        )
                                        Text(
                                            requestStaff?.email.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF667085)
                                        )
                                    }
                                    Text("Pending", color = Color(0xFFB54708), fontWeight = FontWeight.SemiBold)
                                }
                                Text(
                                    "Attendance date · ${request.attendanceDate}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF667085)
                                )
                                val requestedTimeIst = runCatching {
                                    OffsetDateTime.parse(request.requestedAt)
                                        .atZoneSameInstant(ZoneId.of("Asia/Kolkata"))
                                        .format(DateTimeFormatter.ofPattern("hh:mm a 'IST'", Locale.ENGLISH))
                                }.getOrElse {
                                    "Time unavailable"
                                }
                                Text(
                                    "Requested at · $requestedTimeIst",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF667085)
                                )
                                request.locationReason?.let { reason ->
                                    val reasonLabel = when (reason) {
                                        "outside_geofence" -> "Staff location is outside the workplace radius."
                                        "near_boundary" -> "GPS position is too close to the radius boundary."
                                        "low_accuracy" -> "GPS accuracy is not sufficient for automatic attendance."
                                        "location_unavailable" -> "Staff location could not be obtained."
                                        "location_permission_denied" -> "Staff denied location permission."
                                        "mock_location_detected" -> "Mock location was detected."
                                        "auto_approval_time_expired" -> "The GPS auto-approval cutoff time has passed."
                                        else -> "GPS verification requires owner review."
                                    }
                                    Text(
                                        reasonLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFB54708)
                                    )
                                }
                                if (request.locationDistanceM != null || request.locationAccuracyM != null) {
                                    Text(
                                        "Distance: ${request.locationDistanceM?.toInt()?.let { "$it m" } ?: "Unavailable"} · " +
                                            "Accuracy: ${request.locationAccuracyM?.toInt()?.let { "$it m" } ?: "Unavailable"} · " +
                                            "Allowed: ${request.locationRadiusM?.let { "$it m" } ?: "—"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF667085)
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                busy = true
                                                error = null
                                                try {
                                                    repository.approveOwnerAttendanceRequest(request.id)
                                                    loadOwnerReport()
                                                } catch (e: Exception) {
                                                    error = e.message ?: "Unable to approve attendance."
                                                } finally {
                                                    busy = false
                                                }
                                            }
                                        },
                                        enabled = !busy,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp)
                                    ) { Text("Approve") }
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                busy = true
                                                error = null
                                                try {
                                                    repository.rejectOwnerAttendanceRequest(request.id)
                                                    loadOwnerReport()
                                                } catch (e: Exception) {
                                                    error = e.message ?: "Unable to reject attendance."
                                                } finally {
                                                    busy = false
                                                }
                                            }
                                        },
                                        enabled = !busy,
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(10.dp)
                                    ) { Text("Reject") }
                                }
                            }
                        }
                    }
                }

                if (ownerPendingInvites.isNotEmpty()) {

                    items(ownerPendingInvites, key = { "pending-${it.id}" }) { invite ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFE5E7EB))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    modifier = Modifier.size(42.dp),
                                    shape = CircleShape,
                                    color = Color(0xFFFFF4E5)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            invite.displayName.trim().take(1).uppercase(),
                                            color = Color(0xFFB54708),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        invite.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF202124)
                                    )
                                    Text(
                                        invite.email,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF667085)
                                    )
                                    Text(
                                        "Pending",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFFB54708)
                                    )
                                }

                                TextButton(
                                    onClick = { pendingInviteToCancel = invite },
                                    enabled = !busy
                                ) {
                                    Text("Cancel", color = Color(0xFFB42318))
                                }
                            }
                        }
                    }
                }

                if (ownerStaff.isEmpty() && ownerPendingInvites.isEmpty() && !busy && ownerLoaded) {
                    item {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = Color.White),
                            border = BorderStroke(1.dp, Color(0xFFE5E7EB))
                        ) {
                            Text(
                                "No staff has accepted an online attendance invitation yet.",
                                modifier = Modifier.padding(18.dp),
                                color = Color(0xFF667085)
                            )
                        }
                    }
                }

                items(ownerStaff, key = { "owner-${it.id}" }) { staff ->
                    val staffRecords = ownerRecords.filter { it.staffId == staff.id }
                    val presentCount = staffRecords.count { it.status.equals("present", true) }
                    val absentCount = staffRecords.count { it.status.equals("absent", true) }
                    val todayRecord = staffRecords.firstOrNull {
                        it.attendanceDate == LocalDate.now(ZoneId.of("Asia/Kolkata")).toString()
                    }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { selectedStaff = staff },
                                onLongClick = {
                                    deleteMessage = null
                                    staffPendingDelete = staff
                                }
                            ),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFE5E7EB))
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val staffAvatarUrl = staff.authUserId
                                ?.let { staffAvatarUrls[it] }
                                .orEmpty()

                            Surface(
                                modifier = Modifier.size(46.dp),
                                shape = CircleShape,
                                color = Color(0xFFEFF2FF)
                            ) {
                                if (staffAvatarUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = staffAvatarUrl,
                                        contentDescription = "${staff.displayName} profile photo",
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            staff.displayName.trim().take(1).uppercase(),
                                            color = Color(0xFF3448C5),
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    staff.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF202124)
                                )
                                Text(
                                    staff.email,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF667085)
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        "Present $presentCount",
                                        color = Color(0xFF16803D),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        "Absent $absentCount",
                                        color = Color(0xFFB42318),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    when (todayRecord?.status?.lowercase()) {
                                        "present" -> "Today · Present"
                                        "absent" -> "Today · Absent"
                                        else -> "Today · Not marked"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (todayRecord?.status?.lowercase()) {
                                        "present" -> Color(0xFF16803D)
                                        "absent" -> Color(0xFFB42318)
                                        else -> Color(0xFF667085)
                                    }
                                )
                            }
                            Text(
                                "›",
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color(0xFF98A2B3)
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(18.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OwnerStaffAttendanceScreen(
    staff: AttendanceStaffRecord,
    records: List<AttendanceRecord>,
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSetStatus: (LocalDate, String) -> Unit
) {
    var selectedMonth by remember(staff.id) { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember(staff.id) {
        mutableStateOf(LocalDate.now(ZoneId.of("Asia/Kolkata")))
    }

    val selectedRecord = records.firstOrNull { it.attendanceDate == selectedDate.toString() }
    val monthRecords = records.filter {
        YearMonth.from(LocalDate.parse(it.attendanceDate)) == selectedMonth
    }
    val presentCount = monthRecords.count { it.status.equals("present", true) }
    val absentCount = monthRecords.count { it.status.equals("absent", true) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(staff.displayName) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh"
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE5E7EB))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            staff.email,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF667085)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                selectedDate.format(DateTimeFormatter.ofPattern("dd MMMM yyyy")),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF202124)
                            )
                            val statusText = when (selectedRecord?.status?.lowercase()) {
                                "present" -> "Present"
                                "absent" -> "Absent"
                                else -> "Not marked"
                            }
                            Text(
                                statusText,
                                color = when (selectedRecord?.status?.lowercase()) {
                                    "present" -> Color(0xFF16803D)
                                    "absent" -> Color(0xFFB42318)
                                    else -> Color(0xFF667085)
                                },
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = { onSetStatus(selectedDate, "present") },
                                enabled = !busy && selectedRecord?.status?.equals("present", true) != true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    horizontal = 2.dp,
                                    vertical = 10.dp
                                ),
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF16803D),
                                    contentColor = Color.White
                                )
                            ) {
                                Text("Present", maxLines = 1, style = MaterialTheme.typography.labelLarge)
                            }

                            Button(
                                onClick = { onSetStatus(selectedDate, "absent") },
                                enabled = !busy && selectedRecord?.status?.equals("absent", true) != true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    horizontal = 2.dp,
                                    vertical = 10.dp
                                ),
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFB42318),
                                    contentColor = Color.White
                                )
                            ) {
                                Text("Absent", maxLines = 1, style = MaterialTheme.typography.labelLarge)
                            }

                            OutlinedButton(
                                onClick = { onSetStatus(selectedDate, "unmarked") },
                                enabled = !busy && selectedRecord != null,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    horizontal = 2.dp,
                                    vertical = 10.dp
                                )
                            ) {
                                Text("Unmarked", maxLines = 1, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        if (busy) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center
                            ) { CircularProgressIndicator() }
                        }
                        error?.let {
                            Text(it, color = Color(0xFFB42318))
                        }
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE5E7EB))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            TextButton(onClick = { selectedMonth = selectedMonth.minusMonths(1) }) {
                                Text("‹")
                            }
                            Text(
                                selectedMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy")),
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF202124)
                            )
                            TextButton(onClick = { selectedMonth = selectedMonth.plusMonths(1) }) {
                                Text("›")
                            }
                        }
                        AttendanceMonthGrid(
                            selectedMonth = selectedMonth,
                            selectedDate = selectedDate,
                            records = records,
                            allowFutureSelection = true,
                            onDateSelected = { selectedDate = it }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            AttendanceCalendarLegend(Color(0xFFDDF4E4), Color(0xFF16803D), "Present")
                            AttendanceCalendarLegend(Color(0xFFFCE4E4), Color(0xFFB42318), "Absent")
                        }
                        Text(
                            "This month: $presentCount present · $absentCount absent",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF667085)
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(18.dp)) }
        }
    }

}

@Serializable
private data class StaffAttendanceCache(
    val staff: List<AttendanceStaffRecord> = emptyList(),
    val workplaceOwners: List<com.ledger.app.attendance.AttendanceWorkplaceOwnerDetails> = emptyList(),
    val records: List<AttendanceRecord> = emptyList(),
    val requests: List<AttendanceMarkRequest> = emptyList(),
    val verificationModes: Map<String, String> = emptyMap()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StaffAttendanceScreen(onBack: () -> Unit) {
    val repository = remember { AttendanceRepository() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val attendanceCachePrefs = remember(context) {
        context.getSharedPreferences("attendance_staff_screen_cache", android.content.Context.MODE_PRIVATE)
    }

    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var myStaff by remember { mutableStateOf<List<AttendanceStaffRecord>>(emptyList()) }
    var myWorkplaceOwners by remember { mutableStateOf<Map<String, com.ledger.app.attendance.AttendanceWorkplaceOwnerDetails>>(emptyMap()) }
    var myRecords by remember { mutableStateOf<List<AttendanceRecord>>(emptyList()) }
    var myRequests by remember { mutableStateOf<List<AttendanceMarkRequest>>(emptyList()) }
    var myVerificationModes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var selectedMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedDate by remember {
        mutableStateOf(LocalDate.now(ZoneId.of("Asia/Kolkata")))
    }

    val today = LocalDate.now(ZoneId.of("Asia/Kolkata"))

    suspend fun saveStaffAttendanceCache(userId: String) {
        val snapshot = StaffAttendanceCache(
            staff = myStaff,
            workplaceOwners = myWorkplaceOwners.values.toList(),
            records = myRecords,
            requests = myRequests,
            verificationModes = myVerificationModes
        )
        attendanceCachePrefs.edit()
            .putString("staff_attendance_$userId", Json.encodeToString(snapshot))
            .apply()
    }

    suspend fun loadCachedStaffAttendance(userId: String): Boolean {
        val raw = attendanceCachePrefs.getString("staff_attendance_$userId", null)
            ?: return false
        val snapshot = runCatching {
            Json.decodeFromString<StaffAttendanceCache>(raw)
        }.getOrNull() ?: return false

        myStaff = snapshot.staff
        myWorkplaceOwners = snapshot.workplaceOwners.associateBy { it.workplaceId }
        myRecords = snapshot.records
        myRequests = snapshot.requests
        myVerificationModes = snapshot.verificationModes
        return true
    }

    suspend fun loadStaffAttendance() {
        error = null
        info = null
        val userId = repository.currentOnlineAccountUserId()
        if (userId.isNullOrBlank()) {
            busy = false
            error = "Connect your Google account from the Ledger Online card in Profile."
            return
        }

        // Render saved data immediately; refresh it from Supabase below.
        val hasCachedData = loadCachedStaffAttendance(userId)
        busy = !hasCachedData

        try {
            val email = repository.currentOnlineAccountEmail()
                ?: kotlin.error("Connect your Google account from the Ledger Online card in Profile.")
            repository.claimStaffLinks()

            val refreshedStaff = repository.fetchMyStaff()
            val refreshedOwners = repository.fetchMyAttendanceWorkplaceOwners()
                .associateBy { it.workplaceId }
            val refreshedModes = refreshedStaff.associate { staff ->
                staff.id to runCatching { repository.fetchMyAttendanceVerificationMode(staff.id) }
                    .getOrDefault("owner_approval")
            }
            val refreshedRecords = repository.fetchMyRecords()
            val refreshedRequests = repository.fetchMyAttendanceRequests()

            myStaff = refreshedStaff
            myWorkplaceOwners = refreshedOwners
            myVerificationModes = refreshedModes
            myRecords = refreshedRecords
            myRequests = refreshedRequests
            saveStaffAttendanceCache(userId)

            if (myStaff.isEmpty()) {
                error = "No accepted attendance registration found for $email. Check your invitation on Home or contact your employer."
            }
        } catch (e: Exception) {
            if (hasCachedData) {
                info = "Showing saved attendance data. Could not refresh from the server."
            } else {
                error = e.message ?: "Unable to load staff attendance."
            }
        } finally {
            busy = false
        }
    }

    suspend fun markAttendanceForStaff(staffId: String) {
        busy = true
        error = null
        info = null
        try {
            val mode = myVerificationModes[staffId] ?: "owner_approval"
            if (mode == "gps_auto") {
                info = null
                val hasLocationPermission =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                val fix = if (hasLocationPermission) {
                    runCatching { readAttendanceLocation(context) }.getOrNull()
                } else null
                val locationStatus = when {
                    !hasLocationPermission -> "permission_denied"
                    fix == null -> "location_unavailable"
                    else -> "captured"
                }
                val result = repository.submitMyGpsAttendance(
                    staffId = staffId,
                    latitude = fix?.latitude,
                    longitude = fix?.longitude,
                    accuracyMeters = fix?.accuracyMeters,
                    locationStatus = locationStatus,
                    isMockLocation = fix?.isMock == true
                )
                myRecords = repository.fetchMyRecords()
                myRequests = repository.fetchMyAttendanceRequests()
                repository.currentOnlineAccountUserId()?.let { saveStaffAttendanceCache(it) }
                info = if (result.result == "present") {
                    "Attendance marked Present. GPS accuracy: ${result.accuracyM?.toInt() ?: 0} m."
                } else {
                    val reasonText = when (result.reason) {
                        "outside_geofence" -> "Your location is outside the workplace radius."
                        "near_boundary" -> "Your location is near the radius boundary."
                        "low_accuracy" -> "GPS accuracy is insufficient."
                        "location_unavailable" -> "Location could not be obtained."
                        "location_permission_denied" -> "Location permission was denied."
                        "mock_location_detected" -> "Mock location was detected."
                        "auto_approval_time_expired" -> "The GPS auto-approval cutoff time has passed."
                        else -> "GPS verification needs owner review."
                    }
                    "$reasonText Attendance approval request has been sent to the owner."
                }
            } else {
                repository.requestMyAttendance(staffId)
                myRequests = repository.fetchMyAttendanceRequests()
                repository.currentOnlineAccountUserId()?.let { saveStaffAttendanceCache(it) }
            }
        } catch (e: Exception) {
            // A repeated GPS tap can reach the server after today's attendance
            // has already been inserted. Re-read the server record before showing
            // the raw database error to the staff member.
            val refreshedRecords = runCatching { repository.fetchMyRecords() }.getOrNull()
            val attendanceAlreadyMarked = refreshedRecords?.any {
                it.staffId == staffId && it.attendanceDate == today.toString()
            } == true

            if (attendanceAlreadyMarked) {
                myRecords = refreshedRecords.orEmpty()
                runCatching {
                    myRequests = repository.fetchMyAttendanceRequests()
                }
                repository.currentOnlineAccountUserId()?.let { userId ->
                    runCatching { saveStaffAttendanceCache(userId) }
                }
                error = null
                info = "Attendance already marked for today."
            } else {
                error = e.message ?: "Unable to mark attendance or send approval request."
            }
        } finally {
            busy = false
        }
    }

    fun startStaffAttendance(staffId: String) {
        scope.launch { markAttendanceForStaff(staffId) }
    }

    LaunchedEffect(Unit) { loadStaffAttendance() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Staff Attendance") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { scope.launch { loadStaffAttendance() } },
                        enabled = !busy
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh attendance"
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (busy) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalArrangement = Arrangement.Center
                    ) { CircularProgressIndicator() }
                }
            }

            error?.let { message ->
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFF2B8B5))
                    ) {
                        Text(
                            text = message,
                            modifier = Modifier.padding(14.dp),
                            color = Color(0xFFB42318)
                        )
                    }
                }
            }

            info?.let { message ->
                item {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFEAF7EE)),
                        border = BorderStroke(1.dp, Color(0xFFB7E4C7))
                    ) {
                        Text(
                            text = message,
                            modifier = Modifier.padding(14.dp),
                            color = Color(0xFF16703A)
                        )
                    }
                }
            }

            items(myStaff, key = { "staff-attendance-${it.id}" }) { staff ->
                val workplaceOwner = myWorkplaceOwners[staff.workplaceId]
                val staffRecords = myRecords.filter { it.staffId == staff.id }
                val recordsInMonth = staffRecords.filter {
                    YearMonth.from(LocalDate.parse(it.attendanceDate)) == selectedMonth
                }
                val selectedDateString = selectedDate.toString()
                val selectedDateRecord = staffRecords.firstOrNull {
                    it.attendanceDate == selectedDateString
                }
                val selectedDateMarked = selectedDateRecord != null
                val todayMarked = staffRecords.any { it.attendanceDate == today.toString() }
                val selectedDateRequest = myRequests
                    .filter { it.staffId == staff.id && it.attendanceDate == selectedDateString }
                    .maxByOrNull { it.requestedAt }
                val selectedRequestPending = selectedDateRequest?.status == "pending"
                val selectedRequestRejected = selectedDateRequest?.status == "rejected"

                // Staff can submit a request; only the owner can create final attendance.
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    border = BorderStroke(1.dp, Color(0xFFE5E7EB))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                staff.displayName,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF202124)
                            )
                            Text(
                                staff.email,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF667085)
                            )
                        }

                        workplaceOwner?.let { owner ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "Workplace: ${owner.ownerName.ifBlank { "Workplace owner" }}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF344054)
                                )
                                Text(
                                    owner.ownerEmail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF667085)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                selectedDate.format(DateTimeFormatter.ofPattern("dd MMM yyyy")),
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF202124)
                            )
                            val selectedStatus = when {
                                selectedDate.isAfter(today) -> "Future date"
                                selectedDateMarked && selectedDateRecord?.status.equals("present", true) -> "Present"
                                selectedDateMarked -> "Absent"
                                selectedRequestPending -> "Approval pending"
                                selectedRequestRejected -> "Request rejected"
                                else -> "Not marked"
                            }
                            Text(
                                selectedStatus,
                                color = when (selectedStatus) {
                                    "Present" -> Color(0xFF16803D)
                                    "Absent" -> Color(0xFFB42318)
                                    "Approval pending" -> Color(0xFFB54708)
                                    "Request rejected" -> Color(0xFFB42318)
                                    else -> Color(0xFF667085)
                                },
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        when {
                            selectedDate.isAfter(today) -> {
                                // Future dates can be viewed but not marked by staff.
                            }
                            selectedDateMarked -> {
                                if (selectedDate == today) {
                                    OutlinedButton(
                                        onClick = {},
                                        enabled = false,
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("Already Marked") }
                                }
                            }
                            selectedDate == today && selectedRequestPending -> {
                                OutlinedButton(
                                    onClick = {},
                                    enabled = false,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Awaiting Owner Approval") }
                            }
                            selectedDate == today -> {
                                if (myVerificationModes[staff.id] == "gps_auto") {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = "Mark Attendance by GPS",
                                            style = MaterialTheme.typography.titleSmall
                                        )

                                        Text(
                                            text = myWorkplaceOwners[staff.workplaceId]
                                                ?.attendanceRadiusM
                                                ?.let { "Allowed range: ${it} m" }
                                                ?: "Allowed range: Not available",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF667085)
                                        )
                                    }

                                    LocationButton(
                                        textType = LocationButtonTextType.UsePreciseLocation,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(56.dp),
                                        onPermissionResult = { granted ->
                                            // Submit even when access is denied so the owner receives
                                            // an explicit approval request with the denial reason.
                                            scope.launch { markAttendanceForStaff(staff.id) }
                                        }
                                    )
                                } else {
                                    Button(
                                        onClick = { startStaffAttendance(staff.id) },
                                        enabled = !busy && !todayMarked,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("Mark Attendance")
                                    }
                                }
                                if (selectedRequestRejected) {
                                    Text(
                                        "Your previous request was rejected. Tap Mark Attendance to send a new request.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFB42318)
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    "No record",
                                    color = Color(0xFF667085),
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "No attendance status has been recorded for this date.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF667085)
                                )
                            }
                        }

                        Text(
                            "Present this month: ${recordsInMonth.count { it.status.equals("present", true) }} day(s)",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF667085)
                        )
                    }
                }

                // Calendar replaces the old Attendance History list.
                Spacer(Modifier.height(16.dp))
                StaffAttendanceCalendarCard(
                    selectedMonth = selectedMonth,
                    selectedDate = selectedDate,
                    records = staffRecords,
                    today = today,
                    onDateSelected = { date ->
                        selectedDate = date
                        selectedMonth = YearMonth.from(date)
                    },
                    onMonthChanged = { month ->
                        selectedMonth = month
                        selectedDate = if (month.atEndOfMonth().isAfter(today)) {
                            today
                        } else {
                            month.atEndOfMonth()
                        }
                    }
                )
            }

            item { Spacer(Modifier.height(18.dp)) }
        }
    }

}

@Composable
private fun StaffAttendanceCalendarCard(
    selectedMonth: YearMonth,
    selectedDate: LocalDate,
    records: List<AttendanceRecord>,
    today: LocalDate,
    onDateSelected: (LocalDate) -> Unit,
    onMonthChanged: (YearMonth) -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE5E7EB))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = { onMonthChanged(selectedMonth.minusMonths(1)) }) {
                    Text("‹")
                }
                Text(
                    selectedMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy")),
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF202124)
                )
                TextButton(
                    onClick = { onMonthChanged(selectedMonth.plusMonths(1)) },
                    enabled = selectedMonth < YearMonth.from(today)
                ) { Text("›") }
            }
            AttendanceMonthGrid(
                selectedMonth = selectedMonth,
                selectedDate = selectedDate,
                records = records,
                allowFutureSelection = false,
                today = today,
                onDateSelected = onDateSelected
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AttendanceCalendarLegend(Color(0xFFDDF4E4), Color(0xFF16803D), "Present")
                AttendanceCalendarLegend(Color(0xFFFCE4E4), Color(0xFFB42318), "Absent")
            }
        }
    }
}

@Composable
private fun AttendanceMonthGrid(
    selectedMonth: YearMonth,
    selectedDate: LocalDate,
    records: List<AttendanceRecord>,
    allowFutureSelection: Boolean,
    today: LocalDate = LocalDate.now(ZoneId.of("Asia/Kolkata")),
    onDateSelected: (LocalDate) -> Unit
) {
    val statusByDate = remember(records) {
        records.associate { it.attendanceDate to it.status.lowercase() }
    }
    val leadingBlanks = selectedMonth.atDay(1).dayOfWeek.value - 1
    val calendarCells: List<LocalDate?> = buildList {
        repeat(leadingBlanks) { add(null) }
        for (day in 1..selectedMonth.lengthOfMonth()) add(selectedMonth.atDay(day))
    }

    Row(modifier = Modifier.fillMaxWidth()) {
        listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { day ->
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    day,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF667085),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }

    calendarCells.chunked(7).forEach { week ->
        Row(modifier = Modifier.fillMaxWidth()) {
            week.forEach { date ->
                Box(
                    modifier = Modifier.weight(1f).aspectRatio(1f),
                    contentAlignment = Alignment.Center
                ) {
                    if (date == null) {
                        Spacer(Modifier.size(34.dp))
                    } else {
                        val status = statusByDate[date.toString()]
                        val cellColor = when (status) {
                            "present" -> Color(0xFFDDF4E4)
                            "absent" -> Color(0xFFFCE4E4)
                            else -> Color(0xFFF2F4F7)
                        }
                        val textColor = when (status) {
                            "present" -> Color(0xFF16803D)
                            "absent" -> Color(0xFFB42318)
                            else -> Color(0xFF667085)
                        }
                        Surface(
                            modifier = Modifier
                                .size(34.dp)
                                .clickable(enabled = allowFutureSelection || !date.isAfter(today)) {
                                    onDateSelected(date)
                                },
                            shape = CircleShape,
                            color = cellColor,
                            border = if (date == selectedDate) {
                                BorderStroke(2.dp, Color(0xFF3448C5))
                            } else null
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    date.dayOfMonth.toString(),
                                    color = textColor,
                                    fontWeight = if (date == selectedDate || date == today) {
                                        FontWeight.Bold
                                    } else FontWeight.Medium,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
            }
            repeat(7 - week.size) {
                Spacer(Modifier.weight(1f).aspectRatio(1f))
            }
        }
    }
}

@Composable
private fun AttendanceCalendarLegend(
    background: Color,
    foreground: Color,
    label: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            modifier = Modifier.size(12.dp),
            shape = CircleShape,
            color = background
        ) {}
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = foreground,
            fontWeight = FontWeight.SemiBold
        )
    }
}

