package ai.personalai.app.voice

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import ai.personalai.app.MainActivity
import org.json.JSONObject

/**
 * Android SpeechRecognizer wrapper feeding the web Voice screen.
 *
 * Events pushed to JS: started / stopped / partial / final / wake / error.
 * The web layer drives the conversation loop (it knows when the AI is busy);
 * this class delivers transcripts and optionally gates them behind an
 * in-app wake word ("jarvis") when the user explicitly enables it.
 */
class NativeSpeech(private val activity: MainActivity) : RecognitionListener {

    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var wantWake = false
    private var armed = true
    private var lang: String = "en-IN"

    fun support(): JSONObject = JSONObject()
        .put("stt", SpeechRecognizer.isRecognitionAvailable(activity))
        .put("lang", lang)

    fun start(language: String, wake: Boolean) {
        activity.runOnUiThread {
            stopInternal()
            lang = language.ifBlank { "en-IN" }
            wantWake = wake
            armed = !wake
            if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
                emit(JSONObject().put("type", "error").put("code", "unavailable"))
                return@runOnUiThread
            }
            running = true
            startListeningNow()
        }
    }

    fun stop() {
        activity.runOnUiThread {
            val wasRunning = running
            stopInternal()
            if (wasRunning) emit(JSONObject().put("type", "stopped"))
        }
    }

    fun destroy() {
        activity.runOnUiThread { stopInternal() }
    }

    private fun startListeningNow() {
        if (!running) return
        try {
            recognizer?.destroy()
            val r = SpeechRecognizer.createSpeechRecognizer(activity)
            recognizer = r
            r.setRecognitionListener(this)
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
                .putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, lang)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            r.startListening(intent)
        } catch (e: Exception) {
            emit(JSONObject().put("type", "error").put("code", "start-failed"))
        }
    }

    private fun stopInternal() {
        running = false
        handler.removeCallbacksAndMessages(null)
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (e: Exception) { /* ignore */ }
        recognizer = null
    }

    private fun emit(obj: JSONObject) {
        activity.emitEvent(obj)
    }

    private fun restartAfter(delayMs: Long) {
        if (!running) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            if (running) startListeningNow()
        }, delayMs)
    }

    private fun deliverFinal(text: String) {
        if (wantWake && !armed) {
            val low = text.lowercase()
            if (low.contains("jarvis")) {
                armed = true
                emit(JSONObject().put("type", "wake"))
                val rest = text.substringAfterLast("jarvis").trim()
                if (rest.isNotEmpty()) {
                    emit(JSONObject().put("type", "final").put("text", rest))
                }
            } else {
                emit(JSONObject().put("type", "partial").put("text", text).put("armed", false))
            }
            restartAfter(250)
            return
        }
        emit(JSONObject().put("type", "final").put("text", text))
        // Single-shot session: web restarts us when it wants the next turn.
        running = false
        stopInternal()
    }

    // -- RecognitionListener ---------------------------------------------

    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}

    override fun onPartialResults(partialResults: Bundle?) {
        val text = partialResults
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (text.isNotEmpty()) {
            emit(
                JSONObject()
                    .put("type", "partial")
                    .put("text", text)
                    .put("armed", armed || !wantWake),
            )
        }
    }

    override fun onResults(results: Bundle?) {
        val text = results
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (text.isEmpty()) {
            // Treat as a no-speech miss; web decides whether to keep going.
            emit(JSONObject().put("type", "error").put("code", "no-speech"))
            running = false
            stopInternal()
            return
        }
        deliverFinal(text)
    }

    override fun onError(error: Int) {
        when (error) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                emit(JSONObject().put("type", "error").put("code", "denied"))
                running = false
                stopInternal()
            }
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> restartAfter(600)
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_CLIENT,
            -> {
                emit(JSONObject().put("type", "error").put("code", "no-speech"))
                running = false
                stopInternal()
            }
            else -> {
                emit(
                    JSONObject()
                        .put("type", "error")
                        .put("code", "other")
                        .put("detail", error),
                )
                running = false
                stopInternal()
            }
        }
    }

    override fun onEvent(eventType: Int, params: Bundle?) {}
}
