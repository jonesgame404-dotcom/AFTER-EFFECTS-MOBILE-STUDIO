package ai.personalai.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import ai.personalai.app.MainActivity
import ai.personalai.app.R
import ai.personalai.app.databinding.FragmentVoiceBinding
import ai.personalai.app.net.Api
import ai.personalai.app.util.Pending
import org.json.JSONObject
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Voice screen — native rebuild of the web/voice.html design:
 * floor glow, gradient logo, italic status with Russian labels,
 * 60dp round controls (dark mic / white speaker / red end).
 *
 * Conversation loop: NativeSpeech events → (local command | server chat)
 * → TTS → listening again. Events arrive through MainActivity.onNativeEvent.
 */
class VoiceFragment : Fragment() {

    companion object {
        fun newInstance() = VoiceFragment()
    }

    private var _b: FragmentVoiceBinding? = null
    private val b get() = _b!!
    private var transcriptAdapter: TranscriptAdapter? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /** True while we want continuous listening (survives pause/resume). */
    private var wantListen = false
    /** True while another tab / backgrounded — suppresses restarts. */
    private var paused = false
    private var speaking = false
    private var sessionId = ""
    private var ttsSeq = 0L

    private val micPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startVoice()
        } else {
            wantListen = false
            setStatus("🎤", "Микрофон нужен для голосового ввода", true)
            Toast.makeText(
                requireContext(),
                "Microphone permission denied",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun host(): MainActivity? = activity as? MainActivity

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _b = FragmentVoiceBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val recycler = b.transcript
        val ta = TranscriptAdapter()
        transcriptAdapter = ta
        recycler.layoutManager = LinearLayoutManager(requireContext()).apply {
            stackFromEnd = true
        }
        recycler.adapter = ta

        b.btnMic.setOnClickListener {
            if (wantListen) {
                wantListen = false
                host()?.speech?.stop()
                setStatus("🔇", "Микрофон выключен", false)
                b.btnMic.setImageResource(R.drawable.mic)
            } else {
                ensureMicAndStart()
            }
        }

        b.btnSpeaker.setOnClickListener {
            val tts = host()?.tts
            if (tts == null) {
                setStatus("⚠️", "TTS недоступен", true)
                return@setOnClickListener
            }
            if (speaking) {
                tts.stop() // completes the pending speak → restarts listening
            } else {
                tts.speak(
                    "Голосовой режим готов",
                    localeTag(),
                    "voice-hello-${++ttsSeq}",
                )
            }
        }

        b.btnEnd.setOnClickListener {
            wantListen = false
            speaking = false
            host()?.speech?.stop()
            host()?.tts?.stop()
            transcriptAdapter?.clear()
            setStatus("💤", "Готов к прослушиванию", false)
            b.btnMic.setImageResource(R.drawable.mic)
        }

        host()?.onNativeEvent = { ev -> handleEvent(ev) }
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden && wantListen) resumeListening()
    }

    /* ---------------------------------------------------------------- */
    /* Public control (called by MainActivity on tab switches)           */
    /* ---------------------------------------------------------------- */

    fun pauseListening() {
        paused = true
        host()?.speech?.stop()
    }

    fun resumeListening() {
        paused = false
        if (wantListen && isAdded && !isHidden) startVoice()
    }

    /* ---------------------------------------------------------------- */
    /* Listening                                                         */
    /* ---------------------------------------------------------------- */

    private fun ensureMicAndStart() {
        val granted = ContextCompat.checkSelfPermission(
            requireContext(),
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startVoice()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startVoice() {
        val host = host() ?: return
        val speech = host.speech ?: run {
            setStatus("⚠️", "Распознавание речи недоступно", true)
            return
        }
        val support = try {
            speech.support()
        } catch (e: Exception) {
            JSONObject()
        }
        if (!support.optBoolean("stt", true)) {
            setStatus("⚠️", "Распознавание речи недоступно", true)
            return
        }
        wantListen = true
        paused = false
        val wake = host.prefs.getBoolean("voice_mode", false)
        speech.start(localeTag(), wake)
        setStatus("🎙", "Распознаю...", false)
        b.btnMic.setImageResource(R.drawable.mic_fill)
    }

    private fun localeTag(): String = try {
        Locale.getDefault().toLanguageTag()
    } catch (e: Exception) {
        "en-IN"
    }

    /* ---------------------------------------------------------------- */
    /* Events from NativeSpeech / NativeTts                              */
    /* ---------------------------------------------------------------- */

    private fun handleEvent(ev: JSONObject) {
        if (_b == null) return
        when (ev.optString("type")) {
            "started" -> {
                setStatus("🎙", "Распознаю...", false)
                b.btnMic.setImageResource(R.drawable.mic_fill)
            }
            "stopped" -> {
                b.btnMic.setImageResource(R.drawable.mic)
            }
            "partial" -> {
                val text = ev.optString("text")
                if (text.isNotBlank()) updatePartial(text)
            }
            "final" -> {
                b.btnMic.setImageResource(R.drawable.mic)
                val text = ev.optString("text")
                if (text.isNotBlank()) handleFinal(text)
                else if (wantListen && !paused) restartSoon()
            }
            "wake" -> {
                setStatus("👁", "Принял команду", false)
            }
            "speak-start" -> {
                speaking = true
                setStatus("🔊", "Говорю", false)
            }
            "error" -> when (ev.optString("code")) {
                "no-speech" -> {
                    b.btnMic.setImageResource(R.drawable.mic)
                    if (wantListen && !paused) restartSoon()
                }
                "denied" -> {
                    wantListen = false
                    setStatus("🎤", "Нет доступа к микрофону", true)
                    b.btnMic.setImageResource(R.drawable.mic)
                }
                "unavailable" -> {
                    wantListen = false
                    setStatus(
                        "⚠️",
                        "Распознавание речи недоступно на этом устройстве",
                        true,
                    )
                    b.btnMic.setImageResource(R.drawable.mic)
                }
                else -> {
                    b.btnMic.setImageResource(R.drawable.mic)
                    if (wantListen && !paused) restartSoon()
                }
            }
        }
    }

    private fun restartSoon() {
        mainHandler.postDelayed({
            if (wantListen && !paused && isAdded && !isHidden) startVoice()
        }, 500)
    }

    /* ---------------------------------------------------------------- */
    /* Conversation                                                      */
    /* ---------------------------------------------------------------- */

    private fun updatePartial(text: String) {
        val ta = transcriptAdapter ?: return
        if (ta.items.lastOrNull()?.first == "partial") ta.updateLast(text)
        else ta.add("partial", text)
        scrollTranscript()
    }

    private fun handleFinal(text: String) {
        val ta = transcriptAdapter ?: return
        if (ta.items.lastOrNull()?.first == "partial") ta.updateLast(text)
        else ta.add("user", text)
        setStatus("🧠", "Думаю...", false)

        val host = host() ?: return

        // Local Android commands run directly, without the server.
        if (host.runCommand(text) { json -> onCommandResult(json) }) {
            return
        }

        // Otherwise ask the server (shares the chat session).
        thread {
            try {
                var answer = ""
                Api.chat(
                    message = text,
                    sessionId = sessionId,
                    tz = Api.timezone,
                    images = emptyList(),
                    onMeta = { d ->
                        sessionId = d.optString("session_id", sessionId)
                        activity?.runOnUiThread {
                            if (d.optBoolean("done", false) && answer.isBlank()) {
                                val doneMsg = d.optString("message", "")
                                if (doneMsg.isNotBlank()) answer = doneMsg
                            }
                        }
                    },
                    onToken = { t -> answer += t },
                    onDone = { e ->
                        activity?.runOnUiThread {
                            if (e != null && answer.isBlank()) {
                                answer = "⚠️ ${e.message}"
                            }
                            if (answer.isNotBlank()) finishAnswer(answer)
                            else standbyAndListen()
                        }
                    },
                )
            } catch (e: Exception) {
                activity?.runOnUiThread {
                    finishAnswer("⚠️ ${e.message}")
                }
            }
        }
    }

    private fun onCommandResult(json: JSONObject) {
        val ok = json.optBoolean("ok")
        val message = json.optString("message", if (ok) "Done" else "Failed")
        val label = if (ok) "✓ $message" else "⚠️ $message"
        transcriptAdapter?.add("ai", label)
        scrollTranscript()
        val needsSettings = json.optString("needsSettings")
        if (needsSettings.isNotBlank()) {
            host()?.offerSettings(needsSettings)
        }
        speak(label)
    }

    private fun finishAnswer(answer: String) {
        transcriptAdapter?.add("ai", answer)
        scrollTranscript()
        speak(answer)
    }

    /** Speak via TTS (Pending completes when the utterance finishes). */
    private fun speak(text: String) {
        val host = host() ?: run { standbyAndListen(); return }
        val tts = host.tts ?: run { standbyAndListen(); return }
        val id = "voice-tts-${++ttsSeq}"
        Pending.put(id) { json ->
            mainHandler.post {
                speaking = false
                if (_b == null) return@post
                if (wantListen && !paused && !isHidden) {
                    setStatus("🎙", "Распознаю...", false)
                    startVoice()
                } else {
                    setStatus("💤", "Готов к прослушиванию", false)
                    b.btnMic.setImageResource(R.drawable.mic)
                }
            }
        }
        speaking = true
        setStatus("🔊", "Говорю", false)
        tts.speak(text, localeTag(), id)
    }

    private fun standbyAndListen() {
        if (_b == null) return
        if (wantListen && !paused && !isHidden) {
            setStatus("🎙", "Распознаю...", false)
            startVoice()
        } else {
            setStatus("💤", "Готов к прослушиванию", false)
            b.btnMic.setImageResource(R.drawable.mic)
        }
    }

    private fun scrollTranscript() {
        val ta = transcriptAdapter ?: return
        b.transcript.post {
            if (ta.itemCount > 0) b.transcript.scrollToPosition(ta.itemCount - 1)
        }
    }

    /* ---------------------------------------------------------------- */
    /* Status line                                                       */
    /* ---------------------------------------------------------------- */

    private fun setStatus(icon: String, text: String, isError: Boolean) {
        val v = _b ?: return
        v.icon.text = icon
        v.status.text = text
        v.status.setTextColor(
            ContextCompat.getColor(
                requireContext(),
                if (isError) R.color.red else R.color.text,
            ),
        )
    }

    override fun onDestroyView() {
        wantListen = false
        paused = true
        host()?.onNativeEvent = null
        host()?.speech?.stop()
        host()?.tts?.stop()
        transcriptAdapter = null
        _b = null
        super.onDestroyView()
    }
}
