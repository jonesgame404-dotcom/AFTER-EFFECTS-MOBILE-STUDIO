package com.aftereffects.mobilestudio.model

import android.graphics.Color
import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import java.util.UUID

enum class LayerType {
    SOLID, IMAGE, VIDEO, AUDIO, TEXT, SHAPE, NULL_OBJECT, ADJUSTMENT, CAMERA, LIGHT, MODEL_3D, PARTICLE
}

enum class ToolType {
    SELECT, HAND, ZOOM, ROTATION, PAN_BEHIND,
    RECTANGLE, ROUNDED_RECTANGLE, ELLIPSE, POLYGON, STAR,
    PEN, ADD_VERTEX, DELETE_VERTEX, CONVERT_VERTEX,
    TEXT, BRUSH, CLONE_STAMP, ERASER,
    ROTO_BRUSH, REFINE_EDGE, PUPPET_PIN,
    CAMERA_TOOL, TRANSFORM_3D
}

enum class MaskMode {
    ADD, SUBTRACT, INTERSECT, LIGHTEN, DARKEN, DIFFERENCE, NONE
}

enum class BlendMode {
    NORMAL, MULTIPLY, SCREEN, OVERLAY, SOFT_LIGHT, HARD_LIGHT,
    ADD, LIGHTEN, DARKEN, DIFFERENCE, EXCLUSION,
    HUE, SATURATION, COLOR, LUMINOSITY
}

enum class TrackMatteType {
    NONE, ALPHA, ALPHA_INVERTED, LUMA, LUMA_INVERTED
}

data class Vec2(var x: Float = 0f, var y: Float = 0f) {
    fun copy() = Vec2(x, y)
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(s: Float) = Vec2(x * s, y * s)
}

data class Vec3(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f) {
    fun copy() = Vec3(x, y, z)
}

data class Keyframe(
    var id: String = UUID.randomUUID().toString(),
    var timeMs: Long = 0L,
    var value: Float = 0f,
    // For 2D/3D properties we store components separately as parallel tracks
    var valueX: Float = 0f,
    var valueY: Float = 0f,
    var valueZ: Float = 0f,
    var easing: EasingType = EasingType.LINEAR,
    // Bezier handles for graph editor (normalized)
    var inTangentX: Float = 0.33f,
    var inTangentY: Float = 0.33f,
    var outTangentX: Float = 0.33f,
    var outTangentY: Float = 0.33f
)

enum class EasingType {
    LINEAR, EASE_IN, EASE_OUT, EASE_IN_OUT, HOLD, CUSTOM_BEZIER
}

enum class PropertyType {
    POSITION_X, POSITION_Y, POSITION_Z,
    SCALE_X, SCALE_Y, SCALE_Z,
    ROTATION, ROTATION_X, ROTATION_Y, ROTATION_Z,
    ANCHOR_X, ANCHOR_Y,
    OPACITY,
    // effect params addressed by effectId:paramName
    EFFECT_PARAM,
    MASK_PATH, MASK_FEATHER, MASK_OPACITY, MASK_EXPANSION,
    TEXT_TRACKING, AUDIO_LEVEL
}

data class PropertyTrack(
    var id: String = UUID.randomUUID().toString(),
    var propertyType: PropertyType = PropertyType.OPACITY,
    var effectId: String? = null,
    var paramName: String? = null,
    var keyframes: MutableList<Keyframe> = mutableListOf(),
    var enabled: Boolean = true,
    var expression: String? = null
) {
    fun sorted() = keyframes.sortedBy { it.timeMs }
    fun hasKeyframes() = keyframes.isNotEmpty()
}

data class Transform(
    var positionX: Float = 0f,
    var positionY: Float = 0f,
    var positionZ: Float = 0f,
    var scaleX: Float = 100f,
    var scaleY: Float = 100f,
    var scaleZ: Float = 100f,
    var rotation: Float = 0f,
    var rotationX: Float = 0f,
    var rotationY: Float = 0f,
    var rotationZ: Float = 0f,
    var anchorX: Float = 0f,
    var anchorY: Float = 0f,
    var opacity: Float = 100f
) {
    fun copy() = Transform(positionX, positionY, positionZ, scaleX, scaleY, scaleZ, rotation, rotationX, rotationY, rotationZ, anchorX, anchorY, opacity)
}

data class MaskVertex(
    var x: Float = 0f,
    var y: Float = 0f,
    var inTanX: Float = 0f,
    var inTanY: Float = 0f,
    var outTanX: Float = 0f,
    var outTanY: Float = 0f
)

data class Mask(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "Mask",
    var mode: MaskMode = MaskMode.ADD,
    var vertices: MutableList<MaskVertex> = mutableListOf(),
    var closed: Boolean = true,
    var feather: Float = 0f,
    var opacity: Float = 100f,
    var expansion: Float = 0f,
    var inverted: Boolean = false,
    var pathKeyframes: MutableList<MaskPathKeyframe> = mutableListOf()
)

data class MaskPathKeyframe(
    var id: String = UUID.randomUUID().toString(),
    var timeMs: Long = 0L,
    var vertices: MutableList<MaskVertex> = mutableListOf()
)

data class EffectParam(
    var name: String = "",
    var displayName: String = "",
    var value: Float = 0f,
    var min: Float = 0f,
    var max: Float = 100f,
    var default: Float = 0f,
    var type: ParamType = ParamType.FLOAT,
    var colorValue: Int = Color.WHITE,
    var boolValue: Boolean = false,
    var options: List<String> = emptyList(),
    var selectedOption: Int = 0
)

enum class ParamType { FLOAT, COLOR, BOOL, POINT, ANGLE, OPTION }

data class EffectInstance(
    var id: String = UUID.randomUUID().toString(),
    var type: EffectType = EffectType.GAUSSIAN_BLUR,
    var name: String = "",
    var enabled: Boolean = true,
    var params: MutableList<EffectParam> = mutableListOf()
)

enum class EffectType(val displayName: String, val category: String) {
    GAUSSIAN_BLUR("Gaussian Blur", "Blur & Sharpen"),
    DIRECTIONAL_BLUR("Directional Blur", "Blur & Sharpen"),
    RADIAL_BLUR("Radial Blur", "Blur & Sharpen"),
    SHARPEN("Sharpen", "Blur & Sharpen"),
    GLOW("Glow", "Stylize"),
    DROP_SHADOW("Drop Shadow", "Stylize"),
    MOTION_TILE("Motion Tile", "Stylize"),
    DISPLACEMENT_MAP("Displacement Map", "Distort"),
    TURBULENT_DISPLACE("Turbulent Displace", "Distort"),
    TWIRL("Twirl", "Distort"),
    BULGE("Bulge", "Distort"),
    FRACTAL_NOISE("Fractal Noise", "Noise & Grain"),
    NOISE("Noise", "Noise & Grain"),
    GRAIN("Grain", "Noise & Grain"),
    PARTICLE("Particle Effects", "Generate"),
    LENS_FLARE("Lens Flare", "Generate"),
    FILL("Fill", "Generate"),
    GRADIENT_RAMP("Gradient Ramp", "Generate"),
    CHECKERBOARD("Checkerboard", "Generate"),
    CHROMATIC_ABERRATION("Chromatic Aberration", "Color Correction"),
    GLITCH("Glitch", "Stylize"),
    VHS("VHS", "Stylize"),
    CHROMA_KEY("Chroma Key", "Keying"),
    LUMA_KEY("Luma Key", "Keying"),
    COLOR_CORRECTION("Color Correction", "Color Correction"),
    CURVES("Curves", "Color Correction"),
    LEVELS("Levels", "Color Correction"),
    HUE_SATURATION("Hue/Saturation", "Color Correction"),
    LUMETRI_COLOR("Lumetri Color", "Color Correction"),
    EXPOSURE("Exposure", "Color Correction"),
    TRANSFORM("Transform", "Distort"),
    MOTION_BLUR_EFFECT("Motion Blur", "Blur & Sharpen"),
    INVERT("Invert", "Color Correction"),
    TRITONE("Tritone", "Color Correction"),
    BRIGHTNESS_CONTRAST("Brightness & Contrast", "Color Correction"),
    CC_LIGHT_SWEEP("CC Light Sweep", "Generate")
}

data class TextData(
    var text: String = "Text",
    var fontFamily: String = "sans-serif",
    var fontSize: Float = 72f,
    var color: Int = Color.WHITE,
    var bold: Boolean = false,
    var italic: Boolean = false,
    var alignment: Int = 0, // 0 left,1 center,2 right
    var tracking: Float = 0f,
    var lineSpacing: Float = 1.2f,
    var strokeColor: Int = Color.TRANSPARENT,
    var strokeWidth: Float = 0f,
    var shadow: Boolean = false,
    var shadowColor: Int = Color.BLACK,
    var shadowRadius: Float = 8f,
    var shadowDx: Float = 4f,
    var shadowDy: Float = 4f,
    // Animation
    var animatorType: TextAnimatorType = TextAnimatorType.NONE,
    var animatorProgress: Float = 100f, // 0..100
    var typewriterCursor: Boolean = false,
    var pathText: Boolean = false
)

enum class TextAnimatorType {
    NONE, TYPEWRITER, FADE_IN, SCALE_IN, SLIDE_UP, SLIDE_LEFT, WAVE, LETTER_BY_LETTER, TRACKING_IN
}

data class ShapeData(
    var shapeType: ShapeKind = ShapeKind.RECTANGLE,
    var fillColor: Int = Color.parseColor("#4488FF"),
    var strokeColor: Int = Color.WHITE,
    var strokeWidth: Float = 2f,
    var cornerRadius: Float = 0f,
    var points: Int = 5, // for polygon/star
    var innerRadius: Float = 0.5f, // star inner ratio
    var width: Float = 0f,  // 0 = auto (40% of comp)
    var height: Float = 0f, // 0 = auto (40% of comp)
    var pathVertices: MutableList<MaskVertex> = mutableListOf()
)

enum class ShapeKind { RECTANGLE, ROUNDED_RECTANGLE, ELLIPSE, POLYGON, STAR, PATH }

data class Layer(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "Layer",
    var type: LayerType = LayerType.SOLID,
    var visible: Boolean = true,
    var locked: Boolean = false,
    var solo: Boolean = false,
    var shy: Boolean = false,
    var collapsed: Boolean = true,
    var is3d: Boolean = false,

    var startTimeMs: Long = 0L,
    var inPointMs: Long = 0L,
    var outPointMs: Long = 5000L,
    var durationMs: Long = 5000L,

    var transform: Transform = Transform(),
    var blendMode: BlendMode = BlendMode.NORMAL,

    var parentId: String? = null,

    // Media (image / video layers)
    var mediaData: MediaData? = null,

    // Source
    var solidColor: Int = Color.parseColor("#2A2A2A"),
    var sourcePath: String? = null, // uri/path for media
    var sourceWidth: Int = 0,
    var sourceHeight: Int = 0,
    var sourceDurationMs: Long = 0L,

    // Text
    var textData: TextData? = null,

    // Shape
    var shapeData: ShapeData? = null,

    // Audio
    var volume: Float = 100f,
    var audioMuted: Boolean = false,

    // 3D model
    var modelPath: String? = null,
    var modelData: Model3DData? = null,
    var cameraData: CameraData? = null,
    var lightData: LightData? = null,

    // Effects & masks
    var effects: MutableList<EffectInstance> = mutableListOf(),
    var masks: MutableList<Mask> = mutableListOf(),

    // Track matte (matte source is another layer in the same comp)
    var trackMatteType: TrackMatteType = TrackMatteType.NONE,
    var trackMatteLayerId: String? = null,

    // Pre-composition: when set, this layer renders the referenced composition
    var sourceCompositionId: String? = null,

    // Keyframe tracks
    var tracks: MutableList<PropertyTrack> = mutableListOf(),

    // Motion blur
    var motionBlur: Boolean = false,

    // Time remap
    var timeRemapEnabled: Boolean = false,
    var timeRemapTrack: PropertyTrack? = null,

    // Puppet pins
    var puppetPins: MutableList<PuppetPin> = mutableListOf(),

    // Label color
    var labelColor: Int = Color.parseColor("#7E57C2")
) {
    fun isAudioLayer() = type == LayerType.AUDIO || type == LayerType.VIDEO
    fun isVisualLayer() = type != LayerType.AUDIO
    fun activeAt(timeMs: Long) = visible && timeMs >= inPointMs && timeMs <= outPointMs
    fun localTimeMs(compTimeMs: Long): Long = compTimeMs - startTimeMs + inPointMs
}

data class PuppetPin(
    var id: String = UUID.randomUUID().toString(),
    var x: Float = 0f,
    var y: Float = 0f,
    var type: PuppetPinType = PuppetPinType.POSITION
)

enum class PuppetPinType { POSITION, STARCH, OVERLAP }

data class Composition(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "Comp 1",
    var width: Int = 1920,
    var height: Int = 1080,
    var fps: Float = 30f,
    var pixelAspect: Float = 1f,
    var durationMs: Long = 15000L,
    var backgroundColor: Int = Color.BLACK,
    var showTransparencyGrid: Boolean = false,
    var loopWorkArea: Boolean = true,
    var layers: MutableList<Layer> = mutableListOf(),
    var currentTimeMs: Long = 0L,
    var workAreaStartMs: Long = 0L,
    var workAreaEndMs: Long = 15000L,
    var markers: MutableList<Marker> = mutableListOf(),
    var activeCameraLayerId: String? = null,
    var viewMode: String = "default" // default, active_camera, camera:<id>, front, top, left, right, back, custom_camera
) {
    fun frameDurationMs(): Long = (1000f / fps.coerceAtLeast(1f)).toLong().coerceAtLeast(1)
    fun totalFrames(): Long = (durationMs / frameDurationMs().toFloat()).toLong()
    fun timeToFrame(timeMs: Long): Long = (timeMs / frameDurationMs().toFloat()).toLong()
    fun frameToTime(frame: Long): Long = frame * frameDurationMs()
    fun fpsLabel(): String = if (fps % 1f == 0f) "${fps.toInt()}" else String.format("%.3f", fps)
}

data class Marker(
    var id: String = UUID.randomUUID().toString(),
    var timeMs: Long = 0L,
    var name: String = "Marker",
    var comment: String = "",
    var color: Int = Color.YELLOW
)

data class Project(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "Untitled Project",
    var createdAt: Long = System.currentTimeMillis(),
    var modifiedAt: Long = System.currentTimeMillis(),
    var compositions: MutableList<Composition> = mutableListOf(),
    var activeCompositionId: String? = null,
    var version: Int = 1
) {
    fun activeComp(): Composition? = compositions.find { it.id == activeCompositionId } ?: compositions.firstOrNull()
}

data class RecentProjectEntry(
    var name: String = "",
    var path: String = "",
    var lastOpened: Long = 0L,
    var width: Int = 1920,
    var height: Int = 1080,
    var fps: Int = 30
)

// ---------------- 3D Studio models ----------------

data class Model3DData(
    var format: String = "obj", // obj, glb, gltf, fbx
    var meshName: String = "",
    var baseColor: Int = Color.parseColor("#7C4DFF"),
    var roughness: Float = 0.5f,
    var metallic: Float = 0.1f,
    var opacity: Float = 1f,
    var texturePath: String? = null,
    var normalMapPath: String? = null,
    var castShadows: Boolean = true,
    var receiveShadows: Boolean = true,
    var doubleSided: Boolean = false,
    var // skeleton / character
    bones: MutableList<Bone> = mutableListOf(),
    var boneTracks: MutableList<BoneTrack> = mutableListOf(),
    var clips: MutableList<AnimationClip> = mutableListOf(),
    var activeClipId: String? = null
)

data class CameraData(
    var fov: Float = 45f,
    var near: Float = 0.1f,
    var far: Float = 1000f,
    var orbitDistance: Float = 8f,
    var orbitYaw: Float = 20f,
    var orbitPitch: Float = 15f,
    var panX: Float = 0f,
    var panY: Float = 1f,
    var depthOfField: Boolean = false,
    var focusDistance: Float = 8f,
    var aperture: Float = 2.8f,
    var zoom: Float = 100f,
    var pointOfInterestX: Float = 960f,
    var pointOfInterestY: Float = 540f,
    var pointOfInterestZ: Float = 0f
)

data class LightData(
    var type: String = "point", // point, directional, spot, ambient
    var color: Int = Color.WHITE,
    var intensity: Float = 1.0f,
    var range: Float = 20f,
    var castShadows: Boolean = true,
    var spotAngle: Float = 45f
)

data class MediaData(
    var kind: String = "image",          // image | video | animated
    var role: String = "plane",          // plane | background | texture
    var format: String = "",             // detected format id e.g. "png", "mp4"
    var originalPath: String = "",       // original imported file (app-private copy)
    var playbackPath: String = "",       // normalized file used for playback (may equal original)
    var thumbPath: String? = null,
    var framesDir: String? = null,       // extracted frames for animated images
    var width: Int = 0,
    var height: Int = 0,
    var durationMs: Long = 0L,
    var hasAlpha: Boolean = false,
    var fps: Float = 25f,
    var volume: Float = 1f,              // video audio volume 0..1
    var muted: Boolean = false,
    var loop: Boolean = true,
    var fitMode: String = "fit",         // fit | fill | stretch
    var rotationDeg: Float = 0f,
    var flipH: Boolean = false,
    var flipV: Boolean = false,
    var cropLeft: Float = 0f,            // normalized crop rect 0..1
    var cropTop: Float = 0f,
    var cropRight: Float = 1f,
    var cropBottom: Float = 1f,
    var playbackSpeed: Float = 1f
)

data class Bone(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "Bone",
    var parentId: String? = null,
    var length: Float = 1f,
    // bind pose
    var posX: Float = 0f, var posY: Float = 0f, var posZ: Float = 0f,
    var rotX: Float = 0f, var rotY: Float = 0f, var rotZ: Float = 0f
)

data class BoneTrack(
    var boneId: String = "",
    var property: String = "rotZ", // rotX/rotY/rotZ/posX/posY/posZ
    var keyframes: MutableList<Keyframe> = mutableListOf()
)

data class AnimationClip(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "Clip",
    var durationMs: Long = 1000L,
    var loop: Boolean = true,
    var speed: Float = 1f,
    var source: String = "builtin" // builtin, imported
)
