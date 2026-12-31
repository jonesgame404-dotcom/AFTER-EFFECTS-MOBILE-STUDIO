package com.ultron.phone

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.util.concurrent.Executors
import org.json.JSONArray

@InvokeArg
class ChromeJobArgs {
    var query: String = ""
    var url: String = ""
    var goal: String = "search"
    var pkg: String = ""
}

/**
 * Chrome browser automation (v2.2.0): which browsers this phone has, and running a Chrome job
 * ("search Sabarimala online booking and login") on the real Chrome screen through PilotService.
 *
 * The job uses official Android APIs only: PackageManager to find and launch Chrome, and — when
 * the user has allowed Pilot in Android's Accessibility settings — Chrome's own accessibility
 * tree to type the search, read results and open the official site. Without Pilot, `search`
 * still opens the real Google results in Chrome through an ACTION_VIEW intent; the app never
 * claims more than it did.
 */
@TauriPlugin
class ChromePlugin(private val activity: Activity) : Plugin(activity) {
    private val work = Executors.newSingleThreadExecutor()

    private fun browsersJson(): JSArray {
        val service = PilotService.on
        val out = JSArray()
        val list = service?.browsers() ?: fallbackBrowsers()
        for (b in list) out.put(JSObject().apply {
            put("pkg", b.pkg)
            put("label", b.label)
            put("chrome", b.chrome)
        })
        return out
    }

    /** PackageManager-only browser list, used when Pilot is not allowed (PilotService.on == null). */
    private fun fallbackBrowsers(): List<PilotService.Browser> {
        val pm = activity.packageManager
        val out = ArrayList<PilotService.Browser>()
        val seen = HashSet<String>()
        fun label(pkg: String) = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
        for (pkg in ChromeRules.CHROME) {
            val ok = try { pm.getApplicationInfo(pkg, 0).enabled && pm.getLaunchIntentForPackage(pkg) != null } catch (_: Exception) { false }
            if (ok && seen.add(pkg)) out.add(PilotService.Browser(pkg, label(pkg), true))
        }
        for (pkg in ChromeRules.OTHERS) {
            val ok = try { pm.getApplicationInfo(pkg, 0).enabled && pm.getLaunchIntentForPackage(pkg) != null } catch (_: Exception) { false }
            if (ok && seen.add(pkg)) out.add(PilotService.Browser(pkg, label(pkg), false))
        }
        return out.sortedByDescending { it.chrome }
    }

    /** Which browsers exist, whether Pilot (accessibility) is allowed and ready, and why Chrome is missing. */
    @Command
    fun status(invoke: Invoke) {
        val service = PilotService.on
        val access = try {
            val enabled = Settings.Secure.getString(activity.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            enabled.contains(activity.packageName)
        } catch (_: Exception) { false }
        val list = service?.browsers() ?: fallbackBrowsers()
        val chrome = list.firstOrNull { it.chrome }
        invoke.resolve(JSObject().apply {
            put("browsers", browsersJson())
            put("piloting", service != null)
            put("accessibility", access)
            put("chrome", chrome?.pkg ?: "")
            put("chromeLabel", chrome?.label ?: "")
            put("whyNoChrome", if (chrome == null) (service?.whyNoChrome() ?: "Chrome isn't installed on this phone.") else "")
        })
    }

    /**
     * Runs a Chrome job on the Accessibility service (Pilot). Resolves with what Ultron says when
     * it ends; the progress states arrive through ChromeBus → window.__airChromeState.
     */
    @Command
    fun job(invoke: Invoke) {
        val a = invoke.parseArgs(ChromeJobArgs::class.java)
        val service = PilotService.on ?: return invoke.reject("pilot-off")
        work.execute {
            val said = service.chrome(ChromeJob(a.query, a.url, a.goal.ifEmpty { "search" }, a.pkg))
            invoke.resolve(JSObject().apply { put("said", said) })
        }
    }

    /**
     * Opens a web address or Google search in the chosen (or default) browser through a plain
     * ACTION_VIEW intent. This works with no accessibility permission: Chrome opens the real
     * Google results, the user finishes from there.
     */
    @Command
    fun view(invoke: Invoke) {
        val a = invoke.parseArgs(ChromeJobArgs::class.java)
        val url = when {
            a.url.isNotBlank() -> a.url
            a.query.isNotBlank() -> if (a.goal == "open" || a.goal == "login") ChromeRules.directUrl(a.query).ifEmpty { ChromeRules.searchUrl(a.query) } else ChromeRules.searchUrl(a.query)
            else -> return invoke.reject("Nothing to open")
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (a.pkg.isNotBlank()) intent.setPackage(a.pkg)
        try {
            activity.startActivity(intent)
            invoke.resolve(JSObject().apply { put("url", url) })
        } catch (_: ActivityNotFoundException) {
            invoke.reject("no-browser")
        } catch (_: Exception) {
            invoke.reject("browser-failed")
        }
    }

    /** Opens Android's own Accessibility settings page so the user can switch Pilot on. */
    @Command
    fun allow(invoke: Invoke) {
        try { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
        invoke.resolve()
    }

    @Command
    fun halt(invoke: Invoke) {
        PilotService.on?.halt("You pressed STOP, so I stopped.")
        invoke.resolve()
    }
}
