package ai.personalai.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import ai.personalai.app.MainActivity
import ai.personalai.app.databinding.FragmentSettingsBinding
import ai.personalai.app.net.Api
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Settings — server address, privacy toggles (real, persisted prefs),
 * permissions and the full action capability index.
 */
class SettingsFragment : Fragment() {

    companion object {
        fun newInstance() = SettingsFragment()
    }

    private var _b: FragmentSettingsBinding? = null
    private val b get() = _b!!

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        updatePermissionState()
    }

    private val wakeLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { _ -> updateToggles() }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _b = FragmentSettingsBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val host = host() ?: return
        val prefs = host.prefs

        b.editUrl.setText(prefs.getString("server", Api.baseUrl))
        b.btnConnect.setOnClickListener {
            val url = b.editUrl.text.toString().trim().trimEnd('/')
            if (!url.startsWith("http")) {
                toast("Enter a full URL, e.g. http://192.168.1.5:8000")
                return@setOnClickListener
            }
            prefs.edit().putString("server", url).apply()
            Api.baseUrl = url
            toast("Server set to $url")
            thread {
                val ok = try {
                    Api.getObj("/api/status").has("time")
                } catch (e: Exception) {
                    false
                }
                activity?.runOnUiThread {
                    if (ok) toast("✓ Connected")
                    else toast("⚠️ Server not reachable yet")
                }
            }
        }

        b.toggleVoice.isChecked = prefs.getBoolean("voice_mode", false)
        b.toggleVoice.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("voice_mode", checked).apply()
        }

        // Notification access — only offered, never forced (read-time opt-in).
        b.rowNotif.visibility = View.GONE
        b.rowNotifDesc.visibility = View.GONE

        b.btnMicPermission.setOnClickListener {
            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }

        b.btnNotifPermission.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        b.btnLocationPermission.setOnClickListener {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }

        b.btnWake.setOnClickListener {
            wakeLauncher.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        b.btnTts.setOnClickListener {
            val intent = Intent(TextToSpeech.Engine.ACTION_CHECK_TTS_DATA)
            try {
                startActivity(intent)
            } catch (e: Exception) {
                toast("No TTS engine found — install Google Text-to-speech")
            }
        }

        b.btnShareData.setOnClickListener {
            shareSummary()
        }

        b.btnCapabilities.setOnClickListener {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("${Api.baseUrl}/api/capabilities"),
                ),
            )
        }

        updateToggles()
        updatePermissionState()
    }

    override fun onResume() {
        super.onResume()
        updateToggles()
        updatePermissionState()
    }

    private fun updateToggles() {
        val host = host() ?: return
        b.toggleVoice.isChecked = host.prefs.getBoolean("voice_mode", false)
        val listenerOn = try {
            Settings.Secure.getString(
                requireContext().contentResolver,
                Settings.Secure.ENABLED_NOTIFICATION_LISTENERS,
            )?.contains(requireContext().packageName) == true
        } catch (e: Exception) {
            false
        }
        b.rowNotifDesc.visibility = if (listenerOn) View.GONE else View.GONE
        b.badgeNotif.text = if (listenerOn) "ON" else "OFF"
        b.btnNotifPermission.text =
            if (listenerOn) "✓ Notification access granted"
            else "Grant notification access"
    }

    private fun updatePermissionState() {
        val ctx = requireContext()
        val mic = ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        b.btnMicPermission.text =
            if (mic) "✓ Microphone granted" else "Grant microphone"

        val loc = ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        b.btnLocationPermission.text =
            if (loc) "✓ Location granted" else "Grant location"

        val listenerOn = try {
            Settings.Secure.getString(
                ctx.contentResolver,
                Settings.Secure.ENABLED_NOTIFICATION_LISTENERS,
            )?.contains(ctx.packageName) == true
        } catch (e: Exception) {
            false
        }
        b.badgeNotif.text = if (listenerOn) "ON" else "OFF"
        b.btnNotifPermission.text =
            if (listenerOn) "✓ Notification access granted"
            else "Grant notification access"
    }

    private fun shareSummary() {
        val host = host() ?: return
        val prefs = host.prefs
        val mic = ContextCompat.checkSelfPermission(
            requireContext(), Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val loc = ContextCompat.checkSelfPermission(
            requireContext(), Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val tz = Locale.getDefault().id
        val text = """
            PersonalAI settings
            Server: ${prefs.getString("server", Api.baseUrl)}
            Timezone: $tz
            Voice mode: ${prefs.getBoolean("voice_mode", false)}
            Microphone: $mic
            Location: $loc
            Version: 1.2.0
        """.trimIndent()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(send, "Share settings"))
    }

    private fun host(): MainActivity? = activity as? MainActivity

    private fun toast(msg: String) {
        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroyView() {
        _b = null
        super.onDestroyView()
    }
}
