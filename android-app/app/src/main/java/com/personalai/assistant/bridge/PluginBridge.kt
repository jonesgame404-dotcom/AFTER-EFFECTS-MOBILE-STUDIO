package com.personalai.assistant.bridge

import android.app.Activity
import android.content.pm.PackageManager
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import app.tauri.PermissionState
import app.tauri.annotation.Command
import app.tauri.plugin.Channel
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import app.tauri.plugin.PluginHost
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Native half of the Tauri-compatible IPC bridge.
 *
 * The web app (the real OpenUltron HUD) calls `window.__TAURI_INTERNALS__.invoke(cmd, args)`.
 * The injected JS shim (`assets/tauri-shim.js`) forwards every call here with a request id, so
 * several plugin calls can be in flight at once (speak, listen, Gemma streaming, vault reads...).
 * We route `plugin:<name>|<command>` to the matching @Command method on the ported OpenUltron
 * plugin (VoicePlugin, BrainPlugin, CommandPlugin, PilotPlugin, NoticePlugin, UpdatePlugin) and
 * answer through `window.__airResolve(id, json)` / `window.__airReject(id, message)`.
 * Channel messages go to `window.__airRunCallback(channelId, {index, message})`.
 */
class PluginBridge(private val activity: Activity) : PluginHost {

    private val plugins = LinkedHashMap<String, Plugin>()
    private val channels = ConcurrentHashMap<Int, Long>() // channelId -> messages sent so far
    private val pendingPermission = ConcurrentHashMap<Int, ChildLet>()
    private var permissionRequestCode = 6001

    @Volatile
    private var webView: WebView? = null

    private class ChildLet(val alias: String, val callback: (PermissionState) -> Unit)

    // ------------------------------------------------------------- lifecycle

    fun attachWebView(view: WebView) {
        webView = view
        Channel.commsSink = { channelId, message -> sendChannel(channelId, message.toString()) }
    }

    /** Deliver one message to a JS Channel, keeping Tauri's per-channel message index. */
    private fun sendChannel(channelId: Int, messageJson: String) {
        val idx = channels.merge(channelId, 1L) { old, _ -> old + 1L } ?: 1L
        post("window.__airRunCallback && window.__airRunCallback($channelId, {index:${idx - 1}, message:$messageJson})")
    }

    /** Register a plugin instance under its Tauri name (e.g. "ultronvoice"). */
    fun register(name: String, plugin: Plugin) {
        plugin.host = this
        plugins[name] = plugin
    }

    fun loadAll() {
        val wv = webView ?: return
        for (p in plugins.values) {
            try {
                p.load(wv)
            } catch (e: Throwable) {
                Log.w(TAG, "plugin load failed for ${p.javaClass.simpleName}", e)
            }
        }
    }

    fun destroyAll() {
        for (p in plugins.values) {
            try {
                p.onDestroy()
            } catch (e: Throwable) {
                Log.w(TAG, "plugin destroy failed for ${p.javaClass.simpleName}", e)
            }
        }
    }

    fun isRegistered(name: String): Boolean = plugins.containsKey(name)

    /** The live plugin instance registered under a name, if any. */
    fun plugin(name: String): Plugin? = plugins[name]

    // ------------------------------------------------------- JS entry points

    /** Called from JS: `AndroidBridge.invoke(requestId, cmd, argsJson)`. */
    @JavascriptInterface
    fun invoke(requestId: Int, cmd: String, argsJson: String?) {
        val args = try {
            if (argsJson.isNullOrBlank()) JSONObject() else JSONObject(argsJson)
        } catch (_: Exception) {
            JSONObject()
        }
        // Tauri runs plugin commands on the main thread; so do we. The JS bridge calls us on its
        // own "JavaBridge" thread, and plugins use TextToSpeech, SpeechRecognizer, the audio
        // service and UI intents, which all expect the main looper.
        activity.runOnUiThread {
            try {
                dispatch(requestId, cmd, args)
            } catch (e: Throwable) {
                Log.w(TAG, "dispatch $cmd failed", e)
                reject(requestId, e.message ?: "failed")
            }
        }
    }

    @JavascriptInterface
    fun pluginNames(): String = JSONArray(plugins.keys.toList()).toString()

    // -------------------------------------------------------------- dispatch

    private fun dispatch(requestId: Int, cmd: String, args: JSONObject) {
        if (!cmd.startsWith("plugin:")) {
            handleCore(requestId, cmd, args)
            return
        }
        val rest = cmd.substring("plugin:".length)
        val bar = rest.indexOf('|')
        if (bar < 0) {
            reject(requestId, "bad command")
            return
        }
        val pluginName = rest.substring(0, bar)
        val command = rest.substring(bar + 1)
        val plugin = plugins[pluginName]
        if (plugin == null) {
            handleUnported(requestId, pluginName, command, args)
            return
        }
        val method = findCommand(plugin, command)
        if (method == null) {
            reject(requestId, "no such command: $pluginName|$command")
            return
        }
        val invoke = Invoke(command, args) { ok, payload, error ->
            if (ok) resolve(requestId, payload) else reject(requestId, error ?: "failed")
        }
        try {
            method.isAccessible = true
            if (method.parameterCount == 1 && method.parameterTypes[0] == Invoke::class.java) method.invoke(plugin, invoke)
            else method.invoke(plugin)
        } catch (e: Throwable) {
            val cause = e.cause ?: e
            Log.w(TAG, "command $pluginName|$command failed", cause)
            reject(requestId, cause.message ?: "failed")
        }
    }

    private fun findCommand(plugin: Plugin, command: String): java.lang.reflect.Method? {
        val camel = toCamel(command)
        return plugin.javaClass.methods.firstOrNull { m ->
            m.isAnnotationPresent(Command::class.java) && (m.name == command || m.name == camel)
        }
    }

    private fun toCamel(s: String): String {
        if (!s.contains('_')) return s
        val sb = StringBuilder()
        var upper = false
        for (c in s) {
            if (c == '_') upper = true else {
                sb.append(if (upper) c.uppercaseChar() else c)
                upper = false
            }
        }
        return sb.toString()
    }

    /** Core Tauri commands the frontend may call that are not plugin commands. */
    private fun handleCore(requestId: Int, cmd: String, args: JSONObject) {
        when (cmd) {
            "get_api_base" -> resolveRaw(requestId, "null")
            "get_setup_status" -> resolveRaw(requestId, """{"needs_setup":false,"backend_running":false}""")
            "get_cloud_key_status" -> resolveRaw(requestId, "[]")
            "get_inference_source" -> resolveRaw(requestId, "null")
            "get_overlay_conversation" -> resolveRaw(requestId, "\"[]\"")
            else -> reject(requestId, "not supported on this phone")
        }
    }

    private fun handleUnported(requestId: Int, plugin: String, command: String, args: JSONObject) {
        when {
            plugin == "app" && (command == "register_listener" || command == "registerListener") -> {
                if (args.optString("event") == "back-button") backChannelId = channelIdOf(args.opt("handler"))
                resolveRaw(requestId, "null")
            }
            plugin == "app" && command == "remove_listener" -> {
                if (channelIdOf(args.opt("channelId")) == backChannelId) backChannelId = -1
                resolveRaw(requestId, "null")
            }
            plugin == "app" -> resolveRaw(requestId, "null")
            plugin == "event" && command == "listen" -> resolveRaw(requestId, "\"${System.nanoTime()}\"")
            plugin == "event" -> resolveRaw(requestId, "null")
            else -> reject(requestId, "unknown plugin $plugin")
        }
    }

    @Volatile
    private var backChannelId: Int = -1

    /** Called by the Activity when Android's back button is pressed. True when the page handled it. */
    fun onBackPressed(): Boolean {
        val id = backChannelId
        if (id < 0) return false
        sendChannel(id, """{"canGoBack":false}""")
        return true
    }

    private fun channelIdOf(v: Any?): Int = when (v) {
        null -> -1
        is Number -> v.toInt()
        is String -> v.removePrefix("__CHANNEL__:").toIntOrNull() ?: -1
        is JSONArray -> if (v.length() > 0) v.opt(0).toString().toIntOrNull() ?: -1 else -1
        is JSONObject -> v.optInt("id", -1)
        else -> -1
    }

    // ----------------------------------------------------------- permissions

    private val aliasToPermission = HashMap<String, Array<String>>()

    fun declarePermission(alias: String, permissions: Array<String>) {
        aliasToPermission[alias] = permissions
    }

    private fun stateOf(alias: String): PermissionState {
        val perms = aliasToPermission[alias] ?: return PermissionState.GRANTED
        val granted = perms.all { ContextCompat.checkSelfPermission(activity, it) == PackageManager.PERMISSION_GRANTED }
        if (granted) return PermissionState.GRANTED
        val asked = perms.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
        return if (asked) PermissionState.DENIED else PermissionState.PROMPT
    }

    override fun permissionState(alias: String): PermissionState = stateOf(alias)

    override fun requestPermission(alias: String, callback: (PermissionState) -> Unit) {
        val perms = aliasToPermission[alias]
        if (perms == null || stateOf(alias) == PermissionState.GRANTED) {
            callback(PermissionState.GRANTED)
            return
        }
        val code = permissionRequestCode++
        pendingPermission[code] = ChildLet(alias, callback)
        ActivityCompat.requestPermissions(activity, perms, code)
    }

    /** Forwarded from MainActivity.onRequestPermissionsResult. */
    fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray) {
        val entry = pendingPermission.remove(requestCode) ?: return
        val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        entry.callback(if (granted) PermissionState.GRANTED else PermissionState.DENIED)
    }

    // --------------------------------------------------------------- replies

    private fun resolve(requestId: Int, payload: JSObject?) {
        resolveRaw(requestId, payload?.toJSON()?.toString() ?: "null")
    }

    /** Values are sent as a JSON string literal so any payload round-trips exactly. */
    private fun resolveRaw(requestId: Int, json: String) {
        post("window.__airResolve && window.__airResolve($requestId, ${quote(json)})")
    }

    private fun reject(requestId: Int, message: String) {
        post("window.__airReject && window.__airReject($requestId, ${quote(message)})")
    }

    private fun post(js: String) {
        val wv = webView ?: return
        wv.post {
            try {
                wv.evaluateJavascript(js, null)
            } catch (e: Throwable) {
                Log.w(TAG, "evaluateJavascript failed", e)
            }
        }
    }

    private fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\u2028' -> sb.append("\\u2028")
                '\u2029' -> sb.append("\\u2029")
                else -> if (c.code < 0x20) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append("\"")
        return sb.toString()
    }

    companion object {
        private const val TAG = "AirBridge"
    }
}
