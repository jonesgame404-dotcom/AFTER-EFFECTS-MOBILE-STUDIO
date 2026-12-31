package com.personalai.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import com.personalai.assistant.bridge.PluginBridge
import com.personalai.assistant.reminders.ReminderStore
import com.ultron.phone.BrainPlugin
import com.ultron.phone.CommandPlugin
import com.ultron.phone.NoticePlugin
import com.ultron.phone.PilotPlugin
import com.ultron.phone.UpdatePlugin
import com.ultron.phone.VoicePlugin
import java.io.File

/**
 * The app's only screen: a full-screen WebView showing the real OpenUltron HUD (built into
 * assets/www), wired to the original OpenUltron Android plugins through the Tauri-compatible
 * bridge. The holographic assistant, screens, voice and Pilot all live in that same web app.
 */
class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var bridge: PluginBridge
    private var mediaRequest: PermissionRequest? = null
    private var pendingCameraPermission: ((Boolean) -> Unit)? = null
    private var fileCallback: ValueCallback<Array<android.net.Uri>>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        webView.setBackgroundColor(Color.parseColor("#05070f"))
        setContentView(webView)

        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.userAgentString = settings.userAgentString + " PersonalAiAssistant/${BuildConfig.VERSION_NAME}"
        // The page is loaded from https://appassets.androidplatform.net (a secure origin), so the
        // microphone and camera (getUserMedia) work exactly as in a browser.
        settings.mediaPlaybackRequiresUserGesture = false

        bridge = PluginBridge(this)
        // The original OpenUltron plugins, registered under their Tauri names.
        bridge.declarePermission("microphone", arrayOf(Manifest.permission.RECORD_AUDIO))
        bridge.register("ultronvoice", VoicePlugin(this))
        bridge.register("ultronbrain", BrainPlugin(this))
        bridge.register("ultroncommand", CommandPlugin(this))
        bridge.register("ultronpilot", PilotPlugin(this))
        bridge.register("ultronnotice", NoticePlugin(this))
        bridge.register("ultronupdate", UpdatePlugin(this))
        // Chrome browser automation (v2.2.0): which browsers exist + search/login jobs on real Chrome.
        bridge.register("ultronchrome", com.ultron.phone.ChromePlugin(this))
        // Extra native helpers for the new screens (reminders, phone control, diagnostics).
        registerExtendedPlugins()

        webView.addJavascriptInterface(bridge, "AndroidBridge")
        // The bridge answers JS calls through this WebView (evaluateJavascript); without
        // attachWebView every reply was dropped and the page stayed blank forever.
        bridge.attachWebView(webView)
        // Tauri calls Plugin.load(webView) at startup: VoicePlugin creates its TextToSpeech
        // there, so without this "speak" rejected with "Speech engine not ready".
        bridge.loadAll()

        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain(ASSET_DOMAIN)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // Everything in the app is local (appassets) or an AI API/HTTPS fetch done in JS.
                // A real navigation away (a link the user tapped) opens in the browser.
                val url = request.url
                if (url.host == ASSET_DOMAIN) return false
                return try {
                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url))
                    true
                } catch (_: Exception) {
                    true
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                Log.i(TAG, "page finished: $url")
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                Log.e(TAG, "load error ${error.errorCode} ${error.description} for ${request.url}")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                Log.e(TAG, "HTTP ${error.statusCode} for ${request.url}")
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                val text = "JS ${msg.message()} (${msg.sourceId()}:${msg.lineNumber()})"
                if (msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR) Log.e(TAG, text) else Log.d(TAG, text)
                return true
            }

            // Camera/microphone for getUserMedia (camera vision, speech fallback).
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val wantsAudio = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                    val wantsVideo = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                    val need = ArrayList<String>()
                    if (wantsAudio && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                        need.add(Manifest.permission.RECORD_AUDIO)
                    if (wantsVideo && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                        need.add(Manifest.permission.CAMERA)
                    if (need.isEmpty()) {
                        request.grant(request.resources)
                    } else {
                        mediaRequest = request
                        pendingCameraPermission = { ok ->
                            if (ok) request.grant(request.resources) else request.deny()
                            mediaRequest = null
                            pendingCameraPermission = null
                        }
                        ActivityCompat.requestPermissions(this@MainActivity, need.toTypedArray(), REQ_MEDIA)
                    }
                }
            }

            /** Gallery/file picker for the web app (e.g. "ask about a photo from your gallery"). */
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<android.net.Uri>>,
                params: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    val intent = params.createIntent()
                    intent.addCategory(android.content.Intent.CATEGORY_OPENABLE)
                    startActivityForResult(intent, REQ_FILE)
                    true
                } catch (_: Exception) {
                    fileCallback = null
                    false
                }
            }
        }

        webView.loadUrl("https://$ASSET_DOMAIN/assets/www/index.html")

        // Lift the page above the keyboard, edge to edge.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { view, insets ->
            view.setPadding(0, 0, 0, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            insets
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val browser = (bridge.plugin("airbrowser") as? com.personalai.assistant.plugins.BrowserPlugin)
                if (browser?.handleBack() == true) return
                if (bridge.onBackPressed()) return
                if (webView.canGoBack()) {
                    webView.goBack()
                    return
                }
                moveTaskToBack(true)
            }
        })
    }

    private fun registerExtendedPlugins() {
        // These are compiled in android-app and provide the extra phone control, reminders,
        // memory, diagnostics and voice fine-tuning the original code did not have.
        val registry = com.personalai.assistant.plugins.ExtendedPlugins(this)
        for ((name, plugin) in registry.all()) bridge.register(name, plugin)
        // On-screen browser controls (Stop / Pause) reach the task runner in the page.
        com.personalai.assistant.plugins.BrowserBus.sink = { event ->
            webView.post {
                webView.evaluateJavascript(
                    "window.__airBrowserEvent && window.__airBrowserEvent(${org.json.JSONObject.quote(event)})", null
                )
            }
        }
        // Chrome job progress states (opening-chrome, searching, finding-site, …) reach the page.
        com.ultron.phone.ChromeBus.sink = { state ->
            webView.post {
                webView.evaluateJavascript(
                    "window.__airChromeState && window.__airChromeState(${org.json.JSONObject.quote(state)})", null
                )
            }
        }
    }

    @Deprecated("Activity result API would replace this; kept for the file chooser")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        if (requestCode == 4713) {
            val browser = bridge.plugin("airbrowser") as? com.personalai.assistant.plugins.BrowserPlugin
            browser?.onPickResult(if (resultCode == RESULT_OK) data?.data else null)
            return
        }
        if (requestCode == REQ_FILE) {
            val cb = fileCallback
            fileCallback = null
            cb?.onReceiveValue(
                if (resultCode == RESULT_OK && data != null && data.data != null) arrayOf(data.data!!) else null
            )
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MEDIA) {
            val ok = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            pendingCameraPermission?.invoke(ok)
            return
        }
        bridge.onRequestPermissionsResult(requestCode, grantResults)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        try {
            bridge.destroyAll()
        } catch (_: Throwable) {
        }
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "MainActivity"
        private const val ASSET_DOMAIN = "appassets.androidplatform.net"
        private const val REQ_MEDIA = 7101
        private const val REQ_FILE = 7102
    }
}
