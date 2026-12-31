package com.personalai.assistant.plugins

import android.app.Activity
import app.tauri.plugin.Plugin
import com.personalai.assistant.bridge.PluginBridge

/**
 * Registers the plugins added for MY PERSONAL AI ASSISTANT on top of the original OpenUltron
 * plugins (which keep their own behaviour and Tauri names). Each keeps the same @Command
 * contract so the web app calls them through the identical IPC path.
 */
class ExtendedPlugins(private val activity: Activity) {
    fun all(): List<Pair<String, Plugin>> = listOf(
        "airdevice" to DevicePlugin(activity),
        "airreminder" to ReminderPlugin(activity),
        "airmedia" to MediaPlugin(activity),
        "airfiles" to FilesPlugin(activity),
        "airmemory" to MemoryPlugin(activity),
        "airdiag" to DiagnosticsPlugin(activity),
        // AI web browser & website automation (real Chromium WebView + encrypted login vault)
        "airbrowser" to BrowserPlugin(activity),
    )
}
