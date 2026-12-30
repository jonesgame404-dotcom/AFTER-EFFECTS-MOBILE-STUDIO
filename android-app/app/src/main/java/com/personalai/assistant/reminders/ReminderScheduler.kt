package com.personalai.assistant.reminders

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Calendar

/**
 * Reminders fire through AlarmManager, so they ring with the app closed and survive a reboot
 * (ReminderBootReceiver re-arms them). Android's Doze may delay inexact alarms by a few
 * minutes; exact alarms are used when Android allows it.
 */
object ReminderScheduler {
    const val CHANNEL_ID = "reminders"
    private const val REQ_BASE = 42000

    fun schedule(context: Context, r: Reminder) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(context, r.id, r.title)
        am.cancel(pi)
        if (!r.enabled) return
        val at = nextFire(r, System.currentTimeMillis())
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (_: SecurityException) {
            // Exact alarms need a permission on Android 12+: fall back to an inexact alarm.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun cancel(context: Context, id: String, title: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pending(context, id, title))
    }

    fun scheduleAll(context: Context, list: List<Reminder>) {
        for (r in list) schedule(context, r)
    }

    private fun pending(context: Context, id: String, title: String): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = "com.personalai.assistant.REMINDER"
            putExtra("id", id)
            putExtra("title", title)
        }
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags = flags or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, (REQ_BASE + id.hashCode()), intent, flags)
    }

    /** Next time this reminder fires, given the repeat rule. */
    fun nextFire(r: Reminder, now: Long): Long {
        if (r.at > now) return r.at
        if (r.repeat.isEmpty()) return r.at
        val cal = Calendar.getInstance().apply { timeInMillis = r.at }
        val target = Calendar.getInstance().apply { timeInMillis = now }
        when (r.repeat) {
            "daily" -> {
                // Keep the original hour/minute; move to the next future day.
                val h = cal.get(Calendar.HOUR_OF_DAY)
                val m = cal.get(Calendar.MINUTE)
                target.set(Calendar.HOUR_OF_DAY, h)
                target.set(Calendar.MINUTE, m)
                target.set(Calendar.SECOND, 0)
                target.set(Calendar.MILLISECOND, 0)
                if (target.timeInMillis <= now) target.add(Calendar.DAY_OF_YEAR, 1)
                return target.timeInMillis
            }
            "weekdays" -> {
                val h = cal.get(Calendar.HOUR_OF_DAY)
                val m = cal.get(Calendar.MINUTE)
                target.set(Calendar.HOUR_OF_DAY, h)
                target.set(Calendar.MINUTE, m)
                target.set(Calendar.SECOND, 0)
                target.set(Calendar.MILLISECOND, 0)
                if (target.timeInMillis <= now) target.add(Calendar.DAY_OF_YEAR, 1)
                while (target.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || target.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) {
                    target.add(Calendar.DAY_OF_YEAR, 1)
                }
                return target.timeInMillis
            }
            "weekly" -> {
                val h = cal.get(Calendar.HOUR_OF_DAY)
                val m = cal.get(Calendar.MINUTE)
                target.set(Calendar.HOUR_OF_DAY, h)
                target.set(Calendar.MINUTE, m)
                target.set(Calendar.SECOND, 0)
                target.set(Calendar.MILLISECOND, 0)
                if (target.timeInMillis <= now) target.add(Calendar.DAY_OF_YEAR, 7)
                return target.timeInMillis
            }
            else -> return r.at
        }
    }

    fun notifyNow(context: Context, r: Reminder) {
        ensureChannel(context)
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags = flags or PendingIntent.FLAG_IMMUTABLE
        val pi = PendingIntent.getActivity(context, 0, open, flags)
        val text = if (r.note.isNotBlank()) r.note else "It's time."
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(r.title.ifBlank { "Reminder" })
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(r.id.hashCode(), n)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted: nothing to do.
        }
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(CHANNEL_ID, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders you set in the assistant"
            }
            nm.createNotificationChannel(ch)
        }
    }
}

/** Fires when a reminder is due. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val store = ReminderStore(context)
        val reminder = store.all().firstOrNull { it.id == id }
        val title = reminder?.title ?: intent.getStringExtra("title") ?: "Reminder"
        if (reminder != null && !reminder.enabled) return
        ReminderScheduler.notifyNow(context, reminder ?: Reminder(id, title, System.currentTimeMillis(), "", true))
        if (reminder != null && reminder.repeat.isNotEmpty()) {
            // Re-arm for the next occurrence of a repeating reminder.
            val next = ReminderScheduler.nextFire(reminder.copy(at = System.currentTimeMillis()), System.currentTimeMillis())
            store.upsert(reminder.copy(at = next))
            ReminderScheduler.schedule(context, reminder.copy(at = next))
        }
    }
}

/** Re-arms every enabled reminder after a reboot or app update. */
class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = ReminderStore(context)
        ReminderScheduler.scheduleAll(context, store.all().filter { it.enabled })
    }
}
