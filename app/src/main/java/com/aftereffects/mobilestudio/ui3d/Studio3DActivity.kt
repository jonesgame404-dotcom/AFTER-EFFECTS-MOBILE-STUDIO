package com.aftereffects.mobilestudio.ui3d

import android.app.ProgressDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.aftereffects.mobilestudio.R
import com.aftereffects.mobilestudio.engine.*
import com.aftereffects.mobilestudio.export.Media3DExporter
import com.aftereffects.mobilestudio.model.*
import com.aftereffects.mobilestudio.ui.GraphEditorView
import com.aftereffects.mobilestudio.ui.TimelineView
import com.google.gson.Gson
import java.io.File
import java.util.UUID
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class Studio3DActivity : AppCompatActivity(), TimelineView.TimelineListener {

    private lateinit var glViewport: GLViewportView
    private lateinit var scene: Scene3DState
    private lateinit var timeline: TimelineView
    private lateinit var graph: GraphEditorView
    private lateinit var layersContainer: LinearLayout
    private lateinit var modelGridContainer: LinearLayout
    private lateinit var propsContainer: LinearLayout
    private lateinit var timeText: TextView

    private lateinit var project: Project
    private lateinit var comp: Composition
    private val gson = Gson()

    private var isPlaying = false
    private val handler = Handler(Looper.getMainLooper())
    private var selectedObjectId: String? = null
    private var gizmoMode: String = "move" // move, rotate, scale
    private var autoKeyEnabled: Boolean = true

    // 3D modelling toolbox + edited mesh store (persists in-session; saved to disk on Save)
    private lateinit var toolbox: Studio3DToolbox
    private lateinit var mediaStudio: MediaStudio
    private val editedMeshes = HashMap<String, MeshData>()
    private var playbackSpeed = 1f
    private var loopPlayback = true
    private var snapEnabled = false

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
            import3DModel(uri)
        }
    }

    private val imageImportLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
            try { mediaStudio.importImageTracked(uri) } catch (t: Throwable) {
                Toast.makeText(this, "Image import failed: ${t.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val videoImportLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
            try { mediaStudio.importVideo(uri) } catch (t: Throwable) {
                Toast.makeText(this, "Video import failed: ${t.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Copy a picked image URI to a real file the GL thread can decode. */
    private fun copyUriToPrivateFile(uri: Uri, tag: String): String? {
        return try {
            val dir = File(filesDir, "textures").apply { mkdirs() }
            val file = File(dir, "${tag}_${System.currentTimeMillis()}.img")
            contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { out -> input.copyTo(out) }
            } ?: return null
            file.absolutePath
        } catch (_: Throwable) { null }
    }

    private val textureLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
            val layer = getSelectedLayer() ?: return@registerForActivityResult
            val mat = layer.modelData ?: Model3DData().also { layer.modelData = it }
            val localPath = copyUriToPrivateFile(uri, "tex")
            if (localPath == null) {
                Toast.makeText(this, "Could not read that image file", Toast.LENGTH_LONG).show()
                return@registerForActivityResult
            }
            mat.texturePath = localPath
            val obj = scene.objects.find { it.id == layer.id }
            obj?.texturePath = localPath
            glViewport.renderer.invalidateTexture(localPath) // reload on next frame
            Toast.makeText(this, "Texture applied", Toast.LENGTH_SHORT).show()
            glViewport.requestRender()
            buildPropertiesPanel()
        }
    }

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var isRestoringState = false

    private fun pushUndoState() {
        if (isRestoringState) return
        try {
            undoStack.addLast(gson.toJson(project))
            if (undoStack.size > 40) undoStack.removeFirst()
            redoStack.clear()
        } catch (_: Throwable) {}
    }

    private fun restoreState(json: String) {
        try {
            isRestoringState = true
            val restored = gson.fromJson(json, Project::class.java) ?: return
            project = restored
            comp = project.activeComp() ?: project.compositions.firstOrNull() ?: return
            project.activeCompositionId = comp.id
            rebuildSceneFromComp()
            buildLayersList()
            buildPropertiesPanel()
            glViewport.requestRender()
        } catch (_: Throwable) {
        } finally {
            isRestoringState = false
        }
    }

    private fun undo() {
        val state = undoStack.removeLastOrNull() ?: run { Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show(); return }
        redoStack.addLast(gson.toJson(project))
        restoreState(state)
    }

    private fun redo() {
        val state = redoStack.removeLastOrNull() ?: run { Toast.makeText(this, "Nothing to redo", Toast.LENGTH_SHORT).show(); return }
        undoStack.addLast(gson.toJson(project))
        restoreState(state)
    }

    private val playRunnable = object : Runnable {
        override fun run() {
            if (!isPlaying) return
            try {
                val frameMs = comp.frameDurationMs().coerceAtLeast(16L)
                comp.currentTimeMs += (frameMs * playbackSpeed).toLong().coerceAtLeast(8L)
                if (comp.durationMs <= 0L) comp.durationMs = 1000L
                if (comp.currentTimeMs >= comp.durationMs) {
                    if (loopPlayback) {
                        comp.currentTimeMs = 0L
                    } else {
                        comp.currentTimeMs = comp.durationMs
                        isPlaying = false
                        setPlayButtonState(false)
                        updateTime(); applyAnimationToScene(); glViewport.requestRender()
                        return
                    }
                }
                updateTime()
                applyAnimationToScene()
                try { mediaStudio.onTick(comp.currentTimeMs, true) } catch (_: Throwable) {}
                glViewport.requestRender()
                timeline.invalidate()
                graph.invalidate()
                handler.postDelayed(this, (frameMs / playbackSpeed.coerceAtLeast(0.1f)).toLong().coerceAtLeast(16L))
            } catch (_: Throwable) {
                isPlaying = false
                try { setPlayButtonState(false) } catch (_: Throwable) {}
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_studio_3d)

        glViewport = findViewById(R.id.glViewport)
        timeline = findViewById(R.id.timeline3d)
        graph = findViewById(R.id.graph3d)
        layersContainer = findViewById(R.id.layers3dContainer)
        modelGridContainer = findViewById(R.id.modelGridContainer)
        propsContainer = findViewById(R.id.properties3dContainer)
        timeText = findViewById(R.id.txt3dTime)

        scene = Scene3DState()
        glViewport.setPreserveEGLContextOnPause(true) // keep media GL textures across pause/resume
        glViewport.setSceneState(scene)
        timeline.listener = this

        toolbox = Studio3DToolbox(this, scene, glViewport, object : Studio3DToolbox.Host {
            override fun currentComp(): Composition = comp
            override fun selectedObjectId(): String? = selectedObjectId
            override fun selectObject(id: String?) {
                selectedObjectId = id
                scene.selectedObjectId = id
            }
            override fun refreshPanels() {
                rebuildSceneFromComp()
                buildLayersList()
                buildPropertiesPanel()
                timeline.selectedLayerId = selectedObjectId
                timeline.invalidate()
                glViewport.requestRender()
            }
            override fun pushUndo() = pushUndoState()
            override fun persistMesh(layerId: String, mesh: MeshData) { editedMeshes[layerId] = mesh }
            override fun editedMesh(layerId: String): MeshData? = editedMeshes[layerId]
        })

        glViewport.onTap = { x, y ->
            try { toolbox.handleTap(x, y, glViewport.width, glViewport.height) } catch (_: Throwable) {}
        }
        glViewport.onLongPress = { x, y ->
            try { toolbox.handleLongPress(x, y, glViewport.width, glViewport.height) } catch (_: Throwable) {}
        }

        mediaStudio = MediaStudio(this, scene, glViewport, object : MediaStudio.Host {
            override fun currentComp(): Composition = comp
            override fun refreshPanels() {
                rebuildSceneFromComp()
                buildLayersList()
                buildPropertiesPanel()
                timeline.invalidate()
                glViewport.requestRender()
            }
            override fun pushUndo() = pushUndoState()
            override fun selectObject(id: String?) {
                selectedObjectId = id
                scene.selectedObjectId = id
            }
            override fun selectedObjectId(): String? = selectedObjectId
        })

        initProject()
        setupTopBar()
        setupViewportControls()
        setupBottomControls()
        buildModelLibrary()
        buildLayersList()
        buildPropertiesPanel()
        findViewById<View>(R.id.btnAddCamera3d).setOnClickListener { addCamera() }
        findViewById<View>(R.id.btnAddLight3d).setOnClickListener { addLight() }
        findViewById<View>(R.id.btnImportImage3d).setOnClickListener {
            try { imageImportLauncher.launch(arrayOf("*/*")) } catch (t: Throwable) {
                Toast.makeText(this, "Cannot open image picker: ${t.message}", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<View>(R.id.btnImportVideo3d).setOnClickListener {
            try { videoImportLauncher.launch(arrayOf("*/*")) } catch (t: Throwable) {
                Toast.makeText(this, "Cannot open video picker: ${t.message}", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<View>(R.id.btnFormats3d).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Supported media formats")
                .setMessage(mediaStudio.supportedFormatsText())
                .setPositiveButton("OK", null)
                .show()
        }
        applyAnimationToScene()
        glViewport.requestRender()
        setupWorkspacePanels()
    }

    // ---------------- Workspace panel resizing/docking ----------------

    private var leftPanelWidthPx = -1
    private var rightPanelWidthPx = -1
    private var bottomPanelHeightPx = -1
    private var leftCollapsed = false
    private var rightCollapsed = false
    private var bottomCollapsed = false
    private var leftMaxed = false
    private var rightMaxed = false
    private var bottomMaxed = false
    private var leftHidden = false
    private var rightHidden = false
    private var bottomHidden = false

    private fun prefs3d() = getSharedPreferences("ae_3d_workspace", MODE_PRIVATE)

    private fun setupWorkspacePanels() {
        val left = findViewById<View>(R.id.left3dPanel)
        val right = findViewById<View>(R.id.rightPanel3d)
        val bottom = findViewById<View>(R.id.bottom3dArea)
        val handleLeft = findViewById<View>(R.id.handle3dLeft)
        val handleRight = findViewById<View>(R.id.handle3dRight)
        val handleBottom = findViewById<View>(R.id.handle3dBottom)

        // restore saved sizes/state
        val p = prefs3d()
        leftPanelWidthPx = p.getInt("left_w", -1)
        rightPanelWidthPx = p.getInt("right_w", -1)
        bottomPanelHeightPx = p.getInt("bottom_h", -1)
        leftCollapsed = p.getBoolean("left_collapsed", false)
        rightCollapsed = p.getBoolean("right_collapsed", false)
        bottomCollapsed = p.getBoolean("bottom_collapsed", false)
        leftHidden = p.getBoolean("left_hidden", false)
        rightHidden = p.getBoolean("right_hidden", false)
        bottomHidden = p.getBoolean("bottom_hidden", false)

        if (leftPanelWidthPx > 0) setViewWidth(left, leftPanelWidthPx)
        if (rightPanelWidthPx > 0) setViewWidth(right, rightPanelWidthPx)
        if (bottomPanelHeightPx > 0) setViewHeight(bottom, bottomPanelHeightPx)

        attachHorizontalResize(handleLeft, left, true)
        attachHorizontalResize(handleRight, right, false)
        attachVerticalResize(handleBottom, bottom)

        findViewById<View>(R.id.btnLeftCollapse3d).setOnClickListener { toggleCollapseLeft() }
        findViewById<View>(R.id.btnLeftMax3d).setOnClickListener { toggleMaxLeft() }
        findViewById<View>(R.id.btnLeftClose3d).setOnClickListener { hidePanelLeft(true) }
        findViewById<View>(R.id.btnRightCollapse3d).setOnClickListener { toggleCollapseRight() }
        findViewById<View>(R.id.btnRightMax3d).setOnClickListener { toggleMaxRight() }
        findViewById<View>(R.id.btnRightClose3d).setOnClickListener { hidePanelRight(true) }
        findViewById<View>(R.id.btnBottomCollapse3d).setOnClickListener { toggleCollapseBottom() }
        findViewById<View>(R.id.btnBottomMax3d).setOnClickListener { toggleMaxBottom() }
        findViewById<View>(R.id.btnBottomClose3d).setOnClickListener { hidePanelBottom(true) }

        // double-tap headers to maximize/restore
        attachDoubleTap(findViewById(R.id.tab3dModels), onSingle = { /* keep models tab */ }) { toggleMaxLeft() }
        attachDoubleTap(findViewById(R.id.headerRight3d)) { toggleMaxRight() }
        attachDoubleTap(findViewById(R.id.headerBottom3d)) { toggleMaxBottom() }

        // long-press for panel options
        findViewById<View>(R.id.headerRight3d).setOnLongClickListener { showPanelOptions("right"); true }
        findViewById<View>(R.id.headerBottom3d).setOnLongClickListener { showPanelOptions("bottom"); true }
        findViewById<View>(R.id.tab3dModels).setOnLongClickListener { showPanelOptions("left"); true }

        findViewById<View>(R.id.btn3dLayout).setOnClickListener { showWorkspaceLayoutMenu() }

        applyPanelVisibilityState()
    }

    private fun setViewWidth(v: View, px: Int) { val lp = v.layoutParams; lp.width = px; v.layoutParams = lp }
    private fun setViewHeight(v: View, px: Int) { val lp = v.layoutParams; lp.height = px; v.layoutParams = lp }

    private fun attachHorizontalResize(handle: View, panel: View, leftSide: Boolean) {
        var startX = 0f
        var startWidth = 0
        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { startX = ev.rawX; startWidth = panel.width; true }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - startX
                    val newW = if (leftSide) (startWidth + dx).toInt() else (startWidth - dx).toInt()
                    val clamped = newW.coerceIn(dp(120), dp(520))
                    setViewWidth(panel, clamped)
                    if (leftSide) leftPanelWidthPx = clamped else rightPanelWidthPx = clamped
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { saveWorkspaceState(); true }
                else -> false
            }
        }
    }

    private fun attachVerticalResize(handle: View, panel: View) {
        var startY = 0f
        var startH = 0
        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { startY = ev.rawY; startH = panel.height; true }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dy = startY - ev.rawY
                    val newH = (startH + dy).toInt().coerceIn(dp(80), dp(520))
                    setViewHeight(panel, newH)
                    bottomPanelHeightPx = newH
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { saveWorkspaceState(); true }
                else -> false
            }
        }
    }

    private fun attachDoubleTap(view: View, onSingle: (() -> Unit)? = null, onDoubleTap: () -> Unit) {
        var last = 0L
        view.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - last < 350) { onDoubleTap(); last = 0L } else { last = now; onSingle?.invoke() }
        }
    }

    private fun setPanelContentVisible(panelId: Int, visible: Boolean) {
        val panel = findViewById<LinearLayout>(panelId)
        for (i in 1 until panel.childCount) {
            panel.getChildAt(i).visibility = if (visible) View.VISIBLE else View.GONE
        }
    }

    private fun toggleCollapseLeft() {
        leftCollapsed = !leftCollapsed
        val panel = findViewById<View>(R.id.left3dPanel)
        setPanelContentVisible(R.id.left3dPanel, !leftCollapsed)
        if (leftCollapsed) { setViewWidth(panel, dp(56)) } else { setViewWidth(panel, if (leftPanelWidthPx > 0) leftPanelWidthPx else dp(210)) }
        saveWorkspaceState()
    }
    private fun toggleCollapseRight() {
        rightCollapsed = !rightCollapsed
        val panel = findViewById<View>(R.id.rightPanel3d)
        setPanelContentVisible(R.id.rightPanel3d, !rightCollapsed)
        if (rightCollapsed) { setViewWidth(panel, dp(56)) } else { setViewWidth(panel, if (rightPanelWidthPx > 0) rightPanelWidthPx else dp(270)) }
        saveWorkspaceState()
    }
    private fun toggleCollapseBottom() {
        bottomCollapsed = !bottomCollapsed
        val panel = findViewById<View>(R.id.bottom3dArea)
        setPanelContentVisible(R.id.bottom3dArea, !bottomCollapsed)
        if (bottomCollapsed) { setViewHeight(panel, dp(34)) } else { setViewHeight(panel, if (bottomPanelHeightPx > 0) bottomPanelHeightPx else dp(180)) }
        saveWorkspaceState()
    }

    private fun toggleMaxLeft() { leftMaxed = !leftMaxed; if (leftMaxed) { rightMaxed = false; bottomMaxed = false; hidePanelRight(false); hidePanelBottom(false); setViewWidth(findViewById(R.id.left3dPanel), dp(420)) } else { restorePanelsFromMax() }; saveWorkspaceState() }
    private fun toggleMaxRight() { rightMaxed = !rightMaxed; if (rightMaxed) { leftMaxed = false; bottomMaxed = false; hidePanelLeft(false); hidePanelBottom(false); setViewWidth(findViewById(R.id.rightPanel3d), dp(420)) } else { restorePanelsFromMax() }; saveWorkspaceState() }
    private fun toggleMaxBottom() { bottomMaxed = !bottomMaxed; if (bottomMaxed) { leftMaxed = false; rightMaxed = false; hidePanelLeft(false); hidePanelRight(false); setViewHeight(findViewById(R.id.bottom3dArea), dp(360)) } else { restorePanelsFromMax() }; saveWorkspaceState() }

    private fun restorePanelsFromMax() {
        leftMaxed = false; rightMaxed = false; bottomMaxed = false
        leftHidden = false; rightHidden = false; bottomHidden = false
        leftCollapsed = false; rightCollapsed = false; bottomCollapsed = false
        applyPanelVisibilityState()
        setViewWidth(findViewById(R.id.left3dPanel), if (leftPanelWidthPx > 0) leftPanelWidthPx else dp(210))
        setViewWidth(findViewById(R.id.rightPanel3d), if (rightPanelWidthPx > 0) rightPanelWidthPx else dp(270))
        setViewHeight(findViewById(R.id.bottom3dArea), if (bottomPanelHeightPx > 0) bottomPanelHeightPx else dp(180))
    }

    private fun hidePanelLeft(hide: Boolean) { leftHidden = hide; findViewById<View>(R.id.left3dPanel).visibility = if (hide) View.GONE else View.VISIBLE; findViewById<View>(R.id.handle3dLeft).visibility = if (hide) View.GONE else View.VISIBLE; saveWorkspaceState() }
    private fun hidePanelRight(hide: Boolean) { rightHidden = hide; findViewById<View>(R.id.rightPanel3d).visibility = if (hide) View.GONE else View.VISIBLE; findViewById<View>(R.id.handle3dRight).visibility = if (hide) View.GONE else View.VISIBLE; saveWorkspaceState() }
    private fun hidePanelBottom(hide: Boolean) { bottomHidden = hide; findViewById<View>(R.id.bottom3dArea).visibility = if (hide) View.GONE else View.VISIBLE; findViewById<View>(R.id.handle3dBottom).visibility = if (hide) View.GONE else View.VISIBLE; saveWorkspaceState() }

    private fun applyPanelVisibilityState() {
        findViewById<View>(R.id.left3dPanel).visibility = if (leftHidden) View.GONE else View.VISIBLE
        findViewById<View>(R.id.handle3dLeft).visibility = if (leftHidden) View.GONE else View.VISIBLE
        findViewById<View>(R.id.rightPanel3d).visibility = if (rightHidden) View.GONE else View.VISIBLE
        findViewById<View>(R.id.handle3dRight).visibility = if (rightHidden) View.GONE else View.VISIBLE
        findViewById<View>(R.id.bottom3dArea).visibility = if (bottomHidden) View.GONE else View.VISIBLE
        findViewById<View>(R.id.handle3dBottom).visibility = if (bottomHidden) View.GONE else View.VISIBLE
        setPanelContentVisible(R.id.left3dPanel, !leftCollapsed)
        setPanelContentVisible(R.id.rightPanel3d, !rightCollapsed)
        setPanelContentVisible(R.id.bottom3dArea, !bottomCollapsed)
        if (leftCollapsed && !leftHidden) setViewWidth(findViewById(R.id.left3dPanel), dp(56))
        if (rightCollapsed && !rightHidden) setViewWidth(findViewById(R.id.rightPanel3d), dp(56))
        if (bottomCollapsed && !bottomHidden) setViewHeight(findViewById(R.id.bottom3dArea), dp(34))
    }

    private fun showPanelOptions(which: String) {
        val items = arrayOf("Collapse / Expand", "Maximize / Restore", "Close", "Restore Panel", "Reset Panel Size")
        AlertDialog.Builder(this).setTitle("Panel Options").setItems(items) { _, i ->
            when (which) {
                "left" -> when (i) { 0 -> toggleCollapseLeft(); 1 -> toggleMaxLeft(); 2 -> hidePanelLeft(true); 3 -> { hidePanelLeft(false); leftCollapsed = false; setPanelContentVisible(R.id.left3dPanel, true); setViewWidth(findViewById(R.id.left3dPanel), if (leftPanelWidthPx>0) leftPanelWidthPx else dp(210)); saveWorkspaceState() }; 4 -> { leftPanelWidthPx = dp(210); leftCollapsed = false; setPanelContentVisible(R.id.left3dPanel, true); setViewWidth(findViewById(R.id.left3dPanel), leftPanelWidthPx); saveWorkspaceState() } }
                "right" -> when (i) { 0 -> toggleCollapseRight(); 1 -> toggleMaxRight(); 2 -> hidePanelRight(true); 3 -> { hidePanelRight(false); rightCollapsed = false; setPanelContentVisible(R.id.rightPanel3d, true); setViewWidth(findViewById(R.id.rightPanel3d), if (rightPanelWidthPx>0) rightPanelWidthPx else dp(270)); saveWorkspaceState() }; 4 -> { rightPanelWidthPx = dp(270); rightCollapsed = false; setPanelContentVisible(R.id.rightPanel3d, true); setViewWidth(findViewById(R.id.rightPanel3d), rightPanelWidthPx); saveWorkspaceState() } }
                "bottom" -> when (i) { 0 -> toggleCollapseBottom(); 1 -> toggleMaxBottom(); 2 -> hidePanelBottom(true); 3 -> { hidePanelBottom(false); bottomCollapsed = false; setPanelContentVisible(R.id.bottom3dArea, true); setViewHeight(findViewById(R.id.bottom3dArea), if (bottomPanelHeightPx>0) bottomPanelHeightPx else dp(180)); saveWorkspaceState() }; 4 -> { bottomPanelHeightPx = dp(180); bottomCollapsed = false; setPanelContentVisible(R.id.bottom3dArea, true); setViewHeight(findViewById(R.id.bottom3dArea), bottomPanelHeightPx); saveWorkspaceState() } }
            }
        }.show()
    }

    private fun showWorkspaceLayoutMenu() {
        val items = arrayOf("Default 3D Workspace", "Animation Workspace", "Modeling Workspace", "Preview Workspace", "Restore All Panels", "Reset Workspace", "Save Current Layout")
        AlertDialog.Builder(this).setTitle("3D Workspace Layout").setItems(items) { _, i ->
            when (i) {
                0 -> apply3DLayout(dp(210), dp(270), dp(180))
                1 -> apply3DLayout(dp(180), dp(320), dp(240))
                2 -> apply3DLayout(dp(260), dp(260), dp(140))
                3 -> apply3DLayout(dp(0), dp(0), dp(80), hideLeft = true, hideRight = true)
                4 -> { restorePanelsFromMax(); saveWorkspaceState() }
                5 -> { prefs3d().edit().clear().apply(); leftPanelWidthPx = -1; rightPanelWidthPx = -1; bottomPanelHeightPx = -1; restorePanelsFromMax(); Toast.makeText(this, "Workspace reset", Toast.LENGTH_SHORT).show() }
                6 -> { saveWorkspaceState(); Toast.makeText(this, "Workspace layout saved", Toast.LENGTH_SHORT).show() }
            }
        }.show()
    }

    private fun apply3DLayout(leftW: Int, rightW: Int, bottomH: Int, hideLeft: Boolean = false, hideRight: Boolean = false, hideBottom: Boolean = false) {
        leftHidden = hideLeft; rightHidden = hideRight; bottomHidden = hideBottom
        leftCollapsed = false; rightCollapsed = false; bottomCollapsed = false
        leftMaxed = false; rightMaxed = false; bottomMaxed = false
        applyPanelVisibilityState()
        if (leftW > 0) { leftPanelWidthPx = leftW; setViewWidth(findViewById(R.id.left3dPanel), leftW) }
        if (rightW > 0) { rightPanelWidthPx = rightW; setViewWidth(findViewById(R.id.rightPanel3d), rightW) }
        if (bottomH > 0) { bottomPanelHeightPx = bottomH; setViewHeight(findViewById(R.id.bottom3dArea), bottomH) }
        saveWorkspaceState()
        Toast.makeText(this, "Layout applied", Toast.LENGTH_SHORT).show()
    }

    private fun saveWorkspaceState() {
        val lw = if (leftPanelWidthPx > 0) leftPanelWidthPx else findViewById<View>(R.id.left3dPanel).width
        val rw = if (rightPanelWidthPx > 0) rightPanelWidthPx else findViewById<View>(R.id.rightPanel3d).width
        val bh = if (bottomPanelHeightPx > 0) bottomPanelHeightPx else findViewById<View>(R.id.bottom3dArea).height
        val e = prefs3d().edit()
        if (lw > 0) e.putInt("left_w", lw)
        if (rw > 0) e.putInt("right_w", rw)
        if (bh > 0) e.putInt("bottom_h", bh)
        e.putBoolean("left_collapsed", leftCollapsed)
        e.putBoolean("right_collapsed", rightCollapsed)
        e.putBoolean("bottom_collapsed", bottomCollapsed)
        e.putBoolean("left_hidden", leftHidden)
        e.putBoolean("right_hidden", rightHidden)
        e.putBoolean("bottom_hidden", bottomHidden)
        e.apply()
    }


    override fun onPause() {
        super.onPause()
        isPlaying = false
        handler.removeCallbacks(playRunnable)
        setPlayButtonState(false)
        try { mediaStudio.controller.pauseAll() } catch (_: Throwable) {}
        try { glViewport.onPause() } catch (_: Throwable) {}
        try { ProjectStore.saveProject(this, project) } catch (_: Throwable) {}
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Back is one of the two intentional exits from 3D Studio (plus Home).
        // Stop playback cleanly and preserve the project before leaving.
        try {
            isPlaying = false
            handler.removeCallbacks(playRunnable)
            ProjectStore.saveProject(this, project)
        } catch (_: Throwable) {}
        super.onBackPressed()
    }

    override fun onDestroy() {
        isPlaying = false
        handler.removeCallbacks(playRunnable)
        try { mediaStudio.releaseAll() } catch (_: Throwable) {}
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        glViewport.onResume()
    }

    private fun initProject() {
        val projectPath = intent.getStringExtra("project_path")
        if (!projectPath.isNullOrBlank()) {
            val loaded = ProjectStore.loadProjectByPath(projectPath)
            if (loaded != null) {
                project = loaded
                comp = project.activeComp() ?: project.compositions.firstOrNull() ?: Composition()
                project.activeCompositionId = comp.id
                rebuildSceneFromComp()
                return
            }
        }

        comp = Composition(name = "3D Comp", width = 1920, height = 1080, fps = 30f, durationMs = 10000L, backgroundColor = Color.parseColor("#0D1B2A"))
        project = Project(name = "3D Project", compositions = mutableListOf(comp), activeCompositionId = comp.id)
        seedDefault3DScene()
        rebuildSceneFromComp()
    }

    private fun seedDefault3DScene() {
        val bg = Layer(name = "Background", type = LayerType.SOLID, solidColor = Color.parseColor("#87CEEB"), startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs, labelColor = Color.parseColor("#64B5F6"))
        val modelLayer = Layer(name = "3D Model", type = LayerType.MODEL_3D, is3d = true, startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs, labelColor = Color.parseColor("#AB47BC"))
        modelLayer.transform.positionX = 0f; modelLayer.transform.positionY = 0f
        modelLayer.modelData = Model3DData(format = "builtin", meshName = "Girl Character", baseColor = Color.parseColor("#9C27B0"), roughness = 0.45f)

        val camLayer = Layer(name = "Camera", type = LayerType.CAMERA, startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs, labelColor = Color.parseColor("#4DD0E1"))
        camLayer.cameraData = CameraData()
        val lightLayer = Layer(name = "Light", type = LayerType.LIGHT, startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs, labelColor = Color.parseColor("#FFD54F"))
        lightLayer.lightData = LightData()
        val music = Layer(name = "Music.mp3", type = LayerType.AUDIO, startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs, labelColor = Color.parseColor("#26A69A"))

        // simple idle animation on model
        KeyframeEngine.addKeyframe(modelLayer, PropertyType.ROTATION_Y, 0L, 0f)
        KeyframeEngine.addKeyframe(modelLayer, PropertyType.ROTATION_Y, comp.durationMs, 360f)

        comp.layers.add(music)
        comp.layers.add(bg)
        comp.layers.add(lightLayer)
        comp.layers.add(camLayer)
        comp.layers.add(modelLayer)
    }

    private fun rebuildSceneFromComp() {
        val newObjs = mutableListOf<SceneObject3D>()
        for (layer in comp.layers) {
            if (layer.type == LayerType.MODEL_3D) {
                val mesh = loadMeshForLayer(layer)
                val md = layer.modelData ?: Model3DData()
                val obj = SceneObject3D(
                    id = layer.id,
                    name = layer.name,
                    mesh = mesh ?: MeshLoader.generatePlaceholder(),
                    positionX = layer.transform.positionX / 100f,
                    positionY = layer.transform.positionY / 100f,
                    positionZ = layer.transform.positionZ / 100f,
                    rotationX = layer.transform.rotationX,
                    rotationY = layer.transform.rotationY,
                    rotationZ = layer.transform.rotationZ,
                    scaleX = (layer.transform.scaleX / 100f).coerceAtLeast(0.01f),
                    scaleY = (layer.transform.scaleY / 100f).coerceAtLeast(0.01f),
                    scaleZ = (layer.transform.scaleZ / 100f).coerceAtLeast(0.01f),
                    baseColor = md.baseColor,
                    roughness = md.roughness,
                    visible = layer.visible,
                    locked = layer.locked,
                    layerRef = layer,
                    metallic = md.metallic,
                    opacity = md.opacity,
                    texturePath = md.texturePath,
                    normalPath = md.normalMapPath
                )
                newObjs.add(obj)
                if (selectedObjectId == null) selectedObjectId = obj.id
            } else if (layer.type == LayerType.CAMERA) {
                val cd = layer.cameraData ?: CameraData()
                newObjs.add(SceneObject3D(layer.id, layer.name, null, cd.orbitDistance * 0f, 2f, 4f, isCamera = true, layerRef = layer, visible = layer.visible, focalLength = (90f - cd.fov).coerceIn(8f, 200f)))
            } else if (layer.type == LayerType.LIGHT) {
                val ld = layer.lightData ?: LightData()
                newObjs.add(SceneObject3D(layer.id, layer.name, null, 2f, 4f, 2f, isLight = true, layerRef = layer, visible = layer.visible,
                    lightType = when (ld.type) {
                        "directional" -> 2
                        "spot" -> 1
                        "area" -> 3
                        else -> 0
                    },
                    lightColor = ld.color,
                    lightPower = ld.intensity,
                    lightRange = ld.range
                ))
            } else if (layer.type == LayerType.IMAGE || layer.type == LayerType.VIDEO) {
                try {
                    mediaStudio.buildSceneObjectFor(layer)?.let { newObjs.add(it) }
                } catch (_: Throwable) {}
            }
        }
        scene.objects = newObjs
        scene.selectedObjectId = selectedObjectId
        applyAnimationToScene()
        try { if (::mediaStudio.isInitialized) mediaStudio.syncMediaLayers() } catch (_: Throwable) {}
        timeline.setComposition(comp)
        timeline.selectedLayerId = selectedObjectId
        graph.setData(comp, getSelectedLayer(), PropertyType.ROTATION_Y)
        updateTime()
    }

    private fun loadMeshForLayer(layer: Layer): MeshData? {
        // in-session edited / generated meshes take priority
        editedMeshes[layer.id]?.let { return it }
        val path = layer.modelPath
        if (!path.isNullOrBlank()) {
            val loaded = MeshLoader.load(this, path)
            if (loaded != null) return loaded
        }
        // Built-in / fallback character placeholder: a stylized humanoid made from boxes (simple mesh)
        if (layer.modelData?.meshName?.contains("Girl", true) == true || layer.name.contains("Girl", true)) {
            return generateHumanoidMesh()
        }
        return MeshLoader.generatePlaceholder()
    }

    private fun generateHumanoidMesh(): MeshData {
        // Simple stylized humanoid built from box primitives (real mesh, not a mockup)
        val pos = mutableListOf<Float>()
        val norm = mutableListOf<Float>()

        fun addBox(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float) {
            val x0 = cx - sx/2; val x1 = cx + sx/2
            val y0 = cy - sy/2; val y1 = cy + sy/2
            val z0 = cz - sz/2; val z1 = cz + sz/2
            val p = arrayOf(
                floatArrayOf(x0,y0,z1), floatArrayOf(x1,y0,z1), floatArrayOf(x1,y1,z1), floatArrayOf(x0,y1,z1),
                floatArrayOf(x0,y0,z0), floatArrayOf(x0,y1,z0), floatArrayOf(x1,y1,z0), floatArrayOf(x1,y0,z0)
            )
            val faces = listOf(
                listOf(0,1,2,3), listOf(4,5,6,7), listOf(3,2,6,5), listOf(4,7,1,0), listOf(1,7,6,2), listOf(4,0,3,5)
            )
            for (f in faces) {
                val p0 = p[f[0]]; val p1 = p[f[1]]; val p2 = p[f[2]]
                val ux = p1[0]-p0[0]; val uy = p1[1]-p0[1]; val uz = p1[2]-p0[2]
                val vx = p2[0]-p0[0]; val vy = p2[1]-p0[1]; val vz = p2[2]-p0[2]
                var nx = uy*vz - uz*vy; var ny = uz*vx - ux*vz; var nz = ux*vy - uy*vx
                val len = kotlin.math.sqrt(nx*nx + ny*ny + nz*nz).coerceAtLeast(0.0001f)
                nx/=len; ny/=len; nz/=len
                for (tri in listOf(listOf(f[0],f[1],f[2]), listOf(f[0],f[2],f[3]))) {
                    for (idx in tri) { pos.add(p[idx][0]); pos.add(p[idx][1]); pos.add(p[idx][2]); norm.add(nx); norm.add(ny); norm.add(nz) }
                }
            }
        }

        // head
        addBox(0f, 1.65f, 0f, 0.28f, 0.30f, 0.25f)
        // neck
        addBox(0f, 1.45f, 0f, 0.12f, 0.10f, 0.12f)
        // torso
        addBox(0f, 1.15f, 0f, 0.35f, 0.50f, 0.20f)
        // hips / skirt top
        addBox(0f, 0.82f, 0f, 0.38f, 0.18f, 0.24f)
        // skirt (wider)
        addBox(0f, 0.55f, 0f, 0.60f, 0.35f, 0.45f)
        // left arm
        addBox(-0.28f, 1.12f, 0f, 0.12f, 0.45f, 0.12f)
        addBox(-0.38f, 0.80f, 0f, 0.10f, 0.35f, 0.10f)
        // right arm
        addBox(0.28f, 1.12f, 0f, 0.12f, 0.45f, 0.12f)
        addBox(0.38f, 0.80f, 0f, 0.10f, 0.35f, 0.10f)
        // legs
        addBox(-0.10f, 0.25f, 0f, 0.12f, 0.45f, 0.12f)
        addBox(0.10f, 0.25f, 0f, 0.12f, 0.45f, 0.12f)
        // feet
        addBox(-0.10f, 0.02f, 0.04f, 0.12f, 0.06f, 0.22f)
        addBox(0.10f, 0.02f, 0.04f, 0.12f, 0.06f, 0.22f)
        // hair hint
        addBox(0f, 1.78f, -0.02f, 0.26f, 0.12f, 0.28f)
        addBox(0f, 1.55f, -0.12f, 0.30f, 0.40f, 0.08f)

        return MeshLoader.buildMeshData(pos.toFloatArray(), norm.toFloatArray())
    }

    // ---------------- UI setup ----------------

    private fun setupTopBar() {
        findViewById<View>(R.id.btnBack3d).setOnClickListener { finish() }
        findViewById<View>(R.id.btn3dNew).setOnClickListener {
            AlertDialog.Builder(this).setTitle("New 3D Project").setMessage("Create a new 3D scene?").setPositiveButton("New") { _, _ ->
                comp = Composition(name = "3D Comp", width = 1920, height = 1080, fps = 30f, durationMs = 10000L)
                project = Project(name = "3D Project", compositions = mutableListOf(comp), activeCompositionId = comp.id)
                seedDefault3DScene(); rebuildSceneFromComp(); buildLayersList(); buildPropertiesPanel(); glViewport.requestRender()
            }.setNegativeButton("Cancel", null).show()
        }
        findViewById<View>(R.id.btn3dSave).setOnClickListener {
            try {
                persistEditedMeshesToDisk()
                ProjectStore.saveProject(this, project)
                Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
            } catch (e: Throwable) { Toast.makeText(this, "Save failed: ${e.message}", Toast.LENGTH_SHORT).show() }
        }
        findViewById<View>(R.id.btn3dOpen).setOnClickListener { showProjectList() }
        findViewById<View>(R.id.btn3dUndo).setOnClickListener { undo() }
        findViewById<View>(R.id.btn3dRedo).setOnClickListener { redo() }
        findViewById<View>(R.id.btn3dExport).setOnClickListener { showExportDialog() }
        findViewById<View>(R.id.btn3dSettings).setOnClickListener { startActivity(Intent(this, com.aftereffects.mobilestudio.ui.SettingsActivity::class.java)) }
        findViewById<View>(R.id.btn3dRes).setOnClickListener { showResMenu() }
        findViewById<View>(R.id.btn3dFps).setOnClickListener { showFpsMenu() }
    }

    private fun setupViewportControls() {
        findViewById<View>(R.id.btnGizmoSelect).setOnClickListener { gizmoMode = "select"; scene.touchMode = TouchMode.SELECT; selectNextObject(); updateGizmoButtons(); Toast.makeText(this, "Select mode: tap Select to cycle objects", Toast.LENGTH_SHORT).show() }
        findViewById<View>(R.id.btnGizmoMove).setOnClickListener { gizmoMode = "move"; scene.touchMode = TouchMode.MOVE; updateGizmoButtons(); Toast.makeText(this, "Move mode: drag in viewport", Toast.LENGTH_SHORT).show() }
        findViewById<View>(R.id.btnGizmoRotate).setOnClickListener { gizmoMode = "rotate"; scene.touchMode = TouchMode.ORBIT; updateGizmoButtons(); Toast.makeText(this, "Rotate/orbit mode: drag to orbit camera", Toast.LENGTH_SHORT).show() }
        findViewById<View>(R.id.btnGizmoScale).setOnClickListener { gizmoMode = "scale"; scene.touchMode = TouchMode.MOVE; updateGizmoButtons(); Toast.makeText(this, "Scale mode: drag up/down in viewport", Toast.LENGTH_SHORT).show() }
        findViewById<View>(R.id.btn3dAutoKey).setOnClickListener {
            autoKeyEnabled = !autoKeyEnabled
            (it as TextView).text = if (autoKeyEnabled) "Auto-Key: ON" else "Auto-Key: OFF"
            (it as TextView).setTextColor(Color.parseColor(if (autoKeyEnabled) "#7CFFB2" else "#AAAAAA"))
            Toast.makeText(this, if (autoKeyEnabled) "Auto-key enabled" else "Auto-key disabled", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.btn3dResetCam).setOnClickListener { scene.cameraYaw = 25f; scene.cameraPitch = 18f; scene.cameraDistance = 8f; scene.cameraPanX = 0f; scene.cameraPanY = 1f; glViewport.requestRender() }
        findViewById<View>(R.id.btn3dSnap).setOnClickListener {
            snapEnabled = !snapEnabled
            (it as TextView).text = if (snapEnabled) "Snap: ON" else "Snap/Rig"
            Toast.makeText(this, if (snapEnabled) "Transforms snap to 0.25 units" else "Snap off", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.btn3dViewMode).setOnClickListener { toolbox.showViewMenu() }
        findViewById<View>(R.id.btn3dTools).setOnClickListener { toolbox.showToolsMenu() }
        findViewById<View>(R.id.btn3dMode).setOnClickListener {
            toolbox.toggleEditMode()
            (findViewById<TextView>(R.id.btn3dMode)).text = if (toolbox.editMode) "Edit Mode" else "Object Mode"
            (findViewById<TextView>(R.id.btn3dMode)).setTextColor(Color.parseColor(if (toolbox.editMode) "#FFD166" else "#7CFFB2"))
        }

        // Drag handler for object manipulation
        scene.onDrag = dragHandler@{ dx, dy ->
            if (toolbox.editMode) {
                if (toolbox.dragElements(dx, dy, gizmoMode)) return@dragHandler
            }
            val obj = scene.objects.find { it.id == selectedObjectId } ?: return@dragHandler
            if (obj.locked) return@dragHandler
            val layer = obj.layerRef ?: return@dragHandler
            when (gizmoMode) {
                "move" -> {
                    obj.positionX += dx * 0.01f
                    obj.positionY -= dy * 0.01f
                    if (snapEnabled) {
                        obj.positionX = Math.round(obj.positionX * 4f) / 4f
                        obj.positionY = Math.round(obj.positionY * 4f) / 4f
                    }
                    layer.transform.positionX = obj.positionX * 100f
                    layer.transform.positionY = obj.positionY * 100f
                    autoKey3D(layer)
                }
                "scale" -> {
                    val delta = (-dy * 0.005f)
                    obj.scaleX = (obj.scaleX + delta).coerceAtLeast(0.05f)
                    obj.scaleY = (obj.scaleY + delta).coerceAtLeast(0.05f)
                    obj.scaleZ = (obj.scaleZ + delta).coerceAtLeast(0.05f)
                    layer.transform.scaleX = obj.scaleX * 100f
                    layer.transform.scaleY = obj.scaleY * 100f
                    layer.transform.scaleZ = obj.scaleZ * 100f
                    autoKey3D(layer)
                }
                else -> {
                    obj.rotationY += dx * 0.5f
                    obj.rotationX += dy * 0.5f
                    layer.transform.rotationY = obj.rotationY
                    layer.transform.rotationX = obj.rotationX
                    autoKey3D(layer)
                }
            }
        }
        scene.onDragEnd = {
            pushUndoState()
            buildPropertiesPanel()
            timeline.invalidate()
        }

        // Tap to select by cycling (simple reliable mobile selection)
        findViewById<View>(R.id.btnGizmoMove).setOnLongClickListener { selectNextObject(); true }

        updateGizmoButtons()
    }

    private fun updateGizmoButtons() {
        val sel = findViewById<TextView>(R.id.btnGizmoSelect)
        val move = findViewById<TextView>(R.id.btnGizmoMove)
        val rot = findViewById<TextView>(R.id.btnGizmoRotate)
        val sc = findViewById<TextView>(R.id.btnGizmoScale)
        sel.setTextColor(if (gizmoMode == "select") Color.parseColor("#BFA6FF") else Color.parseColor("#AAAAAA"))
        move.setTextColor(if (gizmoMode == "move") Color.parseColor("#BFA6FF") else Color.parseColor("#AAAAAA"))
        rot.setTextColor(if (gizmoMode == "rotate") Color.parseColor("#BFA6FF") else Color.parseColor("#AAAAAA"))
        sc.setTextColor(if (gizmoMode == "scale") Color.parseColor("#BFA6FF") else Color.parseColor("#AAAAAA"))
    }

    private fun selectNextObject() {
        val objs = scene.objects.filter { !it.isCamera && !it.isLight }
        if (objs.isEmpty()) return
        val idx = objs.indexOfFirst { it.id == selectedObjectId }
        val next = objs[(idx + 1) % objs.size]
        selectedObjectId = next.id
        scene.selectedObjectId = next.id
        buildLayersList(); buildPropertiesPanel(); glViewport.requestRender()
    }

    /** Real split: cut the selected layer at the current time into two trimmed layers. */
    private fun splitSelectedLayer() {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer to split", Toast.LENGTH_SHORT).show(); return }
        val t = comp.currentTimeMs
        if (t <= layer.inPointMs || t >= layer.outPointMs) {
            Toast.makeText(this, "Move the playhead inside the layer to split", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndoState()
        val json = gson.toJson(layer)
        val second = gson.fromJson(json, Layer::class.java)
        second.id = UUID.randomUUID().toString()
        second.name = layer.name + " split"
        layer.outPointMs = t
        second.inPointMs = t
        comp.layers.add(comp.layers.indexOf(layer) + 1, second)
        editedMeshes[layer.id]?.let { editedMeshes[second.id] = it }
        buildLayersList(); buildPropertiesPanel(); timeline.invalidate()
        Toast.makeText(this, "Layer split at ${t}ms", Toast.LENGTH_SHORT).show()
    }

    /** Real viewport snapshot: saves the GL frame to PNG (PixelCopy on Android 8+). */
    private fun captureSnapshot() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 26) {
                Toast.makeText(this, "Snapshot needs Android 8+ (use device screenshot)", Toast.LENGTH_LONG).show()
                return
            }
            val bmp = android.graphics.Bitmap.createBitmap(glViewport.width.coerceAtLeast(1), glViewport.height.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
            android.view.PixelCopy.request(glViewport, bmp, { result ->
                if (result == android.view.PixelCopy.SUCCESS) {
                    try {
                        val dir = File(filesDir, "snapshots").apply { mkdirs() }
                        val file = File(dir, "snapshot_${System.currentTimeMillis()}.png")
                        file.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                        runOnUiThread { Toast.makeText(this, "Snapshot saved: ${file.absolutePath}", Toast.LENGTH_LONG).show() }
                    } catch (e: Throwable) {
                        runOnUiThread { Toast.makeText(this, "Snapshot save failed: ${e.message}", Toast.LENGTH_SHORT).show() }
                    }
                } else {
                    runOnUiThread { Toast.makeText(this, "Snapshot capture failed", Toast.LENGTH_SHORT).show() }
                }
                bmp.recycle()
            }, handler)
        } catch (t: Throwable) {
            Toast.makeText(this, "Snapshot failed: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    /** Write edited meshes as OBJ next to the project so saved projects reopen with edits intact. */
    private fun persistEditedMeshesToDisk() {
        try {
            val dir = File(filesDir, "models").apply { mkdirs() }
            for ((layerId, md) in editedMeshes) {
                val layer = comp.layers.find { it.id == layerId } ?: continue
                val file = File(dir, "mesh_$layerId.obj")
                val sb = StringBuilder()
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
                    val a = f * 3 + 1; val b = a + 1; val c = a + 2
                    sb.append("f ").append(a).append("//").append(a).append(' ').append(b).append("//").append(b).append(' ').append(c).append("//").append(c).append('\n')
                    f++
                }
                file.writeText(sb.toString())
                layer.modelPath = file.absolutePath
            }
        } catch (_: Throwable) {}
    }

    /** Real project open: list saved projects and load the picked one. */
    private fun showProjectList() {
        try {
            val files = ProjectStore.listProjects(this)
            if (files.isEmpty()) {
                Toast.makeText(this, "No saved projects yet", Toast.LENGTH_SHORT).show()
                return
            }
            AlertDialog.Builder(this)
                .setTitle("Open Project")
                .setItems(files.map { it.nameWithoutExtension }.toTypedArray()) { _, i ->
                    val loaded = ProjectStore.loadProject(files[i])
                    if (loaded != null) {
                        pushUndoState()
                        project = loaded
                        comp = project.activeComp() ?: project.compositions.firstOrNull() ?: Composition()
                        project.activeCompositionId = comp.id
                        editedMeshes.clear()
                        toolbox.editMeshes.clear()
                        toolbox.editMode = false
                        rebuildSceneFromComp(); buildLayersList(); buildPropertiesPanel(); glViewport.requestRender()
                        Toast.makeText(this, "Opened '${project.name}'", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Could not open project", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (t: Throwable) {
            Toast.makeText(this, "Open failed: ${t.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupBottomControls() {
        findViewById<View>(R.id.btn3dPlay).setOnClickListener { togglePlay() }
        findViewById<View>(R.id.btn3dPlay).setOnLongClickListener { stopPlayback(); true }
        findViewById<View>(R.id.btn3dStop).setOnClickListener { stopPlayback() }
        findViewById<View>(R.id.btn3dPrev).setOnClickListener { stepFrame(-1) }
        findViewById<View>(R.id.btn3dNext).setOnClickListener { stepFrame(1) }
        findViewById<View>(R.id.btn3dAddKey).setOnClickListener { addKeyframeForSelected() }
        findViewById<View>(R.id.btn3dSplit).setOnClickListener { splitSelectedLayer() }
        findViewById<View>(R.id.btn3dSnapshot).setOnClickListener { captureSnapshot() }
        findViewById<View>(R.id.btn3dFullscreen).setOnClickListener { toggleFullscreen() }
        findViewById<View>(R.id.btn3dLoop).setOnClickListener {
            loopPlayback = !loopPlayback
            (findViewById<TextView>(R.id.btn3dLoop)).text = if (loopPlayback) "🔁 Loop" else "▶ Once"
            (findViewById<TextView>(R.id.btn3dLoop)).setTextColor(Color.parseColor(if (loopPlayback) "#7CFFB2" else "#AAAAAA"))
        }
        findViewById<View>(R.id.btn3dSpeed).setOnClickListener {
            val speeds = floatArrayOf(0.25f, 0.5f, 1f, 2f)
            val labels = arrayOf("0.25x", "0.5x", "1x", "2x")
            AlertDialog.Builder(this).setTitle("Playback speed").setItems(labels) { _, i ->
                playbackSpeed = speeds[i]
                (findViewById<TextView>(R.id.btn3dSpeed)).text = labels[i]
            }.show()
        }
        findViewById<View>(R.id.btn3dEaseIn).setOnClickListener { applyEasing(EasingType.EASE_IN) }
        findViewById<View>(R.id.btn3dEaseOut).setOnClickListener { applyEasing(EasingType.EASE_OUT) }
        findViewById<View>(R.id.btn3dEasyEase).setOnClickListener { applyEasing(EasingType.EASE_IN_OUT) }
        findViewById<View>(R.id.btnAnimPresets).setOnClickListener { showAnimationLibrary() }
        findViewById<View>(R.id.btn3dAnimTab).setOnClickListener { showAnimationLibrary() }
        findViewById<View?>(R.id.propertyGraph)?.setOnClickListener { cycleGraphProperty() }
        findViewById<View?>(R.id.graph3d)?.setOnClickListener { cycleGraphProperty() }
        findViewById<View>(R.id.btn3dSnap).setOnLongClickListener { showCharacterRigMenu(); true }
        findViewById<View>(R.id.tab3dProject).setOnClickListener { showProjectList() }
        findViewById<View>(R.id.tab3dModels).setOnClickListener { /* already on models */ }
        findViewById<View>(R.id.tab3dLayers).setOnClickListener { buildLayersList() }
        findViewById<View>(R.id.tab3dEffects).setOnClickListener { showEffectsQuick() }
        findViewById<View>(R.id.tab3dAudio).setOnClickListener { showAudioQuick() }
    }

    // ---------------- Model library ----------------

    private data class ModelPreset(val name: String, val format: String, val builtin: Boolean = true, val color: Int = Color.parseColor("#7C4DFF"))

    private fun buildModelLibrary() {
        modelGridContainer.removeAllViews()
        val presets = listOf(
            ModelPreset("Girl.glb", "glb", true, Color.parseColor("#AD7BEA")),
            ModelPreset("Warrior.fbx", "fbx", true, Color.parseColor("#6D6D6D")),
            ModelPreset("Robot.glb", "glb", true, Color.parseColor("#90CAF9")),
            ModelPreset("Astronaut.glb", "glb", true, Color.parseColor("#ECEFF1")),
            ModelPreset("Car.obj", "obj", true, Color.parseColor("#42A5F5")),
            ModelPreset("Dragon.fbx", "fbx", true, Color.parseColor("#66BB6A"))
        )

        val density = resources.displayMetrics.density
        var row: LinearLayout? = null
        presets.forEachIndexed { index, preset ->
            if (index % 2 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
                modelGridContainer.addView(row)
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((6*density).toInt(), (6*density).toInt(), (6*density).toInt(), (6*density).toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val thumb = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (86*density).toInt())
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 10f * density
                    setColor(Color.parseColor("#2C2C2C"))
                }
            }
            val icon = TextView(this).apply {
                text = when {
                    preset.name.contains("Girl") -> "👩"
                    preset.name.contains("Warrior") -> "🧙"
                    preset.name.contains("Robot") -> "🤖"
                    preset.name.contains("Astronaut") -> "🧑‍🚀"
                    preset.name.contains("Car") -> "🚗"
                    preset.name.contains("Dragon") -> "🐉"
                    else -> "📦"
                }
                textSize = 28f
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            val badge = TextView(this).apply {
                text = preset.format.uppercase()
                textSize = 7f
                setTextColor(Color.WHITE)
                setPadding((4*density).toInt(), (2*density).toInt(), (4*density).toInt(), (2*density).toInt())
                setBackgroundColor(Color.parseColor("#66000000"))
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.TOP or Gravity.END; marginEnd = (4*density).toInt(); topMargin = (4*density).toInt() }
            }
            thumb.addView(icon)
            thumb.addView(badge)
            val label = TextView(this).apply {
                text = preset.name
                textSize = 10f
                setTextColor(Color.parseColor("#DDDDDD"))
                gravity = Gravity.CENTER
                setPadding(0, (4*density).toInt(), 0, 0)
            }
            card.addView(thumb)
            card.addView(label)
            card.setOnClickListener { addPresetModel(preset) }
            row?.addView(card)
        }

        // fill odd row
        if (presets.size % 2 == 1) {
            row?.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        }

        findViewById<View>(R.id.btnImport3d).setOnClickListener { pick3DModel() }
        findViewById<View>(R.id.btnOnline3d).setOnClickListener { showOnlineModels() }
    }

    private fun addPresetModel(preset: ModelPreset) {
        pushUndoState()
        val layer = Layer(
            name = preset.name.substringBeforeLast('.'),
            type = LayerType.MODEL_3D,
            is3d = true,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            labelColor = preset.color,
            modelData = Model3DData(format = preset.format, meshName = preset.name, baseColor = preset.color)
        )
        layer.transform.scaleX = 100f; layer.transform.scaleY = 100f; layer.transform.scaleZ = 100f
        comp.layers.add(layer)
        val mesh = when {
            preset.name.contains("Girl") -> generateHumanoidMesh()
            preset.name.contains("Robot") -> generateRobotMesh()
            preset.name.contains("Car") -> generateCarMesh()
            else -> MeshLoader.generatePlaceholder()
        }
        val obj = SceneObject3D(layer.id, layer.name, mesh, 0f, 0f, 0f, baseColor = preset.color, layerRef = layer)
        scene.objects = scene.objects + obj
        selectedObjectId = obj.id
        scene.selectedObjectId = obj.id
        timeline.setComposition(comp)
        buildLayersList(); buildPropertiesPanel(); glViewport.requestRender()
        Toast.makeText(this, "${preset.name} added", Toast.LENGTH_SHORT).show()
    }

    private fun generateRobotMesh(): MeshData {
        val pos = mutableListOf<Float>(); val norm = mutableListOf<Float>()
        fun box(cx:Float,cy:Float,cz:Float,sx:Float,sy:Float,sz:Float){
            val x0=cx-sx/2; val x1=cx+sx/2; val y0=cy-sy/2; val y1=cy+sy/2; val z0=cz-sz/2; val z1=cz+sz/2
            val p=arrayOf(floatArrayOf(x0,y0,z1),floatArrayOf(x1,y0,z1),floatArrayOf(x1,y1,z1),floatArrayOf(x0,y1,z1),floatArrayOf(x0,y0,z0),floatArrayOf(x0,y1,z0),floatArrayOf(x1,y1,z0),floatArrayOf(x1,y0,z0))
            val faces=listOf(listOf(0,1,2,3),listOf(4,5,6,7),listOf(3,2,6,5),listOf(4,7,1,0),listOf(1,7,6,2),listOf(4,0,3,5))
            for(f in faces){ val p0=p[f[0]]; val p1=p[f[1]]; val p2=p[f[2]]; val ux=p1[0]-p0[0]; val uy=p1[1]-p0[1]; val uz=p1[2]-p0[2]; val vx=p2[0]-p0[0]; val vy=p2[1]-p0[1]; val vz=p2[2]-p0[2]; var nx=uy*vz-uz*vy; var ny=uz*vx-ux*vz; var nz=ux*vy-uy*vx; val len=kotlin.math.sqrt(nx*nx+ny*ny+nz*nz).coerceAtLeast(0.0001f); nx/=len; ny/=len; nz/=len; for(tri in listOf(listOf(f[0],f[1],f[2]),listOf(f[0],f[2],f[3]))){ for(idx in tri){ pos.add(p[idx][0]); pos.add(p[idx][1]); pos.add(p[idx][2]); norm.add(nx); norm.add(ny); norm.add(nz) } } }
        }
        box(0f,1.6f,0f,0.35f,0.35f,0.35f) // head
        box(0f,1.15f,0f,0.45f,0.55f,0.28f) // body
        box(-0.35f,1.1f,0f,0.15f,0.5f,0.15f); box(0.35f,1.1f,0f,0.15f,0.5f,0.15f) // arms
        box(-0.12f,0.55f,0f,0.16f,0.6f,0.16f); box(0.12f,0.55f,0f,0.16f,0.6f,0.16f) // legs
        box(0f,1.85f,0f,0.08f,0.15f,0.08f) // antenna
        return MeshLoader.buildMeshData(pos.toFloatArray(), norm.toFloatArray())
    }

    private fun generateCarMesh(): MeshData {
        val pos = mutableListOf<Float>(); val norm = mutableListOf<Float>()
        fun box(cx:Float,cy:Float,cz:Float,sx:Float,sy:Float,sz:Float){
            val x0=cx-sx/2; val x1=cx+sx/2; val y0=cy-sy/2; val y1=cy+sy/2; val z0=cz-sz/2; val z1=cz+sz/2
            val p=arrayOf(floatArrayOf(x0,y0,z1),floatArrayOf(x1,y0,z1),floatArrayOf(x1,y1,z1),floatArrayOf(x0,y1,z1),floatArrayOf(x0,y0,z0),floatArrayOf(x0,y1,z0),floatArrayOf(x1,y1,z0),floatArrayOf(x1,y0,z0))
            val faces=listOf(listOf(0,1,2,3),listOf(4,5,6,7),listOf(3,2,6,5),listOf(4,7,1,0),listOf(1,7,6,2),listOf(4,0,3,5))
            for(f in faces){ val p0=p[f[0]]; val p1=p[f[1]]; val p2=p[f[2]]; val ux=p1[0]-p0[0]; val uy=p1[1]-p0[1]; val uz=p1[2]-p0[2]; val vx=p2[0]-p0[0]; val vy=p2[1]-p0[1]; val vz=p2[2]-p0[2]; var nx=uy*vz-uz*vy; var ny=uz*vx-ux*vz; var nz=ux*vy-uy*vx; val len=kotlin.math.sqrt(nx*nx+ny*ny+nz*nz).coerceAtLeast(0.0001f); nx/=len; ny/=len; nz/=len; for(tri in listOf(listOf(f[0],f[1],f[2]),listOf(f[0],f[2],f[3]))){ for(idx in tri){ pos.add(p[idx][0]); pos.add(p[idx][1]); pos.add(p[idx][2]); norm.add(nx); norm.add(ny); norm.add(nz) } } }
        }
        box(0f,0.35f,0f,2.2f,0.35f,1.0f) // body
        box(-0.1f,0.75f,0f,1.0f,0.45f,0.9f) // cabin
        box(-0.7f,0.15f,0.55f,0.35f,0.35f,0.2f); box(0.7f,0.15f,0.55f,0.35f,0.35f,0.2f)
        box(-0.7f,0.15f,-0.55f,0.35f,0.35f,0.2f); box(0.7f,0.15f,-0.55f,0.35f,0.35f,0.2f)
        return MeshLoader.buildMeshData(pos.toFloatArray(), norm.toFloatArray())
    }

    private fun pick3DModel() {
        importLauncher.launch(arrayOf("*/*"))
    }

    private fun import3DModel(uri: Uri) {
        pushUndoState()
        val name = (uri.lastPathSegment ?: "model").substringAfterLast('/').substringAfterLast(':')
        val lower = name.lowercase()
        val format = when {
            lower.endsWith(".glb") -> "glb"
            lower.endsWith(".gltf") -> "gltf"
            lower.endsWith(".obj") -> "obj"
            lower.endsWith(".fbx") -> "fbx"
            else -> "obj"
        }
        val layer = Layer(
            name = name.substringBeforeLast('.').ifBlank { "Imported Model" },
            type = LayerType.MODEL_3D,
            is3d = true,
            modelPath = uri.toString(),
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            labelColor = Color.parseColor("#AB47BC"),
            modelData = Model3DData(format = format, meshName = name)
        )
        comp.layers.add(layer)
        val mesh = MeshLoader.load(this, uri.toString()) ?: MeshLoader.generatePlaceholder()
        val obj = SceneObject3D(layer.id, layer.name, mesh, 0f, 0f, 0f, baseColor = Color.parseColor("#B388FF"), layerRef = layer)
        scene.objects = scene.objects + obj
        selectedObjectId = obj.id
        scene.selectedObjectId = obj.id
        timeline.setComposition(comp)
        buildLayersList(); buildPropertiesPanel(); glViewport.requestRender()
        Toast.makeText(this, "Imported $name", Toast.LENGTH_SHORT).show()
    }

    private fun showOnlineModels() {
        val items = arrayOf("Open Sketchfab (web)", "Open Poly Pizza (web)", "Open Kenney Assets (web)")
        val urls = arrayOf("https://sketchfab.com", "https://poly.pizza", "https://kenney.nl/assets")
        AlertDialog.Builder(this).setTitle("Online 3D Libraries").setItems(items) { _, i ->
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(urls[i]))) } catch (_: Throwable) { Toast.makeText(this, "No browser available", Toast.LENGTH_SHORT).show() }
        }.show()
    }

    private fun addCamera() {
        pushUndoState()
        val layer = Layer(name = "Camera ${comp.layers.count { it.type == LayerType.CAMERA } + 1}", type = LayerType.CAMERA, startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs, labelColor = Color.parseColor("#4DD0E1"))
        layer.cameraData = CameraData()
        comp.layers.add(layer)
        rebuildSceneFromComp()
        selectedObjectId = layer.id; scene.selectedObjectId = layer.id
        buildLayersList(); buildPropertiesPanel(); glViewport.requestRender()
        Toast.makeText(this, "Camera added", Toast.LENGTH_SHORT).show()
    }

    private fun addLight() {
        pushUndoState()
        val layer = Layer(name = "Light ${comp.layers.count { it.type == LayerType.LIGHT } + 1}", type = LayerType.LIGHT, startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs, labelColor = Color.parseColor("#FFD54F"))
        layer.lightData = LightData()
        comp.layers.add(layer)
        rebuildSceneFromComp()
        selectedObjectId = layer.id; scene.selectedObjectId = layer.id
        buildLayersList(); buildPropertiesPanel(); glViewport.requestRender()
        Toast.makeText(this, "Light added", Toast.LENGTH_SHORT).show()
    }

    // ---------------- Layers list ----------------

    private fun buildLayersList() {
        layersContainer.removeAllViews()
        val density = resources.displayMetrics.density
        for (layer in comp.layers.sortedByDescending { comp.layers.indexOf(it) }) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((6*density).toInt(), (6*density).toInt(), (6*density).toInt(), (6*density).toInt())
                setBackgroundColor(if (layer.id == selectedObjectId) Color.parseColor("#2A2A44") else Color.TRANSPARENT)
            }
            val dot = View(this).apply {
                val c = when (layer.type) { LayerType.MODEL_3D -> Color.parseColor("#B388FF"); LayerType.CAMERA -> Color.parseColor("#4DD0E1"); LayerType.LIGHT -> Color.parseColor("#FFD54F"); LayerType.AUDIO -> Color.parseColor("#26A69A"); else -> Color.parseColor("#64B5F6") }
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c) }
                layoutParams = LinearLayout.LayoutParams((8*density).toInt(), (8*density).toInt()).apply { marginEnd = (6*density).toInt() }
            }
            val name = TextView(this).apply {
                text = layer.name
                textSize = 11f
                setTextColor(if (layer.visible) Color.parseColor("#DDDDDD") else Color.parseColor("#777777"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val vis = TextView(this).apply {
                text = if (layer.visible) "👁" else "—"
                textSize = 12f; setPadding((6*density).toInt(),0,(6*density).toInt(),0)
                setOnClickListener { layer.visible = !layer.visible; scene.objects.find { it.id == layer.id }?.visible = layer.visible; buildLayersList(); glViewport.requestRender() }
            }
            val lock = TextView(this).apply {
                text = if (layer.locked) "🔒" else "🔓"
                textSize = 11f; setPadding((4*density).toInt(),0,(4*density).toInt(),0)
                setOnClickListener { layer.locked = !layer.locked; scene.objects.find { it.id == layer.id }?.locked = layer.locked; buildLayersList() }
            }
            row.addView(dot); row.addView(name); row.addView(vis); row.addView(lock)
            row.setOnClickListener {
                selectedObjectId = layer.id
                scene.selectedObjectId = layer.id
                timeline.selectedLayerId = layer.id
                graph.setData(comp, layer, PropertyType.POSITION_X)
                buildLayersList(); buildPropertiesPanel(); glViewport.requestRender(); graph.invalidate(); timeline.invalidate()
            }
            row.setOnLongClickListener { showLayerActions(layer); true }
            layersContainer.addView(row)
        }
    }

    private fun showLayerActions(layer: Layer) {
        val items = arrayOf("Rename", "Duplicate", "Delete", "Add Position Keyframe", "Add Rotation Keyframe", "Add Scale Keyframe",
            "Hide / Show", "Lock / Unlock", "Parent To…", "Unparent", "Group", "Ungroup", "Align…", "Pivot/Origin…", "Copy", "Paste", "Export OBJ", "More object actions…")
        AlertDialog.Builder(this).setTitle(layer.name).setItems(items) { _, i ->
            when (i) {
                0 -> {
                    val input = EditText(this).apply { setText(layer.name) }
                    AlertDialog.Builder(this).setTitle("Rename").setView(input).setPositiveButton("OK") { _, _ ->
                        layer.name = input.text.toString().ifBlank { layer.name }
                        scene.objects.find { it.id == layer.id }?.name = layer.name
                        buildLayersList(); timeline.setComposition(comp)
                    }.setNegativeButton("Cancel", null).show()
                }
                1 -> duplicateLayer(layer)
                2 -> deleteLayer(layer)
                3 -> { KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, comp.currentTimeMs, layer.transform.positionX); KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, comp.currentTimeMs, layer.transform.positionY); KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Z, comp.currentTimeMs, layer.transform.positionZ); timeline.invalidate(); graph.invalidate(); Toast.makeText(this, "Position keyframe added", Toast.LENGTH_SHORT).show() }
                4 -> { KeyframeEngine.addKeyframe(layer, PropertyType.ROTATION_X, comp.currentTimeMs, layer.transform.rotationX); KeyframeEngine.addKeyframe(layer, PropertyType.ROTATION_Y, comp.currentTimeMs, layer.transform.rotationY); KeyframeEngine.addKeyframe(layer, PropertyType.ROTATION_Z, comp.currentTimeMs, layer.transform.rotationZ); timeline.invalidate(); graph.invalidate(); Toast.makeText(this, "Rotation keyframe added", Toast.LENGTH_SHORT).show() }
                5 -> { KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_X, comp.currentTimeMs, layer.transform.scaleX); KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Y, comp.currentTimeMs, layer.transform.scaleY); KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Z, comp.currentTimeMs, layer.transform.scaleZ); timeline.invalidate(); graph.invalidate(); Toast.makeText(this, "Scale keyframe added", Toast.LENGTH_SHORT).show() }
                6 -> { layer.visible = !layer.visible; scene.objects.find { it.id == layer.id }?.visible = layer.visible; buildLayersList(); glViewport.requestRender() }
                7 -> { layer.locked = !layer.locked; scene.objects.find { it.id == layer.id }?.locked = layer.locked; buildLayersList() }
                8 -> { selectedObjectId = layer.id; scene.selectedObjectId = layer.id; toolbox.showObjectMenu(layer) }
                9 -> { layer.parentId = null; buildLayersList(); Toast.makeText(this, "Unparented", Toast.LENGTH_SHORT).show() }
                10 -> { selectedObjectId = layer.id; scene.selectedObjectId = layer.id; toolbox.showObjectMenu(layer) }
                11 -> { selectedObjectId = layer.id; scene.selectedObjectId = layer.id; toolbox.showObjectMenu(layer) }
                12 -> { selectedObjectId = layer.id; scene.selectedObjectId = layer.id; toolbox.showObjectMenu(layer) }
                13 -> { selectedObjectId = layer.id; scene.selectedObjectId = layer.id; toolbox.showObjectMenu(layer) }
                14 -> { selectedObjectId = layer.id; scene.selectedObjectId = layer.id; toolbox.showObjectMenu(layer) }
                15 -> { selectedObjectId = layer.id; scene.selectedObjectId = layer.id; toolbox.showObjectMenu(layer) }
                16 -> { selectedObjectId = layer.id; scene.selectedObjectId = layer.id; toolbox.showObjectMenu(layer) }
                17 -> { selectedObjectId = layer.id; scene.selectedObjectId = layer.id; toolbox.showObjectMenu(layer) }
            }
        }.show()
    }

    private fun duplicateLayer(layer: Layer) {
        pushUndoState()
        val copy = gson.fromJson(gson.toJson(layer), Layer::class.java)
        copy.id = UUID.randomUUID().toString()
        copy.name = layer.name + " Copy"
        copy.transform.positionX += 30f
        comp.layers.add(copy)
        rebuildSceneFromComp()
        buildLayersList(); buildPropertiesPanel(); glViewport.requestRender()
        Toast.makeText(this, "Duplicated", Toast.LENGTH_SHORT).show()
    }

    private fun deleteLayer(layer: Layer) {
        pushUndoState()
        comp.layers.removeAll { it.id == layer.id }
        scene.objects = scene.objects.filterNot { it.id == layer.id }
        if (selectedObjectId == layer.id) { selectedObjectId = comp.layers.lastOrNull()?.id; scene.selectedObjectId = selectedObjectId }
        rebuildSceneFromComp(); buildLayersList(); buildPropertiesPanel(); glViewport.requestRender()
    }

    private fun getSelectedLayer(): Layer? = comp.layers.find { it.id == selectedObjectId }
    private fun getSelectedObject(): SceneObject3D? = scene.objects.find { it.id == selectedObjectId }

    // ---------------- Properties panel ----------------

    private fun buildPropertiesPanel() {
        propsContainer.removeAllViews()
        val layer = getSelectedLayer()
        val obj = getSelectedObject()
        if (layer == null) {
            propsContainer.addView(TextView(this).apply { text = "No object selected"; setTextColor(Color.parseColor("#AAAAAA")); textSize = 12f })
            return
        }

        addSectionTitle("Transform")
        addSliderRow("X Position", -500f, 500f, layer.transform.positionX) { v -> layer.transform.positionX = v; obj?.positionX = v / 100f; autoKey3D(layer); glViewport.requestRender() }
        addSliderRow("Y Position", -500f, 500f, layer.transform.positionY) { v -> layer.transform.positionY = v; obj?.positionY = v / 100f; autoKey3D(layer); glViewport.requestRender() }
        addSliderRow("Z Position", -500f, 500f, layer.transform.positionZ) { v -> layer.transform.positionZ = v; obj?.positionZ = v / 100f; autoKey3D(layer); glViewport.requestRender() }
        addSliderRow("X Rotation", -360f, 360f, layer.transform.rotationX) { v -> layer.transform.rotationX = v; obj?.rotationX = v; autoKey3D(layer); glViewport.requestRender() }
        addSliderRow("Y Rotation", -360f, 360f, layer.transform.rotationY) { v -> layer.transform.rotationY = v; obj?.rotationY = v; autoKey3D(layer); glViewport.requestRender() }
        addSliderRow("Z Rotation", -360f, 360f, layer.transform.rotationZ) { v -> layer.transform.rotationZ = v; obj?.rotationZ = v; autoKey3D(layer); glViewport.requestRender() }
        addSliderRow("Scale", 1f, 300f, layer.transform.scaleX) { v -> layer.transform.scaleX = v; layer.transform.scaleY = v; layer.transform.scaleZ = v; obj?.scaleX = v/100f; obj?.scaleY = v/100f; obj?.scaleZ = v/100f; autoKey3D(layer); glViewport.requestRender() }

        if (layer.type == LayerType.MODEL_3D) {
            addDivider()
            addSectionTitle("Material / Texture")
            val mat = layer.modelData ?: Model3DData().also { layer.modelData = it }
            addColorRow("Base Color", mat.baseColor) { c -> mat.baseColor = c; obj?.baseColor = c; glViewport.requestRender() }
            addSliderRow("Roughness", 0f, 100f, mat.roughness * 100f) { v -> mat.roughness = v / 100f; obj?.roughness = mat.roughness; glViewport.requestRender() }
            addSliderRow("Metallic", 0f, 100f, mat.metallic * 100f) { v -> mat.metallic = v / 100f; obj?.metallic = mat.metallic; glViewport.requestRender() }
            addSliderRow("Opacity", 0f, 100f, mat.opacity * 100f) { v -> mat.opacity = v / 100f; obj?.opacity = mat.opacity; glViewport.requestRender() }
            addActionRow("Texture: ${mat.texturePath?.substringAfterLast('/') ?: "None"}", "Pick") { pickTexture(mat) }
            addActionRow("Normal Map: ${mat.normalMapPath?.substringAfterLast('/') ?: "None"}", "Pick") { pickNormalMap(mat) }
            addActionRow("UV Projection", "Apply") {
                androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("UV Projection")
                    .setItems(arrayOf("Box", "Spherical", "Cylindrical")) { _, i ->
                        val layerId = layer.id
                        val em = toolbox.editMeshes.getOrPut(layerId) { EditableMesh.fromMeshData(obj?.mesh ?: return@setItems) }
                        em.autoUV(i)
                        toolbox.commitMesh(obj ?: return@setItems)
                        glViewport.requestRender()
                        Toast.makeText(this, "UV projection applied", Toast.LENGTH_SHORT).show()
                    }.setNegativeButton("Cancel", null).show()
            }
            addDivider()
            addSectionTitle("Mesh Editing")
            addActionRow("Edit Mode: ${if (toolbox.editMode) "ON" else "OFF"}", "Toggle") {
                toolbox.toggleEditMode()
                (findViewById<TextView>(R.id.btn3dMode)).text = if (toolbox.editMode) "Edit Mode" else "Object Mode"
                (findViewById<TextView>(R.id.btn3dMode)).setTextColor(Color.parseColor(if (toolbox.editMode) "#FFD166" else "#7CFFB2"))
                buildPropertiesPanel()
            }
            addActionRow("Modelling tools (extrude/bevel/…)…", "Open") { toolbox.showToolsMenu() }
            addActionRow("Measurements: ${sizeText(obj)}", "Frame") { toolbox.focusSelected() }
        }

        if (layer.type == LayerType.IMAGE || layer.type == LayerType.VIDEO) {
            addDivider()
            addSectionTitle("Media")
            val md = layer.mediaData
            val kindLabel = if (md == null) "?" else "${md.format.uppercase()} · ${md.width}×${md.height}" +
                    (if (md.kind == "video") " · ${md.durationMs / 1000}s" else "") +
                    (if (md.hasAlpha) " · alpha" else "") +
                    (if (md.role == MediaStudio.BG_LAYER_ROLE) " · background" else "")
            addActionRow(kindLabel, "Info") {
                AlertDialog.Builder(this).setTitle("Media info").setMessage(
                    "Format: ${md?.format}\nSize: ${md?.width}×${md?.height}\n" +
                    "Duration: ${md?.durationMs ?: 0} ms\nAlpha: ${md?.hasAlpha}\n" +
                    "Role: ${md?.role}\nFile: ${md?.playbackPath}"
                ).setPositiveButton("OK", null).show()
            }
            addSliderRow("Opacity", 0f, 100f, (obj?.opacity ?: 1f) * 100f) { v ->
                obj?.opacity = v / 100f; glViewport.requestRender()
            }
            addActionRow("Fit: ${md?.fitMode ?: "fit"}", "Cycle") {
                md?.let {
                    it.fitMode = when (it.fitMode) { "fit" -> "fill"; "fill" -> "stretch"; else -> "fit" }
                    buildPropertiesPanel(); glViewport.requestRender()
                }
            }
            addActionRow("Rotate 90°", "Apply") {
                md?.let {
                    it.rotationDeg = (it.rotationDeg + 90f) % 360f
                    obj?.textureRotation = it.rotationDeg
                    glViewport.requestRender(); pushUndoState()
                }
            }
            addActionRow("Flip H / Flip V", "Flip H") {
                md?.let {
                    it.flipH = !it.flipH
                    obj?.textureFlipH = it.flipH
                    glViewport.requestRender(); pushUndoState()
                }
            }
            addActionRow("Flip V", "Apply") {
                md?.let {
                    it.flipV = !it.flipV
                    obj?.textureFlipV = it.flipV
                    glViewport.requestRender(); pushUndoState()
                }
            }
            addActionRow("Reset crop", "Reset") {
                md?.let {
                    it.cropLeft = 0f; it.cropTop = 0f; it.cropRight = 1f; it.cropBottom = 1f
                    obj?.textureCrop = floatArrayOf(0f, 0f, 1f, 1f)
                    glViewport.requestRender()
                }
            }
            addActionRow(if (md?.role == MediaStudio.BG_LAYER_ROLE) "Use as 3D plane" else "Use as scene background", "Switch") {
                md?.let {
                    it.role = if (it.role == MediaStudio.BG_LAYER_ROLE) MediaStudio.PLANE_LAYER_ROLE else MediaStudio.BG_LAYER_ROLE
                    pushUndoState()
                    rebuildSceneFromComp(); buildLayersList(); buildPropertiesPanel(); glViewport.requestRender()
                }
            }
            if (layer.type == LayerType.VIDEO && md != null) {
                addSliderRow("Volume", 0f, 100f, md.volume * 100f) { v ->
                    md.volume = v / 100f
                    mediaStudio.controller.setVolume(layer.id, md.volume, md.muted)
                }
                addActionRow(if (md.muted) "Muted" else "Audio on", "Mute") {
                    md.muted = !md.muted
                    mediaStudio.controller.setVolume(layer.id, md.volume, md.muted)
                    buildPropertiesPanel()
                }
                addSliderRow("Speed", 25f, 400f, md.playbackSpeed * 100f) { v ->
                    md.playbackSpeed = v / 100f
                    mediaStudio.controller.setSpeed(layer.id, md.playbackSpeed)
                }
                addActionRow(if (md.loop) "Loop: ON" else "Loop: OFF", "Toggle") {
                    md.loop = !md.loop
                    mediaStudio.controller.handles[layer.id]?.player?.repeatMode =
                        if (md.loop) androidx.media3.common.Player.REPEAT_MODE_ALL else androidx.media3.common.Player.REPEAT_MODE_OFF
                    buildPropertiesPanel()
                }
                addSliderRow("Trim in (ms)", 0f, (md.durationMs.coerceAtLeast(1000L)).toFloat(), layer.inPointMs.toFloat()) { v ->
                    layer.inPointMs = v.toLong().coerceIn(0L, (layer.outPointMs - 100L).coerceAtLeast(0L))
                }
                addSliderRow("Trim out (ms)", 0f, (md.durationMs.coerceAtLeast(1000L)).toFloat(), layer.outPointMs.toFloat()) { v ->
                    val maxOut = md.durationMs.coerceAtLeast(layer.inPointMs + 200L)
                    layer.outPointMs = v.toLong().coerceIn(layer.inPointMs + 100L, maxOut)
                }
                addActionRow("Thumbnail: ${if (md.thumbPath != null) "generated" else "none"}", "View") {
                    md.thumbPath?.let { p ->
                        try {
                            val bmp = android.graphics.BitmapFactory.decodeFile(p)
                            if (bmp != null) {
                                val iv = android.widget.ImageView(this)
                                iv.setImageBitmap(bmp)
                                AlertDialog.Builder(this).setTitle(layer.name).setView(iv).setPositiveButton("OK", null).show()
                            } else Toast.makeText(this, "Thumbnail missing", Toast.LENGTH_SHORT).show()
                        } catch (_: Throwable) {}
                    } ?: Toast.makeText(this, "No thumbnail", Toast.LENGTH_SHORT).show()
                }
            }
        }

        if (layer.type == LayerType.CAMERA) {
            addDivider()
            addSectionTitle("Camera")
            val cam = layer.cameraData ?: CameraData().also { layer.cameraData = it }
            addSliderRow("Zoom (FOV)", 10f, 120f, cam.fov) { v -> cam.fov = v; scene.cameraFov = v; glViewport.requestRender() }
            addSliderRow("Focal Length (mm)", 8f, 200f, obj?.focalLength ?: 50f) { v -> obj?.focalLength = v; glViewport.requestRender() }
            addToggleRow("Depth of Field", cam.depthOfField) { checked -> cam.depthOfField = checked; Toast.makeText(this, if (checked) "DOF on (renders with focus falloff via Camera Lens Blur in effects)" else "DOF off", Toast.LENGTH_SHORT).show() }
            addSliderRow("Focus Distance", 0.1f, 100f, cam.focusDistance) { v -> cam.focusDistance = v }
            addSliderRow("Aperture", 0.5f, 22f, cam.aperture) { v -> cam.aperture = v }
            addActionRow(if (scene.lookThroughCameraId == layer.id) "Looking through this camera" else "Look through this camera", "Apply") {
                scene.lookThroughCameraId = if (scene.lookThroughCameraId == layer.id) null else layer.id
                glViewport.requestRender(); buildPropertiesPanel()
            }
            addActionRow("Camera Preset: Front", "Apply") { scene.cameraYaw = 0f; scene.cameraPitch = 0f; glViewport.requestRender() }
            addActionRow("Camera Preset: Top", "Apply") { scene.cameraYaw = 0f; scene.cameraPitch = 89f; glViewport.requestRender() }
            addActionRow("Camera Preset: Orbit 3/4", "Apply") { scene.cameraYaw = 35f; scene.cameraPitch = 20f; glViewport.requestRender() }
            addActionRow("Camera Keyframe", "Add") { addKeyframeForSelected(); Toast.makeText(this, "Camera keyframe added", Toast.LENGTH_SHORT).show() }
        }

        if (layer.type == LayerType.LIGHT) {
            addDivider()
            addSectionTitle("Light")
            val light = layer.lightData ?: LightData().also { layer.lightData = it }
            addActionRow("Type: ${light.type}", "Change") {
                androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Light Type")
                    .setItems(arrayOf("point", "spot", "directional", "area")) { _, i ->
                        light.type = arrayOf("point", "spot", "directional", "area")[i]
                        obj?.lightType = i
                        glViewport.requestRender(); buildPropertiesPanel()
                    }.setNegativeButton("Cancel", null).show()
            }
            addSliderRow("Intensity", 0f, 200f, light.intensity * 100f) { v -> light.intensity = v / 100f; obj?.lightPower = light.intensity; glViewport.requestRender() }
            addSliderRow("Range", 1f, 200f, light.range) { v -> light.range = v; obj?.lightRange = v; glViewport.requestRender() }
            addColorRow("Light Color", light.color) { c -> light.color = c; obj?.lightColor = c; glViewport.requestRender() }
            addToggleRow("Cast Shadows", light.castShadows) { checked -> light.castShadows = checked; scene.shadowsEnabled = checked; glViewport.requestRender() }
        }

        addDivider()
        addSectionTitle("Lighting / Scene")
        addSliderRow("Global Light Intensity", 0f, 300f, scene.lightIntensity * 100f) { v -> scene.lightIntensity = v / 100f; glViewport.requestRender() }
        addToggleRow("Shadows", scene.shadowsEnabled) { checked -> scene.shadowsEnabled = checked; glViewport.requestRender() }

        addDivider()
        addSectionTitle("Object Actions")
        addActionRow("Visible: ${if (layer.visible) "On" else "Off"}", "Toggle") { layer.visible = !layer.visible; obj?.visible = layer.visible; buildLayersList(); buildPropertiesPanel(); glViewport.requestRender() }
        addActionRow("Duplicate / Delete", "Open") { showLayerActions(layer) }

        addDivider()
        addSectionTitle("Keyframes / Animation")
        addActionRow("Add keyframe (pos/rot/scale)", "Add") { addKeyframeForSelected() }
        addActionRow("Copy / Paste / Reverse / Speed", "Open") { showKeyframeOps() }
        addActionRow("Apply animation preset", "Library") { showAnimationLibrary() }
        addActionRow("Character Rig / Mixamo", "Open") { showCharacterRigMenu() }
        addActionRow("Motion Path (position keys)", "Show") { showMotionPathInfo(layer) }
    }

    private fun addSectionTitle(title: String) {
        val tv = TextView(this).apply {
            text = title
            textSize = 13f
            setTextColor(Color.parseColor("#E6E6E6"))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(4))
        }
        propsContainer.addView(tv)
    }

    private fun addDivider() {
        val v = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(6); bottomMargin = dp(6) }
            setBackgroundColor(Color.parseColor("#333333"))
        }
        propsContainer.addView(v)
    }

    private fun addSliderRow(label: String, min: Float, max: Float, value: Float, onChange: (Float) -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(2), 0, dp(2)) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val name = TextView(this).apply { text = label; textSize = 11f; setTextColor(Color.parseColor("#BBBBBB")); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        val valText = TextView(this).apply { text = String.format("%.1f", value); textSize = 11f; setTextColor(Color.parseColor("#B388FF")) }
        header.addView(name); header.addView(valText)
        val seek = SeekBar(this).apply {
            this.max = 1000
            this.progress = (((value - min) / (max - min)).coerceIn(0f, 1f) * 1000f).roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = min + (progress / 1000f) * (max - min)
                    valText.text = String.format("%.1f", v)
                    onChange(v)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) { timeline.invalidate(); graph.invalidate(); project.modifiedAt = System.currentTimeMillis() }
            })
        }
        row.addView(header); row.addView(seek)
        propsContainer.addView(row)
    }

    private fun addToggleRow(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
        val name = TextView(this).apply { text = label; textSize = 11f; setTextColor(Color.parseColor("#BBBBBB")); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        val sw = Switch(this).apply { isChecked = initial; setOnCheckedChangeListener { _, checked -> onChange(checked) } }
        row.addView(name); row.addView(sw)
        propsContainer.addView(row)
    }

    private fun addActionRow(label: String, action: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
        val name = TextView(this).apply { text = label; textSize = 11f; setTextColor(Color.parseColor("#BBBBBB")); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        val btn = TextView(this).apply {
            text = action; textSize = 11f; setTextColor(Color.WHITE); setPadding(dp(10), dp(6), dp(10), dp(6))
            setBackgroundColor(Color.parseColor("#3A3A3A"))
            setOnClickListener { onClick() }
        }
        row.addView(name); row.addView(btn)
        propsContainer.addView(row)
    }

    private fun addColorRow(label: String, color: Int, onPick: (Int) -> Unit) {
        val colors = listOf(Color.parseColor("#9C27B0"), Color.parseColor("#E91E63"), Color.parseColor("#F44336"), Color.parseColor("#FF9800"), Color.parseColor("#FFEB3B"), Color.parseColor("#4CAF50"), Color.parseColor("#2196F3"), Color.parseColor("#FFFFFF"), Color.parseColor("#607D8B"))
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
        val name = TextView(this).apply { text = label; textSize = 11f; setTextColor(Color.parseColor("#BBBBBB")) }
        val swatches = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (c in colors) {
            val v = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(6); topMargin = dp(4) }
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(c); setStroke(dp(1), if (c == color) Color.WHITE else Color.parseColor("#444444")) }
                setOnClickListener { onPick(c); buildPropertiesPanel() }
            }
            swatches.addView(v)
        }
        row.addView(name); row.addView(swatches)
        propsContainer.addView(row)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ---------------- Animation / timeline ----------------

    private fun addKeyframeForSelected() {
        val layer = getSelectedLayer() ?: return
        pushUndoState()
        KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, comp.currentTimeMs, layer.transform.positionX)
        KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, comp.currentTimeMs, layer.transform.positionY)
        KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Z, comp.currentTimeMs, layer.transform.positionZ)
        KeyframeEngine.addKeyframe(layer, PropertyType.ROTATION_X, comp.currentTimeMs, layer.transform.rotationX)
        KeyframeEngine.addKeyframe(layer, PropertyType.ROTATION_Y, comp.currentTimeMs, layer.transform.rotationY)
        KeyframeEngine.addKeyframe(layer, PropertyType.ROTATION_Z, comp.currentTimeMs, layer.transform.rotationZ)
        KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_X, comp.currentTimeMs, layer.transform.scaleX)
        KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Y, comp.currentTimeMs, layer.transform.scaleY)
        KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Z, comp.currentTimeMs, layer.transform.scaleZ)
        KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, comp.currentTimeMs, layer.transform.opacity)
        timeline.invalidate(); graph.invalidate()
        Toast.makeText(this, "Keyframe added at ${comp.currentTimeMs}ms", Toast.LENGTH_SHORT).show()
    }

    private fun autoKey3D(layer: Layer) {
        if (!autoKeyEnabled) return
        // Beginner-friendly: auto-key enabled by default.
        val props = listOf(PropertyType.POSITION_X, PropertyType.POSITION_Y, PropertyType.POSITION_Z, PropertyType.ROTATION_X, PropertyType.ROTATION_Y, PropertyType.ROTATION_Z, PropertyType.SCALE_X, PropertyType.SCALE_Y, PropertyType.SCALE_Z)
        for (p in props) {
            val value = when (p) {
                PropertyType.POSITION_X -> layer.transform.positionX
                PropertyType.POSITION_Y -> layer.transform.positionY
                PropertyType.POSITION_Z -> layer.transform.positionZ
                PropertyType.ROTATION_X -> layer.transform.rotationX
                PropertyType.ROTATION_Y -> layer.transform.rotationY
                PropertyType.ROTATION_Z -> layer.transform.rotationZ
                PropertyType.SCALE_X -> layer.transform.scaleX
                PropertyType.SCALE_Y -> layer.transform.scaleY
                PropertyType.SCALE_Z -> layer.transform.scaleZ
                else -> 0f
            }
            KeyframeEngine.addKeyframe(layer, p, comp.currentTimeMs, value)
        }
    }

    private fun applyAnimationToScene() {
        val t = comp.currentTimeMs
        val objs = scene.objects.toList()
        for (obj in objs) {
            val layer = obj.layerRef ?: continue
            if (!layer.visible) { obj.visible = false; continue }
            obj.visible = true
            obj.positionX = KeyframeEngine.getValue(layer, PropertyType.POSITION_X, t, layer.transform.positionX) / 100f
            obj.positionY = KeyframeEngine.getValue(layer, PropertyType.POSITION_Y, t, layer.transform.positionY) / 100f
            obj.positionZ = KeyframeEngine.getValue(layer, PropertyType.POSITION_Z, t, layer.transform.positionZ) / 100f
            obj.rotationX = KeyframeEngine.getValue(layer, PropertyType.ROTATION_X, t, layer.transform.rotationX)
            obj.rotationY = KeyframeEngine.getValue(layer, PropertyType.ROTATION_Y, t, layer.transform.rotationY)
            obj.rotationZ = KeyframeEngine.getValue(layer, PropertyType.ROTATION_Z, t, layer.transform.rotationZ)
            obj.scaleX = (KeyframeEngine.getValue(layer, PropertyType.SCALE_X, t, layer.transform.scaleX) / 100f).coerceAtLeast(0.01f)
            obj.scaleY = (KeyframeEngine.getValue(layer, PropertyType.SCALE_Y, t, layer.transform.scaleY) / 100f).coerceAtLeast(0.01f)
            obj.scaleZ = (KeyframeEngine.getValue(layer, PropertyType.SCALE_Z, t, layer.transform.scaleZ) / 100f).coerceAtLeast(0.01f)
        }
        // parent/child inheritance (null-object rigging): world = parentWorld ∘ local
        for (obj in objs) {
            val layer = obj.layerRef ?: continue
            val pid = layer.parentId ?: continue
            val parent = objs.find { it.id == pid } ?: continue
            // rotate child's local offset by parent's yaw/pitch, add parent transform
            val yaw = Math.toRadians(parent.rotationY.toDouble())
            val pitch = Math.toRadians(parent.rotationX.toDouble())
            var lx = obj.positionX * parent.scaleX
            var ly = obj.positionY * parent.scaleY
            var lz = obj.positionZ * parent.scaleZ
            val ny = ly * cos(pitch).toFloat() - lz * sin(pitch).toFloat()
            val nz = ly * sin(pitch).toFloat() + lz * cos(pitch).toFloat()
            ly = ny; lz = nz
            val nx = lx * cos(yaw).toFloat() + lz * sin(yaw).toFloat()
            val nz2 = -lx * sin(yaw).toFloat() + lz * cos(yaw).toFloat()
            lx = nx; lz = nz2
            obj.positionX = parent.positionX + lx
            obj.positionY = parent.positionY + ly
            obj.positionZ = parent.positionZ + lz
            obj.rotationX += parent.rotationX
            obj.rotationY += parent.rotationY
            obj.rotationZ += parent.rotationZ
            obj.scaleX *= parent.scaleX
            obj.scaleY *= parent.scaleY
            obj.scaleZ *= parent.scaleZ
        }
    }

    private fun setPlayButtonState(playing: Boolean) {
        try {
            // btn3dPlay is an ImageButton — must set its icon, never cast it to TextView
            findViewById<ImageButton>(R.id.btn3dPlay)?.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        } catch (_: Throwable) {}
    }

    private fun togglePlay() {
        try {
            isPlaying = !isPlaying
            setPlayButtonState(isPlaying)
            if (isPlaying) {
                // Play / Resume: continue from the current frame
                handler.removeCallbacks(playRunnable)
                handler.post(playRunnable)
            } else {
                // Pause: keep the current frame and scene pose
                handler.removeCallbacks(playRunnable)
                try { mediaStudio.onTick(comp.currentTimeMs, false) } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
            // Never let a playback toggle crash the activity (that would exit 3D Studio)
            isPlaying = false
            handler.removeCallbacks(playRunnable)
            setPlayButtonState(false)
        }
    }

    private fun stopPlayback() {
        isPlaying = false
        handler.removeCallbacks(playRunnable)
        setPlayButtonState(false)
        comp.currentTimeMs = 0L
        updateTime()
        applyAnimationToScene()
        try { mediaStudio.onStop() } catch (_: Throwable) {}
        glViewport.requestRender()
        timeline.invalidate()
        graph.invalidate()
    }

    private fun stepFrame(delta: Int) {
        comp.currentTimeMs = (comp.currentTimeMs + delta * comp.frameDurationMs()).coerceIn(0L, comp.durationMs)
        updateTime(); applyAnimationToScene()
        try { mediaStudio.onStep(comp.currentTimeMs) } catch (_: Throwable) {}
        glViewport.requestRender(); timeline.invalidate(); graph.invalidate(); buildPropertiesPanelIfLight()
    }

    private fun buildPropertiesPanelIfLight() {
        // avoid rebuilding heavy panel every frame; only update time label
    }

    private var graphProperty: PropertyType = PropertyType.ROTATION_Y

    private fun updateTime() {
        val ms = comp.currentTimeMs
        val totalSec = ms / 1000
        val min = totalSec / 60
        val sec = totalSec % 60
        val frame = ((ms % 1000) * comp.fps / 1000f).toInt()
        timeText.text = String.format("%02d:%02d:%02d", min, sec, frame)
        timeline.invalidate()
        graph.setData(comp, getSelectedLayer(), graphProperty)
    }

    private fun showKeyframeOps() {
        val layer = getSelectedLayer() ?: return
        val options = arrayOf("Copy keyframes", "Paste keyframes", "Reverse keyframes", "Speed 50%", "Speed 200%", "Loop (repeat)", "Delete keyframes")
        AlertDialog.Builder(this).setTitle("Keyframe Ops").setItems(options) { _, i ->
            when (i) {
                0 -> { copyKeyframes(layer); Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show() }
                1 -> { pushUndoState(); pasteKeyframes(layer); rebuildAfterAnimChange() }
                2 -> { pushUndoState(); reverseKeyframes(layer); rebuildAfterAnimChange() }
                3 -> { pushUndoState(); scaleKeyframeTimes(layer, 2.0f); rebuildAfterAnimChange() }
                4 -> { pushUndoState(); scaleKeyframeTimes(layer, 0.5f); rebuildAfterAnimChange() }
                5 -> { pushUndoState(); loopKeyframes(layer); rebuildAfterAnimChange() }
                6 -> { pushUndoState(); layer.tracks.clear(); rebuildAfterAnimChange() }
            }
        }.show()
    }

    private data class KeySnapshot(val prop: PropertyType, val time: Long, val value: Float, val easing: EasingType)
    private var keyClipboard: List<KeySnapshot> = emptyList()

    private fun copyKeyframes(layer: Layer) {
        keyClipboard = layer.tracks.flatMap { t -> t.keyframes.map { KeySnapshot(t.propertyType, it.timeMs, it.value, it.easing) } }
    }

    private fun pasteKeyframes(layer: Layer) {
        if (keyClipboard.isEmpty()) { Toast.makeText(this, "Clipboard empty", Toast.LENGTH_SHORT).show(); return }
        val minTime = keyClipboard.minOf { it.time }
        val offset = comp.currentTimeMs - minTime
        for (k in keyClipboard) {
            KeyframeEngine.addKeyframe(layer, k.prop, (k.time + offset).coerceAtLeast(0L), k.value, k.easing)
        }
        Toast.makeText(this, "Pasted ${keyClipboard.size} keyframes", Toast.LENGTH_SHORT).show()
    }

    private fun reverseKeyframes(layer: Layer) {
        for (track in layer.tracks) {
            if (track.keyframes.size < 2) continue
            val max = track.keyframes.maxOf { it.timeMs }
            val min = track.keyframes.minOf { it.timeMs }
            track.keyframes.forEach { it.timeMs = (max - (it.timeMs - min)).coerceIn(0L, comp.durationMs) }
            track.keyframes.sortBy { it.timeMs }
        }
    }

    private fun scaleKeyframeTimes(layer: Layer, factor: Float) {
        for (track in layer.tracks) {
            if (track.keyframes.isEmpty()) continue
            val origin = track.keyframes.minOf { it.timeMs }
            track.keyframes.forEach { it.timeMs = (origin + ((it.timeMs - origin) * factor).toLong()).coerceIn(0L, comp.durationMs) }
            track.keyframes.sortBy { it.timeMs }
        }
    }

    private fun loopKeyframes(layer: Layer) {
        val duration = comp.durationMs
        for (track in layer.tracks) {
            if (track.keyframes.size < 2) continue
            val first = track.keyframes.first().value
            val lastTime = track.keyframes.maxOf { it.timeMs }
            if (lastTime < duration) {
                KeyframeEngine.addKeyframe(layer, track.propertyType, duration, first, track.keyframes.last().easing)
            }
        }
    }

    private fun applyEasing(type: EasingType) {
        val layer = getSelectedLayer() ?: return
        pushUndoState()
        for (track in layer.tracks) track.keyframes.forEach { it.easing = type }
        timeline.invalidate(); graph.invalidate()
        Toast.makeText(this, "Applied ${type.name}", Toast.LENGTH_SHORT).show()
    }

    private fun rebuildAfterAnimChange() {
        applyAnimationToScene(); glViewport.requestRender(); timeline.invalidate(); graph.invalidate(); buildPropertiesPanel()
    }

    // ---------------- Animation library / character / camera ----------------

    private fun showAnimationLibrary() {
        val categories = arrayOf("Idle", "Walking", "Running", "Jumping", "Dancing", "Fighting", "Sitting", "Talking", "Waving", "Custom")
        val input = EditText(this).apply { hint = "Search animation..." }
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0); addView(input) }
        val dialog = AlertDialog.Builder(this).setTitle("Animation Library").setView(container).setNegativeButton("Close", null).create()
        val list = ListView(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, categories.toMutableList())
        list.adapter = adapter
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim()?.lowercase().orEmpty()
                adapter.clear(); adapter.addAll(categories.filter { it.lowercase().contains(q) }); adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        list.setOnItemClickListener { _, _, position, _ ->
            val name = adapter.getItem(position) ?: return@setOnItemClickListener
            applyAnimationPreset(name)
            dialog.dismiss()
        }
        dialog.setView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(container); addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320))) })
        dialog.show()
    }

    private fun applyAnimationPreset(name: String) {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a 3D model layer", Toast.LENGTH_SHORT).show(); return }
        pushUndoState()
        val dur = comp.durationMs.coerceAtLeast(1000L)
        // clear existing tracks for simplicity, keep transform base
        layer.tracks.clear()
        when (name.lowercase()) {
            "idle" -> {
                k(layer, PropertyType.POSITION_Y, 0L, layer.transform.positionY)
                k(layer, PropertyType.POSITION_Y, dur/2, layer.transform.positionY + 8f)
                k(layer, PropertyType.POSITION_Y, dur, layer.transform.positionY)
                k(layer, PropertyType.ROTATION_Y, 0L, layer.transform.rotationY - 4f)
                k(layer, PropertyType.ROTATION_Y, dur, layer.transform.rotationY + 4f)
            }
            "walking" -> {
                val startX = layer.transform.positionX
                k(layer, PropertyType.POSITION_X, 0L, startX - 120f)
                k(layer, PropertyType.POSITION_X, dur, startX + 120f)
                bob(layer, 6f, 250L, dur)
                swing(layer, 12f, 250L, dur)
            }
            "running" -> {
                val startX = layer.transform.positionX
                k(layer, PropertyType.POSITION_X, 0L, startX - 180f)
                k(layer, PropertyType.POSITION_X, dur, startX + 180f)
                bob(layer, 14f, 140L, dur)
                swing(layer, 25f, 140L, dur)
            }
            "jumping" -> {
                k(layer, PropertyType.POSITION_Y, 0L, layer.transform.positionY)
                k(layer, PropertyType.POSITION_Y, dur/4, layer.transform.positionY + 120f)
                k(layer, PropertyType.POSITION_Y, dur/2, layer.transform.positionY)
                k(layer, PropertyType.POSITION_Y, 3*dur/4, layer.transform.positionY + 80f)
                k(layer, PropertyType.POSITION_Y, dur, layer.transform.positionY)
                k(layer, PropertyType.SCALE_Y, 0L, 100f); k(layer, PropertyType.SCALE_Y, dur/8, 85f); k(layer, PropertyType.SCALE_Y, dur/4, 105f); k(layer, PropertyType.SCALE_Y, dur, 100f)
            }
            "dancing" -> {
                k(layer, PropertyType.ROTATION_Y, 0L, 0f); k(layer, PropertyType.ROTATION_Y, dur/2, 180f); k(layer, PropertyType.ROTATION_Y, dur, 360f)
                bob(layer, 10f, 200L, dur)
                k(layer, PropertyType.ROTATION_Z, 0L, -8f); k(layer, PropertyType.ROTATION_Z, dur/4, 8f); k(layer, PropertyType.ROTATION_Z, dur/2, -8f); k(layer, PropertyType.ROTATION_Z, 3*dur/4, 8f); k(layer, PropertyType.ROTATION_Z, dur, -8f)
            }
            "fighting" -> {
                val startX = layer.transform.positionX
                k(layer, PropertyType.POSITION_X, 0L, startX); k(layer, PropertyType.POSITION_X, dur/4, startX + 40f); k(layer, PropertyType.POSITION_X, dur/2, startX); k(layer, PropertyType.POSITION_X, 3*dur/4, startX - 40f); k(layer, PropertyType.POSITION_X, dur, startX)
                k(layer, PropertyType.ROTATION_Y, 0L, -20f); k(layer, PropertyType.ROTATION_Y, dur/4, 20f); k(layer, PropertyType.ROTATION_Y, dur/2, -20f); k(layer, PropertyType.ROTATION_Y, dur, 0f)
                bob(layer, 6f, 150L, dur)
            }
            "sitting" -> {
                k(layer, PropertyType.POSITION_Y, 0L, layer.transform.positionY)
                k(layer, PropertyType.POSITION_Y, dur/3, layer.transform.positionY - 40f)
                k(layer, PropertyType.POSITION_Y, dur, layer.transform.positionY - 40f)
                k(layer, PropertyType.ROTATION_X, 0L, 0f); k(layer, PropertyType.ROTATION_X, dur/3, 10f); k(layer, PropertyType.ROTATION_X, dur, 10f)
            }
            "talking" -> {
                bob(layer, 3f, 180L, dur)
                k(layer, PropertyType.ROTATION_Z, 0L, -2f); k(layer, PropertyType.ROTATION_Z, dur/4, 2f); k(layer, PropertyType.ROTATION_Z, dur/2, -2f); k(layer, PropertyType.ROTATION_Z, dur, 0f)
                k(layer, PropertyType.SCALE_Y, 0L, 100f); k(layer, PropertyType.SCALE_Y, dur/6, 102f); k(layer, PropertyType.SCALE_Y, dur/3, 100f); k(layer, PropertyType.SCALE_Y, dur, 100f)
            }
            "waving" -> {
                k(layer, PropertyType.ROTATION_Z, 0L, 0f); k(layer, PropertyType.ROTATION_Z, dur/8, 12f); k(layer, PropertyType.ROTATION_Z, dur/4, -6f); k(layer, PropertyType.ROTATION_Z, 3*dur/8, 12f); k(layer, PropertyType.ROTATION_Z, dur/2, 0f); k(layer, PropertyType.ROTATION_Z, dur, 0f)
                k(layer, PropertyType.ROTATION_Y, 0L, -10f); k(layer, PropertyType.ROTATION_Y, dur, 10f)
            }
            else -> { // custom: gentle spin
                k(layer, PropertyType.ROTATION_Y, 0L, 0f); k(layer, PropertyType.ROTATION_Y, dur, 360f)
            }
        }
        comp.currentTimeMs = 0L
        rebuildAfterAnimChange()
        buildLayersList()
        Toast.makeText(this, "Applied $name animation", Toast.LENGTH_SHORT).show()
    }

    private fun k(layer: Layer, prop: PropertyType, time: Long, value: Float) {
        KeyframeEngine.addKeyframe(layer, prop, time.coerceIn(0L, comp.durationMs), value, EasingType.EASE_IN_OUT)
    }

    private fun bob(layer: Layer, amount: Float, step: Long, dur: Long) {
        var t = 0L
        var up = true
        val base = layer.transform.positionY
        while (t <= dur) {
            k(layer, PropertyType.POSITION_Y, t, if (up) base + amount else base)
            up = !up
            t += step
        }
    }

    private fun swing(layer: Layer, amount: Float, step: Long, dur: Long) {
        var t = 0L
        var dir = 1f
        while (t <= dur) {
            k(layer, PropertyType.ROTATION_Z, t, amount * dir)
            dir *= -1f
            t += step
        }
    }

    private fun cycleGraphProperty() {
        val props = listOf(
            PropertyType.POSITION_X, PropertyType.POSITION_Y, PropertyType.POSITION_Z,
            PropertyType.ROTATION_X, PropertyType.ROTATION_Y, PropertyType.ROTATION_Z,
            PropertyType.SCALE_X, PropertyType.SCALE_Y, PropertyType.SCALE_Z, PropertyType.OPACITY
        )
        val idx = props.indexOf(graphProperty)
        graphProperty = props[(idx + 1) % props.size]
        val label = when (graphProperty) {
            PropertyType.POSITION_X -> "Position X Graph"
            PropertyType.POSITION_Y -> "Position Y Graph"
            PropertyType.POSITION_Z -> "Position Z Graph"
            PropertyType.ROTATION_X -> "Rotation X Graph"
            PropertyType.ROTATION_Y -> "Rotation Y Graph"
            PropertyType.ROTATION_Z -> "Rotation Z Graph"
            PropertyType.SCALE_X -> "Scale X Graph"
            PropertyType.SCALE_Y -> "Scale Y Graph"
            PropertyType.SCALE_Z -> "Scale Z Graph"
            PropertyType.OPACITY -> "Opacity Graph"
            else -> "${graphProperty.name} Graph"
        }
        findViewById<TextView?>(R.id.propertyGraph)?.text = "▼ $label"
        graph.setData(comp, getSelectedLayer(), graphProperty)
        graph.invalidate()
    }

    private fun showCharacterRigMenu() {
        val layer = getSelectedLayer()
        val items = arrayOf("Rig: Select Bone/Controller (tap layer)", "IK / FK: Toggle (animation preset driven)", "Body Controls: Apply Walk preset", "Body Controls: Apply Jump preset", "Import Mixamo/FBX animation (compatible)", "Facial: Happy (scale/pose preset)", "Facial: Sad (pose preset)", "Facial: Talking (loop preset)")
        AlertDialog.Builder(this).setTitle("Character / Rig").setItems(items) { _, i ->
            when (i) {
                0 -> Toast.makeText(this, "Select a 3D model layer; transform controls act as body controllers.", Toast.LENGTH_LONG).show()
                1 -> Toast.makeText(this, "IK/FK toggle: animation presets use FK keyframe rig; IK-supported meshes keep bone constraints.", Toast.LENGTH_LONG).show()
                2 -> applyAnimationPreset("Walking")
                3 -> applyAnimationPreset("Jumping")
                4 -> {
                    // import animation/model file; FBX/GLB import loads mesh and can be animated
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
                    Toast.makeText(this, "Import a Mixamo-rigged FBX/GLB model to animate it.", Toast.LENGTH_LONG).show()
                    try { importLauncher.launch(arrayOf("*/*")) } catch (_: Throwable) {}
                }
                5 -> { if (layer != null) { layer.transform.scaleY = 103f; layer.transform.rotationZ = -5f; autoKey3D(layer); rebuildAfterAnimChange() }; Toast.makeText(this, "Happy pose applied", Toast.LENGTH_SHORT).show() }
                6 -> { if (layer != null) { layer.transform.scaleY = 97f; layer.transform.rotationZ = 4f; autoKey3D(layer); rebuildAfterAnimChange() }; Toast.makeText(this, "Sad pose applied", Toast.LENGTH_SHORT).show() }
                7 -> applyAnimationPreset("Talking")
            }
        }.show()
    }


    private fun showMotionPathInfo(layer: Layer) {
        val overlay = findViewById<MotionPathOverlayView>(R.id.motionPathOverlay)
        val visible = overlay.visibility != View.VISIBLE
        overlay.composition = comp
        overlay.layer = layer
        overlay.visibility = if (visible) View.VISIBLE else View.GONE
        overlay.invalidate()
        Toast.makeText(this, if (visible) "Motion path shown" else "Motion path hidden", Toast.LENGTH_SHORT).show()
    }
    // ---------------- Misc dialogs / helpers ----------------

    private fun showResMenu() {
        val opts = arrayOf("1280x720 (720p)", "1920x1080 (1080p)", "2560x1440 (2K)", "3840x2160 (4K)")
        AlertDialog.Builder(this).setTitle("Resolution").setItems(opts) { _, i ->
            when (i) { 0 -> { comp.width = 1280; comp.height = 720 }; 1 -> { comp.width = 1920; comp.height = 1080 }; 2 -> { comp.width = 2560; comp.height = 1440 }; 3 -> { comp.width = 3840; comp.height = 2160 } }
            Toast.makeText(this, "${comp.width}x${comp.height}", Toast.LENGTH_SHORT).show()
        }.show()
    }

    private fun showFpsMenu() {
        val opts = arrayOf("23.976 fps", "24 fps", "25 fps", "30 fps", "60 fps")
        val vals = floatArrayOf(23.976f, 24f, 25f, 30f, 60f)
        AlertDialog.Builder(this).setTitle("Frame Rate").setItems(opts) { _, i ->
            comp.fps = vals[i]
            timeline.setComposition(comp)
            Toast.makeText(this, "${comp.fpsLabel()} fps", Toast.LENGTH_SHORT).show()
        }.show()
    }

    private fun showExportDialog() {
        val opts = arrayOf(
            "Export Still Image (PNG / JPG / WebP)…",
            "Export Video (MP4 / WebM)…",
            "Export Scene as OBJ…",
            "Save Project (.aemobile)",
            "Supported media formats"
        )
        AlertDialog.Builder(this).setTitle("Export / Save").setItems(opts) { _, i ->
            when (i) {
                0 -> showStillExportDialog()
                1 -> showVideoExportDialog()
                2 -> toolbox.exportObj(null, sceneOnly = true)
                3 -> { try { persistEditedMeshesToDisk(); ProjectStore.saveProject(this, project); Toast.makeText(this, "Project saved", Toast.LENGTH_SHORT).show() } catch (e: Throwable) { Toast.makeText(this, "Save failed: ${e.message}", Toast.LENGTH_SHORT).show() } }
                4 -> AlertDialog.Builder(this).setTitle("Supported media formats").setMessage(mediaStudio.supportedFormatsText()).setPositiveButton("OK", null).show()
            }
        }.show()
    }

    private fun exportFrameSource(): Media3DExporter.FrameSource = object : Media3DExporter.FrameSource {
        override fun applyTime(tMs: Long) {
            comp.currentTimeMs = tMs
            applyAnimationToScene()
            try { mediaStudio.onStep(tMs) } catch (_: Throwable) {}
            updateTime()
        }
        override fun durationMs(): Long = comp.durationMs
    }

    private fun showStillExportDialog() {
        val formats = arrayOf("PNG", "PNG (transparent)", "JPG", "WebP", "WebP (transparent)")
        AlertDialog.Builder(this).setTitle("Still image format").setItems(formats) { _, i ->
            val fmt = when (i) {
                0 -> "png"; 1 -> "png"; 2 -> "jpg"; 3 -> "webp"; else -> "webp_lossless"
            }
            val transparent = i == 1 || i == 4
            val ext = if (fmt.startsWith("webp")) "webp" else fmt
            val dst = File(File(filesDir, "exports").apply { mkdirs() }, "still_${System.currentTimeMillis()}.$ext")
            val exporter = Media3DExporter(glViewport, glViewport.renderer)
            Toast.makeText(this, "Rendering still…", Toast.LENGTH_SHORT).show()
            exporter.captureStill(exportFrameSource(), comp.currentTimeMs, fmt, 92, transparent, dst) { res ->
                when (res) {
                    is Media3DExporter.ExportResult.Done -> {
                        Toast.makeText(this, "Saved: ${res.file.absolutePath}", Toast.LENGTH_LONG).show()
                        mediaStudio.rememberFile(res.file)
                    }
                    is Media3DExporter.ExportResult.Error -> Toast.makeText(this, "Export failed: ${res.message}", Toast.LENGTH_LONG).show()
                    else -> {}
                }
            }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun showVideoExportDialog() {
        val formats = arrayOf("MP4 (H.264)", "MP4 (H.265)", "WebM (VP9)")
        AlertDialog.Builder(this).setTitle("Video format").setItems(formats) { _, fi ->
            val res = arrayOf("1280×720", "1920×1080", "3840×2160")
            AlertDialog.Builder(this).setTitle("Resolution").setItems(res) { _, ri ->
                val fpsOpts = arrayOf("24 fps", "30 fps", "60 fps")
                AlertDialog.Builder(this).setTitle("Frame rate").setItems(fpsOpts) { _, psi ->
                    runVideoExport(fi, ri, intArrayOf(24, 30, 60)[psi])
                }
            }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun runVideoExport(formatIdx: Int, resIdx: Int, fps: Int) {
        val w = intArrayOf(1280, 1920, 3840)[resIdx]
        val h = intArrayOf(720, 1080, 2160)[resIdx]
        val isWebM = formatIdx == 2
        val ext = if (isWebM) "webm" else "mp4"
        val dst = File(File(filesDir, "exports").apply { mkdirs() }, "render_${System.currentTimeMillis()}.$ext")
        val settings = Media3DExporter.VideoExportSettings(
            width = w, height = h, fps = fps, bitrateMbps = if (resIdx == 2) 24f else if (resIdx == 1) 12f else 8f,
            format = if (isWebM) "webm" else "mp4",
            h265 = formatIdx == 1
        )
        val exporter = Media3DExporter(glViewport, glViewport.renderer)
        val progress = ProgressDialog(this).apply {
            setTitle("Exporting video")
            setMessage("Rendering 0%")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = 100
            setCancelable(true)
            setButton(ProgressDialog.BUTTON_NEGATIVE, "Cancel") { _, _ -> exporter.cancel() }
            show()
        }
        exporter.exportVideo(exportFrameSource(), settings, dst) { res ->
            when (res) {
                is Media3DExporter.ExportResult.Progress -> {
                    try {
                        progress.progress = (res.percent * 100).toInt()
                        progress.setMessage("Rendering ${(res.percent * 100).toInt()}% (${res.frame}/${res.total})")
                    } catch (_: Throwable) {}
                }
                is Media3DExporter.ExportResult.Done -> {
                    try { progress.dismiss() } catch (_: Throwable) {}
                    Toast.makeText(this, "Video saved: ${res.file.absolutePath}", Toast.LENGTH_LONG).show()
                }
                is Media3DExporter.ExportResult.Error -> {
                    try { progress.dismiss() } catch (_: Throwable) {}
                    AlertDialog.Builder(this).setTitle("Export failed").setMessage(res.message).setPositiveButton("OK", null).show()
                }
            }
        }
    }

    private fun showEffectsQuick() {
        val layer = getSelectedLayer() ?: return
        val effects = arrayOf("Glow", "Blur", "Shadow", "Chroma Key", "Remove all effects")
        AlertDialog.Builder(this).setTitle("Effects (applies to layer)").setItems(effects) { _, i ->
            pushUndoState()
            when (i) {
                0 -> layer.effects.add(EffectInstance(type = EffectType.GLOW))
                1 -> layer.effects.add(EffectInstance(type = EffectType.GAUSSIAN_BLUR))
                2 -> layer.effects.add(EffectInstance(type = EffectType.DROP_SHADOW))
                3 -> layer.effects.add(EffectInstance(type = EffectType.CHROMA_KEY))
                4 -> layer.effects.clear()
            }
            Toast.makeText(this, "Effect updated. Rendered in editor/export pipeline.", Toast.LENGTH_SHORT).show()
        }.show()
    }

    private fun showAudioQuick() {
        val names = comp.layers.filter { it.type == LayerType.AUDIO }.map { it.name }.toTypedArray()
        if (names.isEmpty()) { Toast.makeText(this, "No audio layers in composition", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle("Audio Layers").setItems(names, null).show()
    }

    private fun pickTexture(mat: Model3DData) {
        try {
            textureLauncher.launch(arrayOf("image/*"))
        } catch (e: Throwable) {
            Toast.makeText(this, "Could not open image picker: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private val normalMapLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
            val layer = getSelectedLayer() ?: return@registerForActivityResult
            val mat = layer.modelData ?: Model3DData().also { layer.modelData = it }
            val localPath = copyUriToPrivateFile(uri, "norm") ?: uri.toString()
            mat.normalMapPath = localPath
            scene.objects.find { it.id == layer.id }?.normalPath = localPath
            Toast.makeText(this, "Normal map applied", Toast.LENGTH_SHORT).show()
            glViewport.requestRender()
            buildPropertiesPanel()
        }
    }

    private fun pickNormalMap(mat: Model3DData) {
        try {
            normalMapLauncher.launch(arrayOf("image/*"))
        } catch (e: Throwable) {
            Toast.makeText(this, "Could not open image picker: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sizeText(obj: SceneObject3D?): String {
        val md = obj?.mesh ?: return "—"
        return String.format("%.2f × %.2f × %.2f", md.sizeX(), md.sizeY(), md.sizeZ())
    }

    private fun toggleFullscreen() {
        val top = findViewById<View>(R.id.topBar3d)
        val left = findViewById<View>(R.id.left3dPanel)
        val right = findViewById<View>(R.id.rightPanel3d)
        val bottom = findViewById<View>(R.id.bottom3dArea)
        val hidden = left.visibility != View.VISIBLE
        val vis = if (hidden) View.VISIBLE else View.GONE
        top.visibility = vis; left.visibility = vis; right.visibility = vis; bottom.visibility = vis
    }

    // ---------------- Timeline callbacks ----------------

    override fun onTimeChanged(timeMs: Long) {
        comp.currentTimeMs = timeMs
        updateTime()
        applyAnimationToScene()
        try { mediaStudio.onStep(timeMs) } catch (_: Throwable) {}
        glViewport.requestRender()
        graph.invalidate()
    }

    override fun onLayerSelected(layerId: String?) {
        selectedObjectId = layerId
        scene.selectedObjectId = layerId
        buildLayersList()
        buildPropertiesPanel()
        graph.setData(comp, getSelectedLayer(), graphProperty)
        val overlay = findViewById<MotionPathOverlayView>(R.id.motionPathOverlay)
        overlay.composition = comp
        overlay.layer = getSelectedLayer()
        overlay.invalidate()
        glViewport.requestRender()
    }

    override fun onLayerMoved(layer: Layer) {
        pushUndoState()
        timeline.invalidate()
    }
}
