package com.personalai.assistant.plugins

import android.app.Activity
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import com.personalai.assistant.browser.BrowserWindow
import com.personalai.assistant.browser.WebVault
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executors

@InvokeArg class BrowserOpenArgs { var url: String = ""; var show: Boolean = true }
@InvokeArg class BrowserIdArgs { var id: Int = -1 }
@InvokeArg class BrowserTypeArgs { var id: Int = -1; var text: String = ""; var enter: Boolean = false }
@InvokeArg class BrowserScrollArgs { var px: Int = 0 }
@InvokeArg class BrowserFindArgs { var text: String = ""; var kind: String = "" }
@InvokeArg class BrowserFillArgs { var id: Int = -1; var text: String = ""; var submit: Boolean = false }
@InvokeArg class BrowserSelectArgs { var id: Int = -1; var option: String = "" }
@InvokeArg class BrowserUploadArgs { var id: Int = -1; var path: String = "" }
@InvokeArg class BrowserCredsArgs { var url: String = ""; var username: String = ""; var password: String = ""; var remember: Boolean = false }
@InvokeArg class BrowserSiteArgs { var url: String = "" }
@InvokeArg class BrowserLoginArgs { var url: String = ""; var autofill: Boolean = false; var submit: Boolean = true }

@InvokeArg class BrowserPickArgs { var mime: String = "*/*" }

/**
 * The AI web browser and website automation engine (MY PERSONAL AI ASSISTANT).
 *
 * Runs a real visible Chromium WebView (BrowserWindow) over the HUD and exposes page
 * operations to the task runner in the web app: open a site, read its elements, click,
 * type, fill, scroll, select, download, screenshot, and log in with credentials from the
 * encrypted vault. Passwords never travel to JavaScript or to the AI: typing a password
 * happens in fillPassword() inside the native plugin.
 */
@TauriPlugin
class BrowserPlugin(private val activity: Activity) : Plugin(activity) {
    private val vault = WebVault(activity)
    private val window = BrowserWindow(activity, vault)
    private val work = Executors.newSingleThreadExecutor()
    @Volatile private var paused = false

    override fun load(webView: android.webkit.WebView) {
        // The on-screen stop and pause controls call back into the task runner in JS.
        window.onStop = { BrowserBus.emit("stop") }
        window.onPauseToggle = { paused = !paused; BrowserBus.emit(if (paused) "paused" else "resumed") }
        window.onPaused = { paused }
        window.uploadProvider = { takeUpload() }
    }

    override fun onDestroy() {
        window.destroy()
        super.onDestroy()
    }

    // -------------------------------------------------------------- navigation

    @Command fun open(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserOpenArgs::class.java)
        if (a.show) window.show()
        work.execute {
            val ok = window.open(a.url)
            // Let scripts finish their redirects (rare) before the runner reads the page.
            invoke.resolve(JSObject().apply {
                put("ok", ok)
                put("url", window.url())
                put("title", window.title())
                put("error", window.error())
            })
        }
    }

    @Command fun show(invoke: Invoke) { window.show(); invoke.resolve() }

    /** The Android back button: go back in the visible browser page if it has history. */
    fun handleBack(): Boolean {
        if (!window.isShown() || !window.canGoBack()) return false
        work.execute { window.back() }
        return true
    }
    @Command fun close(invoke: Invoke) { paused = false; window.hide(); invoke.resolve() }
    @Command fun back(invoke: Invoke) { work.execute { invoke.resolve(JSObject().apply { put("ok", window.back()) }) } }
    @Command fun state(invoke: Invoke) {
        invoke.resolve(JSObject().apply {
            put("url", window.url())
            put("title", window.title())
            put("loading", window.isLoading())
            put("error", window.error())
            put("paused", paused)
        })
    }
    @Command fun status(invoke: Invoke) { window.status(invoke.parseArgs(BrowserFindArgs::class.java).text); invoke.resolve() }

    // --------------------------------------------------------------- reading

    @Command fun scan(invoke: Invoke) {
        work.execute {
            invoke.resolve(JSObject().apply { put("elements", window.scan()) })
        }
    }

    /** Text of the page as the user reads it (capped). */
    @Command fun text(invoke: Invoke) {
        work.execute { invoke.resolve(JSObject().apply { put("text", window.pageText()) }) }
    }

    /** Everything needed to fill a login: the visible fields and whether this is a login page. */
    @Command fun loginFields(invoke: Invoke) {
        work.execute { invoke.resolve(JSObject().apply { put("fields", window.loginFields()) }) }
    }

    /** A JPEG screenshot of the page (base64), for visual understanding. */
    @Command fun screenshot(invoke: Invoke) {
        work.execute { invoke.resolve(JSObject().apply { put("image", window.screenshot()) }) }
    }

    @Command fun cookies(invoke: Invoke) {
        work.execute { invoke.resolve(JSObject().apply { put("cookies", window.cookieString()) }) }
    }

    // --------------------------------------------------------------- acting

    @Command fun click(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserIdArgs::class.java)
        work.execute {
            val ok = window.click(a.id)
            Thread.sleep(350) // let the click's handler run
            invoke.resolve(JSObject().apply { put("ok", ok); put("url", window.url()); put("loading", window.isLoading()) })
        }
    }

    /** Clicks the page's most likely sign-in/submit button. */
    @Command fun clickLogin(invoke: Invoke) {
        work.execute {
            val ok = window.clickLogin()
            Thread.sleep(500)
            invoke.resolve(JSObject().apply { put("ok", ok); put("url", window.url()); put("loading", window.isLoading()) })
        }
    }

    @Command fun type(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserTypeArgs::class.java)
        work.execute {
            val ok = window.typeInto(a.id, a.text, a.enter)
            Thread.sleep(250)
            invoke.resolve(JSObject().apply { put("ok", ok); put("url", window.url()); put("loading", window.isLoading()) })
        }
    }

    @Command fun fill(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserFillArgs::class.java)
        work.execute {
            val ok = window.fillById(a.id.toString(), a.text, a.submit)
            Thread.sleep(200)
            invoke.resolve(JSObject().apply { put("ok", ok); put("url", window.url()) })
        }
    }

    @Command fun scroll(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserScrollArgs::class.java)
        work.execute {
            val at = window.scroll(a.px)
            Thread.sleep(250)
            invoke.resolve(JSObject().apply { put("y", at) })
        }
    }

    @Command fun find(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserFindArgs::class.java)
        work.execute {
            val all = window.scan()
            val want = a.text.trim().lowercase()
            val kind = a.kind.trim().lowercase()
            val out = JSONArray()
            for (i in 0 until all.length()) {
                val el = all.optJSONObject(i) ?: continue
                val label = (el.optString("label") + " " + el.optString("name") + " " + el.optString("href")).lowercase()
                if (want.isNotEmpty() && !label.contains(want)) continue
                if (kind.isNotEmpty() && el.optString("kind") != kind) continue
                out.put(el)
            }
            invoke.resolve(JSObject().apply { put("matches", out) })
        }
    }

    @Command fun select(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserSelectArgs::class.java)
        work.execute {
            val r = window.select(a.id, a.option)
            invoke.resolve(JSObject().apply { put("result", r); put("ok", r == "ok") })
        }
    }

    /**
     * Uploads a local file into the page's file input. The file must be one the user picked
     * (the assistant never picks a file by itself). The path goes to the browser's file
     * chooser, which is how Android lets a page read a file.
     */
    @Command fun upload(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserUploadArgs::class.java)
        val file = File(a.path)
        if (!file.exists()) return invoke.reject("That file is not on this phone")
        work.execute {
            pendingUpload = file
            // The page's own file chooser is answered with the chosen file (takeUpload()).
            val asked = window.clickFileInputAndWait(a.id)
            if (!asked) pendingUpload = null
            invoke.resolve(JSObject().apply {
                put("ok", asked)
                put("note", if (asked) "File sent to the page's file input" else "The page did not open a file chooser for that element")
            })
        }
    }
    @Volatile private var pendingUpload: File? = null

    /** Called by the browser when a page opens its file chooser. Returns the user's file, or null. */
    fun takeUpload(): Array<android.net.Uri>? {
        val f = pendingUpload ?: return null
        pendingUpload = null
        return arrayOf(android.net.Uri.fromFile(f))
    }

    /** The files pages downloaded since the last call; also lists /Download-free app folder. */
    @Command fun downloads(invoke: Invoke) {
        work.execute {
            val arr = JSArray()
            window.takeDownloads().forEach { path ->
                arr.put(JSObject().apply { put("path", path); put("name", File(path).name) })
            }
            invoke.resolve(JSObject().apply { put("files", arr) })
        }
    }

    /**
     * Lets the user pick one file from the phone (Android's own file chooser) for an upload
     * step. The file is copied into the app's private folder so the browser page can read it
     * by a plain path; the original is untouched. Returns the copy's path, or "" if cancelled.
     */
    private var pickResolve: ((String) -> Unit)? = null
    private val PICK_CODE = 4713

    @Command fun pickFile(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserPickArgs::class.java)
        val act = activity
        pickResolve = { path ->
            invoke.resolve(JSObject().apply {
                put("path", path)
                put("name", if (path.isEmpty()) "" else File(path).name)
            })
        }
        try {
            val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                type = a.mime.ifBlank { "*/*" }
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            act.startActivityForResult(intent, PICK_CODE)
        } catch (e: Exception) {
            val r = pickResolve
            pickResolve = null
            r?.invoke("")
        }
    }

    /** Called by MainActivity with the picked file's result. */
    fun onPickResult(uri: android.net.Uri?) {
        val resolve = pickResolve
        pickResolve = null
        if (resolve == null) return
        if (uri == null) { resolve(""); return }
        work.execute {
            try {
                val dir = File(activity.filesDir, "uploads").apply { mkdirs() }
                val name = (queryName(uri) ?: "file").replace(Regex("[^A-Za-z0-9._-]"), "_")
                val out = File(dir, "${System.currentTimeMillis()}-$name")
                activity.contentResolver.openInputStream(uri)?.use { input ->
                    out.outputStream().use { o -> input.copyTo(o) }
                } ?: run { resolve(""); return@execute }
                resolve(out.absolutePath)
            } catch (_: Exception) {
                resolve("")
            }
        }
    }

    private fun queryName(uri: android.net.Uri): String? {
        return try {
            activity.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: Exception) { null }
    }

    /** Logs out of the site the browser is on (Log out control, then clear its session). */
    @Command fun signout(invoke: Invoke) {
        val url = invoke.parseArgs(BrowserSiteArgs::class.java).url
        work.execute {
            val clicked = window.signOut(url.ifBlank { window.url() })
            invoke.resolve(JSObject().apply { put("ok", true); put("clickedControl", clicked); put("url", window.url()) })
        }
    }

    // ------------------------------------------------------- credentials (vault)

    /** What is saved for a site: usernames (never passwords) and whether the site is approved. */
    @Command fun saved(invoke: Invoke) {
        val url = invoke.parseArgs(BrowserSiteArgs::class.java).url
        val out = JSArray()
        vault.summary(url).forEach { (user, hasPw) ->
            out.put(JSObject().apply { put("username", user); put("hasPassword", hasPw) })
        }
        invoke.resolve(JSObject().apply {
            put("accounts", out)
            put("approved", vault.isApproved(url))
            put("host", vault.hostOf(url))
        })
    }

    /** Approves a site for automated login (asked once per site, by the user). */
    @Command fun approve(invoke: Invoke) {
        val url = invoke.parseArgs(BrowserSiteArgs::class.java).url
        if (vault.hostOf(url).isEmpty()) return invoke.reject("Not a website address")
        vault.approve(url)
        invoke.resolve(JSObject().apply { put("approved", true); put("host", vault.hostOf(url)) })
    }

    @Command fun unapprove(invoke: Invoke) {
        vault.unapprove(invoke.parseArgs(BrowserSiteArgs::class.java).url)
        invoke.resolve()
    }

    /** Saves a login after the user's explicit approval. Password never returns to JS. */
    @Command fun save(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserCredsArgs::class.java)
        if (a.username.isBlank() || a.password.isBlank()) return invoke.reject("A username and password are needed")
        if (!vault.isApproved(a.url)) return invoke.reject("Approve this site before saving a login for it")
        vault.saveLogin(a.url, a.username.trim(), a.password)
        invoke.resolve(JSObject().apply { put("saved", true); put("host", vault.hostOf(a.url)) })
    }

    @Command fun forget(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserCredsArgs::class.java)
        vault.removeLogin(a.url, a.username.ifBlank { null })
        invoke.resolve()
    }

    @Command fun clearVault(invoke: Invoke) { vault.clear(); invoke.resolve() }

    /**
     * Fills the page's login form with the saved credentials for its site. The password is
     * read from the vault and written into the field here, in native code: it is never sent
     * to JavaScript, logged, put in the task history, or seen by the AI.
     * The site must have been approved by the user first.
     */
    @Command fun autofill(invoke: Invoke) {
        val a = invoke.parseArgs(BrowserLoginArgs::class.java)
        val url = if (a.url.isNotBlank()) a.url else window.url()
        if (!vault.isApproved(url)) return invoke.reject("not-approved: this site needs your permission before I log in to it")
        val creds = vault.login(url) ?: return invoke.reject("no-creds: no saved login for this site")
        work.execute {
            val out = JSObject()
            // Username: the best username/email field the login detector found.
            val fields = window.loginFields()
            val users = fields.optJSONArray("username") ?: JSONArray()
            var filledUser = false
            if (users.length() > 0 && creds.username.isNotEmpty()) {
                val id = users.optJSONObject(0)?.optString("id") ?: ""
                if (id.isNotEmpty()) filledUser = window.fillById(id, creds.username, false)
            }
            // Password: every visible password field gets it (login + "confirm password" screens).
            val pwIds = window.passwordFieldIds()
            var filledPw = false
            for (id in pwIds) if (window.fillPassword(id, creds.password, false)) filledPw = true
            out.put("usernameFilled", filledUser)
            out.put("passwordFilled", filledPw)
            out.put("username", creds.username)
            if (a.submit && (filledPw || filledUser)) {
                val clicked = window.clickLogin()
                out.put("submitted", clicked)
                Thread.sleep(800)
            }
            out.put("url", window.url())
            out.put("title", window.title())
            out.put("loading", window.isLoading())
            invoke.resolve(out)
        }
    }
}

/**
 * Tiny event bus between the native overlay controls (Stop/Pause) and the JS task runner:
 * the plugin forwards them to the page through the same evaluateJavascript channel the
 * rest of the bridge uses.
 */
object BrowserBus {
    /** Set by MainActivity: delivers a native event to the page as `window.__airBrowserEvent`. */
    @Volatile var sink: ((String) -> Unit)? = null
    fun emit(event: String) { try { sink?.invoke(event) } catch (_: Throwable) {} }
}
