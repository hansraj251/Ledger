package com.ledger.app.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ledger.app.R
import com.ledger.app.data.LedgerDatabaseProvider
import com.ledger.app.data.WriteNoteEntity
import com.ledger.app.data.WriteTaskEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar

object WriteReminderScheduler {
    const val NEVER = "Never"
    private const val CHANNEL = "write_reminders"
    private fun pending(context: Context, id: Long, type: String, title: String, repeat: String, at: Long, anchorAt: Long, flags: Int): PendingIntent {
        val intent = Intent(context, WriteReminderReceiver::class.java).apply {
            putExtra("id", id); putExtra("type", type); putExtra("title", title); putExtra("repeat", repeat); putExtra("scheduledAt", at); putExtra("anchorAt", anchorAt)
        }
        return PendingIntent.getBroadcast(context, (if (type == "note") 100000 else 200000) + id.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
    fun schedule(context: Context, id: Long, type: String, title: String, at: Long?, repeat: String, anchorAt: Long? = at) {
        cancel(context, id, type)
        if (at == null) return
        val now = System.currentTimeMillis()
        val anchor = anchorAt ?: at
        val scheduledAt = if (at > now) at else nextAfter(anchor, repeat, now) ?: return
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(context, id, type, title, repeat, scheduledAt, anchor, 0)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, scheduledAt, pi)
    }
    fun cancel(context: Context, id: Long, type: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(context, id, type, "", NEVER, 0L, 0L, 0)
        am.cancel(pi); pi.cancel()
    }
    fun next(at: Long, repeat: String): Long? = nextAfter(at, repeat, at)

    fun nextAfterForReceiver(anchorAt: Long, repeat: String, after: Long): Long? = nextAfter(anchorAt, repeat, after)

    private fun nextAfter(anchorAt: Long, repeat: String, after: Long): Long? {
        if (repeat == NEVER) return null
        val anchor = Calendar.getInstance().apply { timeInMillis = anchorAt }
        val candidate = Calendar.getInstance().apply { timeInMillis = anchorAt }
        var occurrence = 1
        while (occurrence < 100000) {
            candidate.timeInMillis = anchorAt
            when (repeat) {
                "Daily" -> candidate.add(Calendar.DAY_OF_YEAR, occurrence)
                "Weekly" -> candidate.add(Calendar.WEEK_OF_YEAR, occurrence)
                "Monthly" -> {
                    val targetMonth = Calendar.getInstance().apply {
                        timeInMillis = anchorAt
                        set(Calendar.DAY_OF_MONTH, 1)
                        add(Calendar.MONTH, occurrence)
                    }
                    val maxDay = targetMonth.getActualMaximum(Calendar.DAY_OF_MONTH)
                    targetMonth.set(Calendar.DAY_OF_MONTH, minOf(anchor.get(Calendar.DAY_OF_MONTH), maxDay))
                    targetMonth.set(Calendar.HOUR_OF_DAY, anchor.get(Calendar.HOUR_OF_DAY))
                    targetMonth.set(Calendar.MINUTE, anchor.get(Calendar.MINUTE))
                    targetMonth.set(Calendar.SECOND, anchor.get(Calendar.SECOND))
                    targetMonth.set(Calendar.MILLISECOND, anchor.get(Calendar.MILLISECOND))
                    candidate.timeInMillis = targetMonth.timeInMillis
                }
                "Yearly" -> {
                    val targetYear = anchor.get(Calendar.YEAR) + occurrence
                    candidate.set(Calendar.YEAR, targetYear)
                    val maxDay = candidate.getActualMaximum(Calendar.DAY_OF_MONTH)
                    candidate.set(Calendar.DAY_OF_MONTH, minOf(anchor.get(Calendar.DAY_OF_MONTH), maxDay))
                }
                else -> return null
            }
            if (candidate.timeInMillis > after) return candidate.timeInMillis
            occurrence++
        }
        return null
    }
    fun rescheduleAll(context: Context) {
        CoroutineScope(Dispatchers.IO).launch {
            val db = LedgerDatabaseProvider.get(context)
            db.writeNoteDao().reminders().forEach { n -> schedule(context, n.id, "note", n.title, n.reminderAt, n.repeatRule) }
            db.writeTaskDao().reminders().forEach { t -> schedule(context, t.id, "task", t.title, t.reminderAt, t.repeatRule) }
        }
    }
}

class WriteReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1L)
        val type = intent.getStringExtra("type") ?: "note"
        val title = intent.getStringExtra("title") ?: "Reminder"
        val repeat = intent.getStringExtra("repeat") ?: "Never"
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel("write_reminders", "Notes & Tasks", NotificationManager.IMPORTANCE_DEFAULT))
        val notification = NotificationCompat.Builder(context, "write_reminders")
            .setSmallIcon(R.mipmap.ic_launcher).setContentTitle(if (type == "task") "Task reminder" else "Note reminder")
            .setContentText(title.ifBlank { "You have a reminder" }).setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(context).notify((if (type == "note") 100000 else 200000) + id.toInt(), notification) }
        val scheduledAt = intent.getLongExtra("scheduledAt", 0L).takeIf { it > 0 } ?: System.currentTimeMillis()
        val anchorAt = intent.getLongExtra("anchorAt", scheduledAt).takeIf { it > 0 } ?: scheduledAt
        val nextAt = WriteReminderScheduler.nextAfterForReceiver(anchorAt, repeat, scheduledAt)
        if (nextAt != null) WriteReminderScheduler.schedule(context, id, type, title, nextAt, repeat, anchorAt)
    }
}

class WriteReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.MY_PACKAGE_REPLACED") {
            WriteReminderScheduler.rescheduleAll(context)
        }
    }
}
