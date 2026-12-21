package com.aftereffects.mobilestudio.ui3d

import kotlin.math.*

/**
 * Editable triangle mesh with real topology (welded vertices), element selection
 * (vertex / edge / face) and genuine geometry operations used by the modelling tools.
 */
class EditableMesh {
    // ---- geometry ----
    val px = ArrayList<Float>()   // positions, 3 per vertex
    val py = ArrayList<Float>()
    val pz = ArrayList<Float>()
    val uvU = ArrayList<Float>()  // uvs, 1 pair per vertex
    val uvV = ArrayList<Float>()
    val faces = ArrayList<Int>()  // 3 indices per triangle

    // ---- selection ----
    val selVerts = HashSet<Int>()
    val selEdges = HashSet<Long>()
    val selFaces = HashSet<Int>()

    val vertexCount: Int get() = px.size
    val triangleCount: Int get() = faces.size / 3

    companion object {
        fun ekey(a: Int, b: Int): Long {
            val lo = min(a, b).toLong()
            val hi = max(a, b).toLong()
            return (lo shl 32) or (hi and 0xFFFFFFFFL)
        }
        fun ekeyLo(k: Long): Int = (k shr 32).toInt()
        fun ekeyHi(k: Long): Int = (k and 0xFFFFFFFFL).toInt()

        const val EPS = 1e-5f

        /** Build an editable mesh from triangle soup (welding duplicated vertices). */
        fun fromMeshData(md: MeshData): EditableMesh {
            val em = EditableMesh()
            val map = HashMap<Long, MutableList<Int>>()
            fun vid(x: Float, y: Float, z: Float): Int {
                val qx = (x * 10000f).roundToInt()
                val qy = (y * 10000f).roundToInt()
                val qz = (z * 10000f).roundToInt()
                val key = (qx.toLong() * 73856093L) xor (qy.toLong() * 19349663L) xor (qz.toLong() * 83492791L)
                val list = map.getOrPut(key) { ArrayList() }
                for (id in list) {
                    if (abs(em.px[id] - x) < 1e-4f && abs(em.py[id] - y) < 1e-4f && abs(em.pz[id] - z) < 1e-4f) return id
                }
                val id = em.px.size
                em.px.add(x); em.py.add(y); em.pz.add(z)
                em.uvU.add(0f); em.uvV.add(0f)
                list.add(id)
                return id
            }
            val v = md.vertices
            var i = 0
            while (i + 8 < v.size) {
                val a = vid(v[i], v[i + 1], v[i + 2])
                val b = vid(v[i + 3], v[i + 4], v[i + 5])
                val c = vid(v[i + 6], v[i + 7], v[i + 8])
                if (a != b && b != c && a != c) {
                    em.faces.add(a); em.faces.add(b); em.faces.add(c)
                }
                i += 9
            }
            em.autoUV()
            return em
        }
    }

    // ---------- basic helpers ----------

    fun clearSelection() { selVerts.clear(); selEdges.clear(); selFaces.clear() }

    fun selectAll() {
        clearSelection()
        for (i in 0 until vertexCount) selVerts.add(i)
        for (t in 0 until triangleCount) selFaces.add(t)
        buildAllEdges().forEach { selEdges.add(it) }
    }

    fun buildAllEdges(): Set<Long> {
        val s = HashSet<Long>()
        var f = 0
        while (f < faces.size) {
            s.add(ekey(faces[f], faces[f + 1]))
            s.add(ekey(faces[f + 1], faces[f + 2]))
            s.add(ekey(faces[f + 2], faces[f]))
            f += 3
        }
        return s
    }

    fun faceNormal(t: Int): FloatArray {
        val a = faces[t * 3]; val b = faces[t * 3 + 1]; val c = faces[t * 3 + 2]
        val ux = px[b] - px[a]; val uy = py[b] - py[a]; val uz = pz[b] - pz[a]
        val vx = px[c] - px[a]; val vy = py[c] - py[a]; val vz = pz[c] - pz[a]
        var nx = uy * vz - uz * vy
        var ny = uz * vx - ux * vz
        var nz = ux * vy - uy * vx
        val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        return floatArrayOf(nx / l, ny / l, nz / l)
    }

    fun selectionCenter(): FloatArray {
        val pts = HashSet<Int>()
        selVerts.forEach { pts.add(it) }
        selEdges.forEach { pts.add(ekeyLo(it)); pts.add(ekeyHi(it)) }
        selFaces.forEach { t -> pts.add(faces[t * 3]); pts.add(faces[t * 3 + 1]); pts.add(faces[t * 3 + 2]) }
        if (pts.isEmpty()) return floatArrayOf(0f, 0f, 0f)
        var x = 0f; var y = 0f; var z = 0f
        for (i in pts) { x += px[i]; y += py[i]; z += pz[i] }
        return floatArrayOf(x / pts.size, y / pts.size, z / pts.size)
    }

    fun selectedVertSet(): HashSet<Int> {
        val s = HashSet<Int>(selVerts)
        selEdges.forEach { s.add(ekeyLo(it)); s.add(ekeyHi(it)) }
        selFaces.forEach { t -> s.add(faces[t * 3]); s.add(faces[t * 3 + 1]); s.add(faces[t * 3 + 2]) }
        return s
    }

    fun dropDegenerate() {
        val nf = ArrayList<Int>(faces.size)
        var t = 0
        var nt = 0
        while (t < faces.size) {
            val a = faces[t]; val b = faces[t + 1]; val c = faces[t + 2]
            if (a != b && b != c && a != c) {
                nf.add(a); nf.add(b); nf.add(c)
                nt++
            }
            t += 3
        }
        faces.clear(); faces.addAll(nf)
        val fSel = HashSet<Int>()
        // selection faces are triangle indexes; degenerate removal shifts them -> clear face sel safely
        selFaces.clear(); selEdges.retainAll(buildAllEdges())
        selVerts.removeIf { it >= px.size }
    }

    private fun addTri(a: Int, b: Int, c: Int) {
        if (a != b && b != c && a != c) { faces.add(a); faces.add(b); faces.add(c) }
    }

    private fun newVert(x: Float, y: Float, z: Float, u: Float = 0f, v: Float = 0f): Int {
        px.add(x); py.add(y); pz.add(z); uvU.add(u); uvV.add(v)
        return px.size - 1
    }

    private fun dupVert(i: Int): Int = newVert(px[i], py[i], pz[i], uvU[i], uvV[i])

    private fun edgeFaceMap(): HashMap<Long, ArrayList<Int>> {
        val m = HashMap<Long, ArrayList<Int>>()
        var t = 0
        var ti = 0
        while (t < faces.size) {
            val tri = intArrayOf(faces[t], faces[t + 1], faces[t + 2])
            for (e in 0..2) {
                val k = ekey(tri[e], tri[(e + 1) % 3])
                m.getOrPut(k) { ArrayList() }.add(ti)
            }
            t += 3; ti++
        }
        return m
    }

    // ---------- element transform (vertex editing) ----------

    fun translateSelection(dx: Float, dy: Float, dz: Float) {
        for (i in selectedVertSet()) { px[i] = px[i] + dx; py[i] = py[i] + dy; pz[i] = pz[i] + dz }
    }

    fun rotateSelectionAroundCenter(axDeg: Float, ayDeg: Float, azDeg: Float) {
        val c = selectionCenter()
        val verts = selectedVertSet()
        for (i in verts) {
            var x = px[i] - c[0]; var y = py[i] - c[1]; var z = pz[i] - c[2]
            if (axDeg != 0f) { val a = Math.toRadians(axDeg.toDouble()); val ca = cos(a).toFloat(); val sa = sin(a).toFloat(); val ny = y * ca - z * sa; val nz = y * sa + z * ca; y = ny; z = nz }
            if (ayDeg != 0f) { val a = Math.toRadians(ayDeg.toDouble()); val ca = cos(a).toFloat(); val sa = sin(a).toFloat(); val nx = x * ca + z * sa; val nz = -x * sa + z * ca; x = nx; z = nz }
            if (azDeg != 0f) { val a = Math.toRadians(azDeg.toDouble()); val ca = cos(a).toFloat(); val sa = sin(a).toFloat(); val nx = x * ca - y * sa; val ny = x * sa + y * ca; x = nx; y = ny }
            px[i] = x + c[0]; py[i] = y + c[1]; pz[i] = z + c[2]
        }
    }

    fun scaleSelection(sx: Float, sy: Float, sz: Float) {
        val c = selectionCenter()
        for (i in selectedVertSet()) {
            px[i] = c[0] + (px[i] - c[0]) * sx
            py[i] = c[1] + (py[i] - c[1]) * sy
            pz[i] = c[2] + (pz[i] - c[2]) * sz
        }
    }

    // ---------- modelling operations ----------

    /** Extrude selected faces along their normals and stitch the side walls. */
    fun extrudeSelectedFaces(amount: Float) {
        val faceSet = if (selFaces.isNotEmpty()) selFaces else return
        val efm = edgeFaceMap()
        val newSel = HashSet<Int>()
        val vertCopy = HashMap<Int, Int>()
        // duplicate boundary verts of the selection
        val selVert = selectedVertSet()
        for (i in selVert) vertCopy[i] = dupVert(i)
        // offset the copies along averaged normals of their selected faces
        val nsum = HashMap<Int, FloatArray>()
        for (t in faceSet) {
            val n = faceNormal(t)
            for (k in 0..2) {
                val vi = faces[t * 3 + k]
                val acc = nsum.getOrPut(vi) { floatArrayOf(0f, 0f, 0f) }
                acc[0] += n[0]; acc[1] += n[1]; acc[2] += n[2]
            }
        }
        for ((vi, n) in nsum) {
            val l = sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]).coerceAtLeast(1e-6f)
            val c = vertCopy[vi] ?: continue
            px[c] = px[vi] + n[0] / l * amount
            py[c] = py[vi] + n[1] / l * amount
            pz[c] = pz[vi] + n[2] / l * amount
        }
        // boundary edges of the selection: face edges not shared with another selected face
        val boundary = ArrayList<Long>()
        for (t in faceSet) {
            val tri = intArrayOf(faces[t * 3], faces[t * 3 + 1], faces[t * 3 + 2])
            for (e in 0..2) {
                val k = ekey(tri[e], tri[(e + 1) % 3])
                val adj = efm[k] ?: continue
                val sharedSel = adj.count { faceSet.contains(it) }
                if (sharedSel == 1) boundary.add(k)
            }
        }
        // side walls
        for (k in boundary) {
            val a = ekeyLo(k); val b = ekeyHi(k)
            val a2 = vertCopy[a] ?: continue
            val b2 = vertCopy[b] ?: continue
            addTri(a, b, b2); addTri(a, b2, a2)
        }
        // move original selected faces onto the extruded copies
        for (t in faceSet) {
            for (k in 0..2) {
                val vi = faces[t * 3 + k]
                vertCopy[vi]?.let { faces[t * 3 + k] = it }
            }
        }
        selFaces.clear(); selFaces.addAll(faceSet)
        selVerts.clear()
        for (t in faceSet) { selVerts.add(faces[t * 3]); selVerts.add(faces[t * 3 + 1]); selVerts.add(faces[t * 3 + 2]) }
    }

    /** Inset selected faces toward their centroids, adding a border strip. */
    fun insetSelectedFaces(amount: Float) {
        val faceSet = selFaces.toSet()
        if (faceSet.isEmpty()) return
        val efm = edgeFaceMap()
        val newSel = HashSet<Int>()
        for (t in faceSet) {
            val a = faces[t * 3]; val b = faces[t * 3 + 1]; val c = faces[t * 3 + 2]
            val cx = (px[a] + px[b] + px[c]) / 3f
            val cy = (py[a] + py[b] + py[c]) / 3f
            val cz = (pz[a] + pz[b] + pz[c]) / 3f
            fun shrink(i: Int): Int {
                val k = amount.coerceIn(0f, 0.48f)
                return newVert(px[i] + (cx - px[i]) * k, py[i] + (cy - py[i]) * k, pz[i] + (cz - pz[i]) * k, uvU[i], uvV[i])
            }
            val a2 = shrink(a); val b2 = shrink(b); val c2 = shrink(c)
            // border
            addTri(a, b, b2); addTri(a, b2, a2)
            addTri(b, c, c2); addTri(b, c2, b2)
            addTri(c, a, a2); addTri(c, a2, c2)
            // inner face replaces old
            faces[t * 3] = a2; faces[t * 3 + 1] = b2; faces[t * 3 + 2] = c2
        }
        selFaces.clear(); selFaces.addAll(faceSet)
    }

    /** Bevel (chamfer strip) along selected edges: offset edge along averaged face normal. */
    fun bevelSelectedEdges(width: Float) {
        if (selEdges.isEmpty()) return
        val efm = edgeFaceMap()
        for (k in selEdges.toList()) {
            val a = ekeyLo(k); val b = ekeyHi(k)
            val adj = efm[k] ?: continue
            // averaged normal
            var nx = 0f; var ny = 0f; var nz = 0f
            for (t in adj) { val n = faceNormal(t); nx += n[0]; ny += n[1]; nz += n[2] }
            val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
            nx /= l; ny /= l; nz /= l
            val a2 = newVert(px[a] + nx * width, py[a] + ny * width, pz[a] + nz * width)
            val b2 = newVert(px[b] + nx * width, py[b] + ny * width, pz[b] + nz * width)
            // chamfer strip over the old edge
            addTri(a, b, b2); addTri(a, b2, a2)
            // rebuild each adjacent face with the raised edge
            for (t in adj.toList()) {
                val i0 = faces[t * 3]; val i1 = faces[t * 3 + 1]; val i2 = faces[t * 3 + 2]
                // find the third vertex (not a/b)
                val third = when {
                    i0 != a && i0 != b -> i0
                    i1 != a && i1 != b -> i1
                    else -> i2
                }
                // face winding keeps a->b order as found in the triangle
                val (fa, fb) = when {
                    (i0 == a && i1 == b) || (i1 == a && i2 == b) || (i2 == a && i0 == b) -> a to b
                    else -> b to a
                }
                faces[t * 3] = fa; faces[t * 3 + 1] = fb; faces[t * 3 + 2] = third
                // face rebuild: fa→a2→b2→fb fan to third (3 tris, no duplicates)
                faces[t * 3] = fa; faces[t * 3 + 1] = a2; faces[t * 3 + 2] = third
                addTri(a2, b2, third)
                addTri(b2, fb, third)
            }
        }
        dropDegenerate()
    }

    /** 1-to-4 triangle subdivision of selected faces (shared midpoints kept welded). */
    fun subdivideSelectedFaces() {
        val faceSet = selFaces.toSet()
        if (faceSet.isEmpty()) return
        val midCache = HashMap<Long, Int>()
        fun mid(i: Int, j: Int): Int {
            val k = ekey(i, j)
            midCache[k]?.let { return it }
            val m = newVert((px[i] + px[j]) / 2f, (py[i] + py[j]) / 2f, (pz[i] + pz[j]) / 2f)
            midCache[k] = m
            return m
        }
        val newFaces = ArrayList<Int>()
        var t = 0
        var ti = 0
        while (t < faces.size) {
            val a = faces[t]; val b = faces[t + 1]; val c = faces[t + 2]
            if (faceSet.contains(ti)) {
                val ab = mid(a, b); val bc = mid(b, c); val ca = mid(c, a)
                newFaces.addAll(listOf(a, ab, ca, ab, b, bc, ca, bc, c, ab, bc, ca))
            } else {
                newFaces.addAll(listOf(a, b, c))
            }
            t += 3; ti++
        }
        faces.clear(); faces.addAll(newFaces)
        selFaces.clear()
    }

    /** Split every triangle crossed by the given plane (knife / loop cut). */
    fun cutByPlane(nx: Float, ny: Float, nz: Float, d: Float) {
        val l = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        val ux = nx / l; val uy = ny / l; val uz = nz / l
        val dd = d / l
        fun sd(i: Int) = px[i] * ux + py[i] * uy + pz[i] * uz - dd
        val edgeCut = HashMap<Long, Int>()
        val out = ArrayList<Int>()
        var t = 0
        while (t < faces.size) {
            val tri = intArrayOf(faces[t], faces[t + 1], faces[t + 2])
            val s = floatArrayOf(sd(tri[0]), sd(tri[1]), sd(tri[2]))
            val posCount = s.count { it > EPS }
            if (posCount == 3 || posCount == 0) {
                out.addAll(listOf(tri[0], tri[1], tri[2]))
            } else {
                // collect polygon on each side, inserting cut vertices on crossing edges
                fun cutVertex(i: Int, j: Int): Int {
                    val k = ekey(i, j)
                    edgeCut[k]?.let { return it }
                    val si = s[tri.indexOf(i)]; val sj = s[tri.indexOf(j)]
                    val f = si / (si - sj)
                    val v = newVert(px[i] + (px[j] - px[i]) * f, py[i] + (py[j] - py[i]) * f, pz[i] + (pz[j] - pz[i]) * f)
                    edgeCut[k] = v
                    return v
                }
                val loop = ArrayList<Int>()
                for (e in 0..2) {
                    val i = tri[e]; val j = tri[(e + 1) % 3]
                    val si = s[e]; val sj = s[(e + 1) % 3]
                    if (si > -EPS) loop.add(i)
                    if ((si > EPS && sj < -EPS) || (si < -EPS && sj > EPS)) loop.add(cutVertex(i, j))
                }
                val loop2 = ArrayList<Int>()
                for (e in 0..2) {
                    val i = tri[e]; val j = tri[(e + 1) % 3]
                    val si = s[e]; val sj = s[(e + 1) % 3]
                    if (si < EPS) loop2.add(i)
                    if ((si > EPS && sj < -EPS) || (si < -EPS && sj > EPS)) loop2.add(cutVertex(i, j))
                }
                fun fan(poly: ArrayList<Int>) {
                    var k = 1
                    while (k + 1 < poly.size) { addTri(poly[0], poly[k], poly[k + 1]); k++ }
                }
                fan(loop); fan(loop2)
            }
            t += 3
        }
        faces.clear(); faces.addAll(out)
        dropDegenerate()
    }

    /** Loop cut: plane through the middle of a selected edge, cutting across its ring. */
    fun loopCutSelectedEdge(width: Float) {
        val k = selEdges.firstOrNull() ?: return
        val a = ekeyLo(k); val b = ekeyHi(k)
        val ex = px[b] - px[a]; val ey = py[b] - py[a]; val ez = pz[b] - pz[a]
        val el = sqrt(ex * ex + ey * ey + ez * ez).coerceAtLeast(1e-6f)
        // averaged face normal at the edge
        val efm = edgeFaceMap()
        var nx = 0f; var ny = 0f; var nz = 0f
        for (t in efm[k] ?: ArrayList()) { val n = faceNormal(t); nx += n[0]; ny += n[1]; nz += n[2] }
        // cut normal = edge x faceNormal (points along the ring)
        var cx = ey * nz - ez * ny
        var cy = ez * nx - ex * nz
        var cz = ex * ny - ey * nx
        val cl = sqrt(cx * cx + cy * cy + cz * cz)
        if (cl < 1e-6f) { cx = 1f; cy = 0f; cz = 0f } else { cx /= cl; cy /= cl; cz /= cl }
        val mx = (px[a] + px[b]) / 2f; val my = (py[a] + py[b]) / 2f; val mz = (pz[a] + pz[b]) / 2f
        cutByPlane(cx, cy, cz, cx * mx + cy * my + cz * mz)
    }

    /** Merge selected vertices at center / first / last. */
    fun mergeSelectedVerts(mode: Int) {
        val verts = selectedVertSet()
        if (verts.size < 2) return
        val ordered = verts.sorted()
        val target = when (mode) {
            1 -> ordered.first()
            2 -> ordered.last()
            else -> {
                var x = 0f; var y = 0f; var z = 0f
                for (i in ordered) { x += px[i]; y += py[i]; z += pz[i] }
                newVert(x / ordered.size, y / ordered.size, z / ordered.size)
            }
        }
        val remap = HashMap<Int, Int>()
        for (i in ordered) remap[i] = target
        for (f in 0 until faces.size) {
            remap[faces[f]]?.let { faces[f] = it }
        }
        selVerts.clear(); selVerts.add(target)
        dropDegenerate()
    }

    /** Separate selected faces into their own mesh (and remove them from this one when remove=true). */
    fun separateSelectedFaces(remove: Boolean): EditableMesh {
        val out = EditableMesh()
        val map = HashMap<Int, Int>()
        fun vid(i: Int): Int = map.getOrPut(i) { out.newVert(px[i], py[i], pz[i], uvU[i], uvV[i]) }
        for (t in selFaces.toSet()) {
            out.addTri(vid(faces[t * 3]), vid(faces[t * 3 + 1]), vid(faces[t * 3 + 2]))
        }
        if (remove && selFaces.isNotEmpty()) {
            val keep = ArrayList<Int>()
            var t = 0; var ti = 0
            while (t < faces.size) {
                if (!selFaces.contains(ti)) keep.addAll(listOf(faces[t], faces[t + 1], faces[t + 2]))
                t += 3; ti++
            }
            faces.clear(); faces.addAll(keep)
            selFaces.clear()
        }
        return out
    }

    /** Bridge selected boundary edge pairs with triangle strips. */
    fun bridgeSelectedEdges() {
        val edges = selEdges.toList().filter { ekeyLo(it) != ekeyHi(it) }
        if (edges.size < 2) return
        val half = edges.size / 2
        for (i in 0 until half) {
            val e1 = edges[i]; val e2 = edges[i + half]
            val a = ekeyLo(e1); val b = ekeyHi(e1)
            val c = ekeyLo(e2); val d = ekeyHi(e2)
            addTri(a, b, c); addTri(b, d, c)
        }
    }

    /** Fill the boundary loop of the selected verts/edges with a triangle fan. */
    fun fillSelection() {
        val efm = edgeFaceMap()
        val verts = selectedVertSet()
        val edges = if (selEdges.isNotEmpty()) selEdges else {
            // derive boundary edges: edges among selected verts seen only once in selected faces
            val count = HashMap<Long, Int>()
            for (t in 0 until triangleCount) {
                val tri = intArrayOf(faces[t * 3], faces[t * 3 + 1], faces[t * 3 + 2])
                if (!tri.all { verts.contains(it) }) continue
                for (e in 0..2) {
                    val k = ekey(tri[e], tri[(e + 1) % 3])
                    count[k] = (count[k] ?: 0) + 1
                }
            }
            count.filter { it.value == 1 }.keys
        }
        if (edges.isEmpty()) return
        // chain edges into loops
        val adj = HashMap<Int, ArrayList<Int>>()
        for (k in edges) {
            val a = ekeyLo(k); val b = ekeyHi(k)
            adj.getOrPut(a) { ArrayList() }.add(b)
            adj.getOrPut(b) { ArrayList() }.add(a)
        }
        val visited = HashSet<Int>()
        for (start in adj.keys) {
            if (visited.contains(start)) continue
            val loop = ArrayList<Int>()
            var cur = start
            var prev = -1
            while (true) {
                loop.add(cur); visited.add(cur)
                val nb = adj[cur] ?: break
                val next = nb.firstOrNull { it != prev && !visited.contains(it) } ?: break
                prev = cur; cur = next
            }
            if (loop.size >= 3) {
                var k = 1
                while (k + 1 < loop.size) { addTri(loop[0], loop[k], loop[k + 1]); k++ }
            }
        }
    }

    /** Mirror across axis plane (0=X,1=Y,2=Z); keep both halves. */
    fun mirrorAxis(axis: Int, mergeCenter: Boolean) {
        val n = vertexCount
        for (i in 0 until n) {
            val j = dupVert(i)
            when (axis) {
                0 -> px[j] = -px[i]
                1 -> py[j] = -py[i]
                else -> pz[j] = -pz[i]
            }
        }
        val f = faces.size
        var t = 0
        while (t < f) {
            val a = faces[t] + n; val b = faces[t + 1] + n; val c = faces[t + 2] + n
            addTri(a, c, b) // flip winding
            t += 3
        }
        if (mergeCenter) {
            val planeVerts = HashSet<Int>()
            for (i in 0 until px.size) {
                val v = when (axis) { 0 -> px[i]; 1 -> py[i]; else -> pz[i] }
                if (abs(v) < 1e-4f) planeVerts.add(i)
            }
            // weld pairs across the plane
            val map = HashMap<Int, Int>()
            for (i in 0 until n) {
                val j = i + n
                val vi = when (axis) { 0 -> px[i]; 1 -> py[i]; else -> pz[i] }
                if (abs(vi) < 1e-4f) map[j] = i
            }
            for (f2 in 0 until faces.size) map[faces[f2]]?.let { faces[f2] = it }
        }
        dropDegenerate()
    }

    /** Array copies with per-copy offset. */
    fun arrayCopies(count: Int, ox: Float, oy: Float, oz: Float) {
        if (count < 1) return
        val baseV = vertexCount
        val baseF = faces.size
        for (c in 1..count) {
            val off = HashMap<Int, Int>()
            for (i in 0 until baseV) off[i] = newVert(px[i] + ox * c, py[i] + oy * c, pz[i] + oz * c, uvU[i], uvV[i])
            var t = 0
            while (t < baseF) {
                addTri(off[faces[t]]!!, off[faces[t + 1]]!!, off[faces[t + 2]]!!)
                t += 3
            }
        }
    }

    /** Laplacian smoothing of the whole mesh. */
    fun smoothMesh(iterations: Int, factor: Float) {
        repeat(iterations.coerceIn(1, 10)) {
            val nx = FloatArray(px.size); val ny = FloatArray(px.size); val nz = FloatArray(px.size)
            val cnt = IntArray(px.size)
            var t = 0
            while (t < faces.size) {
                val a = faces[t]; val b = faces[t + 1]; val c = faces[t + 2]
                fun acc(i: Int, j: Int) {
                    nx[i] += px[j]; ny[i] += py[j]; nz[i] += pz[j]; cnt[i]++
                }
                acc(a, b); acc(a, c); acc(b, a); acc(b, c); acc(c, a); acc(c, b)
                t += 3
            }
            for (i in 0 until px.size) {
                if (cnt[i] == 0) continue
                px[i] += (nx[i] / cnt[i] - px[i]) * factor
                py[i] += (ny[i] / cnt[i] - py[i]) * factor
                pz[i] += (nz[i] / cnt[i] - pz[i]) * factor
            }
        }
    }

    /** Boolean union / difference / intersect via voxel occupancy + marching tetrahedra. */
    fun booleanOp(other: EditableMesh, op: Int): EditableMesh { // op: 0 union, 1 difference, 2 intersect
        val res = 26
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        fun grow(m: EditableMesh) {
            for (i in 0 until m.px.size) {
                minX = min(minX, m.px[i]); maxX = max(maxX, m.px[i])
                minY = min(minY, m.py[i]); maxY = max(maxY, m.py[i])
                minZ = min(minZ, m.pz[i]); maxZ = max(maxZ, m.pz[i])
            }
        }
        grow(this); grow(other)
        val pad = 0.08f * max(maxX - minX, max(maxY - minY, maxZ - minZ)).coerceAtLeast(0.001f)
        minX -= pad; minY -= pad; minZ -= pad; maxX += pad; maxY += pad; maxZ += pad
        val sx = (maxX - minX) / res; val sy = (maxY - minY) / res; val sz = (maxZ - minZ) / res

        fun voxelate(m: EditableMesh): BooleanArray {
            val occ = BooleanArray(res * res * res)
            // per (iy,iz) column ray along +X
            for (iy in 0 until res) {
                for (iz in 0 until res) {
                    val ry = minY + (iy + 0.5f) * sy
                    val rz = minZ + (iz + 0.5f) * sz
                    val hits = ArrayList<Float>()
                    var t = 0
                    while (t < m.faces.size) {
                        val ax = m.px[m.faces[t]]; val ay = m.py[m.faces[t]]; val az = m.pz[m.faces[t]]
                        val bx = m.px[m.faces[t + 1]]; val by = m.py[m.faces[t + 1]]; val bz = m.pz[m.faces[t + 1]]
                        val cx = m.px[m.faces[t + 2]]; val cy = m.py[m.faces[t + 2]]; val cz = m.pz[m.faces[t + 2]]
                        // ray (minX, ry, rz) + x dir vs triangle
                        val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
                        val e2x = cx - ax; val e2y = cy - ay; val e2z = cz - az
                        val pvy = 0f * e2z - 1f * e2y   // dir=(1,0,0) cross e2
                        val pvz = 1f * e2y - 0f * e2x
                        val pvx = 0f * e2x - 0f * e2z
                        // pvec = dir x e2 = (0*e2z-0*e2y, 0*e2x-1*e2z, 1*e2y-0*e2x) = (0, -e2z, e2y)
                        val p0x = 0f; val p0y = -e2z; val p0z = e2y
                        val det = e1x * p0x + e1y * p0y + e1z * p0z
                        if (abs(det) > 1e-9f) {
                            val inv = 1f / det
                            val tx = minX - ax; val ty = ry - ay; val tz = rz - az
                            val u = (tx * p0x + ty * p0y + tz * p0z) * inv
                            if (u in 0f..1f) {
                                val qx = ty * e1z - tz * e1y
                                val qy = tz * e1x - tx * e1z
                                val qz = tx * e1y - ty * e1x
                                val v = (1f * qx + 0f * qy + 0f * qz) * inv
                                if (v >= 0f && u + v <= 1f) {
                                    val hitT = (e2x * qx + e2y * qy + e2z * qz) * inv
                                    if (hitT > 0f) hits.add(ax + hitT)
                                }
                            }
                        }
                        t += 3
                    }
                    hits.sort()
                    var inside = false
                    var hi = 0
                    for (ix in 0 until res) {
                        val rx = minX + (ix + 0.5f) * sx
                        while (hi < hits.size && hits[hi] < rx) { inside = !inside; hi++ }
                        if (inside) occ[(iz * res + iy) * res + ix] = true
                    }
                }
            }
            return occ
        }

        val occA = voxelate(this)
        val occB = voxelate(other)
        val out = BooleanArray(res * res * res)
        for (i in out.indices) {
            out[i] = when (op) {
                0 -> occA[i] || occB[i]
                1 -> occA[i] && !occB[i]
                else -> occA[i] && occB[i]
            }
        }

        // marching tetrahedra
        val em = EditableMesh()
        val cache = HashMap<Long, Int>()
        fun vid(x: Float, y: Float, z: Float): Int {
            val k = (x * 5000f).roundToInt().toLong() * 73856093L xor (y * 5000f).roundToInt().toLong() * 19349663L xor (z * 5000f).roundToInt().toLong() * 83492791L
            cache[k]?.let { return it }
            val id = em.newVert(x, y, z)
            cache[k] = id
            return id
        }
        fun occ(ix: Int, iy: Int, iz: Int): Boolean {
            if (ix < 0 || iy < 0 || iz < 0 || ix >= res || iy >= res || iz >= res) return false
            return out[(iz * res + iy) * res + ix]
        }
        fun gp(ix: Int, iy: Int, iz: Int) = floatArrayOf(minX + ix * sx, minY + iy * sy, minZ + iz * sz)
        // 6 tetrahedra decomposition of a cube
        val tets = arrayOf(
            intArrayOf(0, 5, 1, 6), intArrayOf(0, 1, 2, 6), intArrayOf(0, 2, 3, 6),
            intArrayOf(0, 3, 7, 6), intArrayOf(0, 7, 4, 6), intArrayOf(0, 4, 5, 6)
        )
        val cube = arrayOf(
            intArrayOf(0, 0, 0), intArrayOf(1, 0, 0), intArrayOf(1, 1, 0), intArrayOf(0, 1, 0),
            intArrayOf(0, 0, 1), intArrayOf(1, 0, 1), intArrayOf(1, 1, 1), intArrayOf(0, 1, 1)
        )
        for (iz in 0 until res) for (iy in 0 until res) for (ix in 0 until res) {
            val pos = Array(8) { gp(ix + cube[it][0], iy + cube[it][1], iz + cube[it][2]) }
            val ins = BooleanArray(8) { occ(ix + cube[it][0], iy + cube[it][1], iz + cube[it][2]) }
            if (ins.all { it } || ins.none { it }) continue
            for (tet in tets) {
                val ti = IntArray(4) { tet[it] }
                val on = ti.filter { ins[it] }
                when (on.size) {
                    1 -> {
                        val o = ti.filterNot { ins[it] }
                        val a = pos[on[0]]
                        fun mid(i: Int, j: Int): FloatArray {
                            val p = pos[i]; val q = pos[j]
                            return floatArrayOf((p[0] + q[0]) / 2f, (p[1] + q[1]) / 2f, (p[2] + q[2]) / 2f)
                        }
                        val m0 = mid(on[0], o[0]); val m1 = mid(on[0], o[1]); val m2 = mid(on[0], o[2])
                        em.addTri(vid(m0[0], m0[1], m0[2]), vid(m1[0], m1[1], m1[2]), vid(m2[0], m2[1], m2[2]))
                    }
                    3 -> {
                        val o = ti.filterNot { ins[it] }
                        fun mid(i: Int, j: Int): FloatArray {
                            val p = pos[i]; val q = pos[j]
                            return floatArrayOf((p[0] + q[0]) / 2f, (p[1] + q[1]) / 2f, (p[2] + q[2]) / 2f)
                        }
                        val m0 = mid(o[0], on[0]); val m1 = mid(o[0], on[1]); val m2 = mid(o[0], on[2])
                        em.addTri(vid(m0[0], m0[1], m0[2]), vid(m2[0], m2[1], m2[2]), vid(m1[0], m1[1], m1[2]))
                    }
                    2 -> {
                        val o = ti.filterNot { ins[it] }
                        fun mid(i: Int, j: Int): FloatArray {
                            val p = pos[i]; val q = pos[j]
                            return floatArrayOf((p[0] + q[0]) / 2f, (p[1] + q[1]) / 2f, (p[2] + q[2]) / 2f)
                        }
                        val a = on[0]; val b = on[1]; val c = o[0]; val d = o[1]
                        val m_ac = mid(a, c); val m_ad = mid(a, d); val m_bc = mid(b, c); val m_bd = mid(b, d)
                        em.addTri(vid(m_ac[0], m_ac[1], m_ac[2]), vid(m_bc[0], m_bc[1], m_bc[2]), vid(m_bd[0], m_bd[1], m_bd[2]))
                        em.addTri(vid(m_ac[0], m_ac[1], m_ac[2]), vid(m_bd[0], m_bd[1], m_bd[2]), vid(m_ad[0], m_ad[1], m_ad[2]))
                    }
                }
            }
        }
        em.smoothMesh(1, 0.3f)
        em.autoUV()
        return em
    }

    // ---------- normals / uvs / export ----------

    fun autoUV(mode: Int = 0) { // 0 box, 1 spherical, 2 cylindrical
        uvU.clear(); uvV.clear()
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until vertexCount) {
            minX = min(minX, px[i]); maxX = max(maxX, px[i])
            minY = min(minY, py[i]); maxY = max(maxY, py[i])
            minZ = min(minZ, pz[i]); maxZ = max(maxZ, pz[i])
        }
        val dx = (maxX - minX).coerceAtLeast(1e-5f)
        val dy = (maxY - minY).coerceAtLeast(1e-5f)
        val dz = (maxZ - minZ).coerceAtLeast(1e-5f)
        for (i in 0 until vertexCount) {
            when (mode) {
                1 -> {
                    val u = 0.5f + atan2(pz[i] - (minZ + maxZ) / 2f, px[i] - (minX + maxX) / 2f) / (2f * PI).toFloat()
                    val v = (py[i] - minY) / dy
                    uvU.add(u); uvV.add(v)
                }
                2 -> {
                    val u = 0.5f + atan2(pz[i] - (minZ + maxZ) / 2f, px[i] - (minX + maxX) / 2f) / (2f * PI).toFloat()
                    val v = (py[i] - minY) / dy
                    uvU.add(u); uvV.add(v)
                }
                else -> {
                    // box projection: dominant normal axis
                    uvU.add((px[i] - minX) / dx)
                    uvV.add((py[i] - minY) / dy)
                }
            }
        }
    }

    fun computeNormals(smooth: Boolean): FloatArray {
        val out = FloatArray(vertexCount * 3)
        if (smooth) {
            var t = 0
            while (t < faces.size) {
                val n = faceNormal(t / 3)
                for (k in 0..2) {
                    val i = faces[t + k]
                    out[i * 3] += n[0]; out[i * 3 + 1] += n[1]; out[i * 3 + 2] += n[2]
                }
                t += 3
            }
            for (i in 0 until vertexCount) {
                val l = sqrt(out[i * 3] * out[i * 3] + out[i * 3 + 1] * out[i * 3 + 1] + out[i * 3 + 2] * out[i * 3 + 2]).coerceAtLeast(1e-6f)
                out[i * 3] /= l; out[i * 3 + 1] /= l; out[i * 3 + 2] /= l
            }
        }
        return out
    }

    fun toMeshData(smoothShaded: Boolean = false): MeshData {
        val pos = FloatArray(faces.size * 3)
        val norm = FloatArray(faces.size * 3)
        val uv = FloatArray(faces.size * 2)
        val smoothN = if (smoothShaded) computeNormals(true) else null
        var t = 0
        var o = 0
        var uo = 0
        while (t < faces.size) {
            val n = if (smoothShaded) null else faceNormal(t / 3)
            for (k in 0..2) {
                val i = faces[t + k]
                pos[o] = px[i]; pos[o + 1] = py[i]; pos[o + 2] = pz[i]
                if (smoothShaded && smoothN != null) {
                    norm[o] = smoothN[i * 3]; norm[o + 1] = smoothN[i * 3 + 1]; norm[o + 2] = smoothN[i * 3 + 2]
                } else if (n != null) {
                    norm[o] = n[0]; norm[o + 1] = n[1]; norm[o + 2] = n[2]
                }
                uv[uo] = uvU[i]; uv[uo + 1] = uvV[i]
                o += 3; uo += 2
            }
            t += 3
        }
        return run {
            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            var i = 0
            while (i < pos.size) {
                minX = min(minX, pos[i]); maxX = max(maxX, pos[i])
                minY = min(minY, pos[i + 1]); maxY = max(maxY, pos[i + 1])
                minZ = min(minZ, pos[i + 2]); maxZ = max(maxZ, pos[i + 2])
                i += 3
            }
            MeshData(pos, norm, null, pos.size / 3, minX, minY, minZ, maxX, maxY, maxZ, uv)
        }
    }

    fun copy(): EditableMesh {
        val em = EditableMesh()
        em.px.addAll(px); em.py.addAll(py); em.pz.addAll(pz)
        em.uvU.addAll(uvU); em.uvV.addAll(uvV)
        em.faces.addAll(faces)
        return em
    }
}
