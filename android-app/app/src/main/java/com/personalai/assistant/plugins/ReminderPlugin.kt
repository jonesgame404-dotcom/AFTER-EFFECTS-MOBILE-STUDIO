package com.personalai.assistant.plugins

import android.app.Activity
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import com.personalai.assistant.reminders.Reminder
import com.personalai.assistant.reminders.ReminderScheduler
import com.personalai.assistant.reminders.ReminderStore
import java.util.UUID

@InvokeArg
class ReminderArgs {
    var id: String = ""
    var title: String = ""
    var at: Long = 0
    var repeat: String = ""
    var enabled: Boolean = true
    var note: String = ""
}

/**
 * Reminders: add, edit, delete and list — kept in private, no-backup storage and scheduled with
 * Android's AlarmManager so they ring with the app closed and after a reboot.
 */
@TauriPlugin
class ReminderPlugin(private val activity: Activity) : Plugin(activity) {
    private val store by lazy { ReminderStore(activity) }

    private fun view(r: Reminder): JSObject = JSObject().apply {
        put("id", r.id)
        put("title", r.title)
        put("at", r.at)
        put("repeat", r.repeat)
        put("enabled", r.enabled)
        put("note", r.note)
    }

    private fun resolveAll(invoke: Invoke) {
        val arr = JSArray()
        store.all().sortedBy { it.at }.forEach { arr.put(view(it)) }
        invoke.resolve(JSObject().apply { put("reminders", arr) })
    }

    @Command
    fun list(invoke: Invoke) = resolveAll(invoke)

    @Command
    fun add(invoke: Invoke) {
        val a = invoke.parseArgs(ReminderArgs::class.java)
        if (a.title.isBlank()) return invoke.reject("A reminder needs a title")
        if (a.at <= System.currentTimeMillis()) return invoke.reject("Pick a time in the future")
        val r = Reminder(
            id = if (a.id.isNotBlank()) a.id else UUID.randomUUID().toString(),
            title = a.title.trim().take(140),
            at = a.at,
            repeat = a.repeat,
            enabled = true,
            note = a.note.take(300),
        )
        store.upsert(r)
        ReminderScheduler.ensureChannel(activity)
        ReminderScheduler.schedule(activity, r)
        resolveAll(invoke)
    }

    @Command
    fun update(invoke: Invoke) {
        val a = invoke.parseArgs(ReminderArgs::class.java)
        if (a.id.isBlank()) return invoke.reject("Missing id")
        val r = Reminder(
            id = a.id,
            title = a.title.trim().take(140),
            at = a.at,
            repeat = a.repeat,
            enabled = a.enabled,
            note = a.note.take(300),
        )
        store.upsert(r)
        ReminderScheduler.schedule(activity, r)
        resolveAll(invoke)
    }

    @Command
    fun remove(invoke: Invoke) {
        val id = invoke.parseArgs(ReminderArgs::class.java).id
        val r = store.all().firstOrNull { it.id == id }
        if (r != null) ReminderScheduler.cancel(activity, r.id, r.title)
        store.remove(id)
        resolveAll(invoke)
    }
}
