package com.aftereffects.mobilestudio.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.aftereffects.mobilestudio.model.Composition
import com.aftereffects.mobilestudio.model.Keyframe
import com.aftereffects.mobilestudio.model.Layer
import com.aftereffects.mobilestudio.engine.KeyframeEngine
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class TimelineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    interface TimelineListener {
        fun onTimeChanged(timeMs: Long)
        fun onLayerSelected(layerId: String?)
        fun onLayerMoved(layer: Layer)
        /** Called once when a mutating interaction starts (trim, keyframe move, work area). */
        fun onInteractionBegin() {}
        fun onWorkAreaChanged(startMs: Long, endMs: Long) {}
        fun onLayerDoubleClick(layer: Layer) {}
    }

    var listener: TimelineListener? = null
    var comp: Composition? = null
    var selectedLayerId: String? = null

    var pixelsPerSecond: Float = 120f
    var scrollXpx: Float = 0f
    private val density = resources.displayMetrics.density
    private val rowHeight = 28f * density
    private val rulerHeight = 24f * density
    private val workAreaHeight = 10f * density

    private val rulerBg = Paint().apply { color = Color.parseColor("#252525") }
    private val rulerText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#AAAAAA"); textSize = 10f * density }
    private val gridPaint = Paint().apply { color = Color.parseColor("#333333"); strokeWidth = 1f }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4FC3F7"); strokeWidth = 2f * density }
    private val playheadHeadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4FC3F7"); style = Paint.Style.FILL }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 9f * density }
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFCC44"); style = Paint.Style.FILL }
    private val keySelectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF7043"); style = Paint.Style.FILL }
    private val selectedStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 1.5f * density }
    private val workAreaPaint = Paint().apply { color = Color.parseColor("#2E5A8E"); alpha = 160 }
    private val workHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#5B9BD5"); style = Paint.Style.FILL }
    private val trimHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFE082"); style = Paint.Style.FILL }
    private val marqueePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4FC3F7"); alpha = 60; style = Paint.Style.FILL
    }
    private val marqueeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4FC3F7"); style = Paint.Style.STROKE; strokeWidth = 1f
    }

    // Interaction state
    private var draggingPlayhead = false
    private var draggingLayer: Layer? = null
    private var dragLayerStartX = 0f
    private var dragLayerOriginalStart = 0L
    private var trimmingLayer: Layer? = null
    private var trimIsStart = false
    private var trimOriginal = 0L
    private var draggingWorkArea = 0 // 0 none, 1 start, 2 end, 3 body
    private var workDragOffset = 0L

    // Keyframe selection & drag
    data class KeyRef(val layerId: String, val trackId: String, val keyId: String)
    val selectedKeys = mutableSetOf<KeyRef>()
    private var draggingKeys = false
    private var keyDragStartX = 0f
    private var keyDragAppliedShift = 0L
    private var marqueeActive = false
    private var marqueeStartX = 0f
    private var marqueeStartY = 0f
    private var marqueeRect = RectF()

    // Pinch zoom
    private var pinchStartDist = 0f
    private var pinchStartPps = 0f
    private var pinchMode = false

    private var lastTapTime = 0L
    private var lastTapLayer: Layer? = null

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

    fun zoomIn() {
        pixelsPerSecond = (pixelsPerSecond * 1.4f).coerceAtMost(2400f)
        invalidate()
    }

    fun zoomOut() {
        pixelsPerSecond = (pixelsPerSecond / 1.4f).coerceAtLeast(8f)
        invalidate()
    }

    fun fitToComp() {
        val c = comp ?: return
        pixelsPerSecond = (width / max(1f, c.durationMs / 1000f)).coerceIn(8f, 2400f)
        scrollXpx = 0f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val c = comp ?: return

        val tlTop = workAreaHeight
        // Ruler
        canvas.drawRect(0f, tlTop, width.toFloat(), tlTop + rulerHeight, rulerBg)

        val totalSec = max(1, (c.durationMs / 1000f).toInt() + 2)
        for (s in 0..totalSec) {
            val x = timeToX(s * 1000L)
            if (x < -50 || x > width + 50) continue
            canvas.drawLine(x, tlTop + rulerHeight - 10f * density, x, tlTop + rulerHeight, gridPaint)
            val label = String.format("%02ds", s)
            canvas.drawText(label, x + 3f, tlTop + rulerHeight - 4f * density, rulerText)
            val gridLine = Paint().apply { color = Color.parseColor("#2A2A2A"); strokeWidth = 1f }
            canvas.drawLine(x, tlTop + rulerHeight, x, height.toFloat(), gridLine)
        }
        // half-second ticks
        var t = 0
        while (t <= totalSec * 1000) {
            val x = timeToX(t.toLong())
            if (x >= 0 && x <= width) {
                canvas.drawLine(x, tlTop + rulerHeight - 5f * density, x, tlTop + rulerHeight, gridPaint)
            }
            t += 500
        }

        // Work area bar (like AE's blue handles above the ruler)
        val wsX = timeToX(c.workAreaStartMs)
        val weX = timeToX(c.workAreaEndMs)
        canvas.drawRect(wsX, 0f, weX, workAreaHeight, workAreaPaint)
        val handleW = 8f * density
        canvas.drawRect(wsX - handleW / 2, 0f, wsX + handleW / 2, workAreaHeight, workHandlePaint)
        canvas.drawRect(weX - handleW / 2, 0f, weX + handleW / 2, workAreaHeight, workHandlePaint)

        // Layer rows / bars
        c.layers.forEachIndexed { index, layer ->
            val top = tlTop + rulerHeight + index * rowHeight
            val bottom = top + rowHeight
            if (bottom < tlTop + rulerHeight || top > height) return@forEachIndexed

            val rowBg = Paint().apply { color = if (index % 2 == 0) Color.parseColor("#1F1F1F") else Color.parseColor("#232323") }
            canvas.drawRect(0f, top, width.toFloat(), bottom, rowBg)

            val left = timeToX(layer.startTimeMs)
            val right = timeToX(layer.startTimeMs + (layer.outPointMs - layer.inPointMs))
            val barTop = top + 4f * density
            val barBottom = bottom - 4f * density

            barPaint.color = layer.labelColor
            barPaint.alpha = if (layer.visible) 210 else 90
            val r = 4f * density
            canvas.drawRoundRect(RectF(left, barTop, right, barBottom), r, r, barPaint)

            if (layer.id == selectedLayerId) {
                canvas.drawRoundRect(RectF(left, barTop, right, barBottom), r, r, selectedStroke)
            }

            // trim handles at the ends
            val th = 3f * density
            canvas.drawRect(left, barTop, left + th, barBottom, trimHandlePaint)
            canvas.drawRect(right - th, barTop, right, barBottom, trimHandlePaint)

            val name = layer.name
            val textX = left + 6f * density
            val textY = (barTop + barBottom) / 2f + barText.textSize / 3f
            canvas.save()
            canvas.clipRect(left + 2, barTop, right - 2, barBottom)
            canvas.drawText(name, max(textX, left + 4f), textY, barText)
            canvas.restore()

            // keyframe diamonds
            val allKeyTimes = layer.tracks.flatMap { tr -> tr.keyframes.map { k -> k.timeMs } }.distinct()
            for (kt in allKeyTimes) {
                val kx = timeToX(kt)
                if (kx < left - 10 || kx > right + 10) continue
                val cy = (barTop + barBottom) / 2f
                val d = 5f * density
                val anySelected = layer.tracks.any { tr -> tr.keyframes.any { k -> selectedKeys.contains(KeyRef(layer.id, tr.id, k.id)) && k.timeMs == kt } }
                val paint = if (anySelected) keySelectedPaint else keyPaint
                val path = Path()
                path.moveTo(kx, cy - d)
                path.lineTo(kx + d, cy)
                path.lineTo(kx, cy + d)
                path.lineTo(kx - d, cy)
                path.close()
                canvas.drawPath(path, paint)
            }
        }

        // marquee
        if (marqueeActive) {
            canvas.drawRect(marqueeRect, marqueePaint)
            canvas.drawRect(marqueeRect, marqueeStroke)
        }

        // Playhead
        val phX = timeToX(c.currentTimeMs)
        canvas.drawLine(phX, 0f, phX, height.toFloat(), playheadPaint)
        val headW = 10f * density
        val headH = 12f * density
        val head = Path().apply {
            moveTo(phX - headW / 2, 0f)
            lineTo(phX + headW / 2, 0f)
            lineTo(phX + headW / 2, headH * 0.6f)
            lineTo(phX, headH)
            lineTo(phX - headW / 2, headH * 0.6f)
            close()
        }
        canvas.drawPath(head, playheadHeadPaint)
    }

    private fun layerAtRow(row: Int): Layer? = comp?.layers?.getOrNull(row)

    private fun rowOfY(y: Float): Int = ((y - workAreaHeight - rulerHeight) / rowHeight).toInt()

    /** Find a keyframe near (x, y). Returns layer row + refs of all keyframes at that time on that layer. */
    private fun hitKeyframe(x: Float, y: Float): Pair<Layer, List<KeyRef>>? {
        val c = comp ?: return null
        val row = rowOfY(y)
        val layer = layerAtRow(row) ?: return null
        val top = workAreaHeight + rulerHeight + row * rowHeight
        val cy = top + rowHeight / 2f
        if (abs(y - cy) > rowHeight / 2f) return null
        for (tr in layer.tracks) {
            for (k in tr.keyframes) {
                if (abs(timeToX(k.timeMs) - x) < 9f * density) {
                    val refs = layer.tracks.flatMap { tr2 ->
                        tr2.keyframes.filter { it.timeMs == k.timeMs }.map { KeyRef(layer.id, tr2.id, it.id) }
                    }
                    return layer to refs
                }
            }
        }
        return null
    }

    private fun keyframeFromRef(ref: KeyRef): Keyframe? {
        val layer = comp?.layers?.find { it.id == ref.layerId } ?: return null
        val track = layer.tracks.find { it.id == ref.trackId } ?: return null
        return track.keyframes.find { it.id == ref.keyId }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val c = comp ?: return false
        val x = event.x
        val y = event.y

        // two-finger pinch = timeline zoom
        if (event.pointerCount >= 2) {
            when (event.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> {
                    pinchMode = true
                    draggingPlayhead = false; draggingLayer = null; trimmingLayer = null
                    draggingWorkArea = 0; draggingKeys = false; marqueeActive = false
                    pinchStartDist = max(1f, abs(event.getX(0) - event.getX(1)))
                    pinchStartPps = pixelsPerSecond
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pinchMode) {
                        val dist = max(1f, abs(event.getX(0) - event.getX(1)))
                        pixelsPerSecond = (pinchStartPps * (dist / pinchStartDist)).coerceIn(8f, 2400f)
                        invalidate()
                        return true
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    pinchMode = event.pointerCount > 2
                    return true
                }
            }
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Work area bar?
                if (y <= workAreaHeight) {
                    val wsX = timeToX(c.workAreaStartMs)
                    val weX = timeToX(c.workAreaEndMs)
                    val handleT = 18f * density
                    draggingWorkArea = when {
                        abs(x - wsX) < handleT -> 1
                        abs(x - weX) < handleT -> 2
                        x in wsX..weX -> 3
                        else -> 0
                    }
                    if (draggingWorkArea != 0) {
                        listener?.onInteractionBegin()
                        workDragOffset = xToTime(x) - c.workAreaStartMs
                        invalidate()
                        return true
                    }
                }
                // Playhead / ruler
                val phX = timeToX(c.currentTimeMs)
                if (kotlin.math.abs(x - phX) < 30f * density || y < workAreaHeight + rulerHeight) {
                    draggingPlayhead = true
                    movePlayhead(x, c)
                    return true
                }

                // Keyframe hit?
                val keyHit = hitKeyframe(x, y)
                if (keyHit != null) {
                    val (layer, refs) = keyHit
                    if (!refs.any { selectedKeys.contains(it) }) {
                        selectedKeys.clear()
                        selectedKeys.addAll(refs)
                    }
                    selectedLayerId = layer.id
                    listener?.onLayerSelected(layer.id)
                    listener?.onInteractionBegin()
                    draggingKeys = true
                    keyDragStartX = x
                    keyDragAppliedShift = 0L
                    invalidate()
                    return true
                }

                // Layer row
                val row = rowOfY(y)
                val layer = layerAtRow(row)
                if (layer != null) {
                    // double-tap detection
                    val now = System.currentTimeMillis()
                    if (lastTapLayer?.id == layer.id && now - lastTapTime < 320) {
                        listener?.onLayerDoubleClick(layer)
                        lastTapTime = 0
                        return true
                    }
                    lastTapTime = now
                    lastTapLayer = layer

                    selectedLayerId = layer.id
                    listener?.onLayerSelected(layer.id)
                    val left = timeToX(layer.startTimeMs)
                    val right = timeToX(layer.startTimeMs + (layer.outPointMs - layer.inPointMs))
                    val handleT = 12f * density
                    when {
                        abs(x - left) < handleT -> {
                            trimmingLayer = layer; trimIsStart = true
                            trimOriginal = layer.inPointMs
                            keyDragStartX = x
                            listener?.onInteractionBegin()
                        }
                        abs(x - right) < handleT -> {
                            trimmingLayer = layer; trimIsStart = false
                            trimOriginal = layer.outPointMs
                            keyDragStartX = x
                            listener?.onInteractionBegin()
                        }
                        x in left..right -> {
                            draggingLayer = layer
                            dragLayerStartX = x
                            dragLayerOriginalStart = layer.startTimeMs
                            listener?.onInteractionBegin()
                        }
                        else -> {
                            // start keyframe marquee
                            marqueeActive = true
                            marqueeStartX = x
                            marqueeStartY = y
                            marqueeRect.set(x, y, x, y)
                            selectedKeys.clear()
                        }
                    }
                    invalidate()
                    return true
                }
                // empty area: marquee
                marqueeActive = true
                marqueeStartX = x
                marqueeStartY = y
                marqueeRect.set(x, y, x, y)
                selectedKeys.clear()
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pinchMode) return true
                if (draggingWorkArea != 0) {
                    val t = xToTime(x)
                    when (draggingWorkArea) {
                        1 -> c.workAreaStartMs = t.coerceIn(0L, c.workAreaEndMs - 100L)
                        2 -> c.workAreaEndMs = t.coerceIn(c.workAreaStartMs + 100L, c.durationMs)
                        3 -> {
                            val len = c.workAreaEndMs - c.workAreaStartMs
                            var ns = (t - workDragOffset).coerceIn(0L, c.durationMs - len)
                            c.workAreaStartMs = ns
                            c.workAreaEndMs = ns + len
                        }
                    }
                    listener?.onWorkAreaChanged(c.workAreaStartMs, c.workAreaEndMs)
                    invalidate()
                    return true
                }
                if (draggingPlayhead) {
                    movePlayhead(x, c)
                    return true
                }
                if (draggingKeys) {
                    val dx = x - keyDragStartX
                    val dt = ((dx / pixelsPerSecond) * 1000f).toLong()
                    val shift = dt - keyDragAppliedShift
                    if (shift != 0L) {
                        for (ref in selectedKeys) {
                            val k = keyframeFromRef(ref) ?: continue
                            k.timeMs = (k.timeMs + shift).coerceAtLeast(0L)
                        }
                        keyDragAppliedShift = dt
                        invalidate()
                    }
                    return true
                }
                val tl = trimmingLayer
                if (tl != null) {
                    val dtMs = ((x - keyDragStartX) / pixelsPerSecond * 1000f).toLong()
                    if (trimIsStart) {
                        // trimming the start: change inPoint + startTime together
                        val span = tl.outPointMs - tl.inPointMs
                        val newIn = (trimOriginal + dtMs).coerceIn(0L, tl.outPointMs - 100L)
                        tl.inPointMs = newIn
                        tl.startTimeMs += (newIn - (trimOriginal))
                        trimOriginal = newIn
                        keyDragStartX = x
                    } else {
                        tl.outPointMs = (tl.outPointMs + dtMs).coerceIn(tl.inPointMs + 100L, Long.MAX_VALUE / 4)
                        trimOriginal = tl.outPointMs
                        keyDragStartX = x
                    }
                    invalidate()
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
                if (marqueeActive) {
                    marqueeRect.set(
                        min(marqueeStartX, x), min(marqueeStartY, y),
                        max(marqueeStartX, x), max(marqueeStartY, y)
                    )
                    // collect keyframes inside
                    selectedKeys.clear()
                    val c2 = comp ?: return true
                    c2.layers.forEachIndexed { index, layer ->
                        val top = workAreaHeight + rulerHeight + index * rowHeight
                        val cy = top + rowHeight / 2f
                        if (cy < marqueeRect.top || cy > marqueeRect.bottom) return@forEachIndexed
                        for (tr in layer.tracks) {
                            for (k in tr.keyframes) {
                                val kx = timeToX(k.timeMs)
                                if (kx >= marqueeRect.left && kx <= marqueeRect.right) {
                                    selectedKeys.add(KeyRef(layer.id, tr.id, k.id))
                                }
                            }
                        }
                    }
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingLayer != null) {
                    listener?.onLayerMoved(draggingLayer!!)
                }
                if (draggingKeys) {
                    val layer = comp?.layers?.find { l -> l.tracks.any { tr -> tr.keyframes.any { selectedKeys.contains(KeyRef(l.id, tr.id, it.id)) } } }
                    if (layer != null) listener?.onLayerMoved(layer)
                }
                if (trimmingLayer != null) {
                    listener?.onLayerMoved(trimmingLayer!!)
                }
                if (draggingWorkArea != 0) {
                    listener?.onWorkAreaChanged(c.workAreaStartMs, c.workAreaEndMs)
                }
                draggingPlayhead = false
                draggingLayer = null
                trimmingLayer = null
                draggingWorkArea = 0
                draggingKeys = false
                marqueeActive = false
                invalidate()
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
