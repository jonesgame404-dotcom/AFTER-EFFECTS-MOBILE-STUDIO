package com.aftereffects.mobilestudio.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.aftereffects.mobilestudio.model.*
import com.aftereffects.mobilestudio.engine.KeyframeEngine
import kotlin.math.*

class CompositionOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    interface OverlayListener {
        fun onLayerSelected(layerId: String?)
        fun onLayerTransformChanged(layer: Layer)
        fun onLayerTransformCommitted(layer: Layer)
        fun onRequestRender()
        fun onCreateShape(shapeKind: ShapeKind, centerComp: Vec2)
        fun onCreateText(atComp: Vec2)
        fun onAddMaskPoint(compPoint: Vec2)
        fun onAddPuppetPin(compPoint: Vec2)
    }

    var listener: OverlayListener? = null
    var comp: Composition? = null
    var selectedLayerId: String? = null
    var currentTool: ToolType = ToolType.SELECT
    var previewScale: Float = 1f
    var panOffsetX: Float = 0f
    var panOffsetY: Float = 0f

    // The mapping from comp coords to view coords
    var compDrawRect: RectF = RectF()

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7C4DFF")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7C4DFF")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val motionPathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFCC44")
        style = Paint.Style.STROKE
        strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }
    private val anchorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4FC3F7")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    private enum class DragMode { NONE, MOVE, SCALE_TL, SCALE_TR, SCALE_BL, SCALE_BR, ROTATE, PAN, ANCHOR }
    private var dragMode = DragMode.NONE
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var dragStartLayerTransform: Transform? = null
    private var dragStartDist = 0f
    private var dragStartAngle = 0f

    fun setComposition(composition: Composition?) {
        comp = composition
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val c = comp ?: return
        val layer = c.layers.find { it.id == selectedLayerId } ?: return
        if (!layer.visible) return

        val bounds = getLayerBoundsInView(layer) ?: return
        // bounding box
        canvas.drawRect(bounds, boxPaint)

        // handles
        val hs = 10f
        val corners = listOf(
            PointF(bounds.left, bounds.top),
            PointF(bounds.right, bounds.top),
            PointF(bounds.left, bounds.bottom),
            PointF(bounds.right, bounds.bottom)
        )
        for (p in corners) {
            canvas.drawRect(p.x - hs/2, p.y - hs/2, p.x + hs/2, p.y + hs/2, handlePaint)
            canvas.drawRect(p.x - hs/2, p.y - hs/2, p.x + hs/2, p.y + hs/2, handleStroke)
        }

        // rotation handle
        val topMid = PointF((bounds.left + bounds.right) / 2f, bounds.top)
        val rotHandle = PointF(topMid.x, topMid.y - 30f)
        canvas.drawLine(topMid.x, topMid.y, rotHandle.x, rotHandle.y, boxPaint)
        canvas.drawCircle(rotHandle.x, rotHandle.y, 8f, handlePaint)
        canvas.drawCircle(rotHandle.x, rotHandle.y, 8f, handleStroke)

        // anchor point
        val anchorView = compToView(layer.transform.positionX, layer.transform.positionY)
        canvas.drawCircle(anchorView.x, anchorView.y, 6f, anchorPaint)
        canvas.drawLine(anchorView.x - 10f, anchorView.y, anchorView.x + 10f, anchorView.y, anchorPaint)
        canvas.drawLine(anchorView.x, anchorView.y - 10f, anchorView.x, anchorView.y + 10f, anchorPaint)

        // motion path
        drawMotionPath(canvas, layer)
    }

    private fun drawMotionPath(canvas: Canvas, layer: Layer) {
        val trackX = KeyframeEngine.getTrack(layer, PropertyType.POSITION_X)
        val trackY = KeyframeEngine.getTrack(layer, PropertyType.POSITION_Y)
        if (trackX == null && trackY == null) return
        val c = comp ?: return
        val path = Path()
        var first = true
        val step = max(1, (c.durationMs / 80).toInt())
        var t = 0L
        while (t <= c.durationMs) {
            val x = trackX?.let { KeyframeEngine.evaluate(it, t, layer.transform.positionX) } ?: layer.transform.positionX
            val y = trackY?.let { KeyframeEngine.evaluate(it, t, layer.transform.positionY) } ?: layer.transform.positionY
            val p = compToView(x, y)
            if (first) { path.moveTo(p.x, p.y); first = false } else path.lineTo(p.x, p.y)
            t += step
        }
        canvas.drawPath(path, motionPathPaint)

        // draw keyframe dots
        val keys = (trackX?.keyframes?.map { it.timeMs } ?: emptyList()) + (trackY?.keyframes?.map { it.timeMs } ?: emptyList())
        for (kt in keys.distinct()) {
            val x = trackX?.let { KeyframeEngine.evaluate(it, kt, layer.transform.positionX) } ?: layer.transform.positionX
            val y = trackY?.let { KeyframeEngine.evaluate(it, kt, layer.transform.positionY) } ?: layer.transform.positionY
            val p = compToView(x, y)
            val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFCC44"); style = Paint.Style.FILL }
            canvas.drawCircle(p.x, p.y, 4f, dot)
        }
    }

    private fun getLayerBoundsInView(layer: Layer): RectF? {
        val c = comp ?: return null
        // Estimate layer size
        val w = when (layer.type) {
            LayerType.SOLID, LayerType.ADJUSTMENT -> c.width.toFloat()
            LayerType.TEXT -> (layer.textData?.text?.length ?: 4) * (layer.textData?.fontSize ?: 72f) * 0.6f
            LayerType.SHAPE -> c.width * 0.4f
            LayerType.AUDIO -> c.width * 0.6f
            else -> c.width * 0.5f
        }
        val h = when (layer.type) {
            LayerType.SOLID, LayerType.ADJUSTMENT -> c.height.toFloat()
            LayerType.TEXT -> (layer.textData?.fontSize ?: 72f) * 1.4f
            LayerType.SHAPE -> c.height * 0.4f
            LayerType.AUDIO -> 200f
            else -> c.height * 0.5f
        }
        val t = KeyframeEngine.evaluateTransform(layer, c.currentTimeMs)
        val ax = if (layer.transform.anchorX == 0f && !KeyframeEngine.hasKeyframes(layer, PropertyType.ANCHOR_X)) w / 2f else t.anchorX
        val ay = if (layer.transform.anchorY == 0f && !KeyframeEngine.hasKeyframes(layer, PropertyType.ANCHOR_Y)) h / 2f else t.anchorY

        val corners = listOf(
            PointF(-ax, -ay), PointF(w - ax, -ay),
            PointF(w - ax, h - ay), PointF(-ax, h - ay)
        )
        val rad = Math.toRadians(t.rotation.toDouble())
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()
        val sx = t.scaleX / 100f
        val sy = t.scaleY / 100f

        val mapped = corners.map { p ->
            val x = p.x * sx
            val y = p.y * sy
            val rx = x * cosR - y * sinR
            val ry = x * sinR + y * cosR
            compToView(t.positionX + rx, t.positionY + ry)
        }
        val left = mapped.minOf { it.x }
        val right = mapped.maxOf { it.x }
        val top = mapped.minOf { it.y }
        val bottom = mapped.maxOf { it.y }
        return RectF(left, top, right, bottom)
    }

    fun compToView(cx: Float, cy: Float): PointF {
        if (compDrawRect.width() <= 0f || compDrawRect.height() <= 0f) return PointF(cx, cy)
        val c = comp ?: return PointF(cx, cy)
        val x = compDrawRect.left + (cx / c.width) * compDrawRect.width()
        val y = compDrawRect.top + (cy / c.height) * compDrawRect.height()
        return PointF(x, y)
    }

    fun viewToComp(vx: Float, vy: Float): PointF {
        val c = comp ?: return PointF(vx, vy)
        if (compDrawRect.width() <= 0f || compDrawRect.height() <= 0f) return PointF(vx, vy)
        val x = ((vx - compDrawRect.left) / compDrawRect.width()) * c.width
        val y = ((vy - compDrawRect.top) / compDrawRect.height()) * c.height
        return PointF(x, y)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val c = comp ?: return false
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = x; lastTouchY = y
                when (currentTool) {
                    ToolType.HAND -> { dragMode = DragMode.PAN; return true }
                    ToolType.ZOOM -> {
                        // tap to zoom in, handled by activity via listener; simple zoom in place
                        previewScale = (previewScale * 1.1f).coerceIn(0.2f, 5f)
                        listener?.onRequestRender()
                        return true
                    }
                    ToolType.TEXT -> {
                        val p = viewToComp(x, y)
                        listener?.onCreateText(Vec2(p.x, p.y))
                        return true
                    }
                    ToolType.RECTANGLE, ToolType.ROUNDED_RECTANGLE, ToolType.ELLIPSE, ToolType.POLYGON, ToolType.STAR -> {
                        val p = viewToComp(x, y)
                        val kind = when (currentTool) {
                            ToolType.RECTANGLE -> ShapeKind.RECTANGLE
                            ToolType.ROUNDED_RECTANGLE -> ShapeKind.ROUNDED_RECTANGLE
                            ToolType.ELLIPSE -> ShapeKind.ELLIPSE
                            ToolType.POLYGON -> ShapeKind.POLYGON
                            ToolType.STAR -> ShapeKind.STAR
                            else -> ShapeKind.RECTANGLE
                        }
                        listener?.onCreateShape(kind, Vec2(p.x, p.y))
                        return true
                    }
                    ToolType.PEN, ToolType.ADD_VERTEX -> {
                        val p = viewToComp(x, y)
                        listener?.onAddMaskPoint(Vec2(p.x, p.y))
                        return true
                    }
                    ToolType.PUPPET_PIN -> {
                        val p = viewToComp(x, y)
                        listener?.onAddPuppetPin(Vec2(p.x, p.y))
                        return true
                    }
                    else -> {
                        // Selection / move / rotate / scale
                        val layer = c.layers.find { it.id == selectedLayerId }
                        val bounds = layer?.let { getLayerBoundsInView(it) }
                        if (layer != null && bounds != null) {
                            val mode = hitTest(bounds, x, y)
                            if (mode != DragMode.NONE) {
                                dragMode = mode
                                dragStartLayerTransform = layer.transform.copy()
                                val center = PointF((bounds.left + bounds.right) / 2f, (bounds.top + bounds.bottom) / 2f)
                                dragStartDist = hypot((x - center.x).toDouble(), (y - center.y).toDouble()).toFloat()
                                dragStartAngle = atan2((y - center.y).toDouble(), (x - center.x).toDouble()).toFloat()
                                return true
                            }
                        }
                        // Hit test layers top-down
                        val hit = hitTestLayers(c, x, y)
                        if (hit != null) {
                            selectedLayerId = hit.id
                            listener?.onLayerSelected(hit.id)
                            dragMode = DragMode.MOVE
                            dragStartLayerTransform = hit.transform.copy()
                            invalidate()
                            return true
                        } else {
                            selectedLayerId = null
                            listener?.onLayerSelected(null)
                            dragMode = DragMode.NONE
                            invalidate()
                            return true
                        }
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastTouchX
                val dy = y - lastTouchY
                val layer = c.layers.find { it.id == selectedLayerId }
                when (dragMode) {
                    DragMode.PAN -> {
                        panOffsetX += dx
                        panOffsetY += dy
                        listener?.onRequestRender()
                    }
                    DragMode.MOVE -> {
                        if (layer != null) {
                            val compDx = dx / compDrawRect.width() * c.width
                            val compDy = dy / compDrawRect.height() * c.height
                            if (currentTool == ToolType.PAN_BEHIND) {
                                layer.transform.anchorX += compDx
                                layer.transform.anchorY += compDy
                                // keep visual position stable by also moving position
                                // (simplified - moves anchor; position adjustment omitted for simplicity)
                            } else {
                                layer.transform.positionX += compDx
                                layer.transform.positionY += compDy
                                autoKeyIfNeeded(layer, c.currentTimeMs)
                            }
                            listener?.onLayerTransformChanged(layer)
                        }
                    }
                    DragMode.SCALE_BR, DragMode.SCALE_TL, DragMode.SCALE_TR, DragMode.SCALE_BL -> {
                        if (layer != null) {
                            val bounds = getLayerBoundsInView(layer)
                            if (bounds != null) {
                                val center = PointF((bounds.left + bounds.right) / 2f, (bounds.top + bounds.bottom) / 2f)
                                val dist = hypot((x - center.x).toDouble(), (y - center.y).toDouble()).toFloat().coerceAtLeast(1f)
                                val ratio = dist / dragStartDist.coerceAtLeast(1f)
                                val start = dragStartLayerTransform ?: layer.transform
                                layer.transform.scaleX = (start.scaleX * ratio).coerceIn(1f, 1000f)
                                layer.transform.scaleY = (start.scaleY * ratio).coerceIn(1f, 1000f)
                                autoKeyIfNeeded(layer, c.currentTimeMs)
                                listener?.onLayerTransformChanged(layer)
                            }
                        }
                    }
                    DragMode.ROTATE -> {
                        if (layer != null) {
                            val bounds = getLayerBoundsInView(layer)
                            if (bounds != null) {
                                val center = PointF((bounds.left + bounds.right) / 2f, (bounds.top + bounds.bottom) / 2f)
                                val angle = atan2((y - center.y).toDouble(), (x - center.x).toDouble()).toFloat()
                                val deltaDeg = Math.toDegrees((angle - dragStartAngle).toDouble()).toFloat()
                                val start = dragStartLayerTransform ?: layer.transform
                                layer.transform.rotation = start.rotation + deltaDeg
                                if (currentTool == ToolType.ROTATION || currentTool == ToolType.SELECT) {
                                    autoKeyIfNeeded(layer, c.currentTimeMs)
                                }
                                listener?.onLayerTransformChanged(layer)
                            }
                        }
                    }
                    else -> {}
                }
                lastTouchX = x; lastTouchY = y
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val layer = c.layers.find { it.id == selectedLayerId }
                if (layer != null && dragMode != DragMode.NONE && dragMode != DragMode.PAN) {
                    listener?.onLayerTransformCommitted(layer)
                }
                dragMode = DragMode.NONE
                dragStartLayerTransform = null
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun autoKeyIfNeeded(layer: Layer, timeMs: Long) {
        // Auto-key: if a track already has keyframes, update/add at current time
        val px = KeyframeEngine.getTrack(layer, PropertyType.POSITION_X)
        val py = KeyframeEngine.getTrack(layer, PropertyType.POSITION_Y)
        val sx = KeyframeEngine.getTrack(layer, PropertyType.SCALE_X)
        val sy = KeyframeEngine.getTrack(layer, PropertyType.SCALE_Y)
        val r = KeyframeEngine.getTrack(layer, PropertyType.ROTATION)
        val op = KeyframeEngine.getTrack(layer, PropertyType.OPACITY)

        if (px != null && px.hasKeyframes()) KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, timeMs, layer.transform.positionX)
        if (py != null && py.hasKeyframes()) KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, timeMs, layer.transform.positionY)
        if (sx != null && sx.hasKeyframes()) KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_X, timeMs, layer.transform.scaleX)
        if (sy != null && sy.hasKeyframes()) KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Y, timeMs, layer.transform.scaleY)
        if (r != null && r.hasKeyframes()) KeyframeEngine.addKeyframe(layer, PropertyType.ROTATION, timeMs, layer.transform.rotation)
        if (op != null && op.hasKeyframes()) KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, timeMs, layer.transform.opacity)
    }

    private fun hitTest(bounds: RectF, x: Float, y: Float): DragMode {
        val hs = 28f
        fun near(px: Float, py: Float) = abs(x - px) < hs && abs(y - py) < hs
        val topMid = PointF((bounds.left + bounds.right) / 2f, bounds.top)
        val rot = PointF(topMid.x, topMid.y - 30f)
        if (near(rot.x, rot.y)) return DragMode.ROTATE
        if (near(bounds.left, bounds.top)) return DragMode.SCALE_TL
        if (near(bounds.right, bounds.top)) return DragMode.SCALE_TR
        if (near(bounds.left, bounds.bottom)) return DragMode.SCALE_BL
        if (near(bounds.right, bounds.bottom)) return DragMode.SCALE_BR
        if (bounds.contains(x, y)) return DragMode.MOVE
        return DragMode.NONE
    }

    private fun hitTestLayers(c: Composition, x: Float, y: Float): Layer? {
        // top to bottom
        for (layer in c.layers) {
            if (!layer.visible) continue
            if (!layer.activeAt(c.currentTimeMs)) continue
            val b = getLayerBoundsInView(layer) ?: continue
            if (b.contains(x, y)) return layer
        }
        return null
    }
}
