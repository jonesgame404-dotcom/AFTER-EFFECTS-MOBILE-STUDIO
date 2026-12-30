package com.personalai.assistant.plugins

import android.app.Activity
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin

@InvokeArg
class FilesArgs {
    var kind: String = "images"
    var query: String = ""
    var limit: Int = 50
}

/**
 * Photos, videos and local media, read through MediaStore with the user's permission.
 * Nothing is uploaded; results are file names/dates and a content URI the page can show.
 */
@TauriPlugin
class FilesPlugin(private val activity: Activity) : Plugin(activity) {

    @Command
    fun recent(invoke: Invoke) {
        val a = invoke.parseArgs(FilesArgs::class.java)
        val limit = a.limit.coerceIn(1, 200)
        val out = JSArray()
        val collection: Uri = if (a.kind == "videos") MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
        )
        val sort = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
        // Optional name filter ("search my photos for beach") — applied here, not in SQL, so no
        // user text ever reaches the query string.
        val want = a.query.trim().lowercase()
        var cursor: Cursor? = null
        try {
            cursor = activity.contentResolver.query(collection, projection, null, null, sort)
            if (cursor != null) {
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                var n = 0
                while (cursor.moveToNext() && n < limit) {
                    val name = cursor.getString(nameCol) ?: ""
                    if (want.isNotEmpty() && !name.lowercase().contains(want)) continue
                    val id = cursor.getLong(idCol)
                    val uri = Uri.withAppendedPath(collection, id.toString())
                    out.put(JSObject().apply {
                        put("uri", uri.toString())
                        put("name", name)
                        put("date", cursor.getLong(dateCol) * 1000L)
                        put("size", cursor.getLong(sizeCol))
                        put("mime", cursor.getString(mimeCol) ?: "")
                    })
                    n++
                }
            }
            invoke.resolve(JSObject().apply { put("items", out) })
        } catch (e: SecurityException) {
            invoke.reject("Android needs photo permission for that")
        } catch (e: Exception) {
            invoke.reject("Couldn't read media")
        } finally {
            cursor?.close()
        }
    }

    /**
     * Find files on this phone by name through MediaStore.Files (documents, audio, downloads
     * that are indexed). Returns names and content URIs only; nothing is opened or sent.
     */
    @Command
    fun search(invoke: Invoke) {
        val a = invoke.parseArgs(FilesArgs::class.java)
        val want = a.query.trim().lowercase()
        if (want.length < 2) return invoke.reject("Type at least two letters to search for")
        val limit = a.limit.coerceIn(1, 100)
        val out = JSArray()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
        )
        val sel = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%$want%")
        var cursor: Cursor? = null
        try {
            cursor = activity.contentResolver.query(collection, projection, sel, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")
            if (cursor != null) {
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                var n = 0
                while (cursor.moveToNext() && n < limit) {
                    val id = cursor.getLong(idCol)
                    out.put(JSObject().apply {
                        put("uri", Uri.withAppendedPath(collection, id.toString()).toString())
                        put("name", cursor.getString(nameCol) ?: "")
                        put("date", cursor.getLong(dateCol) * 1000L)
                        put("size", cursor.getLong(sizeCol))
                        put("mime", cursor.getString(mimeCol) ?: "")
                    })
                    n++
                }
            }
            invoke.resolve(JSObject().apply { put("items", out) })
        } catch (e: SecurityException) {
            invoke.reject("Android needs permission to read files for that")
        } catch (e: Exception) {
            invoke.reject("Couldn't search files")
        } finally {
            cursor?.close()
        }
    }

    /** Opens the system picker for a photo (the user chooses; no permission needed). */
    @Command
    fun pick(invoke: Invoke) {
        try {
            val intent = Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                type = "image/*"
            }
            activity.startActivity(intent)
            invoke.resolve()
        } catch (_: Exception) {
            invoke.reject("No gallery app")
        }
    }
}
