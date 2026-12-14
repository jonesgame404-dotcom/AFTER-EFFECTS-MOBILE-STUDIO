package com.aftereffects.mobilestudio.engine

import android.content.Context
import android.net.Uri
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

data class ObjData(
    val vertices: List<FloatArray>,
    val faces: List<IntArray>
)

object ObjLoader {
    fun load(context: Context, path: String): ObjData? {
        return try {
            val input = when {
                path.startsWith("content://") -> context.contentResolver.openInputStream(Uri.parse(path))
                path.startsWith("file://") -> File(Uri.parse(path).path ?: return null).inputStream()
                else -> File(path).inputStream()
            } ?: return null
            input.use { stream ->
                val reader = BufferedReader(InputStreamReader(stream))
                val verts = mutableListOf<FloatArray>()
                val faces = mutableListOf<IntArray>()
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val l = line!!.trim()
                    if (l.startsWith("v ")) {
                        val parts = l.split(Regex("\\s+"))
                        if (parts.size >= 4) {
                            verts.add(floatArrayOf(
                                parts[1].toFloatOrNull() ?: 0f,
                                parts[2].toFloatOrNull() ?: 0f,
                                parts[3].toFloatOrNull() ?: 0f
                            ))
                        }
                    } else if (l.startsWith("f ")) {
                        val parts = l.split(Regex("\\s+")).drop(1)
                        val idx = parts.mapNotNull { tok ->
                            val s = tok.split("/")[0]
                            val i = s.toIntOrNull() ?: return@mapNotNull null
                            // OBJ is 1-based; negative supported
                            if (i > 0) i - 1 else (verts.size + i)
                        }.filter { it >= 0 && it < verts.size }
                        if (idx.size >= 3) {
                            // triangulate fan
                            for (k in 1 until idx.size - 1) {
                                faces.add(intArrayOf(idx[0], idx[k], idx[k + 1]))
                            }
                        }
                    }
                }
                ObjData(verts, faces)
            }
        } catch (_: Throwable) {
            null
        }
    }
}
