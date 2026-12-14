package com.aftereffects.mobilestudio.ui3d

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.aftereffects.mobilestudio.engine.KeyframeEngine
import com.aftereffects.mobilestudio.model.Composition
import com.aftereffects.mobilestudio.model.Layer
import com.aftereffects.mobilestudio.model.PropertyType

class MotionPathOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var composition: Composition? = null
    var layer: Layer? = null

    private val pathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFEB3B")
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5722")
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10f * resources.displayMetrics.density
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val comp = composition ?: return
        val l = layer ?: return
        val trackX = KeyframeEngine.getTrack(l, PropertyType.POSITION_X)
        val trackY = KeyframeEngine.getTrack(l, PropertyType.POSITION_Y)
        if (trackX == null && trackY == null) {
            canvas.drawText("No position keyframes (add keyframes to see motion path)", 20f, 40f, textPaint)
            return
        }

        val duration = comp.durationMs.coerceAtLeast(1L)
        val cx = width / 2f
        val cy = height / 2f
        val path = Path()
        var first = true
        val steps = 80
        for (i in 0..steps) {
            val t = (duration * i / steps)
            val x = KeyframeEngine.getValue(l, PropertyType.POSITION_X, t, l.transform.positionX)
            val y = KeyframeEngine.getValue(l, PropertyType.POSITION_Y, t, l.transform.positionY)
            // map composition-space coords into overlay space (centered)
            val px = cx + x * 0.8f
            val py = cy - y * 0.8f
            if (first) { path.moveTo(px, py); first = false } else path.lineTo(px, py)
        }
        canvas.drawPath(path, pathPaint)

        // draw keyframe points
        val keys = (trackX?.keyframes?.map { it.timeMs } ?: emptyList()) + (trackY?.keyframes?.map { it.timeMs } ?: emptyList())
        val uniq = keys.distinct().sorted()
        for (t in uniq) {
            val x = KeyframeEngine.getValue(l, PropertyType.POSITION_X, t, l.transform.positionX)
            val y = KeyframeEngine.getValue(l, PropertyType.POSITION_Y, t, l.transform.positionY)
            val px = cx + x * 0.8f
            val py = cy - y * 0.8f
            canvas.drawCircle(px, py, 5f * resources.displayMetrics.density, pointPaint)
        }

        canvas.drawText("Motion Path (${uniq.size} key points)", 20f, 30f, textPaint)
    }
}
