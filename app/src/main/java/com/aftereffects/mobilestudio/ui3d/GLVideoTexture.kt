package com.aftereffects.mobilestudio.ui3d

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One GL external-OES texture fed by a video SurfaceTexture. Create/init on the GL thread,
 * hand [surface] to ExoPlayer/MediaPlayer, call [updateOnGlThread] before drawing.
 */
class GLVideoTexture {

    @Volatile var textureId: Int = 0
        private set
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private val frameAvailable = AtomicBoolean(false)
    private var texMatrix = FloatArray(16)

    /** Call on GL thread. */
    fun initOnGlThread(): Boolean {
        if (textureId != 0) return true
        return try {
            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex[0])
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            textureId = tex[0]
            val st = SurfaceTexture(textureId)
            st.setOnFrameAvailableListener {
                frameAvailable.set(true)
                onFrameReady?.invoke()
            }
            surfaceTexture = st
            surface = Surface(st)
            true
        } catch (_: Throwable) { false }
    }

    /** Callback invoked (any thread) when a new video frame arrives — hook requestRender here. */
    var onFrameReady: (() -> Unit)? = null

    val playerSurface: Surface?
        get() = surface

    /** Call on GL thread before sampling. */
    fun updateOnGlThread(): Boolean {
        val st = surfaceTexture ?: return false
        if (!frameAvailable.compareAndSet(true, false)) return textureId != 0
        return try {
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
            true
        } catch (_: Throwable) { false }
    }

    fun transformMatrix(): FloatArray = texMatrix

    fun release() {
        try { surface?.release() } catch (_: Throwable) {}
        try { surfaceTexture?.setOnFrameAvailableListener(null) } catch (_: Throwable) {}
        try { surfaceTexture?.release() } catch (_: Throwable) {}
        if (textureId != 0) {
            try { GLES20.glDeleteTextures(1, intArrayOf(textureId), 0) } catch (_: Throwable) {}
        }
        surface = null
        surfaceTexture = null
        textureId = 0
    }
}

/** Upload a Bitmap as a GL texture (images used as backgrounds). */
object GLBitmapTexture {
    fun upload(bitmap: android.graphics.Bitmap): Int {
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        // NPOT-safe: CLAMP_TO_EDGE + plain LINEAR (GLES2 NPOT + mips/REPEAT = black)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        android.opengl.GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        return tex[0]
    }

    fun delete(id: Int) {
        if (id != 0) try { GLES20.glDeleteTextures(1, intArrayOf(id), 0) } catch (_: Throwable) {}
    }
}
