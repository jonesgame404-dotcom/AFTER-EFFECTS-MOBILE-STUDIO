package com.aftereffects.mobilestudio.ui3d

import android.graphics.BitmapFactory
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

class SceneRenderer : GLSurfaceView.Renderer {

    @Volatile var scene: Scene3DState = Scene3DState()

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val shadowMat = FloatArray(16)
    private val temp = FloatArray(16)

    private var meshProgram = 0
    private var colorProgram = 0
    private var quadProgram = 0
    private var quadExtProgram = 0

    private var meshPosHandle = 0
    private var meshNormHandle = 0
    private var meshTexHandle = 0
    private var meshMvpHandle = 0
    private var meshModelHandle = 0
    private var meshColorHandle = 0
    private var meshOpacityHandle = 0
    private var meshMetallicHandle = 0
    private var meshRoughnessHandle = 0
    private var meshAmbientHandle = 0
    private var meshLightCountHandle = 0
    private var meshLightPosTypeHandle = 0
    private var meshLightDirRangeHandle = 0
    private var meshLightColorPowerHandle = 0
    private var meshEyePosHandle = 0
    private var meshUseTexHandle = 0
    private var meshTexSamplerHandle = 0
    private var meshUvMatHandle = 0

    private var quadPosHandle = 0
    private var quadTexHandle = 0
    private var quadMvpHandle = 0
    private var quadSamplerHandle = 0
    private var quadAlphaHandle = 0
    private var quadUvMatHandle = 0

    private var extPosHandle = 0
    private var extTexHandle = 0
    private var extMvpHandle = 0
    private var extSamplerHandle = 0
    private var extAlphaHandle = 0
    private var extUvMatHandle = 0

    private val IDENT = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    private var colorPosHandle = 0
    private var colorMvpHandle = 0
    private var colorColorHandle = 0

    private var gridBuffer: FloatBuffer? = null
    private var gridVertexCount = 0

    private val meshCache = mutableMapOf<String, GpuMesh>()
    private val textureCache = java.util.concurrent.ConcurrentHashMap<String, Int>()

    // per-frame light uniform scratch
    private val lightPosType = FloatArray(16)   // 4 x vec4
    private val lightDirRange = FloatArray(16)
    private val lightColorPower = FloatArray(16)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.42f, 0.62f, 0.84f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        meshProgram = createProgram(MESH_VS, MESH_FS)
        colorProgram = createProgram(COLOR_VS, COLOR_FS)

        meshPosHandle = GLES20.glGetAttribLocation(meshProgram, "aPos")
        meshNormHandle = GLES20.glGetAttribLocation(meshProgram, "aNorm")
        meshTexHandle = GLES20.glGetAttribLocation(meshProgram, "aTex")
        meshMvpHandle = GLES20.glGetUniformLocation(meshProgram, "uMVP")
        meshModelHandle = GLES20.glGetUniformLocation(meshProgram, "uModel")
        meshColorHandle = GLES20.glGetUniformLocation(meshProgram, "uColor")
        meshOpacityHandle = GLES20.glGetUniformLocation(meshProgram, "uOpacity")
        meshMetallicHandle = GLES20.glGetUniformLocation(meshProgram, "uMetallic")
        meshRoughnessHandle = GLES20.glGetUniformLocation(meshProgram, "uRoughness")
        meshAmbientHandle = GLES20.glGetUniformLocation(meshProgram, "uAmbient")
        meshLightCountHandle = GLES20.glGetUniformLocation(meshProgram, "uLightCount")
        meshLightPosTypeHandle = GLES20.glGetUniformLocation(meshProgram, "uLightPosType")
        meshLightDirRangeHandle = GLES20.glGetUniformLocation(meshProgram, "uLightDirRange")
        meshLightColorPowerHandle = GLES20.glGetUniformLocation(meshProgram, "uLightColorPower")
        meshEyePosHandle = GLES20.glGetUniformLocation(meshProgram, "uEyePos")
        meshUseTexHandle = GLES20.glGetUniformLocation(meshProgram, "uUseTexture")
        meshTexSamplerHandle = GLES20.glGetUniformLocation(meshProgram, "uTexture")
        meshUvMatHandle = GLES20.glGetUniformLocation(meshProgram, "uUvMat")

        quadProgram = createProgram(QUAD_VS, QUAD_FS)
        quadExtProgram = createProgram(QUAD_VS, QUAD_EXT_FS)
        quadPosHandle = GLES20.glGetAttribLocation(quadProgram, "aPos")
        quadTexHandle = GLES20.glGetAttribLocation(quadProgram, "aTex")
        quadMvpHandle = GLES20.glGetUniformLocation(quadProgram, "uMVP")
        quadSamplerHandle = GLES20.glGetUniformLocation(quadProgram, "uTexture")
        quadAlphaHandle = GLES20.glGetUniformLocation(quadProgram, "uAlpha")
        quadUvMatHandle = GLES20.glGetUniformLocation(quadProgram, "uUvMat")
        extPosHandle = GLES20.glGetAttribLocation(quadExtProgram, "aPos")
        extTexHandle = GLES20.glGetAttribLocation(quadExtProgram, "aTex")
        extMvpHandle = GLES20.glGetUniformLocation(quadExtProgram, "uMVP")
        extSamplerHandle = GLES20.glGetUniformLocation(quadExtProgram, "uTexture")
        extAlphaHandle = GLES20.glGetUniformLocation(quadExtProgram, "uAlpha")
        extUvMatHandle = GLES20.glGetUniformLocation(quadExtProgram, "uUvMat")

        colorPosHandle = GLES20.glGetAttribLocation(colorProgram, "aPos")
        colorMvpHandle = GLES20.glGetUniformLocation(colorProgram, "uMVP")
        colorColorHandle = GLES20.glGetUniformLocation(colorProgram, "uColor")

        buildGrid()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportW = width
        viewportH = height
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        try {
            flushTextureDeletes()
            val s = scene
            if (transparentCapture) GLES20.glClearColor(0f, 0f, 0f, 0f)
            else GLES20.glClearColor(0.42f, 0.62f, 0.84f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            val ratio = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()

            // fullscreen media background (image or video), drawn behind everything
            if (s.backgroundVideoTextureId != 0) {
                drawBackgroundQuad(s.backgroundVideoTextureId, external = true, s)
                GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            } else if (s.backgroundTextureId != 0) {
                drawBackgroundQuad(s.backgroundTextureId, external = false, s)
                GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            }

            // projection: perspective or orthographic
            if (s.orthoMode) {
                val halfH = s.cameraDistance * tan(Math.toRadians(s.cameraFov / 2.0)).toFloat() * 0.5f
                val halfW = halfH * ratio
                Matrix.orthoM(proj, 0, -halfW, halfW, -halfH, halfH, 0.1f, 200f)
            } else {
                Matrix.perspectiveM(proj, 0, s.cameraFov, ratio, 0.1f, 200f)
            }

            // camera: viewport orbit camera, or look through a camera object
            val lookCam = s.lookThroughCameraId?.let { id -> s.objects.firstOrNull { it.id == id && it.isCamera } }
            if (lookCam != null) {
                val yaw = Math.toRadians(lookCam.rotationY.toDouble())
                val pitch = Math.toRadians(lookCam.rotationX.toDouble())
                val fx = (-sin(yaw) * cos(pitch)).toFloat()
                val fy = (sin(pitch)).toFloat()
                val fz = (-cos(yaw) * cos(pitch)).toFloat()
                Matrix.setLookAtM(view, 0,
                    lookCam.positionX, lookCam.positionY, lookCam.positionZ,
                    lookCam.positionX + fx, lookCam.positionY + fy, lookCam.positionZ + fz,
                    0f, 1f, 0f)
                // focal length -> fov override
                val fov = 2.0 * atan(18.0 / max(8.0, lookCam.focalLength.toDouble())) * 180.0 / PI
                if (!s.orthoMode) Matrix.perspectiveM(proj, 0, fov.toFloat(), ratio, 0.1f, 200f)
            } else {
                val yaw = Math.toRadians(s.cameraYaw.toDouble())
                val pitch = Math.toRadians(s.cameraPitch.toDouble())
                val camX = (s.cameraDistance * cos(pitch) * sin(yaw) + s.cameraPanX).toFloat()
                val camY = (s.cameraDistance * sin(pitch) + s.cameraPanY).toFloat()
                val camZ = (s.cameraDistance * cos(pitch) * cos(yaw)).toFloat()
                Matrix.setLookAtM(view, 0, camX, camY, camZ, s.cameraPanX, s.cameraPanY, 0f, 0f, 1f, 0f)
            }
            Matrix.multiplyMM(vp, 0, proj, 0, view, 0)

            if (s.showGrid) drawGrid(vp)
            if (s.showAxes) drawAxes(vp)

            // gather lights from scene light objects (up to 4)
            var lightCount = 0
            for (obj in s.objects) {
                if (!obj.isLight || !obj.visible || lightCount >= 4) continue
                val i = lightCount * 4
                lightPosType[i] = obj.positionX; lightPosType[i + 1] = obj.positionY; lightPosType[i + 2] = obj.positionZ
                lightPosType[i + 3] = obj.lightType.toFloat()
                // spotlight direction from rotation (yaw around Y, pitch around X)
                val yaw = Math.toRadians(obj.rotationY.toDouble())
                val pitch = Math.toRadians(obj.rotationX.toDouble())
                lightDirRange[i] = (-sin(yaw) * cos(pitch)).toFloat()
                lightDirRange[i + 1] = (sin(pitch)).toFloat()
                lightDirRange[i + 2] = (-cos(yaw) * cos(pitch)).toFloat()
                lightDirRange[i + 3] = obj.lightRange
                lightColorPower[i] = ((obj.lightColor shr 16) and 0xFF) / 255f
                lightColorPower[i + 1] = ((obj.lightColor shr 8) and 0xFF) / 255f
                lightColorPower[i + 2] = (obj.lightColor and 0xFF) / 255f
                lightColorPower[i + 3] = obj.lightPower * s.lightIntensity
                lightCount++
            }

            val objects = s.objects.toList()
            // shadows first (planar, on ground)
            if (s.shadowsEnabled && s.shadingMode >= 1) {
                for (obj in objects) {
                    try {
                        if (!obj.visible || obj.isCamera || obj.isLight || obj.isBackground) continue
                        val mesh = obj.mesh ?: continue
                        drawPlanarShadow(obj, mesh, s)
                    } catch (_: Throwable) {}
                }
            }

            for (obj in objects) {
                try {
                    if (!obj.visible) continue
                    if (obj.isCamera || obj.isLight) {
                        drawObjectMarker(obj, vp)
                        continue
                    }
                    val mesh = obj.mesh ?: continue
                    val gpu = getOrCreateGpuMesh(obj, mesh)

                    buildModelMatrix(obj, mesh)

                    Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)

                    if (obj.videoTextureId != 0) {
                        drawVideoMesh(obj, gpu, mvp, s)
                    } else if (s.shadingMode == 0) {
                        drawWire(obj, gpu, mvp)
                    } else {
                        drawSolid(obj, mesh, gpu, mvp, lightCount, s)
                    }

                    if (obj.id == s.selectedObjectId) {
                        drawSelectionBox(obj, mesh, vp)
                    }
                } catch (_: Throwable) {
                }
            }

            // edit-mode overlays
            s.overlayLines?.let { lines ->
                if (lines.isNotEmpty()) drawColoredLines(vp, lines, s.overlayLineColor)
            }
            s.overlayPoints?.let { pts ->
                if (pts.isNotEmpty()) drawPoints(vp, pts, s.overlayPointSize)
            }

            // frame capture hook (export stills / video)
            pendingCapture?.let { cb ->
                pendingCapture = null
                try {
                    val w = viewportW; val h = viewportH
                    val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                    GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                    buf.position(0)
                    cb(buf, w, h)
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
        }
    }

    /** Ask for a pixel read-back after the next drawn frame. Callback runs on GL thread. */
    @Volatile private var pendingCapture: ((ByteBuffer, Int, Int) -> Unit)? = null
    fun requestCapture(cb: (ByteBuffer, Int, Int) -> Unit) {
        pendingCapture = cb
    }

    /** Transparent-background capture (PNG/WebP alpha export). */
    @Volatile var transparentCapture: Boolean = false

    /**
     * Live video textures (external-OES) keyed by GL texture id. updateTexImage must be
     * called on the GL thread every frame before sampling — that happens here.
     */
    private val videoTextures = java.util.concurrent.ConcurrentHashMap<Int, GLVideoTexture>()

    fun registerVideoTexture(tex: GLVideoTexture) {
        if (tex.textureId != 0) videoTextures[tex.textureId] = tex
    }

    fun unregisterVideoTexture(tex: GLVideoTexture) {
        videoTextures.remove(tex.textureId)
    }

    /** Feed the newest decoder frame into the GL texture (GL thread). */
    private fun updateVideoTexture(texId: Int) {
        if (texId == 0) return
        videoTextures[texId]?.updateOnGlThread()
    }

    private var viewportW = 1
    private var viewportH = 1

    private fun buildModelMatrix(obj: SceneObject3D, mesh: MeshData) {
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, obj.positionX, obj.positionY, obj.positionZ)
        Matrix.rotateM(model, 0, obj.rotationX, 1f, 0f, 0f)
        Matrix.rotateM(model, 0, obj.rotationY, 0f, 1f, 0f)
        Matrix.rotateM(model, 0, obj.rotationZ, 0f, 0f, 1f)
        Matrix.scaleM(model, 0, obj.scaleX, obj.scaleY, obj.scaleZ)
        val ms = mesh.maxSize().coerceAtLeast(0.0001f)
        val normScale = 2f / ms
        Matrix.scaleM(model, 0, normScale, normScale, normScale)
        Matrix.translateM(model, 0, -mesh.centerX(), -mesh.minY, -mesh.centerZ())
    }

    private fun drawSolid(obj: SceneObject3D, mesh: MeshData, gpu: GpuMesh, mvp: FloatArray, lightCount: Int, s: Scene3DState) {
        GLES20.glUseProgram(meshProgram)
        GLES20.glUniformMatrix4fv(meshMvpHandle, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(meshModelHandle, 1, false, model, 0)

        val r = ((obj.baseColor shr 16) and 0xFF) / 255f
        val g = ((obj.baseColor shr 8) and 0xFF) / 255f
        val b = (obj.baseColor and 0xFF) / 255f
        GLES20.glUniform3f(meshColorHandle, r, g, b)
        GLES20.glUniform1f(meshOpacityHandle, obj.opacity)
        GLES20.glUniform1f(meshMetallicHandle, if (s.shadingMode >= 2) obj.metallic else 0f)
        GLES20.glUniform1f(meshRoughnessHandle, obj.roughness.coerceIn(0.05f, 1f))
        GLES20.glUniform1f(meshAmbientHandle, s.ambientLight)
        GLES20.glUniform1i(meshLightCountHandle, if (lightCount > 0) lightCount else 0)
        GLES20.glUniform4fv(meshLightPosTypeHandle, 4, lightPosType, 0)
        GLES20.glUniform4fv(meshLightDirRangeHandle, 4, lightDirRange, 0)
        GLES20.glUniform4fv(meshLightColorPowerHandle, 4, lightColorPower, 0)
        GLES20.glUniform3f(meshEyePosHandle, s.cameraPanX, s.cameraPanY, s.cameraDistance)

        // texture: load whenever the object has one (any shading mode except plain wireframe)
        var texId = 0
        if (s.shadingMode >= 1) {
            obj.texturePath?.let { path ->
                texId = textureCache[path] ?: loadTexture(path).also { if (it != 0) textureCache[path] = it }
            }
        }
        GLES20.glUniform1i(meshUseTexHandle, if (texId != 0) 1 else 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (texId != 0) texId else dummyTexture())
        GLES20.glUniform1i(meshTexSamplerHandle, 0)
        GLES20.glUniformMatrix3fv(meshUvMatHandle, 1, false, uvMatrix(obj), 0)

        val blendNeeded = obj.opacity < 0.999f || (texId != 0 && obj.textureHasAlpha)
        if (blendNeeded) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
        }

        gpu.posBuffer.position(0)
        GLES20.glEnableVertexAttribArray(meshPosHandle)
        GLES20.glVertexAttribPointer(meshPosHandle, 3, GLES20.GL_FLOAT, false, 0, gpu.posBuffer)

        gpu.normBuffer.position(0)
        GLES20.glEnableVertexAttribArray(meshNormHandle)
        GLES20.glVertexAttribPointer(meshNormHandle, 3, GLES20.GL_FLOAT, false, 0, gpu.normBuffer)

        gpu.texBuffer?.let {
            it.position(0)
            GLES20.glEnableVertexAttribArray(meshTexHandle)
            GLES20.glVertexAttribPointer(meshTexHandle, 2, GLES20.GL_FLOAT, false, 0, it)
        }

        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, gpu.vertexCount)

        GLES20.glDisableVertexAttribArray(meshPosHandle)
        GLES20.glDisableVertexAttribArray(meshNormHandle)
        if (gpu.texBuffer != null) GLES20.glDisableVertexAttribArray(meshTexHandle)

        if (blendNeeded) {
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
        }
    }

    /** mat3 UV transform (column-major): crop → flip → rotate around 0.5,0.5 then map into crop window. */
    private fun uvMatrix(obj: SceneObject3D): FloatArray {
        val c = obj.textureCrop
        var u0 = c[0]; var v0 = c[1]; var u1 = c[2]; var v1 = c[3]
        if (obj.textureFlipH) { val t = u0; u0 = u1; u1 = t }
        if (obj.textureFlipV) { val t = v0; v0 = v1; v1 = t }
        val sx = u1 - u0; val sy = v1 - v0
        val rot = Math.toRadians(obj.textureRotation.toDouble())
        val ca = cos(rot).toFloat(); val sa = sin(rot).toFloat()
        // A = R*S (row-major), t = cropCenter - A*(0.5, 0.5)
        val a00 = ca * sx; val a01 = -sa * sy
        val a10 = sa * sx; val a11 = ca * sy
        val cx = u0 + sx * 0.5f; val cy = v0 + sy * 0.5f
        val tx = cx - (a00 * 0.5f + a01 * 0.5f)
        val ty = cy - (a10 * 0.5f + a11 * 0.5f)
        return floatArrayOf(
            a00, a10, 0f,
            a01, a11, 0f,
            tx, ty, 1f
        )
    }

    /**
     * UV matrix for video: user crop/flip/rotate composed AFTER the SurfaceTexture
     * transform (which fixes the buffer's vertical flip and any display crop).
     */
    private fun videoUvMatrix(obj: SceneObject3D, surfaceMat: FloatArray?): FloatArray {
        val u = uvMatrix(obj)
        if (surfaceMat == null || surfaceMat.size < 16) return u
        // 4x4 column-major -> 3x3 column-major (2D affine part)
        val s = mat4ToMat3(surfaceMat)
        // combined = u * s (apply surface transform first)
        return mat3Mul(u, s)
    }

    /** Column-major 3x3 multiply: result = a * b (b applied first). */
    private fun mat3Mul(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(9)
        for (col in 0..2) for (row in 0..2) {
            var sum = 0f
            for (k in 0..2) sum += a[k * 3 + row] * b[col * 3 + k]
            out[col * 3 + row] = sum
        }
        return out
    }

    /** 4x4 column-major (SurfaceTexture transform) -> 3x3 column-major 2D affine. */
    private fun mat4ToMat3(m: FloatArray): FloatArray = floatArrayOf(
        m[0], m[1], m[3],
        m[4], m[5], m[7],
        m[12], m[13], m[15]
    )

    /** Draw a mesh whose texture is a live video (external OES). */
    private fun drawVideoMesh(obj: SceneObject3D, gpu: GpuMesh, mvp: FloatArray, s: Scene3DState) {
        updateVideoTexture(obj.videoTextureId) // pull latest decoder frame
        GLES20.glUseProgram(quadExtProgram)
        GLES20.glUniformMatrix4fv(extMvpHandle, 1, false, mvp, 0)
        GLES20.glUniform1f(extAlphaHandle, obj.opacity)
        GLES20.glUniformMatrix3fv(extUvMatHandle, 1, false,
            videoUvMatrix(obj, videoTextures[obj.videoTextureId]?.transformMatrix()), 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, obj.videoTextureId)
        GLES20.glUniform1i(extSamplerHandle, 0)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        gpu.posBuffer.position(0)
        GLES20.glEnableVertexAttribArray(extPosHandle)
        GLES20.glVertexAttribPointer(extPosHandle, 3, GLES20.GL_FLOAT, false, 0, gpu.posBuffer)
        gpu.texBuffer?.let {
            it.position(0)
            GLES20.glEnableVertexAttribArray(extTexHandle)
            GLES20.glVertexAttribPointer(extTexHandle, 2, GLES20.GL_FLOAT, false, 0, it)
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, gpu.vertexCount)
        GLES20.glDisableVertexAttribArray(extPosHandle)
        if (gpu.texBuffer != null) GLES20.glDisableVertexAttribArray(extTexHandle)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    /** Fullscreen background quad (fit/fill/stretch). */
    private fun drawBackgroundQuad(texId: Int, external: Boolean, s: Scene3DState) {
        if (external) updateVideoTexture(texId) // pull latest decoder frame
        if (external) GLES20.glUseProgram(quadExtProgram) else GLES20.glUseProgram(quadProgram)
        val pMvp = if (external) extMvpHandle else quadMvpHandle
        val pAlpha = if (external) extAlphaHandle else quadAlphaHandle
        val pUv = if (external) extUvMatHandle else quadUvMatHandle
        val pSampler = if (external) extSamplerHandle else quadSamplerHandle
        val pPos = if (external) extPosHandle else quadPosHandle
        val pTex = if (external) extTexHandle else quadTexHandle
        GLES20.glUniformMatrix4fv(pMvp, 1, false, IDENT, 0)
        GLES20.glUniform1f(pAlpha, s.backgroundAlpha)
        val uv = FloatArray(9)
        uv[0] = 1f; uv[4] = 1f; uv[8] = 1f
        when (s.backgroundFit) {
            1 -> { // fill: crop longer axis in UV space
                val ratio = viewportW.toFloat() / viewportH.coerceAtLeast(1).toFloat()
                if (ratio > 1f) { uv[4] = 1f / ratio; uv[7] = (1f - 1f / ratio) / 2f }
                else { uv[0] = ratio; uv[6] = (1f - ratio) / 2f }
            }
            else -> {} // fit & stretch: full UV (fit letterboxes via the quad aspect below)
        }
        val uvFinal = if (external) {
            val sm = videoTextures[texId]?.transformMatrix()
            if (sm != null && sm.size >= 16) mat3Mul(uv, mat4ToMat3(sm)) else uv
        } else uv
        GLES20.glUniformMatrix3fv(pUv, 1, false, uvFinal, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (external) GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        else GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform1i(pSampler, 0)
        val buf = bgQuadBuffer()
        buf.position(0)
        GLES20.glEnableVertexAttribArray(pPos)
        GLES20.glVertexAttribPointer(pPos, 3, GLES20.GL_FLOAT, false, 20, buf)
        buf.position(3)
        GLES20.glEnableVertexAttribArray(pTex)
        GLES20.glVertexAttribPointer(pTex, 2, GLES20.GL_FLOAT, false, 20, buf)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(pPos)
        GLES20.glDisableVertexAttribArray(pTex)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private var bgQuad: FloatBuffer? = null
    private fun bgQuadBuffer(): FloatBuffer {
        bgQuad?.let { return it }
        // pos.xyz + tex.uv interleaved, fullscreen (fit mode letterboxes via draw-time scaling skipped: stretch-safe)
        val data = floatArrayOf(
            -1f, -1f, 0f, 0f, 1f,
            1f, -1f, 0f, 1f, 1f,
            -1f, 1f, 0f, 0f, 0f,
            1f, -1f, 0f, 1f, 1f,
            1f, 1f, 0f, 1f, 0f,
            -1f, 1f, 0f, 0f, 0f
        )
        val bb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
        val fb = bb.asFloatBuffer()
        fb.put(data)
        fb.position(0)
        bgQuad = fb
        return fb
    }

    private fun drawWire(obj: SceneObject3D, gpu: GpuMesh, mvp: FloatArray) {
        val lines = gpu.lineBuffer ?: return
        val r = ((obj.baseColor shr 16) and 0xFF) / 255f
        val g = ((obj.baseColor shr 8) and 0xFF) / 255f
        val b = (obj.baseColor and 0xFF) / 255f
        GLES20.glUseProgram(colorProgram)
        GLES20.glUniformMatrix4fv(colorMvpHandle, 1, false, mvp, 0)
        GLES20.glUniform4f(colorColorHandle, r * 0.7f + 0.1f, g * 0.7f + 0.1f, b * 0.7f + 0.1f, 1f)
        lines.position(0)
        GLES20.glEnableVertexAttribArray(colorPosHandle)
        GLES20.glVertexAttribPointer(colorPosHandle, 3, GLES20.GL_FLOAT, false, 0, lines)
        GLES20.glLineWidth(1f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gpu.lineCount)
        GLES20.glDisableVertexAttribArray(colorPosHandle)
    }

    private fun drawPlanarShadow(obj: SceneObject3D, mesh: MeshData, s: Scene3DState) {
        val gpu = getOrCreateGpuMesh(obj, mesh)
        // project onto y = mesh ground plane (y=0) from a sun direction
        Matrix.setIdentityM(shadowMat, 0)
        val lx = -0.4f; val ly = 1f; val lz = 0.35f
        // shadow matrix for plane y=0, light (lx,ly,lz)
        val d = ly
        shadowMat[0] = d; shadowMat[5] = 0f; shadowMat[10] = d
        shadowMat[7] = -1f / d   // project rows: standard planar shadow
        shadowMat[12] = 0f; shadowMat[13] = 0.01f; shadowMat[14] = 0f
        // proper planar shadow matrix:
        val sm = floatArrayOf(
            d - lx * 0f, -lx, -lx * 0f, 0f,
            0f, 0f, 0f, -1f / d,
            0f, -lz, d - lz * 0f, 0f,
            0f, 0.01f, 0f, d
        )
        // simpler robust: squash mesh to y=0 along light dir using model transform
        buildModelMatrix(obj, mesh)
        Matrix.setIdentityM(temp, 0)
        Matrix.translateM(temp, 0, 0f, 0.01f, 0f)
        Matrix.scaleM(temp, 0, 1f, 0.001f, 1f)
        val shadowMvp = FloatArray(16)
        val mm = FloatArray(16)
        Matrix.multiplyMM(mm, 0, temp, 0, model, 0)
        Matrix.multiplyMM(shadowMvp, 0, vp, 0, mm, 0)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(colorProgram)
        GLES20.glUniformMatrix4fv(colorMvpHandle, 1, false, shadowMvp, 0)
        GLES20.glUniform4f(colorColorHandle, 0.05f, 0.06f, 0.09f, 0.28f)
        gpu.posBuffer.position(0)
        GLES20.glEnableVertexAttribArray(colorPosHandle)
        GLES20.glVertexAttribPointer(colorPosHandle, 3, GLES20.GL_FLOAT, false, 0, gpu.posBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, gpu.vertexCount)
        GLES20.glDisableVertexAttribArray(colorPosHandle)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawGrid(vp: FloatArray) {
        val buf = gridBuffer ?: return
        GLES20.glUseProgram(colorProgram)
        GLES20.glUniformMatrix4fv(colorMvpHandle, 1, false, vp, 0)
        GLES20.glUniform4f(colorColorHandle, 0.32f, 0.34f, 0.40f, 0.6f)
        buf.position(0)
        GLES20.glEnableVertexAttribArray(colorPosHandle)
        GLES20.glVertexAttribPointer(colorPosHandle, 3, GLES20.GL_FLOAT, false, 0, buf)
        GLES20.glLineWidth(1f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridVertexCount)
        GLES20.glDisableVertexAttribArray(colorPosHandle)
    }

    private fun drawAxes(vp: FloatArray) {
        drawLine(vp, 0f,0f,0f, 2f,0f,0f, 1f,0.25f,0.25f, 1f)
        drawLine(vp, 0f,0f,0f, 0f,2f,0f, 0.25f,1f,0.25f, 1f)
        drawLine(vp, 0f,0f,0f, 0f,0f,2f, 0.35f,0.55f,1f, 1f)
    }

    private fun drawLine(vp: FloatArray, x1:Float,y1:Float,z1:Float,x2:Float,y2:Float,z2:Float,r:Float,g:Float,b:Float,a:Float) {
        drawColoredLines(vp, floatArrayOf(x1,y1,z1,x2,y2,z2), floatArrayOf(r,g,b,a))
    }

    private fun drawColoredLines(vp: FloatArray, lines: FloatArray, color: FloatArray) {
        if (lines.size < 6) return
        val buf = toBuffer(lines)
        GLES20.glUseProgram(colorProgram)
        GLES20.glUniformMatrix4fv(colorMvpHandle, 1, false, vp, 0)
        GLES20.glUniform4f(colorColorHandle, color[0], color[1], color[2], if (color.size > 3) color[3] else 1f)
        buf.position(0)
        GLES20.glEnableVertexAttribArray(colorPosHandle)
        GLES20.glVertexAttribPointer(colorPosHandle, 3, GLES20.GL_FLOAT, false, 0, buf)
        GLES20.glLineWidth(3f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, lines.size / 3)
        GLES20.glDisableVertexAttribArray(colorPosHandle)
    }

    private fun drawPoints(vp: FloatArray, pts: FloatArray, size: Float) {
        if (pts.size < 3) return
        val buf = toBuffer(pts)
        GLES20.glUseProgram(colorProgram)
        GLES20.glUniformMatrix4fv(colorMvpHandle, 1, false, vp, 0)
        GLES20.glUniform4f(colorColorHandle, 1f, 0.85f, 0.1f, 1f)
        buf.position(0)
        GLES20.glEnableVertexAttribArray(colorPosHandle)
        GLES20.glVertexAttribPointer(colorPosHandle, 3, GLES20.GL_FLOAT, false, 0, buf)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, pts.size / 3)
        GLES20.glDisableVertexAttribArray(colorPosHandle)
    }

    private fun drawObjectMarker(obj: SceneObject3D, vp: FloatArray) {
        val color = when {
            obj.isCamera -> floatArrayOf(0.2f,0.8f,1f,1f)
            obj.lightType == 2 -> floatArrayOf(1f,0.6f,0.2f,1f)   // directional
            obj.lightType == 1 -> floatArrayOf(1f,0.9f,0.3f,1f)   // spot
            obj.lightType == 3 -> floatArrayOf(1f,0.7f,0.8f,1f)   // area
            else -> floatArrayOf(1f,0.95f,0.6f,1f)                // point
        }
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, obj.positionX, obj.positionY, obj.positionZ)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        drawLine(mvp, -0.22f,0f,0f, 0.22f,0f,0f, color[0],color[1],color[2],1f)
        drawLine(mvp, 0f,-0.22f,0f, 0f,0.22f,0f, color[0],color[1],color[2],1f)
        drawLine(mvp, 0f,0f,-0.22f, 0f,0f,0.22f, color[0],color[1],color[2],1f)
        if (obj.isLight) {
            // light ring
            val seg = 12
            for (i in 0 until seg) {
                val a0 = 2.0 * PI * i / seg; val a1 = 2.0 * PI * (i + 1) / seg
                drawLine(mvp,
                    (0.3 * cos(a0)).toFloat(), 0f, (0.3 * sin(a0)).toFloat(),
                    (0.3 * cos(a1)).toFloat(), 0f, (0.3 * sin(a1)).toFloat(),
                    color[0],color[1],color[2],1f)
            }
        }
    }

    private fun drawSelectionBox(obj: SceneObject3D, mesh: MeshData, vp: FloatArray) {
        val ms = mesh.maxSize()
        val normScale = 2f / ms
        val minX = (mesh.minX - mesh.centerX()) * normScale
        val maxX = (mesh.maxX - mesh.centerX()) * normScale
        val minY = 0f
        val maxY = (mesh.maxY - mesh.minY) * normScale
        val minZ = (mesh.minZ - mesh.centerZ()) * normScale
        val maxZ = (mesh.maxZ - mesh.centerZ()) * normScale

        val corners = arrayOf(
            floatArrayOf(minX,minY,minZ), floatArrayOf(maxX,minY,minZ), floatArrayOf(maxX,maxY,minZ), floatArrayOf(minX,maxY,minZ),
            floatArrayOf(minX,minY,maxZ), floatArrayOf(maxX,minY,maxZ), floatArrayOf(maxX,maxY,maxZ), floatArrayOf(minX,maxY,maxZ)
        )
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, obj.positionX, obj.positionY, obj.positionZ)
        Matrix.rotateM(model, 0, obj.rotationX, 1f, 0f, 0f)
        Matrix.rotateM(model, 0, obj.rotationY, 0f, 1f, 0f)
        Matrix.rotateM(model, 0, obj.rotationZ, 0f, 0f, 1f)
        Matrix.scaleM(model, 0, obj.scaleX, obj.scaleY, obj.scaleZ)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)

        val edges = listOf(0 to 1,1 to 2,2 to 3,3 to 0,4 to 5,5 to 6,6 to 7,7 to 4,0 to 4,1 to 5,2 to 6,3 to 7)
        val lines = mutableListOf<Float>()
        for ((a,b) in edges) {
            lines.add(corners[a][0]); lines.add(corners[a][1]); lines.add(corners[a][2])
            lines.add(corners[b][0]); lines.add(corners[b][1]); lines.add(corners[b][2])
        }
        drawColoredLines(mvp, lines.toFloatArray(), floatArrayOf(1f, 0.9f, 0.2f, 1f))
    }

    private fun buildGrid() {
        val lines = mutableListOf<Float>()
        val size = 10
        for (i in -size..size) {
            lines.add(i.toFloat()); lines.add(0f); lines.add(-size.toFloat())
            lines.add(i.toFloat()); lines.add(0f); lines.add(size.toFloat())
            lines.add(-size.toFloat()); lines.add(0f); lines.add(i.toFloat())
            lines.add(size.toFloat()); lines.add(0f); lines.add(i.toFloat())
        }
        gridVertexCount = lines.size / 3
        gridBuffer = toBuffer(lines.toFloatArray())
    }

    private fun getOrCreateGpuMesh(obj: SceneObject3D, mesh: MeshData): GpuMesh {
        val key = obj.id + "#" + obj.meshGen + "#" + mesh.vertexCount + "#" + obj.smoothShaded
        val cached = meshCache[key]
        if (cached != null) return cached
        // drop stale entries for this object
        val stale = meshCache.keys.filter { it.startsWith(obj.id + "#") && it != key }
        stale.forEach { meshCache.remove(it) }
        val gm = GpuMesh(
            toBuffer(mesh.vertices),
            toBuffer(mesh.normals),
            mesh.vertexCount,
            mesh.uvs?.let { toBuffer(it) },
            buildLineBuffer(mesh)
        )
        meshCache[key] = gm
        return gm
    }

    private fun buildLineBuffer(mesh: MeshData): Pair<FloatBuffer, Int>? {
        val v = mesh.vertices
        val lines = FloatArray((v.size / 9) * 18)
        var li = 0
        var vi = 0
        while (vi + 8 < v.size) {
            // edge 0-1, 1-2, 2-0
            lines[li++] = v[vi]; lines[li++] = v[vi+1]; lines[li++] = v[vi+2]
            lines[li++] = v[vi+3]; lines[li++] = v[vi+4]; lines[li++] = v[vi+5]
            lines[li++] = v[vi+3]; lines[li++] = v[vi+4]; lines[li++] = v[vi+5]
            lines[li++] = v[vi+6]; lines[li++] = v[vi+7]; lines[li++] = v[vi+8]
            lines[li++] = v[vi+6]; lines[li++] = v[vi+7]; lines[li++] = v[vi+8]
            lines[li++] = v[vi]; lines[li++] = v[vi+1]; lines[li++] = v[vi+2]
            vi += 9
        }
        return toBuffer(lines) to (lines.size / 3)
    }

    private var dummyTex = 0
    private fun dummyTexture(): Int {
        if (dummyTex != 0) return dummyTex
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        val px = ByteBuffer.allocateDirect(4).put(byteArrayOf(0x7F.toByte(), 0x7F.toByte(), 0x7F.toByte(), 0xFF.toByte()))
        px.position(0)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
        dummyTex = tex[0]
        return dummyTex
    }

    private fun loadTexture(path: String): Int {
        return try {
            val bmp = BitmapFactory.decodeFile(path) ?: return 0
            val tex = IntArray(1)
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            // NPOT-safe: CLAMP_TO_EDGE + no mipmaps (GLES2 cannot sample NPOT with REPEAT/mips)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            bmp.recycle()
            tex[0]
        } catch (_: Throwable) { 0 }
    }

    fun clearMeshCache() { meshCache.clear() }
    fun clearTextureCache() {
        textureCache.values.forEach { GLES20.glDeleteTextures(1, intArrayOf(it), 0) }
        textureCache.clear()
    }

    /** Drop one cached texture so the next draw re-decodes the file (texture replace/reload). */
    private val pendingTexDeletes = java.util.concurrent.ConcurrentLinkedQueue<Int>()

    fun invalidateTexture(path: String) {
        textureCache.remove(path)?.let { pendingTexDeletes.add(it) }
    }

    private fun flushTextureDeletes() {
        while (true) {
            val id = pendingTexDeletes.poll() ?: break
            try { GLES20.glDeleteTextures(1, intArrayOf(id), 0) } catch (_: Throwable) {}
        }
    }

    private fun toBuffer(data: FloatArray): FloatBuffer {
        val bb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
        val fb = bb.asFloatBuffer()
        fb.put(data)
        fb.position(0)
        return fb
    }

    private fun createProgram(vs: String, fs: String): Int {
        val v = loadShader(GLES20.GL_VERTEX_SHADER, vs)
        val f = loadShader(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        return p
    }

    private fun loadShader(type: Int, code: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, code)
        GLES20.glCompileShader(s)
        return s
    }

    data class GpuMesh(
        val posBuffer: FloatBuffer,
        val normBuffer: FloatBuffer,
        val vertexCount: Int,
        val texBuffer: FloatBuffer?,
        val lineInfo: Pair<FloatBuffer, Int>?
    ) {
        val lineBuffer: FloatBuffer? get() = lineInfo?.first
        val lineCount: Int get() = lineInfo?.second ?: 0
    }

    companion object {
        private const val MESH_VS = """
            uniform mat4 uMVP;
            uniform mat4 uModel;
            uniform mat3 uUvMat;
            attribute vec3 aPos;
            attribute vec3 aNorm;
            attribute vec2 aTex;
            varying vec3 vNorm;
            varying vec3 vWorldPos;
            varying vec2 vTex;
            void main() {
                vec4 world = uModel * vec4(aPos, 1.0);
                vWorldPos = world.xyz;
                vNorm = mat3(uModel) * aNorm;
                vTex = (uUvMat * vec3(aTex, 1.0)).xy;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """
        private const val MESH_FS = """
            precision mediump float;
            uniform vec3 uColor;
            uniform float uOpacity;
            uniform float uMetallic;
            uniform float uRoughness;
            uniform float uAmbient;
            uniform int uLightCount;
            uniform vec4 uLightPosType[4];
            uniform vec4 uLightDirRange[4];
            uniform vec4 uLightColorPower[4];
            uniform vec3 uEyePos;
            uniform int uUseTexture;
            uniform sampler2D uTexture;
            varying vec3 vNorm;
            varying vec3 vWorldPos;
            varying vec2 vTex;
            void main() {
                vec3 n = normalize(vNorm);
                vec3 base = uColor;
                float texAlpha = 1.0;
                if (uUseTexture == 1) {
                    vec4 t = texture2D(uTexture, vTex);
                    texAlpha = t.a;
                    base = mix(base, base * t.rgb * 1.6, 0.85);
                }
                vec3 viewDir = normalize(uEyePos - vWorldPos);
                vec3 diffuse = vec3(0.0);
                vec3 specular = vec3(0.0);
                float shininess = mix(8.0, 128.0, 1.0 - uRoughness);
                for (int i = 0; i < 4; i++) {
                    if (i >= uLightCount) break;
                    vec4 lp = uLightPosType[i];
                    vec4 ld = uLightDirRange[i];
                    vec4 lc = uLightColorPower[i];
                    vec3 l;
                    float atten = 1.0;
                    if (lp.w > 1.5 && lp.w < 2.5) {
                        l = normalize(-ld.xyz);
                    } else {
                        vec3 toL = lp.xyz - vWorldPos;
                        float dist = length(toL);
                        l = toL / max(dist, 0.001);
                        atten = 1.0 / (1.0 + (dist * dist) / max(ld.w * ld.w, 0.01));
                        if (lp.w > 0.5 && lp.w < 1.5) {
                            float cosA = dot(normalize(vWorldPos - lp.xyz), normalize(ld.xyz));
                            float cone = smoothstep(0.55, 0.85, cosA);
                            atten *= cone;
                        } else if (lp.w > 2.5) {
                            atten *= 0.8;
                        }
                    }
                    float diff = max(dot(n, l), 0.0);
                    diffuse += lc.rgb * diff * atten * lc.w;
                    vec3 h = normalize(l + viewDir);
                    float spec = pow(max(dot(n, h), 0.0), shininess) * (1.0 - uRoughness * 0.85);
                    specular += lc.rgb * spec * atten * lc.w * mix(0.15, 1.0, uMetallic);
                }
                if (uLightCount == 0) {
                    float diff = max(dot(n, normalize(vec3(-0.4, 0.8, 0.6))), 0.0);
                    diffuse = vec3(diff * 0.85);
                }
                vec3 color = base * (uAmbient + diffuse * (1.0 - uMetallic * 0.6)) + specular * mix(base, vec3(1.0), uMetallic);
                gl_FragColor = vec4(clamp(color, 0.0, 1.0), uOpacity * texAlpha);
            }
        """
        private const val COLOR_VS = """
            uniform mat4 uMVP;
            attribute vec3 aPos;
            void main() {
                gl_PointSize = 8.0;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """
        private const val COLOR_FS = """
            precision mediump float;
            uniform vec4 uColor;
            void main() { gl_FragColor = uColor; }
        """
        private const val QUAD_VS = """
            uniform mat4 uMVP;
            uniform mat3 uUvMat;
            attribute vec3 aPos;
            attribute vec2 aTex;
            varying vec2 vTex;
            void main() {
                vTex = (uUvMat * vec3(aTex, 1.0)).xy;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """
        private const val QUAD_FS = """
            precision mediump float;
            uniform sampler2D uTexture;
            uniform float uAlpha;
            varying vec2 vTex;
            void main() {
                vec4 t = texture2D(uTexture, vTex);
                gl_FragColor = vec4(t.rgb, t.a * uAlpha);
            }
        """
        private const val QUAD_EXT_FS = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTexture;
            uniform float uAlpha;
            varying vec2 vTex;
            void main() {
                vec4 t = texture2D(uTexture, vTex);
                gl_FragColor = vec4(t.rgb, t.a * uAlpha);
            }
        """
    }
}
