package com.ledger.app.cloudgroup

import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.builtin.IDToken
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

data class CloudAuthenticatedUser(
    val userId: String,
    val email: String
)

/**
 * Stores only the last successfully authenticated account identity for display.
 * This snapshot must never be used to authorize Ledger Online requests.
 */
object CloudAccountSnapshot {
    private const val PREFS_NAME = "ledger_online_account_snapshot"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_EMAIL = "email"

    fun read(context: Context): CloudAuthenticatedUser? {
        val preferences = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val userId = preferences.getString(KEY_USER_ID, null)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val email = preferences.getString(KEY_EMAIL, null)
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return CloudAuthenticatedUser(userId = userId, email = email)
    }

    fun save(context: Context, user: CloudAuthenticatedUser) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_USER_ID, user.userId)
            .putString(KEY_EMAIL, user.email)
            .apply()
    }

    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }
}

class CloudAuthManager(
    private val context: Context
) {
    companion object {
        private const val TAG = "CloudAuthManager"
        private const val WEB_GOOGLE_CLIENT_ID =
            "629226729228-lq42j5k9dp0a4jgvo13rsdtui93dohep.apps.googleusercontent.com"
    }

    private val supabase = CloudSupabaseClient.client
    private val cloudGroupRemote = CloudSupabaseRemoteDataSource(supabase)

    private suspend fun claimPendingMembershipsSafely() {
        try {
            val claimedCount = cloudGroupRemote.claimPendingMemberships()
            Log.i(TAG, "Pending cloud group memberships claimed: $claimedCount")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Could not claim pending cloud group memberships", error)
        }
    }
    private val credentialManager = CredentialManager.create(context)

    suspend fun signInWithGoogle(): CloudAuthenticatedUser {
        Log.i(TAG, "STEP 1: Google sign-in started")

        val rawNonce = UUID.randomUUID().toString()
        val hashedNonce = MessageDigest
            .getInstance("SHA-256")
            .digest(rawNonce.toByteArray())
            .joinToString("") { byte -> "%02x".format(byte) }

        val googleOption = GetSignInWithGoogleOption.Builder(
            WEB_GOOGLE_CLIENT_ID
        )
            .setNonce(hashedNonce)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleOption)
            .build()

        Log.i(TAG, "STEP 2: Requesting Google credential")

        val result = credentialManager.getCredential(
            context = context,
            request = request
        )

        Log.i(TAG, "STEP 3: Google credential received")

        val credential = GoogleIdTokenCredential.createFrom(
            result.credential.data
        )

        Log.i(TAG, "STEP 4: Google ID token parsed; starting Supabase authentication")

        try {
            supabase.auth.signInWith(IDToken) {
                idToken = credential.idToken
                provider = Google
                nonce = rawNonce
            }
            Log.i(TAG, "STEP 5: Supabase authentication request completed")
        } catch (error: Exception) {
            Log.e(TAG, "STEP 5 FAILED: Supabase authentication error", error)
            throw error
        }

        val user = supabase.auth.currentUserOrNull()
            ?: error("Supabase login succeeded but user session was not found.")

        val email = user.email
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: error("Authenticated Google account did not provide an email.")

        Log.i(TAG, "STEP 6: Authenticated user session found")

        val displayName = credential.displayName
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        if (displayName != null) {
            try {
                val updatedCount =
                    cloudGroupRemote.syncMyCloudProfileName(displayName)

                Log.i(
                    TAG,
                    "Google display name synced. Owner records updated: $updatedCount"
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Could not sync Google display name", error)
            }
        } else {
            Log.w(TAG, "Google credential did not provide a display name")
        }

        claimPendingMembershipsSafely()
        FcmTokenRepository.registerCurrentDevice()

        val authenticatedUser = CloudAuthenticatedUser(
            userId = user.id,
            email = email
        )
        CloudAccountSnapshot.save(context, authenticatedUser)
        CloudOnlineSession.setUser(authenticatedUser)
        return authenticatedUser
    }

    suspend fun restoreSession(
        expectedUserId: String? = null
    ): CloudAuthenticatedUser? {
        Log.i(TAG, "Loading persisted Supabase session")
        supabase.auth.loadFromStorage()

        val restoredUser = currentUser()

        if (expectedUserId != null && restoredUser?.userId != expectedUserId) {
            Log.w(TAG, "Restored session did not match the previously connected account")
            return null
        }

        if (restoredUser != null) {
            CloudAccountSnapshot.save(context, restoredUser)
            claimPendingMembershipsSafely()
            FcmTokenRepository.registerCurrentDevice()
        }

        return restoredUser
    }

    fun currentUser(): CloudAuthenticatedUser? {
        val user = supabase.auth.currentUserOrNull() ?: return null
        val email = user.email
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: return null

        return CloudAuthenticatedUser(
            userId = user.id,
            email = email
        )
    }

    suspend fun signOut() {
        try {
            FcmTokenRepository.deactivateCurrentDevice()
            supabase.auth.signOut()
        } finally {
            // This method is called only for an explicit user sign-out.
            CloudAccountSnapshot.clear(context)
            CloudOnlineSession.setUser(null)
        }
    }
}

/**
 * One app-wide Ledger Online session state.
 *
 * Initial restoration is single-flight and runs once per process. Screens observe
 * this state instead of independently restoring the same Supabase session.
 */
object CloudOnlineSession {
    private val restoreMutex = kotlinx.coroutines.sync.Mutex()
    private val _user = kotlinx.coroutines.flow.MutableStateFlow<CloudAuthenticatedUser?>(null)
    val user: kotlinx.coroutines.flow.StateFlow<CloudAuthenticatedUser?> = _user
    private val _savedUser = kotlinx.coroutines.flow.MutableStateFlow<CloudAuthenticatedUser?>(null)
    val savedUser: kotlinx.coroutines.flow.StateFlow<CloudAuthenticatedUser?> = _savedUser
    private val _checking = kotlinx.coroutines.flow.MutableStateFlow(false)
    val checking: kotlinx.coroutines.flow.StateFlow<Boolean> = _checking
    private val _initialized = kotlinx.coroutines.flow.MutableStateFlow(false)
    val initialized: kotlinx.coroutines.flow.StateFlow<Boolean> = _initialized

    fun setUser(value: CloudAuthenticatedUser?) {
        _user.value = value
        _savedUser.value = value
    }

    suspend fun initialize(context: android.content.Context) {
        if (_initialized.value) return

        restoreMutex.lock()
        try {
            if (_initialized.value) return

            _checking.value = true
            // Load the last-known display identity before attempting network/session restore.
            _savedUser.value = CloudAccountSnapshot.read(context.applicationContext)
            val manager = CloudAuthManager(context.applicationContext)
            var completed = false

            try {
                val restored = manager.restoreSession()
                // Never replace a known account identity with null merely because
                // restoration has not produced a user yet.
                if (restored != null) {
                    _user.value = restored
                    _savedUser.value = restored
                } else {
                    manager.currentUser()?.let {
                        _user.value = it
                        _savedUser.value = it
                    }
                }
                completed = true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                manager.currentUser()?.let {
                    _user.value = it
                    _savedUser.value = it
                }
                android.util.Log.w(
                    "CloudOnlineSession",
                    "Initial session restore failed; retaining last known identity",
                    error
                )
                completed = true
            } finally {
                if (completed) _initialized.value = true
                _checking.value = false
            }
        } finally {
            restoreMutex.unlock()
        }
    }

    /**
     * Wait until the one app-wide startup restoration has completed.
     * Repositories must not independently reload/rotate the stored refresh token.
     */
    suspend fun awaitInitialized() {
        if (_initialized.value) return
        _initialized.first { it }
    }

    suspend fun recoverIfDisconnected(context: android.content.Context) {
        awaitInitialized()

        val expectedAccount = CloudAccountSnapshot.read(context.applicationContext)
            ?: return

        val manager = CloudAuthManager(context.applicationContext)

        restoreMutex.lock()
        try {
            val current = manager.currentUser()
            if (current != null) {
                _user.value = current
                _savedUser.value = current
                return
            }

            val latestSaved = CloudAccountSnapshot.read(context.applicationContext)
                ?: return

            if (latestSaved.userId != expectedAccount.userId) return

            _checking.value = true
            try {
                val restored = manager.restoreSession(expectedAccount.userId)

                if (restored != null) {
                    _user.value = restored
                    _savedUser.value = restored
                    android.util.Log.i(
                        "CloudOnlineSession",
                        "Ledger Online session automatically restored on foreground"
                    )
                } else {
                    _user.value = null
                    _savedUser.value = expectedAccount
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _user.value = null
                _savedUser.value = expectedAccount
                android.util.Log.w(
                    "CloudOnlineSession",
                    "Automatic foreground session recovery failed",
                    error
                )
            } finally {
                _checking.value = false
            }
        } finally {
            restoreMutex.unlock()
        }
    }

    suspend fun revalidate(context: android.content.Context): CloudAuthenticatedUser? {
        awaitInitialized()

        // Read the in-memory authenticated session only. Supabase Auth performs
        // refresh-token rotation automatically; do not reload storage on resume.
        val current = CloudAuthManager(context.applicationContext).currentUser()
        if (current != null) {
            _user.value = current
            _savedUser.value = current
        }
        // A missing in-memory user during a transient state must not erase the
        // last-known account identity shown in the UI. API calls still require
        // currentUserOrNull() and therefore cannot use this cached display state.
        return current ?: _user.value
    }
}
