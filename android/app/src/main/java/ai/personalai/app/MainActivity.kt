package ai.personalai.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import ai.personalai.app.bridge.AppBridge
import ai.personalai.app.engine.ActionEngine
import ai.personalai.app.engine.ActionExecutor
import ai.personalai.app.media.MediaOps
import ai.personalai.app.services.NotificationReader
import ai.personalai.app.services.ScreenControlService
import ai.personalai.app.util.Pending
import ai.personalai.app.voice.NativeSpeech
import ai.personalai.app.voice.NativeTts
import org.json.JSONArray
import org.json.JSONObject

/**
 * Native host for the Personal AI web app.
 *
 * - WebView loads the server UI (existing design preserved)
 * - [AppBridge] exposes real device capabilities to web JS
 * - [ActionExecutor] runs voice/text commands against Android APIs
 * - Runtime permissions are requested lazily, per action, via
 *   Activity Result APIs — never all at startup
 */
class MainActivity : AppCompatActivity() {

    lateinit var webView: WebView
        private set
    lateinit var mediaOps: MediaOps
        private set
    lateinit var executor: ActionExecutor
        private set
    lateinit var speech: NativeSpeech
        private set
    lateinit var tts: NativeTts
        private set

    private var pendingPermissionCb: ((Boolean) -> Unit)? = null
    private var webPermissionRequest: PermissionRequest? = null
    private var pageHadError = false

    // ------------------------------------------------------------------
    // Activity Result launchers (registered before STARTED)
    // ------------------------------------------------------------------

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            markAsked(currentPermission ?: "")
            val cb = pendingPermissionCb
            pendingPermissionCb = null
            cb?.invoke(granted)
        }

    private var currentPermission: String? = null

    private val permissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { map ->
            val cb = pendingPermissionCb
            pendingPermissionCb = null
            cb?.invoke(map.values.any { it })
        }

    private val cameraLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            mediaOps.onCameraResult(result.resultCode == RESULT_OK)
        }

    private val videoLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            mediaOps.onCameraResult(result.resultCode == RESULT_OK)
        }

    private val photoPickerLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uris = mutableListOf<Uri>()
            val data = result.data
            if (result.resultCode == RESULT_OK && data != null) {
                data.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
                }
                data.data?.let { if (uris.isEmpty()) uris.add(it) }
            }
            mediaOps.onPhotoPicked(uris)
        }

    private val treeLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            mediaOps.onTreePicked(result.data?.data, result.resultCode == RESULT_OK)
        }

    private val docLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            mediaOps.onDocPicked(result.data?.data, result.resultCode == RESULT_OK)
        }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        setContentView(webView)

        mediaOps = MediaOps(this)
        executor = ActionExecutor(this)
        speech = NativeSpeech(this)
        tts = NativeTts(this)

        setupWebView()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })

        val savedUrl = prefs().getString(KEY_URL, null)
        if (savedUrl.isNullOrBlank()) {
            showServerDialog(firstRun = true)
        } else {
            webView.loadUrl(savedUrl)
        }
    }

    override fun onPause() {
        super.onPause()
        // Stop listening while backgrounded — saves battery, avoids the OS
        // killing background mic access anyway.
        speech.stop()
    }

    override fun onDestroy() {
        speech.destroy()
        tts.shutdown()
        super.onDestroy()
    }

    private fun prefs() = getSharedPreferences("config", MODE_PRIVATE)

    // ------------------------------------------------------------------
    // WebView setup
    // ------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val s = webView.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.allowFileAccess = false
        s.allowContentAccess = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.cacheMode = WebSettings.LOAD_DEFAULT

        webView.addJavascriptInterface(AppBridge(this), "NativeBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean = false // keep everything inside the app

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                pageHadError = false
                setOfflineBanner(false)
                super.onPageStarted(view, url, favicon)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: android.webkit.WebResourceError?,
            ) {
                if (request?.isForMainFrame == true) {
                    pageHadError = true
                    setOfflineBanner(true)
                }
                super.onReceivedError(view, request, error)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!pageHadError) setOfflineBanner(false)
                super.onPageFinished(view, url)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val wanted = request.resources.toList()
                    val need = when {
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE in wanted ->
                            Manifest.permission.RECORD_AUDIO
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE in wanted ->
                            Manifest.permission.CAMERA
                        else -> null
                    }
                    if (need == null) {
                        request.deny()
                        return@runOnUiThread
                    }
                    if (ContextCompat.checkSelfPermission(this@MainActivity, need) ==
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        request.grant(request.resources)
                        return@runOnUiThread
                    }
                    // First: satisfy the runtime permission ourselves…
                    webPermissionRequest = request
                    requestPermission(need) { granted ->
                        // …then answer the WebView's pending request.
                        val pending = webPermissionRequest
                        webPermissionRequest = null
                        if (granted) pending?.grant(pending.resources) else pending?.deny()
                    }
                }
            }
        }
    }

    private fun setOfflineBanner(show: Boolean) {
        val js = """
            (function(){
              var id='__native_offline_banner';
              var el=document.getElementById(id);
              if (${if (show) "true" else "false"}) {
                if(!el){
                  el=document.createElement('div');
                  el.id=id;
                  el.textContent='⚠ Server unreachable — tap to retry';
                  el.style.cssText='position:fixed;top:0;left:0;right:0;z-index:2147483647;'+
                    'background:#b91c1c;color:#fff;padding:12px 16px;font:15px system-ui,sans-serif;'+
                    'text-align:center;cursor:pointer';
                  el.onclick=function(){location.reload();};
                  document.documentElement.appendChild(el);
                }
              } else if(el){ el.remove(); }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    // ------------------------------------------------------------------
    // Server URL dialog (first run + ⚙)
    // ------------------------------------------------------------------

    fun showServerDialog(firstRun: Boolean) {
        val input = EditText(this).apply {
            hint = getString(R.string.server_url_hint)
            setText(prefs().getString(KEY_URL, "http://10.0.2.2:8000"))
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setSelection(text.length)
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = android.widget.FrameLayout(this).apply {
            addView(input)
            setPadding(pad, pad / 2, pad, 0)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.server_url_title)
            .setMessage("Emulator: http://10.0.2.2:8000 · Phone on same Wi‑Fi: http://YOUR-PC-IP:8000 · Public: https://your-host")
            .setView(container)
            .setCancelable(!firstRun)
            .setPositiveButton(R.string.connect) { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) {
                    prefs().edit().putString(KEY_URL, url).apply()
                    pageHadError = false
                    webView.loadUrl(url)
                } else if (firstRun) {
                    webView.loadUrl("http://10.0.2.2:8000")
                }
            }
            .setNegativeButton(R.string.cancel) { _, _ ->
                if (firstRun) webView.loadUrl("http://10.0.2.2:8000")
            }
            .show()
    }

    // ------------------------------------------------------------------
    // Permissions (Activity Result APIs, requested lazily)
    // ------------------------------------------------------------------

    fun requestPermission(permission: String, cb: (Boolean) -> Unit) {
        runOnUiThread {
            if (ContextCompat.checkSelfPermission(this, permission) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                cb(true)
                return@runOnUiThread
            }
            if (pendingPermissionCb != null) {
                cb(false) // a request is already in flight
                return@runOnUiThread
            }
            currentPermission = permission
            pendingPermissionCb = cb
            try {
                permissionLauncher.launch(permission)
            } catch (e: Exception) {
                pendingPermissionCb = null
                cb(false)
            }
        }
    }

    fun requestPermissions(permissions: Array<String>, cb: (Boolean) -> Unit) {
        runOnUiThread {
            val missing = permissions.filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) {
                cb(true)
                return@runOnUiThread
            }
            if (pendingPermissionCb != null) {
                cb(false)
                return@runOnUiThread
            }
            pendingPermissionCb = cb
            try {
                permissionsLauncher.launch(missing.toTypedArray())
            } catch (e: Exception) {
                pendingPermissionCb = null
                cb(false)
            }
        }
    }

    private fun askedKey(permission: String) = "asked:$permission"

    private fun markAsked(permission: String) {
        if (permission.isNotEmpty()) {
            prefs().edit().putBoolean(askedKey(permission), true).apply()
        }
    }

    /** True if the system would show a permission dialog again. */
    fun canAskAgain(permission: String): Boolean {
        val askedBefore = prefs().getBoolean(askedKey(permission), false)
        return if (!askedBefore) true
        else shouldShowRequestPermissionRationale(permission)
    }

    // ------------------------------------------------------------------
    // Confirmation dialog for sensitive actions
    // ------------------------------------------------------------------

    fun confirmAction(title: String, message: String, cb: (Boolean) -> Unit) {
        runOnUiThread {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok) { _, _ -> cb(true) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> cb(false) }
                .setCancelable(true)
                .show()
        }
    }

    // ------------------------------------------------------------------
    // Native launchers used by MediaOps
    // ------------------------------------------------------------------

    fun launchCamera(front: Boolean, uri: Uri) {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .putExtra("android.intent.extras.CAMERA_FACING", if (front) 1 else 0)
            .putExtra("android.intent.extras.CAMERA_FRONT", front) // legacy extra
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (front) intent.putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 0)
        cameraLauncher.launch(intent)
    }

    fun launchVideo(front: Boolean, uri: Uri) {
        val intent = Intent(MediaStore.ACTION_VIDEO_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .putExtra("android.intent.extras.CAMERA_FACING", if (front) 1 else 0)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        videoLauncher.launch(intent)
    }

    fun launchPhotoPicker() {
        val intent = if (Build.VERSION.SDK_INT >= 33) {
            // Official Android Photo Picker — no permission required.
            Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 4)
            }
        } else {
            Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }
        try {
            photoPickerLauncher.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "No photo picker available", Toast.LENGTH_SHORT).show()
            mediaOps.onPhotoPicked(emptyList())
        }
    }

    fun launchTreePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        try {
            treeLauncher.launch(intent)
        } catch (e: Exception) {
            mediaOps.onTreePicked(null, false)
        }
    }

    fun launchDocPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            docLauncher.launch(intent)
        } catch (e: Exception) {
            mediaOps.onDocPicked(null, false)
        }
    }

    // ------------------------------------------------------------------
    // JS ⇄ native plumbing
    // ------------------------------------------------------------------

    fun emitResult(requestId: String, json: JSONObject) {
        runOnUiThread {
            val payload = JSONObject.quote(json.toString())
                .replace("\u2028", "\\u2028")
                .replace("\u2029", "\\u2029")
            webView.evaluateJavascript(
                "window.__nativeResult&&window.__nativeResult('$requestId',$payload);",
                null,
            )
        }
    }

    fun emitEvent(obj: JSONObject) {
        runOnUiThread {
            val payload = JSONObject.quote(obj.toString())
                .replace("\u2028", "\\u2028")
                .replace("\u2029", "\\u2029")
            webView.evaluateJavascript(
                "window.__nativeEvent&&window.__nativeEvent($payload);",
                null,
            )
        }
    }

    // ------------------------------------------------------------------
    // Bridge dispatch
    // ------------------------------------------------------------------

    fun dispatch(method: String, args: JSONObject, requestId: String) {
        when (method) {
            // ---- AI action engine -------------------------------------
            "handleCommand" -> {
                val text = args.optString("text")
                val action = ActionEngine.parse(text)
                if (action == null) {
                    Pending.complete(
                        requestId,
                        JSONObject().put("handled", false),
                    )
                } else {
                    executor.execute(action, requestId)
                }
            }

            // ---- app / device queries ---------------------------------
            "listApps" -> executor.execute(
                ai.personalai.app.engine.DeviceAction.SearchApps(""), requestId,
            )
            "searchApps" -> executor.execute(
                ai.personalai.app.engine.DeviceAction.SearchApps(args.optString("query")),
                requestId,
            )
            "getBattery" -> executor.execute(
                ai.personalai.app.engine.DeviceAction.BatteryStatus, requestId,
            )
            "getNetwork" -> executor.execute(
                ai.personalai.app.engine.DeviceAction.NetworkStatus, requestId,
            )
            "getLocation" -> executor.execute(
                ai.personalai.app.engine.DeviceAction.GetLocation, requestId,
            )
            "readNotifications" -> executor.execute(
                ai.personalai.app.engine.DeviceAction.ReadNotifications, requestId,
            )
            "a11yAction" -> executor.execute(
                ai.personalai.app.engine.DeviceAction.A11yGlobal(args.optString("action")),
                requestId,
            )

            // ---- status / settings ------------------------------------
            "appInfo" -> Pending.complete(
                requestId,
                JSONObject()
                    .put("version", BuildConfigCompat.VERSION_NAME)
                    .put("sdk", Build.VERSION.SDK_INT)
                    .put("package", packageName),
            )
            "notificationAccess" -> Pending.complete(
                requestId,
                JSONObject().put("enabled", NotificationReader.isEnabled(this)),
            )
            "openNotificationAccess" -> {
                val ok = try {
                    startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                    true
                } catch (e: Exception) {
                    false
                }
                Pending.complete(requestId, JSONObject().put("ok", ok))
            }
            "openAccessibility" -> {
                val ok = try {
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    true
                } catch (e: Exception) {
                    false
                }
                Pending.complete(requestId, JSONObject().put("ok", ok))
            }
            "a11yStatus" -> Pending.complete(
                requestId,
                JSONObject().put("connected", ScreenControlService.instance != null),
            )
            "a11yContext" -> Pending.complete(
                requestId,
                JSONObject().put("package", ScreenControlService.instance?.currentPackage()),
            )
            "openAppSettings" -> {
                executor.openAppSettingsPage()
                Pending.complete(requestId, JSONObject().put("ok", true))
            }
            "serverSettings" -> {
                Pending.complete(requestId, JSONObject().put("ok", true))
                showServerDialog(firstRun = false)
            }

            // ---- voice ------------------------------------------------
            "voiceSupport" -> Pending.complete(requestId, speech.support())
            "startVoice" -> {
                speech.start(
                    args.optString("lang", "en-IN"),
                    args.optBoolean("wake", false),
                )
                Pending.complete(requestId, JSONObject().put("ok", true))
            }
            "stopVoice" -> {
                speech.stop()
                Pending.complete(requestId, JSONObject().put("ok", true))
            }
            "speak" -> tts.speak(
                args.optString("text"),
                args.optString("lang", "en-IN"),
                requestId,
            )
            "stopSpeak" -> {
                tts.stop()
                Pending.complete(requestId, JSONObject().put("ok", true))
            }

            // ---- media ------------------------------------------------
            "pickPhotos" -> mediaOps.pickPhotos { uris ->
                val images = JSONArray(mediaOps.dataUrlsFrom(uris, args.optInt("max", 4)))
                val json = JSONObject().put("images", images)
                if (images.length() == 0) json.put("message", "No photos selected.")
                Pending.complete(requestId, json)
            }
            "takePhoto" -> requestPermission(Manifest.permission.CAMERA) { granted ->
                if (!granted) {
                    val json = JSONObject()
                        .put("ok", false)
                        .put("message", "Camera permission denied.")
                    if (!canAskAgain(Manifest.permission.CAMERA)) {
                        json.put("needsSettings", "app")
                    }
                    Pending.complete(requestId, json)
                } else {
                    mediaOps.takePhoto(args.optBoolean("front", false)) { ok, dataUrl, message ->
                        val json = JSONObject().put("ok", ok).put("message", message)
                        if (ok && dataUrl != null) {
                            json.put("images", JSONArray(listOf(dataUrl)))
                        }
                        Pending.complete(requestId, json)
                    }
                }
            }
            "searchMedia" -> {
                val perm = if (Build.VERSION.SDK_INT >= 33) {
                    Manifest.permission.READ_MEDIA_IMAGES
                } else {
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }
                requestPermission(perm) { granted ->
                    if (!granted) {
                        val json = JSONObject()
                            .put("ok", false)
                            .put("message", "Photos permission denied.")
                        if (!canAskAgain(perm)) json.put("needsSettings", "app")
                        Pending.complete(requestId, json)
                    } else {
                        val results = JSONArray(mediaOps.searchMedia(args.optString("query")))
                        Pending.complete(
                            requestId,
                            JSONObject().put("ok", true).put("results", results),
                        )
                    }
                }
            }
            "mediaToChat" -> {
                val dataUrl = mediaOps.mediaToChat(args.optString("uri"))
                if (dataUrl == null) {
                    Pending.fail(requestId, "couldn't read image")
                } else {
                    Pending.complete(requestId, JSONObject().put("dataUrl", dataUrl))
                }
            }
            "openInGallery" -> {
                val ok = mediaOps.openInGallery(args.optString("uri"))
                Pending.complete(
                    requestId,
                    JSONObject().put("ok", ok)
                        .put("message", if (ok) "" else "Couldn't open that image."),
                )
            }
            "shareDataUrl" -> executor.shareDataUrl(args.optString("dataUrl"), requestId)
            "shareUri" -> executor.shareUri(args.optString("uri"), requestId)
            "shareText" -> executor.shareText(args.optString("text"), requestId)

            // ---- Storage Access Framework -----------------------------
            "pickFolder" -> mediaOps.pickFolder { uri ->
                Pending.complete(
                    requestId,
                    JSONObject().put("uri", uri?.toString() ?: ""),
                )
            }
            "listFolder" -> {
                val entries = JSONArray(mediaOps.listFolder(args.optString("uri")))
                Pending.complete(requestId, JSONObject().put("entries", entries))
            }
            "pickDocument" -> mediaOps.pickDocument { uri ->
                if (uri == null) {
                    Pending.complete(requestId, JSONObject().put("ok", false))
                } else {
                    val info = mediaOps.readFile(uri.toString())
                    val json = (info ?: JSONObject()).put("ok", info != null)
                    Pending.complete(requestId, json)
                }
            }
            "readFile" -> {
                val info = mediaOps.readFile(args.optString("uri"))
                if (info == null) Pending.fail(requestId, "couldn't read file")
                else Pending.complete(requestId, info)
            }

            // ---- misc -------------------------------------------------
            "toast" -> {
                Toast.makeText(this, args.optString("text"), Toast.LENGTH_SHORT).show()
                Pending.complete(requestId, JSONObject().put("ok", true))
            }

            else -> Pending.fail(requestId, "Unknown method: $method")
        }
    }

    companion object {
        private const val KEY_URL = "server_url"
    }
}

/** versionName without needing a generated BuildConfig (disabled by default). */
private object BuildConfigCompat {
    const val VERSION_NAME = "1.1.0"
}
