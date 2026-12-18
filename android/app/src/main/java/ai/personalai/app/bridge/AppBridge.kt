package ai.personalai.app.bridge

import android.webkit.JavascriptInterface
import ai.personalai.app.MainActivity
import ai.personalai.app.util.Pending
import org.json.JSONObject

/**
 * JS ⇄ native bridge. Web code calls:
 *
 *   NativeBridge.call("method", "{\"arg\":1}", "req-7");
 *
 * and receives the reply via `window.__nativeResult("req-7", {…})`.
 * Events (speech partials, TTS state) arrive via `window.__nativeEvent({…})`.
 */
class AppBridge(private val activity: MainActivity) {

    @JavascriptInterface
    fun call(method: String, argsJson: String, requestId: String) {
        val args = try {
            JSONObject(argsJson)
        } catch (e: Exception) {
            JSONObject()
        }
        activity.runOnUiThread {
            // Register the reply channel first so even immediate completions
            // round-trip through the same path.
            Pending.put(requestId) { json -> activity.emitResult(requestId, json) }
            try {
                activity.dispatch(method, args, requestId)
            } catch (e: Exception) {
                Pending.fail(requestId, e.message ?: "native error")
            }
        }
    }
}
