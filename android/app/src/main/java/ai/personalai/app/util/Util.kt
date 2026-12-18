package ai.personalai.app.util

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/** Bridge request-id → callback (completed exactly once). */
object Pending {
    private val callbacks = ConcurrentHashMap<String, (JSONObject) -> Unit>()

    fun put(id: String, cb: (JSONObject) -> Unit) {
        callbacks[id] = cb
    }

    fun complete(id: String, result: JSONObject) {
        callbacks.remove(id)?.invoke(result)
    }

    fun fail(id: String, error: String) {
        callbacks.remove(id)?.invoke(JSONObject().put("error", error))
    }
}

/** Bitmap → downscaled JPEG data-URL helpers (keeps bridge payloads small). */
object Img {

    const val MAX_DIM = 1280

    fun scaledFromBytes(bytes: ByteArray, maxDim: Int = MAX_DIM): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    fun scaledFromStream(open: () -> InputStream?, maxDim: Int = MAX_DIM): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxDim)
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return open()?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    fun toDataUrl(bmp: Bitmap, quality: Int = 85): String {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        return "data:image/jpeg;base64,$b64"
    }

    fun dataUrlFromUri(resolver: ContentResolver, uri: Uri, maxDim: Int = MAX_DIM): String? {
        val bmp = scaledFromStream({ resolver.openInputStream(uri) }, maxDim) ?: return null
        return toDataUrl(bmp)
    }

    fun bytesFromUri(resolver: ContentResolver, uri: Uri, limitBytes: Int = 4_000_000): ByteArray? {
        return resolver.openInputStream(uri)?.use { ins ->
            val buf = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val n = ins.read(chunk)
                if (n <= 0) break
                total += n
                if (total > limitBytes) return null
                buf.write(chunk, 0, n)
            }
            buf.toByteArray()
        }
    }

    private fun sampleSize(w: Int, h: Int, maxDim: Int): Int {
        var sample = 1
        var nw = w
        var nh = h
        while (nw / 2 >= maxDim || nh / 2 >= maxDim) {
            sample *= 2
            nw /= 2
            nh /= 2
        }
        return sample
    }
}
