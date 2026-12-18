package ai.personalai.app

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import ai.personalai.app.databinding.ActivityMainBinding
import ai.personalai.app.engine.ActionEngine
import ai.personalai.app.engine.ActionExecutor
import ai.personalai.app.media.MediaOps
import ai.personalai.app.net.Api
import ai.personalai.app.ui.ChatFragment
import ai.personalai.app.ui.Markdown
import ai.personalai.app.ui.MemoryFragment
import ai.personalai.app.ui.MessagesAdapter
import ai.personalai.app.ui.SkillsFragment
import ai.personalai.app.ui.SettingsFragment
import ai.personalai.app.ui.VoiceFragment
import ai.personalai.app.util.Pending
import ai.personalai.app.voice.NativeSpeech
import ai.personalai.app.voice.NativeTts
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Host activity for the fully native UI (no WebView anywhere).
 *
 * Owns the shared device layer (MediaOps, ActionExecutor, Speech, TTS),
 * permission / confirmation dialogs, the pickers the executor drives,
 * chat session persistence and the bottom navigation.
 *
 * The `requestPermission` / `canAskAgain` / `confirmAction` / `launch*` /
 * `emitEvent` members are the contract ActionExecutor, MediaOps,
 * NativeSpeech and NativeTts call into — keep their signatures stable.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MainActivity"
        private const val REQ_SHARED = "asked_"
        // Large data-URLs are not persisted across process death.
        private const val MAX_SAVED_IMAGE = 32 * 1024
    }

    lateinit var prefs: SharedPreferences
    lateinit var mediaOps: MediaOps
    lateinit var executor: ActionExecutor
    var speech: NativeSpeech? = null
    var tts: NativeTts? = null

    /** Shared chat session (chat + voice tabs answer in it). */
    var sessionId = ""

    /** Voice events from NativeSpeech / NativeTts (delivered on main). */
    var onNativeEvent: ((JSONObject) -> Unit)? = null

    private lateinit var binding: ActivityMainBinding
    private lateinit var chatFragment: ChatFragment
    private lateinit var voiceFragment: VoiceFragment

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingCallbacks = HashMap<String, (JSONObject) -> Unit>()
    private var pendingSeq = 0L

    private var serverDialogShowing = false
    private var pendingPermissionCb: ((Boolean) -> Unit)? = null
    private var currentPermission: String? = null

    /* ---------------------------------------------------------------- */
    /* Activity Result launchers (driven by MediaOps / pickers)          */
    /* ---------------------------------------------------------------- */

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
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i).uri?.let { uris.add(it) }
                    }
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

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val cb = pendingPermissionCb
            pendingPermissionCb = null
            currentPermission = null
            cb?.invoke(granted)
        }

    /* ---------------------------------------------------------------- */
    /* Lifecycle                                                         */
    /* ---------------------------------------------------------------- */

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        Markdown.init(this)

        prefs = getSharedPreferences("personal_ai", MODE_PRIVATE)
        Api.baseUrl = (prefs.getString("server", "") ?: "").ifBlank { Api.baseUrl }
        sessionId = prefs.getString("session", "") ?: ""

        Api.ErrorHandler = { message ->
            mainHandler.post {
                if (!serverDialogShowing && !isFinishing && !isDestroyed) {
                    showServerDialog("Cannot reach OpenJarvis server ($message)")
                }
            }
        }

        // --- Device / AI singletons ---------------------------------
        mediaOps = MediaOps(this)
        executor = ActionExecutor(this)
        speech = NativeSpeech(this)
        tts = NativeTts(this)

        // --- Fragments ------------------------------------------------
        chatFragment = ChatFragment.newInstance()
        voiceFragment = VoiceFragment.newInstance()
        val memory = MemoryFragment.newInstance()
        val skills = SkillsFragment.newInstance()
        val settings = SettingsFragment.newInstance()

        val tx = supportFragmentManager.beginTransaction()
        tx.add(R.id.container, chatFragment, "chat")
        tx.add(R.id.container, voiceFragment, "voice")
        tx.add(R.id.container, memory, "memory")
        tx.add(R.id.container, skills, "skills")
        tx.add(R.id.container, settings, "settings")
        tx.hide(voiceFragment)
        tx.hide(memory)
        tx.hide(skills)
        tx.hide(settings)
        tx.commitNow()

        binding.nav.setOnItemSelectedListener { item ->
            val tag = when (item.itemId) {
                R.id.nav_voice -> "voice"
                R.id.nav_memory -> "memory"
                R.id.nav_skills -> "skills"
                R.id.nav_settings -> "settings"
                else -> "chat"
            }
            showTab(tag)
            true
        }

        // Restore the tab the user was on (or first-run setup).
        if (savedInstanceState == null) {
            binding.nav.selectedItemId = R.id.nav_chat
            val server = prefs.getString("server", "") ?: ""
            if (prefs.getBoolean("server_asked", false)) {
                if (server.isBlank()) {
                    mainHandler.postDelayed({ showServerDialog(null) }, 400)
                }
            } else {
                prefs.edit().putBoolean("server_asked", true).apply()
                mainHandler.postDelayed({ showServerDialog(null) }, 400)
            }
        } else {
            when (savedInstanceState.getInt("selected", R.id.nav_chat)) {
                R.id.nav_voice -> binding.nav.selectedItemId = R.id.nav_voice
                R.id.nav_memory -> binding.nav.selectedItemId = R.id.nav_memory
                R.id.nav_skills -> binding.nav.selectedItemId = R.id.nav_skills
                R.id.nav_settings -> binding.nav.selectedItemId = R.id.nav_settings
                else -> binding.nav.selectedItemId = R.id.nav_chat
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("selected", binding.nav.selectedItemId)
    }

    override fun onPause() {
        super.onPause()
        // Stop recognition while not in the foreground; VoiceFragment
        // re-arms from onResume when its wantListen flag is set.
        voiceFragment.pauseListening()
    }

    override fun onDestroy() {
        tts?.shutdown()
        speech?.destroy()
        super.onDestroy()
    }

    /* ---------------------------------------------------------------- */
    /* Tabs                                                              */
    /* ---------------------------------------------------------------- */

    private fun showTab(tag: String) {
        val tx = supportFragmentManager.beginTransaction()
        val target = supportFragmentManager.findFragmentByTag(tag) ?: return
        for (f in supportFragmentManager.fragments) {
            if (f !== target && f.isAdded && !f.isHidden) tx.hide(f)
        }
        if (target.isHidden) tx.show(target)
        tx.commitAllowingStateLoss()

        if (tag != "voice") {
            voiceFragment.pauseListening()
        } else {
            voiceFragment.resumeListening()
        }
    }

    /* ---------------------------------------------------------------- */
    /* Contract used by ActionExecutor / MediaOps / NativeSpeech         */
    /* ---------------------------------------------------------------- */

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
            if (!canAskAgain(permission)) {
                cb(false)
                return@runOnUiThread
            }
            prefs.edit().putBoolean(REQ_SHARED + permission, true).apply()
            currentPermission = permission
            pendingPermissionCb = cb
            try {
                permissionLauncher.launch(permission)
            } catch (e: Exception) {
                pendingPermissionCb = null
                currentPermission = null
                cb(false)
            }
        }
    }

    fun canAskAgain(permission: String): Boolean {
        val askedBefore = prefs.getBoolean(REQ_SHARED + permission, false)
        return if (!askedBefore) {
            true
        } else {
            ActivityCompat.shouldShowRequestPermissionRationale(this, permission)
        }
    }

    fun confirmAction(title: String, message: String, cb: (Boolean) -> Unit) {
        runOnUiThread {
            if (isFinishing || isDestroyed) {
                cb(false)
                return@runOnUiThread
            }
            AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok) { _, _ -> cb(true) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> cb(false) }
                .setCancelable(true)
                .show()
        }
    }

    fun launchCamera(front: Boolean, uri: Uri) {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .putExtra("android.intent.extras.CAMERA_FACING", if (front) 1 else 0)
            .putExtra("android.intent.extras.CAMERA_FRONT", front)
            .addFlags(
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        try {
            cameraLauncher.launch(intent)
        } catch (e: Exception) {
            toast("No camera app available")
            mediaOps.onCameraResult(false)
        }
    }

    fun launchVideo(front: Boolean, uri: Uri) {
        val intent = Intent(MediaStore.ACTION_VIDEO_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .putExtra("android.intent.extras.CAMERA_FACING", if (front) 1 else 0)
            .addFlags(
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        try {
            videoLauncher.launch(intent)
        } catch (e: Exception) {
            toast("No camera app available")
            mediaOps.onCameraResult(false)
        }
    }

    fun launchPhotoPicker() {
        val intent = if (android.os.Build.VERSION.SDK_INT >= 33) {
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
            toast("No photo picker available")
            mediaOps.onPhotoPicked(emptyList())
        }
    }

    fun launchTreePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )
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

    /** Speech / TTS events → current VoiceFragment listener (main thread). */
    fun emitEvent(obj: JSONObject) {
        mainHandler.post {
            try {
                onNativeEvent?.invoke(obj)
            } catch (e: Exception) {
                Log.w(TAG, "event handler failed: $e")
            }
        }
    }

    /* ---------------------------------------------------------------- */
    /* Helpers for the native screens                                   */
    /* ---------------------------------------------------------------- */

    /** Parse + run a local Android command. Returns false if not a command. */
    fun runCommand(text: String, onDone: (JSONObject) -> Unit): Boolean {
        val action = ActionEngine.parse(text) ?: return false
        val id = "cmd-${++pendingSeq}"
        Pending.put(id) { json ->
            mainHandler.post {
                try {
                    onDone(json)
                } catch (e: Exception) {
                    Log.w(TAG, "command callback failed: $e")
                }
            }
        }
        try {
            executor.execute(action, id)
        } catch (e: Exception) {
            Pending.fail(id, e.message ?: "Action failed")
        }
        return true
    }

    fun takePhoto(cb: (String?) -> Unit) {
        requestPermission(Manifest.permission.CAMERA) { granted ->
            if (!granted) {
                cb(null)
                return@requestPermission
            }
            mediaOps.takePhoto(front = false) { ok, dataUrl, message ->
                if (!ok || dataUrl == null) {
                    if (!message.contains("cancelled", ignoreCase = true)) {
                        toast(message)
                    }
                    cb(null)
                } else {
                    cb(dataUrl)
                }
            }
        }
    }

    fun pickImages(cb: (List<String>) -> Unit) {
        mediaOps.pickPhotos { uris ->
            if (uris.isEmpty()) {
                cb(emptyList())
            } else {
                thread {
                    val urls = mediaOps.dataUrlsFrom(uris, max = 4)
                    mainHandler.post { cb(urls) }
                }
            }
        }
    }

    fun shareDataUrl(dataUrl: String) {
        val id = "share-${++pendingSeq}"
        // Drain the completion so Pending never leaks; the executor shows
        // its own confirmation dialog before sharing.
        Pending.put(id) { json ->
            if (!json.optBoolean("ok")) {
                mainHandler.post {
                    val msg = json.optString("message", "")
                    if (!msg.contains("Cancel", ignoreCase = true)) toast(msg)
                }
            }
        }
        executor.shareDataUrl(dataUrl, id)
    }

    fun shareUri(uriString: String) {
        val id = "share-${++pendingSeq}"
        Pending.put(id) { json ->
            if (!json.optBoolean("ok")) {
                mainHandler.post {
                    val msg = json.optString("message", "")
                    if (!msg.contains("Cancel", ignoreCase = true)) toast(msg)
                }
            }
        }
        executor.shareUri(uriString, id)
    }

    fun openUri(uriString: String) {
        if (!mediaOps.openInGallery(uriString)) {
            toast("No app can open this file")
        }
    }

    fun offerSettings(kind: String) {
        val intent = when (kind) {
            "notifications" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", packageName, null))
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast("Settings screen not available")
        }
    }

    fun showServerDialog(reason: String?) {
        if (serverDialogShowing || isFinishing || isDestroyed) return
        serverDialogShowing = true
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(prefs.getString("server", Api.baseUrl))
            setSelection(text.length)
            hint = "http://192.168.1.5:8000"
        }
        AlertDialog.Builder(this)
            .setTitle("OpenJarvis server")
            .setMessage(reason ?: "Enter the server URL used for AI answers.")
            .setView(input)
            .setPositiveButton("Connect") { _, _ ->
                serverDialogShowing = false
                val url = input.text.toString().trim().trimEnd('/')
                if (url.startsWith("http")) {
                    prefs.edit().putString("server", url).apply()
                    Api.baseUrl = url
                    toast("Server: $url")
                } else {
                    toast("Enter a full URL, e.g. http://192.168.1.5:8000")
                }
            }
            .setNegativeButton("Later") { _, _ ->
                serverDialogShowing = false
            }
            .setOnDismissListener { serverDialogShowing = false }
            .show()
    }

    /* ---------------------------------------------------------------- */
    /* Chat persistence                                                  */
    /* ---------------------------------------------------------------- */

    fun saveChat(chat: ChatFragment) {
        val arr = JSONArray()
        for (m in chat.snapshotMessages()) {
            val o = JSONObject().put("role", m.role).put("text", m.text)
            if (m.images.isNotEmpty()) {
                val imgs = JSONArray()
                for (img in m.images) {
                    // Keep prefs small: only short data-URLs survive restarts.
                    if (img.dataUrl.length <= MAX_SAVED_IMAGE) {
                        imgs.put(img.dataUrl)
                    }
                }
                o.put("images", imgs)
            }
            arr.put(o)
        }
        prefs.edit()
            .putString("session", sessionId)
            .putString("messages", arr.toString())
            .apply()
    }

    fun loadChatInto(chat: ChatFragment, adapter: MessagesAdapter) {
        chat.sessionId = sessionId
        val arr = try {
            JSONArray(prefs.getString("messages", "[]") ?: "[]")
        } catch (e: Exception) {
            JSONArray()
        }
        for (i in 0 until arr.length()) {
            try {
                adapter.add(MessagesAdapter.fromJson(arr.getJSONObject(i)))
            } catch (e: Exception) {
                Log.w(TAG, "bad saved message: $e")
            }
        }
    }

    /* ---------------------------------------------------------------- */
    /* Misc                                                              */
    /* ---------------------------------------------------------------- */

    fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
