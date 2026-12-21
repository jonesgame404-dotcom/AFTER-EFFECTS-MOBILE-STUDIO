package com.aftereffects.mobilestudio.ui3d

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

data class MeshData(
    val vertices: FloatArray,   // x,y,z
    val normals: FloatArray,    // x,y,z
    val indices: IntArray? = null,
    val vertexCount: Int = vertices.size / 3,
    val minX: Float = 0f, val minY: Float = 0f, val minZ: Float = 0f,
    val maxX: Float = 0f, val maxY: Float = 0f, val maxZ: Float = 0f,
    val uvs: FloatArray? = null // u,v per vertex (may be null)
) {
    fun centerX() = (minX + maxX) / 2f
    fun centerY() = (minY + maxY) / 2f
    fun centerZ() = (minZ + maxZ) / 2f
    fun sizeX() = maxX - minX
    fun sizeY() = maxY - minY
    fun sizeZ() = maxZ - minZ
    fun maxSize() = max(sizeX(), max(sizeY(), sizeZ())).coerceAtLeast(0.001f)
}

object MeshLoader {

    fun load(context: Context, path: String): MeshData? {
        val lower = path.lowercase()
        return try {
            when {
                lower.endsWith(".obj") -> loadObj(context, path)
                lower.endsWith(".glb") -> loadGlb(context, path)
                lower.endsWith(".gltf") -> loadGltf(context, path)
                lower.endsWith(".fbx") -> loadFbxAsObjFallback(context, path) ?: generatePlaceholder()
                else -> loadObj(context, path) ?: loadGlb(context, path)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun openStream(context: Context, path: String): InputStream? {
        return try {
            when {
                path.startsWith("content://") -> context.contentResolver.openInputStream(Uri.parse(path))
                path.startsWith("file://") -> File(Uri.parse(path).path ?: return null).inputStream()
                else -> File(path).inputStream()
            }
        } catch (_: Throwable) { null }
    }

    fun loadObj(context: Context, path: String): MeshData? {
        val input = openStream(context, path) ?: return null
        input.use { stream ->
            val reader = BufferedReader(InputStreamReader(stream))
            val positions = mutableListOf<FloatArray>()
            val normals = mutableListOf<FloatArray>()
            val faceVerts = mutableListOf<Float>() // expanded triangles: pos,norm,pos,norm...
            val facePos = mutableListOf<Float>()
            val faceNorm = mutableListOf<Float>()

            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val l = line!!.trim()
                if (l.isEmpty() || l.startsWith("#")) continue
                val parts = l.split(Regex("\\s+"))
                when (parts[0]) {
                    "v" -> if (parts.size >= 4) positions.add(floatArrayOf(parts[1].toFloatOrNull() ?: 0f, parts[2].toFloatOrNull() ?: 0f, parts[3].toFloatOrNull() ?: 0f))
                    "vn" -> if (parts.size >= 4) normals.add(floatArrayOf(parts[1].toFloatOrNull() ?: 0f, parts[2].toFloatOrNull() ?: 0f, parts[3].toFloatOrNull() ?: 0f))
                    "f" -> {
                        val face = parts.drop(1)
                        val idxs = face.map { tok ->
                            val s = tok.split("/")
                            val vi = s.getOrNull(0)?.toIntOrNull()?.let { if (it > 0) it - 1 else positions.size + it } ?: -1
                            val ni = s.getOrNull(2)?.toIntOrNull()?.let { if (it > 0) it - 1 else normals.size + it } ?: -1
                            Pair(vi, ni)
                        }
                        for (k in 1 until idxs.size - 1) {
                            val tri = listOf(idxs[0], idxs[k], idxs[k + 1])
                            val p0 = positions.getOrNull(tri[0].first) ?: floatArrayOf(0f,0f,0f)
                            val p1 = positions.getOrNull(tri[1].first) ?: floatArrayOf(0f,0f,0f)
                            val p2 = positions.getOrNull(tri[2].first) ?: floatArrayOf(0f,0f,0f)
                            val n0 = normals.getOrNull(tri[0].second)
                            val n1 = normals.getOrNull(tri[1].second)
                            val n2 = normals.getOrNull(tri[2].second)
                            val faceN = if (n0 != null && n1 != null && n2 != null) null else calcNormal(p0,p1,p2)
                            fun add(p: FloatArray, n: FloatArray?) {
                                facePos.add(p[0]); facePos.add(p[1]); facePos.add(p[2])
                                val nn = n ?: faceN ?: floatArrayOf(0f,1f,0f)
                                faceNorm.add(nn[0]); faceNorm.add(nn[1]); faceNorm.add(nn[2])
                            }
                            add(p0,n0); add(p1,n1); add(p2,n2)
                        }
                    }
                }
            }
            if (facePos.isEmpty()) return null
            return buildMeshData(facePos.toFloatArray(), faceNorm.toFloatArray())
        }
    }

    fun loadGlb(context: Context, path: String): MeshData? {
        val input = openStream(context, path) ?: return null
        val bytes = input.use { it.readBytes() }
        if (bytes.size < 20) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = bb.int
        if (magic != 0x46546C67) return null // "glTF"
        val version = bb.int
        val length = bb.int

        var jsonStr: String? = null
        var binData: ByteArray? = null
        while (bb.position() + 8 <= bytes.size) {
            val chunkLen = bb.int
            val chunkType = bb.int
            if (bb.position() + chunkLen > bytes.size) break
            val chunk = ByteArray(chunkLen)
            bb.get(chunk)
            if (chunkType == 0x4E4F534A) { // JSON
                jsonStr = String(chunk, Charsets.UTF_8).trim()
            } else if (chunkType == 0x004E4942) { // BIN
                binData = chunk
            }
        }
        if (jsonStr == null || binData == null) return null
        return parseGltfJson(jsonStr, binData)
    }

    fun loadGltf(context: Context, path: String): MeshData? {
        // Basic .gltf support: read json, and load external bin if present
        val input = openStream(context, path) ?: return null
        val jsonStr = input.use { it.bufferedReader().readText() }
        val json = JSONObject(jsonStr)
        val buffers = json.optJSONArray("buffers")
        var binData: ByteArray? = null
        if (buffers != null && buffers.length() > 0) {
            val uri = buffers.getJSONObject(0).optString("uri", "")
            if (uri.startsWith("data:")) {
                val base64 = uri.substringAfter("base64,")
                binData = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
            } else if (uri.isNotBlank()) {
                // try to load relative to gltf file
                val base = path.substringBeforeLast('/')
                val binPath = "$base/$uri"
                binData = openStream(context, binPath)?.use { it.readBytes() }
            }
        }
        if (binData == null) return null
        return parseGltfJson(jsonStr, binData)
    }

    private fun parseGltfJson(jsonStr: String, binData: ByteArray): MeshData? {
        val json = JSONObject(jsonStr)
        val accessors = json.optJSONArray("accessors") ?: return null
        val bufferViews = json.optJSONArray("bufferViews") ?: return null
        val meshes = json.optJSONArray("meshes") ?: return null
        if (meshes.length() == 0) return null

        val allPos = mutableListOf<Float>()
        val allNorm = mutableListOf<Float>()

        fun readAccessorFloat(accessorIndex: Int): FloatArray {
            val acc = accessors.getJSONObject(accessorIndex)
            val bvIndex = acc.getInt("bufferView")
            val count = acc.getInt("count")
            val type = acc.getString("type")
            val compType = acc.getInt("componentType") // 5126 = FLOAT
            val accOffset = acc.optInt("byteOffset", 0)
            val bv = bufferViews.getJSONObject(bvIndex)
            val bvOffset = bv.optInt("byteOffset", 0)
            val bvStride = bv.optInt("byteStride", 0)
            val components = when (type) { "SCALAR" -> 1; "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT4" -> 16; else -> 3 }
            val out = FloatArray(count * components)
            val bb = ByteBuffer.wrap(binData).order(ByteOrder.LITTLE_ENDIAN)
            val stride = if (bvStride > 0) bvStride else components * 4
            for (i in 0 until count) {
                val base = bvOffset + accOffset + i * stride
                for (c in 0 until components) {
                    val off = base + c * 4
                    if (off + 4 <= binData.size) out[i * components + c] = bb.getFloat(off) else out[i * components + c] = 0f
                }
            }
            return out
        }

        fun readAccessorIndices(accessorIndex: Int): IntArray {
            val acc = accessors.getJSONObject(accessorIndex)
            val bvIndex = acc.getInt("bufferView")
            val count = acc.getInt("count")
            val compType = acc.getInt("componentType")
            val accOffset = acc.optInt("byteOffset", 0)
            val bv = bufferViews.getJSONObject(bvIndex)
            val bvOffset = bv.optInt("byteOffset", 0)
            val bvStride = bv.optInt("byteStride", 0)
            val out = IntArray(count)
            val bb = ByteBuffer.wrap(binData).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                val base = bvOffset + accOffset + if (bvStride > 0) i * bvStride else i * when (compType) { 5123 -> 2; 5125 -> 4; else -> 2 }
                out[i] = when (compType) {
                    5121 -> (binData.getOrNull(base)?.toInt() ?: 0) and 0xFF // UNSIGNED_BYTE
                    5123 -> (bb.getShort(base).toInt() and 0xFFFF) // UNSIGNED_SHORT
                    5125 -> bb.getInt(base) // UNSIGNED_INT
                    else -> (bb.getShort(base).toInt() and 0xFFFF)
                }
            }
            return out
        }

        for (m in 0 until meshes.length()) {
            val mesh = meshes.getJSONObject(m)
            val primitives = mesh.optJSONArray("primitives") ?: continue
            for (p in 0 until primitives.length()) {
                val prim = primitives.getJSONObject(p)
                val attrs = prim.optJSONObject("attributes") ?: continue
                if (!attrs.has("POSITION")) continue
                val pos = readAccessorFloat(attrs.getInt("POSITION"))
                val norm = if (attrs.has("NORMAL")) readAccessorFloat(attrs.getInt("NORMAL")) else FloatArray(pos.size)
                val indices = if (prim.has("indices")) readAccessorIndices(prim.getInt("indices")) else null

                fun emit(i: Int) {
                    val px = pos.getOrNull(i * 3) ?: 0f
                    val py = pos.getOrNull(i * 3 + 1) ?: 0f
                    val pz = pos.getOrNull(i * 3 + 2) ?: 0f
                    allPos.add(px); allPos.add(py); allPos.add(pz)
                    val nx = norm.getOrNull(i * 3) ?: 0f
                    val ny = norm.getOrNull(i * 3 + 1) ?: 1f
                    val nz = norm.getOrNull(i * 3 + 2) ?: 0f
                    allNorm.add(nx); allNorm.add(ny); allNorm.add(nz)
                }

                if (indices != null) {
                    for (idx in indices) {
                        val i = idx.coerceIn(0, (pos.size / 3) - 1)
                        emit(i)
                    }
                } else {
                    for (i in 0 until (pos.size / 3)) emit(i)
                }

                // If normals were missing, compute per-triangle
                if (!attrs.has("NORMAL")) {
                    val start = allPos.size - (if (indices != null) indices.size * 3 else pos.size)
                    var i = start
                    while (i + 8 < allPos.size) {
                        val p0 = floatArrayOf(allPos[i], allPos[i+1], allPos[i+2])
                        val p1 = floatArrayOf(allPos[i+3], allPos[i+4], allPos[i+5])
                        val p2 = floatArrayOf(allPos[i+6], allPos[i+7], allPos[i+8])
                        val n = calcNormal(p0,p1,p2)
                        for (k in 0..2) { allNorm[i + k*3] = n[0]; allNorm[i + k*3 + 1] = n[1]; allNorm[i + k*3 + 2] = n[2] }
                        i += 9
                    }
                }
            }
        }

        if (allPos.isEmpty()) return null
        // Cap to avoid OOM on huge models
        val maxVerts = 120000
        val finalPos: FloatArray
        val finalNorm: FloatArray
        if (allPos.size / 3 > maxVerts) {
            finalPos = allPos.take(maxVerts * 3).toFloatArray()
            finalNorm = allNorm.take(maxVerts * 3).toFloatArray()
        } else {
            finalPos = allPos.toFloatArray()
            finalNorm = allNorm.toFloatArray()
        }
        return buildMeshData(finalPos, finalNorm)
    }

    private fun loadFbxAsObjFallback(context: Context, path: String): MeshData? {
        // FBX is complex; try to detect ASCII FBX and parse vertices/polygon indices minimally.
        val input = openStream(context, path) ?: return null
        val bytes = input.use { it.readBytes() }
        val text = try { String(bytes, Charsets.UTF_8) } catch (_: Throwable) { return null }
        if (!text.contains("FBX") && !text.contains("Vertices:")) return null
        // ASCII FBX attempt
        try {
            val verts = Regex("Vertices:\\s*\\*\\d+\\s*\\{\\s*a:\\s*([^}]+)\\}", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
            val indicesRaw = Regex("PolygonVertexIndex:\\s*\\*\\d+\\s*\\{\\s*a:\\s*([^}]+)\\}", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
            if (verts != null && indicesRaw != null) {
                val v = verts.split(',').mapNotNull { it.trim().toFloatOrNull() }
                val idx = indicesRaw.split(',').mapNotNull { it.trim().toIntOrNull() }
                val positions = mutableListOf<FloatArray>()
                var i = 0
                while (i + 2 < v.size) { positions.add(floatArrayOf(v[i], v[i+1], v[i+2])); i += 3 }
                val allPos = mutableListOf<Float>()
                val allNorm = mutableListOf<Float>()
                val poly = mutableListOf<Int>()
                for (raw in idx) {
                    val isEnd = raw < 0
                    val index = if (isEnd) (-raw - 1) else raw
                    poly.add(index)
                    if (isEnd) {
                        for (k in 1 until poly.size - 1) {
                            val tri = listOf(poly[0], poly[k], poly[k+1])
                            val p0 = positions.getOrNull(tri[0]) ?: floatArrayOf(0f,0f,0f)
                            val p1 = positions.getOrNull(tri[1]) ?: floatArrayOf(0f,0f,0f)
                            val p2 = positions.getOrNull(tri[2]) ?: floatArrayOf(0f,0f,0f)
                            val n = calcNormal(p0,p1,p2)
                            for (p in listOf(p0,p1,p2)) { allPos.add(p[0]); allPos.add(p[1]); allPos.add(p[2]); allNorm.add(n[0]); allNorm.add(n[1]); allNorm.add(n[2]) }
                        }
                        poly.clear()
                    }
                }
                if (allPos.isNotEmpty()) return buildMeshData(allPos.toFloatArray(), allNorm.toFloatArray())
            }
        } catch (_: Throwable) { }
        return null
    }

    fun generatePlaceholder(): MeshData {
        // simple cube
        val p = arrayOf(
            floatArrayOf(-1f,-1f, 1f), floatArrayOf(1f,-1f, 1f), floatArrayOf(1f,1f, 1f), floatArrayOf(-1f,1f, 1f),
            floatArrayOf(-1f,-1f,-1f), floatArrayOf(-1f,1f,-1f), floatArrayOf(1f,1f,-1f), floatArrayOf(1f,-1f,-1f)
        )
        val faces = listOf(
            listOf(0,1,2,3), listOf(4,5,6,7), listOf(3,2,6,5), listOf(4,7,1,0), listOf(1,7,6,2), listOf(4,0,3,5)
        )
        val pos = mutableListOf<Float>()
        val norm = mutableListOf<Float>()
        for (f in faces) {
            val p0 = p[f[0]]; val p1 = p[f[1]]; val p2 = p[f[2]]
            val n = calcNormal(p0,p1,p2)
            for (tri in listOf(listOf(f[0],f[1],f[2]), listOf(f[0],f[2],f[3]))) {
                for (idx in tri) {
                    pos.add(p[idx][0]); pos.add(p[idx][1]); pos.add(p[idx][2])
                    norm.add(n[0]); norm.add(n[1]); norm.add(n[2])
                }
            }
        }
        return buildMeshData(pos.toFloatArray(), norm.toFloatArray())
    }

    private fun calcNormal(a: FloatArray, b: FloatArray, c: FloatArray): FloatArray {
        val ux = b[0]-a[0]; val uy = b[1]-a[1]; val uz = b[2]-a[2]
        val vx = c[0]-a[0]; val vy = c[1]-a[1]; val vz = c[2]-a[2]
        var nx = uy*vz - uz*vy
        var ny = uz*vx - ux*vz
        var nz = ux*vy - uy*vx
        val len = kotlin.math.sqrt(nx*nx + ny*ny + nz*nz).coerceAtLeast(0.00001f)
        nx /= len; ny /= len; nz /= len
        return floatArrayOf(nx, ny, nz)
    }

    fun buildMeshData(positions: FloatArray, normals: FloatArray): MeshData {
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        var i = 0
        while (i < positions.size) {
            val x = positions[i]; val y = positions[i+1]; val z = positions[i+2]
            if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
            if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
            i += 3
        }
        return MeshData(positions, normals, null, positions.size / 3, minX, minY, minZ, maxX, maxY, maxZ)
    }
}
