package com.aftereffects.mobilestudio.engine

import com.aftereffects.mobilestudio.model.PropertyTrack
import kotlin.math.*
import kotlin.random.Random

/**
 * Small expression evaluator for layer property expressions.
 * Supports: time, value, numeric literals, + - * / % ^, parentheses,
 * sin/cos/tan/abs/sqrt/floor/ceil/min/max/pow/clamp/linear,
 * wiggle(freq, amp), loopOut() (handled upstream), random(), PI.
 */
object ExpressionEngine {

    fun evaluate(expr: String, timeMs: Long, baseValue: Float, track: PropertyTrack): Float {
        val e = expr.trim()
        if (e.isEmpty()) return baseValue
        // handle common bare calls
        if (e.equals("loopout()", ignoreCase = true) || e.equals("loopOut()", ignoreCase = true)) return baseValue
        val parser = Parser(e, timeMs / 1000f, baseValue, track)
        return parser.parse()
    }

    private class Parser(
        private val src: String,
        private val time: Float,
        private val value: Float,
        private val track: PropertyTrack
    ) {
        private var pos = 0

        fun parse(): Float {
            val r = expr()
            skipWs()
            return r
        }

        private fun expr(): Float = addSub()

        private fun addSub(): Float {
            var left = mulDiv()
            while (true) {
                skipWs()
                when (peek()) {
                    '+' -> { pos++; left += mulDiv() }
                    '-' -> { pos++; left -= mulDiv() }
                    else -> return left
                }
            }
        }

        private fun mulDiv(): Float {
            var left = unary()
            while (true) {
                skipWs()
                when (peek()) {
                    '*' -> { pos++; left *= unary() }
                    '/' -> { pos++; val d = unary(); left = if (abs(d) < 1e-7f) left else left / d }
                    '%' -> { pos++; val d = unary(); left = if (abs(d) < 1e-7f) 0f else left % d }
                    '^' -> { pos++; left = left.pow(unary()) }
                    else -> return left
                }
            }
        }

        private fun unary(): Float {
            skipWs()
            return when (peek()) {
                '-' -> { pos++; -unary() }
                '+' -> { pos++; unary() }
                else -> primary()
            }
        }

        private fun primary(): Float {
            skipWs()
            val c = peek()
            if (c == '(') {
                pos++
                val v = expr()
                skipWs()
                if (peek() == ')') pos++
                return v
            }
            if (c.isDigit() || c == '.') return number()
            if (c.isLetter() || c == '_') return identOrFunc()
            return value
        }

        private fun number(): Float {
            skipWs()
            val start = pos
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            return src.substring(start, pos).toFloatOrNull() ?: 0f
        }

        private fun identOrFunc(): Float {
            val start = pos
            while (pos < src.length && (src[pos].isLetterOrDigit() || src[pos] == '_' || src[pos] == '.')) pos++
            val name = src.substring(start, pos)
            skipWs()
            if (peek() == '(') {
                pos++ // (
                val args = mutableListOf<Float>()
                skipWs()
                if (peek() != ')') {
                    args.add(expr())
                    while (true) {
                        skipWs()
                        if (peek() == ',') { pos++; args.add(expr()) } else break
                    }
                }
                skipWs()
                if (peek() == ')') pos++
                return callFunc(name, args)
            }
            return when (name.lowercase()) {
                "time" -> time
                "t" -> time
                "value" -> value
                "pi" -> PI.toFloat()
                "e" -> E.toFloat()
                "index" -> 1f
                else -> value
            }
        }

        private fun callFunc(name: String, args: List<Float>): Float {
            val a0 = args.getOrElse(0) { 0f }
            val a1 = args.getOrElse(1) { 0f }
            val a2 = args.getOrElse(2) { 0f }
            val a3 = args.getOrElse(3) { 0f }
            val a4 = args.getOrElse(4) { 0f }
            return when (name.lowercase()) {
                "sin" -> sin(a0)
                "cos" -> cos(a0)
                "tan" -> tan(a0)
                "abs" -> abs(a0)
                "sqrt" -> sqrt(abs(a0))
                "floor" -> floor(a0)
                "ceil" -> ceil(a0)
                "round" -> round(a0)
                "min" -> min(a0, a1)
                "max" -> max(a0, a1)
                "pow" -> a0.pow(a1)
                "exp" -> exp(a0)
                "log", "ln" -> if (a0 > 0f) ln(a0) else 0f
                "clamp" -> a0.coerceIn(a1, a2)
                "linear" -> linear(a0, a1, a2, a3, a4)
                "ease" -> smoothStep(a0, a1, a2, a3, a4)
                "easein" -> { val t = norm(a0, a1, a2); a3 + (a4 - a3) * t * t }
                "easeout" -> { val t = norm(a0, a1, a2); val u = 1f - t; a3 + (a4 - a3) * (1f - u * u) }
                "wiggle" -> wiggle(a0, a1)
                "random" -> if (args.size >= 2) a0 + Random.nextFloat() * (a1 - a0) else Random.nextFloat() * a0
                "noise" -> noise1d(a0) * a1
                "loopout", "loopin" -> value
                "degreesToRadians", "radians_to_degrees", "deg2rad" -> (a0 * PI / 180.0).toFloat()
                "radiansToDegrees", "rad2deg" -> (a0 * 180.0 / PI).toFloat()
                "if", "iif" -> if (a0 != 0f) a1 else a2
                else -> value
            }
        }

        private fun norm(t: Float, tMin: Float, tMax: Float): Float {
            if (abs(tMax - tMin) < 1e-6f) return 0f
            return ((t - tMin) / (tMax - tMin)).coerceIn(0f, 1f)
        }

        private fun linear(t: Float, tMin: Float, tMax: Float, vMin: Float, vMax: Float): Float {
            val n = norm(t, tMin, tMax)
            return vMin + (vMax - vMin) * n
        }

        private fun smoothStep(t: Float, tMin: Float, tMax: Float, vMin: Float, vMax: Float): Float {
            val n = norm(t, tMin, tMax)
            val s = n * n * (3f - 2f * n)
            return vMin + (vMax - vMin) * s
        }

        private fun wiggle(freq: Float, amp: Float): Float {
            // Deterministic-ish wiggle based on time and track id hash
            val seed = track.id.hashCode()
            val f = if (freq <= 0f) 1f else freq
            val period = 1f / f
            val idx = floor(time / period).toInt()
            val frac = (time / period) - idx
            val s = frac * frac * (3f - 2f * frac)
            val r1 = pseudoRandom(seed, idx)
            val r2 = pseudoRandom(seed, idx + 1)
            val n = r1 + (r2 - r1) * s // -1..1 range
            return value + n * amp
        }

        private fun pseudoRandom(seed: Int, index: Int): Float {
            var x = seed xor (index * 1103515245 + 12345)
            x = (x shl 13) xor x
            val t = (x * (x * x * 15731 + 789221) + 1376312589)
            return ((t and 0x7fffffff) / 1073741824.0f) - 1f // -1..1
        }

        private fun noise1d(x: Float): Float {
            val i = floor(x).toInt()
            val f = x - i
            val s = f * f * (3f - 2f * f)
            val a = pseudoRandom(42, i)
            val b = pseudoRandom(42, i + 1)
            return a + (b - a) * s
        }

        private fun skipWs() { while (pos < src.length && src[pos].isWhitespace()) pos++ }
        private fun peek(): Char = if (pos < src.length) src[pos] else '\u0000'
    }
}
