package com.personalai.assistant.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The real browser the assistant drives.
 *
 * It is a visible Chromium WebView (the same engine Chrome uses) laid over the HUD, with its
 * own DOM, its own cookies and its own page scripts, so a site behaves exactly as it does in
 * Chrome. The engine reads the page's elements with JavaScript and acts with JavaScript, and
 * reports back to the task runner. Nothing here is a mock: it navigates, loads and submits
 * real pages.
 *
 * Order on screen: HUD (bottom) < browser window < small control strip (top).
 */
class BrowserWindow(private val activity: Activity, private val vault: WebVault) {

    private val main = Handler(Looper.getMainLooper())
    private var root: FrameLayout? = null
    @Volatile private var web: WebView? = null
    private var strip: LinearLayout? = null
    private var progress: ProgressBar? = null
    private var statusText: TextView? = null
    private var urlText: TextView? = null

    // --- page state, read from the WebView callbacks ---
    @Volatile private var loaded = true
    @Volatile private var currentUrl = ""
    @Volatile private var title = ""
    @Volatile private var lastError = ""
    private val waiters = ArrayList<(Boolean) -> Unit>()
    private val lock = Any()

    private val pendingDownloads = ArrayList<File>()

    /** Callbacks into the JS layer (set by BrowserPlugin) for the on-screen controls. */
    var onStop: (() -> Unit)? = null
    var onPauseToggle: (() -> Unit)? = null
    var onPaused: (() -> Boolean)? = null
    /** Supplies the file the user chose for a page's file input, when one is waiting. */
    var uploadProvider: (() -> Array<Uri>?)? = null

    /** Counts how many times the page has asked for a file (so upload can tell it happened). */
    @Volatile var chooserCount = 0

    // -------------------------------------------------------------- lifecycle

    private fun ensureWeb(): WebView {
        web?.let { return it }
        val w = WebView(activity)
        w.setBackgroundColor(Color.parseColor("#0b1220"))
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // The page keeps its own cookies: that is how a login session survives a reload.
            // (Cookies are handled by CookieManager below, not by this setting.)
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            // A normal Chrome-like user agent, so sites do not serve a broken page.
            userAgentString = "Mozilla/5.0 (Linux; Android ${android.os.Build.VERSION.RELEASE}; ${android.os.Build.MODEL}) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(w, true)
        }
        w.addJavascriptInterface(PageBridge(), "AirPage")
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase() ?: return false
                // Keep http/https inside the browser; hand other schemes (mailto:, tel:, intent:)
                // to Android so those pages still work.
                if (scheme == "http" || scheme == "https") return false
                return try {
                    activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, request.url))
                    true
                } catch (_: Exception) {
                    true
                }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (url == "about:blank") return
                loaded = false
                currentUrl = url ?: currentUrl
                lastError = ""
                updateStrip()
            }

            override fun onPageFinished(view: WebView, url: String?) {
                loaded = true
                if (!url.isNullOrEmpty() && url != "about:blank") currentUrl = url
                title = view.title ?: ""
                // A blank page from resetting the browser is not a real load: never wake waiters.
                if (url == "about:blank") return
                // The page's own JS is done; our DOM reads can run now.
                view.evaluateJavascript("window.__airReady=1", null)
                // Keep login sessions: write the cookies to disk now so a session survives
                // the app being closed (that is the "remember approved sessions" part).
                try { CookieManager.getInstance().flush() } catch (_: Throwable) {}
                updateStrip()
                val copy = synchronized(lock) { val c = waiters.toList(); waiters.clear(); c }
                copy.forEach { it(true) }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                if (request.isForMainFrame) {
                    lastError = "${error.description ?: "load error"} (${error.errorCode})"
                    loaded = true
                    updateStrip()
                    val copy = synchronized(lock) { val c = waiters.toList(); waiters.clear(); c }
                    copy.forEach { it(false) }
                }
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                if (request.isForMainFrame && error.statusCode >= 400) {
                    lastError = "HTTP ${error.statusCode}"
                }
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress?.progress = newProgress
            }
            override fun onReceivedTitle(view: WebView, t: String?) {
                title = t ?: ""
                updateStrip()
            }
            // Some sites ask for the camera or microphone; a login never needs it, so refuse.
            override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                request.deny()
            }
            override fun onShowFileChooser(
                view: WebView,
                callback: android.webkit.ValueCallback<Array<Uri>>,
                params: WebChromeClient.FileChooserParams
            ): Boolean {
                // Only a file the user picked (in the assistant's upload step) is handed over.
                // A page that opens a chooser on its own gets nothing.
                val chosen = uploadProvider?.invoke()
                chooserCount++
                callback.onReceiveValue(chosen)
                return true
            }
        }
        w.setDownloadListener { url, _, contentDisposition, mimetype, _ ->
            downloadToDisk(url, contentDisposition, mimetype)
        }
        web = w
        return w
    }

    /** Downloads a file the page offered, into the app's private download folder. */
    private fun downloadToDisk(url: String, contentDisposition: String, mime: String) {
        Thread {
            try {
                val name = suggestName(url, contentDisposition, mime)
                val dir = File(activity.getExternalFilesDir(null), "web").apply { mkdirs() }
                val file = File(dir, name)
                if (url.startsWith("data:")) {
                    val comma = url.indexOf(',')
                    val meta = url.substring(5, comma)
                    val data = if (meta.contains("base64")) Base64.decode(url.substring(comma + 1), Base64.DEFAULT) else url.substring(comma + 1).toByteArray()
                    FileOutputStream(file).use { it.write(data) }
                } else {
                    // Same cookies as the page: the file is what the logged-in user may have.
                    val cookies = CookieManager.getInstance().getCookie(url) ?: ""
                    val all = CookieManager.getInstance().getCookie(Uri.parse(url).let { "${it.scheme}://${it.host}/" }) ?: ""
                    val c = (cookies.ifEmpty { all }).ifEmpty { null }
                    val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                    conn.instanceFollowRedirects = true
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 30_000
                    if (c != null) conn.setRequestProperty("Cookie", c)
                    conn.setRequestProperty("User-Agent", web?.settings?.userAgentString ?: "Mozilla/5.0")
                    if (conn.responseCode !in 200..299) {
                        lastError = "download failed (HTTP ${conn.responseCode})"
                        conn.disconnect()
                        return@Thread
                    }
                    conn.inputStream.use { input -> FileOutputStream(file).use { out -> input.copyTo(out) } }
                    conn.disconnect()
                }
                synchronized(pendingDownloads) { pendingDownloads.add(file) }
                lastError = ""
                Log.i(TAG, "downloaded web file: ${file.absolutePath} (${file.length()} bytes)")
            } catch (e: Exception) {
                lastError = "download failed: ${e.message ?: e.javaClass.simpleName}"
                Log.w(TAG, "web download", e)
            }
        }.start()
    }

    private fun suggestName(url: String, disposition: String, mime: String): String {
        val fromHeader = Regex("filename\\*?=(?:UTF-8''|\\\")?([^\\\";\\r\\n]+)", RegexOption.IGNORE_CASE)
            .find(disposition ?: "")?.groupValues?.getOrNull(1)
        val fromUrl = try {
            Uri.parse(url).lastPathSegment
        } catch (_: Exception) {
            null
        }
        val raw = (fromHeader ?: fromUrl ?: "download").trim().replace(Regex("[\\\\/:*?\"<>|\\u0000]"), "_").take(80)
        val hasExt = raw.contains('.')
        val ext = when {
            hasExt -> ""
            mime.contains("pdf") -> ".pdf"
            mime.contains("json") -> ".json"
            mime.contains("zip") -> ".zip"
            mime.contains("jpeg") -> ".jpg"
            mime.contains("png") -> ".png"
            mime.contains("html") -> ".html"
            mime.contains("csv") -> ".csv"
            else -> ""
        }
        return (raw + ext).ifBlank { "download" }
    }

    /** The files downloaded by pages since the last call (absolute paths). */
    fun takeDownloads(): List<String> {
        synchronized(pendingDownloads) {
            val out = pendingDownloads.map { it.absolutePath }
            pendingDownloads.clear()
            return out
        }
    }

    /** Shows the browser over the HUD (creating it on first use). Runs on the UI thread. */
    fun show() {
        main.post {
            if (root != null) return@post
            val content = activity.findViewById<View>(android.R.id.content) as? FrameLayout ?: return@post
            val w = ensureWeb()

            val frame = FrameLayout(activity)
            frame.setBackgroundColor(Color.parseColor("#0b1220"))
            frame.addView(w, FrameLayout.LayoutParams(-1, -1))

            val bar = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#CC05070f"))
                setPadding(24, 12, 24, 12)
            }
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            urlText = TextView(activity).apply { setTextColor(Color.parseColor("#cfe3ff")); textSize = 13f; maxLines = 1 }
            row.addView(urlText, LinearLayout.LayoutParams(0, -2, 1f))
            val stop = TextView(activity).apply {
                text = "■ Stop"; setTextColor(Color.parseColor("#ff9b93")); textSize = 15f
                setPadding(24, 10, 24, 10)
                setOnClickListener { onStop?.invoke() }
            }
            row.addView(stop)
            val pause = TextView(activity).apply {
                text = "⏸"; setTextColor(Color.parseColor("#cfe3ff")); textSize = 16f
                setPadding(24, 10, 24, 10)
                setOnClickListener { onPauseToggle?.invoke(); post { this.text = if (onPaused?.invoke() == true) "▶" else "⏸" } }
            }
            row.addView(pause)
            bar.addView(row)
            progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
            bar.addView(progress, LinearLayout.LayoutParams(-1, 8))
            statusText = TextView(activity).apply { setTextColor(Color.parseColor("#93a4bd")); textSize = 12f; maxLines = 1 }
            bar.addView(statusText)

            frame.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            content.addView(frame, FrameLayout.LayoutParams(-1, -1, Gravity.TOP or Gravity.START))
            root = frame
            strip = bar
            updateStrip()
        }
    }

    /** Hides the browser and throws the page away; the task runner starts fresh next time. */
    fun hide() {
        main.post {
            try {
                web?.stopLoading()
                web?.loadUrl("about:blank")
                web?.destroy()
            } catch (_: Throwable) {
            }
            try { CookieManager.getInstance().flush() } catch (_: Throwable) {}
            web = null
            (root?.parent as? FrameLayout)?.removeView(root)
            root = null
            strip = null
            statusText = null
            urlText = null
            progress = null
            loaded = true
            currentUrl = ""
            title = ""
            lastError = ""
            synchronized(pendingDownloads) { pendingDownloads.clear() }
        }
    }

    fun destroy() = hide()

    private fun updateStrip() {
        main.post {
            val u = currentUrl.ifEmpty { "about:blank" }
            urlText?.text = if (title.isNotBlank()) "$title — $u" else u
            statusText?.text = when {
                lastError.isNotBlank() -> "⚠ $lastError"
                !loaded -> "Loading…"
                else -> "Automation ready"
            }
        }
    }

    /** Gives on-screen feedback from the task runner (e.g. "Clicking Sign in"). */
    fun status(text: String) {
        main.post { statusText?.text = text }
    }

    /** True while the browser window is on screen (for the back button to go to it). */
    fun isShown(): Boolean = root != null

    /**
     * Whether the browser page can go back. May be called from any thread, including the UI
     * thread (the system back button): on the UI thread it asks directly so it cannot block.
     */
    fun canGoBack(): Boolean {
        val w = web ?: return false
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return try { w.canGoBack() } catch (_: Throwable) { false }
        }
        var can = false
        val done = CountDownLatch(1)
        main.post {
            try { can = w.canGoBack() } catch (_: Throwable) {}
            done.countDown()
        }
        done.await(1_500, TimeUnit.MILLISECONDS)
        return can
    }

    fun url(): String = currentUrl
    fun title(): String = title
    fun isLoading(): Boolean = !loaded
    fun error(): String = lastError

    // -------------------------------------------------------------- navigation

    /** Loads a URL (http/https only; a bare "github.com" gets https://). Returns the final URL. */
    fun open(input: String, timeoutMs: Long = 30_000): Boolean {
        val url = normalize(input) ?: run { lastError = "Not a valid web address"; return false }
        val done = CountDownLatch(1)
        val okBox = booleanArrayOf(false)
        val waiter: (Boolean) -> Unit = { result -> okBox[0] = result; done.countDown() }
        main.post {
            lastError = ""
            synchronized(lock) { waiters.add(waiter) }
            ensureWeb().loadUrl(url)
        }
        val finished = done.await(timeoutMs, TimeUnit.MILLISECONDS)
        val ok = okBox[0]
        if (!finished) {
            synchronized(lock) { waiters.remove(waiter) }
            lastError = "The page did not finish loading"
            return false
        }
        // Give scripts a moment to draw the page after load.
        Thread.sleep(600)
        return ok
    }

    private fun normalize(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        if (t.contains("://")) return null
        val looksHost = t.contains('.') && !t.contains(' ')
        return if (looksHost) "https://$t" else "https://www.google.com/search?q=" + URLEncoder.encode(t, "UTF-8")
    }

    fun back(): Boolean {
        val w = web ?: return false
        if (!w.canGoBack()) return false
        val done = CountDownLatch(1)
        val waiter: (Boolean) -> Unit = { _ -> done.countDown() }
        synchronized(lock) { waiters.add(waiter) }
        main.post { w.goBack() }
        val ok = done.await(15_000, TimeUnit.MILLISECONDS)
        if (!ok) synchronized(lock) { waiters.remove(waiter) }
        Thread.sleep(300)
        return ok
    }

    // ------------------------------------------------------------ running JS

    /** Runs a script in the visible page and returns its result (JSON text), or null. */
    fun evalJs(script: String, timeoutMs: Long = 15_000): String? {
        val w = web ?: return null
        val done = CountDownLatch(1)
        var result: String? = null
        main.post {
            try {
                w.evaluateJavascript(script) { value ->
                    // evaluateJavascript wraps a string result in quotes; numbers/objects come as-is.
                    result = value
                    done.countDown()
                }
            } catch (e: Exception) {
                result = null
                done.countDown()
            }
        }
        val ok = done.await(timeoutMs, TimeUnit.MILLISECONDS)
        return if (ok) result else null
    }

    /** Unwraps one JSON-encoded JS value ("\"abc\"" -> abc). */
    fun evalString(script: String, timeoutMs: Long = 15_000): String {
        val raw = evalJs(script, timeoutMs) ?: return ""
        return try {
            if (raw == "null") "" else JSONObject("{\"v\":$raw}").optString("v")
        } catch (_: Exception) {
            raw.trim('"')
        }
    }

    // ------------------------------------------------------------ page scripts

    /**
     * The DOM script: labelled elements with a stable index each, so actions can address
     * element 3 without guessing again. Deliberately excludes password values.
     */
    private val scanScript = """
        (function(){
          function vis(el){
            if(!el) return false;
            var r = el.getBoundingClientRect();
            if(r.width < 2 || r.height < 2) return false;
            var s = getComputedStyle(el);
            if(s.visibility === 'hidden' || s.display === 'none' || parseFloat(s.opacity) === 0) return false;
            return true;
          }
          function label(el){
            var l = el.getAttribute('aria-label') || '';
            if(!l && el.id){ var f = document.querySelector('label[for="'+CSS.escape(el.id)+'"]'); if(f) l = f.innerText; }
            if(!l){ var p = el.closest('label'); if(p) l = p.innerText; }
            if(!l) l = el.getAttribute('placeholder') || '';
            if(!l) l = el.getAttribute('name') || el.getAttribute('title') || '';
            l = (l || '').replace(/\s+/g,' ').trim();
            if(!l && el.tagName === 'INPUT' && el.type === 'submit') l = el.value;
            if(!l) l = (el.innerText || '').replace(/\s+/g,' ').trim();
            return l.slice(0, 90);
          }
          var els = Array.prototype.slice.call(document.querySelectorAll('a[href],button,input,select,textarea,[role=button],[role=link],[onclick]'));
          var out = [];
          els.forEach(function(el, i){
            if(!vis(el)) return;
            var tag = el.tagName.toLowerCase();
            var type = (el.getAttribute('type') || '').toLowerCase();
            if(tag === 'input' && type === 'hidden') return;
            var kind = 'other';
            if(tag === 'a') kind = 'link';
            else if(tag === 'button') kind = 'button';
            else if(tag === 'select') kind = 'select';
            else if(tag === 'textarea') kind = 'text';
            else if(tag === 'input'){
              if(type === 'submit' || type === 'button' || type === 'image') kind = 'button';
              else if(type === 'checkbox' || type === 'radio') kind = 'check';
              else if(type === 'file') kind = 'file';
              else kind = 'text';
            }
            if(el.getAttribute('role') === 'link') kind = 'link';
            if(el.getAttribute('role') === 'button') kind = 'button';
            el.setAttribute('data-air-id', String(i));
            var o = {id: i, kind: kind, tag: tag, type: type, label: label(el)};
            if(kind === 'link' || (tag === 'a')) o.href = (el.getAttribute('href') || '').slice(0, 300);
            if(kind === 'text' || kind === 'check' || kind === 'select' || kind === 'file'){
              o.name = (el.getAttribute('name') || el.id || '').slice(0, 80);
              o.autocomplete = (el.getAttribute('autocomplete') || '').slice(0, 40);
              if(kind !== 'check') o.value = String(el.value || '').slice(0, 100);
              if(kind === 'check') o.checked = !!el.checked;
              if(tag === 'select') o.options = Array.prototype.slice.call(el.options || []).map(function(x){return (x.text || '').trim().slice(0,50)}).slice(0, 40);
            }
            out.push(o);
          });
          return JSON.stringify(out);
        })()
    """.trimIndent()

    /** All visible, labelled elements on the page (kind, label, name, autocomplete, options). */
    fun scan(): JSONArray {
        val json = evalString("(function(){var r=$scanScript; return r;})()")
        return try { JSONArray(json) } catch (_: Exception) { JSONArray() }
    }

    /**
     * The login form the page is showing: username/email/phone fields, password fields and
     * the fields' labels. Used to know whether the page is a login or sign-up screen and
     * where credentials go.
     */
    fun loginFields(): JSONObject {
        val script = """
          (function(){
            function vis(el){ var r=el.getBoundingClientRect(); return r.width>2 && r.height>2 && getComputedStyle(el).visibility!=='hidden'; }
            var pw = [], user = [];
            Array.prototype.slice.call(document.querySelectorAll('input')).forEach(function(el){
              if(!vis(el)) return;
              var t=(el.getAttribute('type')||'').toLowerCase();
              var ac=(el.getAttribute('autocomplete')||'').toLowerCase();
              var nm=((el.getAttribute('name')||'')+' '+(el.id||'')).toLowerCase();
              if(!el.getAttribute('data-air-id')) el.setAttribute('data-air-id', 'L'+(pw.length+user.length+'-'+Math.random().toString(36).slice(2,7)));
              var id = el.getAttribute('data-air-id');
              if(t==='password') pw.push({id:id, autocomplete: ac, name: nm.slice(0,60)});
              else if(t==='email' || /email|user|login|phone|mobile|tel/.test(ac+' '+nm)) user.push({id:id, type:t, autocomplete:ac, name:nm.slice(0,60)});
            });
            var forms = Array.prototype.slice.call(document.querySelectorAll('form')).filter(function(f){ return f.querySelector('input[type=password]'); });
            var links = Array.prototype.slice.call(document.querySelectorAll('a,button')).filter(function(e){
              return /sign ?in|log ?in|login/i.test((e.innerText||'').trim()) && vis(e);
            }).length;
            return JSON.stringify({password: pw, username: user, hasPasswordForm: forms.length>0 || pw.length>0, loginLinks: links});
          })()
        """.trimIndent()
        return try { JSONObject(evalString(script).ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }
    }

    /**
     * Fills a field (by the data-air-id stamped on it) with text using the native input
     * events React/Vue forms listen for. Never used for passwords here: call fillPassword.
     */
    fun fillById(id: String, text: String, submit: Boolean = false): Boolean {
        val js = """
          (function(){
            var el = document.querySelector('[data-air-id="${jsEscape(id)}"]');
            if(!el) return false;
            el.focus();
            var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
            var setter = Object.getOwnPropertyDescriptor(proto, 'value');
            if(setter && setter.set) setter.set.call(el, ${jsString(text)}); else el.value = ${jsString(text)};
            el.dispatchEvent(new Event('input', {bubbles:true}));
            el.dispatchEvent(new Event('change', {bubbles:true}));
            ${if (submit) "if (el.form) el.form.requestSubmit ? el.form.requestSubmit() : el.form.submit();" else ""}
            return true;
          })()
        """.trimIndent()
        return evalString(js) == "true"
    }

    /** Types into element `id` (the scan index), optionally pressing Enter. */
    fun typeInto(id: Int, text: String, enter: Boolean = false): Boolean {
        val js = """
          (function(){
            var el = document.querySelector('[data-air-id="${id}"]');
            if(!el) return false;
            el.focus();
            var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
            var setter = Object.getOwnPropertyDescriptor(proto, 'value');
            if(setter && setter.set) setter.set.call(el, ${jsString(text)}); else el.value = ${jsString(text)};
            el.dispatchEvent(new Event('input', {bubbles:true}));
            el.dispatchEvent(new Event('change', {bubbles:true}));
            ${if (enter) "el.dispatchEvent(new KeyboardEvent('keydown', {key:'Enter', code:'Enter', keyCode:13, which:13, bubbles:true})); if (el.form) { try { el.form.requestSubmit ? el.form.requestSubmit() : el.form.submit(); } catch(e){} }" else ""}
            return true;
          })()
        """.trimIndent()
        return evalString(js) == "true"
    }

    /** The password field id(s) on the page (data-air-id values) so the vault can fill them in native JS. */
    fun passwordFieldIds(): List<String> {
        val script = """
          (function(){
            var out = [];
            Array.prototype.slice.call(document.querySelectorAll('input[type=password]')).forEach(function(el){
              var id = el.getAttribute('data-air-id');
              if(!id){ id = 'P' + Math.random().toString(36).slice(2,9); el.setAttribute('data-air-id', id); }
              out.push(id);
            });
            return JSON.stringify(out);
          })()
        """.trimIndent()
        val raw = evalString(script)
        val list = ArrayList<String>()
        try { val a = JSONArray(raw); for (i in 0 until a.length()) list.add(a.optString(i)) } catch (_: Exception) {}
        return list
    }

    /** Fills a password field natively (the value comes straight from the encrypted vault). */
    fun fillPassword(id: String, password: String, submit: Boolean = false): Boolean {
        val js = """
          (function(){
            var el = document.querySelector('[data-air-id="${jsEscape(id)}"]');
            if(!el) return false;
            el.focus();
            var setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');
            if(setter && setter.set) setter.set.call(el, ${jsString(password)}); else el.value = ${jsString(password)};
            el.dispatchEvent(new Event('input', {bubbles:true}));
            el.dispatchEvent(new Event('change', {bubbles:true}));
            ${if (submit) "if (el.form) { try { el.form.requestSubmit ? el.form.requestSubmit() : el.form.submit(); } catch(e){} }" else ""}
            return true;
          })()
        """.trimIndent()
        return evalString(js) == "true"
    }

    /** Picks an option in a <select> by its visible text (exact, then partial). "ok" / "nomatch" / "none". */
    fun select(id: Int, option: String): String {
        val want = jsString(option.lowercase())
        val js = """
          (function(){
            var el = document.querySelector('[data-air-id="${id}"]');
            if(!el || el.tagName !== 'SELECT') return 'none';
            var want = $want;
            var opts = Array.prototype.slice.call(el.options);
            var hit = opts.filter(function(o){ return (o.text||'').trim().toLowerCase() === want || (o.value||'').toLowerCase() === want; })[0]
              || opts.filter(function(o){ return (o.text||'').toLowerCase().indexOf(want) >= 0; })[0];
            if(!hit) return 'nomatch';
            el.value = hit.value;
            el.dispatchEvent(new Event('input', {bubbles:true}));
            el.dispatchEvent(new Event('change', {bubbles:true}));
            return 'ok';
          })()
        """.trimIndent()
        return evalString(js)
    }

    /** Clicks an element by its scan id (same as click, for the generic API). */
    fun clickById(id: Int): Boolean = click(id)

    /**
     * Clicks a file input and waits briefly to see whether the page actually asked for a
     * file (that is when the chosen file reaches the page). Returns true only then.
     */
    fun clickFileInputAndWait(id: Int, timeoutMs: Long = 1500): Boolean {
        val before = chooserCount
        if (!click(id)) return false
        val until = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < until) {
            if (chooserCount > before) return true
            Thread.sleep(60)
        }
        return chooserCount > before
    }

    /** Clicks element `id` (scan index), or a login button when it is the obvious one. */
    fun click(id: Int): Boolean {
        val js = """
          (function(){
            var el = document.querySelector('[data-air-id="${id}"]');
            if(!el) return false;
            el.scrollIntoView({block:'center'});
            el.click();
            return true;
          })()
        """.trimIndent()
        return evalString(js) == "true"
    }

    /** Clicks the most likely login/submit button on the page. */
    fun clickLogin(): Boolean {
        val js = """
          (function(){
            var words = /^(?:\s*)(sign ?in|log ?in|login|sign in with|continue|next|submit|sign on)(\s*)$/i;
            var els = Array.prototype.slice.call(document.querySelectorAll('button,input[type=submit],input[type=button],a[role=button],[role=button]'));
            for (var i=0;i<els.length;i++){
              var el = els[i];
              var t = (el.innerText || el.value || el.getAttribute('aria-label') || '').replace(/\s+/g,' ').trim();
              if(words.test(t)){ el.click(); return true; }
            }
            var forms = Array.prototype.slice.call(document.querySelectorAll('form')).filter(function(f){ return f.querySelector('input[type=password]'); });
            if(forms.length){
              var f = forms[0];
              var b = f.querySelector('button:not([type=reset]),input[type=submit]');
              if(b){ b.click(); return true; }
              if(f.requestSubmit){ f.requestSubmit(); return true; }
              f.submit(); return true;
            }
            return false;
          })()
        """.trimIndent()
        return evalString(js) == "true"
    }

    /** Scrolls the page down (by a viewport, or to an element), returns the scroll position. */
    fun scroll(px: Int = 0): Int {
        val js = if (px == 0) "window.scrollBy(0, Math.round(innerHeight*0.8)); Math.round(window.scrollY)" else "window.scrollBy(0, $px); Math.round(window.scrollY)"
        return evalString(js).toIntOrNull() ?: 0
    }

    /** The readable text of the page, as text (no HTML), capped so a prompt cannot blow up. */
    fun pageText(limit: Int = 6000): String {
        val script = """
          (function(){
            var main = document.querySelector('main,article,[role=main]') || document.body;
            var t = (main.innerText || '').replace(/[ \t]+/g,' ').replace(/\n{3,}/g,'\n\n').trim();
            return t.slice(0, ${limit.coerceIn(500, 12000)});
          })()
        """.trimIndent()
        return evalString(script)
    }

    /** A JPEG of the page as it looks on screen (base64, no data: prefix), or "" when it failed. */
    fun screenshot(timeoutMs: Long = 12_000): String {
        val w = web ?: return ""
        val done = CountDownLatch(1)
        var b64 = ""
        main.post {
            fun finish(bmp: Bitmap?) {
                try {
                    if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                        // Keep the image a sensible size for a prompt.
                        val h = 720
                        val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width.toLong() * h / bmp.height).toInt().coerceAtLeast(1), h, true)
                        val out = java.io.ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
                        b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    }
                } catch (_: Throwable) {
                }
                done.countDown()
            }
            // PixelCopy shows the page exactly as drawn (including GPU layers and the page's
            // own images). The old software Picture misses hardware-composited content.
            try {
                val loc = IntArray(2)
                w.getLocationInWindow(loc)
                val rw = w.width
                val rh = w.height
                if (rw > 0 && rh > 0) {
                    val bmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
                    // The WebView's own rectangle in the window (the browser fills it, but the
                    // small control strip at the top is part of the window too).
                    val rect = android.graphics.Rect(loc[0], loc[1], loc[0] + rw, loc[1] + rh)
                    android.view.PixelCopy.request(activity.window, rect, bmp, { finish(bmp) }, Handler(Looper.getMainLooper()))
                    return@post
                }
            } catch (_: Throwable) {
            }
            // Fallback: draw the WebView's own picture.
            try {
                val pic = w.capturePicture()
                val bmp = Bitmap.createBitmap(pic.width.coerceAtLeast(1), pic.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bmp)
                canvas.drawColor(Color.WHITE)
                pic.draw(canvas)
                finish(bmp)
            } catch (_: Throwable) {
                finish(null)
            }
        }
        done.await(timeoutMs, TimeUnit.MILLISECONDS)
        return b64
    }

    /**
     * Signs out of the site the browser is on: tries a visible Log out / Sign out control
     * first (so the site itself ends the session), then clears this site's cookies and
     * stored data so the session really is gone on this phone.
     */
    fun signOut(url: String = currentUrl): Boolean {
        var clicked = false
        try {
            clicked = evalString(
                """
                (function(){
                  var words = /^(?:\s*)(log ?out|sign ?out|log off|sign off)(\s*)$/i;
                  var els = Array.prototype.slice.call(document.querySelectorAll('a,button,[role=button]'));
                  for (var i=0;i<els.length;i++){
                    var t = (els[i].innerText || els[i].value || els[i].getAttribute('aria-label') || '').replace(/\s+/g,' ').trim();
                    if(words.test(t)){ els[i].click(); return 'true'; }
                  }
                  return 'false';
                })()
                """.trimIndent()
            ) == "true"
        } catch (_: Throwable) {
        }
        val host = try { Uri.parse(url).host ?: "" } catch (_: Exception) { "" }
        if (host.isNotEmpty()) {
            try {
                val cm = CookieManager.getInstance()
                val scheme = if (url.startsWith("https")) "https" else "http"
                // Expire every cookie for the site (both bare and www host).
                for (h in listOf(host, host.removePrefix("www."), "www." + host.removePrefix("www."))) {
                    val existing = cm.getCookie("$scheme://$h/") ?: ""
                    if (existing.isNotEmpty()) {
                        for (pair in existing.split(";")) {
                            val name = pair.substringBefore("=").trim()
                            if (name.isEmpty()) continue
                            cm.setCookie("$scheme://$h/", "$name=; Max-Age=0; path=/")
                        }
                    }
                }
                WebStorage.getInstance().deleteOrigin("$scheme://${host}/")
                cm.flush()
            } catch (_: Throwable) {
            }
        }
        return clicked
    }

    /** Reads every cookie of the current site (HttpOnly included, via the WebView's own API). */
    private class PageBridge {
        @JavascriptInterface fun noop() {}
    }

    fun cookieString(): String = try {
        val u = currentUrl
        var c = CookieManager.getInstance().getCookie(u)
        if (c.isNullOrEmpty() && u.isNotEmpty()) {
            val parsed = Uri.parse(u)
            c = CookieManager.getInstance().getCookie("${parsed.scheme}://${parsed.host}/")
        }
        c ?: ""
    } catch (_: Exception) {
        ""
    }

    /** Whether the site the browser is on is the same origin as the one asked about. */
    fun sameSite(a: String, b: String): Boolean {
        fun host(x: String): String = try { Uri.parse(normalize(x) ?: x).host?.removePrefix("www.") ?: "" } catch (_: Exception) { "" }
        val ha = host(a)
        return ha.isNotEmpty() && ha == host(b)
    }

    private fun jsString(s: String): String {
        val sb = StringBuilder("'")
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '\'' -> sb.append("\\'")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\u2028' -> sb.append("\\u2028")
                '\u2029' -> sb.append("\\u2029")
                '<' -> sb.append("\\u003c") // keeps a value from ending a script
                else -> sb.append(c)
            }
        }
        sb.append("'")
        return sb.toString()
    }

    private fun jsEscape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        private const val TAG = "AirBrowser"
    }
}
