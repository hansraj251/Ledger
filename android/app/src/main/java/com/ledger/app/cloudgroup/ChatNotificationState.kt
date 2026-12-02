package com.ledger.app.cloudgroup

import android.content.Context

/**
 * In-process state shared by the foreground UI and FirebaseMessagingService.
 * Volatile state deliberately resets if Android kills the app process, so a
 * stale conversation ID can never suppress a push after a process restart.
 */
object ChatNotificationState {
    @Volatile
    private var appForeground: Boolean = false

    @Volatile
    private var activeConversationId: String? = null

    fun setAppForeground(context: Context, foreground: Boolean) {
        appForeground = foreground
    }

    fun setActiveConversation(context: Context, conversationId: String?) {
        activeConversationId = conversationId?.takeIf { it.isNotBlank() }
    }

    fun shouldSuppress(context: Context, conversationId: String): Boolean {
        return conversationId.isNotBlank() &&
            appForeground &&
            activeConversationId == conversationId
    }
}
