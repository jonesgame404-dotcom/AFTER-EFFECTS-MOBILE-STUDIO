package app.tauri.plugin

import android.app.Activity
import android.webkit.WebView
import app.tauri.PermissionState

/** Host hooks the bridge provides to plugins: permission checks and requests. */
interface PluginHost {
    fun permissionState(alias: String): PermissionState
    fun requestPermission(alias: String, callback: (PermissionState) -> Unit)
}

/**
 * Base class for the ported OpenUltron plugins. Source-compatible with Tauri's Plugin: the
 * activity stays private (each plugin declares its own), and the permission helpers match.
 */
abstract class Plugin(private val hostActivity: Activity) {
    /** Set by the bridge before the plugin receives calls. */
    var host: PluginHost? = null

    protected fun getActivity(): Activity = hostActivity

    @Suppress("unused")
    fun getPermissionState(alias: String): PermissionState = host?.permissionState(alias) ?: PermissionState.PROMPT

    /**
     * Ask Android for the permission behind [alias]. [callback] names the @PermissionCallback
     * method on this plugin (often private), which is invoked with the same [invoke] once the
     * user answers, exactly like Tauri does.
     */
    fun requestPermissionForAlias(alias: String, invoke: Invoke, callback: String) {
        val h = host
        if (h == null) {
            invoke.reject("Permission request unavailable")
            return
        }
        h.requestPermission(alias) { state ->
            val method = findCallback(callback)
            if (method == null) {
                invoke.reject("Permission denied")
            } else {
                try {
                    method.isAccessible = true
                    method.invoke(this, invoke)
                } catch (e: Throwable) {
                    invoke.reject(e.cause?.message ?: "Permission denied")
                }
            }
        }
    }

    private fun findCallback(name: String): java.lang.reflect.Method? {
        var c: Class<*>? = javaClass
        while (c != null && c != Plugin::class.java) {
            c.declaredMethods.firstOrNull { it.name == name && it.parameterTypes.size == 1 && it.parameterTypes[0] == Invoke::class.java }
                ?.let { return it }
            c = c.superclass
        }
        return null
    }

    /** Tauri lifecycle hook: called once the WebView exists (VoicePlugin sets up TTS here). */
    open fun load(webView: WebView) {}
    open fun onDestroy() {}
}
