package ai.personalai.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.method.LinkMovementMethod
import android.util.Base64
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import ai.personalai.app.R
import org.json.JSONArray
import org.json.JSONObject

/* ------------------------------------------------------------------ */
/* Chat messages                                                       */
/* ------------------------------------------------------------------ */

data class Img(val dataUrl: String, val bmp: Bitmap?)

data class Msg(
    var role: String,
    var text: String,
    val images: MutableList<Img> = mutableListOf(),
    var meta: String? = null,
    var failed: Boolean = false,
)

class MessagesAdapter(
    private val onShareImage: (String) -> Unit,
) : RecyclerView.Adapter<MessagesAdapter.VH>() {

    val items = mutableListOf<Msg>()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val avatar: TextView = v.findViewById(R.id.avatar)
        val bubble: TextView = v.findViewById(R.id.bubble)
        val imagesRow: LinearLayout = v.findViewById(R.id.images_row)
        val meta: TextView = v.findViewById(R.id.meta)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_message, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val msg = items[position]
        holder.avatar.text = if (msg.role == "user") "🧑" else "🧠"
        if (msg.role == "user") {
            holder.bubble.text = msg.text
            holder.bubble.setBackgroundResource(R.drawable.bg_bubble_user)
            holder.bubble.movementMethod = null
        } else {
            holder.bubble.text = Markdown.render(msg.text)
            holder.bubble.setBackgroundResource(R.drawable.bg_bubble_ai)
            holder.bubble.movementMethod = LinkMovementMethod.getInstance()
        }

        holder.imagesRow.removeAllViews()
        if (msg.images.isEmpty()) {
            holder.imagesRow.visibility = View.GONE
        } else {
            holder.imagesRow.visibility = View.VISIBLE
            val dp = holder.itemView.resources.displayMetrics.density
            for (img in msg.images) {
                val iv = ImageView(holder.itemView.context)
                val lp = LinearLayout.LayoutParams((120 * dp).toInt(), (120 * dp).toInt())
                lp.marginEnd = (8 * dp).toInt()
                iv.layoutParams = lp
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.background = holder.itemView.context.getDrawable(R.drawable.bg_bubble_ai)
                img.bmp?.let { iv.setImageBitmap(it) }
                iv.setOnLongClickListener {
                    onShareImage(img.dataUrl)
                    true
                }
                holder.imagesRow.addView(iv)
            }
        }

        if (msg.meta != null) {
            holder.meta.visibility = View.VISIBLE
            holder.meta.text = msg.meta
        } else {
            holder.meta.visibility = View.GONE
        }
    }

    companion object {
        /** Rebuild a stored/sent message from the server JSON shape. */
        fun fromJson(o: JSONObject): Msg {
            val role = o.optString("role", "assistant")
            val text = o.optString("text", o.optString("content", ""))
            val images = mutableListOf<Img>()
            val arr = o.optJSONArray("images") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val du = arr.optString(i)
                if (du.isBlank()) continue
                images.add(Img(du, MediaItem.decodeDataUrl(du, 400)))
            }
            return Msg(role, text, images)
        }
    }

    fun add(msg: Msg): Int {
        items.add(msg)
        notifyItemInserted(items.size - 1)
        return items.size - 1
    }

    fun updateLast(text: String) {
        if (items.isEmpty()) return
        val i = items.size - 1
        items[i].text = text
        notifyItemChanged(i)
    }

    fun lastOrNull(): Msg? = items.lastOrNull()

    fun setMetaLast(meta: String) {
        if (items.isEmpty()) return
        val i = items.size - 1
        items[i].meta = meta
        notifyItemChanged(i)
    }

    fun clear() {
        val n = items.size
        items.clear()
        notifyItemRangeRemoved(0, n)
    }
}

/* ------------------------------------------------------------------ */
/* Voice transcript                                                    */
/* ------------------------------------------------------------------ */

class TranscriptAdapter : RecyclerView.Adapter<TranscriptAdapter.VH>() {

    val items = mutableListOf<Pair<String, String>>() // role → text

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val text: TextView = v.findViewById(R.id.text)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_transcript, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val (role, text) = items[position]
        val prefix = if (role == "user") "🧑 " else "🧠 "
        holder.text.text = prefix + text
        holder.text.setTextColor(
            androidx.core.content.ContextCompat.getColor(
                holder.itemView.context,
                if (role == "user") R.color.text else R.color.accent_light,
            ),
        )
    }

    fun add(role: String, text: String) {
        items.add(role to text)
        notifyItemInserted(items.size - 1)
    }

    fun updateLast(text: String) {
        if (items.isEmpty()) return
        val i = items.size - 1
        items[i] = items[i].first to text
        notifyItemChanged(i)
    }

    fun clear() {
        val n = items.size
        items.clear()
        notifyItemRangeRemoved(0, n)
    }
}

/* ------------------------------------------------------------------ */
/* Memory                                                              */
/* ------------------------------------------------------------------ */

data class MemoryItem(val text: String, val source: String)

class MemoryAdapter(
    private val onDelete: (MemoryItem) -> Unit,
) : RecyclerView.Adapter<MemoryAdapter.VH>() {

    val items = mutableListOf<MemoryItem>()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val text: TextView = v.findViewById(R.id.text)
        val source: TextView = v.findViewById(R.id.source)
        val del: View = v.findViewById(R.id.btn_del)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_memory, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.text.text = item.text
        holder.source.text = item.source
        holder.del.setOnClickListener { onDelete(item) }
    }

    fun setAll(list: List<MemoryItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }
}

/* ------------------------------------------------------------------ */
/* Skills                                                              */
/* ------------------------------------------------------------------ */

data class SkillItem(
    val name: String,
    val version: String,
    val desc: String,
    val tags: String,
)

class SkillsAdapter : RecyclerView.Adapter<SkillsAdapter.VH>() {

    val items = mutableListOf<SkillItem>()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.name)
        val version: TextView = v.findViewById(R.id.version)
        val desc: TextView = v.findViewById(R.id.desc)
        val tags: TextView = v.findViewById(R.id.tags)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_skill, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.name.text = item.name
        holder.version.text = item.version
        holder.desc.text = item.desc
        holder.tags.text = item.tags
    }

    fun setAll(list: List<SkillItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }
}

/* ------------------------------------------------------------------ */
/* Gallery search results                                             */
/* ------------------------------------------------------------------ */

data class MediaItem(
    val uri: String,
    val name: String,
    val date: String,
    val size: Long,
    val thumbBmp: Bitmap?,
) {
    companion object {
        fun fromJson(o: JSONObject): MediaItem {
            val thumb = o.optString("thumb", "")
            val bmp = if (thumb.startsWith("data:image")) decodeDataUrl(thumb, 320) else null
            return MediaItem(
                uri = o.optString("uri"),
                name = o.optString("name"),
                date = o.optString("date"),
                size = o.optLong("size"),
                thumbBmp = bmp,
            )
        }

        fun decodeDataUrl(dataUrl: String, maxDim: Int): Bitmap? {
            return try {
                val b64 = dataUrl.substringAfter("base64,", "")
                val bytes = Base64.decode(b64, Base64.NO_WRAP)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0) return null
                var sample = 1
                var w = bounds.outWidth
                var h = bounds.outHeight
                while (w / 2 >= maxDim || h / 2 >= maxDim) {
                    sample *= 2
                    w /= 2
                    h /= 2
                }
                BitmapFactory.decodeByteArray(
                    bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample },
                )
            } catch (e: Exception) {
                null
            }
        }
    }
}

class MediaResultsAdapter(
    private val onAdd: (MediaItem) -> Unit,
    private val onOpen: (MediaItem) -> Unit,
    private val onShare: (MediaItem) -> Unit,
) : RecyclerView.Adapter<MediaResultsAdapter.VH>() {

    val items = mutableListOf<MediaItem>()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById(R.id.thumb)
        val name: TextView = v.findViewById(R.id.name)
        val date: TextView = v.findViewById(R.id.date)
        val add: View = v.findViewById(R.id.btn_add)
        val open: View = v.findViewById(R.id.btn_open)
        val share: View = v.findViewById(R.id.btn_share)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_media, parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.name.text = item.name
        holder.date.text =
            "${item.date} · ${maxOf(1, item.size / 1024)} KB"
        holder.thumb.setImageBitmap(item.thumbBmp)
        holder.add.setOnClickListener { onAdd(item) }
        holder.open.setOnClickListener { onOpen(item) }
        holder.share.setOnClickListener { onShare(item) }
    }

    fun setAll(list: List<MediaItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }
}
