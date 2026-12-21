package com.aftereffects.mobilestudio.engine

import android.graphics.*
import com.aftereffects.mobilestudio.model.*
import kotlin.math.*
import java.util.Random

object EffectRenderer {

    fun defaultParams(type: EffectType): MutableList<EffectParam> {
        return when (type) {
            EffectType.GAUSSIAN_BLUR -> mutableListOf(
                EffectParam("radius", "Blurriness", 10f, 0f, 100f, 10f)
            )
            EffectType.DIRECTIONAL_BLUR -> mutableListOf(
                EffectParam("length", "Blur Length", 15f, 0f, 100f, 15f),
                EffectParam("angle", "Direction", 0f, 0f, 360f, 0f, ParamType.ANGLE)
            )
            EffectType.RADIAL_BLUR -> mutableListOf(
                EffectParam("amount", "Amount", 20f, 0f, 100f, 20f),
                EffectParam("type", "Type", 0f, 0f, 1f, 0f, ParamType.OPTION, options = listOf("Spin", "Zoom"), selectedOption = 0)
            )
            EffectType.SHARPEN -> mutableListOf(
                EffectParam("amount", "Amount", 50f, 0f, 100f, 50f)
            )
            EffectType.GLOW -> mutableListOf(
                EffectParam("threshold", "Threshold", 60f, 0f, 100f, 60f),
                EffectParam("radius", "Radius", 20f, 0f, 100f, 20f),
                EffectParam("intensity", "Intensity", 1.5f, 0f, 5f, 1.5f),
                EffectParam("color", "Glow Color", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.parseColor("#FFD54F"))
            )
            EffectType.DROP_SHADOW -> mutableListOf(
                EffectParam("opacity", "Opacity", 75f, 0f, 100f, 75f),
                EffectParam("distance", "Distance", 10f, 0f, 200f, 10f),
                EffectParam("angle", "Direction", 135f, 0f, 360f, 135f, ParamType.ANGLE),
                EffectParam("softness", "Softness", 10f, 0f, 100f, 10f),
                EffectParam("color", "Color", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.BLACK)
            )
            EffectType.MOTION_TILE -> mutableListOf(
                EffectParam("tileW", "Tile Width", 100f, 10f, 200f, 100f),
                EffectParam("tileH", "Tile Height", 100f, 10f, 200f, 100f),
                EffectParam("outputW", "Output Width", 200f, 100f, 500f, 200f),
                EffectParam("outputH", "Output Height", 200f, 100f, 500f, 200f)
            )
            EffectType.DISPLACEMENT_MAP -> mutableListOf(
                EffectParam("maxH", "Max Horizontal", 20f, -200f, 200f, 20f),
                EffectParam("maxV", "Max Vertical", 20f, -200f, 200f, 20f)
            )
            EffectType.TURBULENT_DISPLACE -> mutableListOf(
                EffectParam("amount", "Amount", 30f, 0f, 200f, 30f),
                EffectParam("size", "Size", 50f, 1f, 200f, 50f)
            )
            EffectType.TWIRL -> mutableListOf(
                EffectParam("angle", "Angle", 50f, -360f, 360f, 50f, ParamType.ANGLE),
                EffectParam("radius", "Radius", 50f, 1f, 100f, 50f)
            )
            EffectType.BULGE -> mutableListOf(
                EffectParam("amount", "Bulge Height", 50f, -100f, 100f, 50f),
                EffectParam("radius", "Radius", 50f, 1f, 100f, 50f)
            )
            EffectType.FRACTAL_NOISE -> mutableListOf(
                EffectParam("contrast", "Contrast", 100f, 0f, 300f, 100f),
                EffectParam("brightness", "Brightness", 0f, -100f, 100f, 0f),
                EffectParam("scale", "Scale", 50f, 1f, 200f, 50f),
                EffectParam("opacity", "Opacity", 100f, 0f, 100f, 100f)
            )
            EffectType.NOISE -> mutableListOf(
                EffectParam("amount", "Amount of Noise", 20f, 0f, 100f, 20f)
            )
            EffectType.GRAIN -> mutableListOf(
                EffectParam("intensity", "Intensity", 30f, 0f, 100f, 30f),
                EffectParam("size", "Size", 1f, 0.5f, 4f, 1f)
            )
            EffectType.PARTICLE -> mutableListOf(
                EffectParam("density", "Density", 50f, 1f, 200f, 50f),
                EffectParam("speed", "Speed", 50f, 0f, 200f, 50f),
                EffectParam("size", "Size", 4f, 1f, 20f, 4f)
            )
            EffectType.LENS_FLARE -> mutableListOf(
                EffectParam("brightness", "Flare Brightness", 100f, 0f, 200f, 100f),
                EffectParam("x", "Center X %", 70f, 0f, 100f, 70f),
                EffectParam("y", "Center Y %", 30f, 0f, 100f, 30f)
            )
            EffectType.FILL -> mutableListOf(
                EffectParam("color", "Color", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.RED),
                EffectParam("opacity", "Opacity", 100f, 0f, 100f, 100f)
            )
            EffectType.GRADIENT_RAMP -> mutableListOf(
                EffectParam("startColor", "Start Color", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.BLACK),
                EffectParam("endColor", "End Color", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.WHITE),
                EffectParam("startX", "Start of Ramp X %", 50f, -50f, 150f, 50f),
                EffectParam("startY", "Start of Ramp Y %", 0f, -50f, 150f, 0f),
                EffectParam("endX", "End of Ramp X %", 50f, -50f, 150f, 50f),
                EffectParam("endY", "End of Ramp Y %", 100f, -50f, 150f, 100f),
                EffectParam("rampShape", "Ramp Shape", 0f, 0f, 1f, 0f, ParamType.OPTION, options = listOf("Linear", "Radial"), selectedOption = 0),
                EffectParam("opacity", "Opacity", 100f, 0f, 100f, 100f)
            )
            EffectType.CHECKERBOARD -> mutableListOf(
                EffectParam("size", "Size", 32f, 4f, 200f, 32f),
                EffectParam("opacity", "Opacity", 100f, 0f, 100f, 100f)
            )
            EffectType.CHROMATIC_ABERRATION -> mutableListOf(
                EffectParam("amount", "Amount", 8f, 0f, 50f, 8f)
            )
            EffectType.GLITCH -> mutableListOf(
                EffectParam("amount", "Amount", 30f, 0f, 100f, 30f),
                EffectParam("speed", "Speed", 50f, 0f, 100f, 50f)
            )
            EffectType.VHS -> mutableListOf(
                EffectParam("amount", "Amount", 50f, 0f, 100f, 50f)
            )
            EffectType.CHROMA_KEY -> mutableListOf(
                EffectParam("keyColor", "Key Color", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.parseColor("#00FF00")),
                EffectParam("keyColor2", "Sample Color 2", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.parseColor("#00CC00")),
                EffectParam("keyColor3", "Sample Color 3", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.parseColor("#22DD22")),
                EffectParam("useSample2", "Use Sample 2", 0f, 0f, 1f, 0f, ParamType.BOOL, boolValue = false),
                EffectParam("useSample3", "Use Sample 3", 0f, 0f, 1f, 0f, ParamType.BOOL, boolValue = false),
                EffectParam("screenType", "Screen Type", 0f, 0f, 2f, 0f, ParamType.OPTION, options = listOf("Green Screen", "Blue Screen", "Custom"), selectedOption = 0),
                EffectParam("similarity", "Similarity / Tolerance", 40f, 0f, 100f, 40f),
                EffectParam("smoothness", "Smoothness", 10f, 0f, 100f, 10f),
                EffectParam("screenBalance", "Screen Balance", 50f, 0f, 100f, 50f),
                EffectParam("screenGain", "Screen Gain", 100f, 0f, 200f, 100f),
                EffectParam("clipBlack", "Clip Black", 5f, 0f, 100f, 5f),
                EffectParam("clipWhite", "Clip White", 80f, 0f, 100f, 80f),
                EffectParam("matteContrast", "Matte Contrast", 0f, -100f, 100f, 0f),
                EffectParam("matteFeather", "Matte Feather", 0f, 0f, 50f, 0f),
                EffectParam("edgeThin", "Edge Thin / Choke", 0f, -20f, 20f, 0f),
                EffectParam("edgeSoftness", "Edge Softness", 0f, 0f, 30f, 0f),
                EffectParam("spillSuppression", "Spill Suppression", 50f, 0f, 100f, 50f),
                EffectParam("decontaminate", "Decontaminate Edges", 0f, 0f, 100f, 0f),
                EffectParam("lightWrap", "Light Wrap", 0f, 0f, 100f, 0f),
                EffectParam("previewMode", "Preview Mode", 0f, 0f, 5f, 0f, ParamType.OPTION, options = listOf("Final Composite", "Original", "Alpha Matte", "Screen Matte", "Checkerboard", "Split Before/After"), selectedOption = 0),
                EffectParam("bgType", "Background Replace", 0f, 0f, 3f, 0f, ParamType.OPTION, options = listOf("Transparent", "Solid Color", "Checkerboard", "Blur Original"), selectedOption = 0),
                EffectParam("bgColor", "Background Color", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.BLACK),
                EffectParam("invertMatte", "Invert Matte", 0f, 0f, 1f, 0f, ParamType.BOOL, boolValue = false)
            )
            EffectType.LUMA_KEY -> mutableListOf(
                EffectParam("threshold", "Threshold", 50f, 0f, 100f, 50f),
                EffectParam("feather", "Feather", 10f, 0f, 100f, 10f)
            )
            EffectType.COLOR_CORRECTION -> mutableListOf(
                EffectParam("brightness", "Brightness", 0f, -100f, 100f, 0f),
                EffectParam("contrast", "Contrast", 0f, -100f, 100f, 0f),
                EffectParam("saturation", "Saturation", 0f, -100f, 100f, 0f)
            )
            EffectType.CURVES -> mutableListOf(
                EffectParam("gamma", "Gamma", 1f, 0.1f, 3f, 1f),
                EffectParam("lift", "Lift (Shadows)", 0f, -100f, 100f, 0f),
                EffectParam("gain", "Gain (Highlights)", 0f, -100f, 100f, 0f)
            )
            EffectType.LEVELS -> mutableListOf(
                EffectParam("inBlack", "Input Black", 0f, 0f, 255f, 0f),
                EffectParam("inWhite", "Input White", 255f, 0f, 255f, 255f),
                EffectParam("gamma", "Gamma", 1f, 0.1f, 3f, 1f)
            )
            EffectType.HUE_SATURATION -> mutableListOf(
                EffectParam("hue", "Hue", 0f, -180f, 180f, 0f),
                EffectParam("saturation", "Saturation", 0f, -100f, 100f, 0f),
                EffectParam("lightness", "Lightness", 0f, -100f, 100f, 0f)
            )
            EffectType.LUMETRI_COLOR -> mutableListOf(
                EffectParam("exposure", "Exposure", 0f, -3f, 3f, 0f),
                EffectParam("contrast", "Contrast", 0f, -100f, 100f, 0f),
                EffectParam("highlights", "Highlights", 0f, -100f, 100f, 0f),
                EffectParam("shadows", "Shadows", 0f, -100f, 100f, 0f),
                EffectParam("whites", "Whites", 0f, -100f, 100f, 0f),
                EffectParam("blacks", "Blacks", 0f, -100f, 100f, 0f),
                EffectParam("saturation", "Saturation", 100f, 0f, 200f, 100f),
                EffectParam("temperature", "Temperature", 0f, -100f, 100f, 0f),
                EffectParam("tint", "Tint", 0f, -100f, 100f, 0f)
            )
            EffectType.EXPOSURE -> mutableListOf(
                EffectParam("exposure", "Exposure", 0f, -5f, 5f, 0f)
            )
            EffectType.TRANSFORM -> mutableListOf(
                EffectParam("x", "X Position", 0f, -1000f, 1000f, 0f),
                EffectParam("y", "Y Position", 0f, -1000f, 1000f, 0f),
                EffectParam("scale", "Scale %", 100f, 0f, 300f, 100f),
                EffectParam("rotation", "Rotation", 0f, -360f, 360f, 0f, ParamType.ANGLE),
                EffectParam("opacity", "Opacity", 100f, 0f, 100f, 100f)
            )
            EffectType.MOTION_BLUR_EFFECT -> mutableListOf(
                EffectParam("angle", "Angle", 0f, 0f, 360f, 0f, ParamType.ANGLE),
                EffectParam("distance", "Distance", 20f, 0f, 200f, 20f)
            )
            EffectType.INVERT -> mutableListOf(
                EffectParam("amount", "Blend", 100f, 0f, 100f, 100f)
            )
            EffectType.TRITONE -> mutableListOf(
                EffectParam("highlights", "Highlights", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.WHITE),
                EffectParam("midtones", "Midtones", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.GRAY),
                EffectParam("shadows", "Shadows", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.BLACK),
                EffectParam("blend", "Blend", 100f, 0f, 100f, 100f)
            )
            EffectType.BRIGHTNESS_CONTRAST -> mutableListOf(
                EffectParam("brightness", "Brightness", 0f, -100f, 100f, 0f),
                EffectParam("contrast", "Contrast", 0f, -100f, 100f, 0f)
            )
            EffectType.CC_LIGHT_SWEEP -> mutableListOf(
                EffectParam("centerX", "Center X %", 50f, -50f, 150f, 50f),
                EffectParam("centerY", "Center Y %", 50f, -50f, 150f, 50f),
                EffectParam("direction", "Direction", 0f, -360f, 360f, 0f, ParamType.ANGLE),
                EffectParam("width", "Width", 80f, 0f, 400f, 80f),
                EffectParam("intensity", "Sweep Intensity", 20f, 0f, 100f, 20f),
                EffectParam("color", "Light Color", 0f, 0f, 0f, 0f, ParamType.COLOR, colorValue = Color.WHITE),
                EffectParam("shape", "Shape", 0f, 0f, 2f, 0f, ParamType.OPTION, options = listOf("Smooth", "Linear", "Cone"), selectedOption = 0)
            )
        }
    }

    fun createEffect(type: EffectType): EffectInstance {
        return EffectInstance(
            type = type,
            name = type.displayName,
            params = defaultParams(type)
        )
    }

    fun applyEffects(source: Bitmap, layer: Layer, timeMs: Long, comp: Composition): Bitmap {
        var bmp = source
        for (fx in layer.effects) {
            if (!fx.enabled) continue
            bmp = try {
                applyOne(bmp, fx, timeMs, comp, layer)
            } catch (_: Throwable) {
                bmp
            }
        }
        return bmp
    }

    private fun p(effect: EffectInstance, name: String): EffectParam? = effect.params.find { it.name == name }
    private fun pf(effect: EffectInstance, name: String, def: Float = 0f): Float = p(effect, name)?.value ?: def
    private fun pc(effect: EffectInstance, name: String, def: Int = Color.WHITE): Int = p(effect, name)?.colorValue ?: def
    private fun pi(effect: EffectInstance, name: String, def: Int = 0): Int = p(effect, name)?.selectedOption ?: def

    private fun applyOne(src: Bitmap, fx: EffectInstance, timeMs: Long, comp: Composition, layer: Layer? = null): Bitmap {
        return when (fx.type) {
            EffectType.GAUSSIAN_BLUR -> gaussianBlur(src, pf(fx, "radius", 10f))
            EffectType.DIRECTIONAL_BLUR -> directionalBlur(src, pf(fx, "length", 15f), pf(fx, "angle", 0f))
            EffectType.RADIAL_BLUR -> radialBlur(src, pf(fx, "amount", 20f), pi(fx, "type", 0))
            EffectType.SHARPEN -> sharpen(src, pf(fx, "amount", 50f) / 100f)
            EffectType.GLOW -> glow(src, pf(fx, "threshold", 60f), pf(fx, "radius", 20f), pf(fx, "intensity", 1.5f), pc(fx, "color", Color.YELLOW))
            EffectType.DROP_SHADOW -> dropShadow(src, pf(fx, "opacity", 75f), pf(fx, "distance", 10f), pf(fx, "angle", 135f), pf(fx, "softness", 10f), pc(fx, "color", Color.BLACK))
            EffectType.MOTION_TILE -> motionTile(src, pf(fx, "tileW", 100f), pf(fx, "tileH", 100f), pf(fx, "outputW", 200f), pf(fx, "outputH", 200f))
            EffectType.DISPLACEMENT_MAP -> displace(src, pf(fx, "maxH", 20f), pf(fx, "maxV", 20f), timeMs)
            EffectType.TURBULENT_DISPLACE -> turbulentDisplace(src, pf(fx, "amount", 30f), pf(fx, "size", 50f), timeMs)
            EffectType.TWIRL -> twirl(src, pf(fx, "angle", 50f), pf(fx, "radius", 50f))
            EffectType.BULGE -> bulge(src, pf(fx, "amount", 50f), pf(fx, "radius", 50f))
            EffectType.FRACTAL_NOISE -> fractalNoise(src, pf(fx, "contrast", 100f), pf(fx, "brightness", 0f), pf(fx, "scale", 50f), pf(fx, "opacity", 100f), timeMs)
            EffectType.NOISE -> addNoise(src, pf(fx, "amount", 20f))
            EffectType.GRAIN -> addNoise(src, pf(fx, "intensity", 30f))
            EffectType.PARTICLE -> particleOverlay(src, pf(fx, "density", 50f), pf(fx, "speed", 50f), pf(fx, "size", 4f), timeMs)
            EffectType.LENS_FLARE -> lensFlare(src, pf(fx, "brightness", 100f), pf(fx, "x", 70f) / 100f, pf(fx, "y", 30f) / 100f)
            EffectType.FILL -> fill(src, pc(fx, "color", Color.RED), pf(fx, "opacity", 100f))
            EffectType.GRADIENT_RAMP -> gradientRamp(
                src,
                pc(fx, "startColor", Color.BLACK), pc(fx, "endColor", Color.WHITE),
                pf(fx, "opacity", 100f),
                pf(fx, "startX", 50f), pf(fx, "startY", 0f),
                pf(fx, "endX", 50f), pf(fx, "endY", 100f),
                (fx.params.find { it.name == "rampShape" }?.selectedOption ?: 0) == 1
            )
            EffectType.CHECKERBOARD -> checkerboard(src, pf(fx, "size", 32f), pf(fx, "opacity", 100f))
            EffectType.CHROMATIC_ABERRATION -> chromaticAberration(src, pf(fx, "amount", 8f))
            EffectType.GLITCH -> glitch(src, pf(fx, "amount", 30f), pf(fx, "speed", 50f), timeMs)
            EffectType.VHS -> vhs(src, pf(fx, "amount", 50f), timeMs)
            EffectType.CHROMA_KEY -> chromaKey(src, fx, timeMs, layer)
            EffectType.LUMA_KEY -> lumaKey(src, pf(fx, "threshold", 50f), pf(fx, "feather", 10f))
            EffectType.COLOR_CORRECTION -> colorCorrection(src, pf(fx, "brightness", 0f), pf(fx, "contrast", 0f), pf(fx, "saturation", 0f))
            EffectType.CURVES -> curves(src, pf(fx, "gamma", 1f), pf(fx, "lift", 0f), pf(fx, "gain", 0f))
            EffectType.LEVELS -> levels(src, pf(fx, "inBlack", 0f), pf(fx, "inWhite", 255f), pf(fx, "gamma", 1f))
            EffectType.HUE_SATURATION -> hueSaturation(src, pf(fx, "hue", 0f), pf(fx, "saturation", 0f), pf(fx, "lightness", 0f))
            EffectType.LUMETRI_COLOR -> lumetri(src, fx)
            EffectType.EXPOSURE -> exposure(src, pf(fx, "exposure", 0f))
            EffectType.TRANSFORM -> transformEffect(src, pf(fx, "x", 0f), pf(fx, "y", 0f), pf(fx, "scale", 100f), pf(fx, "rotation", 0f), pf(fx, "opacity", 100f))
            EffectType.MOTION_BLUR_EFFECT -> directionalBlur(src, pf(fx, "distance", 20f), pf(fx, "angle", 0f))
            EffectType.INVERT -> invert(src, pf(fx, "amount", 100f))
            EffectType.TRITONE -> tritone(src, pc(fx, "highlights", Color.WHITE), pc(fx, "midtones", Color.GRAY), pc(fx, "shadows", Color.BLACK), pf(fx, "blend", 100f))
            EffectType.BRIGHTNESS_CONTRAST -> colorCorrection(src, pf(fx, "brightness", 0f), pf(fx, "contrast", 0f), 0f)
            EffectType.CC_LIGHT_SWEEP -> lightSweep(
                src,
                pf(fx, "centerX", 50f), pf(fx, "centerY", 50f),
                pf(fx, "direction", 0f), pf(fx, "width", 80f), pf(fx, "intensity", 20f),
                pc(fx, "color", Color.WHITE),
                fx.params.find { it.name == "shape" }?.selectedOption ?: 0
            )
        }
    }

    // ------------------- Implementations -------------------

    private fun gaussianBlur(src: Bitmap, radius: Float): Bitmap {
        val r = radius.toInt().coerceIn(0, 50)
        if (r == 0) return src
        // Downscale for speed, blur, upscale - gives real blur effect
        val scale = (1f / (1f + r * 0.1f)).coerceIn(0.1f, 1f)
        val sw = max(1, (src.width * scale).toInt())
        val sh = max(1, (src.height * scale).toInt())
        var small = Bitmap.createScaledBitmap(src, sw, sh, true)
        // box blur passes
        repeat(2) { small = boxBlur(small, max(1, (r * scale).toInt().coerceAtLeast(1))) }
        return Bitmap.createScaledBitmap(small, src.width, src.height, true)
    }

    private fun boxBlur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val div = radius * 2 + 1

        // horizontal
        for (y in 0 until h) {
            var aSum=0; var rSum=0; var gSum=0; var bSum=0
            for (i in -radius..radius) {
                val x = i.coerceIn(0, w - 1)
                val c = pixels[y * w + x]
                aSum += Color.alpha(c); rSum += Color.red(c); gSum += Color.green(c); bSum += Color.blue(c)
            }
            for (x in 0 until w) {
                out[y * w + x] = Color.argb((aSum/div).coerceIn(0,255), (rSum/div).coerceIn(0,255), (gSum/div).coerceIn(0,255), (bSum/div).coerceIn(0,255))
                val xRemove = (x - radius).coerceIn(0, w - 1)
                val xAdd = (x + radius + 1).coerceIn(0, w - 1)
                val cRemove = pixels[y * w + xRemove]
                val cAdd = pixels[y * w + xAdd]
                aSum += Color.alpha(cAdd) - Color.alpha(cRemove)
                rSum += Color.red(cAdd) - Color.red(cRemove)
                gSum += Color.green(cAdd) - Color.green(cRemove)
                bSum += Color.blue(cAdd) - Color.blue(cRemove)
            }
        }
        // vertical
        val dst = IntArray(w * h)
        for (x in 0 until w) {
            var aSum=0; var rSum=0; var gSum=0; var bSum=0
            for (i in -radius..radius) {
                val y = i.coerceIn(0, h - 1)
                val c = out[y * w + x]
                aSum += Color.alpha(c); rSum += Color.red(c); gSum += Color.green(c); bSum += Color.blue(c)
            }
            for (y in 0 until h) {
                dst[y * w + x] = Color.argb((aSum/div).coerceIn(0,255), (rSum/div).coerceIn(0,255), (gSum/div).coerceIn(0,255), (bSum/div).coerceIn(0,255))
                val yRemove = (y - radius).coerceIn(0, h - 1)
                val yAdd = (y + radius + 1).coerceIn(0, h - 1)
                val cRemove = out[yRemove * w + x]
                val cAdd = out[yAdd * w + x]
                aSum += Color.alpha(cAdd) - Color.alpha(cRemove)
                rSum += Color.red(cAdd) - Color.red(cRemove)
                gSum += Color.green(cAdd) - Color.green(cRemove)
                bSum += Color.blue(cAdd) - Color.blue(cRemove)
            }
        }
        return Bitmap.createBitmap(dst, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun directionalBlur(src: Bitmap, length: Float, angleDeg: Float): Bitmap {
        val len = length.coerceIn(0f, 100f)
        if (len < 1f) return src
        val samples = (len / 2f).toInt().coerceIn(1, 20)
        val rad = Math.toRadians(angleDeg.toDouble())
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()
        val w = src.width; val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint()
        val alphaStep = 1f / (samples * 2 + 1)
        for (i in -samples..samples) {
            paint.alpha = (alphaStep * 255).toInt().coerceIn(0, 255)
            canvas.drawBitmap(src, dx * i * (len / samples), dy * i * (len / samples), paint)
        }
        return out
    }

    private fun radialBlur(src: Bitmap, amount: Float, type: Int): Bitmap {
        val a = amount.coerceIn(0f, 100f)
        if (a < 1f) return src
        val w = src.width; val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val layers = (a / 10f).toInt().coerceIn(2, 12)
        val paint = Paint()
        for (i in 0 until layers) {
            val t = i.toFloat() / (layers - 1)
            paint.alpha = (255f / layers).toInt().coerceIn(10, 255)
            val m = Matrix()
            if (type == 0) {
                // spin
                val angle = (t - 0.5f) * (a * 0.4f)
                m.postRotate(angle, w / 2f, h / 2f)
            } else {
                // zoom
                val s = 1f + (t - 0.5f) * (a * 0.01f)
                m.postScale(s, s, w / 2f, h / 2f)
            }
            canvas.drawBitmap(src, m, paint)
        }
        return out
    }

    private fun sharpen(src: Bitmap, amount: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = pixels.clone()
        val k = amount.coerceIn(0f, 2f)
        val center = 1f + 4f * k
        val edge = -k
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val c = pixels[y * w + x]
                val top = pixels[(y - 1) * w + x]
                val bottom = pixels[(y + 1) * w + x]
                val left = pixels[y * w + (x - 1)]
                val right = pixels[y * w + (x + 1)]
                fun ch(get: (Int) -> Int): Int {
                    val v = get(c) * center + get(top) * edge + get(bottom) * edge + get(left) * edge + get(right) * edge
                    return v.toInt().coerceIn(0, 255)
                }
                out[y * w + x] = Color.argb(Color.alpha(c), ch { Color.red(it) }, ch { Color.green(it) }, ch { Color.blue(it) })
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun glow(src: Bitmap, threshold: Float, radius: Float, intensity: Float, glowColor: Int): Bitmap {
        val w = src.width; val h = src.height
        // extract bright areas
        val bright = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val thr = threshold.coerceIn(0f, 100f) * 2.55f
        val bp = IntArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val luma = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
            if (luma >= thr) {
                // tint towards glowColor
                val a = Color.alpha(c)
                val nr = ((Color.red(c) + Color.red(glowColor)) / 2f).toInt().coerceIn(0, 255)
                val ng = ((Color.green(c) + Color.green(glowColor)) / 2f).toInt().coerceIn(0, 255)
                val nb = ((Color.blue(c) + Color.blue(glowColor)) / 2f).toInt().coerceIn(0, 255)
                bp[i] = Color.argb(a, nr, ng, nb)
            } else {
                bp[i] = Color.TRANSPARENT
            }
        }
        bright.setPixels(bp, 0, w, 0, 0, w, h)
        val blurred = gaussianBlur(bright, radius)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(src, 0f, 0f, null)
        val p = Paint().apply { alpha = (intensity.coerceIn(0f, 5f) / 5f * 255).toInt().coerceIn(0, 255); xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
        canvas.drawBitmap(blurred, 0f, 0f, p)
        return out
    }

    private fun dropShadow(src: Bitmap, opacity: Float, distance: Float, angleDeg: Float, softness: Float, shadowColor: Int): Bitmap {
        val pad = (distance + softness * 2 + 20).toInt()
        val w = src.width + pad * 2
        val h = src.height + pad * 2
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        // shadow
        val shadow = src.extractAlpha()
        val blurred = gaussianBlur(shadow, softness)
        val paint = Paint().apply {
            colorFilter = PorterDuffColorFilter(shadowColor, PorterDuff.Mode.SRC_IN)
            alpha = (opacity.coerceIn(0f, 100f) / 100f * 255).toInt()
        }
        val rad = Math.toRadians(angleDeg.toDouble())
        val dx = (cos(rad) * distance).toFloat()
        val dy = (sin(rad) * distance).toFloat()
        canvas.drawBitmap(blurred, pad + dx, pad + dy, paint)
        // original
        canvas.drawBitmap(src, pad.toFloat(), pad.toFloat(), null)
        // crop back to original-ish size but keep shadow visible by returning larger
        // For simplicity return the padded result scaled to source size
        return Bitmap.createScaledBitmap(out, src.width, src.height, true)
    }

    private fun motionTile(src: Bitmap, tileW: Float, tileH: Float, outputW: Float, outputH: Float): Bitmap {
        val tw = (src.width * tileW / 100f).toInt().coerceAtLeast(8)
        val th = (src.height * tileH / 100f).toInt().coerceAtLeast(8)
        val tile = Bitmap.createScaledBitmap(src, tw, th, true)
        val ow = (src.width * outputW / 100f).toInt().coerceIn(1, src.width * 3)
        val oh = (src.height * outputH / 100f).toInt().coerceIn(1, src.height * 3)
        val tmp = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        val c = Canvas(tmp)
        var y = 0
        while (y < oh) {
            var x = 0
            while (x < ow) {
                c.drawBitmap(tile, x.toFloat(), y.toFloat(), null)
                x += tw
            }
            y += th
        }
        // center-crop/scale back to src size
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val cc = Canvas(out)
        val left = (ow - src.width) / 2f
        val top = (oh - src.height) / 2f
        cc.drawBitmap(tmp, -left, -top, null)
        return out
    }

    private fun displace(src: Bitmap, maxH: Float, maxV: Float, timeMs: Long): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val t = timeMs / 1000f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val nx = (x / 40f + t).toDouble()
                val ny = (y / 40f).toDouble()
                val dispX = (sin(nx) * maxH).toInt()
                val dispY = (cos(ny + t) * maxV).toInt()
                val sx = (x + dispX).coerceIn(0, w - 1)
                val sy = (y + dispY).coerceIn(0, h - 1)
                out[y * w + x] = pixels[sy * w + sx]
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun turbulentDisplace(src: Bitmap, amount: Float, size: Float, timeMs: Long): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val t = timeMs / 500f
        val s = (size.coerceIn(1f, 200f) / 10f)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val n1 = valueNoise(x / (20f * s) + t, y / (20f * s))
                val n2 = valueNoise(x / (20f * s), y / (20f * s) + t)
                val dx = ((n1 - 0.5f) * 2f * amount).toInt()
                val dy = ((n2 - 0.5f) * 2f * amount).toInt()
                val sx = (x + dx).coerceIn(0, w - 1)
                val sy = (y + dy).coerceIn(0, h - 1)
                out[y * w + x] = pixels[sy * w + sx]
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun valueNoise(x: Float, y: Float): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val xf = x - xi; val yf = y - yi
        fun hash(ix: Int, iy: Int): Float {
            var n = ix * 374761393 + iy * 668265263
            n = (n xor (n shr 13)) * 1274126177
            return ((n xor (n shr 16)) and 0x7fffffff) / 2147483647f
        }
        val u = xf * xf * (3f - 2f * xf)
        val v = yf * yf * (3f - 2f * yf)
        val a = hash(xi, yi); val b = hash(xi + 1, yi)
        val c = hash(xi, yi + 1); val d = hash(xi + 1, yi + 1)
        return (a * (1 - u) + b * u) * (1 - v) + (c * (1 - u) + d * u) * v
    }

    private fun twirl(src: Bitmap, angleDeg: Float, radiusPct: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = pixels.clone()
        val cx = w / 2f; val cy = h / 2f
        val maxR = min(w, h) * radiusPct / 100f
        val maxAngle = Math.toRadians(angleDeg.toDouble())
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = x - cx; val dy = y - cy
                val dist = sqrt(dx * dx + dy * dy)
                if (dist < maxR) {
                    val factor = 1f - dist / maxR
                    val a = maxAngle * factor * factor
                    val s = sin(a); val c = cos(a)
                    val nx = (cx + dx * c - dy * s).toInt().coerceIn(0, w - 1)
                    val ny = (cy + dx * s + dy * c).toInt().coerceIn(0, h - 1)
                    out[y * w + x] = pixels[ny * w + nx]
                }
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun bulge(src: Bitmap, amount: Float, radiusPct: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val cx = w / 2f; val cy = h / 2f
        val maxR = min(w, h) * radiusPct / 100f
        val k = amount / 100f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = x - cx; val dy = y - cy
                val dist = sqrt(dx * dx + dy * dy)
                if (dist < maxR && dist > 0.001f) {
                    val r = dist / maxR
                    val rn = r.pow(k.coerceIn(-2f, 2f).let { 1f - it * 0.5f })
                    val nx = (cx + dx * rn).toInt().coerceIn(0, w - 1)
                    val ny = (cy + dy * rn).toInt().coerceIn(0, h - 1)
                    out[y * w + x] = pixels[ny * w + nx]
                } else {
                    out[y * w + x] = pixels[y * w + x]
                }
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun fractalNoise(src: Bitmap, contrast: Float, brightness: Float, scale: Float, opacity: Float, timeMs: Long): Bitmap {
        val w = src.width; val h = src.height
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val noiseBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        val t = timeMs / 1000f
        val s = scale.coerceIn(1f, 200f) / 40f
        val bAdd = brightness * 2.55f
        val cMul = contrast / 100f
        for (y in 0 until h) {
            for (x in 0 until w) {
                var n = 0f
                var amp = 0.5f
                var freq = 1f
                for (o in 0..3) {
                    n += amp * valueNoise(x / (30f / s) * freq + t * 0.2f * (o + 1), y / (30f / s) * freq + t * 0.1f)
                    amp *= 0.5f
                    freq *= 2f
                }
                var v = ((n - 0.5f) * cMul + 0.5f) * 255f + bAdd
                val iv = v.toInt().coerceIn(0, 255)
                pixels[y * w + x] = Color.argb(255, iv, iv, iv)
            }
        }
        noiseBmp.setPixels(pixels, 0, w, 0, 0, w, h)
        val p = Paint().apply { alpha = (opacity.coerceIn(0f, 100f) / 100f * 255).toInt(); xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }
        canvas.drawBitmap(noiseBmp, 0f, 0f, p)
        return out
    }

    private fun addNoise(src: Bitmap, amount: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val amt = amount.coerceIn(0f, 100f) * 2.55f
        val rnd = Random()
        for (i in pixels.indices) {
            val c = pixels[i]
            val n = ((rnd.nextFloat() - 0.5f) * 2f * amt).toInt()
            pixels[i] = Color.argb(Color.alpha(c),
                (Color.red(c) + n).coerceIn(0, 255),
                (Color.green(c) + n).coerceIn(0, 255),
                (Color.blue(c) + n).coerceIn(0, 255))
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun particleOverlay(src: Bitmap, density: Float, speed: Float, size: Float, timeMs: Long): Bitmap {
        val w = src.width; val h = src.height
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val count = (density * 2).toInt().coerceIn(10, 400)
        val t = timeMs / 1000f
        val rnd = Random(12345)
        for (i in 0 until count) {
            val bx = rnd.nextFloat() * w
            val by = rnd.nextFloat() * h
            val sp = (0.2f + rnd.nextFloat()) * speed
            val x = (bx + sin(t + i) * 30f) % w
            val y = (by - t * sp * 2f) % h
            val yy = if (y < 0) y + h else y
            p.alpha = (80 + rnd.nextInt(120))
            c.drawCircle(x, yy, size * (0.5f + rnd.nextFloat()), p)
        }
        return out
    }

    private fun lensFlare(src: Bitmap, brightness: Float, cxPct: Float, cyPct: Float): Bitmap {
        val w = src.width; val h = src.height
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val cx = cxPct * w
        val cy = cyPct * h
        val b = brightness / 100f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // core glow
        paint.shader = RadialGradient(cx, cy, min(w, h) * 0.15f, Color.argb((200 * b).toInt().coerceIn(0,255), 255, 255, 220), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, min(w, h) * 0.15f, paint)
        // rays
        paint.shader = null
        paint.color = Color.argb((90 * b).toInt().coerceIn(0,255), 255, 240, 200)
        for (i in 0 until 8) {
            val a = Math.toRadians((i * 45.0))
            val len = min(w, h) * 0.25f
            paint.strokeWidth = 3f
            c.drawLine(cx, cy, cx + cos(a).toFloat() * len, cy + sin(a).toFloat() * len, paint)
        }
        // secondary artifacts along axis to center
        val dx = w / 2f - cx
        val dy = h / 2f - cy
        val colors = listOf(Color.parseColor("#80FF8A80"), Color.parseColor("#6080D8FF"), Color.parseColor("#60FFD54F"), Color.parseColor("#60B388FF"))
        val positions = listOf(0.3f, 0.5f, 0.7f, 1.2f)
        for (i in colors.indices) {
            paint.color = colors[i]
            paint.alpha = (Color.alpha(colors[i]) * b).toInt().coerceIn(0, 255)
            val px = cx + dx * positions[i]
            val py = cy + dy * positions[i]
            val r = min(w, h) * (0.03f + i * 0.015f)
            c.drawCircle(px, py, r, paint)
        }
        // ring
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = Color.argb((60 * b).toInt().coerceIn(0,255), 200, 255, 255)
        c.drawCircle(cx + dx * 0.6f, cy + dy * 0.6f, min(w, h) * 0.08f, paint)
        return out
    }

    private fun fill(src: Bitmap, color: Int, opacity: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(src, 0f, 0f, null)
        val p = Paint().apply { this.color = color; alpha = (opacity.coerceIn(0f, 100f) / 100f * 255).toInt(); xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) }
        c.drawRect(0f, 0f, src.width.toFloat(), src.height.toFloat(), p)
        return out
    }

    private fun gradientRamp(
        src: Bitmap, start: Int, end: Int, opacity: Float,
        startXp: Float, startYp: Float, endXp: Float, endYp: Float, radial: Boolean
    ): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val w = src.width.toFloat()
        val h = src.height.toFloat()
        val sx = startXp / 100f * w
        val sy = startYp / 100f * h
        val ex = endXp / 100f * w
        val ey = endYp / 100f * h
        val shader: Shader = if (radial) {
            val radius = max(1f, kotlin.math.sqrt((ex - sx) * (ex - sx) + (ey - sy) * (ey - sy)))
            RadialGradient(sx, sy, radius, start, end, Shader.TileMode.CLAMP)
        } else {
            LinearGradient(sx, sy, ex, ey, start, end, Shader.TileMode.CLAMP)
        }
        val p = Paint().apply {
            this.shader = shader
            alpha = (opacity.coerceIn(0f, 100f) / 100f * 255).toInt()
        }
        c.drawRect(0f, 0f, w, h, p)
        return out
    }

    private fun lightSweep(
        src: Bitmap, centerXp: Float, centerYp: Float, directionDeg: Float,
        width: Float, intensity: Float, color: Int, shape: Int
    ): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)

        // Sweep band: line through (cx,cy) with direction; distance along the perpendicular
        val cx = centerXp / 100f * w
        val cy = centerYp / 100f * h
        val ang = Math.toRadians(directionDeg.toDouble())
        // direction vector along the sweep axis (light falls perpendicular to travel)
        val dx = kotlin.math.sin(ang).toFloat()
        val dy = -kotlin.math.cos(ang).toFloat()
        val halfWidth = max(1f, width / 2f)
        val inten = (intensity / 100f).coerceIn(0f, 1f) * 2f
        val lr = Color.red(color) / 255f
        val lg = Color.green(color) / 255f
        val lb = Color.blue(color) / 255f

        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val p = pixels[i]
                val a = Color.alpha(p)
                if (a == 0) continue
                // signed distance from sweep center line (perpendicular to direction)
                val dist = (x - cx) * dy - (y - cy) * dx
                val t = (kotlin.math.abs(dist) / halfWidth).coerceIn(0f, 1f)
                val falloff = when (shape) {
                    1 -> 1f - t                                   // Linear
                    2 -> (1f - t) * (1f - t)                       // Cone
                    else -> 0.5f * (1f + kotlin.math.cos(Math.PI * t).toFloat()) // Smooth
                }
                if (falloff <= 0.003f) continue
                val add = falloff * inten
                val nr = (Color.red(p) / 255f * (1f - add * 0.35f) + lr * add).coerceIn(0f, 1f)
                val ng = (Color.green(p) / 255f * (1f - add * 0.35f) + lg * add).coerceIn(0f, 1f)
                val nb = (Color.blue(p) / 255f * (1f - add * 0.35f) + lb * add).coerceIn(0f, 1f)
                pixels[i] = Color.argb(a, (nr * 255).toInt(), (ng * 255).toInt(), (nb * 255).toInt())
            }
        }
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun checkerboard(src: Bitmap, size: Float, opacity: Float): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val p = Paint().apply { color = Color.WHITE; alpha = (opacity.coerceIn(0f, 100f) / 100f * 255).toInt() }
        val s = size.toInt().coerceAtLeast(4)
        var y = 0
        var row = 0
        while (y < src.height) {
            var x = 0
            var col = 0
            while (x < src.width) {
                if ((row + col) % 2 == 0) c.drawRect(x.toFloat(), y.toFloat(), (x + s).toFloat(), (y + s).toFloat(), p)
                x += s; col++
            }
            y += s; row++
        }
        return out
    }

    private fun chromaticAberration(src: Bitmap, amount: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val shift = amount.toInt().coerceIn(0, 50)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val xr = (x + shift).coerceIn(0, w - 1)
                val xb = (x - shift).coerceIn(0, w - 1)
                val cr = pixels[y * w + xr]
                val cg = pixels[y * w + x]
                val cb = pixels[y * w + xb]
                out[y * w + x] = Color.argb(Color.alpha(cg), Color.red(cr), Color.green(cg), Color.blue(cb))
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun glitch(src: Bitmap, amount: Float, speed: Float, timeMs: Long): Bitmap {
        val w = src.width; val h = src.height
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val a = amount / 100f
        val t = (timeMs / (100f / (speed.coerceAtLeast(1f)))).toInt()
        val rnd = Random(t.toLong())
        val slices = (5 + a * 20).toInt()
        val paint = Paint()
        for (i in 0 until slices) {
            val sy = rnd.nextInt(h.coerceAtLeast(1))
            val sh = (5 + rnd.nextInt((h * 0.1f).toInt().coerceAtLeast(6))).coerceAtMost(h - sy)
            val dx = ((rnd.nextFloat() - 0.5f) * 2f * a * w * 0.1f).toInt()
            val srcRect = Rect(0, sy, w, (sy + sh).coerceAtMost(h))
            val dstRect = Rect(dx, sy, w + dx, (sy + sh).coerceAtMost(h))
            c.drawBitmap(src, srcRect, dstRect, paint)
        }
        // color shift overlay
        if (a > 0.2f) {
            val shift = (a * 10).toInt().coerceAtLeast(1)
            val shifted = chromaticAberration(out, shift.toFloat())
            val blend = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val bc = Canvas(blend)
            bc.drawBitmap(out, 0f, 0f, null)
            val p = Paint().apply { alpha = (a * 120).toInt().coerceIn(0, 180) }
            bc.drawBitmap(shifted, 0f, 0f, p)
            return blend
        }
        return out
    }

    private fun vhs(src: Bitmap, amount: Float, timeMs: Long): Bitmap {
        val w = src.width; val h = src.height
        var out = src.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out)
        val a = amount / 100f
        // scanlines
        val scanPaint = Paint().apply { color = Color.argb((60 * a).toInt().coerceIn(0, 150), 0, 0, 0) }
        var y = 0
        while (y < h) {
            c.drawRect(0f, y.toFloat(), w.toFloat(), (y + 2).toFloat(), scanPaint)
            y += 4
        }
        // slight color bleed (shift red)
        out = chromaticAberration(out, (a * 6f).coerceAtLeast(1f))
        // noise
        out = addNoise(out, a * 15f)
        // vignette / horizontal jitter line
        val rnd = Random((timeMs / 100).toLong())
        val jitterY = rnd.nextInt(h.coerceAtLeast(1))
        val jp = Paint().apply { color = Color.argb((80 * a).toInt(), 255, 255, 255) }
        c.setBitmap(out)
        c.drawRect(0f, jitterY.toFloat(), w.toFloat(), (jitterY + 3).toFloat(), jp)
        return out
    }

    private fun chromaKey(src: Bitmap, fx: EffectInstance, timeMs: Long, layer: Layer? = null): Bitmap {
        val w = src.width; val h = src.height
        if (w <= 0 || h <= 0) return src

        fun apf(name: String, def: Float): Float {
            val base = p(fx, name)?.value ?: def
            val l = layer ?: return base
            val track = l.tracks.find { it.effectId == fx.id && it.paramName == name }
            return if (track != null && track.keyframes.isNotEmpty()) KeyframeEngine.evaluate(track, timeMs, base) else base
        }

        // --- read params (backward compatible) ---
        val screenType = pi(fx, "screenType", 0) // 0 green,1 blue,2 custom
        var keyColor = pc(fx, "keyColor", when (screenType) { 1 -> Color.parseColor("#0047FF"); 2 -> Color.GREEN; else -> Color.parseColor("#00FF00") })
        // If user picked screenType presets but didn't change color explicitly in old projects, respect screenType
        if (screenType == 0 && p(fx, "keyColor") == null) keyColor = Color.parseColor("#00B140")
        if (screenType == 1 && p(fx, "keyColor") == null) keyColor = Color.parseColor("#0047FF")

        val key2 = pc(fx, "keyColor2", keyColor)
        val key3 = pc(fx, "keyColor3", keyColor)
        val useSample2 = p(fx, "useSample2")?.boolValue ?: false
        val useSample3 = p(fx, "useSample3")?.boolValue ?: false

        val similarity = apf("similarity", pf(fx, "tolerance", 40f)).coerceIn(0f, 100f)
        val smoothness = apf("smoothness", pf(fx, "softness", 10f)).coerceIn(0f, 100f)
        val screenBalance = apf("screenBalance", 50f).coerceIn(0f, 100f) / 100f
        val screenGain = apf("screenGain", 100f).coerceIn(0f, 200f) / 100f
        val clipBlack = apf("clipBlack", 5f).coerceIn(0f, 100f) / 100f
        val clipWhite = apf("clipWhite", 80f).coerceIn(0f, 100f) / 100f
        val matteContrast = apf("matteContrast", 0f).coerceIn(-100f, 100f)
        val matteFeather = apf("matteFeather", 0f).coerceIn(0f, 50f)
        val edgeThin = apf("edgeThin", 0f).coerceIn(-20f, 20f)
        val edgeSoftness = apf("edgeSoftness", 0f).coerceIn(0f, 30f)
        val spillSuppression = apf("spillSuppression", 50f).coerceIn(0f, 100f) / 100f
        val decontaminate = apf("decontaminate", 0f).coerceIn(0f, 100f) / 100f
        val lightWrap = apf("lightWrap", 0f).coerceIn(0f, 100f) / 100f
        val previewMode = pi(fx, "previewMode", 0) // 0 final,1 original,2 alpha,3 screen matte,4 checker,5 split
        val bgType = pi(fx, "bgType", 0) // 0 transparent,1 solid,2 checker,3 blur original
        val bgColor = pc(fx, "bgColor", Color.BLACK)
        val invertMatte = p(fx, "invertMatte")?.boolValue ?: false

        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val alphaMatte = FloatArray(w * h)

        val keys = mutableListOf(keyColor)
        if (useSample2) keys.add(key2)
        if (useSample3) keys.add(key3)

        // similarity controls the cutoff distance; smoothness controls falloff width
        val cutoff = (similarity / 100f) * 1.4f
        val softness = (smoothness / 100f) * 0.8f + 0.001f

        fun keyAlphaForColor(cr: Int, cg: Int, cb: Int, k: Int): Float {
            val kr = Color.red(k) / 255f
            val kg = Color.green(k) / 255f
            val kb = Color.blue(k) / 255f
            val r = cr / 255f; val g = cg / 255f; val b = cb / 255f

            // Color difference in RGB, weighted by screen balance.
            val dr = r - kr
            val dg = g - kg
            val db = b - kb
            val dist = sqrt(dr * dr + dg * dg + db * db)

            // Also use a screen-dominance metric (Keylight-like): for green screen, how much greener than rb.
            val dominant = when (screenType) {
                1 -> b - (r * screenBalance + g * (1f - screenBalance)) // blue screen
                2 -> { // custom: use the max channel of key
                    val kMax = max(kr, max(kg, kb))
                    val cMax = max(r, max(g, b))
                    cMax - ((r + g + b - cMax) / 2f) * (0.5f + (if (kMax > 0.001f) (kMax - (kr+kg+kb-kMax)/2f) else 0f))
                }
                else -> g - (r * (1f - screenBalance) + b * screenBalance) // green screen
            }
            val kDominant = when (screenType) {
                1 -> kb - (kr * screenBalance + kg * (1f - screenBalance))
                2 -> {
                    val kMax = max(kr, max(kg, kb))
                    kMax - ((kr + kg + kb - kMax) / 2f)
                }
                else -> kg - (kr * (1f - screenBalance) + kb * screenBalance)
            }

            // Combine: close to key color + strong dominant channel => keyed out
            val domDiff = (kDominant - dominant)
            val metric = (dist * 0.75f + domDiff.coerceAtLeast(0f) * 0.9f) * screenGain

            return when {
                metric < cutoff -> 0f
                metric < cutoff + softness -> ((metric - cutoff) / softness).coerceIn(0f, 1f)
                else -> 1f
            }
        }

        // Pass 1: build matte + spill suppression
        for (i in pixels.indices) {
            val c = pixels[i]
            val cr = Color.red(c); val cg = Color.green(c); val cb = Color.blue(c)
            var a = 1f
            for (k in keys) {
                a = min(a, keyAlphaForColor(cr, cg, cb, k))
            }
            if (invertMatte) a = 1f - a
            alphaMatte[i] = a

            // spill suppression (despill)
            var rr = cr.toFloat(); var gg = cg.toFloat(); var bb = cb.toFloat()
            if (spillSuppression > 0f) {
                when (screenType) {
                    1 -> { // blue screen: reduce blue spill
                        val limit = (rr + gg) / 2f
                        if (bb > limit) bb = limit + (bb - limit) * (1f - spillSuppression)
                    }
                    else -> { // green/custom(default greenish)
                        val limit = (rr * screenBalance + bb * (1f - screenBalance))
                        if (gg > limit) gg = limit + (gg - limit) * (1f - spillSuppression)
                    }
                }
            }

            // edge decontamination: pull edge pixels toward neutral/despilled color
            if (decontaminate > 0f && a > 0.01f && a < 0.99f) {
                val edgeFactor = (1f - abs(a - 0.5f) * 2f) * decontaminate
                when (screenType) {
                    1 -> { val limit = (rr + gg) / 2f; if (bb > limit) bb = bb - (bb - limit) * edgeFactor }
                    else -> { val limit = (rr + bb) / 2f; if (gg > limit) gg = gg - (gg - limit) * edgeFactor }
                }
            }

            val origA = Color.alpha(c)
            out[i] = Color.argb(origA, rr.toInt().coerceIn(0,255), gg.toInt().coerceIn(0,255), bb.toInt().coerceIn(0,255))
        }

        // Pass 2: matte refinement (clip black/white, contrast)
        val clipW = max(clipWhite, clipBlack + 0.001f)
        for (i in alphaMatte.indices) {
            var a = alphaMatte[i]
            // clip
            a = ((a - clipBlack) / (clipW - clipBlack)).coerceIn(0f, 1f)
            // contrast around 0.5
            if (abs(matteContrast) > 0.001f) {
                val c = 1f + matteContrast / 100f
                a = ((a - 0.5f) * c + 0.5f).coerceIn(0f, 1f)
            }
            alphaMatte[i] = a
        }

        // Edge thin/choke (simple morphological erode/dilate on matte)
        if (abs(edgeThin) >= 0.5f) {
            val radius = abs(edgeThin).toInt().coerceIn(1, 10)
            val erode = edgeThin > 0f
            val tmp = alphaMatte.copyOf()
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var v = tmp[y * w + x]
                    var j = -radius
                    while (j <= radius) {
                        val nx = (x + j).coerceIn(0, w - 1)
                        val ny = (y + j).coerceIn(0, h - 1)
                        val s1 = tmp[y * w + nx]
                        val s2 = tmp[ny * w + x]
                        v = if (erode) min(v, min(s1, s2)) else max(v, max(s1, s2))
                        j += 2
                    }
                    alphaMatte[y * w + x] = v
                }
            }
        }

        // Matte feather / edge softness via box blur on alpha
        val featherRadius = ((matteFeather + edgeSoftness) / 4f).toInt().coerceIn(0, 12)
        if (featherRadius > 0) {
            val blurred = boxBlurFloat(alphaMatte, w, h, featherRadius)
            for (i in alphaMatte.indices) alphaMatte[i] = blurred[i]
        }

        // Compose background
        val bgPixels: IntArray? = when (bgType) {
            1 -> IntArray(w * h) { bgColor } // solid
            2 -> IntArray(w * h) { i -> // checkerboard
                val x = i % w; val y = i / w
                val size = 24
                val light = ((x / size) + (y / size)) % 2 == 0
                if (light) Color.argb(255, 190, 190, 190) else Color.argb(255, 130, 130, 130)
            }
            3 -> { // blurred original
                val blurred = gaussianBlur(src, 18f)
                val arr = IntArray(w * h)
                blurred.getPixels(arr, 0, w, 0, 0, w, h)
                arr
            }
            else -> null // transparent / composite (use original as bg for some preview modes)
        }

        // Build final output
        val result = IntArray(w * h)
        val splitX = w / 2
        for (i in out.indices) {
            val x = i % w
            val a = alphaMatte[i].coerceIn(0f, 1f)
            val fg = out[i]
            val fgA = (Color.alpha(fg) * a).toInt().coerceIn(0, 255)
            val fr = Color.red(fg); val fgC = Color.green(fg); val fb = Color.blue(fg)

            val finalPixel = when (bgType) {
                1, 2, 3 -> {
                    val bg = bgPixels!![i]
                    blendOver(Color.argb(fgA, fr, fgC, fb), bg)
                }
                else -> Color.argb(fgA, fr, fgC, fb) // transparent
            }

            val checker = run {
                val y = i / w; val size = 24
                val light = ((x / size) + (y / size)) % 2 == 0
                if (light) Color.argb(255, 190, 190, 190) else Color.argb(255, 130, 130, 130)
            }

            val screenMatte = run {
                // show where key is being removed
                val m = (a * 255).toInt().coerceIn(0,255)
                Color.argb(255, m, m, m)
            }

            val alphaView = run {
                val m = (a * 255).toInt().coerceIn(0,255)
                Color.argb(255, m, m, m)
            }

            result[i] = when (previewMode) {
                1 -> pixels[i] // original
                2 -> alphaView // alpha matte
                3 -> screenMatte // screen matte
                4 -> blendOver(Color.argb(fgA, fr, fgC, fb), checker) // checkerboard
                5 -> if (x < splitX) pixels[i] else finalPixel // split before/after
                else -> finalPixel // final composite
            }

            // light wrap: mix a bit of background into semi-transparent edges
            if (lightWrap > 0f && a > 0.05f && a < 0.95f && previewMode != 1 && previewMode != 2 && previewMode != 3) {
                val bg = when (bgType) { 1,2,3 -> bgPixels!![i]; 4 -> checker; else -> checker }
                val wrapAmt = (1f - abs(a - 0.5f) * 2f) * lightWrap * 0.5f
                result[i] = blendColors(result[i], bg, wrapAmt)
            }
        }

        return Bitmap.createBitmap(result, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun boxBlurFloat(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        if (radius <= 0) return src.copyOf()
        val tmp = FloatArray(src.size)
        val dst = FloatArray(src.size)
        val div = radius * 2 + 1
        // horizontal
        for (y in 0 until h) {
            var sum = 0f
            for (kx in -radius..radius) sum += src[y * w + kx.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[y * w + x] = sum / div
                val addX = (x + radius + 1).coerceIn(0, w - 1)
                val subX = (x - radius).coerceIn(0, w - 1)
                sum += src[y * w + addX] - src[y * w + subX]
            }
        }
        // vertical
        for (x in 0 until w) {
            var sum = 0f
            for (ky in -radius..radius) sum += tmp[ky.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = sum / div
                val addY = (y + radius + 1).coerceIn(0, h - 1)
                val subY = (y - radius).coerceIn(0, h - 1)
                sum += tmp[addY * w + x] - tmp[subY * w + x]
            }
        }
        return dst
    }

    private fun blendOver(fg: Int, bg: Int): Int {
        val fa = Color.alpha(fg) / 255f
        val ba = Color.alpha(bg) / 255f
        val outA = fa + ba * (1f - fa)
        if (outA <= 0f) return Color.TRANSPARENT
        val r = ((Color.red(fg) * fa + Color.red(bg) * ba * (1f - fa)) / outA).toInt().coerceIn(0, 255)
        val g = ((Color.green(fg) * fa + Color.green(bg) * ba * (1f - fa)) / outA).toInt().coerceIn(0, 255)
        val b = ((Color.blue(fg) * fa + Color.blue(bg) * ba * (1f - fa)) / outA).toInt().coerceIn(0, 255)
        return Color.argb((outA * 255).toInt().coerceIn(0, 255), r, g, b)
    }

    private fun blendColors(a: Int, b: Int, t: Float): Int {
        val tt = t.coerceIn(0f, 1f)
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * tt).toInt().coerceIn(0,255)
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * tt).toInt().coerceIn(0,255)
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * tt).toInt().coerceIn(0,255)
        val al = (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * tt).toInt().coerceIn(0,255)
        return Color.argb(al, r, g, bl)
    }

    private fun lumaKey(src: Bitmap, threshold: Float, feather: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val thr = threshold / 100f * 255f
        val soft = feather / 100f * 255f
        for (i in pixels.indices) {
            val c = pixels[i]
            val luma = 0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)
            val alpha = when {
                luma < thr - soft -> 0
                luma > thr + soft -> Color.alpha(c)
                else -> (((luma - (thr - soft)) / (2f * soft)) * 255f).toInt().coerceIn(0, 255)
            }
            pixels[i] = Color.argb(min(Color.alpha(c), alpha), Color.red(c), Color.green(c), Color.blue(c))
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun colorCorrection(src: Bitmap, brightness: Float, contrast: Float, saturation: Float): Bitmap {
        val cm = ColorMatrix()
        // saturation
        val sat = 1f + saturation / 100f
        val satMat = ColorMatrix()
        satMat.setSaturation(sat.coerceIn(0f, 3f))
        cm.postConcat(satMat)
        // brightness/contrast
        val b = brightness * 2.55f
        val c = 1f + contrast / 100f
        val t = (-0.5f * c + 0.5f) * 255f + b
        val bc = ColorMatrix(floatArrayOf(
            c,0f,0f,0f,t,
            0f,c,0f,0f,t,
            0f,0f,c,0f,t,
            0f,0f,0f,1f,0f
        ))
        cm.postConcat(bc)
        return applyColorMatrix(src, cm)
    }

    private fun exposure(src: Bitmap, exposure: Float): Bitmap {
        val factor = 2f.pow(exposure)
        val cm = ColorMatrix(floatArrayOf(
            factor,0f,0f,0f,0f,
            0f,factor,0f,0f,0f,
            0f,0f,factor,0f,0f,
            0f,0f,0f,1f,0f
        ))
        return applyColorMatrix(src, cm)
    }

    private fun curves(src: Bitmap, gamma: Float, lift: Float, gain: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val g = gamma.coerceIn(0.1f, 3f)
        val l = lift * 2.55f
        val gn = 1f + gain / 100f
        for (i in pixels.indices) {
            val c = pixels[i]
            fun map(v: Int): Int {
                var f = v / 255f
                f = f.pow(1f / g)
                f = f * gn + l / 255f
                return (f * 255f).toInt().coerceIn(0, 255)
            }
            pixels[i] = Color.argb(Color.alpha(c), map(Color.red(c)), map(Color.green(c)), map(Color.blue(c)))
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun levels(src: Bitmap, inBlack: Float, inWhite: Float, gamma: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val ib = inBlack.coerceIn(0f, 254f)
        val iw = inWhite.coerceIn(ib + 1f, 255f)
        val g = gamma.coerceIn(0.1f, 3f)
        for (i in pixels.indices) {
            val c = pixels[i]
            fun map(v: Int): Int {
                var f = ((v - ib) / (iw - ib)).coerceIn(0f, 1f)
                f = f.pow(1f / g)
                return (f * 255f).toInt().coerceIn(0, 255)
            }
            pixels[i] = Color.argb(Color.alpha(c), map(Color.red(c)), map(Color.green(c)), map(Color.blue(c)))
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun hueSaturation(src: Bitmap, hue: Float, saturation: Float, lightness: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val hueShift = hue
        val satMul = 1f + saturation / 100f
        val lightAdd = lightness / 100f
        val hsv = FloatArray(3)
        for (i in pixels.indices) {
            val c = pixels[i]
            Color.colorToHSV(c, hsv)
            hsv[0] = (hsv[0] + hueShift + 360f) % 360f
            hsv[1] = (hsv[1] * satMul).coerceIn(0f, 1f)
            hsv[2] = (hsv[2] + lightAdd).coerceIn(0f, 1f)
            pixels[i] = Color.HSVToColor(Color.alpha(c), hsv)
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun lumetri(src: Bitmap, fx: EffectInstance): Bitmap {
        var out = src
        val exposureVal = pf(fx, "exposure", 0f)
        if (abs(exposureVal) > 0.001f) out = exposure(out, exposureVal)
        val contrast = pf(fx, "contrast", 0f)
        val sat = pf(fx, "saturation", 100f) - 100f
        if (abs(contrast) > 0.001f || abs(sat) > 0.001f) out = colorCorrection(out, 0f, contrast, sat)
        val highlights = pf(fx, "highlights", 0f)
        val shadows = pf(fx, "shadows", 0f)
        val whites = pf(fx, "whites", 0f)
        val blacks = pf(fx, "blacks", 0f)
        if (abs(highlights) > 0.001f || abs(shadows) > 0.001f || abs(whites) > 0.001f || abs(blacks) > 0.001f) {
            out = tonalAdjust(out, highlights, shadows, whites, blacks)
        }
        val temp = pf(fx, "temperature", 0f)
        val tint = pf(fx, "tint", 0f)
        if (abs(temp) > 0.001f || abs(tint) > 0.001f) out = temperatureTint(out, temp, tint)
        return out
    }

    private fun tonalAdjust(src: Bitmap, highlights: Float, shadows: Float, whites: Float, blacks: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val hAdj = highlights * 2.55f / 2f
        val sAdj = shadows * 2.55f / 2f
        val wAdj = whites * 2.55f / 2f
        val bAdj = blacks * 2.55f / 2f
        for (i in pixels.indices) {
            val c = pixels[i]
            fun map(v: Int): Int {
                val f = v / 255f
                var out = v.toFloat()
                out += sAdj * (1f - f) // shadows affect darks more
                out += hAdj * f // highlights affect brights more
                out += wAdj * f * f
                out += bAdj * (1f - f) * (1f - f)
                return out.toInt().coerceIn(0, 255)
            }
            pixels[i] = Color.argb(Color.alpha(c), map(Color.red(c)), map(Color.green(c)), map(Color.blue(c)))
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun temperatureTint(src: Bitmap, temp: Float, tint: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val t = temp * 0.6f
        val g = tint * 0.6f
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (Color.red(c) + t).toInt().coerceIn(0, 255)
            val gg = (Color.green(c) + g).toInt().coerceIn(0, 255)
            val b = (Color.blue(c) - t).toInt().coerceIn(0, 255)
            pixels[i] = Color.argb(Color.alpha(c), r, gg, b)
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun transformEffect(src: Bitmap, x: Float, y: Float, scale: Float, rotation: Float, opacity: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = (opacity.coerceIn(0f, 100f) / 100f * 255).toInt() }
        val m = Matrix()
        m.postScale(scale / 100f, scale / 100f, src.width / 2f, src.height / 2f)
        m.postRotate(rotation, src.width / 2f, src.height / 2f)
        m.postTranslate(x, y)
        c.drawBitmap(src, m, p)
        return out
    }

    private fun invert(src: Bitmap, amount: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val a = amount.coerceIn(0f, 100f) / 100f
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (Color.red(c) * (1 - a) + (255 - Color.red(c)) * a).toInt().coerceIn(0, 255)
            val g = (Color.green(c) * (1 - a) + (255 - Color.green(c)) * a).toInt().coerceIn(0, 255)
            val b = (Color.blue(c) * (1 - a) + (255 - Color.blue(c)) * a).toInt().coerceIn(0, 255)
            pixels[i] = Color.argb(Color.alpha(c), r, g, b)
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun tritone(src: Bitmap, highlights: Int, midtones: Int, shadows: Int, blend: Float): Bitmap {
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val a = blend.coerceIn(0f, 100f) / 100f
        for (i in pixels.indices) {
            val c = pixels[i]
            val luma = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
            val r: Int; val g: Int; val b: Int
            if (luma < 0.5f) {
                val t = luma / 0.5f
                r = lerpColor(Color.red(shadows), Color.red(midtones), t)
                g = lerpColor(Color.green(shadows), Color.green(midtones), t)
                b = lerpColor(Color.blue(shadows), Color.blue(midtones), t)
            } else {
                val t = (luma - 0.5f) / 0.5f
                r = lerpColor(Color.red(midtones), Color.red(highlights), t)
                g = lerpColor(Color.green(midtones), Color.green(highlights), t)
                b = lerpColor(Color.blue(midtones), Color.blue(highlights), t)
            }
            val nr = (Color.red(c) * (1 - a) + r * a).toInt().coerceIn(0, 255)
            val ng = (Color.green(c) * (1 - a) + g * a).toInt().coerceIn(0, 255)
            val nb = (Color.blue(c) * (1 - a) + b * a).toInt().coerceIn(0, 255)
            pixels[i] = Color.argb(Color.alpha(c), nr, ng, nb)
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun lerpColor(a: Int, b: Int, t: Float): Int = (a + (b - a) * t.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)

    private fun applyColorMatrix(src: Bitmap, cm: ColorMatrix): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }
        c.drawBitmap(src, 0f, 0f, p)
        return out
    }
}
