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
        fun onCreateShape(shapeKind: ShapeKind, centerComp: Vec2, sizeComp: Vec2?)
        fun onCreateText(atComp: Vec2)
        fun onAddMaskPoint(compPoint: Vec2)
        fun onAddMaskPointBezier(compPoint: Vec2, outTangent: Vec2)
        fun onCreateMaskRect(rect: android.graphics.RectF)
        fun onAddPuppetPin(compPoint: Vec2)
    }

    var listener: OverlayListener? = null
    var comp: Composition? = null
    var selectedLayerId: String? = null
    var currentTool: ToolType = ToolType.SELECT
    var previewScale: Float = 1f
    var panOffsetX: Float = 0f
    var panOffsetY: Float = 0f

    /** 0 = none, 1 = proportional grid, 2 = title/action-safe guides */
    var gridMode: Int = 0
    /** Snap layer positions to comp center/edges while dragging */
    var snappingEnabled: Boolean = true
    /** Force shapes to perfect square/circle proportions while drawing */
    var proportionalShapes: Boolean = false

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

    private enum class DragMode { NONE, MOVE, SCALE_TL, SCALE_TR, SCALE_BL, SCALE_BR, ROTATE, PAN, ANCHOR, DRAW_SHAPE, PEN_DRAW }
    private var dragMode = DragMode.NONE
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var dragStartLayerTransform: Transform? = null
    private var dragStartDist = 0f
    private var dragStartAngle = 0f

    // shape / mask drawing state
    private var drawStartComp: Vec2? = null
    private var drawCurComp: Vec2? = null
    private var penDownView: PointF? = null
    private var penCurView: PointF? = null

    private val drawPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4FC3F7")
        style = Paint.Style.STROKE
        strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }
    private val gridThinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#88FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val gridSafePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#88FFCC44")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }

    fun setComposition(composition: Composition?) {
        comp = composition
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val c = comp ?: return

        // Grid overlays (independent of selection)
        if (gridMode != 0 && compDrawRect.width() > 0f) {
            drawGrid(canvas)
        }

        // Shape / mask draw preview
        val ds = drawStartComp
        val dc = drawCurComp
        if (ds != null && dc != null) {
            val p1 = compToView(min(ds.x, dc.x), min(ds.y, dc.y))
            val p2 = compToView(max(ds.x, dc.x), max(ds.y, dc.y))
            canvas.drawRect(RectF(p1.x, p1.y, p2.x, p2.y), drawPreviewPaint)
        }
        val pd = penDownView
        val pc = penCurView
        if (pd != null && pc != null) {
            canvas.drawLine(pd.x, pd.y, pc.x, pc.y, drawPreviewPaint)
            canvas.drawCircle(pd.x, pd.y, 5f, drawPreviewPaint)
            canvas.drawCircle(pc.x, pc.y, 4f, drawPreviewPaint)
        }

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

    private fun drawGrid(canvas: Canvas) {
        val r = compDrawRect
        if (gridMode == 1) {
            // Proportional grid: 3x3 thirds + center cross (symmetry check like AE)
            for (i in 1..2) {
                val x = r.left + r.width() * i / 3f
                val y = r.top + r.height() * i / 3f
                canvas.drawLine(x, r.top, x, r.bottom, gridThinPaint)
                canvas.drawLine(r.left, y, r.right, y, gridThinPaint)
            }
            canvas.drawLine((r.left + r.right) / 2f, r.top, (r.left + r.right) / 2f, r.bottom, gridSafePaint)
            canvas.drawLine(r.left, (r.top + r.bottom) / 2f, r.right, (r.top + r.bottom) / 2f, gridSafePaint)
        } else if (gridMode == 2) {
            // Title / action safe guides
            val title = RectF(
                r.left + r.width() * 0.1f, r.top + r.height() * 0.1f,
                r.right - r.width() * 0.1f, r.bottom - r.height() * 0.1f
            )
            val action = RectF(
                r.left + r.width() * 0.05f, r.top + r.height() * 0.05f,
                r.right - r.width() * 0.05f, r.bottom - r.height() * 0.05f
            )
            canvas.drawRect(action, gridSafePaint)
            canvas.drawRect(title, gridThinPaint)
        }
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
        val shapeW = layer.shapeData?.width ?: 0f
        val shapeH = layer.shapeData?.height ?: 0f
        val w = when {
            layer.type == LayerType.SOLID || layer.type == LayerType.ADJUSTMENT -> c.width.toFloat()
            layer.type == LayerType.SHAPE && shapeW > 1f -> shapeW
            layer.type == LayerType.TEXT -> (layer.textData?.text?.length ?: 4) * (layer.textData?.fontSize ?: 72f) * 0.6f
            layer.type == LayerType.SHAPE -> c.width * 0.4f
            layer.type == LayerType.AUDIO -> c.width * 0.6f
            layer.sourceCompositionId != null -> c.width.toFloat()
            else -> c.width * 0.5f
        }
        val h = when {
            layer.type == LayerType.SOLID || layer.type == LayerType.ADJUSTMENT -> c.height.toFloat()
            layer.type == LayerType.SHAPE && shapeH > 1f -> shapeH
            layer.type == LayerType.TEXT -> (layer.textData?.fontSize ?: 72f) * 1.4f
            layer.type == LayerType.SHAPE -> c.height * 0.4f
            layer.type == LayerType.AUDIO -> 200f
            layer.sourceCompositionId != null -> c.height.toFloat()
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
                        // Drag to draw a shape (or a mask when a layer is selected — AE behavior)
                        val p = viewToComp(x, y)
                        drawStartComp = Vec2(p.x, p.y)
                        drawCurComp = Vec2(p.x, p.y)
                        dragMode = DragMode.DRAW_SHAPE
                        invalidate()
                        return true
                    }
                    ToolType.PEN, ToolType.ADD_VERTEX -> {
                        val p = viewToComp(x, y)
                        penDownView = PointF(x, y)
                        penCurView = PointF(x, y)
                        dragMode = DragMode.PEN_DRAW
                        invalidate()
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
                    DragMode.DRAW_SHAPE -> {
                        val p = viewToComp(x, y)
                        val s = drawStartComp
                        if (s != null) {
                            var w = p.x - s.x
                            var h = p.y - s.y
                            if (proportionalShapes) {
                                val m = max(abs(w), abs(h))
                                w = m * if (w < 0) -1 else 1
                                h = m * if (h < 0) -1 else 1
                            }
                            drawCurComp = Vec2(s.x + w, s.y + h)
                            invalidate()
                        }
                    }
                    DragMode.PEN_DRAW -> {
                        penCurView = PointF(x, y)
                        invalidate()
                    }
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
                            } else {
                                layer.transform.positionX += compDx
                                layer.transform.positionY += compDy
                                // Snap to comp center / edges (AE snapping)
                                if (snappingEnabled) {
                                    val snapT = c.width * 0.02f
                                    val cx = c.width / 2f
                                    val cy = c.height / 2f
                                    if (abs(layer.transform.positionX - cx) < snapT) layer.transform.positionX = cx
                                    if (abs(layer.transform.positionY - cy) < snapT) layer.transform.positionY = cy
                                    if (abs(layer.transform.positionX) < snapT) layer.transform.positionX = 0f
                                    if (abs(layer.transform.positionY) < snapT) layer.transform.positionY = 0f
                                    if (abs(layer.transform.positionX - c.width) < snapT) layer.transform.positionX = c.width.toFloat()
                                    if (abs(layer.transform.positionY - c.height) < snapT) layer.transform.positionY = c.height.toFloat()
                                }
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
                // Finish shape / mask drawing
                if (dragMode == DragMode.DRAW_SHAPE) {
                    val s = drawStartComp
                    val e = drawCurComp
                    drawStartComp = null
                    drawCurComp = null
                    dragMode = DragMode.NONE
                    if (s != null && e != null) {
                        val w = abs(e.x - s.x)
                        val h = abs(e.y - s.y)
                        if (w > 4f && h > 4f) {
                            val rect = android.graphics.RectF(min(s.x, e.x), min(s.y, e.y), max(s.x, e.x), max(s.y, e.y))
                            val selected = c.layers.find { it.id == selectedLayerId }
                            if (selected != null) {
                                // AE: shape tool on a selected layer creates a mask on that layer
                                listener?.onCreateMaskRect(rect)
                            } else {
                                val kind = when (currentTool) {
                                    ToolType.RECTANGLE -> ShapeKind.RECTANGLE
                                    ToolType.ROUNDED_RECTANGLE -> ShapeKind.ROUNDED_RECTANGLE
                                    ToolType.ELLIPSE -> ShapeKind.ELLIPSE
                                    ToolType.POLYGON -> ShapeKind.POLYGON
                                    ToolType.STAR -> ShapeKind.STAR
                                    else -> ShapeKind.RECTANGLE
                                }
                                val center = Vec2((rect.left + rect.right) / 2f, (rect.top + rect.bottom) / 2f)
                                val size = Vec2(rect.width(), rect.height())
                                listener?.onCreateShape(kind, center, size)
                            }
                        } else {
                            // simple tap: default-sized shape at point
                            val kind = when (currentTool) {
                                ToolType.RECTANGLE -> ShapeKind.RECTANGLE
                                ToolType.ROUNDED_RECTANGLE -> ShapeKind.ROUNDED_RECTANGLE
                                ToolType.ELLIPSE -> ShapeKind.ELLIPSE
                                ToolType.POLYGON -> ShapeKind.POLYGON
                                ToolType.STAR -> ShapeKind.STAR
                                else -> ShapeKind.RECTANGLE
                            }
                            listener?.onCreateShape(kind, Vec2(s.x, s.y), null)
                        }
                    }
                    invalidate()
                    return true
                }
                if (dragMode == DragMode.PEN_DRAW) {
                    val pd = penDownView
                    val pc = penCurView
                    penDownView = null
                    penCurView = null
                    dragMode = DragMode.NONE
                    if (pd != null) {
                        val p = viewToComp(pd.x, pd.y)
                        val dragDist = if (pc != null) hypot((pc.x - pd.x).toDouble(), (pc.y - pd.y).toDouble()).toFloat() else 0f
                        if (pc != null && dragDist > 8f) {
                            // bezier: drag sets the outgoing tangent handle
                            val t = viewToComp(pc.x, pc.y)
                            listener?.onAddMaskPointBezier(Vec2(p.x, p.y), Vec2(t.x - p.x, t.y - p.y))
                        } else {
                            listener?.onAddMaskPoint(Vec2(p.x, p.y))
                        }
                    }
                    invalidate()
                    return true
                }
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
