package ai.personalai.app.voice

import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import ai.personalai.app.MainActivity
import ai.personalai.app.util.Pending
import org.json.JSONObject
import java.util.Locale

/**
 * Android TextToSpeech. The bridge `speak` call stays pending until the
 * utterance finishes, so JS can simply `await Native.call("speak", …)`.
 */
class NativeTts(private val activity: MainActivity) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pendingId: String? = null

    init {
        tts = TextToSpeech(activity, this)
    }

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    activity.emitEvent(JSONObject().put("type", "speak-start").put("id", utteranceId ?: ""))
                }

                override fun onDone(utteranceId: String?) {
                    finish(utteranceId, JSONObject().put("ok", true))
                }

                override fun onError(utteranceId: String?) {
                    finish(utteranceId, JSONObject().put("ok", false).put("error", "tts-failed"))
                }
            })
        }
    }

    private fun finish(utteranceId: String?, payload: JSONObject) {
        val id = pendingId ?: return
        if (utteranceId != null && utteranceId != id) return
        pendingId = null
        Pending.complete(id, payload)
    }

    fun speak(text: String, language: String, requestId: String) {
        if (!ready || tts == null) {
            Pending.complete(
                requestId,
                JSONObject().put("ok", false).put("error", "tts-unavailable"),
            )
            return
        }
        pendingId = requestId
        val locale = try {
            Locale.forLanguageTag(language)
        } catch (e: Exception) {
            Locale.ENGLISH
        }
        val res = tts?.setLanguage(locale) ?: TextToSpeech.LANG_MISSING_DATA
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts?.language = Locale.ENGLISH
        }
        val spoken = text.take(3500) // TTS limits; keeps very long replies sane
        val params = Bundle()
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        val queued = tts?.speak(spoken, TextToSpeech.QUEUE_FLUSH, params, requestId)
        if (queued != TextToSpeech.SUCCESS) {
            pendingId = null
            Pending.complete(
                requestId,
                JSONObject().put("ok", false).put("error", "tts-queue-failed"),
            )
        }
    }

    fun stop() {
        try {
            tts?.stop()
        } catch (e: Exception) { /* ignore */ }
        pendingId?.let {
            pendingId = null
            Pending.complete(it, JSONObject().put("ok", true).put("stopped", true))
        }
    }

    fun shutdown() {
        stop()
        try {
            tts?.shutdown()
        } catch (e: Exception) { /* ignore */ }
        tts = null
        ready = false
    }
}
