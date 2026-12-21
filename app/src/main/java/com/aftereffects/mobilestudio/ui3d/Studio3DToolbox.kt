package com.aftereffects.mobilestudio.ui3d

import android.content.Context
import android.graphics.Color
import android.opengl.Matrix
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.aftereffects.mobilestudio.model.*
import java.io.File
import java.io.FileWriter
import kotlin.math.*

/**
 * Real modelling / creation / object-management / viewport tool implementations.
 * Every entry performs a genuine geometry or scene operation — no placeholders.
 */
class Studio3DToolbox(
    private val ctx: Context,
    private val scene: Scene3DState,
    private val glViewport: GLViewportView,
    private val host: Host
) {

    interface Host {
        fun currentComp(): Composition
        fun selectedObjectId(): String?
        fun selectObject(id: String?)
        fun refreshPanels()
        fun pushUndo()
        fun persistMesh(layerId: String, mesh: MeshData)
        fun editedMesh(layerId: String): MeshData?
    }

    // ---------------- edit state ----------------
    val editMeshes = HashMap<String, EditableMesh>()
    var editMode = false
    var elementMode = 1 // 1 vertex, 2 edge, 3 face
    var multiSelect = true

    // spline drawing state
    private var splinePoints: ArrayList<FloatArray>? = null

    // clipboard for objects
    private var clipboardLayerJson: String? = null

    // ---------------- mode ----------------

    fun toggleEditMode() {
        val obj = selectedObj()
        if (obj == null || obj.isCamera || obj.isLight) {
            toast("Select a 3D object first")
            return
        }
        if (!editMode) {
            editMode = true
            val em = editMeshes.getOrPut(obj.id) { EditableMesh.fromMeshData(obj.mesh ?: return@getOrPut MeshPrimitives.cube()) }
            em.clearSelection()
            toast("Edit Mode: tap elements to select, drag to move")
        } else {
            commitMesh(obj)
            editMode = false
            toast("Object Mode")
        }
        updateOverlays()
        host.refreshPanels()
        glViewport.requestRender()
    }

    fun commitMesh(obj: SceneObject3D) {
        val em = editMeshes[obj.id] ?: return
        val md = em.toMeshData(obj.smoothShaded)
        obj.mesh = md
        obj.meshGen++
        obj.layerRef?.let { host.persistMesh(it.id, md) }
    }

    // ---------------- viewport tap picking ----------------

    fun handleTap(x: Float, y: Float, viewW: Int, viewH: Int): Boolean {
        if (splinePoints != null) {
            val world = screenToGround(x, y, viewW, viewH)
            splinePoints!!.add(world)
            updateOverlays()
            glViewport.requestRender()
            toast("Spline point added (${splinePoints!!.size}). Long-press to finish.")
            return true
        }
        if (editMode) {
            val obj = selectedObj() ?: return false
            val em = editMeshes[obj.id] ?: return false
            pickElement(em, obj, x, y, viewW, viewH)
            updateOverlays()
            glViewport.requestRender()
            return true
        }
        pickObjectAt(x, y, viewW, viewH)
        return true
    }

    /** Accurate object picking: nearest projected object center / marker within tap radius. */
    fun pickObjectAt(x: Float, y: Float, viewW: Int, viewH: Int) {
        val vp = buildViewProj(viewW, viewH)
        val ident = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        var best: SceneObject3D? = null
        var bestD = 60f * ctx.resources.displayMetrics.density / 2.5f
        for (obj in scene.objects) {
            if (!obj.visible) continue
            val p = if (obj.mesh != null) {
                // project the object's bounds center in world space
                val md = obj.mesh!!
                val model = buildModel(obj, md)
                projectPoint(vp, model, md.centerX(), (md.minY + md.maxY) / 2f, md.centerZ(), viewW, viewH)
            } else {
                projectPoint(vp, ident, obj.positionX, obj.positionY, obj.positionZ, viewW, viewH)
            }
            if (p[2] > 1f) continue
            val d = hypot(p[0] - x, p[1] - y)
            if (d < bestD) { bestD = d; best = obj }
        }
        if (best != null) {
            host.selectObject(best.id)
            updateOverlays()
            host.refreshPanels()
            glViewport.requestRender()
        }
    }

    fun handleLongPress(x: Float, y: Float, viewW: Int, viewH: Int) {
        if (splinePoints != null) {
            finishSpline()
            return
        }
        showViewportContextMenu()
    }

    private fun buildViewProj(viewW: Int, viewH: Int): FloatArray {
        val proj = FloatArray(16); val view = FloatArray(16); val vp = FloatArray(16)
        val ratio = viewW.toFloat() / viewH.coerceAtLeast(1).toFloat()
        if (scene.orthoMode) {
            val halfH = scene.cameraDistance * tan(Math.toRadians(scene.cameraFov / 2.0)).toFloat() * 0.5f
            Matrix.orthoM(proj, 0, -halfH * ratio, halfH * ratio, -halfH, halfH, 0.1f, 200f)
        } else {
            Matrix.perspectiveM(proj, 0, scene.cameraFov, ratio, 0.1f, 200f)
        }
        val yaw = Math.toRadians(scene.cameraYaw.toDouble())
        val pitch = Math.toRadians(scene.cameraPitch.toDouble())
        val camX = (scene.cameraDistance * cos(pitch) * sin(yaw) + scene.cameraPanX).toFloat()
        val camY = (scene.cameraDistance * sin(pitch) + scene.cameraPanY).toFloat()
        val camZ = (scene.cameraDistance * cos(pitch) * cos(yaw)).toFloat()
        Matrix.setLookAtM(view, 0, camX, camY, camZ, scene.cameraPanX, scene.cameraPanY, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        return vp
    }

    private fun buildModel(obj: SceneObject3D, mesh: MeshData): FloatArray {
        val m = FloatArray(16)
        Matrix.setIdentityM(m, 0)
        Matrix.translateM(m, 0, obj.positionX, obj.positionY, obj.positionZ)
        Matrix.rotateM(m, 0, obj.rotationX, 1f, 0f, 0f)
        Matrix.rotateM(m, 0, obj.rotationY, 0f, 1f, 0f)
        Matrix.rotateM(m, 0, obj.rotationZ, 0f, 0f, 1f)
        Matrix.scaleM(m, 0, obj.scaleX, obj.scaleY, obj.scaleZ)
        val ms = mesh.maxSize().coerceAtLeast(0.0001f)
        val ns = 2f / ms
        Matrix.scaleM(m, 0, ns, ns, ns)
        Matrix.translateM(m, 0, -mesh.centerX(), -mesh.minY, -mesh.centerZ())
        return m
    }

    private fun projectPoint(vp: FloatArray, model: FloatArray, px: Float, py: Float, pz: Float, viewW: Int, viewH: Int): FloatArray {
        val mvp = FloatArray(16)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        val pt = floatArrayOf(px, py, pz, 1f)
        val out = FloatArray(4)
        Matrix.multiplyMV(out, 0, mvp, 0, pt, 0)
        val w = out[3].coerceAtLeast(1e-5f)
        return floatArrayOf((out[0] / w * 0.5f + 0.5f) * viewW, (0.5f - out[1] / w * 0.5f) * viewH, out[2] / w)
    }

    private fun pickElement(em: EditableMesh, obj: SceneObject3D, x: Float, y: Float, viewW: Int, viewH: Int) {
        val vp = buildViewProj(viewW, viewH)
        val mesh = obj.mesh ?: return
        val model = buildModel(obj, mesh)
        val thresh = 32f * ctx.resources.displayMetrics.density / 2.5f
        if (!multiSelect) em.clearSelection()
        when (elementMode) {
            1 -> {
                var best = -1; var bestD = thresh
                for (i in 0 until em.vertexCount) {
                    val p = projectPoint(vp, model, em.px[i], em.py[i], em.pz[i], viewW, viewH)
                    if (p[2] > 1f) continue
                    val d = hypot(p[0] - x, p[1] - y)
                    if (d < bestD) { bestD = d; best = i }
                }
                if (best >= 0) {
                    if (em.selVerts.contains(best)) em.selVerts.remove(best) else em.selVerts.add(best)
                }
            }
            2 -> {
                var best: Long? = null; var bestD = thresh
                for (k in em.buildAllEdges()) {
                    val a = EditableMesh.ekeyLo(k); val b = EditableMesh.ekeyHi(k)
                    val pa = projectPoint(vp, model, em.px[a], em.py[a], em.pz[a], viewW, viewH)
                    val pb = projectPoint(vp, model, em.px[b], em.py[b], em.pz[b], viewW, viewH)
                    val d = pointSegDist(x, y, pa[0], pa[1], pb[0], pb[1])
                    if (d < bestD) { bestD = d; best = k }
                }
                best?.let {
                    if (em.selEdges.contains(it)) em.selEdges.remove(it) else em.selEdges.add(it)
                }
            }
            3 -> {
                var best = -1; var bestDepth = Float.MAX_VALUE
                for (t in 0 until em.triangleCount) {
                    val a = em.faces[t * 3]; val b = em.faces[t * 3 + 1]; val c = em.faces[t * 3 + 2]
                    val pa = projectPoint(vp, model, em.px[a], em.py[a], em.pz[a], viewW, viewH)
                    val pb = projectPoint(vp, model, em.px[b], em.py[b], em.pz[b], viewW, viewH)
                    val pc = projectPoint(vp, model, em.px[c], em.py[c], em.pz[c], viewW, viewH)
                    if (pointInTri(x, y, pa, pb, pc)) {
                        val depth = (pa[2] + pb[2] + pc[2]) / 3f
                        if (depth < bestDepth) { bestDepth = depth; best = t }
                    }
                }
                if (best >= 0) {
                    if (em.selFaces.contains(best)) em.selFaces.remove(best) else em.selFaces.add(best)
                }
            }
        }
    }

    private fun pointSegDist(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x2 - x1; val dy = y2 - y1
        val len2 = dx * dx + dy * dy
        if (len2 < 1e-6f) return hypot(px - x1, py - y1)
        val t = (((px - x1) * dx + (py - y1) * dy) / len2).coerceIn(0f, 1f)
        return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
    }

    private fun pointInTri(px: Float, py: Float, a: FloatArray, b: FloatArray, c: FloatArray): Boolean {
        val d1 = (px - b[0]) * (a[1] - b[1]) - (a[0] - b[0]) * (py - b[1])
        val d2 = (px - c[0]) * (b[1] - c[1]) - (b[0] - c[0]) * (py - c[1])
        val d3 = (px - a[0]) * (c[1] - a[1]) - (c[0] - a[0]) * (py - a[1])
        val neg = (d1 < 0) || (d2 < 0) || (d3 < 0)
        val pos = (d1 > 0) || (d2 > 0) || (d3 > 0)
        return !(neg && pos)
    }

    private fun screenToGround(x: Float, y: Float, viewW: Int, viewH: Int): FloatArray {
        // approximate: unproject to y=0 plane
        val vp = buildViewProj(viewW, viewH)
        val inv = FloatArray(16)
        Matrix.invertM(inv, 0, vp, 0)
        val nx = (x / viewW) * 2f - 1f
        val ny = 1f - (y / viewH) * 2f
        val near = FloatArray(4); val far = FloatArray(4)
        Matrix.multiplyMV(near, 0, inv, 0, floatArrayOf(nx, ny, -1f, 1f), 0)
        Matrix.multiplyMV(far, 0, inv, 0, floatArrayOf(nx, ny, 1f, 1f), 0)
        for (i in 0..2) { near[i] /= near[3]; far[i] /= far[3] }
        val dy = far[1] - near[1]
        if (abs(dy) < 1e-6f) return floatArrayOf(near[0], 0f, near[2])
        val t = -near[1] / dy
        return floatArrayOf(near[0] + (far[0] - near[0]) * t, 0f, near[2] + (far[2] - near[2]) * t)
    }

    // ---------------- element drag ----------------

    fun dragElements(dx: Float, dy: Float, mode: String): Boolean {
        if (!editMode) return false
        val obj = selectedObj() ?: return false
        val em = editMeshes[obj.id] ?: return false
        if (em.selVerts.isEmpty() && em.selEdges.isEmpty() && em.selFaces.isEmpty()) return false
        when (mode) {
            "scale" -> {
                val s = 1f + (-dy) * 0.004f
                em.scaleSelection(s, s, s)
            }
            "rotate" -> {
                em.rotateSelectionAroundCenter(0f, dx * 0.5f, dy * 0.5f)
            }
            else -> {
                em.translateSelection(dx * 0.012f, -dy * 0.012f, 0f)
            }
        }
        commitMesh(obj)
        updateOverlays()
        return true
    }

    // ---------------- selection overlays ----------------

    fun updateOverlays() {
        val obj = selectedObj()
        if (obj == null || !editMode) {
            scene.overlayLines = null
            scene.overlayPoints = null
            return
        }
        val em = editMeshes[obj.id] ?: return
        val mesh = obj.mesh ?: return
        val model = buildModel(obj, mesh)
        val lines = ArrayList<Float>()
        val pts = ArrayList<Float>()
        fun w(i: Int): FloatArray {
            val r = FloatArray(4)
            Matrix.multiplyMV(r, 0, model, 0, floatArrayOf(em.px[i], em.py[i], em.pz[i], 1f), 0)
            return r
        }
        for (i in em.selVerts) {
            if (i >= em.vertexCount) continue
            val p = w(i); pts.add(p[0]); pts.add(p[1]); pts.add(p[2])
        }
        for (k in em.selEdges) {
            val a = EditableMesh.ekeyLo(k); val b = EditableMesh.ekeyHi(k)
            if (a >= em.vertexCount || b >= em.vertexCount) continue
            val pa = w(a); val pb = w(b)
            lines.addAll(listOf(pa[0], pa[1], pa[2], pb[0], pb[1], pb[2]))
        }
        for (t in em.selFaces) {
            if (t >= em.triangleCount) continue
            val tri = intArrayOf(em.faces[t * 3], em.faces[t * 3 + 1], em.faces[t * 3 + 2])
            for (e in 0..2) {
                val pa = w(tri[e]); val pb = w(tri[(e + 1) % 3])
                lines.addAll(listOf(pa[0], pa[1], pa[2], pb[0], pb[1], pb[2]))
            }
            // centroid point
            val c = FloatArray(3)
            for (i in tri) { val p = w(i); c[0] += p[0]; c[1] += p[1]; c[2] += p[2] }
            pts.add(c[0] / 3); pts.add(c[1] / 3); pts.add(c[2] / 3)
        }
        scene.overlayLines = if (lines.isEmpty()) null else lines.toFloatArray()
        scene.overlayPoints = if (pts.isEmpty()) null else pts.toFloatArray()
        scene.overlayLineColor = floatArrayOf(1f, 0.85f, 0.1f, 1f)
    }

    /** Bounding-box measurement overlay for the selected object. */
    fun updateMeasurementOverlay() {
        if (!scene.showMeasurements) {
            if (!editMode) { scene.overlayLines = null }
            return
        }
        val obj = selectedObj() ?: return
        val md = obj.mesh ?: return
        val model = buildModel(obj, md)
        val minX = md.minX; val maxX = md.maxX; val minY = md.minY; val maxY = md.maxY; val minZ = md.minZ; val maxZ = md.maxZ
        val corners = arrayOf(
            floatArrayOf(minX, minY, minZ), floatArrayOf(maxX, minY, minZ), floatArrayOf(maxX, maxY, minZ), floatArrayOf(minX, maxY, minZ),
            floatArrayOf(minX, minY, maxZ), floatArrayOf(maxX, minY, maxZ), floatArrayOf(maxX, maxY, maxZ), floatArrayOf(minX, maxY, maxZ)
        )
        val edges = listOf(0 to 1, 1 to 2, 2 to 3, 3 to 0, 4 to 5, 5 to 6, 6 to 7, 7 to 4, 0 to 4, 1 to 5, 2 to 6, 3 to 7)
        val lines = ArrayList<Float>()
        for ((a, b) in edges) {
            val ra = FloatArray(4); val rb = FloatArray(4)
            Matrix.multiplyMV(ra, 0, model, 0, floatArrayOf(corners[a][0], corners[a][1], corners[a][2], 1f), 0)
            Matrix.multiplyMV(rb, 0, model, 0, floatArrayOf(corners[b][0], corners[b][1], corners[b][2], 1f), 0)
            lines.addAll(listOf(ra[0], ra[1], ra[2], rb[0], rb[1], rb[2]))
        }
        if (!editMode) {
            scene.overlayLines = lines.toFloatArray()
            scene.overlayLineColor = floatArrayOf(0.3f, 1f, 0.9f, 1f)
        }
    }

    // ---------------- menus ----------------

    fun showToolsMenu() {
        val items = arrayOf(
            "— MODE —",
            "Edit Mode / Object Mode",
            "Select: Vertices", "Select: Edges", "Select: Faces",
            "Select All", "Deselect", "Invert Selection",
            "— MODEL —",
            "Extrude", "Inset", "Bevel", "Subdivide", "Loop Cut", "Knife Cut",
            "Merge Vertices", "Separate Faces", "Bridge Edges", "Fill Hole",
            "Smooth", "Shade Flat", "Shade Smooth",
            "Mirror", "Array", "Boolean", "Delete Elements",
            "Transform Selection (Move/Rotate/Scale)",
            "UV: Box Projection", "UV: Spherical", "UV: Cylindrical",
            "— CREATE —",
            "Cube", "Sphere", "Cylinder", "Cone", "Torus", "Plane", "Disc", "N-Gon Prism", "Tube",
            "3D Text", "Spline / Curve Tube",
            "Extruded Shape…", "Line (extruded)",
            "— OBJECT —",
            "Duplicate Object", "Delete Object", "Rename", "Hide / Show", "Lock / Unlock",
            "Parent To…", "Unparent", "Group (Parent to Null)", "Ungroup",
            "Align…", "Distribute", "Pivot/Origin…",
            "Copy", "Paste",
            "Export OBJ", "Export Scene OBJ"
        )
        AlertDialog.Builder(ctx)
            .setTitle("Tools")
            .setItems(items) { _, i -> runTool(items[i]) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun runTool(name: String) {
        when (name) {
            "— MODE —", "— MODEL —", "— CREATE —", "— OBJECT —" -> {}
            "Edit Mode / Object Mode" -> toggleEditMode()
            "Select: Vertices" -> { elementMode = 1; toast("Vertex select") }
            "Select: Edges" -> { elementMode = 2; toast("Edge select") }
            "Select: Faces" -> { elementMode = 3; toast("Face select") }
            "Select All" -> withEditMesh { it.selectAll(); updateOverlays(); glViewport.requestRender() }
            "Deselect" -> withEditMesh { it.clearSelection(); updateOverlays(); glViewport.requestRender() }
            "Invert Selection" -> withEditMesh { em ->
                val newSel = (0 until em.triangleCount).filterNot { em.selFaces.contains(it) }.toHashSet()
                em.selFaces.clear(); em.selFaces.addAll(newSel)
                updateOverlays(); glViewport.requestRender()
            }
            "Extrude" -> numDialog("Extrude distance", 0.3f) { v -> withEditMesh { it.extrudeSelectedFaces(v); finishEdit() } }
            "Inset" -> numDialog("Inset amount (0-0.5)", 0.2f) { v -> withEditMesh { it.insetSelectedFaces(v); finishEdit() } }
            "Bevel" -> numDialog("Bevel width", 0.12f) { v -> withEditMesh { it.bevelSelectedEdges(v); finishEdit() } }
            "Subdivide" -> withEditMesh { it.subdivideSelectedFaces(); finishEdit() }
            "Loop Cut" -> withEditMesh { it.loopCutSelectedEdge(0.1f); finishEdit() }
            "Knife Cut" -> knifeDialog()
            "Merge Vertices" -> mergeDialog()
            "Separate Faces" -> withEditMesh { em ->
                val out = em.separateSelectedFaces(true)
                if (out.triangleCount > 0) {
                    val layer = newLayerFromMesh("Separated", out.toMeshData())
                    toast("Separated into '${layer.name}'")
                }
                finishEdit()
            }
            "Bridge Edges" -> withEditMesh { it.bridgeSelectedEdges(); finishEdit() }
            "Fill Hole" -> withEditMesh { it.fillSelection(); finishEdit() }
            "Smooth" -> numDialog("Smooth iterations (1-10)", 2f) { v -> withEditMesh { it.smoothMesh(v.toInt().coerceIn(1, 10), 0.5f); finishEdit() } }
            "Shade Flat" -> { selectedObj()?.let { it.smoothShaded = false; commitMesh(it); finishEdit(); toast("Shade Flat") } }
            "Shade Smooth" -> { selectedObj()?.let { it.smoothShaded = true; commitMesh(it); finishEdit(); toast("Shade Smooth") } }
            "Mirror" -> mirrorDialog()
            "Array" -> arrayDialog()
            "Boolean" -> booleanDialog()
            "Delete Elements" -> withEditMesh { em ->
                // remove selected faces
                if (em.selFaces.isNotEmpty()) {
                    val keep = ArrayList<Int>()
                    var t = 0; var ti = 0
                    while (t < em.faces.size) {
                        if (!em.selFaces.contains(ti)) keep.addAll(listOf(em.faces[t], em.faces[t + 1], em.faces[t + 2]))
                        t += 3; ti++
                    }
                    em.faces.clear(); em.faces.addAll(keep)
                    em.selFaces.clear()
                } else if (em.selVerts.isNotEmpty()) {
                    val vs = em.selVerts
                    val keep = ArrayList<Int>()
                    var t = 0
                    while (t < em.faces.size) {
                        if (!vs.contains(em.faces[t]) && !vs.contains(em.faces[t + 1]) && !vs.contains(em.faces[t + 2]))
                            keep.addAll(listOf(em.faces[t], em.faces[t + 1], em.faces[t + 2]))
                        t += 3
                    }
                    em.faces.clear(); em.faces.addAll(keep)
                    em.selVerts.clear()
                }
                finishEdit()
            }
            "Transform Selection (Move/Rotate/Scale)" -> transformSelectionDialog()
            "UV: Box Projection" -> withEditMesh { it.autoUV(0); finishEdit(); toast("Box UV projection applied") }
            "UV: Spherical" -> withEditMesh { it.autoUV(1); finishEdit(); toast("Spherical UV projection applied") }
            "UV: Cylindrical" -> withEditMesh { it.autoUV(2); finishEdit(); toast("Cylindrical UV projection applied") }
            // ---- create ----
            "Cube" -> newLayerFromMesh("Cube", MeshPrimitives.cube())
            "Sphere" -> newLayerFromMesh("Sphere", MeshPrimitives.sphere())
            "Cylinder" -> newLayerFromMesh("Cylinder", MeshPrimitives.cylinder())
            "Cone" -> newLayerFromMesh("Cone", MeshPrimitives.cone())
            "Torus" -> newLayerFromMesh("Torus", MeshPrimitives.torus())
            "Plane" -> newLayerFromMesh("Plane", MeshPrimitives.plane())
            "Disc" -> newLayerFromMesh("Disc", MeshPrimitives.disc())
            "N-Gon Prism" -> numDialog("Sides (3-24)", 6f) { v -> newLayerFromMesh("N-Gon", MeshPrimitives.ngonPrism(v.toInt().coerceIn(3, 24))) }
            "Tube" -> newLayerFromMesh("Tube", MeshPrimitives.tube())
            "3D Text" -> text3DDialog()
            "Spline / Curve Tube" -> startSpline()
            "Extruded Shape…" -> shapeDialog()
            "Line (extruded)" -> newLayerFromMesh("Line", MeshPrimitives.extrude2D(listOf(-0.9f to -0.05f, 0.9f to -0.05f, 0.9f to 0.05f, -0.9f to 0.05f), 0.12f))
            // ---- object ----
            "Duplicate Object" -> duplicateSelected()
            "Delete Object" -> deleteSelected()
            "Rename" -> renameSelected()
            "Hide / Show" -> { val l = selectedLayer(); if (l != null) { l.visible = !l.visible; scene.objects.find { it.id == l.id }?.visible = l.visible; host.refreshPanels(); glViewport.requestRender(); host.pushUndo() } }
            "Lock / Unlock" -> { val l = selectedLayer(); if (l != null) { l.locked = !l.locked; scene.objects.find { it.id == l.id }?.locked = l.locked; host.refreshPanels(); host.pushUndo() } }
            "Parent To…" -> parentDialog()
            "Unparent" -> { val l = selectedLayer(); if (l != null) { l.parentId = null; host.refreshPanels(); host.pushUndo(); toast("Unparented") } }
            "Group (Parent to Null)" -> groupSelected()
            "Ungroup" -> ungroupSelected()
            "Align…" -> alignDialog()
            "Distribute" -> distribute()
            "Pivot/Origin…" -> pivotDialog()
            "Copy" -> copySelected()
            "Paste" -> pasteClipboard()
            "Export OBJ" -> exportObj(selectedObj(), sceneOnly = false)
            "Export Scene OBJ" -> exportObj(null, sceneOnly = true)
        }
    }

    // ---------------- edit helpers ----------------

    private fun withEditMesh(block: (EditableMesh) -> Unit) {
        if (!editMode) { toast("Enter Edit Mode first (Tools > Edit Mode)"); return }
        val obj = selectedObj() ?: return
        val em = editMeshes[obj.id] ?: return
        block(em)
    }

    private fun finishEdit() {
        val obj = selectedObj() ?: return
        commitMesh(obj)
        updateOverlays()
        host.pushUndo()
        glViewport.requestRender()
    }

    private fun numDialog(title: String, default: Float, onOk: (Float) -> Unit) {
        val input = EditText(ctx)
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        input.setText(default.toString())
        val pad = (16 * ctx.resources.displayMetrics.density).toInt()
        val wrap = LinearLayout(ctx)
        wrap.setPadding(pad, pad / 2, pad, 0)
        wrap.addView(input)
        AlertDialog.Builder(ctx).setTitle(title).setView(wrap)
            .setPositiveButton("Apply") { _, _ ->
                val v = input.text.toString().toFloatOrNull() ?: default
                onOk(v)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun knifeDialog() {
        val opts = arrayOf("Cut along X plane", "Cut along Y plane", "Cut along Z plane")
        AlertDialog.Builder(ctx).setTitle("Knife Cut — plane at origin (moves selection)")
            .setItems(opts) { _, i ->
                withEditMesh { em ->
                    when (i) {
                        0 -> em.cutByPlane(1f, 0f, 0f, 0f)
                        1 -> em.cutByPlane(0f, 1f, 0f, 0f)
                        else -> em.cutByPlane(0f, 0f, 1f, 0f)
                    }
                    finishEdit()
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun mergeDialog() {
        val opts = arrayOf("At Center", "At First Vertex", "At Last Vertex")
        AlertDialog.Builder(ctx).setTitle("Merge Selected Vertices").setItems(opts) { _, i ->
            withEditMesh { it.mergeSelectedVerts(i); finishEdit() }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun mirrorDialog() {
        val opts = arrayOf("Mirror X", "Mirror Y", "Mirror Z", "Mirror X (merge center)", "Mirror Y (merge center)", "Mirror Z (merge center)")
        AlertDialog.Builder(ctx).setTitle("Mirror").setItems(opts) { _, i ->
            val axis = i % 3
            val merge = i >= 3
            // mirror operates on the whole mesh
            val obj = selectedObj() ?: return@setItems
            val em = editMeshes[obj.id] ?: return@setItems
            em.mirrorAxis(axis, merge)
            finishEdit()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun arrayDialog() {
        val input = EditText(ctx)
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.setText("3")
        val input2 = EditText(ctx)
        input2.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        input2.setText("1.2")
        val lay = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 0) }
        lay.addView(TextView(ctx).apply { text = "Copies (1-50)" })
        lay.addView(input)
        lay.addView(TextView(ctx).apply { text = "Offset along X" })
        lay.addView(input2)
        AlertDialog.Builder(ctx).setTitle("Array").setView(lay)
            .setPositiveButton("Apply") { _, _ ->
                val count = input.text.toString().toIntOrNull()?.coerceIn(1, 50) ?: 3
                val off = input2.text.toString().toFloatOrNull() ?: 1.2f
                withEditMesh { it.arrayCopies(count, off, 0f, 0f); finishEdit() }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun booleanDialog() {
        val obj = selectedObj() ?: run { toast("Select an object first"); return }
        val others = scene.objects.filter { !it.isCamera && !it.isLight && it.id != obj.id && it.mesh != null }
        if (others.isEmpty()) { toast("Add another 3D object for the boolean"); return }
        val names = others.map { it.name }.toTypedArray()
        AlertDialog.Builder(ctx).setTitle("Boolean — pick second object")
            .setItems(names) { _, idx ->
                val other = others[idx]
                AlertDialog.Builder(ctx).setTitle("Operation")
                    .setItems(arrayOf("Union", "Difference (this − other)", "Intersect")) { _, op ->
                        performBoolean(obj, other, op)
                    }.setNegativeButton("Cancel", null).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun performBoolean(obj: SceneObject3D, other: SceneObject3D, op: Int) {
        toast("Boolean running…")
        val emA = editMeshes[obj.id] ?: EditableMesh.fromMeshData(obj.mesh!!)
        val emB = EditableMesh.fromMeshData(other.mesh!!)
        // move B into A's local space
        val mA = buildModel(obj, obj.mesh!!)
        val mB = buildModel(other, other.mesh!!)
        val invA = FloatArray(16)
        Matrix.invertM(invA, 0, mA, 0)
        val bToA = FloatArray(16)
        Matrix.multiplyMM(bToA, 0, invA, 0, mB, 0)
        for (i in 0 until emB.vertexCount) {
            val r = FloatArray(4)
            Matrix.multiplyMV(r, 0, bToA, 0, floatArrayOf(emB.px[i], emB.py[i], emB.pz[i], 1f), 0)
            emB.px[i] = r[0]; emB.py[i] = r[1]; emB.pz[i] = r[2]
        }
        Thread {
            try {
                val result = emA.booleanOp(emB, op)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    try {
                        editMeshes[obj.id] = result
                        commitMesh(obj)
                        host.pushUndo()
                        updateOverlays()
                        glViewport.requestRender()
                        toast("Boolean applied: ${result.triangleCount} triangles")
                    } catch (t: Throwable) {
                        toast("Boolean apply failed: ${t.message}")
                    }
                }
            } catch (t: Throwable) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    toast("Boolean failed: ${t.message}")
                }
            }
        }.start()
    }

    private fun transformSelectionDialog() {
        val opts = arrayOf("Move +0.5 X", "Move +0.5 Y", "Move +0.5 Z", "Rotate 15° Y", "Scale 1.2x", "Scale 0.8x", "Custom move…")
        AlertDialog.Builder(ctx).setTitle("Transform Selection").setItems(opts) { _, i ->
            if (i == 6) {
                numDialog("Move X", 0.5f) { v ->
                    withEditMesh { em -> em.translateSelection(v, 0f, 0f); finishEdit() }
                }
            } else {
                withEditMesh { em ->
                    when (i) {
                        0 -> em.translateSelection(0.5f, 0f, 0f)
                        1 -> em.translateSelection(0f, 0.5f, 0f)
                        2 -> em.translateSelection(0f, 0f, 0.5f)
                        3 -> em.rotateSelectionAroundCenter(0f, 15f, 0f)
                        4 -> em.scaleSelection(1.2f, 1.2f, 1.2f)
                        5 -> em.scaleSelection(0.8f, 0.8f, 0.8f)
                    }
                    finishEdit()
                }
            }
        }.setNegativeButton("Cancel", null).show()
    }

    // ---------------- create ----------------

    private fun newLayerFromMesh(name: String, em: EditableMesh): Layer = newLayerFromMesh(name, em.toMeshData())

    fun newLayerFromMesh(name: String, md: MeshData): Layer {
        val comp = host.currentComp()
        val layer = Layer(
            name = name,
            type = LayerType.MODEL_3D,
            is3d = true,
            startTimeMs = 0L,
            inPointMs = 0L,
            outPointMs = comp.durationMs,
            durationMs = comp.durationMs,
            labelColor = Color.parseColor("#AB47BC")
        )
        layer.modelData = Model3DData(format = "builtin", meshName = name, baseColor = Color.parseColor("#B388FF"))
        comp.layers.add(layer)
        host.persistMesh(layer.id, md)
        host.selectObject(layer.id)
        host.refreshPanels()
        host.pushUndo()
        glViewport.requestRender()
        toast("$name created")
        return layer
    }

    private fun text3DDialog() {
        val input = EditText(ctx)
        input.inputType = InputType.TYPE_CLASS_TEXT
        input.setText("3D")
        val depth = EditText(ctx)
        depth.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        depth.setText("0.18")
        val lay = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 0) }
        lay.addView(TextView(ctx).apply { text = "Text (multi-line ok)" })
        lay.addView(input)
        lay.addView(TextView(ctx).apply { text = "Extrusion depth" })
        lay.addView(depth)
        AlertDialog.Builder(ctx).setTitle("3D Text").setView(lay)
            .setPositiveButton("Create") { _, _ ->
                val txt = input.text.toString().ifBlank { "3D" }
                val d = depth.text.toString().toFloatOrNull() ?: 0.18f
                val em = MeshPrimitives.text3D(txt, 1f, d)
                newLayerFromMesh("Text: ${txt.take(12)}", em.toMeshData())
            }.setNegativeButton("Cancel", null).show()
    }

    private fun shapeDialog() {
        val shapes = MeshPrimitives.shapePolygons()
        val names = shapes.keys.toTypedArray()
        AlertDialog.Builder(ctx).setTitle("Extruded Shape").setItems(names) { _, i ->
            val poly = shapes[names[i]] ?: return@setItems
            numDialog("Extrusion height", 0.3f) { h ->
                newLayerFromMesh(names[i], MeshPrimitives.extrude2D(poly, h))
            }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun startSpline() {
        splinePoints = ArrayList()
        toast("Spline drawing: tap viewport to add points, long-press to finish")
    }

    private fun finishSpline() {
        val pts = splinePoints ?: return
        splinePoints = null
        if (pts.size < 2) { toast("Need at least 2 points"); return }
        val em = MeshPrimitives.splineTube(pts, radius = 0.14f)
        newLayerFromMesh("Spline", em.toMeshData())
        updateOverlays()
    }

    // ---------------- object management ----------------

    private fun selectedObj(): SceneObject3D? = scene.objects.find { it.id == host.selectedObjectId() }
    private fun selectedLayer(): Layer? = selectedObj()?.layerRef ?: host.currentComp().layers.find { it.id == host.selectedObjectId() }

    private fun duplicateSelected() {
        val layer = selectedLayer() ?: run { toast("Nothing selected"); return }
        val comp = host.currentComp()
        val json = com.google.gson.Gson().toJson(layer)
        val copy = com.google.gson.Gson().fromJson(json, Layer::class.java)
        copy.id = java.util.UUID.randomUUID().toString()
        copy.name = layer.name + " copy"
        comp.layers.add(copy)
        // duplicate edited mesh too
        host.editedMesh(layer.id)?.let { host.persistMesh(copy.id, it) }
        host.selectObject(copy.id)
        host.refreshPanels()
        host.pushUndo()
        glViewport.requestRender()
        toast("Duplicated")
    }

    private fun deleteSelected() {
        val layer = selectedLayer() ?: run { toast("Nothing selected"); return }
        host.currentComp().layers.remove(layer)
        host.selectObject(host.currentComp().layers.lastOrNull { it.type == LayerType.MODEL_3D }?.id)
        host.refreshPanels()
        host.pushUndo()
        glViewport.requestRender()
        toast("Deleted '${layer.name}'")
    }

    private fun renameSelected() {
        val layer = selectedLayer() ?: return
        val input = EditText(ctx)
        input.setText(layer.name)
        val wrap = LinearLayout(ctx).apply { setPadding(40, 20, 40, 0); addView(input) }
        AlertDialog.Builder(ctx).setTitle("Rename").setView(wrap)
            .setPositiveButton("OK") { _, _ ->
                layer.name = input.text.toString().ifBlank { layer.name }
                host.refreshPanels(); host.pushUndo()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun parentDialog() {
        val layer = selectedLayer() ?: return
        val candidates = host.currentComp().layers.filter { it.id != layer.id && (it.type == LayerType.MODEL_3D || it.type == LayerType.NULL_OBJECT || it.type == LayerType.CAMERA || it.type == LayerType.LIGHT) }
        if (candidates.isEmpty()) { toast("No other layers to parent to"); return }
        AlertDialog.Builder(ctx).setTitle("Parent '${layer.name}' to…")
            .setItems(candidates.map { it.name }.toTypedArray()) { _, i ->
                layer.parentId = candidates[i].id
                host.refreshPanels(); host.pushUndo()
                toast("Parented to ${candidates[i].name}")
            }.setNegativeButton("Cancel", null).show()
    }

    private fun groupSelected() {
        val comp = host.currentComp()
        val members = comp.layers.filter { it.type == LayerType.MODEL_3D && it.id == host.selectedObjectId() }
        val nullLayer = Layer(
            name = "Group Null",
            type = LayerType.NULL_OBJECT,
            is3d = true,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            labelColor = Color.parseColor("#78909C")
        )
        comp.layers.add(nullLayer)
        members.forEach { it.parentId = nullLayer.id }
        host.selectObject(nullLayer.id)
        host.refreshPanels(); host.pushUndo()
        toast("Grouped under null object (animate the null to drive children)")
    }

    private fun ungroupSelected() {
        val comp = host.currentComp()
        val layer = selectedLayer() ?: return
        if (layer.type == LayerType.NULL_OBJECT) {
            comp.layers.filter { it.parentId == layer.id }.forEach { it.parentId = null }
            comp.layers.remove(layer)
            toast("Ungrouped")
        } else {
            layer.parentId = null
            toast("Removed from group")
        }
        host.refreshPanels(); host.pushUndo()
    }

    private fun alignDialog() {
        val opts = arrayOf("Align X centers", "Align Y centers", "Align Z centers", "Align to grid (round pos)")
        AlertDialog.Builder(ctx).setTitle("Align").setItems(opts) { _, i ->
            val obj = selectedObj() ?: return@setItems
            val layer = selectedLayer() ?: return@setItems
            when (i) {
                0 -> { obj.positionX = 0f; layer.transform.positionX = 0f }
                1 -> { obj.positionY = 0f; layer.transform.positionY = 0f }
                2 -> { obj.positionZ = 0f; layer.transform.positionZ = 0f }
                else -> {
                    obj.positionX = Math.round(obj.positionX * 2f) / 2f
                    obj.positionY = Math.round(obj.positionY * 2f) / 2f
                    obj.positionZ = Math.round(obj.positionZ * 2f) / 2f
                    layer.transform.positionX = obj.positionX * 100f
                    layer.transform.positionY = obj.positionY * 100f
                    layer.transform.positionZ = obj.positionZ * 100f
                }
            }
            host.refreshPanels(); host.pushUndo(); glViewport.requestRender()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun distribute() {
        val comp = host.currentComp()
        val models = comp.layers.filter { it.type == LayerType.MODEL_3D }
        if (models.size < 3) { toast("Need 3+ model layers to distribute"); return }
        val sorted = models.sortedBy { it.transform.positionX }
        val minX = sorted.first().transform.positionX
        val maxX = sorted.last().transform.positionX
        val step = (maxX - minX) / (sorted.size - 1)
        sorted.forEachIndexed { i, l ->
            l.transform.positionX = minX + step * i
            scene.objects.find { it.id == l.id }?.positionX = l.transform.positionX / 100f
        }
        host.refreshPanels(); host.pushUndo(); glViewport.requestRender()
        toast("Distributed evenly along X")
    }

    private fun pivotDialog() {
        val opts = arrayOf("Origin to Geometry Center", "Geometry to Origin", "Origin to World Origin")
        AlertDialog.Builder(ctx).setTitle("Pivot / Origin").setItems(opts) { _, i ->
            val obj = selectedObj() ?: return@setItems
            val md = obj.mesh ?: return@setItems
            when (i) {
                0 -> {
                    // translate mesh so its center is at local origin
                    val cx = md.centerX(); val cy = (md.minY + md.maxY) / 2f; val cz = md.centerZ()
                    val shifted = FloatArray(md.vertices.size)
                    var k = 0
                    while (k < md.vertices.size) {
                        shifted[k] = md.vertices[k] - cx
                        shifted[k + 1] = md.vertices[k + 1] - cy
                        shifted[k + 2] = md.vertices[k + 2] - cz
                        k += 3
                    }
                    val newMd = MeshData(shifted, md.normals, null, md.vertexCount,
                        md.minX - cx, md.minY - cy, md.minZ - cz, md.maxX - cx, md.maxY - cy, md.maxZ - cz, md.uvs)
                    obj.mesh = newMd; obj.meshGen++
                    obj.layerRef?.let { host.persistMesh(it.id, newMd) }
                    editMeshes.remove(obj.id)
                    toast("Origin moved to geometry center")
                }
                1 -> {
                    val cx = md.centerX(); val cy = md.minY; val cz = md.centerZ()
                    obj.positionX += cx; obj.positionY += cy; obj.positionZ += cz
                    toast("Geometry moved to origin")
                }
                else -> {
                    obj.positionX = 0f; obj.positionY = 0f; obj.positionZ = 0f
                    obj.layerRef?.let {
                        it.transform.positionX = 0f; it.transform.positionY = 0f; it.transform.positionZ = 0f
                    }
                    toast("Moved to world origin")
                }
            }
            host.refreshPanels(); host.pushUndo(); glViewport.requestRender()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun copySelected() {
        val layer = selectedLayer() ?: run { toast("Nothing to copy"); return }
        clipboardLayerJson = com.google.gson.Gson().toJson(layer)
        toast("Copied '${layer.name}'")
    }

    private fun pasteClipboard() {
        val json = clipboardLayerJson ?: run { toast("Clipboard empty"); return }
        try {
            val copy = com.google.gson.Gson().fromJson(json, Layer::class.java)
            copy.id = java.util.UUID.randomUUID().toString()
            copy.name = copy.name + " pasted"
            host.currentComp().layers.add(copy)
            host.selectObject(copy.id)
            host.refreshPanels(); host.pushUndo(); glViewport.requestRender()
            toast("Pasted")
        } catch (t: Throwable) { toast("Paste failed") }
    }

    fun exportObj(obj: SceneObject3D?, sceneOnly: Boolean) {
        try {
            val dir = File(ctx.filesDir, "exports").apply { mkdirs() }
            val file = File(dir, "export_${System.currentTimeMillis()}.obj")
            val sb = StringBuilder()
            var vOffset = 1
            fun appendMesh(name: String, md: MeshData) {
                sb.append("o ").append(name).append("\n")
                var i = 0
                while (i < md.vertices.size) {
                    sb.append("v ").append(md.vertices[i]).append(' ').append(md.vertices[i + 1]).append(' ').append(md.vertices[i + 2]).append('\n')
                    i += 3
                }
                i = 0
                while (i < md.normals.size) {
                    sb.append("vn ").append(md.normals[i]).append(' ').append(md.normals[i + 1]).append(' ').append(md.normals[i + 2]).append('\n')
                    i += 3
                }
                var f = 0
                val triCount = md.vertexCount / 3
                while (f < triCount) {
                    val a = vOffset + f * 3; val b = a + 1; val c = a + 2
                    sb.append("f ").append(a).append("//").append(a).append(' ').append(b).append("//").append(b).append(' ').append(c).append("//").append(c).append('\n')
                    f++
                }
                vOffset += md.vertexCount
            }
            if (sceneOnly) {
                for (o in scene.objects) {
                    val md = o.mesh ?: continue
                    appendMesh(o.name.replace(' ', '_'), md)
                }
            } else {
                val o = obj ?: return
                val md = o.mesh ?: return
                appendMesh(o.name.replace(' ', '_'), md)
            }
            FileWriter(file).use { it.write(sb.toString()) }
            toast("OBJ exported: ${file.absolutePath}")
        } catch (t: Throwable) {
            toast("Export failed: ${t.message}")
        }
    }

    // ---------------- viewport context menu ----------------

    fun showViewportContextMenu() {
        val items = arrayOf(
            "Frame Selected (focus)", "Reset Camera",
            "View: Front", "View: Back", "View: Left", "View: Right", "View: Top", "View: Bottom", "View: Perspective 3/4",
            "Shading: Wireframe", "Shading: Solid", "Shading: Material", "Shading: Rendered",
            "Toggle Ortho/Perspective", "Toggle Grid", "Toggle Axes", "Toggle Measurements", "Toggle Shadows",
            "Toggle Multi-Select", "Tools Menu", "Object Menu"
        )
        AlertDialog.Builder(ctx).setTitle("Viewport").setItems(items) { _, i -> runViewTool(items[i]) }
            .setNegativeButton("Close", null).show()
    }

    fun showViewMenu() {
        val items = arrayOf(
            "Perspective 3/4", "Front", "Back", "Left", "Right", "Top", "Bottom",
            "Look Through Camera", "Exit Camera View",
            "Wireframe", "Solid", "Material", "Rendered",
            "Orthographic", "Perspective",
            "Grid", "Axes", "Measurements", "Shadows",
            "Frame Selected (focus)"
        )
        AlertDialog.Builder(ctx).setTitle("View").setItems(items) { _, i -> runViewTool(items[i]) }
            .setNegativeButton("Close", null).show()
    }

    private fun runViewTool(name: String) {
        when (name) {
            "Perspective 3/4", "Reset Camera" -> {
                scene.cameraYaw = 25f; scene.cameraPitch = 18f; scene.cameraDistance = 8f
                scene.cameraPanX = 0f; scene.cameraPanY = 1f
            }
            "View: Front", "Front" -> { scene.cameraYaw = 0f; scene.cameraPitch = 0f }
            "View: Back", "Back" -> { scene.cameraYaw = 180f; scene.cameraPitch = 0f }
            "View: Left", "Left" -> { scene.cameraYaw = -90f; scene.cameraPitch = 0f }
            "View: Right", "Right" -> { scene.cameraYaw = 90f; scene.cameraPitch = 0f }
            "View: Top", "Top" -> { scene.cameraYaw = 0f; scene.cameraPitch = 89f }
            "View: Bottom", "Bottom" -> { scene.cameraYaw = 0f; scene.cameraPitch = -89f }
            "Look Through Camera" -> {
                val cams = scene.objects.filter { it.isCamera }
                if (cams.isEmpty()) { toast("No camera in scene"); return }
                AlertDialog.Builder(ctx).setTitle("Look through")
                    .setItems(cams.map { it.name }.toTypedArray()) { _, i ->
                        scene.lookThroughCameraId = cams[i].id
                        glViewport.requestRender()
                        toast("Looking through ${cams[i].name}")
                    }.setNegativeButton("Cancel", null).show()
                return
            }
            "Exit Camera View" -> scene.lookThroughCameraId = null
            "Shading: Wireframe", "Wireframe" -> scene.shadingMode = 0
            "Shading: Solid", "Solid" -> scene.shadingMode = 1
            "Shading: Material", "Material" -> scene.shadingMode = 2
            "Shading: Rendered", "Rendered" -> scene.shadingMode = 3
            "Toggle Ortho/Perspective", "Orthographic", "Perspective" ->
                scene.orthoMode = if (name == "Orthographic") true else if (name == "Perspective") false else !scene.orthoMode
            "Toggle Grid", "Grid" -> scene.showGrid = !scene.showGrid
            "Toggle Axes", "Axes" -> scene.showAxes = !scene.showAxes
            "Toggle Measurements", "Measurements" -> scene.showMeasurements = !scene.showMeasurements
            "Toggle Shadows", "Shadows" -> scene.shadowsEnabled = !scene.shadowsEnabled
            "Toggle Multi-Select" -> { multiSelect = !multiSelect; toast("Multi-select: ${if (multiSelect) "ON" else "OFF"}"); return }
            "Tools Menu" -> { showToolsMenu(); return }
            "Object Menu" -> { selectedLayer()?.let { showObjectMenu(it) }; return }
            "Frame Selected (focus)" -> { focusSelected(); return }
        }
        host.refreshPanels()
        updateOverlays()
        updateMeasurementOverlay()
        glViewport.requestRender()
    }

    fun focusSelected() {
        val obj = selectedObj() ?: return
        scene.cameraPanX = obj.positionX
        scene.cameraPanY = obj.positionY + 0.8f
        scene.cameraDistance = 5f
        glViewport.requestRender()
        toast("Focused '${obj.name}'")
    }

    fun showObjectMenu(layer: Layer) {
        val items = arrayOf("Rename", "Duplicate", "Delete", "Hide/Show", "Lock/Unlock", "Parent To…", "Unparent", "Group", "Ungroup", "Align…", "Distribute", "Pivot/Origin…", "Copy", "Paste", "Export OBJ")
        AlertDialog.Builder(ctx).setTitle(layer.name).setItems(items) { _, i ->
            runTool(items[i])
        }.setNegativeButton("Close", null).show()
    }

    // ---------------- measurements ----------------

    fun measurementText(): String? {
        if (!scene.showMeasurements) return null
        val obj = selectedObj() ?: return null
        val md = obj.mesh ?: return null
        return String.format("Size: %.2f × %.2f × %.2f", md.sizeX(), md.sizeY(), md.sizeZ())
    }

    // ---------------- misc ----------------

    private fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
}
