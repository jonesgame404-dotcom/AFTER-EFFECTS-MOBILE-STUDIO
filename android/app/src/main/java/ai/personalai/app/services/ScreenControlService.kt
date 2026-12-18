package ai.personalai.app.services

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Optional screen control — runs ONLY after the user explicitly enables
 * "Personal AI screen control" under system Accessibility settings (that
 * opt-in is Android's own gate; we never enable ourselves). Provides
 * home / back / recents global actions and the foreground app name.
 */
class ScreenControlService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ScreenControlService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Passive: no event logging. Only explicit global actions are used.
    }

    override fun onInterrupt() {
        // Nothing to interrupt — we never perform continuous gestures.
    }

    fun performGlobal(action: String): Boolean = when (action) {
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        else -> false
    }

    fun currentPackage(): String? = try {
        rootInActiveWindow?.packageName?.toString()
    } catch (e: Exception) {
        null
    }
}
