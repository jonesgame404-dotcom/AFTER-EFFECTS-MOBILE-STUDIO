package com.aftereffects.mobilestudio.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.aftereffects.mobilestudio.engine.KeyframeEngine
import com.aftereffects.mobilestudio.model.Composition
import com.aftereffects.mobilestudio.model.Layer
import com.aftereffects.mobilestudio.model.PropertyType

class GraphEditorView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var comp: Composition? = null
    var selectedLayer: Layer? = null
    var propertyType: PropertyType = PropertyType.OPACITY

    private val bgPaint = Paint().apply { color = Color.parseColor("#1A1A1A") }
    private val gridPaint = Paint().apply { color = Color.parseColor("#2E2E2E"); strokeWidth = 1f }
    private val axisPaint = Paint().apply { color = Color.parseColor("#555555"); strokeWidth = 1f }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7CFFB2")
        strokeWidth = 2.5f
        style = Paint.Style.STROKE
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFCC44"); style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#888888"); textSize = 9f * resources.displayMetrics.density }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#BBBBBB"); textSize = 10f * resources.displayMetrics.density }
    private val playheadPaint = Paint().apply { color = Color.parseColor("#4FC3F7"); strokeWidth = 1.5f }

    fun setData(c: Composition?, layer: Layer?, prop: PropertyType = PropertyType.OPACITY) {
        comp = c
        selectedLayer = layer
        propertyType = prop
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val c = comp ?: return
        val layer = selectedLayer
        val padL = 36f * resources.displayMetrics.density
        val padR = 16f * resources.displayMetrics.density
        val padT = 10f * resources.displayMetrics.density
        val padB = 16f * resources.displayMetrics.density
        val gw = width - padL - padR
        val gh = height - padT - padB
        if (gw <= 10 || gh <= 10) return

        // grid
        for (i in 0..4) {
            val y = padT + gh * i / 4f
            canvas.drawLine(padL, y, padL + gw, y, gridPaint)
            val v = (100 - i * 25)
            canvas.drawText(v.toString(), 4f, y + 4f, textPaint)
        }
        for (i in 0..6) {
            val x = padL + gw * i / 6f
            canvas.drawLine(x, padT, x, padT + gh, gridPaint)
        }

        val label = when (propertyType) {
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

        fun valueToY(v: Float): Float {
            val norm = (v - minV) / (maxV - minV)
            return padT + gh * (1f - norm)
        }
        fun timeToX(t: Long): Float = padL + (t.toFloat() / duration) * gw

        // draw curve
        val path = Path()
        var first = true
        val steps = 120
        for (i in 0..steps) {
            val t = (duration.toFloat() * i / steps).toLong()
            val v = if (track != null) KeyframeEngine.evaluate(track, t, defaultFor(propertyType, layer)) else defaultFor(propertyType, layer)
            val x = timeToX(t)
            val y = valueToY(v)
            if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
        }
        canvas.drawPath(path, linePaint)

        // keyframe points
        if (track != null) {
            for (k in track.keyframes) {
                val x = timeToX(k.timeMs)
                val y = valueToY(k.value)
                canvas.drawCircle(x, y, 4f * resources.displayMetrics.density, pointPaint)
            }
        }

        // playhead
        val phX = timeToX(c.currentTimeMs)
        canvas.drawLine(phX, padT, phX, padT + gh, playheadPaint)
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
