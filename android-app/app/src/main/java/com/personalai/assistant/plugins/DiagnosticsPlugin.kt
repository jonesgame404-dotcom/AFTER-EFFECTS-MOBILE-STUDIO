package com.personalai.assistant.plugins

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.tauri.annotation.Command
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin

/**
 * About and diagnostics: app version, Android version, and which permissions are granted —
 * so the Privacy/permissions screen and the About screen can tell the user the truth.
 */
@TauriPlugin
class DiagnosticsPlugin(private val activity: Activity) : Plugin(activity) {

    @Command
    fun status(invoke: Invoke) {
        val out = JSObject()
        val pm = activity.packageManager
        out.put("version", runCatching { pm.getPackageInfo(activity.packageName, 0).versionName }.getOrNull() ?: "?")
        out.put("android", Build.VERSION.RELEASE)
        out.put("sdk", Build.VERSION.SDK_INT)
        out.put("model", Build.MODEL)
        out.put("manufacturer", Build.MANUFACTURER)
        val perms = JSObject()
        for ((key, perm) in CHECKS) {
            perms.put(key, pm.checkPermission(perm, activity.packageName) == PackageManager.PERMISSION_GRANTED)
        }
        out.put("permissions", perms)
        // Is an accessibility service (Pilot) switched on?
        val enabled = android.provider.Settings.Secure.getString(
            activity.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        out.put("accessibility", enabled.contains(activity.packageName))
        // Is the notification listener allowed?
        val listeners = android.provider.Settings.Secure.getString(
            activity.contentResolver, "enabled_notification_listeners"
        ).orEmpty()
        out.put("notifications", listeners.contains(activity.packageName))
        // Is a TTS engine available, and how many voices?
        out.put("tts", hasTts())
        invoke.resolve(out)
    }

    private fun hasTts(): Boolean {
        val intent = android.content.Intent(android.speech.tts.TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        return activity.packageManager.queryIntentServices(intent, 0).isNotEmpty()
    }

    companion object {
        private val CHECKS = linkedMapOf(
            "microphone" to android.Manifest.permission.RECORD_AUDIO,
            "camera" to android.Manifest.permission.CAMERA,
            "photos" to android.Manifest.permission.READ_MEDIA_IMAGES,
            "notifications" to "android.permission.POST_NOTIFICATIONS",
        )
    }
}
