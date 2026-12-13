package com.aftereffects.mobilestudio.ui3d

import android.opengl.GLES20
import android.opengl.GLSurfaceView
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
    private val normalMat = FloatArray(16)
    private val temp = FloatArray(16)

    private var meshProgram = 0
    private var colorProgram = 0

    private var meshPosHandle = 0
    private var meshNormHandle = 0
    private var meshMvpHandle = 0
    private var meshModelHandle = 0
    private var meshColorHandle = 0
    private var meshLightDirHandle = 0
    private var meshLightIntensityHandle = 0

    private var colorPosHandle = 0
    private var colorMvpHandle = 0
    private var colorColorHandle = 0

    private var gridBuffer: FloatBuffer? = null
    private var gridVertexCount = 0
    private var axisBuffer: FloatBuffer? = null
    private var axisColors: FloatBuffer? = null
    private var axisVertexCount = 0

    private val meshCache = mutableMapOf<String, GpuMesh>()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.45f, 0.67f, 0.89f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        meshProgram = createProgram(MESH_VS, MESH_FS)
        colorProgram = createProgram(COLOR_VS, COLOR_FS)

        meshPosHandle = GLES20.glGetAttribLocation(meshProgram, "aPos")
        meshNormHandle = GLES20.glGetAttribLocation(meshProgram, "aNorm")
        meshMvpHandle = GLES20.glGetUniformLocation(meshProgram, "uMVP")
        meshModelHandle = GLES20.glGetUniformLocation(meshProgram, "uModel")
        meshColorHandle = GLES20.glGetUniformLocation(meshProgram, "uColor")
        meshLightDirHandle = GLES20.glGetUniformLocation(meshProgram, "uLightDir")
        meshLightIntensityHandle = GLES20.glGetUniformLocation(meshProgram, "uLightIntensity")

        colorPosHandle = GLES20.glGetAttribLocation(colorProgram, "aPos")
        colorMvpHandle = GLES20.glGetUniformLocation(colorProgram, "uMVP")
        colorColorHandle = GLES20.glGetUniformLocation(colorProgram, "uColor")

        buildGrid()
        buildAxes()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val ratio = width.toFloat() / height.coerceAtLeast(1).toFloat()
        Matrix.perspectiveM(proj, 0, scene.cameraFov, ratio, 0.1f, 200f)
    }

    override fun onDrawFrame(gl: GL10?) {
        try {
            val s = scene
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

            // camera
            val yaw = Math.toRadians(s.cameraYaw.toDouble())
            val pitch = Math.toRadians(s.cameraPitch.toDouble())
            val camX = (s.cameraDistance * cos(pitch) * sin(yaw) + s.cameraPanX).toFloat()
            val camY = (s.cameraDistance * sin(pitch) + s.cameraPanY).toFloat()
            val camZ = (s.cameraDistance * cos(pitch) * cos(yaw)).toFloat()
            Matrix.setLookAtM(view, 0, camX, camY, camZ, s.cameraPanX, s.cameraPanY, 0f, 0f, 1f, 0f)
            Matrix.multiplyMM(vp, 0, proj, 0, view, 0)

            if (s.showGrid) drawGrid(vp)
            drawAxes(vp)

            val lightDir = floatArrayOf(-0.4f, 0.8f, 0.6f)
            normalize3(lightDir)

            val objects = s.objects.toList()
            for (obj in objects) {
                try {
                    if (!obj.visible) continue
                    if (obj.isCamera || obj.isLight) {
                        drawObjectMarker(obj, vp)
                        continue
                    }
                    val mesh = obj.mesh ?: continue
                    val gpu = getOrCreateGpuMesh(obj.id, mesh)

                    Matrix.setIdentityM(model, 0)
                    Matrix.translateM(model, 0, obj.positionX, obj.positionY, obj.positionZ)
                    Matrix.rotateM(model, 0, obj.rotationX, 1f, 0f, 0f)
                    Matrix.rotateM(model, 0, obj.rotationY, 0f, 1f, 0f)
                    Matrix.rotateM(model, 0, obj.rotationZ, 0f, 0f, 1f)
                    Matrix.scaleM(model, 0, obj.scaleX, obj.scaleY, obj.scaleZ)

                    // normalize model size
                    val ms = mesh.maxSize().coerceAtLeast(0.0001f)
                    val normScale = 2f / ms
                    Matrix.scaleM(model, 0, normScale, normScale, normScale)
                    Matrix.translateM(model, 0, -mesh.centerX(), -mesh.minY, -mesh.centerZ())

                    Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)

                    GLES20.glUseProgram(meshProgram)
                    GLES20.glUniformMatrix4fv(meshMvpHandle, 1, false, mvp, 0)
                    GLES20.glUniformMatrix4fv(meshModelHandle, 1, false, model, 0)

                    val r = ((obj.baseColor shr 16) and 0xFF) / 255f
                    val g = ((obj.baseColor shr 8) and 0xFF) / 255f
                    val b = (obj.baseColor and 0xFF) / 255f
                    GLES20.glUniform3f(meshColorHandle, r, g, b)
                    GLES20.glUniform3f(meshLightDirHandle, lightDir[0], lightDir[1], lightDir[2])
                    GLES20.glUniform1f(meshLightIntensityHandle, s.lightIntensity)

                    gpu.posBuffer.position(0)
                    GLES20.glEnableVertexAttribArray(meshPosHandle)
                    GLES20.glVertexAttribPointer(meshPosHandle, 3, GLES20.GL_FLOAT, false, 0, gpu.posBuffer)

                    gpu.normBuffer.position(0)
                    GLES20.glEnableVertexAttribArray(meshNormHandle)
                    GLES20.glVertexAttribPointer(meshNormHandle, 3, GLES20.GL_FLOAT, false, 0, gpu.normBuffer)

                    GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, gpu.vertexCount)

                    GLES20.glDisableVertexAttribArray(meshPosHandle)
                    GLES20.glDisableVertexAttribArray(meshNormHandle)

                    // selection outline (wireframe-ish box)
                    if (obj.id == s.selectedObjectId) {
                        drawSelectionBox(obj, mesh, vp)
                    }
                } catch (_: Throwable) {
                    // skip broken object, keep rendering others
                }
            }
        } catch (_: Throwable) {
            // never crash GL thread
        }
    }

    private fun drawGrid(vp: FloatArray) {
        val buf = gridBuffer ?: return
        GLES20.glUseProgram(colorProgram)
        GLES20.glUniformMatrix4fv(colorMvpHandle, 1, false, vp, 0)
        GLES20.glUniform4f(colorColorHandle, 0.35f, 0.35f, 0.4f, 0.5f)
        buf.position(0)
        GLES20.glEnableVertexAttribArray(colorPosHandle)
        GLES20.glVertexAttribPointer(colorPosHandle, 3, GLES20.GL_FLOAT, false, 0, buf)
        GLES20.glLineWidth(1f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridVertexCount)
        GLES20.glDisableVertexAttribArray(colorPosHandle)
    }

    private fun drawAxes(vp: FloatArray) {
        // X red, Y green, Z blue
        drawLine(vp, 0f,0f,0f, 2f,0f,0f, 1f,0.2f,0.2f, 1f)
        drawLine(vp, 0f,0f,0f, 0f,2f,0f, 0.2f,1f,0.2f, 1f)
        drawLine(vp, 0f,0f,0f, 0f,0f,2f, 0.3f,0.5f,1f, 1f)
    }

    private fun drawLine(vp: FloatArray, x1:Float,y1:Float,z1:Float,x2:Float,y2:Float,z2:Float,r:Float,g:Float,b:Float,a:Float) {
        val buf = toBuffer(floatArrayOf(x1,y1,z1,x2,y2,z2))
        GLES20.glUseProgram(colorProgram)
        GLES20.glUniformMatrix4fv(colorMvpHandle, 1, false, vp, 0)
        GLES20.glUniform4f(colorColorHandle, r,g,b,a)
        buf.position(0)
        GLES20.glEnableVertexAttribArray(colorPosHandle)
        GLES20.glVertexAttribPointer(colorPosHandle, 3, GLES20.GL_FLOAT, false, 0, buf)
        GLES20.glLineWidth(3f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, 2)
        GLES20.glDisableVertexAttribArray(colorPosHandle)
    }

    private fun drawSelectionBox(obj: SceneObject3D, mesh: MeshData, vp: FloatArray) {
        val ms = mesh.maxSize()
        val normScale = 2f / ms
        val minX = (mesh.minX - mesh.centerX()) * normScale
        val maxX = (mesh.maxX - mesh.centerX()) * normScale
        val minY = (mesh.minY - mesh.minY) * normScale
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
        val buf = toBuffer(lines.toFloatArray())
        GLES20.glUseProgram(colorProgram)
        GLES20.glUniformMatrix4fv(colorMvpHandle, 1, false, mvp, 0)
        GLES20.glUniform4f(colorColorHandle, 1f, 0.9f, 0.2f, 1f)
        buf.position(0)
        GLES20.glEnableVertexAttribArray(colorPosHandle)
        GLES20.glVertexAttribPointer(colorPosHandle, 3, GLES20.GL_FLOAT, false, 0, buf)
        GLES20.glLineWidth(2f)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, lines.size / 3)
        GLES20.glDisableVertexAttribArray(colorPosHandle)
    }

    private fun drawObjectMarker(obj: SceneObject3D, vp: FloatArray) {
        // draw small marker for camera/light
        val color = if (obj.isCamera) floatArrayOf(0.2f,0.8f,1f,1f) else floatArrayOf(1f,0.9f,0.3f,1f)
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, obj.positionX, obj.positionY, obj.positionZ)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        drawLine(mvp, -0.2f,0f,0f, 0.2f,0f,0f, color[0],color[1],color[2],1f)
        drawLine(mvp, 0f,-0.2f,0f, 0f,0.2f,0f, color[0],color[1],color[2],1f)
        drawLine(mvp, 0f,0f,-0.2f, 0f,0f,0.2f, color[0],color[1],color[2],1f)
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

    private fun buildAxes() {
        axisVertexCount = 6
    }

    private fun getOrCreateGpuMesh(id: String, mesh: MeshData): GpuMesh {
        val cached = meshCache[id]
        if (cached != null && cached.vertexCount == mesh.vertexCount) return cached
        val gm = GpuMesh(toBuffer(mesh.vertices), toBuffer(mesh.normals), mesh.vertexCount)
        meshCache[id] = gm
        return gm
    }

    fun clearMeshCache() { meshCache.clear() }

    private fun toBuffer(data: FloatArray): FloatBuffer {
        val bb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
        val fb = bb.asFloatBuffer()
        fb.put(data)
        fb.position(0)
        return fb
    }

    private fun normalize3(v: FloatArray) {
        val len = sqrt(v[0]*v[0] + v[1]*v[1] + v[2]*v[2]).coerceAtLeast(0.0001f)
        v[0] /= len; v[1] /= len; v[2] /= len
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

    data class GpuMesh(val posBuffer: FloatBuffer, val normBuffer: FloatBuffer, val vertexCount: Int)

    companion object {
        private const val MESH_VS = """
            uniform mat4 uMVP;
            uniform mat4 uModel;
            attribute vec3 aPos;
            attribute vec3 aNorm;
            varying vec3 vNorm;
            varying vec3 vWorldPos;
            void main() {
                vec4 world = uModel * vec4(aPos, 1.0);
                vWorldPos = world.xyz;
                vNorm = mat3(uModel) * aNorm;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """
        private const val MESH_FS = """
            precision mediump float;
            uniform vec3 uColor;
            uniform vec3 uLightDir;
            uniform float uLightIntensity;
            varying vec3 vNorm;
            varying vec3 vWorldPos;
            void main() {
                vec3 n = normalize(vNorm);
                vec3 l = normalize(uLightDir);
                float diff = max(dot(n, l), 0.0);
                float ambient = 0.35;
                vec3 base = uColor;
                vec3 color = base * (ambient + diff * 0.85 * uLightIntensity);
                // simple rim
                float rim = pow(1.0 - max(dot(n, vec3(0.0,0.0,1.0)), 0.0), 2.0) * 0.15;
                color += rim;
                gl_FragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
            }
        """
        private const val COLOR_VS = """
            uniform mat4 uMVP;
            attribute vec3 aPos;
            void main() { gl_Position = uMVP * vec4(aPos, 1.0); }
        """
        private const val COLOR_FS = """
            precision mediump float;
            uniform vec4 uColor;
            void main() { gl_FragColor = uColor; }
        """
    }
}
