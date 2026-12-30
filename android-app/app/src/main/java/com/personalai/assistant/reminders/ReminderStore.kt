package com.personalai.assistant.reminders

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reminders and routines the user set in the app, kept in the app's private, no-backup
 * storage (so a cloud backup never carries your reminders). Editing and deletion happen
 * in-app; nothing leaves the phone.
 */
data class Reminder(
    val id: String,
    var title: String,
    var at: Long,        // epoch millis it fires
    var repeat: String,  // "", "daily", "weekly", "weekdays"
    var enabled: Boolean,
    var note: String = "",
)

class ReminderStore(context: Context) {
    private val file = java.io.File(context.noBackupFilesDir, "reminders.json")

    @Synchronized
    fun all(): MutableList<Reminder> {
        if (!file.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(file.readText())
            val out = mutableListOf<Reminder>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Reminder(
                    id = o.optString("id"),
                    title = o.optString("title"),
                    at = o.optLong("at"),
                    repeat = o.optString("repeat"),
                    enabled = o.optBoolean("enabled", true),
                    note = o.optString("note"),
                ))
            }
            out
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    @Synchronized
    fun save(list: List<Reminder>) {
        val arr = JSONArray()
        for (r in list) arr.put(JSONObject().apply {
            put("id", r.id)
            put("title", r.title)
            put("at", r.at)
            put("repeat", r.repeat)
            put("enabled", r.enabled)
            put("note", r.note)
        })
        val next = java.io.File(file.path + ".new")
        next.writeText(arr.toString())
        if (!next.renameTo(file)) throw java.io.IOException("not saved")
    }

    fun upsert(r: Reminder): List<Reminder> {
        val all = all()
        val i = all.indexOfFirst { it.id == r.id }
        if (i >= 0) all[i] = r else all.add(r)
        save(all)
        return all
    }

    fun remove(id: String): List<Reminder> {
        val all = all().filterNot { it.id == id }.toMutableList()
        save(all)
        return all
    }
}
