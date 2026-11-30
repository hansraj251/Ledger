package com.ledger.app.backup

import android.content.Context

object BackupDestinationStore {
    const val PERSONAL_DRIVE = "personal_drive"
    const val LEDGER_ONLINE = "ledger_online"
    private const val PREFS = "ledger_backup_destination"
    private const val KEY = "selected_destination"

    fun get(context: Context): String = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY, PERSONAL_DRIVE) ?: PERSONAL_DRIVE

    fun set(context: Context, destination: String) {
        require(destination == PERSONAL_DRIVE || destination == LEDGER_ONLINE)
        check(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, destination).commit()) {
            "Backup destination could not be saved."
        }
    }
}
