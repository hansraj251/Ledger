package com.ledger.app.cloudgroup

import android.util.Log
import com.google.firebase.messaging.FirebaseMessaging
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object FcmTokenRepository {
    private const val TAG = "FcmTokenRepository"

    suspend fun registerCurrentDevice() {
        try {
            val user = CloudSupabaseClient.client.auth.currentUserOrNull()
            if (user == null) {
                Log.d(TAG, "No Supabase user. Token registration skipped.")
                return
            }

            val token = FirebaseMessaging.getInstance().token.await()
            registerTokenForCurrentUser(token)
        } catch (error: Exception) {
            Log.e(TAG, "FCM token registration failed", error)
        }
    }

    suspend fun registerToken(token: String) {
        if (token.isBlank()) {
            Log.w(TAG, "Empty refreshed FCM token. Registration skipped.")
            return
        }

        try {
            val user = CloudSupabaseClient.client.auth.currentUserOrNull()
            if (user == null) {
                Log.d(TAG, "No Supabase user. Token refresh registration skipped.")
                return
            }

            registerTokenForCurrentUser(token)
        } catch (error: Exception) {
            Log.e(TAG, "FCM token refresh registration failed", error)
        }
    }

    private suspend fun registerTokenForCurrentUser(token: String) {
        CloudSupabaseClient.client.postgrest.rpc(
            "register_my_fcm_token",
            buildJsonObject {
                put("p_token", token)
                put("p_platform", "android")
            }
        )
        Log.i(TAG, "FCM token registered for authenticated user.")
    }

    /**
     * Deactivates only this installation's current Firebase token for the
     * currently authenticated account. Other devices remain registered.
     *
     * Call this before Supabase sign-out, while auth.uid() is still available.
     */
    suspend fun deactivateCurrentDevice() {
        try {
            val user = CloudSupabaseClient.client.auth.currentUserOrNull()
            if (user == null) {
                Log.d(TAG, "No Supabase user. FCM deactivation skipped.")
                return
            }

            val token = FirebaseMessaging.getInstance().token.await()
            if (token.isBlank()) {
                Log.w(TAG, "Empty FCM token. Deactivation skipped.")
                return
            }

            CloudSupabaseClient.client.postgrest.rpc(
                "deactivate_my_fcm_token",
                buildJsonObject {
                    put("p_token", token)
                }
            )
            Log.i(TAG, "Current device FCM token deactivated.")
        } catch (error: Exception) {
            // Do not block account sign-out if FCM cleanup is temporarily unavailable.
            Log.e(TAG, "Current device FCM token deactivation failed", error)
        }
    }
}
