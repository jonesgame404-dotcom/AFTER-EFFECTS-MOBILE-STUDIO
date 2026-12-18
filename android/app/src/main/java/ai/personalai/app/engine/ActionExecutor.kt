package ai.personalai.app.engine

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import ai.personalai.app.MainActivity
import ai.personalai.app.media.MediaOps
import ai.personalai.app.services.NotificationReader
import ai.personalai.app.services.ScreenControlService
import ai.personalai.app.util.Img
import ai.personalai.app.util.Pending
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Executes a parsed [DeviceAction] against real Android APIs: verifies the
 * target exists (PackageManager / resolveActivity), requests permissions only
 * at the moment they are needed, asks confirmation for sensitive steps, and
 * reports an honest, verified result.
 */
class ActionExecutor(private val activity: MainActivity) {

    private val pm get() = activity.packageManager

    fun execute(action: DeviceAction, requestId: String) {
        try {
            when (action) {
                is DeviceAction.OpenApp -> openApp(action.target, requestId)
                is DeviceAction.SearchApps -> searchApps(action.query, requestId)
                is DeviceAction.OpenSettings -> openSettings(action.page, requestId)
                is DeviceAction.Dial -> dial(action.number, action.contactName, requestId)
                is DeviceAction.OpenContacts -> openContacts(requestId)
                is DeviceAction.TakePhoto -> takePhoto(action.front, requestId)
                is DeviceAction.TakeVideo -> takeVideo(false, requestId)
                is DeviceAction.PickPhotos -> pickPhotos(requestId)
                is DeviceAction.SearchPhotos -> searchPhotos(action.query, requestId)
                is DeviceAction.SetAlarm -> setAlarm(action, requestId)
                is DeviceAction.OpenMaps -> openMaps(action.query, requestId)
                is DeviceAction.BatteryStatus -> batteryStatus(requestId)
                is DeviceAction.NetworkStatus -> networkStatus(requestId)
                is DeviceAction.ReadNotifications -> readNotifications(requestId)
                is DeviceAction.GetLocation -> getLocation(requestId)
                is DeviceAction.A11yGlobal -> a11yGlobal(action.action, requestId)
            }
        } catch (e: Exception) {
            result(requestId, false, "Action failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun result(
        id: String,
        ok: Boolean,
        message: String,
        extra: JSONObject = JSONObject(),
    ) {
        extra.put("handled", true)
        extra.put("ok", ok)
        extra.put("message", message)
        Pending.complete(id, extra)
    }

    private fun needPermission(
        permission: String,
        id: String,
        then: () -> Unit,
    ) {
        if (ContextCompat.checkSelfPermission(activity, permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            then()
            return
        }
        activity.requestPermission(permission) { granted ->
            if (granted) {
                then()
            } else {
                val permanentlyDenied = !activity.canAskAgain(permission)
                val extra = JSONObject()
                if (permanentlyDenied) extra.put("needsSettings", "app")
                result(
                    id,
                    false,
                    if (permanentlyDenied) {
                        "Permission denied permanently — enable it in app settings to continue."
                    } else {
                        "Permission denied — I can't do that without it."
                    },
                    extra,
                )
            }
        }
    }

    private fun confirm(id: String, title: String, message: String, yes: () -> Unit) {
        activity.confirmAction(title, message) { approved ->
            if (approved) yes()
            else result(id, false, "Cancelled — nothing was done.")
        }
    }

    private fun canResolve(intent: Intent): Boolean =
        try {
            intent.resolveActivity(pm) != null
        } catch (e: Exception) {
            false
        }

    /** Verified launch: target resolvable + startActivity without exception. */
    private fun launchVerified(intent: Intent): Boolean {
        if (!canResolve(intent)) return false
        return try {
            activity.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun launchChooser(sendIntent: Intent): Boolean = try {
        activity.startActivity(Intent.createChooser(sendIntent, "Share"))
        true
    } catch (e: Exception) {
        false
    }

    // ------------------------------------------------------------------
    // 1. Open installed apps
    // ------------------------------------------------------------------

    private data class ResolvedApp(val label: String, val intent: Intent)

    private fun resolveApp(rawTarget: String): ResolvedApp? {
        val norm = rawTarget.trim().lowercase(Locale.ROOT)
        if (norm.isEmpty()) return null

        // Known alias → package candidates.
        ActionEngine.APP_ALIASES[norm]?.forEach { pkg ->
            launchIntentFor(pkg)?.let { intent ->
                return ResolvedApp(labelOf(pkg) ?: norm, intent)
            }
        }
        // Direct package name.
        launchIntentFor(norm)?.let { return ResolvedApp(labelOf(norm) ?: norm, it) }

        // Label search across launcher activities.
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = try {
            pm.queryIntentActivities(main, PackageManager.MATCH_ALL)
        } catch (e: Exception) {
            emptyList()
        }
        var best: ResolvedApp? = null
        var bestScore = 0
        for (ri in activities) {
            val label = ri.loadLabel(pm).toString()
            val ll = label.lowercase(Locale.ROOT)
            val pkg = ri.activityInfo.packageName
            val score = when {
                ll == norm -> 100
                pkg == norm -> 90
                ll.startsWith(norm) -> 70
                ll.contains(norm) -> 55
                pkg.contains(norm) -> 40
                else -> 0
            }
            if (score > bestScore) {
                bestScore = score
                val intent = Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClassName(pkg, ri.activityInfo.name)
                best = ResolvedApp(label, intent)
            }
        }
        return if (bestScore >= 55) best else null
    }

    private fun launchIntentFor(pkg: String): Intent? = try {
        pm.getLaunchIntentForPackage(pkg)
    } catch (e: Exception) {
        null
    }

    private fun labelOf(pkg: String): String? = try {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        null
    }

    private fun openApp(target: String, id: String) {
        // Special nouns that aren't plain packages.
        when (target.lowercase(Locale.ROOT)) {
            "settings" -> return openSettings(null, id)
            "phone", "dialer" -> return dial(null, null, id)
            "gallery" -> return pickPhotos(id)
            "contacts" -> return openContacts(id)
        }
        val resolved = resolveApp(target)
        if (resolved == null) {
            result(
                id,
                false,
                "I couldn't find an app called “$target” on this phone — " +
                    "it may not be installed.",
            )
            return
        }
        if (launchVerified(resolved.intent)) {
            result(id, true, "Opened ${resolved.label}.")
        } else {
            result(id, false, "Couldn't open ${resolved.label} — the app blocked launching.")
        }
    }

    private fun searchApps(query: String, id: String) {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val q = query.lowercase(Locale.ROOT)
        val matches = try {
            pm.queryIntentActivities(main, PackageManager.MATCH_ALL)
                .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
                .filter { it.first.lowercase(Locale.ROOT).contains(q) || it.second.contains(q) }
                .take(20)
        } catch (e: Exception) {
            emptyList()
        }
        if (matches.isEmpty()) {
            result(id, false, "No installed app matches “$query”.")
        } else {
            val names = matches.joinToString(", ") { it.first }
            val extra = JSONObject().put(
                "candidates",
                org.json.JSONArray(matches.map { JSONObject().put("label", it.first).put("package", it.second) }),
            )
            result(id, true, "Found ${matches.size} matching apps: $names", extra)
        }
    }

    // ------------------------------------------------------------------
    // 2. Settings pages
    // ------------------------------------------------------------------

    private fun settingsIntent(page: String?): Intent = when (page) {
        "wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
        "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        "sound" -> Intent(Settings.ACTION_SOUND_SETTINGS)
        "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
        "location" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        "apps" -> Intent(Settings.ACTION_APPLICATION_SETTINGS)
        else -> Intent(Settings.ACTION_SETTINGS)
    }

    private fun openSettings(page: String?, id: String) {
        val intent = settingsIntent(page)
        if (launchVerified(intent)) {
            val label = when (page) {
                null -> "Settings"
                else -> "${page.replaceFirstChar { it.uppercase() }} settings"
            }
            result(id, true, "Opened $label.")
        } else {
            result(id, false, "Couldn't open Settings on this device.")
        }
    }

    fun openAppSettingsPage() {
        try {
            activity.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.packageName, null),
                ),
            )
        } catch (e: Exception) { /* ignore */ }
    }

    // ------------------------------------------------------------------
    // 3. Dialer / contacts
    // ------------------------------------------------------------------

    private fun dial(number: String?, contactName: String?, id: String) {
        if (contactName != null && number == null) {
            resolveContactNumber(contactName, id) { found ->
                if (found == null) {
                    result(id, false, "No contact named “$contactName” found.")
                } else {
                    confirmDial(found.second, found.first, id)
                }
            }
            return
        }
        if (number == null) {
            // Just open the dialer.
            val intent = Intent(Intent.ACTION_DIAL)
            if (launchVerified(intent)) {
                result(id, true, "Opened the phone dialer.")
            } else {
                result(id, false, "No dialer app found on this phone.")
            }
            return
        }
        confirmDial(number, null, id)
    }

    private fun confirmDial(number: String, contactLabel: String?, id: String) {
        val pretty = if (contactLabel != null) "$contactLabel ($number)" else number
        confirm(id, "Call?", "Open the dialer for $pretty?") {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}"))
            if (launchVerified(intent)) {
                result(id, true, "Dialer ready for $pretty — press call to connect.")
            } else {
                result(id, false, "No dialer app found on this phone.")
            }
        }
    }

    private fun resolveContactNumber(
        name: String,
        requestId: String,
        then: (Pair<String, String>?) -> Unit,
    ) {
        needPermission(Manifest.permission.READ_CONTACTS, requestId) {
            val like = "%$name%"
            val cursor = try {
                activity.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ),
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                    arrayOf(like),
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
                )
            } catch (e: Exception) {
                null
            }
            if (cursor == null) {
                then(null)
            } else {
                cursor.use {
                    if (it.moveToFirst()) {
                        val display = it.getString(0) ?: name
                        val num = it.getString(1)
                        if (num.isNullOrEmpty()) then(null) else then(display to num)
                    } else {
                        then(null)
                    }
                }
            }
        }
    }

    private fun openContacts(id: String) {
        val intent = Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
        if (launchVerified(intent)) {
            result(id, true, "Opened Contacts.")
        } else {
            result(id, false, "No contacts app found on this phone.")
        }
    }

    // ------------------------------------------------------------------
    // 4. Camera / photos
    // ------------------------------------------------------------------

    private fun takePhoto(front: Boolean, id: String) {
        needPermission(Manifest.permission.CAMERA, id) {
            activity.mediaOps.takePhoto(front) { ok, dataUrl, message ->
                if (ok && dataUrl != null) {
                    val extra = JSONObject().put("images", org.json.JSONArray(listOf(dataUrl)))
                    result(id, true, message, extra)
                } else {
                    result(id, false, message)
                }
            }
        }
    }

    private fun takeVideo(front: Boolean, id: String) {
        needPermission(Manifest.permission.CAMERA, id) {
            activity.mediaOps.takeVideo(front) { ok, message ->
                result(id, ok, message)
            }
        }
    }

    private fun pickPhotos(id: String) {
        // Photo Picker needs no runtime permission on any supported API level.
        activity.mediaOps.pickPhotos { uris ->
            if (uris.isEmpty()) {
                result(id, false, "No photos selected.")
                return@pickPhotos
            }
            val images = org.json.JSONArray()
            for (uri in uris.take(4)) {
                Img.dataUrlFromUri(activity.contentResolver, uri)?.let { images.put(it) }
            }
            if (images.length() == 0) {
                result(id, false, "Couldn't read the selected photos.")
            } else {
                val extra = JSONObject().put("images", images)
                result(
                    id,
                    true,
                    "Attached ${images.length()} photo(s) — ask me anything about them.",
                    extra,
                )
            }
        }
    }

    private fun searchPhotos(query: String, id: String) {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        needPermission(permission, id) {
            val results = activity.mediaOps.searchMedia(query, limit = 24)
            if (results.isEmpty()) {
                result(id, false, "No photos match “$query”.")
            } else {
                val extra = JSONObject().put("results", org.json.JSONArray(results))
                result(
                    id,
                    true,
                    "Found ${results.size} photo(s) matching “$query”.",
                    extra,
                )
            }
        }
    }

    // ------------------------------------------------------------------
    // 5. Alarms / reminders
    // ------------------------------------------------------------------

    private fun setAlarm(action: DeviceAction.SetAlarm, id: String) {
        val time = String.format(Locale.US, "%02d:%02d", action.hour, action.minute)
        confirm(id, "Set alarm?", "Set an alarm for $time — “${action.label}”?") {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_MESSAGE, action.label)
                .putExtra(AlarmClock.EXTRA_HOUR, action.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, action.minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (launchVerified(intent)) {
                result(id, true, "Alarm set for $time (${action.label}).")
            } else {
                result(id, false, "No clock app found to set the alarm.")
            }
        }
    }

    // ------------------------------------------------------------------
    // 6. Maps / navigation
    // ------------------------------------------------------------------

    private fun openMaps(query: String, id: String) {
        val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(query)}"))
        val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(query)}"))
        val web = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode(query)}"),
        )
        val launched = launchVerified(nav) || launchVerified(geo) || launchVerified(web)
        if (launched) result(id, true, "Opening directions to $query.")
        else result(id, false, "No maps app found on this phone.")
    }

    // ------------------------------------------------------------------
    // 7. Device status (verified by real readings)
    // ------------------------------------------------------------------

    private fun batteryStatus(id: String) {
        val bm = activity.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val level = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        val status = when {
            level < 0 -> "unknown"
            charging -> "charging"
            else -> "on battery"
        }
        val pct = if (level in 0..100) "$level%" else "unknown level"
        result(
            id,
            level >= 0,
            "Battery: $pct · $status.",
            JSONObject().put("level", level).put("charging", charging),
        )
    }

    private fun networkStatus(id: String) {
        // Bluetooth state on API 31+ requires BLUETOOTH_CONNECT — ask for it
        // only now, because the user explicitly asked for the status.
        if (Build.VERSION.SDK_INT >= 31) {
            needPermission(Manifest.permission.BLUETOOTH_CONNECT, id) { readNetworkStatus(id) }
        } else {
            readNetworkStatus(id)
        }
    }

    private fun readNetworkStatus(id: String) {
        val wm = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        val wifiOn = wm.isWifiEnabled
        val wifiConnected = try {
            val info = wm.connectionInfo
            info != null && info.networkId != -1
        } catch (e: Exception) {
            false
        }
        val btOn = try {
            val bt = activity.getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager
            bt.adapter?.isEnabled == true
        } catch (e: SecurityException) {
            false // permission denied — reported honestly below
        } catch (e: Exception) {
            false
        }
        val wifi = when {
            !wifiOn -> "off"
            wifiConnected -> "on, connected"
            else -> "on, not connected"
        }
        val bt = if (btOn) "on" else "off"
        result(
            id,
            true,
            "Wi-Fi: $wifi · Bluetooth: $bt.",
            JSONObject().put("wifi", wifiOn).put("wifi_connected", wifiConnected).put("bluetooth", btOn),
        )
    }

    private fun readNotifications(id: String) {
        if (!NotificationReader.isEnabled(activity)) {
            val extra = JSONObject().put("needsSettings", "notifications")
            result(
                id,
                false,
                "Notification access is off. Enable Personal AI under " +
                    "Settings → Notification access, then ask me again.",
                extra,
            )
            return
        }
        val items = NotificationReader.latest(activity, 5)
        if (items.isEmpty()) {
            result(id, true, "You have no recent notifications.")
        } else {
            val lines = items.mapIndexed { i, n ->
                val pkg = n.optString("pkg").substringAfterLast('.')
                "${i + 1}. $pkg — ${n.optString("title")}: ${n.optString("text")}"
            }
            result(
                id,
                true,
                "Your latest notifications:\n" + lines.joinToString("\n"),
                JSONObject().put("notifications", org.json.JSONArray(items)),
            )
        }
    }

    private fun getLocation(id: String) {
        needPermission(Manifest.permission.ACCESS_FINE_LOCATION, id) {
            val lm = activity.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val provider = when {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                lm.isProviderEnabled(LocationManager.PASSIVE_PROVIDER) -> LocationManager.PASSIVE_PROVIDER
                else -> null
            }
            if (provider == null) {
                val extra = JSONObject().put("needsSettings", "location")
                result(id, false, "Location is turned off — enable it in settings.", extra)
                return@needPermission
            }
            fun report(loc: Location?) {
                if (loc == null) {
                    result(id, false, "Couldn't get a location fix — try outdoors or with Wi-Fi on.")
                } else {
                    val acc = if (loc.hasAccuracy()) " ±${loc.accuracy.toInt()}m" else ""
                    val msg = String.format(
                        Locale.US,
                        "You're at %.5f, %.5f%s.",
                        loc.latitude,
                        loc.longitude,
                        acc,
                    )
                    result(
                        id,
                        true,
                        msg,
                        JSONObject().put("lat", loc.latitude).put("lng", loc.longitude),
                    )
                }
            }
            val last = try {
                lm.getLastKnownLocation(provider)
            } catch (e: SecurityException) {
                null
            }
            if (last != null && (System.currentTimeMillis() - last.time) < 60_000) {
                report(last)
            } else {
                val handler = Handler(Looper.getMainLooper())
                var done = false
                val listener = object : android.location.LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (!done) { done = true; report(location) }
                    }
                }
                try {
                    lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                } catch (e: Exception) {
                    report(last)
                    return@needPermission
                }
                handler.postDelayed({
                    if (!done) {
                        done = true
                        try { lm.removeUpdates(listener) } catch (e: Exception) { /* ignore */ }
                        report(last)
                    }
                }, 8_000)
            }
        }
    }

    // ------------------------------------------------------------------
    // 8. Accessibility global actions (opt-in service only)
    // ------------------------------------------------------------------

    private fun a11yGlobal(action: String, id: String) {
        val service = ScreenControlService.instance
        if (service == null) {
            val extra = JSONObject().put("needsSettings", "accessibility")
            result(
                id,
                false,
                "Screen control is off. Enable “Personal AI screen control” " +
                    "in Accessibility settings first.",
                extra,
            )
            return
        }
        val ok = service.performGlobal(action)
        result(
            id,
            ok,
            if (ok) "Done — pressed ${action}." else "Couldn't perform “$action”.",
        )
    }

    // ------------------------------------------------------------------
    // 9. Share intents (confirmed by the user)
    // ------------------------------------------------------------------

    fun shareDataUrl(dataUrl: String, id: String) {
        confirm(id, "Share?", "Share this image with another app?") {
            val bytes = try {
                android.util.Base64.decode(
                    dataUrl.substringAfter("base64,", ""),
                    android.util.Base64.DEFAULT,
                )
            } catch (e: Exception) {
                null
            }
            if (bytes == null) {
                result(id, false, "Couldn't read the image to share.")
                return@confirm
            }
            val file = File(activity.cacheDir, "share").apply { mkdirs() }
            val out = File(file, "share-${System.currentTimeMillis()}.jpg")
            out.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", out)
            val intent = Intent(Intent.ACTION_SEND)
                .setType("image/jpeg")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (launchChooser(intent)) {
                result(id, true, "Sharing image.")
            } else {
                result(id, false, "No app available to share to.")
            }
        }
    }

    fun shareUri(uriString: String, id: String) {
        val uri = Uri.parse(uriString)
        confirm(id, "Share?", "Share this file with another app?") {
            val intent = Intent(Intent.ACTION_SEND)
                .setType(activity.contentResolver.getType(uri) ?: "*/*")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (launchChooser(intent)) {
                result(id, true, "Sharing file.")
            } else {
                result(id, false, "No app available to share to.")
            }
        }
    }

    fun shareText(text: String, id: String) {
        confirm(id, "Share?", "Share this text with another app?") {
            val intent = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text)
            if (launchChooser(intent)) {
                result(id, true, "Sharing text.")
            } else {
                result(id, false, "No app available to share to.")
            }
        }
    }

}
