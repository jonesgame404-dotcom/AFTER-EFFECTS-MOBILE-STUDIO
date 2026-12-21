package com.aftereffects.mobilestudio.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.aftereffects.mobilestudio.engine.KeyframeEngine
import com.aftereffects.mobilestudio.model.Composition
import com.aftereffects.mobilestudio.model.Keyframe
import com.aftereffects.mobilestudio.model.Layer
import com.aftereffects.mobilestudio.model.PropertyType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class GraphEditorView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    interface GraphListener {
        fun onEditBegin()
        fun onKeyframeEdited()
    }

    var listener: GraphListener? = null
    var comp: Composition? = null
    var selectedLayer: Layer? = null
    var propertyType: PropertyType = PropertyType.OPACITY

    /** false = value graph, true = speed graph (velocity curve like AE's Speed Graph) */
    var speedMode: Boolean = false

    private val bgPaint = Paint().apply { color = Color.parseColor("#1A1A1A") }
    private val gridPaint = Paint().apply { color = Color.parseColor("#2E2E2E"); strokeWidth = 1f }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7CFFB2")
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }
    private val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF8A65")
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFCC44"); style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#888888"); textSize = 9f * resources.displayMetrics.density }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#BBBBBB"); textSize = 10f * resources.displayMetrics.density }
    private val playheadPaint = Paint().apply { color = Color.parseColor("#4FC3F7"); strokeWidth = 1.5f }
    private val tangentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#BFA6FF"); strokeWidth = 1.5f; style = Paint.Style.STROKE
    }

    private var dragKey: Keyframe? = null
    private var dragLayerRef: Layer? = null

    fun setData(c: Composition?, layer: Layer?, prop: PropertyType = PropertyType.OPACITY) {
        comp = c
        selectedLayer = layer
        propertyType = prop
        invalidate()
    }

    // --- geometry helpers (same mapping used for hit-testing) ---
    private val padL get() = 36f * resources.displayMetrics.density
    private val padR get() = 16f * resources.displayMetrics.density
    private val padT get() = 10f * resources.displayMetrics.density
    private val padB get() = 16f * resources.displayMetrics.density

    private var vMin = 0f
    private var vMax = 100f

    private fun valueToY(v: Float): Float {
        val norm = (v - vMin) / (vMax - vMin).coerceAtLeast(0.0001f)
        return padT + (height - padT - padB) * (1f - norm)
    }

    private fun yToValue(y: Float): Float {
        val gh = height - padT - padB
        val norm = 1f - (y - padT) / gh.coerceAtLeast(1f)
        return vMin + (vMax - vMin) * norm
    }

    private fun timeToX(t: Long): Float {
        val duration = comp?.durationMs?.coerceAtLeast(1) ?: 1L
        return padL + (t.toFloat() / duration) * (width - padL - padR)
    }

    private fun xToTime(x: Float): Long {
        val duration = comp?.durationMs?.coerceAtLeast(1) ?: 1L
        val gw = width - padL - padR
        return (((x - padL) / gw.coerceAtLeast(1f)) * duration).toLong().coerceIn(0L, duration)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val c = comp ?: return
        val layer = selectedLayer
        val gw = width - padL - padR
        val gh = height - padT - padB
        if (gw <= 10 || gh <= 10) return

        // grid
        for (i in 0..4) {
            val y = padT + gh * i / 4f
            canvas.drawLine(padL, y, padL + gw, y, gridPaint)
        }
        for (i in 0..6) {
            val x = padL + gw * i / 6f
            canvas.drawLine(x, padT, x, padT + gh, gridPaint)
        }

        val label = (if (speedMode) "Speed: " else "") + when (propertyType) {
            PropertyType.OPACITY -> "Opacity"
            PropertyType.POSITION_X -> "Position X"
            PropertyType.POSITION_Y -> "Position Y"
            PropertyType.POSITION_Z -> "Position Z"
            PropertyType.SCALE_X -> "Scale X"
            PropertyType.SCALE_Y -> "Scale Y"
            PropertyType.SCALE_Z -> "Scale Z"
            PropertyType.ROTATION -> "Rotation"
            PropertyType.ROTATION_X -> "Rotation X"
            PropertyType.ROTATION_Y -> "Rotation Y"
            PropertyType.ROTATION_Z -> "Rotation Z"
            PropertyType.ANCHOR_X -> "Anchor X"
            PropertyType.ANCHOR_Y -> "Anchor Y"
            else -> propertyType.name
        }
        canvas.drawText(label, padL + 6f, padT + 12f, labelPaint)

        if (layer == null) {
            canvas.drawText("Select a layer to see curves", padL + 10f, padT + gh / 2f, textPaint)
            return
        }

        val track = KeyframeEngine.getTrack(layer, propertyType)
        val duration = c.durationMs.coerceAtLeast(1)

        // Determine value range
        var minV = 0f
        var maxV = 100f
        if (track != null && track.keyframes.isNotEmpty()) {
            val vals = track.keyframes.map { it.value }
            minV = minOf(0f, vals.minOrNull() ?: 0f)
            maxV = maxOf(100f, vals.maxOrNull() ?: 100f)
            if (maxV - minV < 10f) maxV = minV + 10f
        }
        if (speedMode) {
            // velocity range: symmetric around 0
            val maxSpeed = estimateMaxSpeed(track, layer, duration)
            minV = -maxSpeed * 1.15f
            maxV = maxSpeed * 1.15f
        }
        vMin = minV
        vMax = maxV

        // y-axis labels
        for (i in 0..4) {
            val v = maxV - (maxV - minV) * i / 4f
            canvas.drawText(String.format("%.0f", v), 4f, padT + gh * i / 4f + 4f, textPaint)
        }

        // draw curve
        val path = Path()
        var first = true
        val steps = 140
        for (i in 0..steps) {
            val t = (duration.toFloat() * i / steps).toLong()
            val v = if (speedMode) {
                speedAt(track, layer, t, duration)
            } else {
                if (track != null) KeyframeEngine.evaluate(track, t, defaultFor(propertyType, layer)) else defaultFor(propertyType, layer)
            }
            val x = timeToX(t)
            val y = valueToY(v)
            if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
        }
        canvas.drawPath(path, if (speedMode) speedPaint else linePaint)

        // keyframe points (value mode: draggable)
        if (track != null && !speedMode) {
            for (k in track.keyframes) {
                val x = timeToX(k.timeMs)
                val y = valueToY(k.value)
                canvas.drawCircle(x, y, 5f * resources.displayMetrics.density, pointPaint)
                // bezier tangent handles for CUSTOM_BEZIER / easing visualization
                if (k.easing == com.aftereffects.mobilestudio.model.EasingType.CUSTOM_BEZIER) {
                    val th = 26f
                    val hx = x + k.outTangentX * th
                    val hy = y - k.outTangentY * th
                    canvas.drawLine(x, y, hx, hy, tangentPaint)
                    canvas.drawCircle(hx, hy, 3f, tangentPaint)
                }
            }
        } else if (track != null && speedMode) {
            for (k in track.keyframes) {
                val x = timeToX(k.timeMs)
                canvas.drawCircle(x, valueToY(0f), 3f * resources.displayMetrics.density, pointPaint)
            }
        }

        // playhead
        val phX = timeToX(c.currentTimeMs)
        canvas.drawLine(phX, padT, phX, padT + gh, playheadPaint)
    }

    private fun estimateMaxSpeed(track: com.aftereffects.mobilestudio.model.PropertyTrack?, layer: Layer, duration: Long): Float {
        if (track == null || track.keyframes.size < 2) return 100f
        var maxS = 1f
        val keys = track.sorted()
        for (i in 0 until keys.size - 1) {
            val dt = ((keys[i + 1].timeMs - keys[i].timeMs) / 1000f).coerceAtLeast(0.001f)
            val dv = abs(keys[i + 1].value - keys[i].value)
            maxS = max(maxS, dv / dt * 1.3f)
        }
        return maxS
    }

    private fun speedAt(track: com.aftereffects.mobilestudio.model.PropertyTrack?, layer: Layer, t: Long, duration: Long): Float {
        if (track == null) return 0f
        val dt = 20L
        val v0 = KeyframeEngine.evaluate(track, max(0L, t - dt), defaultFor(propertyType, layer))
        val v1 = KeyframeEngine.evaluate(track, min(duration, t + dt), defaultFor(propertyType, layer))
        return (v1 - v0) / ((2 * dt) / 1000f)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (speedMode) return false
        val c = comp ?: return false
        val layer = selectedLayer ?: return false
        val track = KeyframeEngine.getTrack(layer, propertyType) ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // hit keyframe
                var best: Keyframe? = null
                var bestD = Float.MAX_VALUE
                for (k in track.keyframes) {
                    val x = timeToX(k.timeMs)
                    val y = valueToY(k.value)
                    val d = abs(event.x - x) + abs(event.y - y)
                    if (d < 22f * resources.displayMetrics.density && d < bestD) {
                        best = k; bestD = d
                    }
                }
                if (best != null) {
                    dragKey = best
                    dragLayerRef = layer
                    listener?.onEditBegin()
                    return true
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val k = dragKey ?: return true
                val t = xToTime(event.x)
                val v = yToValue(event.y)
                k.timeMs = t
                k.value = v
                k.valueX = v; k.valueY = v
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragKey != null) {
                    // keep keyframes sorted
                    track.keyframes.sortBy { it.timeMs }
                    listener?.onKeyframeEdited()
                }
                dragKey = null
                dragLayerRef = null
                invalidate()
                return true
            }
        }
        return true
    }

    private fun defaultFor(type: PropertyType, layer: Layer): Float {
        return when (type) {
            PropertyType.OPACITY -> layer.transform.opacity
            PropertyType.POSITION_X -> layer.transform.positionX
            PropertyType.POSITION_Y -> layer.transform.positionY
            PropertyType.POSITION_Z -> layer.transform.positionZ
            PropertyType.SCALE_X -> layer.transform.scaleX
            PropertyType.SCALE_Y -> layer.transform.scaleY
            PropertyType.SCALE_Z -> layer.transform.scaleZ
            PropertyType.ROTATION -> layer.transform.rotation
            PropertyType.ROTATION_X -> layer.transform.rotationX
            PropertyType.ROTATION_Y -> layer.transform.rotationY
            PropertyType.ROTATION_Z -> layer.transform.rotationZ
            PropertyType.ANCHOR_X -> layer.transform.anchorX
            PropertyType.ANCHOR_Y -> layer.transform.anchorY
            else -> 0f
        }
    }
}
