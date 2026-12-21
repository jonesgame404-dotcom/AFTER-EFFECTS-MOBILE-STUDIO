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

    /** Resolver for nested (pre-composed) compositions by id. Set by the host activity. */
    var compResolver: ((String) -> Composition?)? = null

    private var renderDepth = 0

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
        if (comp.showTransparencyGrid) {
            drawTransparencyGrid(canvas, w, h)
        } else {
            canvas.drawColor(comp.backgroundColor)
        }
        canvas.save()
        canvas.scale(previewScale, previewScale)

        // Camera view transform (real view switching)
        val activeCam = resolveActiveCamera(comp, timeMs)
        if (activeCam != null) {
            applyCameraView(canvas, comp, activeCam, timeMs)
        } else {
            applyNamedView(canvas, comp)
        }

        // Layers used as an active track-matte source are not drawn themselves
        val matteSourceIds = comp.layers.mapNotNull { l ->
            if (l.trackMatteType != com.aftereffects.mobilestudio.model.TrackMatteType.NONE && l.activeAt(timeMs) && l.visible) l.trackMatteLayerId else null
        }.toHashSet()

        // Draw layers from bottom to top (end of list is top in our model? We'll define: index 0 = top)
        // AE renders top layer first in list as topmost visually. So iterate reversed.
        val layers = comp.layers.asReversed()
        for (layer in layers) {
            if (!layer.activeAt(timeMs)) continue
            if (isSoloActive(comp) && !layer.solo) continue
            if (matteSourceIds.contains(layer.id)) continue
            // Don't render the active camera as a visible object in camera view
            if (activeCam != null && layer.id == activeCam.id) continue
            try {
                drawLayer(canvas, comp, layer, timeMs, bmp)
            } catch (_: Throwable) {
                // skip broken layer
            }
        }

        canvas.restore()
        return bmp
    }

    private fun drawTransparencyGrid(canvas: Canvas, w: Int, h: Int) {
        val cell = max(8, w / 48)
        val pLight = Paint().apply { color = Color.parseColor("#CCCCCC") }
        val pDark = Paint().apply { color = Color.parseColor("#999999") }
        canvas.drawColor(Color.parseColor("#999999"))
        var y = 0
        var row = 0
        while (y < h) {
            var x = 0
            var col = row % 2
            while (x < w) {
                val p = if (col % 2 == 0) pLight else pDark
                canvas.drawRect(x.toFloat(), y.toFloat(), min(w, x + cell).toFloat(), min(h, y + cell).toFloat(), p)
                x += cell
                col++
            }
            y += cell
            row++
        }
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

    private fun drawLayer(canvas: Canvas, comp: Composition, layer: Layer, compTimeMs: Long, renderTarget: Bitmap) {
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

        val anchorX = if (layer.transform.anchorX == 0f && !KeyframeEngine.hasKeyframes(layer, PropertyType.ANCHOR_X)) working.width / 2f else t.anchorX
        val anchorY = if (layer.transform.anchorY == 0f && !KeyframeEngine.hasKeyframes(layer, PropertyType.ANCHOR_Y)) working.height / 2f else t.anchorY

        // Track matte: render layer + matte into comp-space bitmaps and multiply alpha/luma
        if (layer.trackMatteType != com.aftereffects.mobilestudio.model.TrackMatteType.NONE) {
            drawMattedLayer(canvas, renderTarget, comp, layer, working, t, anchorX, anchorY, alpha, compTimeMs)
            return
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.alpha = alpha
        paint.isDither = true

        // Blend mode
        val xfer = blendModeToXfermode(layer.blendMode)
        if (xfer != null) {
            paint.xfermode = xfer
        } else if (isExoticBlend(layer.blendMode)) {
            // Per-pixel manual blend against the current backdrop
            drawExoticBlend(canvas, renderTarget, comp, layer, working, t, anchorX, anchorY, alpha, layer.blendMode)
            return
        }

        // Transform
        canvas.save()
        // Position is in comp coords
        canvas.translate(t.positionX, t.positionY)
        canvas.rotate(t.rotation)
        canvas.scale(t.scaleX / 100f, t.scaleY / 100f)

        canvas.drawBitmap(working, -anchorX, -anchorY, paint)
        canvas.restore()
    }

    private fun isExoticBlend(mode: com.aftereffects.mobilestudio.model.BlendMode): Boolean {
        return when (mode) {
            com.aftereffects.mobilestudio.model.BlendMode.SOFT_LIGHT,
            com.aftereffects.mobilestudio.model.BlendMode.HARD_LIGHT,
            com.aftereffects.mobilestudio.model.BlendMode.DIFFERENCE,
            com.aftereffects.mobilestudio.model.BlendMode.HUE,
            com.aftereffects.mobilestudio.model.BlendMode.SATURATION,
            com.aftereffects.mobilestudio.model.BlendMode.COLOR,
            com.aftereffects.mobilestudio.model.BlendMode.LUMINOSITY -> true
            else -> false
        }
    }

    private fun drawExoticBlend(
        parentCanvas: Canvas,
        target: Bitmap, comp: Composition, layer: Layer, working: Bitmap,
        t: com.aftereffects.mobilestudio.model.Transform, anchorX: Float, anchorY: Float,
        alpha: Int, mode: com.aftereffects.mobilestudio.model.BlendMode
    ) {
        // Render the transformed layer into a transparent bitmap in target space (same matrix as parent canvas)
        val cw = target.width
        val ch = target.height
        val layerBmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val lc = Canvas(layerBmp)
        lc.setMatrix(parentCanvas.matrix)
        lc.translate(t.positionX, t.positionY)
        lc.rotate(t.rotation)
        lc.scale(t.scaleX / 100f, t.scaleY / 100f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.alpha = alpha
        lc.drawBitmap(working, -anchorX, -anchorY, p)

        blendInto(target, layerBmp, mode)
        layerBmp.recycle()
    }

    /** Real per-pixel compositing of `src` over `dst` with the W3C blend-mode formulas. */
    private fun blendInto(dst: Bitmap, src: Bitmap, mode: com.aftereffects.mobilestudio.model.BlendMode) {
        val w = dst.width
        val h = dst.height
        val dpix = IntArray(w * h)
        val spix = IntArray(w * h)
        dst.getPixels(dpix, 0, w, 0, 0, w, h)
        src.getPixels(spix, 0, w, 0, 0, w, h)
        for (i in dpix.indices) {
            val sa = Color.alpha(spix[i])
            if (sa == 0) continue
            val da = Color.alpha(dpix[i])
            val s = spix[i]
            val d = dpix[i]
            val sr = Color.red(s) / 255f; val sg = Color.green(s) / 255f; val sb = Color.blue(s) / 255f
            val dr = Color.red(d) / 255f; val dg = Color.green(d) / 255f; val db = Color.blue(d) / 255f
            val br: Float; val bg: Float; val bb: Float
            when (mode) {
                com.aftereffects.mobilestudio.model.BlendMode.SOFT_LIGHT -> {
                    fun soft(c: Float, b: Float): Float =
                        if (c <= 0.5f) b - (1f - 2f * c) * b * (1f - b)
                        else b + (2f * c - 1f) * (if (b <= 0.25f) ((16f * b - 12f) * b + 4f) * b else kotlin.math.sqrt(b)) - b
                    br = soft(sr, dr); bg = soft(sg, dg); bb = soft(sb, db)
                }
                com.aftereffects.mobilestudio.model.BlendMode.HARD_LIGHT -> {
                    fun hard(c: Float, b: Float): Float =
                        if (c <= 0.5f) 2f * c * b else 1f - 2f * (1f - c) * (1f - b)
                    br = hard(sr, dr); bg = hard(sg, dg); bb = hard(sb, db)
                }
                com.aftereffects.mobilestudio.model.BlendMode.DIFFERENCE -> {
                    br = kotlin.math.abs(dr - sr); bg = kotlin.math.abs(dg - sg); bb = kotlin.math.abs(db - sb)
                }
                com.aftereffects.mobilestudio.model.BlendMode.HUE -> {
                    val (r, g, b) = setLum(sr, sg, sb, lum(dr, dg, db))
                    val (r2, g2, b2) = setSat(r, g, b, sat(dr, dg, db))
                    br = r2; bg = g2; bb = b2
                }
                com.aftereffects.mobilestudio.model.BlendMode.SATURATION -> {
                    val (r, g, b) = setLum(dr, dg, db, lum(sr, sg, sb))
                    val (r2, g2, b2) = setSat(r, g, b, sat(sr, sg, sb))
                    br = r2; bg = g2; bb = b2
                }
                com.aftereffects.mobilestudio.model.BlendMode.COLOR -> {
                    val (r, g, b) = setLum(sr, sg, sb, lum(dr, dg, db))
                    br = r; bg = g; bb = b
                }
                else -> { // LUMINOSITY
                    val (r, g, b) = setLum(dr, dg, db, lum(sr, sg, sb))
                    br = r; bg = g; bb = b
                }
            }
            val saF = sa / 255f
            val daF = da / 255f
            val outA = (saF + daF * (1f - saF)).coerceIn(0f, 1f)
            if (outA <= 0f) { dpix[i] = Color.TRANSPARENT; continue }
            // source-over of the blended color
            val blendedR = (br.coerceIn(0f, 1f) * 255).toInt()
            val blendedG = (bg.coerceIn(0f, 1f) * 255).toInt()
            val blendedB = (bb.coerceIn(0f, 1f) * 255).toInt()
            val outR = ((blendedR * saF * daF + blendedR * saF * (1f - daF) + Color.red(d) * daF * (1f - saF)) / outA).toInt().coerceIn(0, 255)
            val outG = ((blendedG * saF * daF + blendedG * saF * (1f - daF) + Color.green(d) * daF * (1f - saF)) / outA).toInt().coerceIn(0, 255)
            val outB = ((blendedB * saF * daF + blendedB * saF * (1f - daF) + Color.blue(d) * daF * (1f - saF)) / outA).toInt().coerceIn(0, 255)
            dpix[i] = Color.argb((outA * 255).toInt().coerceIn(0, 255), outR, outG, outB)
        }
        dst.setPixels(dpix, 0, w, 0, 0, w, h)
    }

    private fun lum(r: Float, g: Float, b: Float) = 0.3f * r + 0.59f * g + 0.11f * b
    private fun sat(r: Float, g: Float, b: Float) = max(r, max(g, b)) - min(r, min(g, b))

    private fun clipColor(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        var rr = r; var gg = g; var bb = b
        val l = lum(rr, gg, bb)
        val n = min(rr, min(gg, bb))
        val x = max(rr, max(gg, bb))
        if (n < 0f) {
            val d = l - n
            if (d > 0f) { rr = l + (rr - l) * l / d; gg = l + (gg - l) * l / d; bb = l + (bb - l) * l / d } else { rr = 0f; gg = 0f; bb = 0f }
        }
        if (x > 1f) {
            val d = x - l
            if (d > 0f) { rr = l + (rr - l) * (1f - l) / d; gg = l + (gg - l) * (1f - l) / d; bb = l + (bb - l) * (1f - l) / d } else { rr = 1f; gg = 1f; bb = 1f }
        }
        return Triple(rr, gg, bb)
    }

    private fun setLum(r: Float, g: Float, b: Float, l: Float): Triple<Float, Float, Float> {
        val d = l - lum(r, g, b)
        return clipColor(r + d, g + d, b + d)
    }

    private fun setSat(r0: Float, g0: Float, b0: Float, s: Float): Triple<Float, Float, Float> {
        var arr = floatArrayOf(r0, g0, b0)
        val mx = max(arr[0], max(arr[1], arr[2]))
        val mn = min(arr[0], min(arr[1], arr[2]))
        if (mx > mn) {
            for (i in 0..2) arr[i] = (arr[i] - mn) * s / (mx - mn)
        } else {
            arr = floatArrayOf(0f, 0f, 0f)
        }
        return Triple(arr[0], arr[1], arr[2])
    }

    /** Real alpha / luma track matte compositing in comp space. */
    private fun drawMattedLayer(
        parentCanvas: Canvas,
        target: Bitmap, comp: Composition, layer: Layer, working: Bitmap,
        t: com.aftereffects.mobilestudio.model.Transform, anchorX: Float, anchorY: Float,
        alpha: Int, compTimeMs: Long
    ) {
        val cw = target.width
        val ch = target.height

        // Layer rendered in target space (same matrix as parent canvas)
        val layerBmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val lc = Canvas(layerBmp)
        lc.setMatrix(parentCanvas.matrix)
        lc.translate(t.positionX, t.positionY)
        lc.rotate(t.rotation)
        lc.scale(t.scaleX / 100f, t.scaleY / 100f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.alpha = alpha
        lc.drawBitmap(working, -anchorX, -anchorY, p)

        // Matte layer rendered in target space
        val matteLayer = comp.layers.find { it.id == layer.trackMatteLayerId }
        if (matteLayer == null || !matteLayer.activeAt(compTimeMs)) {
            // no matte source -> nothing visible (same as AE with missing matte)
            layerBmp.recycle()
            return
        }
        val mt = KeyframeEngine.evaluateTransform(matteLayer, compTimeMs)
        val matteSrc = getLayerSourceBitmap(matteLayer, comp, compTimeMs - matteLayer.startTimeMs)
        if (matteSrc == null) { layerBmp.recycle(); return }
        var matteWorking = matteSrc.copy(Bitmap.Config.ARGB_8888, true)
        if (matteLayer.masks.isNotEmpty()) matteWorking = applyMasks(matteWorking, matteLayer, compTimeMs)
        if (matteLayer.effects.isNotEmpty()) matteWorking = EffectRenderer.applyEffects(matteWorking, matteLayer, compTimeMs, comp)

        val matteBmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val mc = Canvas(matteBmp)
        mc.setMatrix(parentCanvas.matrix)
        mc.translate(mt.positionX, mt.positionY)
        mc.rotate(mt.rotation)
        mc.scale(mt.scaleX / 100f, mt.scaleY / 100f)
        val mAnchorX = if (matteLayer.transform.anchorX == 0f && !KeyframeEngine.hasKeyframes(matteLayer, PropertyType.ANCHOR_X)) matteWorking.width / 2f else mt.anchorX
        val mAnchorY = if (matteLayer.transform.anchorY == 0f && !KeyframeEngine.hasKeyframes(matteLayer, PropertyType.ANCHOR_Y)) matteWorking.height / 2f else mt.anchorY
        mc.drawBitmap(matteWorking, -mAnchorX, -mAnchorY, null)

        // Apply matte to layer pixels
        val lp = IntArray(cw * ch)
        val mp = IntArray(cw * ch)
        layerBmp.getPixels(lp, 0, cw, 0, 0, cw, ch)
        matteBmp.getPixels(mp, 0, cw, 0, 0, cw, ch)
        val type = layer.trackMatteType
        for (i in lp.indices) {
            val la = Color.alpha(lp[i])
            if (la == 0) continue
            val m = mp[i]
            var mask = when (type) {
                com.aftereffects.mobilestudio.model.TrackMatteType.ALPHA, com.aftereffects.mobilestudio.model.TrackMatteType.ALPHA_INVERTED ->
                    Color.alpha(m) / 255f
                else ->
                    (0.299f * Color.red(m) + 0.587f * Color.green(m) + 0.114f * Color.blue(m)) / 255f * (Color.alpha(m) / 255f)
            }
            if (type == com.aftereffects.mobilestudio.model.TrackMatteType.ALPHA_INVERTED ||
                type == com.aftereffects.mobilestudio.model.TrackMatteType.LUMA_INVERTED
            ) mask = 1f - mask
            val na = (la * mask).toInt().coerceIn(0, 255)
            lp[i] = Color.argb(na, Color.red(lp[i]), Color.green(lp[i]), Color.blue(lp[i]))
        }
        layerBmp.setPixels(lp, 0, cw, 0, 0, cw, ch)
        // Composite matted layer over target using normal source-over
        val tc = Canvas(target)
        tc.drawBitmap(layerBmp, 0f, 0f, null)
        layerBmp.recycle()
        matteBmp.recycle()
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
            com.aftereffects.mobilestudio.model.BlendMode.SOFT_LIGHT -> null // manual per-pixel blend
            com.aftereffects.mobilestudio.model.BlendMode.HARD_LIGHT -> null
            com.aftereffects.mobilestudio.model.BlendMode.DIFFERENCE -> null
            com.aftereffects.mobilestudio.model.BlendMode.EXCLUSION -> PorterDuffXfermode(PorterDuff.Mode.XOR)
            com.aftereffects.mobilestudio.model.BlendMode.HUE,
            com.aftereffects.mobilestudio.model.BlendMode.SATURATION,
            com.aftereffects.mobilestudio.model.BlendMode.COLOR,
            com.aftereffects.mobilestudio.model.BlendMode.LUMINOSITY -> null // manual per-pixel blend
        }
    }

    private fun getLayerSourceBitmap(layer: Layer, comp: Composition, localTimeMs: Long): Bitmap? {
        // Pre-composition layer: render the referenced nested composition
        val precompId = layer.sourceCompositionId
        if (precompId != null) {
            if (renderDepth > 6) return null
            val sub = compResolver?.invoke(precompId) ?: return createPlaceholder(layer, comp, "Pre-comp")
            renderDepth++
            try {
                return renderFrame(sub, localTimeMs.coerceIn(0L, sub.durationMs), 1f)
            } finally {
                renderDepth--
            }
        }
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
        val autoW = (comp.width * 0.4f).toInt().coerceAtLeast(200)
        val autoH = (comp.height * 0.4f).toInt().coerceAtLeast(200)
        val w = if (sd.width > 1f) sd.width.toInt().coerceAtLeast(2) else autoW
        val h = if (sd.height > 1f) sd.height.toInt().coerceAtLeast(2) else autoH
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
