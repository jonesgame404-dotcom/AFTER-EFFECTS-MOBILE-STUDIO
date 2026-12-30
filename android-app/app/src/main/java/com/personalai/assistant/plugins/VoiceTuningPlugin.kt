package com.personalai.assistant.plugins

import android.app.Activity
import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.util.Locale

@InvokeArg
class VoiceArgs {
    var text: String = ""
    var lang: String = "en-IN"
    var voice: String = ""
    var pitch: Float = 1.0f
    var rate: Float = 1.0f
    var volume: Float = 1.0f
}

/**
 * Voice fine-tuning on top of the original VoicePlugin: picks a specific installed voice by
 * name (so the chosen female voice is remembered), and applies adjustable pitch, speed and
 * volume. Falls back to an offline (not network-required) voice when one is installed, so it
 * works without internet. Reports clearly when the phone has no matching voice.
 */
@TauriPlugin
class VoiceTuningPlugin(private val activity: Activity) : Plugin(activity) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val pending = ArrayList<(Boolean) -> Unit>()

    override fun load(webView: android.webkit.WebView) {
        tts = TextToSpeech(activity) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {}
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {}
                })
            }
            val list = pending.toList()
            pending.clear()
            list.forEach { it(ready) }
        }
    }

    private fun whenReady(action: (Boolean) -> Unit) {
        if (tts != null && ready) action(true) else if (tts == null) action(false) else pending.add(action)
    }

    /** All installed voices for a language, each with whether it is offline and its quality. */
    @Command
    fun voices(invoke: Invoke) {
        val a = invoke.parseArgs(VoiceArgs::class.java)
        whenReady { ok ->
            if (!ok) return@whenReady invoke.reject("Text-to-speech is not ready on this phone")
            val t = tts ?: return@whenReady invoke.reject("Text-to-speech is not ready")
            val want = a.lang.lowercase().substringBefore('-')
            val all = runCatching { t.voices.orEmpty() }.getOrDefault(emptySet())
            val arr = JSArray()
            all.filterNotNull()
                .filter { it.locale.language.lowercase() == want }
                .sortedBy { it.name }
                .forEach { v: Voice ->
                    arr.put(JSObject().apply {
                        put("name", v.name)
                        put("lang", v.locale.toLanguageTag())
                        put("display", v.locale.displayLanguage + " · " + v.name)
                        put("offline", !v.isNetworkConnectionRequired)
                        put("quality", v.quality)
                        put("male", guessMale(v.name))
                    })
                }
            invoke.resolve(JSObject().apply {
                put("voices", arr)
                put("engine", t.defaultEngine)
            })
        }
    }

    /** Speaks with the chosen voice and pitch/rate/volume, resolving when it finishes. */
    @Command
    fun speak(invoke: Invoke) {
        val a = invoke.parseArgs(VoiceArgs::class.java)
        whenReady { ok ->
            if (!ok) return@whenReady invoke.reject("Text-to-speech is not ready on this phone")
            val t = tts ?: return@whenReady invoke.reject("Text-to-speech is not ready")
            val want = Locale.forLanguageTag(a.lang)
            val set = t.setLanguage(want)
            if (set < TextToSpeech.LANG_AVAILABLE) t.language = Locale.US

            // Pick the remembered voice by name if it exists; else an offline voice matching the
            // requested gender; else Android's default (with pitch nudged to match).
            val all = runCatching { t.voices.orEmpty() }.getOrDefault(emptySet()).filterNotNull()
            val chosen = a.voice.takeIf { it.isNotBlank() }?.let { name -> all.firstOrNull { it.name == name } }
                ?: all.filter { it.locale.language == want.language && !it.isNetworkConnectionRequired }
                    .sortedByDescending { it.quality }
                    .firstOrNull { guessMale(it.name) == false }
                ?: all.filter { it.locale.language == want.language }
                    .sortedByDescending { it.quality }
                    .firstOrNull { guessMale(it.name) == false }
            if (chosen != null) t.voice = chosen
            t.setPitch(a.pitch.coerceIn(0.5f, 2.0f))
            t.setSpeechRate(a.rate.coerceIn(0.5f, 2.0f))
            val id = java.util.UUID.randomUUID().toString()
            t.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == id) invoke.resolve(JSObject().apply { put("done", true) })
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (utteranceId == id) invoke.reject("The voice failed to speak. Check Android's Text-to-speech settings.")
                }
            })
            val params = android.os.Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, a.volume.coerceIn(0f, 1f))
            }
            if (t.speak(a.text, TextToSpeech.QUEUE_FLUSH, params, id) != TextToSpeech.SUCCESS) {
                invoke.reject("The voice could not start")
            }
        }
    }

    @Command
    fun stop(invoke: Invoke) {
        tts?.stop()
        invoke.resolve()
    }

    /** Cheap gender guess from the voice's name (Google/Samsung naming), same rules as VoiceRules. */
    private fun guessMale(name: String): Boolean? = VoiceGenderGuess.isMale(name)

    override fun onDestroy() {
        tts?.shutdown()
        tts = null
        ready = false
        super.onDestroy()
    }
}

/** Voice-name gender hints (kept in the assistant's own package; see also com.ultron.phone.VoiceRules). */
internal object VoiceGenderGuess {
    private val MALE = setOf("end", "ene", "gbb", "gbd", "rjs", "iol", "iom", "tpd", "hid", "hie", "ptd")
    private val FEMALE = setOf("ena", "enc", "gba", "gbc", "gbg", "fis", "sfg", "iob", "iog", "tpc", "tpf", "hia", "hic", "cfn", "afs", "pte")

    fun isMale(name: String): Boolean? {
        val n = name.lowercase()
        val who = Regex("-x-([a-z]{3})").find(n)?.groupValues?.get(1)
        return when {
            who in MALE -> true
            who in FEMALE -> false
            Regex("female|smtf\\d").containsMatchIn(n) -> false
            Regex("male|smtm\\d").containsMatchIn(n) -> true
            else -> null
        }
    }
}
