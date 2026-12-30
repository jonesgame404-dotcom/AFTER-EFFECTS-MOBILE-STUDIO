package com.personalai.assistant.plugins

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import kotlin.math.roundToInt

@InvokeArg
class MediaArgs {
    var action: String = ""
    var percent: Int = -1
    var stream: String = "music"
}

/**
 * Volume and media playback control through AudioManager (no special permission needed):
 * play/pause/next/previous, volume up/down/mute, set volume, and read current levels.
 */
@TauriPlugin
class MediaPlugin(private val activity: Activity) : Plugin(activity) {
    private val audio get() = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun streamOf(name: String): Int = when (name) {
        "ring" -> AudioManager.STREAM_RING
        "alarm" -> AudioManager.STREAM_ALARM
        "call" -> AudioManager.STREAM_VOICE_CALL
        "notification" -> AudioManager.STREAM_NOTIFICATION
        else -> AudioManager.STREAM_MUSIC
    }

    @Command
    fun state(invoke: Invoke) {
        val s = AudioManager.STREAM_MUSIC
        val max = audio.getStreamMaxVolume(s)
        val cur = audio.getStreamVolume(s)
        val out = JSObject()
        out.put("volume", if (max > 0) (cur * 100.0 / max).roundToInt() else 0)
        out.put("max", max)
        out.put("current", cur)
        out.put("playing", audio.isMusicActive)
        invoke.resolve(out)
    }

    @Command
    fun run(invoke: Invoke) {
        val a = invoke.parseArgs(MediaArgs::class.java)
        when (a.action) {
            "play" -> key(KeyEvent.KEYCODE_MEDIA_PLAY)
            "pause" -> key(KeyEvent.KEYCODE_MEDIA_PAUSE)
            "next" -> key(KeyEvent.KEYCODE_MEDIA_NEXT)
            "previous" -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "louder" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "quieter" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "mute" -> audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
            "volume" -> {
                val s = streamOf(a.stream)
                val max = audio.getStreamMaxVolume(s)
                val target = ((a.percent.coerceIn(0, 100) * max / 100.0).roundToInt()).coerceAtLeast(if (a.percent > 0) 1 else 0)
                audio.setStreamVolume(s, target, AudioManager.FLAG_SHOW_UI)
            }
            "ringermode" -> {
                val mode = when (a.percent) {
                    0 -> AudioManager.RINGER_MODE_SILENT
                    1 -> AudioManager.RINGER_MODE_VIBRATE
                    else -> AudioManager.RINGER_MODE_NORMAL
                }
                try {
                    audio.ringerMode = mode
                } catch (_: SecurityException) {
                    return invoke.reject("Android needs Do Not Disturb access for that")
                }
            }
            else -> return invoke.reject("Unknown media action")
        }
        val out = JSObject()
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        out.put("volume", if (max > 0) (audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100.0 / max).roundToInt() else 0)
        out.put("playing", audio.isMusicActive)
        invoke.resolve(out)
    }

    private fun key(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
