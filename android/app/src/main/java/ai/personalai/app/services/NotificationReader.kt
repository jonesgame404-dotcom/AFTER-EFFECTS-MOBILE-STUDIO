package ai.personalai.app.services

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject

/**
 * Reads notifications ONLY while the user has explicitly granted
 * notification-access in system settings (Android requires that opt-in;
 * we never enable it silently). Newest first, capped at 50 entries.
 */
class NotificationReader : NotificationListenerService() {

    companion object {
        @Volatile
        private var instance: NotificationReader? = null

        private val recent = ArrayDeque<JSONObject>()

        fun isEnabled(context: Context): Boolean = try {
            NotificationManagerCompat.getEnabledListenerPackages(context)
                .contains(context.packageName)
        } catch (e: Exception) {
            false
        }

        fun latest(context: Context, n: Int): List<JSONObject> {
            if (!isEnabled(context)) return emptyList()
            synchronized(recent) { return recent.takeLast(n).reversed() }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val entry = JSONObject()
            .put("pkg", sbn.packageName ?: "")
            .put("title", title)
            .put("text", text.take(300))
            .put("time", sbn.postTime)
        synchronized(recent) {
            recent.addLast(entry)
            while (recent.size > 50) recent.removeFirst()
        }
    }
}
