package com.ledger.app.attendance

import com.ledger.app.cloudgroup.CloudSupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class AttendanceStaffRecord(
    val id: String,
    @SerialName("workplace_id") val workplaceId: String,
    @SerialName("local_staff_id") val localStaffId: Long? = null,
    @SerialName("display_name") val displayName: String,
    val email: String,
    @SerialName("email_normalized") val emailNormalized: String,
    @SerialName("auth_user_id") val authUserId: String? = null,
    @SerialName("link_status") val linkStatus: String,
    @SerialName("is_active") val isActive: Boolean,
    @SerialName("linked_at") val linkedAt: String? = null,
    @SerialName("approval_status") val approvalStatus: String = "pending"
)

@Serializable
data class AttendanceWorkplaceRecord(
    val id: String,
    @SerialName("owner_id") val ownerId: String,
    @SerialName("attendance_verification_mode") val verificationMode: String = "owner_approval",
    @SerialName("gps_latitude") val gpsLatitude: Double? = null,
    @SerialName("gps_longitude") val gpsLongitude: Double? = null,
    @SerialName("attendance_radius_m") val attendanceRadiusM: Int = 200,
    @SerialName("gps_auto_approval_until") val gpsAutoApprovalUntil: String = "10:00:00"
)

@Serializable
data class AttendanceWorkplaceOwnerDetails(
    @SerialName("workplace_id") val workplaceId: String,
    @SerialName("owner_user_id") val ownerUserId: String,
    @SerialName("owner_name") val ownerName: String,
    @SerialName("owner_email") val ownerEmail: String,
    @SerialName("attendance_radius_m") val attendanceRadiusM: Int? = null
)

@Serializable
data class AttendanceInviteRecord(
    @SerialName("staff_id") val staffId: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("owner_name") val ownerName: String,
    @SerialName("owner_email") val ownerEmail: String,
    @SerialName("created_at") val createdAt: String
)

@Serializable
data class AttendanceRecord(
    val id: String,
    @SerialName("staff_id") val staffId: String,
    @SerialName("attendance_date") val attendanceDate: String,
    @SerialName("marked_by_user_id") val markedByUserId: String,
    @SerialName("marked_at") val markedAt: String,
    val status: String = "present"
)

@Serializable
data class AttendanceMarkRequest(
    val id: String,
    @SerialName("staff_id") val staffId: String,
    @SerialName("attendance_date") val attendanceDate: String,
    @SerialName("requested_by_user_id") val requestedByUserId: String,
    @SerialName("requested_at") val requestedAt: String,
    val status: String,
    @SerialName("reviewed_by_user_id") val reviewedByUserId: String? = null,
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    @SerialName("location_latitude") val locationLatitude: Double? = null,
    @SerialName("location_longitude") val locationLongitude: Double? = null,
    @SerialName("location_accuracy_m") val locationAccuracyM: Double? = null,
    @SerialName("location_distance_m") val locationDistanceM: Double? = null,
    @SerialName("location_radius_m") val locationRadiusM: Int? = null,
    @SerialName("location_reason") val locationReason: String? = null
)

@Serializable
data class GpsAttendanceResult(
    val result: String,
    @SerialName("request_id") val requestId: String? = null,
    @SerialName("attendance_date") val attendanceDate: String,
    @SerialName("distance_m") val distanceM: Double? = null,
    @SerialName("radius_m") val radiusM: Int? = null,
    @SerialName("accuracy_m") val accuracyM: Double? = null,
    val reason: String? = null
)

/**
 * All attendance operations use the same authenticated Supabase session as
 * Ledger Online / Online Groups. There is no separate attendance login/session.
 */
class AttendanceRepository {
    private val onlineClient = CloudSupabaseClient.client

    suspend fun currentOnlineAccountEmail(): String? =
        onlineClient.auth.currentUserOrNull()?.email

    suspend fun currentOnlineAccountUserId(): String? =
        onlineClient.auth.currentUserOrNull()?.id

    suspend fun ownerSignedIn(): Boolean =
        onlineClient.auth.currentUserOrNull() != null

    /**
     * A signed-in account is an owner only when it owns an attendance workplace.
     * Checking attendance_staff would be incorrect because a staff member can
     * also read their own accepted staff row.
     */
    suspend fun hasOwnerAttendanceAccess(): Boolean {
        if (onlineClient.auth.currentUserOrNull() == null) return false
        return onlineClient.from("attendance_workplaces")
            .select()
            .decodeList<AttendanceWorkplaceRecord>()
            .isNotEmpty()
    }

    suspend fun fetchOwnerWorkplace(): AttendanceWorkplaceRecord? {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        return onlineClient.from("attendance_workplaces")
            .select()
            .decodeList<AttendanceWorkplaceRecord>()
            .firstOrNull()
    }

    suspend fun setOwnerAttendanceVerificationMode(mode: String) {
        require(mode in setOf("owner_approval", "gps_auto"))
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        onlineClient.postgrest.rpc(
            "set_owner_attendance_verification_mode",
            buildJsonObject { put("p_mode", mode) }
        ).decodeAs<Int>().also {
            check(it == 1) { "Attendance verification setting could not be saved." }
        }
    }

    suspend fun setOwnerGpsAutoApprovalUntil(time: String) {
        require(Regex("^(?:[01]\\d|2[0-3]):[0-5]\\d$").matches(time)) {
            "Select a valid auto-approval cutoff time."
        }
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        onlineClient.postgrest.rpc(
            "set_owner_gps_auto_approval_until",
            buildJsonObject { put("p_time", time) }
        ).decodeAs<Int>().also {
            check(it == 1) { "GPS auto-approval time could not be saved." }
        }
    }

    suspend fun setOwnerGpsSettings(
        latitude: Double,
        longitude: Double,
        radiusMeters: Int
    ) {
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0) {
            "Invalid workplace GPS coordinates."
        }
        require(radiusMeters in 50..300) { "Attendance radius must be between 50 and 300 metres." }
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        onlineClient.postgrest.rpc(
            "set_owner_gps_settings",
            buildJsonObject {
                put("p_latitude", latitude)
                put("p_longitude", longitude)
                put("p_radius_m", radiusMeters)
            }
        ).decodeAs<Int>().also {
            check(it == 1) { "Workplace GPS settings could not be saved." }
        }
    }

    suspend fun submitMyGpsAttendance(
        staffId: String,
        latitude: Double?,
        longitude: Double?,
        accuracyMeters: Double?,
        locationStatus: String,
        isMockLocation: Boolean
    ): GpsAttendanceResult {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Staff is not signed in."
        }
        val args = buildJsonObject {
            put("p_staff_id", staffId)
            put("p_latitude", latitude?.let { kotlinx.serialization.json.JsonPrimitive(it) }
                ?: kotlinx.serialization.json.JsonNull)
            put("p_longitude", longitude?.let { kotlinx.serialization.json.JsonPrimitive(it) }
                ?: kotlinx.serialization.json.JsonNull)
            put("p_accuracy_m", accuracyMeters?.let { kotlinx.serialization.json.JsonPrimitive(it) }
                ?: kotlinx.serialization.json.JsonNull)
            put("p_location_status", locationStatus)
            put("p_is_mock", isMockLocation)
        }
        return onlineClient.postgrest.rpc("submit_my_gps_attendance", args)
            .decodeList<GpsAttendanceResult>()
            .firstOrNull()
            ?: error("GPS attendance result was not returned by the server.")
    }

    suspend fun fetchMyAttendanceVerificationMode(staffId: String): String {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Staff is not signed in."
        }
        return onlineClient.postgrest.rpc(
            "get_my_attendance_verification_mode",
            buildJsonObject { put("p_staff_id", staffId) }
        ).decodeAs<String>()
    }

    suspend fun fetchOwnerStaff(): List<AttendanceStaffRecord> {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        return onlineClient.from("attendance_staff")
            .select()
            .decodeList<AttendanceStaffRecord>()
    }

    /**
     * Owner Attendance Report excludes only staff whose registered email matches
     * the currently connected Ledger Online account. This filter is deliberately
     * NOT used by Staff Attendance or the Home card.
     */
    suspend fun fetchOwnerStaffForReport(): List<AttendanceStaffRecord> {
        val onlineAccountEmail = currentOnlineAccountEmail()
            ?.trim()
            ?.lowercase()
            .orEmpty()

        return fetchOwnerStaff().filterNot { staff ->
            val registeredEmail = staff.emailNormalized.ifBlank { staff.email }
                .trim()
                .lowercase()
            onlineAccountEmail.isNotBlank() && registeredEmail == onlineAccountEmail
        }
    }

    suspend fun fetchOwnerRecords(): List<AttendanceRecord> {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        return onlineClient.from("attendance_records")
            .select()
            .decodeList<AttendanceRecord>()
    }

    /**
     * Deletes only the cloud attendance registration and its attendance history.
     * The local Room staff record is intentionally not touched.
     */
    suspend fun deleteOwnerAttendanceStaff(staffId: String) {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        onlineClient.postgrest.rpc(
            "delete_owner_attendance_staff",
            buildJsonObject { put("p_staff_id", staffId) }
        ).decodeAs<Int>().also {
            check(it == 1) { "Online attendance staff record was not deleted." }
        }
    }

    suspend fun cancelOwnerAttendanceInvite(staffId: String) {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }

        onlineClient.postgrest.rpc(
            "cancel_owner_attendance_invite",
            buildJsonObject { put("p_staff_id", staffId) }
        ).decodeAs<Int>().also {
            check(it == 1) { "Pending attendance invitation was not cancelled." }
        }
    }

    suspend fun setOwnerAttendance(
        staffId: String,
        attendanceDate: String,
        status: String
    ): AttendanceRecord {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        require(status == "present" || status == "absent") {
            "Attendance status must be Present or Absent."
        }
        return onlineClient.postgrest
            .rpc(
                "set_owner_attendance",
                buildJsonObject {
                    put("p_staff_id", staffId)
                    put("p_attendance_date", attendanceDate)
                    put("p_status", status)
                }
            )
            .decodeList<AttendanceRecord>()
            .firstOrNull()
            ?: error("Updated attendance was not returned by the server.")
    }

    suspend fun clearOwnerAttendance(
        staffId: String,
        attendanceDate: String
    ): Int {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        return onlineClient.postgrest
            .rpc(
                "clear_owner_attendance",
                buildJsonObject {
                    put("p_staff_id", staffId)
                    put("p_attendance_date", attendanceDate)
                }
            )
            .decodeAs<Int>()
    }

    suspend fun claimStaffLinks(): Int {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Sign in with Google first."
        }
        // This RPC now only counts accepted links. Pending invitations must be
        // explicitly accepted by the staff member before account linking.
        return onlineClient.postgrest
            .rpc("claim_my_attendance_staff", buildJsonObject {})
            .decodeAs<Int>()
    }

    suspend fun fetchMyInvites(): List<AttendanceInviteRecord> {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Staff is not signed in."
        }
        return onlineClient.postgrest
            .rpc("get_my_attendance_invites", buildJsonObject {})
            .decodeList<AttendanceInviteRecord>()
    }

    suspend fun acceptMyInvite(staffId: String): Int {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Staff is not signed in."
        }
        return onlineClient.postgrest
            .rpc(
                "accept_my_attendance_invite",
                buildJsonObject { put("p_staff_id", staffId) }
            )
            .decodeAs<Int>()
    }

    suspend fun rejectMyInvite(staffId: String): Int {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Staff is not signed in."
        }
        return onlineClient.postgrest
            .rpc(
                "reject_my_attendance_invite",
                buildJsonObject { put("p_staff_id", staffId) }
            )
            .decodeAs<Int>()
    }

    /**
     * Accepted staff links used only to decide whether the Home card is available.
     * Do not apply the same-email report filter here: the card must remain visible
     * even when the current Ledger Online account matches the registered staff email.
     */
    suspend fun fetchMyStaffForHomeCard(): List<AttendanceStaffRecord> {
        val userId = onlineClient.auth.currentUserOrNull()?.id
            ?: error("Staff is not signed in.")

        return onlineClient.from("attendance_staff")
            .select()
            .decodeList<AttendanceStaffRecord>()
            .filter { staff ->
                staff.authUserId == userId &&
                    staff.isActive &&
                    staff.linkStatus == "linked" &&
                    staff.approvalStatus == "accepted"
            }
    }

    /**
     * Staff Attendance shows all accepted linked registrations for the signed-in
     * staff account. The owner-report email exclusion must never be applied here.
     */
    suspend fun fetchMyStaff(): List<AttendanceStaffRecord> =
        fetchMyStaffForHomeCard()


    /**
     * Returns the owner identity for each accepted staff workplace. The name is
     * taken from chat_get_linked_contacts(), so Chat Profile's saved contact name
     * has exactly the same precedence as it does on the Contacts page.
     */
    suspend fun fetchMyAttendanceWorkplaceOwners(): List<AttendanceWorkplaceOwnerDetails> {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Staff is not signed in."
        }
        return onlineClient.postgrest
            .rpc("get_my_attendance_workplace_owners", buildJsonObject {})
            .decodeList<AttendanceWorkplaceOwnerDetails>()
    }

    suspend fun fetchMyRecords(): List<AttendanceRecord> {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Staff is not signed in."
        }
        return onlineClient.from("attendance_records")
            .select()
            .decodeList<AttendanceRecord>()
    }

    suspend fun fetchOwnerAttendanceRequests(): List<AttendanceMarkRequest> {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        return onlineClient.from("attendance_mark_requests")
            .select()
            .decodeList<AttendanceMarkRequest>()
            .filter { it.status == "pending" }
            .sortedByDescending { it.requestedAt }
    }

    suspend fun fetchMyAttendanceRequests(): List<AttendanceMarkRequest> {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Staff is not signed in."
        }
        return onlineClient.from("attendance_mark_requests")
            .select()
            .decodeList<AttendanceMarkRequest>()
            .sortedByDescending { it.requestedAt }
    }

    suspend fun requestMyAttendance(staffId: String): AttendanceMarkRequest {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Staff is not signed in."
        }
        return onlineClient.postgrest.rpc(
            "request_my_attendance",
            buildJsonObject { put("p_staff_id", staffId) }
        ).decodeList<AttendanceMarkRequest>().firstOrNull()
            ?: error("Attendance approval request was not returned by the server.")
    }

    suspend fun approveOwnerAttendanceRequest(requestId: String): AttendanceRecord {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        return onlineClient.postgrest.rpc(
            "approve_owner_attendance_request",
            buildJsonObject { put("p_request_id", requestId) }
        ).decodeList<AttendanceRecord>().firstOrNull()
            ?: error("Approved attendance record was not returned by the server.")
    }

    suspend fun rejectOwnerAttendanceRequest(requestId: String): Int {
        check(onlineClient.auth.currentUserOrNull() != null) {
            "Connect the owner Google account first."
        }
        return onlineClient.postgrest.rpc(
            "reject_owner_attendance_request",
            buildJsonObject { put("p_request_id", requestId) }
        ).decodeAs<Int>()
    }
}
