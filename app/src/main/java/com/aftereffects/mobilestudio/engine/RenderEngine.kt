package com.aftereffects.mobilestudio.engine

import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.aftereffects.mobilestudio.model.*
import kotlin.math.*
import java.io.File

class RenderEngine(private val context: Context) {

    private var lastRenderTimeMs: Long = 0L

    private val bitmapCache = object : LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
            val evict = size > 48
            if (evict && eldest != null && !eldest.value.isRecycled) {
                // don't recycle here; may be in use. GC will handle.
            }
            return evict
        }
    }
    private val videoFrameCache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 24
    }
    private val retrievers = mutableMapOf<String, MediaMetadataRetriever>()

    fun clearCaches() {
        bitmapCache.clear()
        videoFrameCache.clear()
        retrievers.values.forEach { try { it.release() } catch (_: Throwable) {} }
        retrievers.clear()
    }

    fun renderFrame(comp: Composition, timeMs: Long, previewScale: Float = 1f): Bitmap {
        lastRenderTimeMs = timeMs
        val w = max(1, (comp.width * previewScale).toInt())
        val h = max(1, (comp.height * previewScale).toInt())
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(comp.backgroundColor)
        canvas.save()
        canvas.scale(previewScale, previewScale)

        // Camera view transform (real view switching)
        val activeCam = resolveActiveCamera(comp, timeMs)
        if (activeCam != null) {
            applyCameraView(canvas, comp, activeCam, timeMs)
        } else {
            applyNamedView(canvas, comp)
        }

        // Draw layers from bottom to top (end of list is top in our model? We'll define: index 0 = top)
        // AE renders top layer first in list as topmost visually. So iterate reversed.
        val layers = comp.layers.asReversed()
        for (layer in layers) {
            if (!layer.activeAt(timeMs)) continue
            if (isSoloActive(comp) && !layer.solo) continue
            // Don't render the active camera as a visible object in camera view
            if (activeCam != null && layer.id == activeCam.id) continue
            try {
                drawLayer(canvas, comp, layer, timeMs)
            } catch (_: Throwable) {
                // skip broken layer
            }
        }

        canvas.restore()
        return bmp
    }

    private fun resolveActiveCamera(comp: Composition, timeMs: Long): Layer? {
        val mode = comp.viewMode ?: "default"
        if (mode == "default" || mode == "front" || mode == "top" || mode == "left" || mode == "right" || mode == "back") return null
        val camId = when {
            mode.startsWith("camera:") -> mode.removePrefix("camera:")
            mode == "active_camera" -> comp.activeCameraLayerId
            else -> comp.activeCameraLayerId
        }
        if (camId.isNullOrBlank()) {
            // fallback to first camera
            return comp.layers.find { it.type == LayerType.CAMERA && it.activeAt(timeMs) }
                ?: comp.layers.find { it.type == LayerType.CAMERA }
        }
        return comp.layers.find { it.id == camId && it.type == LayerType.CAMERA }
            ?: comp.layers.find { it.type == LayerType.CAMERA && it.activeAt(timeMs) }
    }

    private fun applyCameraView(canvas: Canvas, comp: Composition, camLayer: Layer, timeMs: Long) {
        val t = KeyframeEngine.evaluateTransform(camLayer, timeMs)
        val cam = camLayer.cameraData
        val zoom = ((cam?.zoom ?: 100f) / 100f).coerceIn(0.05f, 20f)
        val cx = comp.width / 2f
        val cy = comp.height / 2f

        // Move to comp center, apply camera zoom/rotation, then move by inverse camera position
        canvas.translate(cx, cy)
        canvas.scale(zoom, zoom)
        // Apply camera rotation (inverse for view)
        val rotZ = t.rotationZ + t.rotation
        if (abs(rotZ) > 0.001f) canvas.rotate(-rotZ)
        // For 2D compositor, X/Y rotation create a subtle perspective-like skew approximation
        val rx = t.rotationX
        val ry = t.rotationY
        if (abs(ry) > 0.001f) {
            val skewX = tan(Math.toRadians(ry.toDouble())).toFloat().coerceIn(-2f, 2f)
            canvas.skew(skewX, 0f)
        }
        if (abs(rx) > 0.001f) {
            val skewY = tan(Math.toRadians(-rx.toDouble())).toFloat().coerceIn(-2f, 2f)
            canvas.skew(0f, skewY)
        }
        // Camera position: move world opposite to camera
        canvas.translate(-t.positionX, -t.positionY)
        // Point of interest offset (subtle pan toward POI)
        val poiX = cam?.pointOfInterestX ?: cx
        val poiY = cam?.pointOfInterestY ?: cy
        val poiOffsetX = (cx - poiX) * 0.1f
        val poiOffsetY = (cy - poiY) * 0.1f
        canvas.translate(poiOffsetX, poiOffsetY)
        canvas.translate(-cx, -cy)
    }

    private fun applyNamedView(canvas: Canvas, comp: Composition) {
        val mode = comp.viewMode ?: "default"
        val cx = comp.width / 2f
        val cy = comp.height / 2f
        when (mode) {
            "front", "default" -> { /* identity */ }
            "back" -> {
                canvas.translate(cx, cy)
                canvas.scale(-1f, 1f)
                canvas.translate(-cx, -cy)
            }
            "left" -> {
                canvas.translate(cx, cy)
                canvas.skew(-0.35f, 0f)
                canvas.scale(0.85f, 1f)
                canvas.translate(-cx, -cy)
            }
            "right" -> {
                canvas.translate(cx, cy)
                canvas.skew(0.35f, 0f)
                canvas.scale(0.85f, 1f)
                canvas.translate(-cx, -cy)
            }
            "top" -> {
                canvas.translate(cx, cy)
                canvas.skew(0f, -0.35f)
                canvas.scale(1f, 0.85f)
                canvas.translate(-cx, -cy)
            }
        }
    }

    private fun isSoloActive(comp: Composition): Boolean = comp.layers.any { it.solo }

    private fun drawLayer(canvas: Canvas, comp: Composition, layer: Layer, compTimeMs: Long) {
        val t = KeyframeEngine.evaluateTransform(layer, compTimeMs)
        val layerLocalTime = compTimeMs - layer.startTimeMs

        // Build layer bitmap
        val srcBmp = getLayerSourceBitmap(layer, comp, layerLocalTime) ?: return
        var working = srcBmp.copy(Bitmap.Config.ARGB_8888, true)

        // Apply masks
        if (layer.masks.isNotEmpty()) {
            working = applyMasks(working, layer, compTimeMs)
        }

        // Apply effects
        if (layer.effects.isNotEmpty()) {
            working = EffectRenderer.applyEffects(working, layer, compTimeMs, comp)
        }

        // Apply opacity
        val alpha = (t.opacity.coerceIn(0f, 100f) / 100f * 255).toInt().coerceIn(0, 255)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.alpha = alpha
        paint.isDither = true

        // Blend mode
        paint.xfermode = blendModeToXfermode(layer.blendMode)

        // Transform
        canvas.save()
        // Position is in comp coords
        canvas.translate(t.positionX, t.positionY)
        canvas.rotate(t.rotation)
        canvas.scale(t.scaleX / 100f, t.scaleY / 100f)
        // Anchor offset (anchor in pixels relative to layer center/top-left)
        val ax = if (t.anchorX == 0f && t.anchorY == 0f && layer.transform.anchorX == 0f && layer.transform.anchorY == 0f) {
            working.width / 2f
        } else {
            t.anchorX
        }
        val ay = if (t.anchorX == 0f && t.anchorY == 0f && layer.transform.anchorX == 0f && layer.transform.anchorY == 0f) {
            working.height / 2f
        } else {
            t.anchorY
        }
        // Default anchor = center of layer content
        val anchorX = if (layer.transform.anchorX == 0f && !KeyframeEngine.hasKeyframes(layer, PropertyType.ANCHOR_X)) working.width / 2f else t.anchorX
        val anchorY = if (layer.transform.anchorY == 0f && !KeyframeEngine.hasKeyframes(layer, PropertyType.ANCHOR_Y)) working.height / 2f else t.anchorY

        canvas.drawBitmap(working, -anchorX, -anchorY, paint)
        canvas.restore()

        if (working !== srcBmp && !working.isRecycled) {
            // let GC handle
        }
    }

    private fun blendModeToXfermode(mode: com.aftereffects.mobilestudio.model.BlendMode): PorterDuffXfermode? {
        return when (mode) {
            com.aftereffects.mobilestudio.model.BlendMode.NORMAL -> null
            com.aftereffects.mobilestudio.model.BlendMode.MULTIPLY -> PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
            com.aftereffects.mobilestudio.model.BlendMode.SCREEN -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            com.aftereffects.mobilestudio.model.BlendMode.ADD -> PorterDuffXfermode(PorterDuff.Mode.ADD)
            com.aftereffects.mobilestudio.model.BlendMode.DARKEN -> PorterDuffXfermode(PorterDuff.Mode.DARKEN)
            com.aftereffects.mobilestudio.model.BlendMode.LIGHTEN -> PorterDuffXfermode(PorterDuff.Mode.LIGHTEN)
            com.aftereffects.mobilestudio.model.BlendMode.OVERLAY -> PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
            com.aftereffects.mobilestudio.model.BlendMode.SOFT_LIGHT -> null // approximate as overlay fallback
            com.aftereffects.mobilestudio.model.BlendMode.HARD_LIGHT -> null
            com.aftereffects.mobilestudio.model.BlendMode.DIFFERENCE -> null
            com.aftereffects.mobilestudio.model.BlendMode.EXCLUSION -> PorterDuffXfermode(PorterDuff.Mode.XOR)
        }
    }

    private fun getLayerSourceBitmap(layer: Layer, comp: Composition, localTimeMs: Long): Bitmap? {
        return when (layer.type) {
            LayerType.SOLID, LayerType.ADJUSTMENT -> createSolidBitmap(layer, comp)
            LayerType.IMAGE -> loadImageBitmap(layer)
            LayerType.VIDEO -> getVideoFrame(layer, localTimeMs) ?: createPlaceholder(layer, comp, "Video")
            LayerType.AUDIO -> createAudioWaveformBitmap(layer, comp)
            LayerType.TEXT -> renderTextBitmap(layer)
            LayerType.SHAPE -> renderShapeBitmap(layer, comp)
            LayerType.NULL_OBJECT -> createNullBitmap()
            LayerType.CAMERA -> createCameraBitmap()
            LayerType.LIGHT -> createLightBitmap()
            LayerType.MODEL_3D -> render3DPlaceholder(layer, comp)
            LayerType.PARTICLE -> renderParticleBitmap(layer, comp, localTimeMs)
        }
    }

    private fun createSolidBitmap(layer: Layer, comp: Composition): Bitmap {
        val w = comp.width.coerceAtLeast(1)
        val h = comp.height.coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val color = if (layer.type == LayerType.ADJUSTMENT) Color.TRANSPARENT else layer.solidColor
        c.drawColor(color)
        if (layer.type == LayerType.ADJUSTMENT) {
            // adjustment layer is invisible but effects apply to below; represent as transparent
            // For our simple compositor, adjustment layers will apply effects in a post-pass.
            // Draw transparent marker
        }
        return bmp
    }

    private fun createPlaceholder(layer: Layer, comp: Composition, label: String): Bitmap {
        val w = (comp.width * 0.6f).toInt().coerceAtLeast(200)
        val h = (comp.height * 0.6f).toInt().coerceAtLeast(120)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#333333"))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
            textAlign = Paint.Align.CENTER
        }
        c.drawText(label, w / 2f, h / 2f, p)
        val p2 = Paint(p).apply { textSize = 20f; color = Color.LTGRAY }
        c.drawText(layer.name, w / 2f, h / 2f + 40f, p2)
        return bmp
    }

    private fun loadImageBitmap(layer: Layer): Bitmap? {
        val path = layer.sourcePath ?: return null
        val key = "img:$path"
        bitmapCache[key]?.let { if (!it.isRecycled) return it }
        val bmp = try {
            when {
                path.startsWith("content://") -> {
                    val uri = Uri.parse(path)
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                }
                path.startsWith("file://") -> BitmapFactory.decodeFile(Uri.parse(path).path)
                else -> BitmapFactory.decodeFile(path)
            }
        } catch (_: Throwable) { null } ?: return null
        bitmapCache[key] = bmp
        layer.sourceWidth = bmp.width
        layer.sourceHeight = bmp.height
        return bmp
    }

    private fun getVideoFrame(layer: Layer, localTimeMs: Long): Bitmap? {
        val path = layer.sourcePath ?: return null
        val frameBucket = (localTimeMs / 100).coerceAtLeast(0) // 100ms buckets for cache
        val key = "vid:$path:$frameBucket"
        videoFrameCache[key]?.let { if (!it.isRecycled) return it }

        val retriever = retrievers.getOrPut(path) {
            MediaMetadataRetriever().also { r ->
                try {
                    if (path.startsWith("content://")) {
                        r.setDataSource(context, Uri.parse(path))
                    } else {
                        r.setDataSource(path)
                    }
                } catch (_: Throwable) { }
            }
        }
        val bmp = try {
            retriever.getFrameAtTime(localTimeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(localTimeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
        } catch (_: Throwable) { null } ?: return null
        videoFrameCache[key] = bmp
        return bmp
    }

    private fun createAudioWaveformBitmap(layer: Layer, comp: Composition): Bitmap {
        val w = comp.width
        val h = 200
        val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#1B5E20"))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#69F0AE")
            strokeWidth = 2f
            style = Paint.Style.FILL
        }
        // Draw a stylized waveform from name hash (real waveform needs decoding; we do a visual placeholder that still reflects duration)
        val bars = 120
        val barW = w.toFloat() / bars
        val seed = layer.name.hashCode()
        val rnd = java.util.Random(seed.toLong())
        for (i in 0 until bars) {
            val amp = (0.15f + rnd.nextFloat() * 0.85f) * h * 0.45f
            val x = i * barW
            c.drawRect(x, h / 2f - amp, x + barW - 2f, h / 2f + amp, paint)
        }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 28f; textAlign = Paint.Align.LEFT }
        c.drawText("♪ ${layer.name}", 16f, 36f, tp)
        return bmp
    }

    private fun renderTextBitmap(layer: Layer): Bitmap {
        val td = layer.textData ?: TextData(text = layer.name)
        var text = td.text.ifEmpty { "Text" }
        // Apply typewriter / reveal animation
        val animTrack = layer.tracks.find { it.paramName == "animatorProgress" }
        if (animTrack != null) {
            val progress = KeyframeEngine.evaluate(animTrack, 0L, 100f) // will be overridden below via layer
        }
        if (td.animatorType == TextAnimatorType.TYPEWRITER) {
            val track = layer.tracks.find { it.paramName == "animatorProgress" }
            val p = if (track != null) KeyframeEngine.evaluate(track, lastRenderTimeMs, td.animatorProgress) else td.animatorProgress
            val count = ((p.coerceIn(0f,100f) / 100f) * text.length).toInt().coerceIn(0, text.length)
            text = text.substring(0, count)
            if (text.isEmpty()) text = " "
        } else if (td.animatorType == TextAnimatorType.LETTER_BY_LETTER) {
            val track = layer.tracks.find { it.paramName == "animatorProgress" }
            val p = if (track != null) KeyframeEngine.evaluate(track, lastRenderTimeMs, td.animatorProgress) else td.animatorProgress
            val count = ((p.coerceIn(0f,100f) / 100f) * text.length).toInt().coerceIn(0, text.length)
            text = text.substring(0, count)
            if (text.isEmpty()) text = " "
        }
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = td.color
            textSize = td.fontSize
            isFakeBoldText = td.bold
            isUnderlineText = false
            textSkewX = if (td.italic) -0.25f else 0f
            typeface = Typeface.create(td.fontFamily, when {
                td.bold && td.italic -> Typeface.BOLD_ITALIC
                td.bold -> Typeface.BOLD
                td.italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            })
            if (td.shadow) {
                setShadowLayer(td.shadowRadius, td.shadowDx, td.shadowDy, td.shadowColor)
            }
        }
        val maxW = max(100, (paint.measureText(text) + 40).toInt())
        // Simple multi-line handling
        val lines = text.split("\n")
        val lineH = (paint.fontMetrics.bottom - paint.fontMetrics.top + paint.fontMetrics.leading)
        val w = max(100, (lines.maxOfOrNull { paint.measureText(it) } ?: 100f).toInt() + 40)
        val h = max(60, (lineH * lines.size + 40).toInt())
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        var y = 20f - paint.fontMetrics.top
        for (line in lines) {
            val x = when (td.alignment) {
                1 -> w / 2f - paint.measureText(line) / 2f
                2 -> w - 20f - paint.measureText(line)
                else -> 20f
            }
            if (td.strokeWidth > 0f && td.strokeColor != Color.TRANSPARENT) {
                val strokePaint = TextPaint(paint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = td.strokeWidth
                    color = td.strokeColor
                    clearShadowLayer()
                }
                c.drawText(line, x, y, strokePaint)
            }
            c.drawText(line, x, y, paint)
            y += lineH
        }
        return bmp
    }

    private fun renderShapeBitmap(layer: Layer, comp: Composition): Bitmap {
        val sd = layer.shapeData ?: ShapeData()
        val w = (comp.width * 0.4f).toInt().coerceAtLeast(200)
        val h = (comp.height * 0.4f).toInt().coerceAtLeast(200)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = sd.fillColor }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = sd.strokeColor; strokeWidth = sd.strokeWidth }
        val pad = 20f
        val rect = RectF(pad, pad, w - pad, h - pad)
        when (sd.shapeType) {
            ShapeKind.RECTANGLE -> { c.drawRect(rect, fill); if (sd.strokeWidth > 0) c.drawRect(rect, stroke) }
            ShapeKind.ROUNDED_RECTANGLE -> { c.drawRoundRect(rect, sd.cornerRadius, sd.cornerRadius, fill); if (sd.strokeWidth > 0) c.drawRoundRect(rect, sd.cornerRadius, sd.cornerRadius, stroke) }
            ShapeKind.ELLIPSE -> { c.drawOval(rect, fill); if (sd.strokeWidth > 0) c.drawOval(rect, stroke) }
            ShapeKind.POLYGON -> {
                val path = buildPolygonPath(rect.centerX(), rect.centerY(), min(rect.width(), rect.height()) / 2f, sd.points.coerceAtLeast(3))
                c.drawPath(path, fill); if (sd.strokeWidth > 0) c.drawPath(path, stroke)
            }
            ShapeKind.STAR -> {
                val path = buildStarPath(rect.centerX(), rect.centerY(), min(rect.width(), rect.height()) / 2f, min(rect.width(), rect.height()) / 2f * sd.innerRadius.coerceIn(0.1f, 0.95f), sd.points.coerceAtLeast(3))
                c.drawPath(path, fill); if (sd.strokeWidth > 0) c.drawPath(path, stroke)
            }
            ShapeKind.PATH -> {
                val path = buildPathFromVertices(sd.pathVertices, w.toFloat(), h.toFloat())
                c.drawPath(path, fill); if (sd.strokeWidth > 0) c.drawPath(path, stroke)
            }
        }
        return bmp
    }

    private fun buildPolygonPath(cx: Float, cy: Float, r: Float, points: Int): Path {
        val path = Path()
        for (i in 0 until points) {
            val a = (Math.PI * 2 * i / points - Math.PI / 2).toFloat()
            val x = cx + cos(a) * r
            val y = cy + sin(a) * r
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    private fun buildStarPath(cx: Float, cy: Float, outerR: Float, innerR: Float, points: Int): Path {
        val path = Path()
        val total = points * 2
        for (i in 0 until total) {
            val r = if (i % 2 == 0) outerR else innerR
            val a = (Math.PI * i / points - Math.PI / 2).toFloat()
            val x = cx + cos(a) * r
            val y = cy + sin(a) * r
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    private fun buildPathFromVertices(vertices: List<MaskVertex>, w: Float, h: Float): Path {
        val path = Path()
        if (vertices.isEmpty()) return path
        val scaleX = w
        val scaleY = h
        val v0 = vertices[0]
        path.moveTo(v0.x * scaleX, v0.y * scaleY)
        for (i in 1 until vertices.size) {
            val prev = vertices[i - 1]
            val cur = vertices[i]
            path.cubicTo(
                (prev.x + prev.outTanX) * scaleX, (prev.y + prev.outTanY) * scaleY,
                (cur.x + cur.inTanX) * scaleX, (cur.y + cur.inTanY) * scaleY,
                cur.x * scaleX, cur.y * scaleY
            )
        }
        if (vertices.size > 2) {
            val last = vertices.last()
            val first = vertices.first()
            path.cubicTo(
                (last.x + last.outTanX) * scaleX, (last.y + last.outTanY) * scaleY,
                (first.x + first.inTanX) * scaleX, (first.y + first.inTanY) * scaleY,
                first.x * scaleX, first.y * scaleY
            )
            path.close()
        }
        return path
    }

    private fun createNullBitmap(): Bitmap {
        val s = 100
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF6D00"); style = Paint.Style.STROKE; strokeWidth = 4f }
        c.drawRect(10f, 10f, 90f, 90f, p)
        c.drawLine(10f, 50f, 90f, 50f, p)
        c.drawLine(50f, 10f, 50f, 90f, p)
        return bmp
    }

    private fun createCameraBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(120, 100, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4FC3F7"); style = Paint.Style.STROKE; strokeWidth = 3f }
        c.drawRect(20f, 30f, 90f, 80f, p)
        c.drawCircle(55f, 55f, 15f, p)
        c.drawLine(90f, 45f, 110f, 35f, p)
        c.drawLine(90f, 65f, 110f, 75f, p)
        c.drawLine(110f, 35f, 110f, 75f, p)
        return bmp
    }

    private fun createLightBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFD54F"); style = Paint.Style.STROKE; strokeWidth = 3f }
        c.drawCircle(50f, 35f, 18f, p)
        for (i in 0 until 8) {
            val a = Math.toRadians((i * 45).toDouble())
            c.drawLine((50 + cos(a) * 24).toFloat(), (35 + sin(a) * 24).toFloat(), (50 + cos(a) * 36).toFloat(), (35 + sin(a) * 36).toFloat(), p)
        }
        return bmp
    }

    private fun render3DPlaceholder(layer: Layer, comp: Composition): Bitmap {
        // Renders a 3D-looking wireframe cube as a real rendered output.
        // If a model path is provided, we attempt a basic OBJ parse and wireframe render.
        val w = (comp.width * 0.5f).toInt().coerceAtLeast(200)
        val h = (comp.height * 0.5f).toInt().coerceAtLeast(200)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#7C4DFF"); style = Paint.Style.STROKE; strokeWidth = 2f }
        val modelPath = layer.modelPath
        if (modelPath != null) {
            val obj = ObjLoader.load(context, modelPath)
            if (obj != null && obj.vertices.isNotEmpty()) {
                drawWireframe(c, obj, w, h, p, layer)
                return bmp
            }
        }
        // default cube
        drawCube(c, w, h, p, layer)
        return bmp
    }

    private fun drawCube(c: Canvas, w: Int, h: Int, p: Paint, layer: Layer) {
        val cx = w / 2f; val cy = h / 2f; val s = min(w, h) * 0.25f
        val verts = listOf(
            floatArrayOf(-1f,-1f,-1f), floatArrayOf(1f,-1f,-1f), floatArrayOf(1f,1f,-1f), floatArrayOf(-1f,1f,-1f),
            floatArrayOf(-1f,-1f,1f), floatArrayOf(1f,-1f,1f), floatArrayOf(1f,1f,1f), floatArrayOf(-1f,1f,1f)
        )
        val edges = listOf(0 to 1,1 to 2,2 to 3,3 to 0,4 to 5,5 to 6,6 to 7,7 to 4,0 to 4,1 to 5,2 to 6,3 to 7)
        val rx = Math.toRadians(layer.transform.rotationX.toDouble())
        val ry = Math.toRadians((layer.transform.rotationY + layer.transform.rotation).toDouble())
        fun proj(v: FloatArray): Pair<Float, Float> {
            var x = v[0]; var y = v[1]; var z = v[2]
            // rotY
            val x1 = (x * cos(ry) + z * sin(ry)).toFloat()
            val z1 = (-x * sin(ry) + z * cos(ry)).toFloat()
            // rotX
            val y2 = (y * cos(rx) - z1 * sin(rx)).toFloat()
            val z2 = (y * sin(rx) + z1 * cos(rx)).toFloat()
            val persp = 3f / (3f + z2)
            return Pair(cx + x1 * s * persp, cy + y2 * s * persp)
        }
        for ((a,b) in edges) {
            val pa = proj(verts[a]); val pb = proj(verts[b])
            c.drawLine(pa.first, pa.second, pb.first, pb.second, p)
        }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 24f; textAlign = Paint.Align.CENTER }
        c.drawText(layer.name, cx, h - 20f, tp)
    }

    private fun drawWireframe(c: Canvas, obj: ObjData, w: Int, h: Int, p: Paint, layer: Layer) {
        val cx = w / 2f; val cy = h / 2f
        // normalize
        var minX=Float.MAX_VALUE; var minY=Float.MAX_VALUE; var minZ=Float.MAX_VALUE
        var maxX=-Float.MAX_VALUE; var maxY=-Float.MAX_VALUE; var maxZ=-Float.MAX_VALUE
        for (v in obj.vertices) { minX=min(minX,v[0]); minY=min(minY,v[1]); minZ=min(minZ,v[2]); maxX=max(maxX,v[0]); maxY=max(maxY,v[1]); maxZ=max(maxZ,v[2]) }
        val size = max(max(maxX-minX, maxY-minY), maxZ-minZ).coerceAtLeast(0.001f)
        val scale = min(w, h) * 0.35f / (size / 2f)
        val mcx = (minX+maxX)/2f; val mcy=(minY+maxY)/2f; val mcz=(minZ+maxZ)/2f
        val rx = Math.toRadians(layer.transform.rotationX.toDouble())
        val ry = Math.toRadians((layer.transform.rotationY + layer.transform.rotation).toDouble())
        fun proj(v: FloatArray): Pair<Float, Float> {
            var x = (v[0]-mcx); var y = (v[1]-mcy); var z = (v[2]-mcz)
            val x1 = (x * cos(ry) + z * sin(ry)).toFloat()
            val z1 = (-x * sin(ry) + z * cos(ry)).toFloat()
            val y2 = (y * cos(rx) - z1 * sin(rx)).toFloat()
            val z2 = (y * sin(rx) + z1 * cos(rx)).toFloat()
            val persp = 3f / (3f + (z2/size)*2f)
            return Pair(cx + x1 * scale * persp, cy - y2 * scale * persp)
        }
        val limit = min(obj.faces.size, 4000) // cap for performance
        for (i in 0 until limit) {
            val face = obj.faces[i]
            for (j in face.indices) {
                val a = obj.vertices[face[j]]
                val b = obj.vertices[face[(j + 1) % face.size]]
                val pa = proj(a); val pb = proj(b)
                c.drawLine(pa.first, pa.second, pb.first, pb.second, p)
            }
        }
    }

    private fun renderParticleBitmap(layer: Layer, comp: Composition, localTimeMs: Long): Bitmap {
        val w = comp.width
        val h = comp.height
        val bmp = Bitmap.createBitmap(w.coerceAtLeast(1), h.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // simple deterministic particle system
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFD54F") }
        val count = 120
        val t = localTimeMs / 1000f
        val rnd = java.util.Random((layer.id.hashCode()).toLong())
        for (i in 0 until count) {
            val baseX = rnd.nextFloat() * w
            val baseY = rnd.nextFloat() * h
            val speed = 30f + rnd.nextFloat() * 80f
            val phase = rnd.nextFloat() * Math.PI.toFloat() * 2f
            val x = (baseX + sin(t * 0.8f + phase) * 60f) % w
            val y = (baseY - t * speed) % h
            val yy = if (y < 0) y + h else y
            val r = 2f + rnd.nextFloat() * 5f
            val alpha = (120 + rnd.nextInt(135)).coerceIn(0, 255)
            p.alpha = alpha
            c.drawCircle(x, yy, r, p)
        }
        return bmp
    }

    private fun applyMasks(source: Bitmap, layer: Layer, timeMs: Long): Bitmap {
        val result = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val save = canvas.saveLayer(0f, 0f, source.width.toFloat(), source.height.toFloat(), null)
        canvas.drawBitmap(source, 0f, 0f, null)

        for (mask in layer.masks) {
            val path = Path()
            val verts = mask.vertices
            if (verts.size < 2) continue
            val w = source.width.toFloat()
            val h = source.height.toFloat()
            val v0 = verts[0]
            path.moveTo(v0.x * w, v0.y * h)
            for (i in 1 until verts.size) {
                val prev = verts[i - 1]
                val cur = verts[i]
                path.cubicTo(
                    (prev.x + prev.outTanX) * w, (prev.y + prev.outTanY) * h,
                    (cur.x + cur.inTanX) * w, (cur.y + cur.inTanY) * h,
                    cur.x * w, cur.y * h
                )
            }
            if (mask.closed && verts.size > 2) {
                val last = verts.last()
                val first = verts.first()
                path.cubicTo(
                    (last.x + last.outTanX) * w, (last.y + last.outTanY) * h,
                    (first.x + first.inTanX) * w, (first.y + first.inTanY) * h,
                    first.x * w, first.y * h
                )
                path.close()
            }

            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            if (mask.feather > 0f) {
                paint.maskFilter = BlurMaskFilter(mask.feather.coerceAtMost(100f), BlurMaskFilter.Blur.NORMAL)
            }
            val alpha = (mask.opacity.coerceIn(0f, 100f) / 100f * 255).toInt()
            paint.alpha = alpha

            when (mask.mode) {
                MaskMode.ADD, MaskMode.LIGHTEN -> {
                    // keep only inside path: draw mask as DST_IN
                    val maskBmp = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
                    val mc = Canvas(maskBmp)
                    mc.drawPath(path, paint.apply { color = Color.WHITE; style = Paint.Style.FILL; this.alpha = alpha })
                    val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
                    canvas.drawBitmap(maskBmp, 0f, 0f, p2)
                    maskBmp.recycle()
                }
                MaskMode.SUBTRACT, MaskMode.DARKEN -> {
                    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                    paint.style = Paint.Style.FILL
                    paint.color = Color.BLACK
                    paint.alpha = alpha
                    canvas.drawPath(path, paint)
                }
                MaskMode.INTERSECT -> {
                    val maskBmp = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
                    val mc = Canvas(maskBmp)
                    val mp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL; this.alpha = alpha }
                    mc.drawPath(path, mp)
                    val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
                    canvas.drawBitmap(maskBmp, 0f, 0f, p2)
                    maskBmp.recycle()
                }
                MaskMode.NONE, MaskMode.DIFFERENCE -> { /* no-op */ }
            }
        }
        canvas.restoreToCount(save)
        return result
    }

    fun release() {
        clearCaches()
    }
}
