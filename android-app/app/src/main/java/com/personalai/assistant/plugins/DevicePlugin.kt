package com.personalai.assistant.plugins

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin

@InvokeArg
class DeviceArgs {
    var action: String = ""
    var query: String = ""
    var number: String = ""
    var text: String = ""
    var app: String = ""
    var on: Boolean = false
    var page: String = ""
}

/**
 * Full supported Android phone control using official APIs only: app list/launch, battery and
 * device info, Wi-Fi/Bluetooth/settings pages, flashlight, dialer (user presses call), SMS
 * composer (user presses send), camera intent. Everything here runs with user-granted
 * permissions or plain public APIs; nothing bypasses Android's security model.
 */
@TauriPlugin
class DevicePlugin(private val activity: Activity) : Plugin(activity) {

    @Command
    fun info(invoke: Invoke) {
        val bm = activity.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val capacity = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        val batteryIntent = activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val health = batteryIntent?.getIntExtra(android.os.BatteryManager.EXTRA_HEALTH, -1) ?: -1
        val out = JSObject()
        out.put("battery", capacity)
        out.put("charging", charging)
        out.put("temperature", if (temp >= 0) temp / 10.0 else -1.0)
        out.put("health", health)
        out.put("model", Build.MODEL)
        out.put("manufacturer", Build.MANUFACTURER)
        out.put("device", Build.DEVICE)
        out.put("android", Build.VERSION.RELEASE)
        out.put("sdk", Build.VERSION.SDK_INT)
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        out.put("totalRamMb", (mi.totalMem / (1024 * 1024)).toInt())
        out.put("availRamMb", (mi.availMem / (1024 * 1024)).toInt())
        val dm = android.os.StatFs(activity.filesDir.path)
        out.put("freeStorageMb", ((dm.availableBytes) / (1024 * 1024)).toInt())
        invoke.resolve(out)
    }

    @Command
    fun apps(invoke: Invoke) {
        val pm = activity.packageManager
        val apps = JSArray()
        val seen = HashSet<String>()
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
            .forEach { ri ->
                val pkg = ri.activityInfo.packageName
                if (seen.add(pkg)) {
                    apps.put(JSObject().apply {
                        put("label", ri.loadLabel(pm).toString())
                        put("pkg", pkg)
                    })
                }
            }
        invoke.resolve(JSObject().apply { put("apps", apps) })
    }

    @Command
    fun launch(invoke: Invoke) {
        val a = invoke.parseArgs(DeviceArgs::class.java)
        val want = a.app.trim().lowercase()
        if (want.isEmpty()) return invoke.reject("No app named")
        val pm = activity.packageManager
        val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val hit = list.firstOrNull { it.loadLabel(pm).toString().lowercase() == want }
            ?: list.filter { it.loadLabel(pm).toString().lowercase().startsWith("$want ") }.minByOrNull { it.loadLabel(pm).toString().length }
        val pkg = hit?.activityInfo?.packageName ?: want.ifBlank { return invoke.reject("No app named") }
        val intent = pm.getLaunchIntentForPackage(pkg) ?: return invoke.reject("App not installed")
        try {
            activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            invoke.resolve(JSObject().apply { put("launched", hit?.loadLabel(pm)?.toString() ?: pkg) })
        } catch (_: Exception) {
            invoke.reject("Couldn't open that app")
        }
    }

    @Command
    fun page(invoke: Invoke) {
        val p = invoke.parseArgs(DeviceArgs::class.java).page
        val action = PAGES[p] ?: return invoke.reject("Unknown settings page")
        try {
            activity.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            invoke.resolve()
        } catch (_: Exception) {
            invoke.reject("This phone doesn't have that settings page")
        }
    }

    @Command
    fun torch(invoke: Invoke) {
        val a = invoke.parseArgs(DeviceArgs::class.java)
        val cm = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        try {
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
                ?: return invoke.reject("This phone has no flashlight")
            cm.setTorchMode(id, a.on)
            invoke.resolve(JSObject().apply { put("on", a.on) })
        } catch (_: Exception) {
            invoke.reject("The camera is busy")
        }
    }

    /** Opens the dialer with the number — the user presses call, never auto-dialled. */
    @Command
    fun dial(invoke: Invoke) {
        val number = invoke.parseArgs(DeviceArgs::class.java).number.filter { it.isDigit() || it == '+' }
        if (number.length < 3) return invoke.reject("No number")
        try {
            activity.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            invoke.resolve()
        } catch (_: Exception) {
            invoke.reject("No dialer app")
        }
    }

    /** Opens the SMS composer pre-filled — the user presses send. */
    @Command
    fun sms(invoke: Invoke) {
        val a = invoke.parseArgs(DeviceArgs::class.java)
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(a.number))).apply {
            if (a.text.isNotBlank()) putExtra("sms_body", a.text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            activity.startActivity(intent)
            invoke.resolve()
        } catch (_: Exception) {
            invoke.reject("No messaging app")
        }
    }

    /** Opens the system camera app (photo intent). */
    @Command
    fun camera(invoke: Invoke) {
        try {
            activity.startActivity(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            invoke.resolve()
        } catch (_: Exception) {
            invoke.reject("No camera app")
        }
    }

    /** Looks things up with the browser or maps. */
    @Command
    fun openurl(invoke: Invoke) {
        val url = invoke.parseArgs(DeviceArgs::class.java).query
        if (url.isBlank()) return invoke.reject("Nothing to open")
        val uri = if (url.startsWith("http://") || url.startsWith("https://")) Uri.parse(url) else Uri.parse("https://www.google.com/search?q=" + Uri.encode(url))
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            invoke.resolve()
        } catch (_: Exception) {
            invoke.reject("No browser")
        }
    }

    companion object {
        private val PAGES = mapOf(
            "main" to Settings.ACTION_SETTINGS,
            "wifi" to Settings.ACTION_WIFI_SETTINGS,
            "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "display" to Settings.ACTION_DISPLAY_SETTINGS,
            "sound" to Settings.ACTION_SOUND_SETTINGS,
            "battery" to Intent.ACTION_POWER_USAGE_SUMMARY,
            "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
            "apps" to Settings.ACTION_APPLICATION_SETTINGS,
            "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "notifications" to "android.settings.ALL_APPS_NOTIFICATION_SETTINGS",
            "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "lockscreen" to Settings.ACTION_SECURITY_SETTINGS,
            "data" to Settings.ACTION_DATA_USAGE_SETTINGS,
            "nfc" to Settings.ACTION_NFC_SETTINGS,
            "airplane" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
            "hotspot" to Settings.ACTION_WIRELESS_SETTINGS,
        )
    }
}
