package com.aftereffects.mobilestudio.engine

import com.aftereffects.mobilestudio.model.*
import kotlin.math.*

object KeyframeEngine {

    fun evaluate(track: PropertyTrack, timeMs: Long, defaultValue: Float): Float {
        val keys = track.sorted()
        if (keys.isEmpty()) return defaultValue
        if (keys.size == 1) return applyExpression(track, timeMs, keys[0].value)

        if (timeMs <= keys.first().timeMs) return applyExpression(track, timeMs, keys.first().value)
        if (timeMs >= keys.last().timeMs) return applyExpression(track, timeMs, handleLoopOut(track, timeMs, keys, keys.last().value))

        // find segment
        var i = 0
        while (i < keys.size - 1 && keys[i + 1].timeMs < timeMs) i++
        val k0 = keys[i]
        val k1 = keys[i + 1]
        val span = (k1.timeMs - k0.timeMs).coerceAtLeast(1).toFloat()
        val t = ((timeMs - k0.timeMs).toFloat() / span).coerceIn(0f, 1f)
        val eased = ease(t, k0, k1)
        val v = lerp(k0.value, k1.value, eased)
        return applyExpression(track, timeMs, v)
    }

    fun evaluate2D(trackX: PropertyTrack?, trackY: PropertyTrack?, timeMs: Long, defX: Float, defY: Float): Pair<Float, Float> {
        val x = if (trackX != null && trackX.hasKeyframes()) evaluate(trackX, timeMs, defX) else defX
        val y = if (trackY != null && trackY.hasKeyframes()) evaluate(trackY, timeMs, defY) else defY
        return Pair(x, y)
    }

    fun getValue(layer: Layer, type: PropertyType, timeMs: Long, defaultValue: Float): Float {
        val track = getTrack(layer, type) ?: return defaultValue
        return evaluate(track, timeMs, defaultValue)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun ease(t: Float, k0: Keyframe, k1: Keyframe): Float {
        return when (k1.easing) {
            EasingType.LINEAR -> t
            EasingType.EASE_IN -> t * t * (3f - 2f * t) * 0.8f + t * t * 0.2f // smooth-ish in
            EasingType.EASE_OUT -> {
                val u = 1f - t
                1f - u * u
            }
            EasingType.EASE_IN_OUT -> t * t * (3f - 2f * t) // smoothstep
            EasingType.HOLD -> if (t >= 1f) 1f else 0f
            EasingType.CUSTOM_BEZIER -> cubicBezierEase(t, k0.outTangentX, k0.outTangentY, 1f - k1.inTangentX, 1f - k1.inTangentY)
        }
    }

    private fun cubicBezierEase(t: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        // Solve for y given t as x via Newton-Raphson on cubic bezier
        val cx = 3f * x1
        val bx = 3f * (x2 - x1) - cx
        val ax = 1f - cx - bx
        val cy = 3f * y1
        val by = 3f * (y2 - y1) - cy
        val ay = 1f - cy - by

        var u = t
        for (i in 0..5) {
            val x = ((ax * u + bx) * u + cx) * u - t
            val dx = (3f * ax * u + 2f * bx) * u + cx
            if (abs(dx) < 1e-5f) break
            u -= x / dx
            u = u.coerceIn(0f, 1f)
        }
        return ((ay * u + by) * u + cy) * u
    }

    private fun handleLoopOut(track: PropertyTrack, timeMs: Long, keys: List<Keyframe>, fallback: Float): Float {
        val expr = track.expression?.trim()?.lowercase() ?: return fallback
        if (!expr.contains("loopout")) return fallback
        if (keys.size < 2) return fallback
        val first = keys.first().timeMs
        val last = keys.last().timeMs
        val span = (last - first).coerceAtLeast(1)
        if (timeMs <= last) return fallback
        val offset = ((timeMs - first) % span)
        val loopTime = first + offset
        // evaluate without expression to avoid recursion
        val saved = track.expression
        track.expression = null
        val v = evaluate(track, loopTime, fallback)
        track.expression = saved
        return v
    }

    private fun applyExpression(track: PropertyTrack, timeMs: Long, baseValue: Float): Float {
        val expr = track.expression?.trim() ?: return baseValue
        if (expr.isEmpty()) return baseValue
        return try {
            ExpressionEngine.evaluate(expr, timeMs, baseValue, track)
        } catch (_: Throwable) {
            baseValue
        }
    }

    fun getTrack(layer: Layer, type: PropertyType, effectId: String? = null, paramName: String? = null): PropertyTrack? {
        return layer.tracks.find {
            it.propertyType == type && it.effectId == effectId && it.paramName == paramName
        }
    }

    fun getOrCreateTrack(layer: Layer, type: PropertyType, effectId: String? = null, paramName: String? = null): PropertyTrack {
        val existing = getTrack(layer, type, effectId, paramName)
        if (existing != null) return existing
        val t = PropertyTrack(propertyType = type, effectId = effectId, paramName = paramName)
        layer.tracks.add(t)
        return t
    }

    fun addKeyframe(layer: Layer, type: PropertyType, timeMs: Long, value: Float, easing: EasingType = EasingType.EASE_IN_OUT) {
        val track = getOrCreateTrack(layer, type)
        val existing = track.keyframes.find { it.timeMs == timeMs }
        if (existing != null) {
            existing.value = value
            existing.easing = easing
        } else {
            track.keyframes.add(Keyframe(timeMs = timeMs, value = value, easing = easing))
        }
    }

    fun removeKeyframe(track: PropertyTrack, timeMs: Long) {
        track.keyframes.removeAll { it.timeMs == timeMs }
    }

    fun hasKeyframes(layer: Layer, type: PropertyType): Boolean {
        return getTrack(layer, type)?.hasKeyframes() == true
    }

    fun evaluateTransform(layer: Layer, timeMs: Long): Transform {
        val t = layer.transform.copy()
        t.positionX = getTrack(layer, PropertyType.POSITION_X)?.let { evaluate(it, timeMs, t.positionX) } ?: t.positionX
        t.positionY = getTrack(layer, PropertyType.POSITION_Y)?.let { evaluate(it, timeMs, t.positionY) } ?: t.positionY
        t.positionZ = getTrack(layer, PropertyType.POSITION_Z)?.let { evaluate(it, timeMs, t.positionZ) } ?: t.positionZ
        t.scaleX = getTrack(layer, PropertyType.SCALE_X)?.let { evaluate(it, timeMs, t.scaleX) } ?: t.scaleX
        t.scaleY = getTrack(layer, PropertyType.SCALE_Y)?.let { evaluate(it, timeMs, t.scaleY) } ?: t.scaleY
        t.scaleZ = getTrack(layer, PropertyType.SCALE_Z)?.let { evaluate(it, timeMs, t.scaleZ) } ?: t.scaleZ
        t.rotation = getTrack(layer, PropertyType.ROTATION)?.let { evaluate(it, timeMs, t.rotation) } ?: t.rotation
        t.rotationX = getTrack(layer, PropertyType.ROTATION_X)?.let { evaluate(it, timeMs, t.rotationX) } ?: t.rotationX
        t.rotationY = getTrack(layer, PropertyType.ROTATION_Y)?.let { evaluate(it, timeMs, t.rotationY) } ?: t.rotationY
        t.rotationZ = getTrack(layer, PropertyType.ROTATION_Z)?.let { evaluate(it, timeMs, t.rotationZ) } ?: t.rotationZ
        t.opacity = getTrack(layer, PropertyType.OPACITY)?.let { evaluate(it, timeMs, t.opacity) } ?: t.opacity
        t.anchorX = getTrack(layer, PropertyType.ANCHOR_X)?.let { evaluate(it, timeMs, t.anchorX) } ?: t.anchorX
        t.anchorY = getTrack(layer, PropertyType.ANCHOR_Y)?.let { evaluate(it, timeMs, t.anchorY) } ?: t.anchorY
        return t
    }
}
