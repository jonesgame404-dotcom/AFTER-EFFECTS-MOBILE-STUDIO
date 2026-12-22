package com.aftereffects.mobilestudio.ui3d

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import com.aftereffects.mobilestudio.model.Layer
import com.aftereffects.mobilestudio.engine.KeyframeEngine
import com.aftereffects.mobilestudio.model.PropertyType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

class GLViewportView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    val renderer = SceneRenderer()
    var scene: Scene3DState = Scene3DState()
        set(value) { field = value; renderer.scene = value }

    private var lastX = 0f
    private var lastY = 0f
    private var activePointerId = -1
    private var mode: Int = 0 // 0 orbit, 1 pan
    private var downX = 0f
    private var downY = 0f
    private var movedFar = false
    private var downTime = 0L

    /** single-finger tap (for picking) */
    var onTap: ((Float, Float) -> Unit)? = null
    /** long press (context menu / finish spline) */
    var onLongPress: ((Float, Float) -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            scene.cameraDistance = (scene.cameraDistance / detector.scaleFactor).coerceIn(1.5f, 80f)
            requestRender()
            return true
        }
    })

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        renderer.scene = scene
    }

    fun setSceneState(s: Scene3DState) {
        scene = s
        renderer.scene = s
        requestRender()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x; lastY = event.y
                downX = event.x; downY = event.y
                downTime = System.currentTimeMillis()
                movedFar = false
                activePointerId = event.getPointerId(0)
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - downX, event.y - downY) > 14f) movedFar = true
                if (event.pointerCount >= 2) {
                    // two-finger: orbit/pan
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    // if also scaling, orbit; otherwise pan
                    if (!scaleDetector.isInProgress) {
                        if (event.pointerCount == 2) {
                            scene.cameraYaw += dx * 0.5f
                            scene.cameraPitch = (scene.cameraPitch + dy * 0.5f).coerceIn(-80f, 80f)
                        }
                    }
                    requestRender()
                    lastX = event.x; lastY = event.y
                } else if (!scaleDetector.isInProgress) {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    // one-finger: orbit (simple default) unless in object drag mode handled externally
                    if (scene.touchMode == TouchMode.ORBIT) {
                        scene.cameraYaw += dx * 0.5f
                        scene.cameraPitch = (scene.cameraPitch + dy * 0.5f).coerceIn(-80f, 80f)
                        requestRender()
                    } else if (scene.touchMode == TouchMode.PAN) {
                        scene.cameraPanX -= dx * 0.01f
                        scene.cameraPanY += dy * 0.01f
                        requestRender()
                    } else {
                        // SELECT/MOVE: delegate to callback
                        scene.onDrag?.invoke(dx, dy)
                        requestRender()
                    }
                    lastX = event.x; lastY = event.y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!movedFar && event.pointerCount <= 1) {
                    if (System.currentTimeMillis() - downTime > 550) {
                        onLongPress?.invoke(event.x, event.y)
                    } else {
                        onTap?.invoke(event.x, event.y)
                    }
                } else {
                    scene.onDragEnd?.invoke()
                }
            }
        }
        return true
    }
}

enum class TouchMode { SELECT, MOVE, ROTATE, SCALE, ORBIT, PAN }

class Scene3DState {
    var cameraYaw: Float = 25f
    var cameraPitch: Float = 18f
    var cameraDistance: Float = 8f
    var cameraPanX: Float = 0f
    var cameraPanY: Float = 1f
    var cameraFov: Float = 45f

    var touchMode: TouchMode = TouchMode.ORBIT
    var selectedObjectId: String? = null
    var showGrid: Boolean = true
    var showGizmo: Boolean = true
    var lightIntensity: Float = 1.0f
    var shadowsEnabled: Boolean = true

    // Viewport / shading state
    var orthoMode: Boolean = false
    var shadingMode: Int = 1 // 0 wireframe, 1 solid, 2 material, 3 rendered
    var showAxes: Boolean = true
    var showMeasurements: Boolean = false
    var lookThroughCameraId: String? = null // null = orbit viewport camera
    var ambientLight: Float = 0.35f

    // Edit-mode overlays (world space lines & points for selection highlight)
    @Volatile var overlayLines: FloatArray? = null      // xyz pairs
    @Volatile var overlayLineColor: FloatArray = floatArrayOf(1f, 0.85f, 0.1f, 1f)
    @Volatile var overlayPoints: FloatArray? = null     // xyz per point
    @Volatile var overlayPointSize: Float = 8f

    // Media: fullscreen background (image texture or video external texture)
    @Volatile var backgroundTextureId: Int = 0
    @Volatile var backgroundVideoTextureId: Int = 0
    @Volatile var backgroundAlpha: Float = 1f
    @Volatile var backgroundFit: Int = 0 // 0 fit, 1 fill, 2 stretch

    @Volatile var objects: List<SceneObject3D> = emptyList()
    var currentTimeMs: Long = 0L

    var onDrag: ((dx: Float, dy: Float) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null
}

data class SceneObject3D(
    val id: String,
    var name: String,
    var mesh: MeshData?,
    var positionX: Float = 0f,
    var positionY: Float = 0f,
    var positionZ: Float = 0f,
    var rotationX: Float = 0f,
    var rotationY: Float = 0f,
    var rotationZ: Float = 0f,
    var scaleX: Float = 1f,
    var scaleY: Float = 1f,
    var scaleZ: Float = 1f,
    var baseColor: Int = android.graphics.Color.parseColor("#B388FF"),
    var roughness: Float = 0.5f,
    var visible: Boolean = true,
    var locked: Boolean = false,
    var isCamera: Boolean = false,
    var isLight: Boolean = false,
    var isBackground: Boolean = false,
    var layerRef: Layer? = null,
    // material
    var metallic: Float = 0f,
    var opacity: Float = 1f,
    var texturePath: String? = null,
    var normalPath: String? = null,
    var smoothShaded: Boolean = false,
    // media
    var videoTextureId: Int = 0,     // GL external-OES texture for video layers
    var textureHasAlpha: Boolean = false,
    var textureRotation: Float = 0f,
    var textureFlipH: Boolean = false,
    var textureFlipV: Boolean = false,
    var textureCrop: FloatArray = floatArrayOf(0f, 0f, 1f, 1f), // l,t,r,b normalized
    // lights / cameras
    var lightType: Int = 0,          // 0 point, 1 spot, 2 directional, 3 area
    var lightColor: Int = 0xFFFFFF,
    var lightPower: Float = 1f,
    var lightRange: Float = 10f,
    var focalLength: Float = 50f,    // camera focal length (mm)
    // mesh edit generation — bump to invalidate GPU cache after in-place edits
    var meshGen: Int = 0
)
