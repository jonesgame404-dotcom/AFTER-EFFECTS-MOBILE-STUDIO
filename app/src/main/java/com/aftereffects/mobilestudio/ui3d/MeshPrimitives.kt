package com.aftereffects.mobilestudio.ui3d

import android.graphics.PathMeasure
import android.graphics.RectF
import android.text.TextPaint
import android.text.Layout
import android.text.StaticLayout
import android.text.SpannableString
import android.graphics.Paint
import kotlin.math.*

/** Procedural mesh builders: primitives, extruded 2D shapes, 3D text, spline tubes. */
object MeshPrimitives {

    private fun builder() = EditableMesh()

    fun cube(sx: Float = 1f, sy: Float = 1f, sz: Float = 1f): EditableMesh {
        val m = builder()
        val x = sx / 2; val y = sy / 2; val z = sz / 2
        val v = arrayOf(
            m.let { it.px.add(-x); it.py.add(-y); it.pz.add(-z); it.uvU.add(0f); it.uvV.add(0f); it.px.size - 1 },
            m.let { it.px.add(x); it.py.add(-y); it.pz.add(-z); it.uvU.add(1f); it.uvV.add(0f); it.px.size - 1 },
            m.let { it.px.add(x); it.py.add(y); it.pz.add(-z); it.uvU.add(1f); it.uvV.add(1f); it.px.size - 1 },
            m.let { it.px.add(-x); it.py.add(y); it.pz.add(-z); it.uvU.add(0f); it.uvV.add(1f); it.px.size - 1 },
            m.let { it.px.add(-x); it.py.add(-y); it.pz.add(z); it.uvU.add(0f); it.uvV.add(0f); it.px.size - 1 },
            m.let { it.px.add(x); it.py.add(-y); it.pz.add(z); it.uvU.add(1f); it.uvV.add(0f); it.px.size - 1 },
            m.let { it.px.add(x); it.py.add(y); it.pz.add(z); it.uvU.add(1f); it.uvV.add(1f); it.px.size - 1 },
            m.let { it.px.add(-x); it.py.add(y); it.pz.add(z); it.uvU.add(0f); it.uvV.add(1f); it.px.size - 1 }
        )
        val q = arrayOf(
            intArrayOf(0, 1, 2, 3), intArrayOf(5, 4, 7, 6), intArrayOf(4, 0, 3, 7),
            intArrayOf(1, 5, 6, 2), intArrayOf(3, 2, 6, 7), intArrayOf(4, 5, 1, 0)
        )
        for (f in q) {
            m.faces.addAll(listOf(v[f[0]], v[f[1]], v[f[2]]))
            m.faces.addAll(listOf(v[f[0]], v[f[2]], v[f[3]]))
        }
        return m
    }

    fun sphere(r: Float = 0.5f, seg: Int = 16, rings: Int = 12): EditableMesh {
        val m = builder()
        val grid = Array(rings + 1) { IntArray(seg + 1) }
        for (iy in 0..rings) {
            val phi = PI * iy / rings
            for (ix in 0..seg) {
                val theta = 2.0 * PI * ix / seg
                val x = (r * sin(phi) * cos(theta)).toFloat()
                val y = (r * cos(phi)).toFloat()
                val z = (r * sin(phi) * sin(theta)).toFloat()
                m.px.add(x); m.py.add(y); m.pz.add(z)
                m.uvU.add(ix.toFloat() / seg); m.uvV.add(iy.toFloat() / rings)
                grid[iy][ix] = m.px.size - 1
            }
        }
        for (iy in 0 until rings) for (ix in 0 until seg) {
            val a = grid[iy][ix]; val b = grid[iy + 1][ix]; val c = grid[iy + 1][ix + 1]; val d = grid[iy][ix + 1]
            if (iy != 0) m.faces.addAll(listOf(a, b, d))
            if (iy != rings - 1) m.faces.addAll(listOf(b, c, d))
        }
        return m
    }

    fun cylinder(r: Float = 0.5f, h: Float = 1f, seg: Int = 20): EditableMesh {
        val m = builder()
        val top = ArrayList<Int>(); val bot = ArrayList<Int>()
        for (i in 0..seg) {
            val a = 2.0 * PI * i / seg
            val x = (r * cos(a)).toFloat(); val z = (r * sin(a)).toFloat()
            m.px.add(x); m.py.add(-h / 2); m.pz.add(z); m.uvU.add(i.toFloat() / seg); m.uvV.add(1f)
            bot.add(m.px.size - 1)
            m.px.add(x); m.py.add(h / 2); m.pz.add(z); m.uvU.add(i.toFloat() / seg); m.uvV.add(0f)
            top.add(m.px.size - 1)
        }
        for (i in 0 until seg) {
            m.faces.addAll(listOf(bot[i], bot[i + 1], top[i + 1]))
            m.faces.addAll(listOf(bot[i], top[i + 1], top[i]))
        }
        val ct = m.let { it.px.add(0f); it.py.add(h / 2); it.pz.add(0f); it.uvU.add(.5f); it.uvV.add(.5f); it.px.size - 1 }
        val cb = m.let { it.px.add(0f); it.py.add(-h / 2); it.pz.add(0f); it.uvU.add(.5f); it.uvV.add(.5f); it.px.size - 1 }
        for (i in 0 until seg) {
            m.faces.addAll(listOf(ct, top[i], top[i + 1]))
            m.faces.addAll(listOf(cb, bot[i + 1], bot[i]))
        }
        return m
    }

    fun cone(r: Float = 0.5f, h: Float = 1f, seg: Int = 20): EditableMesh {
        val m = builder()
        val apex = m.let { it.px.add(0f); it.py.add(h / 2); it.pz.add(0f); it.uvU.add(.5f); it.uvV.add(0f); it.px.size - 1 }
        val ring = ArrayList<Int>()
        for (i in 0..seg) {
            val a = 2.0 * PI * i / seg
            m.px.add((r * cos(a)).toFloat()); m.py.add(-h / 2); m.pz.add((r * sin(a)).toFloat())
            m.uvU.add(i.toFloat() / seg); m.uvV.add(1f)
            ring.add(m.px.size - 1)
        }
        val cb = m.let { it.px.add(0f); it.py.add(-h / 2); it.pz.add(0f); it.uvU.add(.5f); it.uvV.add(.5f); it.px.size - 1 }
        for (i in 0 until seg) {
            m.faces.addAll(listOf(apex, ring[i], ring[i + 1]))
            m.faces.addAll(listOf(cb, ring[i + 1], ring[i]))
        }
        return m
    }

    fun torus(r: Float = 0.6f, tube: Float = 0.22f, seg: Int = 24, sides: Int = 14): EditableMesh {
        val m = builder()
        val grid = Array(seg + 1) { IntArray(sides + 1) }
        for (i in 0..seg) {
            val u = 2.0 * PI * i / seg
            for (j in 0..sides) {
                val v = 2.0 * PI * j / sides
                val x = ((r + tube * cos(v)) * cos(u)).toFloat()
                val y = (tube * sin(v)).toFloat()
                val z = ((r + tube * cos(v)) * sin(u)).toFloat()
                m.px.add(x); m.py.add(y); m.pz.add(z)
                m.uvU.add(i.toFloat() / seg); m.uvV.add(j.toFloat() / sides)
                grid[i][j] = m.px.size - 1
            }
        }
        for (i in 0 until seg) for (j in 0 until sides) {
            m.faces.addAll(listOf(grid[i][j], grid[i + 1][j], grid[i + 1][j + 1]))
            m.faces.addAll(listOf(grid[i][j], grid[i + 1][j + 1], grid[i][j + 1]))
        }
        return m
    }

    fun plane(sx: Float = 1f, sz: Float = 1f): EditableMesh {
        val m = builder()
        val x = sx / 2; val z = sz / 2
        val a = m.let { it.px.add(-x); it.py.add(0f); it.pz.add(-z); it.uvU.add(0f); it.uvV.add(0f); it.px.size - 1 }
        val b = m.let { it.px.add(x); it.py.add(0f); it.pz.add(-z); it.uvU.add(1f); it.uvV.add(0f); it.px.size - 1 }
        val c = m.let { it.px.add(x); it.py.add(0f); it.pz.add(z); it.uvU.add(1f); it.uvV.add(1f); it.px.size - 1 }
        val d = m.let { it.px.add(-x); it.py.add(0f); it.pz.add(z); it.uvU.add(0f); it.uvV.add(1f); it.px.size - 1 }
        m.faces.addAll(listOf(a, b, c)); m.faces.addAll(listOf(a, c, d))
        return m
    }

    /** Upright media plane (XY, facing +Z) — images/videos face the default camera. */
    fun planeXY(sx: Float = 1f, sy: Float = 1f): EditableMesh {
        val m = builder()
        val x = sx / 2; val y = sy / 2
        val a = m.let { it.px.add(-x); it.py.add(-y); it.pz.add(0f); it.uvU.add(0f); it.uvV.add(1f); it.px.size - 1 }
        val b = m.let { it.px.add(x); it.py.add(-y); it.pz.add(0f); it.uvU.add(1f); it.uvV.add(1f); it.px.size - 1 }
        val c = m.let { it.px.add(x); it.py.add(y); it.pz.add(0f); it.uvU.add(1f); it.uvV.add(0f); it.px.size - 1 }
        val d = m.let { it.px.add(-x); it.py.add(y); it.pz.add(0f); it.uvU.add(0f); it.uvV.add(0f); it.px.size - 1 }
        m.faces.addAll(listOf(a, b, c)); m.faces.addAll(listOf(a, c, d))
        return m
    }

    fun disc(r: Float = 0.5f, seg: Int = 28): EditableMesh {
        val m = builder()
        val c = m.let { it.px.add(0f); it.py.add(0f); it.pz.add(0f); it.uvU.add(.5f); it.uvV.add(.5f); it.px.size - 1 }
        val ring = ArrayList<Int>()
        for (i in 0..seg) {
            val a = 2.0 * PI * i / seg
            m.px.add((r * cos(a)).toFloat()); m.py.add(0f); m.pz.add((r * sin(a)).toFloat())
            m.uvU.add(.5f + .5f * cos(a).toFloat()); m.uvV.add(.5f + .5f * sin(a).toFloat())
            ring.add(m.px.size - 1)
        }
        for (i in 0 until seg) m.faces.addAll(listOf(c, ring[i], ring[i + 1]))
        return m
    }

    /** Extrude a closed 2D shape (x,z polygon) into 3D with height h. */
    fun extrude2D(poly: List<Pair<Float, Float>>, h: Float): EditableMesh {
        val m = builder()
        val n = poly.size
        if (n < 3) return m
        val top = ArrayList<Int>(); val bot = ArrayList<Int>()
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        poly.forEach { (x, y) -> minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y) }
        val dx = (maxX - minX).coerceAtLeast(1e-4f); val dy = (maxY - minY).coerceAtLeast(1e-4f)
        for ((x, y) in poly) {
            m.px.add(x); m.py.add(h / 2); m.pz.add(y); m.uvU.add((x - minX) / dx); m.uvV.add((y - minY) / dy)
            top.add(m.px.size - 1)
            m.px.add(x); m.py.add(-h / 2); m.pz.add(y); m.uvU.add((x - minX) / dx); m.uvV.add((y - minY) / dy)
            bot.add(m.px.size - 1)
        }
        // ear-clipped caps (handles concave shapes)
        for (tri in earClip(poly)) {
            m.faces.addAll(listOf(top[tri[0]], top[tri[1]], top[tri[2]]))
            m.faces.addAll(listOf(bot[tri[0]], bot[tri[2]], bot[tri[1]]))
        }
        for (i in 0 until n) {
            val j = (i + 1) % n
            m.faces.addAll(listOf(top[j], bot[j], bot[i]))
            m.faces.addAll(listOf(top[j], bot[i], top[i]))
        }
        return m
    }

    fun ngonPrism(sides: Int = 6, r: Float = 0.5f, h: Float = 1f): EditableMesh {
        val poly = ArrayList<Pair<Float, Float>>()
        for (i in 0 until sides) {
            val a = 2.0 * PI * i / sides
            poly.add((r * cos(a)).toFloat() to (r * sin(a)).toFloat())
        }
        return extrude2D(poly, h)
    }

    fun tube(rOuter: Float = 0.5f, rInner: Float = 0.32f, h: Float = 1f, seg: Int = 20): EditableMesh {
        val m = builder()
        val to = ArrayList<Int>(); val ti = ArrayList<Int>(); val bo = ArrayList<Int>(); val bi = ArrayList<Int>()
        for (i in 0..seg) {
            val a = 2.0 * PI * i / seg
            val c = cos(a).toFloat(); val s = sin(a).toFloat()
            m.px.add(rOuter * c); m.py.add(h / 2); m.pz.add(rOuter * s); m.uvU.add(i.toFloat() / seg); m.uvV.add(0f); to.add(m.px.size - 1)
            m.px.add(rInner * c); m.py.add(h / 2); m.pz.add(rInner * s); m.uvU.add(i.toFloat() / seg); m.uvV.add(0.33f); ti.add(m.px.size - 1)
            m.px.add(rOuter * c); m.py.add(-h / 2); m.pz.add(rOuter * s); m.uvU.add(i.toFloat() / seg); m.uvV.add(0.66f); bo.add(m.px.size - 1)
            m.px.add(rInner * c); m.py.add(-h / 2); m.pz.add(rInner * s); m.uvU.add(i.toFloat() / seg); m.uvV.add(1f); bi.add(m.px.size - 1)
        }
        for (i in 0 until seg) {
            m.faces.addAll(listOf(to[i], to[i + 1], ti[i + 1])); m.faces.addAll(listOf(to[i], ti[i + 1], ti[i]))
            m.faces.addAll(listOf(bo[i + 1], bo[i], bi[i])); m.faces.addAll(listOf(bo[i + 1], bi[i], bi[i + 1]))
            m.faces.addAll(listOf(to[i + 1], to[i], bo[i])); m.faces.addAll(listOf(to[i + 1], bo[i], bo[i + 1]))
            m.faces.addAll(listOf(ti[i], ti[i + 1], bi[i + 1])); m.faces.addAll(listOf(ti[i], bi[i + 1], bi[i]))
        }
        return m
    }

    /** 3D text: render glyphs to a Path, flatten, then extrude (ear-clipped caps, holes bridged). */
    fun text3D(text: String, size: Float = 1f, depth: Float = 0.18f, bold: Boolean = false): EditableMesh {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 256f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        val lines = text.split("\n")
        var maxW = 1f
        val paths = ArrayList<android.graphics.Path>()
        var yOff = 0f
        for (line in lines) {
            val sw = paint.measureText(line).coerceAtLeast(1f)
            maxW = max(maxW, sw)
            val p = android.graphics.Path()
            paint.getTextPath(line, 0, line.length, 0f, yOff, p)
            paths.add(p)
            yOff += 320f
        }
        val scale = size / maxW
        // flatten contours and split into outer rings / holes by winding
        data class Contour(val pts: ArrayList<Pair<Float, Float>>, val area: Float)
        val contours = ArrayList<Contour>()
        for (p in paths) {
            val measure = PathMeasure(p, true)
            var more = true
            while (more) {
                val len = measure.length
                val steps = max(8, (len / 12f).toInt())
                val pts = ArrayList<Pair<Float, Float>>()
                for (i in 0..steps) {
                    val pos = FloatArray(2)
                    measure.getPosTan(len * i / steps, pos, null)
                    pts.add(pos[0] * scale to -(pos[1] - yOff / 2f) * scale)
                }
                if (pts.size >= 3) {
                    var a = 0f
                    for (i in pts.indices) {
                        val c = pts[i]; val d = pts[(i + 1) % pts.size]
                        a += c.first * d.second - d.first * c.second
                    }
                    contours.add(Contour(pts, a / 2f))
                }
                more = measure.nextContour()
            }
        }
        if (contours.isEmpty()) return cube(size, size, depth)
        val outers = contours.filter { it.area >= 0f }.map { it.pts }
        val holes = contours.filter { it.area < 0f }.map { it.pts }
        val merged = bridgeHoles(if (outers.isEmpty()) contours[0].pts else outers[0], holes)
        val m = builder()
        if (outers.size <= 1) {
            val sub = extrude2DTriangulated(merged, depth)
            val off = m.px.size
            m.px.addAll(sub.px); m.py.addAll(sub.py); m.pz.addAll(sub.pz)
            m.uvU.addAll(sub.uvU); m.uvV.addAll(sub.uvV)
            for (f in sub.faces) m.faces.add(f + off)
        } else {
            // multiple outer rings (separate glyphs or lines): extrude each with its holes
            for (ring in outers) {
                val subHoles = holes.filter { h -> pointInPoly(h[0].first, h[0].second, ring) }
                val mergedRing = bridgeHoles(ring, subHoles)
                val sub = extrude2DTriangulated(mergedRing, depth)
                val off = m.px.size
                m.px.addAll(sub.px); m.py.addAll(sub.py); m.pz.addAll(sub.pz)
                m.uvU.addAll(sub.uvU); m.uvV.addAll(sub.uvV)
                for (f in sub.faces) m.faces.add(f + off)
            }
        }
        return m
    }

    private fun pointInPoly(x: Float, y: Float, poly: List<Pair<Float, Float>>): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val xi = poly[i].first; val yi = poly[i].second
            val xj = poly[j].first; val yj = poly[j].second
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi + 1e-12f) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** Merge hole rings into the outer ring via non-crossing bridge edges. */
    private fun bridgeHoles(outer0: ArrayList<Pair<Float, Float>>, holes: List<ArrayList<Pair<Float, Float>>>): ArrayList<Pair<Float, Float>> {
        var outer = ArrayList(outer0)
        val pending = holes.sortedByDescending { h -> h.maxOf { it.first } }
        for (hole in pending) {
            // rightmost hole vertex
            var pi = 0
            for (i in hole.indices) if (hole[i].first > hole[pi].first) pi = i
            val p = hole[pi]
            // find nearest outer vertex with clear line of sight
            var bestQ = -1; var bestD = Float.MAX_VALUE
            for (i in outer.indices) {
                val q = outer[i]
                val d = (q.first - p.first) * (q.first - p.first) + (q.second - p.second) * (q.second - p.second)
                if (d >= bestD) continue
                var blocked = false
                // test against outer edges
                for (e in outer.indices) {
                    val a = outer[e]; val b = outer[(e + 1) % outer.size]
                    if (segIntersect(p, q, a, b)) { blocked = true; break }
                }
                if (!blocked) {
                    for (e in hole.indices) {
                        val a = hole[e]; val b = hole[(e + 1) % hole.size]
                        if (a != p && b != p && segIntersect(p, q, a, b)) { blocked = true; break }
                    }
                }
                if (!blocked) { bestD = d; bestQ = i }
            }
            if (bestQ < 0) continue // skip pathological hole
            // splice: outer[..Q] + hole[P..] + hole[..P] + outer[Q..]
            val merged = ArrayList<Pair<Float, Float>>(outer.size + hole.size + 2)
            for (i in 0..bestQ) merged.add(outer[i])
            for (k in hole.indices) merged.add(hole[(pi + k) % hole.size])
            merged.add(hole[pi])
            for (i in bestQ until outer.size) merged.add(outer[i])
            outer = merged
        }
        return outer
    }

    private fun segIntersect(p1: Pair<Float, Float>, p2: Pair<Float, Float>, p3: Pair<Float, Float>, p4: Pair<Float, Float>): Boolean {
        fun cross(ox: Float, oy: Float, ax: Float, ay: Float, bx: Float, by: Float) = (ax - ox) * (by - oy) - (ay - oy) * (bx - ox)
        val d1 = cross(p3.first, p3.second, p4.first, p4.second, p1.first, p1.second)
        val d2 = cross(p3.first, p3.second, p4.first, p4.second, p2.first, p2.second)
        val d3 = cross(p1.first, p1.second, p2.first, p2.second, p3.first, p3.second)
        val d4 = cross(p1.first, p1.second, p2.first, p2.second, p4.first, p4.second)
        return ((d1 > 0) != (d2 > 0)) && ((d3 > 0) != (d4 > 0))
    }

    /** Extrude a (possibly concave, hole-bridged) ring using ear-clipped caps. */
    private fun extrude2DTriangulated(poly: List<Pair<Float, Float>>, h: Float): EditableMesh {
        val m = builder()
        val n = poly.size
        if (n < 3) return m
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        poly.forEach { (x, y) -> minX = min(minX, x); maxX = max(maxX, x); minY = min(minY, y); maxY = max(maxY, y) }
        val dx = (maxX - minX).coerceAtLeast(1e-4f); val dy = (maxY - minY).coerceAtLeast(1e-4f)
        val top = ArrayList<Int>(); val bot = ArrayList<Int>()
        for ((x, y) in poly) {
            m.px.add(x); m.py.add(h / 2); m.pz.add(y); m.uvU.add((x - minX) / dx); m.uvV.add((y - minY) / dy)
            top.add(m.px.size - 1)
            m.px.add(x); m.py.add(-h / 2); m.pz.add(y); m.uvU.add((x - minX) / dx); m.uvV.add((y - minY) / dy)
            bot.add(m.px.size - 1)
        }
        for (tri in earClip(poly)) {
            m.faces.addAll(listOf(top[tri[0]], top[tri[1]], top[tri[2]]))
            m.faces.addAll(listOf(bot[tri[0]], bot[tri[2]], bot[tri[1]]))
        }
        for (i in 0 until n) {
            val j = (i + 1) % n
            m.faces.addAll(listOf(top[j], bot[j], bot[i]))
            m.faces.addAll(listOf(top[j], bot[i], top[i]))
        }
        return m
    }

    /** Ear-clipping triangulation of a simple polygon (CCW or CW). */
    private fun earClip(poly: List<Pair<Float, Float>>): List<IntArray> {
        val idx = ArrayList<Int>((0 until poly.size).toMutableList())
        // ensure CCW
        var area = 0f
        for (i in poly.indices) {
            val c = poly[i]; val d = poly[(i + 1) % poly.size]
            area += c.first * d.second - d.first * c.second
        }
        if (area < 0) idx.reverse()
        val tris = ArrayList<IntArray>()
        var guard = 0
        while (idx.size > 3 && guard++ < poly.size * poly.size + 16) {
            var clipped = false
            for (k in idx.indices) {
                val i0 = idx[(k + idx.size - 1) % idx.size]
                val i1 = idx[k]
                val i2 = idx[(k + 1) % idx.size]
                val a = poly[i0]; val b = poly[i1]; val c = poly[i2]
                val cross = (b.first - a.first) * (c.second - a.second) - (b.second - a.second) * (c.first - a.first)
                if (cross <= 1e-9f) continue // reflex or degenerate
                var contains = false
                for (j in idx) {
                    if (j == i0 || j == i1 || j == i2) continue
                    val p = poly[j]
                    val d1 = (b.first - a.first) * (p.second - a.second) - (b.second - a.second) * (p.first - a.first)
                    val d2 = (c.first - b.first) * (p.second - b.second) - (c.second - b.second) * (p.first - b.first)
                    val d3 = (a.first - c.first) * (p.second - c.second) - (a.second - c.second) * (p.first - c.first)
                    if (d1 >= -1e-9f && d2 >= -1e-9f && d3 >= -1e-9f) { contains = true; break }
                }
                if (contains) continue
                tris.add(intArrayOf(i0, i1, i2))
                idx.removeAt(k)
                clipped = true
                break
            }
            if (!clipped) {
                // degenerate ring — fan from first vertex to avoid stall
                val a = idx.removeAt(0)
                if (idx.size >= 2) tris.add(intArrayOf(a, idx[0], idx[1]))
            }
        }
        if (idx.size == 3) tris.add(intArrayOf(idx[0], idx[1], idx[2]))
        return tris
    }

    /** Tube swept along a smooth spline through the given control points. */
    fun splineTube(points: List<FloatArray>, radius: Float = 0.12f, segs: Int = 40, sides: Int = 10): EditableMesh {
        val m = builder()
        if (points.size < 2) return m
        // Catmull-Rom sampling
        val pts = ArrayList<FloatArray>()
        for (i in 0 until points.size - 1) {
            val p0 = points[max(0, i - 1)]; val p1 = points[i]; val p2 = points[min(points.size - 1, i + 1)]; val p3 = points[min(points.size - 1, i + 2)]
            val steps = segs / max(1, points.size - 1)
            for (s in 0 until steps) {
                val t = s.toFloat() / steps
                val t2 = t * t; val t3 = t2 * t
                fun cr(a: Float, b: Float, c: Float, d: Float) =
                    0.5f * (2f * b + (-a + c) * t + (2f * a - 5f * b + 4f * c - d) * t2 + (-a + 3f * b - 3f * c + d) * t3)
                pts.add(floatArrayOf(cr(p0[0], p1[0], p2[0], p3[0]), cr(p0[1], p1[1], p2[1], p3[1]), cr(p0[2], p1[2], p2[2], p3[2])))
            }
        }
        pts.add(points.last())
        val grid = Array(pts.size) { IntArray(sides + 1) }
        for (i in pts.indices) {
            val p = pts[i]
            val pn = pts[min(pts.size - 1, i + 1)]
            val pp = pts[max(0, i - 1)]
            var tx = pn[0] - pp[0]; var ty = pn[1] - pp[1]; var tz = pn[2] - pp[2]
            val tl = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-5f)
            tx /= tl; ty /= tl; tz /= tl
            // normal via arbitrary up
            var nx = ty * 0f - tz * 1f; var ny = tz * 0f - tx * 0f; var nz = tx * 1f - ty * 0f
            val nl = sqrt(nx * nx + ny * ny + nz * nz)
            if (nl < 1e-4f) { nx = 1f; ny = 0f; nz = 0f } else { nx /= nl; ny /= nl; nz /= nl }
            val bx = ty * nz - tz * ny; val by = tz * nx - tx * nz; val bz = tx * ny - ty * nx
            for (j in 0..sides) {
                val a = 2.0 * PI * j / sides
                val ca = (radius * cos(a)).toFloat(); val sa = (radius * sin(a)).toFloat()
                m.px.add(p[0] + nx * ca + bx * sa)
                m.py.add(p[1] + ny * ca + by * sa)
                m.pz.add(p[2] + nz * ca + bz * sa)
                m.uvU.add(j.toFloat() / sides); m.uvV.add(i.toFloat() / pts.size)
                grid[i][j] = m.px.size - 1
            }
        }
        for (i in 0 until pts.size - 1) for (j in 0 until sides) {
            m.faces.addAll(listOf(grid[i][j], grid[i + 1][j], grid[i + 1][j + 1]))
            m.faces.addAll(listOf(grid[i][j], grid[i + 1][j + 1], grid[i][j + 1]))
        }
        return m
    }

    /** Simple shapes usable as 2D drawings then extruded. */
    fun shapePolygons(): LinkedHashMap<String, List<Pair<Float, Float>>> {
        val map = LinkedHashMap<String, List<Pair<Float, Float>>>()
        map["Rectangle"] = listOf(-0.8f to -0.5f, 0.8f to -0.5f, 0.8f to 0.5f, -0.8f to 0.5f)
        map["Circle"] = (0 until 28).map { i ->
            val a = 2.0 * PI * i / 28
            (0.6f * cos(a)).toFloat() to (0.6f * sin(a)).toFloat()
        }
        map["Triangle"] = listOf(0f to -0.6f, 0.6f to 0.5f, -0.6f to 0.5f)
        map["Star"] = (0 until 10).map { i ->
            val a = 2.0 * PI * i / 10 - PI / 2
            val r = if (i % 2 == 0) 0.7f else 0.3f
            (r * cos(a)).toFloat() to (r * sin(a)).toFloat()
        }
        map["Arrow"] = listOf(-0.2f to -0.7f, 0.2f to -0.7f, 0.2f to 0.0f, 0.6f to 0.0f, 0f to 0.7f, -0.6f to 0.0f, -0.2f to 0.0f)
        map["Heart"] = (0 until 24).map { i ->
            val t = 2.0 * PI * i / 24
            val x = 0.5 * 16 * sin(t).pow(3) / 16
            val y = 0.5 * (13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)) / 16
            x.toFloat() to y.toFloat()
        }
        return map
    }
}
