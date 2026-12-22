package com.aftereffects.mobilestudio.ui3d

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.aftereffects.mobilestudio.media.VideoMedia
import java.io.File

/**
 * Manages one ExoPlayer + GL video texture per video layer, and keeps all players
 * synchronized to the composition clock (play / pause / seek / trim / volume / loop).
 */
class MediaLayerController(
    private val context: Context,
    private val scene: Scene3DState,
    private val glViewport: GLViewportView
) {

    class VideoHandle(
        val layerId: String,
        val player: ExoPlayer,
        val glTex: GLVideoTexture,
        val file: File,
        var durationMs: Long
    )

    val handles = HashMap<String, VideoHandle>()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun hasPlayer(layerId: String) = handles.containsKey(layerId)

    /** Create (or replace) the player for a layer with a prepared video file. */
    fun attach(layerId: String, file: File, durationMs: Long, loop: Boolean, volume: Float, muted: Boolean): VideoHandle {
        release(layerId)
        val player = ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)), /* startPositionMs = */ 0L)
            repeatMode = if (loop) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
            this.volume = if (muted) 0f else volume.coerceIn(0f, 1f)
            playWhenReady = false
            prepare()
        }
        val glTex = GLVideoTexture()
        glTex.onFrameReady = { glViewport.requestRender() }
        val handle = VideoHandle(layerId, player, glTex, file, durationMs)
        handles[layerId] = handle

        // GL init on the GL thread, then wire the surface on the main thread
        glViewport.queueEvent {
            glTex.initOnGlThread()
            glViewport.renderer.registerVideoTexture(glTex) // enables per-frame updateTexImage
            mainHandler.post {
                try {
                    glTex.playerSurface?.let { player.setVideoSurface(it) }
                    // bind texture id onto the live scene object
                    scene.objects.find { it.id == layerId }?.videoTextureId = glTex.textureId
                    glViewport.requestRender()
                } catch (_: Throwable) {}
            }
        }
        glViewport.requestRender()
        return handle
    }

    /** Re-bind GL textures/ids after the scene objects list was rebuilt. */
    fun rebindScene() {
        for ((id, h) in handles) {
            scene.objects.find { it.id == id }?.videoTextureId = h.glTex.textureId
        }
    }

    /**
     * Keep players in sync with the comp clock. Called on every timeline tick.
     * Layer in/out points drive trim; playback outside the range pauses the player.
     */
    fun syncPlayback(compTimeMs: Long, inOut: Map<String, Pair<Long, Long>>, isPlaying: Boolean) {
        for ((id, h) in handles) {
            try {
                val (inMs, outMs) = inOut[id] ?: (0L to Long.MAX_VALUE)
                val local = compTimeMs - inMs
                val inRange = compTimeMs >= inMs && compTimeMs <= outMs
                if (!inRange) {
                    if (h.player.isPlaying) h.player.pause()
                    continue
                }
                val pos = h.player.currentPosition
                if (!isPlaying) {
                    if (h.player.isPlaying) h.player.pause()
                    if (kotlin.math.abs(pos - local) > 40) h.player.seekTo(local.coerceAtLeast(0L))
                } else {
                    if (!h.player.isPlaying) h.player.playWhenReady = true
                    if (kotlin.math.abs(pos - local) > 300) h.player.seekTo(local.coerceAtLeast(0L))
                    if (local > h.durationMs && h.durationMs > 0) {
                        if (h.player.repeatMode == Player.REPEAT_MODE_OFF) {
                            h.player.seekTo(0)
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    /** Frame-by-frame: pause + seek all players to the exact comp position. */
    fun stepTo(compTimeMs: Long, inOut: Map<String, Pair<Long, Long>>) {
        for ((id, h) in handles) {
            try {
                val (inMs, _) = inOut[id] ?: (0L to 0L)
                h.player.playWhenReady = false
                h.player.seekTo((compTimeMs - inMs).coerceAtLeast(0L))
            } catch (_: Throwable) {}
        }
        glViewport.requestRender()
    }

    fun setVolume(layerId: String, volume: Float, muted: Boolean) {
        handles[layerId]?.player?.volume = if (muted) 0f else volume.coerceIn(0f, 1f)
    }

    fun setSpeed(layerId: String, speed: Float) {
        handles[layerId]?.player?.setPlaybackSpeed(speed.coerceIn(0.25f, 4f))
    }

    fun pauseAll() { handles.values.forEach { try { it.player.pause() } catch (_: Throwable) {} } }

    fun release(layerId: String) {
        handles.remove(layerId)?.let { h ->
            try { h.player.stop() } catch (_: Throwable) {}
            try { h.player.release() } catch (_: Throwable) {}
            // GL texture deletion must happen on the GL thread
            try {
                val tex = h.glTex
                glViewport.queueEvent {
                    try { glViewport.renderer.unregisterVideoTexture(tex) } catch (_: Throwable) {}
                    try { tex.release() } catch (_: Throwable) {}
                }
                glViewport.requestRender()
            } catch (_: Throwable) {}
        }
    }

    fun releaseAll() {
        val ids = handles.keys.toList()
        ids.forEach { release(it) }
    }
}
