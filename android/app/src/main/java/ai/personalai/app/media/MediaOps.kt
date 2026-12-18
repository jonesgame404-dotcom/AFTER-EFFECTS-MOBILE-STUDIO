package ai.personalai.app.media

import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import ai.personalai.app.MainActivity
import ai.personalai.app.util.Img
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Real media integration: Android Photo Picker / GET_CONTENT, MediaStore
 * capture (photos land in the public gallery), MediaStore search with
 * thumbnails, and Storage Access Framework folder browsing.
 */
class MediaOps(private val activity: MainActivity) {

    private var pickCb: ((List<Uri>) -> Unit)? = null
    private var cameraCb: ((Boolean, String?, String) -> Unit)? = null
    private var videoCb: ((Boolean, String) -> Unit)? = null
    private var pendingCaptureUri: Uri? = null
    private var pendingCaptureIsVideo = false
    private var treeCb: ((Uri?) -> Unit)? = null
    private var docCb: ((Uri?) -> Unit)? = null

    // ------------------------------------------------------------------
    // Photo Picker
    // ------------------------------------------------------------------

    fun pickPhotos(cb: (List<Uri>) -> Unit) {
        pickCb = cb
        activity.launchPhotoPicker()
    }

    fun onPhotoPicked(uris: List<Uri>) {
        val cb = pickCb
        pickCb = null
        cb?.invoke(uris)
    }

    fun dataUrlsFrom(uris: List<Uri>, max: Int = 4): List<String> {
        val out = mutableListOf<String>()
        for (uri in uris) {
            if (out.size >= max) break
            Img.dataUrlFromUri(activity.contentResolver, uri)?.let { out.add(it) }
        }
        return out
    }

    // ------------------------------------------------------------------
    // Camera capture (photo / video) via system camera, saved to gallery
    // ------------------------------------------------------------------

    fun takePhoto(front: Boolean, cb: (Boolean, String?, String) -> Unit) {
        cameraCb = cb
        pendingCaptureIsVideo = false
        val uri = createCaptureUri(video = false) ?: run {
            cameraCb = null
            cb(false, null, "Couldn't prepare storage for the photo.")
            return
        }
        pendingCaptureUri = uri
        activity.launchCamera(front, uri)
    }

    fun takeVideo(front: Boolean, cb: (Boolean, String) -> Unit) {
        videoCb = cb
        pendingCaptureIsVideo = true
        val uri = createCaptureUri(video = true) ?: run {
            videoCb = null
            cb(false, "Couldn't prepare storage for the video.")
            return
        }
        pendingCaptureUri = uri
        activity.launchVideo(front, uri)
    }

    fun onCameraResult(ok: Boolean) {
        val uri = pendingCaptureUri
        val isVideo = pendingCaptureIsVideo
        pendingCaptureUri = null
        if (isVideo) {
            val cb = videoCb
            videoCb = null
            if (!ok) {
                uri?.let { deleteQuietly(it) }
                cb?.invoke(false, "Video capture cancelled.")
                return
            }
            val name = displayName(uri)
            cb?.invoke(true, "Video saved to gallery: ${name ?: "video"}")
            return
        }
        val cb = cameraCb
        cameraCb = null
        if (!ok) {
            uri?.let { deleteQuietly(it) }
            cb?.invoke(false, null, "Photo capture cancelled.")
            return
        }
        if (uri == null) {
            cb?.invoke(false, null, "Photo capture failed — no file was written.")
            return
        }
        clearPendingFlag(uri)
        val dataUrl = Img.dataUrlFromUri(activity.contentResolver, uri)
        if (dataUrl == null) {
            cb?.invoke(false, null, "Photo captured but couldn't be read back.")
        } else {
            cb?.invoke(true, dataUrl, "Photo captured.")
        }
    }

    private fun createCaptureUri(video: Boolean): Uri? {
        val mime = if (video) "video/mp4" else "image/jpeg"
        val ext = if (video) "mp4" else "jpg"
        val name = "PA_${System.currentTimeMillis()}.$ext"
        return if (Build.VERSION.SDK_INT >= 29) {
            val collection = if (video) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                val dir = if (video) {
                    Environment.DIRECTORY_MOVIES
                } else {
                    Environment.DIRECTORY_PICTURES
                }
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "$dir/PersonalAI",
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            activity.contentResolver.insert(collection, values)
        } else {
            val base = if (video) {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            } else {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            }
            val dir = File(base, "PersonalAI")
            dir.mkdirs()
            val file = File(dir, name)
            try {
                androidx.core.content.FileProvider.getUriForFile(
                    activity,
                    "${activity.packageName}.fileprovider",
                    file,
                )
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun clearPendingFlag(uri: Uri) {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                activity.contentResolver.update(uri, values, null, null)
            } catch (e: Exception) { /* best effort */ }
        }
    }

    private fun deleteQuietly(uri: Uri) {
        try {
            activity.contentResolver.delete(uri, null, null)
        } catch (e: Exception) { /* best effort */ }
        // Pre-29 file-backed URIs: also remove the physical file.
        if (Build.VERSION.SDK_INT < 29) {
            try {
                val path = activity.contentResolver.query(
                    uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null,
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                path?.let { File(it).delete() }
            } catch (e: Exception) { /* best effort */ }
        }
    }

    private fun displayName(uri: Uri?): String? {
        if (uri == null) return null
        return try {
            activity.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------
    // MediaStore search (filename + date) with thumbnails
    // ------------------------------------------------------------------

    fun searchMedia(query: String, limit: Int = 24): List<JSONObject> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val matches = mutableListOf<JSONObject>()

        fun collect(cursor: android.database.Cursor) {
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val dateIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            while (cursor.moveToNext() && matches.size < limit) {
                val id = cursor.getLong(idIdx)
                val name = cursor.getString(nameIdx) ?: continue
                val dateSec = cursor.getLong(dateIdx)
                val size = cursor.getLong(sizeIdx)
                val uri = ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    id,
                )
                val thumb = Img.dataUrlFromUri(activity.contentResolver, uri, maxDim = 320)
                matches.add(
                    JSONObject()
                        .put("uri", uri.toString())
                        .put("name", name)
                        .put("date", dateFmt.format(Date(dateSec * 1000)))
                        .put("size", size)
                        .put("thumb", thumb ?: ""),
                )
            }
        }

        // Phase 1: filename match.
        try {
            activity.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.DATE_ADDED,
                    MediaStore.MediaColumns.SIZE,
                ),
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                arrayOf("%$q%"),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC",
            )?.use { collect(it) }
        } catch (e: Exception) { /* fall through to date search */ }

        // Phase 2: date match (year, "2024-12", month name…).
        if (matches.isEmpty()) {
            val lower = q.lowercase(Locale.ROOT)
            try {
                activity.contentResolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(
                        MediaStore.MediaColumns._ID,
                        MediaStore.MediaColumns.DISPLAY_NAME,
                        MediaStore.MediaColumns.DATE_ADDED,
                        MediaStore.MediaColumns.SIZE,
                    ),
                    null,
                    null,
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC",
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val dateIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                    val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                    val monthFmt = SimpleDateFormat("MMMM yyyy", Locale.US)
                    while (cursor.moveToNext() && matches.size < limit) {
                        val date = Date(cursor.getLong(dateIdx) * 1000)
                        val iso = dateFmt.format(date)
                        val month = monthFmt.format(date).lowercase(Locale.ROOT)
                        if (iso.contains(q) || month.contains(lower)) {
                            val id = cursor.getLong(idIdx)
                            val uri = ContentUris.withAppendedId(
                                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                                id,
                            )
                            val thumb = Img.dataUrlFromUri(activity.contentResolver, uri, maxDim = 320)
                            matches.add(
                                JSONObject()
                                    .put("uri", uri.toString())
                                    .put("name", cursor.getString(nameIdx) ?: iso)
                                    .put("date", iso)
                                    .put("size", cursor.getLong(sizeIdx))
                                    .put("thumb", thumb ?: ""),
                            )
                        }
                    }
                }
            } catch (e: Exception) { /* return what we have */ }
        }
        return matches
    }

    fun openInGallery(uriString: String): Boolean = try {
        val uri = Uri.parse(uriString)
        val mime = activity.contentResolver.getType(uri) ?: "image/*"
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }

    fun mediaToChat(uriString: String): String? =
        Img.dataUrlFromUri(activity.contentResolver, Uri.parse(uriString))

    // ------------------------------------------------------------------
    // Storage Access Framework: browse user-authorized folders
    // ------------------------------------------------------------------

    fun pickFolder(cb: (Uri?) -> Unit) {
        treeCb = cb
        activity.launchTreePicker()
    }

    fun onTreePicked(uri: Uri?, ok: Boolean) {
        val cb = treeCb
        treeCb = null
        if (ok && uri != null) {
            try {
                activity.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (e: Exception) { /* some providers don't persist */ }
            cb?.invoke(uri)
        } else {
            cb?.invoke(null)
        }
    }

    fun pickDocument(cb: (Uri?) -> Unit) {
        docCb = cb
        activity.launchDocPicker()
    }

    fun onDocPicked(uri: Uri?, ok: Boolean) {
        val cb = docCb
        docCb = null
        cb?.invoke(if (ok) uri else null)
    }

    fun listFolder(treeUriString: String): List<JSONObject> {
        val tree = DocumentFile.fromTreeUri(activity, Uri.parse(treeUriString))
            ?: return emptyList()
        val out = mutableListOf<JSONObject>()
        val files = tree.listFiles()
        files.sortBy { it.name?.lowercase(Locale.ROOT) ?: "" }
        for (f in files.take(200)) {
            out.add(
                JSONObject()
                    .put("name", f.name ?: "file")
                    .put("isDir", f.isDirectory)
                    .put("uri", f.uri.toString())
                    .put("size", f.length())
                    .put("mime", f.type ?: ""),
            )
        }
        return out
    }

    /** Read a SAF file: images → data URL, text/small → string, else null. */
    fun readFile(uriString: String): JSONObject? {
        val uri = Uri.parse(uriString)
        val resolver = activity.contentResolver
        val mime = resolver.getType(uri) ?: ""
        val out = JSONObject().put("uri", uriString)
        try {
            if (mime.startsWith("image/")) {
                Img.dataUrlFromUri(resolver, uri)?.let { return out.put("dataUrl", it) }
                return null
            }
            val bytes = Img.bytesFromUri(resolver, uri, limitBytes = 512_000) ?: return null
            val name = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "file"
            out.put("name", name).put("mime", mime)
            if (mime.startsWith("text/") || mime.contains("json") || mime.contains("xml") ||
                mime.isEmpty()
            ) {
                out.put("text", String(bytes, Charsets.UTF_8))
            } else {
                out.put("size", bytes.size)
            }
            return out
        } catch (e: Exception) {
            return null
        }
    }

}
