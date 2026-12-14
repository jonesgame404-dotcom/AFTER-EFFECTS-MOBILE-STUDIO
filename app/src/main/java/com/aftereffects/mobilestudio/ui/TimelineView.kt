package com.aftereffects.mobilestudio.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.aftereffects.mobilestudio.model.Composition
import com.aftereffects.mobilestudio.model.Layer
import com.aftereffects.mobilestudio.model.PropertyType
import com.aftereffects.mobilestudio.engine.KeyframeEngine
import kotlin.math.max
import kotlin.math.min

class TimelineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    interface TimelineListener {
        fun onTimeChanged(timeMs: Long)
        fun onLayerSelected(layerId: String?)
        fun onLayerMoved(layer: Layer)
    }

    var listener: TimelineListener? = null
    var comp: Composition? = null
    var selectedLayerId: String? = null

    var pixelsPerSecond: Float = 120f
    var scrollXpx: Float = 0f
    private val rowHeight = 28f * resources.displayMetrics.density
    private val rulerHeight = 24f * resources.displayMetrics.density

    private val rulerBg = Paint().apply { color = Color.parseColor("#252525") }
    private val rulerText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#AAAAAA"); textSize = 10f * resources.displayMetrics.density }
    private val gridPaint = Paint().apply { color = Color.parseColor("#333333"); strokeWidth = 1f }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4FC3F7"); strokeWidth = 2f * resources.displayMetrics.density }
    private val playheadHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4FC3F7"); style = Paint.Style.FILL }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 9f * resources.displayMetrics.density }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFCC44"); style = Paint.Style.FILL }
    private val selectedStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 1.5f * resources.displayMetrics.density }

    private var draggingPlayhead = false
    private var draggingLayer: Layer? = null
    private var dragLayerStartX = 0f
    private var dragLayerOriginalStart = 0L

    fun setComposition(c: Composition?) {
        comp = c
        invalidate()
    }

    private fun timeToX(timeMs: Long): Float {
        return (timeMs / 1000f) * pixelsPerSecond - scrollXpx
    }
    private fun xToTime(x: Float): Long {
        return (((x + scrollXpx) / pixelsPerSecond) * 1000f).toLong().coerceAtLeast(0L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val c = comp ?: return

        // Ruler
        canvas.drawRect(0f, 0f, width.toFloat(), rulerHeight, rulerBg)

        val totalSec = max(1, (c.durationMs / 1000f).toInt() + 2)
        for (s in 0..totalSec) {
            val x = timeToX(s * 1000L)
            if (x < -50 || x > width + 50) continue
            canvas.drawLine(x, rulerHeight - 10f * resources.displayMetrics.density, x, rulerHeight, gridPaint)
            if (s % 1 == 0) {
                val label = String.format("%02ds", s)
                canvas.drawText(label, x + 3f, rulerHeight - 4f * resources.displayMetrics.density, rulerText)
            }
            // vertical grid line down
            val gridLine = Paint().apply { color = Color.parseColor("#2A2A2A"); strokeWidth = 1f }
            canvas.drawLine(x, rulerHeight, x, height.toFloat(), gridLine)
        }
        // half-second ticks
        var t = 0
        while (t <= totalSec * 1000) {
            val x = timeToX(t.toLong())
            if (x >= 0 && x <= width) {
                canvas.drawLine(x, rulerHeight - 5f * resources.displayMetrics.density, x, rulerHeight, gridPaint)
            }
            t += 500
        }

        // Layer rows / bars
        c.layers.forEachIndexed { index, layer ->
            val top = rulerHeight + index * rowHeight
            val bottom = top + rowHeight
            if (bottom < rulerHeight || top > height) return@forEachIndexed

            // row bg
            val rowBg = Paint().apply { color = if (index % 2 == 0) Color.parseColor("#1F1F1F") else Color.parseColor("#232323") }
            canvas.drawRect(0f, top, width.toFloat(), bottom, rowBg)

            val left = timeToX(layer.startTimeMs)
            val right = timeToX(layer.startTimeMs + (layer.outPointMs - layer.inPointMs))
            val barTop = top + 4f * resources.displayMetrics.density
            val barBottom = bottom - 4f * resources.displayMetrics.density

            barPaint.color = layer.labelColor
            barPaint.alpha = if (layer.visible) 210 else 90
            val r = 4f * resources.displayMetrics.density
            canvas.drawRoundRect(RectF(left, barTop, right, barBottom), r, r, barPaint)

            if (layer.id == selectedLayerId) {
                canvas.drawRoundRect(RectF(left, barTop, right, barBottom), r, r, selectedStroke)
            }

            // label
            val name = layer.name
            val textX = left + 6f * resources.displayMetrics.density
            val textY = (barTop + barBottom) / 2f + barText.textSize / 3f
            canvas.save()
            canvas.clipRect(left + 2, barTop, right - 2, barBottom)
            canvas.drawText(name, max(textX, left + 4f), textY, barText)
            canvas.restore()

            // keyframe diamonds
            val allKeyTimes = layer.tracks.flatMap { it.keyframes.map { k -> k.timeMs } }.distinct()
            for (kt in allKeyTimes) {
                val kx = timeToX(kt)
                if (kx < left - 10 || kx > right + 10) continue
                val cy = (barTop + barBottom) / 2f
                val d = 5f * resources.displayMetrics.density
                val path = Path()
                path.moveTo(kx, cy - d)
                path.lineTo(kx + d, cy)
                path.lineTo(kx, cy + d)
                path.lineTo(kx - d, cy)
                path.close()
                canvas.drawPath(path, keyPaint)
            }
        }

        // Playhead
        val phX = timeToX(c.currentTimeMs)
        canvas.drawLine(phX, 0f, phX, height.toFloat(), playheadPaint)
        val headW = 10f * resources.displayMetrics.density
        val headH = 12f * resources.displayMetrics.density
        val head = Path().apply {
            moveTo(phX - headW/2, 0f)
            lineTo(phX + headW/2, 0f)
            lineTo(phX + headW/2, headH * 0.6f)
            lineTo(phX, headH)
            lineTo(phX - headW/2, headH * 0.6f)
            close()
        }
        canvas.drawPath(head, playheadHeadPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val c = comp ?: return false
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val phX = timeToX(c.currentTimeMs)
                if (kotlin.math.abs(x - phX) < 30f || y < rulerHeight) {
                    draggingPlayhead = true
                    movePlayhead(x, c)
                    return true
                }
                // find layer row
                val row = ((y - rulerHeight) / rowHeight).toInt()
                if (row in c.layers.indices) {
                    val layer = c.layers[row]
                    selectedLayerId = layer.id
                    listener?.onLayerSelected(layer.id)
                    val left = timeToX(layer.startTimeMs)
                    val right = timeToX(layer.startTimeMs + (layer.outPointMs - layer.inPointMs))
                    if (x in left..right) {
                        draggingLayer = layer
                        dragLayerStartX = x
                        dragLayerOriginalStart = layer.startTimeMs
                    }
                    invalidate()
                    return true
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingPlayhead) {
                    movePlayhead(x, c)
                    return true
                }
                val dl = draggingLayer
                if (dl != null) {
                    val dx = x - dragLayerStartX
                    val dtMs = ((dx / pixelsPerSecond) * 1000f).toLong()
                    val newStart = (dragLayerOriginalStart + dtMs).coerceAtLeast(0L)
                    val delta = newStart - dl.startTimeMs
                    dl.startTimeMs = newStart
                    dl.inPointMs += delta
                    dl.outPointMs += delta
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingLayer != null) {
                    listener?.onLayerMoved(draggingLayer!!)
                }
                draggingPlayhead = false
                draggingLayer = null
            }
        }
        return true
    }

    private fun movePlayhead(x: Float, c: Composition) {
        val t = xToTime(x).coerceIn(0L, c.durationMs)
        c.currentTimeMs = t
        listener?.onTimeChanged(t)
        invalidate()
    }

    fun scrollByPx(dx: Float) {
        scrollXpx = (scrollXpx + dx).coerceAtLeast(0f)
        invalidate()
    }
}
