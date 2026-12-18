package ai.personalai.app.ui

import android.app.Dialog
import android.graphics.Bitmap
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import ai.personalai.app.MainActivity
import ai.personalai.app.R
import ai.personalai.app.databinding.FragmentChatBinding
import ai.personalai.app.databinding.DialogGalleryBinding
import ai.personalai.app.net.Api
import ai.personalai.app.net.ApiError
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/**
 * Main chat screen: streaming messages, image attach (camera / picker /
 * gallery search), session history and local Android command shortcuts.
 */
class ChatFragment : Fragment() {

    companion object {
        fun newInstance() = ChatFragment()
    }

    private var _b: FragmentChatBinding? = null
    private val b get() = _b!!
    private var adapter: MessagesAdapter? = null
    private val pendingImages = mutableListOf<Img>()
    private var scrollAtBottom = true

    /** Shared with VoiceFragment — voice answers land in this conversation. */
    var sessionId = ""

    private fun host(): MainActivity? = activity as? MainActivity

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _b = FragmentChatBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        Markdown.init(requireContext())

        val recycler = b.list
        val messagesAdapter = MessagesAdapter(onShareImage = { dataUrl ->
            host()?.shareDataUrl(dataUrl)
        })
        adapter = messagesAdapter
        recycler.layoutManager = LinearLayoutManager(requireContext()).apply {
            stackFromEnd = true
        }
        recycler.adapter = messagesAdapter

        recycler.addOnScrollListener(object : androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: androidx.recyclerview.widget.RecyclerView, dx: Int, dy: Int) {
                if (dy != 0) scrollAtBottom = dy > 0
            }
        })

        b.btnSend.setOnClickListener { onSend() }

        b.btnAttach.setOnClickListener { anchor ->
            val popup = PopupMenu(requireContext(), anchor)
            popup.menu.add(0, 1, 0, "📷 Take photo")
            popup.menu.add(0, 2, 1, "🖼 Choose from gallery")
            popup.menu.add(0, 3, 2, "🔍 Search photos")
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> host()?.takePhoto { dataUrl ->
                        if (dataUrl != null) addPendingImage(dataUrl)
                        else toast("Camera failed")
                    }
                    2 -> host()?.pickImages { urls ->
                        if (urls.isEmpty()) {
                            toast("No image picked")
                        } else {
                            urls.forEach { addPendingImage(it) }
                        }
                    }
                    3 -> showGallerySearch()
                }
                true
            }
            popup.show()
        }

        b.btnSessions.setOnClickListener { anchor ->
            val popup = PopupMenu(requireContext(), anchor)
            popup.menu.add(0, 1, 0, "🆕 New chat")
            popup.menu.add(0, 2, 1, "📜 History")
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> clearChat()
                    2 -> showHistory()
                }
                true
            }
            popup.show()
        }

        // Restore saved conversation (session id comes from the host too).
        sessionId = host()?.sessionId ?: ""
        host()?.let { host -> host.loadChatInto(this, messagesAdapter) }
    }

    /* ---------------------------------------------------------------- */
    /* Sending                                                           */
    /* ---------------------------------------------------------------- */

    private fun onSend() {
        val text = b.input.text.toString().trim()
        if (text.isEmpty() && pendingImages.isEmpty()) return
        val host = host() ?: return
        val images = pendingImages.toList()
        clearPendingImages()

        val msg = Msg("user", text, images.toMutableList())
        val pos = adapter?.add(msg) ?: return
        b.input.setText("")
        scrollToBottom(force = true)

        val handled = host.runCommand(text) { json ->
            val a = adapter ?: return@runCommand
            onCommandPayload(json, a, host)
        }
        if (!handled) {
            sendToApi(text, images)
        } else {
            host.saveChat(this)
        }
        Unit
    }

    /** Render a local-command result: status line, images, result lists. */
    private fun onCommandPayload(
        json: JSONObject,
        a: MessagesAdapter,
        host: MainActivity,
    ) {
        val ok = json.optBoolean("ok")
        val message = json.optString("message", if (ok) "Done" else "Failed")
        if (ok) {
            a.add(Msg("user", "\u2713 $message"))

            // Captured/picked photos appear in the conversation.
            val images = json.optJSONArray("images")
            if (images != null && images.length() > 0) {
                val imgs = mutableListOf<Img>()
                for (i in 0 until images.length()) {
                    val du = images.optString(i)
                    if (du.isNotBlank()) {
                        imgs.add(Img(du, MediaItem.decodeDataUrl(du, 400)))
                    }
                }
                if (imgs.isNotEmpty()) a.add(Msg("user", "", imgs))
            }

            // Photo search / app search result listings.
            val results = json.optJSONArray("results")
            if (results != null && results.length() > 0) {
                val lines = (0 until results.length()).joinToString("\n") { i ->
                    val o = results.optJSONObject(i)
                    val name = o?.optString("name")
                        ?: o?.optString("label")
                        ?: o?.optString("title")
                        ?: "?"
                    val extra = o?.optString("date")?.takeIf { it.isNotBlank() }
                    if (extra != null) "\u2022 $name \u2014 $extra" else "\u2022 $name"
                }
                a.add(Msg("ai", lines))
            }
        } else {
            a.add(Msg("ai", "\u26a0\ufe0f $message"))
        }

        val needsSettings = json.optString("needsSettings")
        if (needsSettings.isNotBlank()) host.offerSettings(needsSettings)

        val i = a.itemCount - 1
        b.list.post { b.list.scrollToPosition(i) }
        host.saveChat(this)
    }

    private fun sendToApi(text: String, images: List<Img>) {
        val host = host() ?: return
        val dataUrls = images.mapNotNull { it.dataUrl.ifBlank { null } }
        val a = adapter ?: return

        a.add(Msg("ai", "\u2026"))
        scrollToBottom(force = true)

        var acc = ""
        thread {
            runBlocking {
                Api.chat(
                    message = text,
                    sessionId = sessionId,
                    timezone = Api.timezone,
                    images = dataUrls,
                    onMeta = { d ->
                        sessionId = d.optString("session_id", sessionId)
                        host.sessionId = sessionId
                        host.saveChat(this@ChatFragment)
                    },
                    onToken = { t ->
                        acc += t
                        a.updateLast(acc)
                        scrollToBottom()
                    },
                    onDone = { payload ->
                        val err = payload.optString("error")
                        val doneMsg = payload.optString("message")
                        when {
                            err.isNotBlank() && acc.isBlank() ->
                                a.updateLast("\u26a0\ufe0f $err")
                            err.isNotBlank() ->
                                a.updateLast(acc + "\n\n\u26a0\ufe0f $err")
                            acc.isBlank() && doneMsg.isNotBlank() ->
                                a.updateLast(doneMsg)
                            acc.isBlank() ->
                                a.updateLast("(no response)")
                        }
                        scrollToBottom(force = true)
                        host.saveChat(this@ChatFragment)
                    },
                )
            }
        }
    }

    private fun addPendingImage(dataUrl: String) {
        if (pendingImages.size >= 4) {
            toast("Max 4 images")
            return
        }
        val bmp = MediaItem.decodeDataUrl(dataUrl, 400)
        pendingImages.add(Img(dataUrl, bmp))
        addThumb(b.pendingStrip, bmp)
        b.attachStrip.visibility = View.VISIBLE
        b.btnAttach.isEnabled = pendingImages.size < 4
    }

    private fun clearPendingImages() {
        pendingImages.clear()
        b.pendingStrip.removeAllViews()
        b.attachStrip.visibility = View.GONE
        b.btnAttach.isEnabled = true
    }

    private fun addThumb(parent: LinearLayout, bmp: Bitmap?) {
        val dp = resources.displayMetrics.density
        val iv = ImageView(requireContext())
        val lp = LinearLayout.LayoutParams((56 * dp).toInt(), (56 * dp).toInt())
        lp.marginEnd = (6 * dp).toInt()
        iv.layoutParams = lp
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        iv.background = androidx.core.content.ContextCompat.getDrawable(
                    requireContext(), R.drawable.bg_bubble_user)
        bmp?.let { iv.setImageBitmap(it) }
        parent.addView(iv)
    }

    /* ---------------------------------------------------------------- */
    /* Sessions                                                          */
    /* ---------------------------------------------------------------- */

    private fun clearChat() {
        adapter?.clear()
        sessionId = ""
        host()?.let {
            it.sessionId = ""
            it.saveChat(this)
        }
        toast("New chat")
    }

    private fun showHistory() {
        thread {
            try {
                val o = runBlocking { Api.getObj("/chat/history") }
                val arr = o.optJSONArray("sessions") ?: JSONArray()
                val rows = mutableListOf<Pair<String, String>>()
                for (i in 0 until arr.length()) {
                    val s = arr.getJSONObject(i)
                    rows.add(s.optString("id") to s.optString("title"))
                }
                activity?.runOnUiThread { openHistoryDialog(rows) }
            } catch (e: Exception) {
                activity?.runOnUiThread { toast("History failed: ${e.message}") }
            }
        }
    }

    private fun openHistoryDialog(rows: List<Pair<String, String>>) {
        if (rows.isEmpty()) {
            toast("No sessions yet")
            return
        }
        val items = rows.map { (_, title) -> title }.toTypedArray()
        android.app.AlertDialog.Builder(requireContext())
            .setTitle("History")
            .setItems(items) { _, which ->
                val (sid, _) = rows[which]
                loadSession(sid)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Messages for persistence (called by the host). */
    fun snapshotMessages(): List<Msg> = adapter?.items?.toList() ?: emptyList()

    private fun loadSession(sid: String) {
        sessionId = sid
        host()?.sessionId = sid
        thread {
            try {
                val o = runBlocking { Api.getObj("/chat/messages/$sid") }
                val arr = o.optJSONArray("messages") ?: JSONArray()
                activity?.runOnUiThread {
                    val a = adapter ?: return@runOnUiThread
                    a.clear()
                    for (i in 0 until arr.length()) {
                        a.add(MessagesAdapter.fromJson(arr.getJSONObject(i)))
                    }
                    scrollToBottom(force = true)
                }
            } catch (e: Exception) {
                activity?.runOnUiThread { toast("Load failed: ${e.message}") }
            }
        }
    }

    /* ---------------------------------------------------------------- */
    /* Gallery search dialog                                             */
    /* ---------------------------------------------------------------- */

    private fun showGallerySearch() {
        val dlg = Dialog(requireContext())
        val gb = DialogGalleryBinding.inflate(layoutInflater)
        dlg.setContentView(gb.root)
        dlg.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        dlg.window?.setGravity(Gravity.CENTER)

        val results = gb.results
        results.layoutManager = LinearLayoutManager(requireContext())
        val mediaAdapter = MediaResultsAdapter(
            onAdd = { item ->
                thread {
                    val dataUrl = readUriAsDataUrl(item.uri)
                    activity?.runOnUiThread {
                        if (dataUrl == null) toast("Could not read ${item.name}")
                        else addPendingImage(dataUrl)
                    }
                }
            },
            onOpen = { item -> host()?.openUri(item.uri) },
            onShare = { item -> host()?.shareUri(item.uri) },
        )
        results.adapter = mediaAdapter

        gb.btnSearch.setOnClickListener {
            val q = gb.query.text.toString().trim()
            val date = gb.date.text.toString().trim()
            val dateParam = if (date.contains("yyyy")) "" else date
            gb.progress.visibility = View.VISIBLE
            gb.empty.visibility = View.GONE
            results.visibility = View.GONE
            thread {
                try {
                    val query = buildString {
                        if (q.isNotEmpty()) append("?q=" + java.net.URLEncoder.encode(q, "UTF-8"))
                        if (dateParam.isNotEmpty()) {
                            append(if (isEmpty()) "?" else "&")
                            append("date=" + java.net.URLEncoder.encode(dateParam, "UTF-8"))
                        }
                    }
                    val o = runBlocking { Api.getObj("/api/gallery$query") }
                    val arr = o.optJSONArray("results") ?: JSONArray()
                    val items = (0 until arr.length()).map {
                        MediaItem.fromJson(arr.getJSONObject(it))
                    }
                    activity?.runOnUiThread {
                        gb.progress.visibility = View.GONE
                        if (items.isEmpty()) {
                            gb.empty.visibility = View.VISIBLE
                        } else {
                            results.visibility = View.VISIBLE
                            mediaAdapter.setAll(items)
                        }
                    }
                } catch (e: Exception) {
                    activity?.runOnUiThread {
                        gb.progress.visibility = View.GONE
                        gb.empty.visibility = View.VISIBLE
                        gb.empty.text = "Error: ${e.message}"
                    }
                }
            }
        }

        gb.btnClear.setOnClickListener {
            gb.query.setText("")
            gb.date.setText("yyyy-MM-dd")
            mediaAdapter.setAll(emptyList())
            results.visibility = View.GONE
            gb.empty.visibility = View.GONE
        }

        dlg.show()
    }

    private fun readUriAsDataUrl(uri: String): String? {
        return try {
            val input = requireContext().contentResolver
                .openInputStream(android.net.Uri.parse(uri))
                ?: return null
            val bytes = input.use { it.readBytes() }
            if (bytes.size > 8 * 1024 * 1024) {
                activity?.runOnUiThread { toast("Image too large (>8MB)") }
                return null
            }
            val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            "data:image/jpeg;base64,$b64"
        } catch (e: Exception) {
            null
        }
    }

    /* ---------------------------------------------------------------- */
    /* View lifecycle                                                    */
    /* ---------------------------------------------------------------- */

    private fun scrollToBottom(force: Boolean = false) {
        val v = _b ?: return
        if (!force && !scrollAtBottom) return
        val count = adapter?.itemCount ?: 0
        if (count == 0) return
        v.list.post { v.list.scrollToPosition(count - 1) }
    }

    private fun toast(msg: String) {
        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        adapter = null
        _b = null
    }
}
