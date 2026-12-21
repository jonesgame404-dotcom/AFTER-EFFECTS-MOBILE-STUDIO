package com.aftereffects.mobilestudio.ui

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.aftereffects.mobilestudio.R
import com.aftereffects.mobilestudio.engine.*
import com.aftereffects.mobilestudio.export.*
import com.aftereffects.mobilestudio.model.*
import com.aftereffects.mobilestudio.engine.KeyframeEngine
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

class EditorActivity : AppCompatActivity(), CompositionOverlayView.OverlayListener, TimelineView.TimelineListener, GraphEditorView.GraphListener {

    private lateinit var previewImage: ImageView
    private var lastRenderedBitmap: android.graphics.Bitmap? = null
    private var eyedropperTargetEffect: EffectInstance? = null
    private var eyedropperTargetParam: String = "keyColor" 
    private lateinit var overlayView: CompositionOverlayView
    private lateinit var timelineView: TimelineView
    private lateinit var graphEditorView: GraphEditorView
    private lateinit var timecodeText: TextView
    private lateinit var layerListContainer: LinearLayout
    private lateinit var effectsListContainer: LinearLayout
    private lateinit var propertiesContainer: LinearLayout
    private lateinit var effectsScroll: ScrollView
    private lateinit var propertiesScroll: ScrollView
    private lateinit var panelTitle: TextView
    private lateinit var searchEffects: EditText
    private lateinit var previewCompName: TextView
    private lateinit var previewInfo: TextView
    private lateinit var btnCameraViewSelect: TextView

    private lateinit var project: Project
    private lateinit var comp: Composition
    private lateinit var renderEngine: RenderEngine

    private var currentTool: ToolType = ToolType.SELECT
    private var isPlaying = false
    private val handler = Handler(Looper.getMainLooper())
    private val renderExecutor = Executors.newSingleThreadExecutor()
    private var lastRenderedTime = -1L
    private var pendingRender = false

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private val maxUndo = 40

    private var selectedLayerId: String? = null
    private val selectedLayerIds = mutableSetOf<String>()
    private var copiedLayer: Layer? = null
    private var zoomLevel = 1.0f
    private lateinit var compTabsContainer: LinearLayout
    private var lastLayerRowTapAt = 0L
    private var lastLayerRowTapId = ""

    private var importType: String = "image" // image, video, audio, model
    private var projectFilePath: String? = null
    private var lastProjectFileMtime: Long = 0L

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Throwable) { }
            handleImportedUri(uri)
        }
    }

    private val openProjectLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                if (text != null) {
                    val loaded = ProjectStore.sanitize(com.google.gson.Gson().fromJson(text, Project::class.java))
                    if (loaded != null) {
                        pushUndo()
                        project = loaded
                        comp = project.activeComp() ?: project.compositions.firstOrNull() ?: createDefaultComp()
                        project.activeCompositionId = comp.id
                        selectedLayerId = null
                        refreshAll()
                        Toast.makeText(this, "Project opened", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Throwable) {
                Toast.makeText(this, "Could not open project: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val playRunnable = object : Runnable {
        override fun run() {
            if (!isPlaying) return
            val frameMs = comp.frameDurationMs()
            comp.currentTimeMs += frameMs
            // Loop inside the work area when it is enabled and not full-length (AE behavior)
            val waStart = comp.workAreaStartMs
            val waEnd = comp.workAreaEndMs.coerceAtMost(comp.durationMs)
            val waActive = comp.loopWorkArea && (waStart > 0L || waEnd < comp.durationMs) && waEnd > waStart
            if (waActive && comp.currentTimeMs >= waEnd) {
                comp.currentTimeMs = waStart
            } else if (comp.currentTimeMs >= comp.durationMs) {
                comp.currentTimeMs = waStart
            }
            updateTimecode()
            timelineView.invalidate()
            graphEditorView.invalidate()
            requestRender()
            handler.postDelayed(this, frameMs)
        }
    }

    private val autoSaveRunnable = object : Runnable {
        override fun run() {
            try { ProjectStore.autoSave(this@EditorActivity, project) } catch (_: Throwable) {}
            handler.postDelayed(this, 30000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)

        renderEngine = RenderEngine(this)
        renderEngine.compResolver = { id -> if (this::project.isInitialized) project.compositions.find { it.id == id } else null }

        previewImage = findViewById(R.id.previewImage)
        val eyedropperListener = View.OnTouchListener { v, event ->
            val fx = eyedropperTargetEffect
            if (fx != null && event.action == android.view.MotionEvent.ACTION_UP) {
                val bmp = lastRenderedBitmap
                if (bmp != null) {
                    val ivW = v.width.toFloat().coerceAtLeast(1f)
                    val ivH = v.height.toFloat().coerceAtLeast(1f)
                    val bmpW = bmp.width.toFloat()
                    val bmpH = bmp.height.toFloat()
                    // fitCenter mapping (previewImage fills same area)
                    val scale = minOf(ivW / bmpW, ivH / bmpH)
                    val dw = bmpW * scale
                    val dh = bmpH * scale
                    val left = (ivW - dw) / 2f
                    val top = (ivH - dh) / 2f
                    val bx = ((event.x - left) / scale).toInt().coerceIn(0, bmp.width - 1)
                    val by = ((event.y - top) / scale).toInt().coerceIn(0, bmp.height - 1)
                    val sampled = bmp.getPixel(bx, by)
                    val param = fx.params.find { it.name == eyedropperTargetParam } ?: fx.params.find { it.name == "keyColor" }
                    if (param != null) {
                        pushUndo()
                        param.colorValue = sampled
                        fx.params.find { it.name == "screenType" }?.selectedOption = 2
                    }
                    eyedropperTargetEffect = null
                    Toast.makeText(this, "Key color sampled: #${Integer.toHexString(sampled).uppercase()}", Toast.LENGTH_SHORT).show()
                    requestRender()
                    refreshPropertiesPanel()
                }
                true
            } else if (fx != null) {
                true
            } else {
                false
            }
        }
        previewImage.setOnTouchListener(eyedropperListener)
        overlayView = findViewById(R.id.overlayView)
        overlayView.setOnTouchListener { v, event ->
            val fx = eyedropperTargetEffect
            if (fx != null && event.action == android.view.MotionEvent.ACTION_UP) {
                val bmp = lastRenderedBitmap
                if (bmp != null) {
                    val ivW = v.width.toFloat().coerceAtLeast(1f)
                    val ivH = v.height.toFloat().coerceAtLeast(1f)
                    val bmpW = bmp.width.toFloat()
                    val bmpH = bmp.height.toFloat()
                    val scale = minOf(ivW / bmpW, ivH / bmpH)
                    val dw = bmpW * scale
                    val dh = bmpH * scale
                    val left = (ivW - dw) / 2f
                    val top = (ivH - dh) / 2f
                    val bx = ((event.x - left) / scale).toInt().coerceIn(0, bmp.width - 1)
                    val by = ((event.y - top) / scale).toInt().coerceIn(0, bmp.height - 1)
                    val sampled = bmp.getPixel(bx, by)
                    val param = fx.params.find { it.name == eyedropperTargetParam } ?: fx.params.find { it.name == "keyColor" }
                    if (param != null) {
                        pushUndo()
                        param.colorValue = sampled
                        fx.params.find { it.name == "screenType" }?.selectedOption = 2
                    }
                    eyedropperTargetEffect = null
                    Toast.makeText(this, "Key color sampled: #${Integer.toHexString(sampled).uppercase()}", Toast.LENGTH_SHORT).show()
                    requestRender()
                    refreshPropertiesPanel()
                }
                true
            } else if (fx != null) {
                true
            } else {
                false
            }
        }
        timelineView = findViewById(R.id.timelineView)
        graphEditorView = findViewById(R.id.graphEditorView)
        timecodeText = findViewById(R.id.txtTimecode)
        layerListContainer = findViewById(R.id.layerListContainer)
        effectsListContainer = findViewById(R.id.effectsListContainer)
        propertiesContainer = findViewById(R.id.propertiesContainer)
        effectsScroll = findViewById(R.id.effectsScroll)
        propertiesScroll = findViewById(R.id.propertiesScroll)
        panelTitle = findViewById(R.id.panelTitle)
        searchEffects = findViewById(R.id.searchEffects)
        previewCompName = findViewById(R.id.previewCompName)
        previewInfo = findViewById(R.id.previewInfo)
        btnCameraViewSelect = findViewById(R.id.btnCameraViewSelect)
        btnCameraViewSelect.setOnClickListener { showCameraViewMenu() }

        overlayView.listener = this
        timelineView.listener = this
        graphEditorView.listener = this
        compTabsContainer = findViewById(R.id.compTabsContainer)

        loadOrCreateProject()
        setupTopBar()
        setupTools()
        setupTransport()
        setupRightPanel()
        setupTimelineControls()
        setupGraphControls()

        overlayView.setComposition(comp)
        timelineView.setComposition(comp)
        graphEditorView.setData(comp, null)

        selectTool(ToolType.SELECT)
        refreshAll()
        setupWorkspacePanelSystem()
        handler.postDelayed(autoSaveRunnable, 30000)

        // Apply animation preset if coming from home
        val presetAnim = intent.getStringExtra("preset_anim")
        if (!presetAnim.isNullOrBlank()) {
            val target = comp.layers.find { it.type == LayerType.TEXT } ?: comp.layers.firstOrNull()
            if (target != null) {
                selectedLayerId = target.id
                overlayView.selectedLayerId = target.id
                applyAnimationPreset(presetAnim)
            }
        }

        // Import media if passed
        val importUri = intent.getStringExtra("import_uri")
        if (!importUri.isNullOrBlank()) {
            try {
                val uri = Uri.parse(importUri)
                val mime = contentResolver.getType(uri) ?: ""
                importType = when {
                    mime.startsWith("video") -> "video"
                    mime.startsWith("audio") -> "audio"
                    else -> "image"
                }
                handleImportedUri(uri)
            } catch (_: Throwable) {}
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isPlaying = false
        handler.removeCallbacksAndMessages(null)
        renderExecutor.shutdownNow()
        renderEngine.release()
    }

    private fun loadOrCreateProject() {
        val path = intent.getStringExtra("project_path")
        val template = intent.getStringExtra("template")
        val loaded = if (!path.isNullOrBlank()) {
            projectFilePath = path
            ProjectStore.loadProjectByPath(path)
        } else null

        if (loaded != null) {
            project = loaded
            comp = project.activeComp() ?: project.compositions.firstOrNull() ?: createDefaultComp()
            project.activeCompositionId = comp.id
            return
        }

        val name = intent.getStringExtra("project_name") ?: "Untitled Project"
        val w = intent.getIntExtra("width", 1920)
        val h = intent.getIntExtra("height", 1080)
        val fps = intent.getIntExtra("fps", 30)
        val durationSec = intent.getIntExtra("duration_sec", 15)
        val bg = intent.getIntExtra("bg_color", Color.BLACK)

        comp = Composition(
            name = "Comp 1",
            width = w,
            height = h,
            fps = fps.toFloat(),
            durationMs = durationSec * 1000L,
            backgroundColor = bg,
            workAreaEndMs = durationSec * 1000L
        )
        project = Project(name = name, compositions = mutableListOf(comp), activeCompositionId = comp.id)

        if (template != null) {
            applyTemplate(template)
        } else {
            // Default starter content
            seedDefaultContent()
        }
    }

    private fun createDefaultComp(): Composition {
        val c = Composition()
        project.compositions.add(c)
        project.activeCompositionId = c.id
        return c
    }

    private fun seedDefaultContent() {
        // Add a sample background solid and a text layer so the editor isn't empty
        val bg = Layer(
            name = "Background",
            type = LayerType.SOLID,
            solidColor = Color.parseColor("#1A1A2E"),
            startTimeMs = 0L,
            inPointMs = 0L,
            outPointMs = comp.durationMs,
            durationMs = comp.durationMs,
            labelColor = Color.parseColor("#5C6BC0")
        )
        bg.transform.positionX = comp.width / 2f
        bg.transform.positionY = comp.height / 2f
        bg.transform.anchorX = comp.width / 2f
        bg.transform.anchorY = comp.height / 2f

        val title = Layer(
            name = "Title Text",
            type = LayerType.TEXT,
            startTimeMs = 0L,
            inPointMs = 0L,
            outPointMs = comp.durationMs,
            durationMs = comp.durationMs,
            labelColor = Color.parseColor("#7E57C2"),
            textData = TextData(
                text = "After Effects\nMobile Studio",
                fontSize = 96f,
                color = Color.WHITE,
                bold = true,
                alignment = 1
            )
        )
        title.transform.positionX = comp.width / 2f
        title.transform.positionY = comp.height / 2f

        // Add entrance animation keyframes
        KeyframeEngine.addKeyframe(title, PropertyType.OPACITY, 0L, 0f)
        KeyframeEngine.addKeyframe(title, PropertyType.OPACITY, 800L, 100f)
        KeyframeEngine.addKeyframe(title, PropertyType.SCALE_X, 0L, 70f)
        KeyframeEngine.addKeyframe(title, PropertyType.SCALE_X, 800L, 100f)
        KeyframeEngine.addKeyframe(title, PropertyType.SCALE_Y, 0L, 70f)
        KeyframeEngine.addKeyframe(title, PropertyType.SCALE_Y, 800L, 100f)
        KeyframeEngine.addKeyframe(title, PropertyType.POSITION_Y, 0L, comp.height / 2f + 80f)
        KeyframeEngine.addKeyframe(title, PropertyType.POSITION_Y, 800L, comp.height / 2f)

        val shape = Layer(
            name = "Shape Layer",
            type = LayerType.SHAPE,
            startTimeMs = 0L,
            inPointMs = 0L,
            outPointMs = comp.durationMs,
            durationMs = comp.durationMs,
            labelColor = Color.parseColor("#4FC3F7"),
            shapeData = ShapeData(shapeType = ShapeKind.ELLIPSE, fillColor = Color.parseColor("#447C4DFF"), strokeColor = Color.parseColor("#7C4DFF"), strokeWidth = 4f)
        )
        shape.transform.positionX = comp.width * 0.75f
        shape.transform.positionY = comp.height * 0.45f
        shape.transform.opacity = 80f
        KeyframeEngine.addKeyframe(shape, PropertyType.ROTATION, 0L, 0f)
        KeyframeEngine.addKeyframe(shape, PropertyType.ROTATION, comp.durationMs, 360f)

        comp.layers.add(bg)
        comp.layers.add(shape)
        comp.layers.add(title)
        selectedLayerId = title.id
    }

    private fun applyTemplate(template: String) {
        when (template) {
            "social_post" -> {
                comp.width = 1080; comp.height = 1080; comp.name = "Social Post"
            }
            "youtube_intro" -> {
                comp.width = 1920; comp.height = 1080; comp.name = "YouTube Intro"
            }
            "story" -> {
                comp.width = 1080; comp.height = 1920; comp.name = "Story"
            }
            "cinematic" -> {
                comp.width = 1920; comp.height = 1080; comp.fps = 23.976f; comp.name = "Cinematic"
            }
            "logo_reveal" -> {
                comp.width = 1920; comp.height = 1080; comp.name = "Logo Reveal"
            }
        }
        seedDefaultContent()
        // Adjust title based on template
        val title = comp.layers.find { it.type == LayerType.TEXT }
        if (title != null) {
            val td = title.textData
            if (td != null) {
                td.text = when (template) {
                    "youtube_intro" -> "Your Channel\nIntro"
                    "social_post" -> "Your Post\nHeadline"
                    "story" -> "Story\nTitle"
                    "cinematic" -> "Cinematic\nTitle"
                    "logo_reveal" -> "LOGO"
                    else -> td.text
                }
            }
        }
    }

    // ------------------ Setup UI ------------------

    private fun setupTopBar() {
        findViewById<View>(R.id.btnNew).setOnClickListener { confirmNewProject() }
        findViewById<View>(R.id.btnNewLabel).setOnClickListener { confirmNewProject() }
        findViewById<View>(R.id.btnOpen).setOnClickListener { openProjectPicker() }
        findViewById<View>(R.id.btnSave).setOnClickListener { saveProject() }
        findViewById<View>(R.id.btnUndo).setOnClickListener { undo() }
        findViewById<View>(R.id.btnRedo).setOnClickListener { redo() }
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.btnExport).setOnClickListener { showExportDialog() }
        findViewById<View>(R.id.btnMore).setOnClickListener { showMoreMenu() }

        findViewById<TextView>(R.id.btnResolution).setOnClickListener { showCompSettingsDialog(newComp = false) }
        findViewById<TextView>(R.id.btnFps).setOnClickListener { showFpsMenu() }
    }

    private fun setupTools() {
        val toolMap = mapOf(
            R.id.toolSelect to ToolType.SELECT,
            R.id.toolHand to ToolType.HAND,
            R.id.toolZoom to ToolType.ZOOM,
            R.id.toolRotate to ToolType.ROTATION,
            R.id.toolPanBehind to ToolType.PAN_BEHIND,
            R.id.toolRect to ToolType.RECTANGLE,
            R.id.toolEllipse to ToolType.ELLIPSE,
            R.id.toolPolygon to ToolType.POLYGON,
            R.id.toolStar to ToolType.STAR,
            R.id.toolPen to ToolType.PEN,
            R.id.toolText to ToolType.TEXT,
            R.id.toolBrush to ToolType.BRUSH,
            R.id.toolClone to ToolType.CLONE_STAMP,
            R.id.toolEraser to ToolType.ERASER,
            R.id.toolRoto to ToolType.ROTO_BRUSH,
            R.id.toolPuppet to ToolType.PUPPET_PIN,
            R.id.toolCamera to ToolType.CAMERA_TOOL,
            R.id.tool3D to ToolType.TRANSFORM_3D
        )
        toolMap.forEach { (id, tool) ->
            findViewById<View>(id).setOnClickListener {
                selectTool(tool)
                onToolSelected(tool)
            }
            findViewById<View>(id).setOnLongClickListener {
                Toast.makeText(this, toolLabel(tool), Toast.LENGTH_SHORT).show()
                true
            }
        }
        // Long-press sub-tools
        findViewById<View>(R.id.toolRect).setOnLongClickListener {
            val opts = arrayOf("Rectangle Tool", "Rounded Rectangle Tool")
            AlertDialog.Builder(this).setTitle("Shape Tool").setItems(opts) { _, i ->
                val tt = if (i == 0) ToolType.RECTANGLE else ToolType.ROUNDED_RECTANGLE
                selectTool(tt); onToolSelected(tt)
            }.show(); true
        }
        findViewById<View>(R.id.toolPen).setOnLongClickListener {
            val opts = arrayOf("Pen Tool", "Add Vertex Tool", "Delete Vertex Tool", "Convert Vertex Tool")
            AlertDialog.Builder(this).setTitle("Pen Tools").setItems(opts) { _, i ->
                val tt = when (i) { 0 -> ToolType.PEN; 1 -> ToolType.ADD_VERTEX; 2 -> ToolType.DELETE_VERTEX; else -> ToolType.CONVERT_VERTEX }
                selectTool(tt); onToolSelected(tt)
            }.show(); true
        }
        findViewById<View>(R.id.toolRoto).setOnLongClickListener {
            val opts = arrayOf("Roto Brush Tool", "Refine Edge Tool")
            AlertDialog.Builder(this).setTitle("Roto").setItems(opts) { _, i ->
                val tt = if (i == 0) ToolType.ROTO_BRUSH else ToolType.REFINE_EDGE
                selectTool(tt); onToolSelected(tt)
            }.show(); true
        }
        findViewById<View>(R.id.toolCamera).setOnLongClickListener {
            val opts = arrayOf("Camera Tool", "Track Camera / Point Track")
            AlertDialog.Builder(this).setTitle("Camera").setItems(opts) { _, i ->
                if (i == 0) { selectTool(ToolType.CAMERA_TOOL); onToolSelected(ToolType.CAMERA_TOOL) }
                else { showTrackingDialog() }
            }.show(); true
        }
    }

    private fun setupTransport() {
        findViewById<View>(R.id.btnPlay).setOnClickListener { togglePlay() }
        findViewById<View>(R.id.btnPrevFrame).setOnClickListener { stepFrame(-1) }
        findViewById<View>(R.id.btnNextFrame).setOnClickListener { stepFrame(1) }
        findViewById<View>(R.id.btnFit).setOnClickListener { fitPreview() }
        findViewById<View>(R.id.btnCut).setOnClickListener { splitSelectedLayer() }
        findViewById<View>(R.id.btnCopy).setOnClickListener { copySelectedLayer() }
        findViewById<View>(R.id.btnPaste).setOnClickListener { pasteLayer() }
        findViewById<View>(R.id.btnDelete).setOnClickListener { deleteSelectedLayer() }
        findViewById<View>(R.id.btnSnapshot).setOnClickListener { exportSnapshot() }
        findViewById<View>(R.id.btnFullscreen).setOnClickListener { toggleFullscreenPreview() }
        findViewById<View>(R.id.btnGrid).setOnClickListener { cycleGridMode() }
        findViewById<View>(R.id.btnTransparency).setOnClickListener { toggleTransparencyGrid() }

        previewImage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateCompDrawRect()
        }
    }

    private fun setupRightPanel() {
        findViewById<View>(R.id.stripEffects).setOnClickListener { showEffectsPanel() }
        findViewById<View>(R.id.stripLayers).setOnClickListener { showLayersPanel() }
        findViewById<View>(R.id.stripText).setOnClickListener { showTextPanel() }
        findViewById<View>(R.id.strip3D).setOnClickListener { show3DPanel() }
        findViewById<View>(R.id.stripAudio).setOnClickListener { showAudioPanel() }
        findViewById<View>(R.id.stripColor).setOnClickListener { showColorPanel() }
        findViewById<View>(R.id.btnClosePanel).setOnClickListener {
            findViewById<View>(R.id.rightPanel).visibility = if (findViewById<View>(R.id.rightPanel).visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        searchEffects.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { buildEffectsList(s?.toString().orEmpty()) }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        buildEffectsList("")
    }

    private fun setupTimelineControls() {
        findViewById<View>(R.id.btnAddLayer).setOnClickListener { showAddLayerMenu() }
        findViewById<View>(R.id.btnAddKeyframe).setOnClickListener { addKeyframeForSelected() }
        findViewById<View>(R.id.btnSplitLayer).setOnClickListener { splitSelectedLayer() }
        findViewById<View>(R.id.btnTimelineTab).setOnClickListener { showTimelineTab() }
        findViewById<View>(R.id.btnGraphTab).setOnClickListener { showGraphTab() }
        findViewById<View>(R.id.btnMotionPathTab).setOnClickListener { showMotionPathTab() }
        findViewById<View>(R.id.btnTlZoomIn).setOnClickListener { timelineView.zoomIn() }
        findViewById<View>(R.id.btnTlZoomOut).setOnClickListener { timelineView.zoomOut() }
        findViewById<View>(R.id.btnTlZoomFit).setOnClickListener { timelineView.fitToComp() }
    }

    private fun setupGraphControls() {
        findViewById<View>(R.id.btnEaseIn).setOnClickListener { applyEasing(EasingType.EASE_IN) }
        findViewById<View>(R.id.btnEaseOut).setOnClickListener { applyEasing(EasingType.EASE_OUT) }
        findViewById<View>(R.id.btnEasyEase).setOnClickListener { applyEasing(EasingType.EASE_IN_OUT) }
        findViewById<TextView>(R.id.btnGraphMode).setOnClickListener { v ->
            graphEditorView.speedMode = !graphEditorView.speedMode
            (v as? TextView)?.text = if (graphEditorView.speedMode) "Value Graph" else "Speed Graph"
            graphEditorView.invalidate()
        }
    }

    private fun cycleGridMode() {
        overlayView.gridMode = (overlayView.gridMode + 1) % 3
        val btn = findViewById<TextView>(R.id.btnGrid)
        btn.text = when (overlayView.gridMode) {
            1 -> "Grid: 3rds"
            2 -> "Grid: Safe"
            else -> "Grid"
        }
        overlayView.invalidate()
    }

    private fun toggleTransparencyGrid() {
        comp.showTransparencyGrid = !comp.showTransparencyGrid
        findViewById<TextView>(R.id.btnTransparency).text = if (comp.showTransparencyGrid) "Alpha ✓" else "Alpha"
        requestRender()
    }

    // ------------------ Tool handling ------------------

    private fun selectTool(tool: ToolType) {
        currentTool = tool
        overlayView.currentTool = tool
        val toolToId = mapOf(
            ToolType.SELECT to R.id.toolSelect,
            ToolType.HAND to R.id.toolHand,
            ToolType.ZOOM to R.id.toolZoom,
            ToolType.ROTATION to R.id.toolRotate,
            ToolType.PAN_BEHIND to R.id.toolPanBehind,
            ToolType.RECTANGLE to R.id.toolRect,
            ToolType.ROUNDED_RECTANGLE to R.id.toolRect,
            ToolType.ELLIPSE to R.id.toolEllipse,
            ToolType.POLYGON to R.id.toolPolygon,
            ToolType.STAR to R.id.toolStar,
            ToolType.PEN to R.id.toolPen,
            ToolType.ADD_VERTEX to R.id.toolPen,
            ToolType.DELETE_VERTEX to R.id.toolPen,
            ToolType.CONVERT_VERTEX to R.id.toolPen,
            ToolType.TEXT to R.id.toolText,
            ToolType.BRUSH to R.id.toolBrush,
            ToolType.CLONE_STAMP to R.id.toolClone,
            ToolType.ERASER to R.id.toolEraser,
            ToolType.ROTO_BRUSH to R.id.toolRoto,
            ToolType.REFINE_EDGE to R.id.toolRoto,
            ToolType.PUPPET_PIN to R.id.toolPuppet,
            ToolType.CAMERA_TOOL to R.id.toolCamera,
            ToolType.TRANSFORM_3D to R.id.tool3D
        )
        val allIds = listOf(
            R.id.toolSelect, R.id.toolHand, R.id.toolZoom, R.id.toolRotate, R.id.toolPanBehind,
            R.id.toolRect, R.id.toolEllipse, R.id.toolPolygon, R.id.toolStar,
            R.id.toolPen, R.id.toolText, R.id.toolBrush, R.id.toolClone, R.id.toolEraser,
            R.id.toolRoto, R.id.toolPuppet, R.id.toolCamera, R.id.tool3D
        )
        val selected = toolToId[tool]
        for (id in allIds) {
            val v = findViewById<ImageButton>(id)
            if (id == selected) {
                v.setColorFilter(Color.parseColor("#D0C0FF"))
                v.isSelected = true
            } else {
                v.setColorFilter(Color.parseColor("#A8A8A8"))
                v.isSelected = false
            }
        }
    }

    private fun toolLabel(tool: ToolType): String = when (tool) {
        ToolType.SELECT -> "Selection Tool (V)"
        ToolType.HAND -> "Hand Tool (H)"
        ToolType.ZOOM -> "Zoom Tool (Z)"
        ToolType.ROTATION -> "Rotation Tool (W)"
        ToolType.PAN_BEHIND -> "Pan Behind / Anchor Tool (Y)"
        ToolType.RECTANGLE -> "Rectangle Tool"
        ToolType.ROUNDED_RECTANGLE -> "Rounded Rectangle Tool"
        ToolType.ELLIPSE -> "Ellipse Tool"
        ToolType.POLYGON -> "Polygon Tool"
        ToolType.STAR -> "Star Tool"
        ToolType.PEN -> "Pen Tool (G)"
        ToolType.ADD_VERTEX -> "Add Vertex Tool"
        ToolType.DELETE_VERTEX -> "Delete Vertex Tool"
        ToolType.CONVERT_VERTEX -> "Convert Vertex Tool"
        ToolType.TEXT -> "Text Tool (T)"
        ToolType.BRUSH -> "Brush Tool (B)"
        ToolType.CLONE_STAMP -> "Clone Stamp Tool"
        ToolType.ERASER -> "Eraser Tool"
        ToolType.ROTO_BRUSH -> "Roto Brush Tool"
        ToolType.REFINE_EDGE -> "Refine Edge Tool"
        ToolType.PUPPET_PIN -> "Puppet Pin Tool"
        ToolType.CAMERA_TOOL -> "Camera Tool (C)"
        ToolType.TRANSFORM_3D -> "3D Transform Tool"
    }

    private fun onToolSelected(tool: ToolType) {
        when (tool) {
            ToolType.HAND -> Toast.makeText(this, "Hand Tool: drag to pan preview", Toast.LENGTH_SHORT).show()
            ToolType.ZOOM -> Toast.makeText(this, "Zoom Tool: tap preview to zoom in (long-press Fit to reset)", Toast.LENGTH_SHORT).show()
            ToolType.PEN -> {
                if (getSelectedLayer() != null) {
                    ensureMaskOnSelected()
                    Toast.makeText(this, "Pen Tool: tap to add mask points, drag for curves", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Pen Tool: tap to draw a path shape, drag for curves", Toast.LENGTH_SHORT).show()
                }
            }
            ToolType.ADD_VERTEX -> Toast.makeText(this, "Add Vertex: tap on mask path area to add a point", Toast.LENGTH_SHORT).show()
            ToolType.DELETE_VERTEX -> deleteLastMaskVertex()
            ToolType.CONVERT_VERTEX -> convertLastMaskVertex()
            ToolType.BRUSH -> showBrushDialog()
            ToolType.CLONE_STAMP -> showCloneStampDialog()
            ToolType.ERASER -> showEraserDialog()
            ToolType.ROTO_BRUSH -> showRotoBrushDialog()
            ToolType.REFINE_EDGE -> showRefineEdgeDialog()
            ToolType.PUPPET_PIN -> Toast.makeText(this, "Puppet Pin: tap on selected layer to place a pin", Toast.LENGTH_SHORT).show()
            ToolType.CAMERA_TOOL -> createCameraLayer()
            ToolType.TRANSFORM_3D -> toggle3DForSelected()
            ToolType.ROTATION -> Toast.makeText(this, "Rotation Tool: drag rotate handle on selection", Toast.LENGTH_SHORT).show()
            ToolType.PAN_BEHIND -> Toast.makeText(this, "Pan Behind: drag to move anchor point", Toast.LENGTH_SHORT).show()
            else -> {}
        }
    }

    private fun ensureMaskOnSelected(): Mask? {
        val layer = getSelectedLayer() ?: run {
            Toast.makeText(this, "Select a layer first", Toast.LENGTH_SHORT).show()
            return null
        }
        if (layer.masks.isEmpty()) {
            pushUndo()
            layer.masks.add(Mask(name = "Mask 1"))
        }
        return layer.masks.last()
    }

    // ------------------ Rendering ------------------

    fun refreshAll() {
        updateCameraViewLabel()
        previewCompName.text = comp.name
        findViewById<TextView>(R.id.btnResolution).text = "${comp.height}P"
        findViewById<TextView>(R.id.btnFps).text = "${comp.fpsLabel()} FPS"
        rebuildCompTabs()
        updateTimecode()
        rebuildLayerList()
        updateCompDrawRect()
        requestRender()
        timelineView.setComposition(comp)
        timelineView.selectedLayerId = selectedLayerId
        timelineView.invalidate()
        updateGraphEditor()
        buildEffectsList(searchEffects.text?.toString().orEmpty())
        refreshPropertiesPanel()
    }

    private fun updateCompDrawRect() {
        val w = previewImage.width.toFloat()
        val h = previewImage.height.toFloat()
        if (w <= 0f || h <= 0f) {
            previewImage.post { updateCompDrawRect() }
            return
        }
        val compAspect = comp.width.toFloat() / comp.height.toFloat()
        val viewAspect = w / h
        val drawW: Float
        val drawH: Float
        if (compAspect > viewAspect) {
            drawW = w * zoomLevel
            drawH = (w / compAspect) * zoomLevel
        } else {
            drawH = h * zoomLevel
            drawW = (h * compAspect) * zoomLevel
        }
        val left = (w - drawW) / 2f + overlayView.panOffsetX
        val top = (h - drawH) / 2f + overlayView.panOffsetY
        overlayView.compDrawRect = android.graphics.RectF(left, top, left + drawW, top + drawH)
        overlayView.invalidate()
    }

    private fun requestRender() {
        val time = comp.currentTimeMs
        if (pendingRender) return
        pendingRender = true
        renderExecutor.execute {
            try {
                val bmp = renderEngine.renderFrame(comp, time, 0.5f)
                handler.post {
                    lastRenderedBitmap = bmp
                    previewImage.setImageBitmap(bmp)
                    pendingRender = false
                    lastRenderedTime = time
                    overlayView.invalidate()
                }
            } catch (_: Throwable) {
                handler.post { pendingRender = false }
            }
        }
    }

    private fun forceRender() {
        pendingRender = false
        requestRender()
    }

    private fun updateTimecode() {
        val ms = comp.currentTimeMs
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        val frames = ((ms % 1000) * comp.fps / 1000f).toInt()
        timecodeText.text = String.format("%02d:%02d:%02d:%02d", h, m, s, frames)
        previewInfo.text = "${(zoomLevel * 100).roundToInt()}%  ${comp.width}x${comp.height}"
    }

    private fun togglePlay() {
        isPlaying = !isPlaying
        val btn = findViewById<ImageButton>(R.id.btnPlay)
        btn.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        if (isPlaying) {
            handler.post(playRunnable)
        } else {
            handler.removeCallbacks(playRunnable)
        }
    }

    private fun stepFrame(dir: Int) {
        if (isPlaying) togglePlay()
        comp.currentTimeMs = (comp.currentTimeMs + dir * comp.frameDurationMs()).coerceIn(0L, comp.durationMs)
        updateTimecode()
        timelineView.invalidate()
        graphEditorView.invalidate()
        requestRender()
    }

    private fun fitPreview() {
        zoomLevel = 1.0f
        overlayView.panOffsetX = 0f
        overlayView.panOffsetY = 0f
        updateCompDrawRect()
        requestRender()
    }

    private fun toggleFullscreenPreview() {
        val rightPanel = findViewById<View>(R.id.rightPanel)
        val rightStrip = findViewById<View>(R.id.rightStrip)
        val bottom = findViewById<View>(R.id.bottomArea)
        val toolCol = findViewById<View>(R.id.toolColumn)
        val hide = rightPanel.visibility == View.VISIBLE
        rightPanel.visibility = if (hide) View.GONE else View.VISIBLE
        rightStrip.visibility = if (hide) View.GONE else View.VISIBLE
        bottom.visibility = if (hide) View.GONE else View.VISIBLE
        toolCol.visibility = if (hide) View.GONE else View.VISIBLE
        previewImage.post { updateCompDrawRect(); requestRender() }
    }

    // ------------------ Layer list ------------------

    private fun rebuildLayerList() {
        layerListContainer.removeAllViews()
        val density = resources.displayMetrics.density
        comp.layers.forEachIndexed { index, layer ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (28 * density).toInt())
                setBackgroundColor(if (layer.id == selectedLayerId) Color.parseColor("#3A2F5A") else if (index % 2 == 0) Color.parseColor("#252525") else Color.parseColor("#2A2A2A"))
                setPadding((4 * density).toInt(), 0, (4 * density).toInt(), 0)
            }

            val eye = TextView(this).apply {
                text = if (layer.visible) "👁" else "·"
                textSize = 10f
                setTextColor(if (layer.visible) Color.parseColor("#CCCCCC") else Color.parseColor("#555555"))
                layoutParams = LinearLayout.LayoutParams((22 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                gravity = Gravity.CENTER
                setOnClickListener {
                    pushUndo()
                    layer.visible = !layer.visible
                    rebuildLayerList(); requestRender()
                }
            }

            val num = TextView(this).apply {
                text = "${index + 1}"
                textSize = 10f
                setTextColor(Color.parseColor("#888888"))
                layoutParams = LinearLayout.LayoutParams((22 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                gravity = Gravity.CENTER
            }

            val name = TextView(this).apply {
                text = layer.name
                textSize = 11f
                setTextColor(Color.parseColor("#E6E6E6"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setPadding((6 * density).toInt(), 0, 0, 0)
                setSingleLine(true)
            }

            val solo = TextView(this).apply {
                text = if (layer.solo) "S" else "·"
                textSize = 10f
                setTextColor(if (layer.solo) Color.parseColor("#FFD54F") else Color.parseColor("#666666"))
                layoutParams = LinearLayout.LayoutParams((22 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                gravity = Gravity.CENTER
                setOnClickListener {
                    pushUndo()
                    layer.solo = !layer.solo
                    rebuildLayerList(); requestRender()
                }
            }

            val lock = TextView(this).apply {
                text = if (layer.locked) "🔒" else "·"
                textSize = 9f
                setTextColor(if (layer.locked) Color.parseColor("#EF9A9A") else Color.parseColor("#666666"))
                layoutParams = LinearLayout.LayoutParams((24 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
                gravity = Gravity.CENTER
                setOnClickListener {
                    pushUndo()
                    layer.locked = !layer.locked
                    rebuildLayerList()
                }
            }

            row.addView(eye)
            row.addView(num)
            row.addView(name)
            row.addView(solo)
            row.addView(lock)

            row.setOnClickListener {
                val now = System.currentTimeMillis()
                if (lastLayerRowTapId == layer.id && now - lastLayerRowTapAt < 320) {
                    // double-tap: open pre-comp contents (like AE double-click)
                    lastLayerRowTapAt = 0
                    if (layer.sourceCompositionId != null) {
                        openPrecomp(layer)
                    } else {
                        showLayerOptions(layer)
                    }
                    return@setOnClickListener
                }
                lastLayerRowTapAt = now
                lastLayerRowTapId = layer.id
                selectedLayerId = layer.id
                overlayView.selectedLayerId = layer.id
                rebuildLayerList()
                refreshPropertiesPanel()
                updateGraphEditor()
                overlayView.invalidate()
            }
            row.setOnLongClickListener {
                showLayerOptions(layer)
                true
            }

            layerListContainer.addView(row)
        }
    }

    private fun getSelectedLayer(): Layer? = comp.layers.find { it.id == selectedLayerId }

    private fun showLayerOptions(layer: Layer) {
        if (layer.type == LayerType.CAMERA) {
            val items = arrayOf("Jump to Camera View", "Camera Settings", "Transform Camera", "Duplicate Camera", "Rename Camera", "Delete Camera")
            AlertDialog.Builder(this)
                .setTitle(layer.name)
                .setItems(items) { _, which ->
                    when (which) {
                        0 -> jumpToCameraView(layer)
                        1 -> { selectedLayerId = layer.id; overlayView.selectedLayerId = layer.id; rebuildLayerList(); showCameraSettingsPanel(layer) }
                        2 -> { selectedLayerId = layer.id; overlayView.selectedLayerId = layer.id; rebuildLayerList(); refreshPropertiesPanel(); selectTool(ToolType.SELECT); Toast.makeText(this, "Use transform/position/rotation controls to adjust camera.", Toast.LENGTH_SHORT).show() }
                        3 -> { duplicateLayer(layer) }
                        4 -> renameLayer(layer)
                        5 -> { pushUndo(); comp.layers.removeAll { it.id == layer.id }; if (selectedLayerId == layer.id) selectedLayerId = null; if (comp.activeCameraLayerId == layer.id) { comp.activeCameraLayerId = null; comp.viewMode = "default" }; refreshAll() }
                    }
                }
                .show()
            return
        }

        val items = if (layer.sourceCompositionId != null) {
            arrayOf(
                "Rename", "Duplicate", "Delete", "Split at playhead", "Bring to Front", "Send to Back",
                "Open Pre-composition", "Dissolve Pre-composition", "Pre-compose…", "Track Matte…",
                "Align to Comp Center", "Toggle 3D Layer", "Toggle Motion Blur"
            )
        } else {
            arrayOf(
                "Rename", "Duplicate", "Delete", "Split at playhead", "Bring to Front", "Send to Back",
                "Pre-compose…", "Track Matte…", "Align to Comp Center", "Toggle 3D Layer", "Toggle Motion Blur"
            )
        }
        AlertDialog.Builder(this)
            .setTitle(layer.name)
            .setItems(items) { _, which ->
                fun act(idx: Int) {
                    when (idx) {
                        0 -> renameLayer(layer)
                        1 -> { duplicateLayer(layer) }
                        2 -> { pushUndo(); comp.layers.removeAll { it.id == layer.id }; if (selectedLayerId == layer.id) selectedLayerId = null; refreshAll() }
                        3 -> splitLayer(layer)
                        4 -> { pushUndo(); comp.layers.remove(layer); comp.layers.add(0, layer); refreshAll() }
                        5 -> { pushUndo(); comp.layers.remove(layer); comp.layers.add(layer); refreshAll() }
                        6 -> showPrecomposeDialog(listOf(layer))
                        7 -> showTrackMatteDialog(layer)
                        8 -> { pushUndo(); alignLayer(layer, "hcenter"); alignLayer(layer, "vcenter"); requestRender(); refreshPropertiesPanel() }
                        9 -> { pushUndo(); layer.is3d = !layer.is3d; refreshAll(); Toast.makeText(this, if (layer.is3d) "3D layer enabled" else "3D layer disabled", Toast.LENGTH_SHORT).show() }
                        10 -> { pushUndo(); layer.motionBlur = !layer.motionBlur; refreshAll(); Toast.makeText(this, if (layer.motionBlur) "Motion blur on" else "Motion blur off", Toast.LENGTH_SHORT).show() }
                    }
                }
                if (layer.sourceCompositionId != null) {
                    when (which) {
                        6 -> openPrecomp(layer)
                        7 -> decomposePrecomp(layer)
                        8 -> showPrecomposeDialog(listOf(layer))
                        9 -> showTrackMatteDialog(layer)
                        10 -> { pushUndo(); alignLayer(layer, "hcenter"); alignLayer(layer, "vcenter"); requestRender(); refreshPropertiesPanel() }
                        11 -> { pushUndo(); layer.is3d = !layer.is3d; refreshAll(); Toast.makeText(this, if (layer.is3d) "3D layer enabled" else "3D layer disabled", Toast.LENGTH_SHORT).show() }
                        12 -> { pushUndo(); layer.motionBlur = !layer.motionBlur; refreshAll(); Toast.makeText(this, if (layer.motionBlur) "Motion blur on" else "Motion blur off", Toast.LENGTH_SHORT).show() }
                        else -> act(which)
                    }
                } else {
                    act(which)
                }
            }
            .show()
    }

    // ------------------ Track matte ------------------

    private fun showTrackMatteDialog(layer: Layer) {
        val types = TrackMatteType.values()
        val typeNames = arrayOf("None", "Alpha Matte", "Alpha Inverted", "Luma Matte", "Luma Inverted")
        val candidates = comp.layers.filter { it.id != layer.id }
        val sourceNames = arrayOf("Layer above (auto)") + candidates.map { it.name }.toTypedArray()
        var typeSel = types.indexOf(layer.trackMatteType).coerceAtLeast(0)
        var srcSel = if (layer.trackMatteLayerId == null) 0 else (candidates.indexOfFirst { it.id == layer.trackMatteLayerId } + 1).coerceAtLeast(0)

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        container.addView(TextView(this).apply { text = "Matte type"; setTextColor(Color.LTGRAY) })
        val typeSpinner = Spinner(this)
        typeSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, typeNames).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        typeSpinner.setSelection(typeSel)
        container.addView(typeSpinner)
        container.addView(TextView(this).apply { text = "Matte source layer"; setTextColor(Color.LTGRAY); setPadding(0, dp(10), 0, 0) })
        val srcSpinner = Spinner(this)
        srcSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, sourceNames).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        srcSpinner.setSelection(srcSel)
        container.addView(srcSpinner)

        AlertDialog.Builder(this)
            .setTitle("Track Matte — ${layer.name}")
            .setView(container)
            .setPositiveButton("Apply") { _, _ ->
                pushUndo()
                typeSel = typeSpinner.selectedItemPosition
                srcSel = srcSpinner.selectedItemPosition
                layer.trackMatteType = types[typeSel]
                layer.trackMatteLayerId = when {
                    typeSel == 0 -> null
                    srcSel == 0 -> comp.layers.getOrNull(comp.layers.indexOf(layer) - 1)?.id
                    else -> candidates.getOrNull(srcSel - 1)?.id
                }
                requestRender()
                refreshPropertiesPanel()
                rebuildLayerList()
                Toast.makeText(this, if (typeSel == 0) "Track matte cleared" else "Track matte applied — the matte source layer is hidden from output", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun jumpToCameraView(layer: Layer) {
        if (layer.type != LayerType.CAMERA) return
        comp.activeCameraLayerId = layer.id
        comp.viewMode = "camera:${layer.id}"
        selectedLayerId = layer.id
        overlayView.selectedLayerId = layer.id
        rebuildLayerList()
        refreshPropertiesPanel()
        updateCameraViewLabel()
        requestRender()
        Toast.makeText(this, "Jumped to ${layer.name}", Toast.LENGTH_SHORT).show()
    }

    private fun showCameraViewMenu() {
        val cameras = comp.layers.filter { it.type == LayerType.CAMERA }
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        labels.add("Default View")
        actions.add {
            comp.viewMode = "default"
            comp.activeCameraLayerId = null
            updateCameraViewLabel(); requestRender()
        }

        labels.add("Active Camera")
        actions.add {
            val cam = cameras.find { it.id == comp.activeCameraLayerId } ?: cameras.firstOrNull()
            if (cam != null) {
                jumpToCameraView(cam)
            } else {
                Toast.makeText(this, "No camera layer in composition. Add a camera first.", Toast.LENGTH_SHORT).show()
            }
        }

        for (cam in cameras) {
            labels.add(cam.name)
            actions.add { jumpToCameraView(cam) }
        }

        labels.add("Custom Camera...")
        actions.add {
            val cam = cameras.find { it.id == comp.activeCameraLayerId } ?: cameras.firstOrNull()
            if (cam != null) {
                showCameraSettingsPanel(cam)
            } else {
                createCameraLayer()
                val newCam = comp.layers.find { it.type == LayerType.CAMERA }
                if (newCam != null) { showCameraSettingsPanel(newCam) }
            }
        }

        labels.add("Front View"); actions.add { comp.viewMode = "front"; comp.activeCameraLayerId = null; updateCameraViewLabel(); requestRender() }
        labels.add("Top View"); actions.add { comp.viewMode = "top"; comp.activeCameraLayerId = null; updateCameraViewLabel(); requestRender() }
        labels.add("Left View"); actions.add { comp.viewMode = "left"; comp.activeCameraLayerId = null; updateCameraViewLabel(); requestRender() }
        labels.add("Right View"); actions.add { comp.viewMode = "right"; comp.activeCameraLayerId = null; updateCameraViewLabel(); requestRender() }
        labels.add("Back View"); actions.add { comp.viewMode = "back"; comp.activeCameraLayerId = null; updateCameraViewLabel(); requestRender() }

        AlertDialog.Builder(this)
            .setTitle("Camera View")
            .setItems(labels.toTypedArray()) { _, which -> actions[which].invoke() }
            .show()
    }

    fun updateCameraViewLabel() {
        if (!::btnCameraViewSelect.isInitialized) return
        val mode = comp.viewMode ?: "default"
        val label = when {
            mode == "default" -> "Default View"
            mode == "front" -> "Front View"
            mode == "top" -> "Top View"
            mode == "left" -> "Left View"
            mode == "right" -> "Right View"
            mode == "back" -> "Back View"
            mode.startsWith("camera:") -> {
                val id = mode.removePrefix("camera:")
                val cam = comp.layers.find { it.id == id && it.type == LayerType.CAMERA }
                cam?.name ?: "Camera View"
            }
            mode == "active_camera" -> {
                val cam = comp.layers.find { it.id == comp.activeCameraLayerId && it.type == LayerType.CAMERA }
                cam?.name ?: "Active Camera"
            }
            else -> "Default View"
        }
        btnCameraViewSelect.text = "$label ▾"
    }

    private fun showCameraSettingsPanel(layer: Layer) {
        panelTitle.text = "Camera Settings"
        searchEffects.visibility = View.GONE
        effectsScroll.visibility = View.GONE
        propertiesScroll.visibility = View.VISIBLE
        propertiesContainer.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v:Int)=(v*density).toInt()

        fun addSlider(label: String, min: Float, max: Float, initial: Float, onChange: (Float) -> Unit) {
            val tv = TextView(this).apply { text = "$label: ${"%.1f".format(initial)}"; setTextColor(Color.parseColor("#CCCCCC")); textSize = 11f; setPadding(0, dp(8), 0, dp(2)) }
            val sb = SeekBar(this)
            sb.max = 1000
            sb.progress = (((initial - min) / (max - min)).coerceIn(0f,1f) * 1000).toInt()
            sb.setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) { if (!fromUser) return; val v = min + (max-min) * (progress/1000f); tv.text = "$label: ${"%.1f".format(v)}"; onChange(v); requestRender() }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { pushUndo() }
                override fun onStopTrackingTouch(seekBar: SeekBar?) { requestRender() }
            })
            propertiesContainer.addView(tv); propertiesContainer.addView(sb)
        }

        val cam = layer.cameraData ?: com.aftereffects.mobilestudio.model.CameraData().also { layer.cameraData = it }
        addSlider("Zoom", 10f, 400f, cam.zoom) { v -> cam.zoom = v }
        addSlider("Camera Position X", -2000f, 2000f, layer.transform.positionX) { v -> layer.transform.positionX = v }
        addSlider("Camera Position Y", -2000f, 2000f, layer.transform.positionY) { v -> layer.transform.positionY = v }
        addSlider("Camera Position Z", -2000f, 2000f, layer.transform.positionZ) { v -> layer.transform.positionZ = v }
        addSlider("Rotation X", -180f, 180f, layer.transform.rotationX) { v -> layer.transform.rotationX = v }
        addSlider("Rotation Y", -180f, 180f, layer.transform.rotationY) { v -> layer.transform.rotationY = v }
        addSlider("Rotation Z", -180f, 180f, layer.transform.rotationZ) { v -> layer.transform.rotationZ = v }
        addSlider("Focus Distance", 0f, 2000f, cam.focusDistance) { v -> cam.focusDistance = v }
        addSlider("Depth of Field Blur", 0f, 100f, cam.aperture) { v -> cam.aperture = v }
        addSlider("Point of Interest X", -2000f, 4000f, cam.pointOfInterestX) { v -> cam.pointOfInterestX = v }
        addSlider("Point of Interest Y", -2000f, 4000f, cam.pointOfInterestY) { v -> cam.pointOfInterestY = v }
        addSlider("Point of Interest Z", -2000f, 2000f, cam.pointOfInterestZ) { v -> cam.pointOfInterestZ = v }

        val dofBtn = TextView(this).apply {
            text = if (cam.depthOfField) "Depth of Field: ON" else "Depth of Field: OFF"
            setTextColor(Color.WHITE); textSize = 12f; setPadding(dp(12),dp(10),dp(12),dp(10))
            setBackgroundResource(R.drawable.bg_button_dark)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.topMargin = dp(8); layoutParams = lp
            setOnClickListener { pushUndo(); cam.depthOfField = !cam.depthOfField; text = if (cam.depthOfField) "Depth of Field: ON" else "Depth of Field: OFF"; requestRender() }
        }
        propertiesContainer.addView(dofBtn)

        val jumpBtn = TextView(this).apply {
            text = "Jump to Camera View"
            setTextColor(Color.WHITE); textSize = 13f; setPadding(dp(12),dp(12),dp(12),dp(12))
            setBackgroundResource(R.drawable.bg_button_accent)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.topMargin = dp(12); layoutParams = lp
            setOnClickListener { jumpToCameraView(layer) }
        }
        propertiesContainer.addView(jumpBtn)

        val defBtn = TextView(this).apply {
            text = "Return to Default View"
            setTextColor(Color.parseColor("#DDDDDD")); textSize = 12f; setPadding(dp(12),dp(10),dp(12),dp(10))
            setBackgroundResource(R.drawable.bg_button_dark)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.topMargin = dp(8); layoutParams = lp
            setOnClickListener { comp.viewMode = "default"; comp.activeCameraLayerId = null; updateCameraViewLabel(); requestRender(); Toast.makeText(this@EditorActivity, "Default view", Toast.LENGTH_SHORT).show() }
        }
        propertiesContainer.addView(defBtn)
    }

    private fun renameLayer(layer: Layer) {
        val input = EditText(this).apply {
            setText(layer.name)
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#333333"))
            setPadding(32, 32, 32, 32)
        }
        AlertDialog.Builder(this)
            .setTitle("Rename Layer")
            .setView(input)
            .setPositiveButton("OK") { _, _ ->
                pushUndo()
                layer.name = input.text.toString().ifBlank { layer.name }
                refreshAll()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun duplicateLayer(layer: Layer) {
        pushUndo()
        val json = com.google.gson.Gson().toJson(layer)
        val copy = com.google.gson.Gson().fromJson(json, Layer::class.java)
        copy.id = UUID.randomUUID().toString()
        copy.name = layer.name + " copy"
        copy.startTimeMs = layer.startTimeMs + 200
        copy.inPointMs = layer.inPointMs
        copy.outPointMs = layer.outPointMs
        copy.transform.positionX += 40f
        copy.transform.positionY += 40f
        val idx = comp.layers.indexOfFirst { it.id == layer.id }
        if (idx >= 0) comp.layers.add(idx, copy) else comp.layers.add(copy)
        selectedLayerId = copy.id
        refreshAll()
    }

    private fun deleteSelectedLayer() {
        val layer = getSelectedLayer() ?: return
        pushUndo()
        comp.layers.removeAll { it.id == layer.id }
        selectedLayerId = comp.layers.firstOrNull()?.id
        refreshAll()
    }

    private fun copySelectedLayer() {
        val layer = getSelectedLayer() ?: return
        val json = com.google.gson.Gson().toJson(layer)
        copiedLayer = com.google.gson.Gson().fromJson(json, Layer::class.java)
        Toast.makeText(this, "Copied ${layer.name}", Toast.LENGTH_SHORT).show()
    }

    private fun pasteLayer() {
        val src = copiedLayer ?: run {
            Toast.makeText(this, "Nothing to paste", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndo()
        val json = com.google.gson.Gson().toJson(src)
        val copy = com.google.gson.Gson().fromJson(json, Layer::class.java)
        copy.id = UUID.randomUUID().toString()
        copy.name = src.name + " paste"
        copy.transform.positionX += 30f
        copy.transform.positionY += 30f
        comp.layers.add(0, copy)
        selectedLayerId = copy.id
        refreshAll()
    }

    private fun splitSelectedLayer() {
        val layer = getSelectedLayer() ?: return
        splitLayer(layer)
    }

    private fun splitLayer(layer: Layer) {
        val t = comp.currentTimeMs
        if (t <= layer.startTimeMs || t >= layer.startTimeMs + (layer.outPointMs - layer.inPointMs)) {
            Toast.makeText(this, "Move playhead inside the layer to split", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndo()
        val json = com.google.gson.Gson().toJson(layer)
        val right = com.google.gson.Gson().fromJson(json, Layer::class.java)
        right.id = UUID.randomUUID().toString()
        right.name = layer.name + " (2)"
        val localSplit = t - layer.startTimeMs + layer.inPointMs
        val oldOut = layer.outPointMs
        layer.outPointMs = localSplit
        right.inPointMs = localSplit
        right.outPointMs = oldOut
        right.startTimeMs = t
        val idx = comp.layers.indexOf(layer)
        comp.layers.add(idx.coerceAtLeast(0), right)
        refreshAll()
        Toast.makeText(this, "Layer split", Toast.LENGTH_SHORT).show()
    }

    private fun precomposeLayer(layer: Layer) {
        showPrecomposeDialog(listOf(layer))
    }

    /** Real pre-compose: selected layers move into a new nested composition (live-editable). */
    private fun showPrecomposeDialog(hintLayers: List<Layer>) {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val nameInput = EditText(this).apply {
            setText("Pre-comp ${project.compositions.size + 1}")
            setTextColor(Color.WHITE)
            hint = "Composition name"
        }
        container.addView(TextView(this).apply { text = "New composition name"; setTextColor(Color.LTGRAY) })
        container.addView(nameInput)
        container.addView(TextView(this).apply {
            text = "Select layers to move into the new composition\n(all attributes move with them):"
            setTextColor(Color.LTGRAY); setPadding(0, dp(10), 0, dp(4))
        })
        val boxes = mutableListOf<Pair<Layer, CheckBox>>()
        for (l in comp.layers) {
            val cb = CheckBox(this).apply {
                text = "${l.name}  (${l.type.name.lowercase().replace('_', ' ')})"
                isChecked = hintLayers.any { it.id == l.id }
                setTextColor(Color.parseColor("#DDDDDD"))
            }
            boxes.add(l to cb)
            container.addView(cb)
        }
        val scroll = ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle("Pre-compose")
            .setView(scroll)
            .setPositiveButton("OK") { _, _ ->
                val chosen = boxes.filter { it.second.isChecked }.map { it.first }
                if (chosen.isEmpty()) {
                    Toast.makeText(this, "No layers selected", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                precomposeLayers(chosen, nameInput.text.toString().ifBlank { "Pre-comp" })
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun precomposeLayers(layers: List<Layer>, name: String) {
        if (layers.isEmpty()) return
        pushUndo()
        // Comp-time span of the included layers
        val minStart = layers.minOf { it.startTimeMs }
        val maxEnd = layers.maxOf { it.startTimeMs + (it.outPointMs - it.inPointMs) }
        val subDuration = (maxEnd - minStart).coerceAtLeast(comp.frameDurationMs())

        val sub = Composition(
            name = name,
            width = comp.width,
            height = comp.height,
            fps = comp.fps,
            durationMs = subDuration,
            backgroundColor = Color.TRANSPARENT,
            workAreaStartMs = 0L,
            workAreaEndMs = subDuration
        )
        // Move layers into the sub-comp, shifting all time fields equally so output stays identical
        for (l in layers) {
            comp.layers.remove(l)
            l.startTimeMs -= minStart
            l.inPointMs -= minStart
            l.outPointMs -= minStart
            sub.layers.add(l)
        }
        // Pre-comp layer replaces them in the parent
        val preLayer = Layer(
            name = name,
            type = LayerType.SOLID,
            sourceCompositionId = sub.id,
            startTimeMs = minStart,
            inPointMs = minStart,
            outPointMs = maxEnd,
            durationMs = subDuration,
            labelColor = Color.parseColor("#26C6DA")
        )
        preLayer.transform.positionX = comp.width / 2f
        preLayer.transform.positionY = comp.height / 2f
        comp.layers.add(0, preLayer)
        project.compositions.add(sub)

        selectedLayerId = preLayer.id
        selectedLayerIds.clear()
        refreshAll()
        Toast.makeText(this, "Pre-composed ${layers.size} layer(s) into '$name' — double-tap to edit inside", Toast.LENGTH_LONG).show()
    }

    private fun openPrecomp(layer: Layer) {
        val id = layer.sourceCompositionId ?: return
        val sub = project.compositions.find { it.id == id } ?: run {
            Toast.makeText(this, "Pre-comp not found", Toast.LENGTH_SHORT).show()
            return
        }
        switchComp(sub.id)
        Toast.makeText(this, "Editing '${sub.name}' — tap a comp tab to go back", Toast.LENGTH_SHORT).show()
    }

    /** Un-pre-compose: move sub-comp layers back into the parent (inverse of precompose). */
    private fun decomposePrecomp(layer: Layer) {
        val id = layer.sourceCompositionId ?: return
        val sub = project.compositions.find { it.id == id } ?: return
        // If other layers still reference this comp, copy the contents instead of moving them
        val otherRefs = project.compositions.sumOf { c -> c.layers.count { it.id != layer.id && it.sourceCompositionId == id } }
        pushUndo()
        val offset = layer.startTimeMs
        for (l in sub.layers) {
            val out = if (otherRefs > 0) {
                com.google.gson.Gson().fromJson(com.google.gson.Gson().toJson(l), Layer::class.java).also { it.id = UUID.randomUUID().toString() }
            } else l
            out.startTimeMs += offset
            out.inPointMs += offset
            out.outPointMs += offset
            comp.layers.add(0, out)
        }
        comp.layers.remove(layer)
        if (otherRefs == 0) {
            project.compositions.remove(sub)
        }
        if (project.activeCompositionId == sub.id) project.activeCompositionId = comp.id
        selectedLayerId = null
        refreshAll()
        Toast.makeText(this, "Pre-comp dissolved", Toast.LENGTH_SHORT).show()
    }

    // ------------------ Add layer / import ------------------

    private fun showAddLayerMenu() {
        val items = arrayOf("Solid", "Text", "Shape (Rectangle)", "Shape (Ellipse)", "Shape (Star)", "Null Object", "Adjustment Layer", "Camera", "Light", "3D Model (OBJ)", "Image...", "Video...", "Audio...", "Particle Layer")
        AlertDialog.Builder(this)
            .setTitle("Add Layer")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> addSolidLayer()
                    1 -> addTextLayer()
                    2 -> addShapeLayer(ShapeKind.RECTANGLE)
                    3 -> addShapeLayer(ShapeKind.ELLIPSE)
                    4 -> addShapeLayer(ShapeKind.STAR)
                    5 -> addNullLayer()
                    6 -> addAdjustmentLayer()
                    7 -> createCameraLayer()
                    8 -> addLightLayer()
                    9 -> pickImport("model")
                    10 -> pickImport("image")
                    11 -> pickImport("video")
                    12 -> pickImport("audio")
                    13 -> addParticleLayer()
                }
            }
            .show()
    }

    private fun addSolidLayer() {
        // New Solid dialog: name + color + size (defaults to comp size)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val nameInput = EditText(this).apply { setText("Background"); setTextColor(Color.WHITE) }
        container.addView(TextView(this).apply { text = "Name"; setTextColor(Color.LTGRAY) })
        container.addView(nameInput)
        container.addView(TextView(this).apply { text = "Width x Height (0 = comp size)"; setTextColor(Color.LTGRAY); setPadding(0, dp(8), 0, 0) })
        val whRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val wInput = EditText(this).apply { setText(comp.width.toString()); setTextColor(Color.WHITE); inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val hInput = EditText(this).apply { setText(comp.height.toString()); setTextColor(Color.WHITE); inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        whRow.addView(wInput, LinearLayout.LayoutParams(0, dp(44), 1f))
        whRow.addView(TextView(this).apply { text = " x "; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER })
        whRow.addView(hInput, LinearLayout.LayoutParams(0, dp(44), 1f))
        container.addView(whRow)
        container.addView(TextView(this).apply { text = "Color"; setTextColor(Color.LTGRAY); setPadding(0, dp(8), 0, 0) })
        val palette = listOf("#FFFFFF", "#000000", "#3A3A3A", "#1A1A2E", "#7C4DFF", "#4FC3F7", "#66BB6A", "#EF5350", "#FF9800", "#FDD835")
        val colorRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        var picked = "#3A3A3A"
        for (hex in palette) {
            val v = View(this).apply {
                setBackgroundColor(Color.parseColor(hex))
                alpha = if (hex == picked) 1f else 0.55f
                setOnClickListener {
                    picked = hex
                    for (i in 0 until colorRow.childCount) colorRow.getChildAt(i).alpha = 0.55f
                    alpha = 1f
                }
            }
            val lp = LinearLayout.LayoutParams(dp(28), dp(28))
            lp.marginEnd = dp(4)
            colorRow.addView(v, lp)
        }
        container.addView(colorRow)

        AlertDialog.Builder(this)
            .setTitle("New Solid")
            .setView(container)
            .setPositiveButton("Create") { _, _ ->
                pushUndo()
                val layer = Layer(
                    name = nameInput.text.toString().ifBlank { "Solid" },
                    type = LayerType.SOLID,
                    solidColor = Color.parseColor(picked),
                    startTimeMs = 0L,
                    inPointMs = 0L,
                    outPointMs = comp.durationMs,
                    durationMs = comp.durationMs,
                    labelColor = Color.parseColor("#78909C")
                )
                centerLayer(layer)
                comp.layers.add(0, layer)
                selectedLayerId = layer.id
                refreshAll()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addTextLayer(at: Vec2? = null) {
        val input = EditText(this).apply {
            setText("New Text")
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#333333"))
            setPadding(32, 32, 32, 32)
        }
        AlertDialog.Builder(this)
            .setTitle("New Text Layer")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                pushUndo()
                val td = TextData(text = input.text.toString().ifBlank { "Text" })
                val layer = Layer(
                    name = td.text.take(18),
                    type = LayerType.TEXT,
                    textData = td,
                    startTimeMs = 0L,
                    inPointMs = 0L,
                    outPointMs = comp.durationMs,
                    durationMs = comp.durationMs,
                    labelColor = Color.parseColor("#7E57C2")
                )
                if (at != null) {
                    layer.transform.positionX = at.x
                    layer.transform.positionY = at.y
                } else {
                    centerLayer(layer)
                }
                comp.layers.add(0, layer)
                selectedLayerId = layer.id
                refreshAll()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addShapeLayer(kind: ShapeKind, at: Vec2? = null, size: Vec2? = null) {
        pushUndo()
        val name = when (kind) {
            ShapeKind.RECTANGLE -> "Rectangle"
            ShapeKind.ROUNDED_RECTANGLE -> "Rounded Rect"
            ShapeKind.ELLIPSE -> "Ellipse"
            ShapeKind.POLYGON -> "Polygon"
            ShapeKind.STAR -> "Star"
            ShapeKind.PATH -> "Path"
        }
        val sd = ShapeData(shapeType = kind, cornerRadius = if (kind == ShapeKind.ROUNDED_RECTANGLE) 40f else 0f)
        if (size != null && size.x > 1f && size.y > 1f) {
            sd.width = size.x
            sd.height = size.y
        }
        val layer = Layer(
            name = "$name Layer",
            type = LayerType.SHAPE,
            shapeData = sd,
            startTimeMs = 0L,
            inPointMs = 0L,
            outPointMs = comp.durationMs,
            durationMs = comp.durationMs,
            labelColor = Color.parseColor("#4FC3F7")
        )
        if (at != null) {
            layer.transform.positionX = at.x
            layer.transform.positionY = at.y
        } else {
            centerLayer(layer)
        }
        comp.layers.add(0, layer)
        selectedLayerId = layer.id
        refreshAll()
    }

    private fun addNullLayer() {
        pushUndo()
        val layer = Layer(
            name = "Null ${comp.layers.count { it.type == LayerType.NULL_OBJECT } + 1}",
            type = LayerType.NULL_OBJECT,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            labelColor = Color.parseColor("#FF7043")
        )
        centerLayer(layer)
        comp.layers.add(0, layer)
        selectedLayerId = layer.id
        refreshAll()
    }

    private fun addAdjustmentLayer() {
        pushUndo()
        val layer = Layer(
            name = "Adjustment Layer",
            type = LayerType.ADJUSTMENT,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            solidColor = Color.TRANSPARENT,
            labelColor = Color.parseColor("#AED581")
        )
        centerLayer(layer)
        comp.layers.add(0, layer)
        selectedLayerId = layer.id
        refreshAll()
    }

    private fun createCameraLayer() {
        pushUndo()
        val existing = comp.layers.any { it.type == LayerType.CAMERA }
        val layer = Layer(
            name = if (existing) "Camera ${comp.layers.count { it.type == LayerType.CAMERA } + 1}" else "Camera 1",
            type = LayerType.CAMERA,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            labelColor = Color.parseColor("#4DD0E1")
        )
        centerLayer(layer)
        comp.layers.add(0, layer)
        selectedLayerId = layer.id
        refreshAll()
        Toast.makeText(this, "Camera layer added", Toast.LENGTH_SHORT).show()
    }

    private fun addLightLayer() {
        pushUndo()
        val layer = Layer(
            name = "Light ${comp.layers.count { it.type == LayerType.LIGHT } + 1}",
            type = LayerType.LIGHT,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            labelColor = Color.parseColor("#FFD54F")
        )
        centerLayer(layer)
        comp.layers.add(0, layer)
        selectedLayerId = layer.id
        refreshAll()
        Toast.makeText(this, "Light layer added", Toast.LENGTH_SHORT).show()
    }

    private fun addParticleLayer() {
        pushUndo()
        val layer = Layer(
            name = "Particle Layer",
            type = LayerType.PARTICLE,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            labelColor = Color.parseColor("#FF8A65")
        )
        centerLayer(layer)
        comp.layers.add(0, layer)
        selectedLayerId = layer.id
        refreshAll()
    }

    private fun centerLayer(layer: Layer) {
        layer.transform.positionX = comp.width / 2f
        layer.transform.positionY = comp.height / 2f
    }

    /**
     * Real align: moves the layer so its rendered bounds line up with the comp edges/center.
     * how: "left","hcenter","right","top","vcenter","bottom"
     */
    private fun alignLayer(layer: Layer, how: String) {
        // Estimate content size (matches the overlay geometry model)
        val shapeW = layer.shapeData?.width ?: 0f
        val shapeH = layer.shapeData?.height ?: 0f
        val w = when {
            layer.type == LayerType.SOLID || layer.type == LayerType.ADJUSTMENT || layer.sourceCompositionId != null -> comp.width.toFloat()
            layer.type == LayerType.SHAPE && shapeW > 1f -> shapeW
            layer.type == LayerType.TEXT -> (layer.textData?.text?.length ?: 4) * (layer.textData?.fontSize ?: 72f) * 0.6f
            layer.type == LayerType.SHAPE -> comp.width * 0.4f
            else -> comp.width * 0.5f
        }
        val h = when {
            layer.type == LayerType.SOLID || layer.type == LayerType.ADJUSTMENT || layer.sourceCompositionId != null -> comp.height.toFloat()
            layer.type == LayerType.SHAPE && shapeH > 1f -> shapeH
            layer.type == LayerType.TEXT -> (layer.textData?.fontSize ?: 72f) * 1.4f
            layer.type == LayerType.SHAPE -> comp.height * 0.4f
            else -> comp.height * 0.5f
        }
        val sx = layer.transform.scaleX / 100f
        val sy = layer.transform.scaleY / 100f
        val anchorX = if (layer.transform.anchorX == 0f) w / 2f else layer.transform.anchorX
        val anchorY = if (layer.transform.anchorY == 0f) h / 2f else layer.transform.anchorY
        // Layer bounds relative to the anchor point
        val leftOff = -anchorX * sx
        val topOff = -anchorY * sy
        val bw = w * sx
        val bh = h * sy
        when (how) {
            "left" -> layer.transform.positionX = -leftOff
            "hcenter" -> layer.transform.positionX = comp.width / 2f - (leftOff + bw / 2f)
            "right" -> layer.transform.positionX = comp.width - (leftOff + bw)
            "top" -> layer.transform.positionY = -topOff
            "vcenter" -> layer.transform.positionY = comp.height / 2f - (topOff + bh / 2f)
            "bottom" -> layer.transform.positionY = comp.height - (topOff + bh)
        }
    }

    private fun pickImport(type: String) {
        importType = type
        val mime = when (type) {
            "image" -> arrayOf("image/*")
            "video" -> arrayOf("video/*")
            "audio" -> arrayOf("audio/*")
            "model" -> arrayOf("*/*")
            else -> arrayOf("*/*")
        }
        try {
            importLauncher.launch(mime)
        } catch (_: Throwable) {
            // fallback
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                this.type = when (type) {
                    "image" -> "image/*"
                    "video" -> "video/*"
                    "audio" -> "audio/*"
                    else -> "*/*"
                }
            }
            importLauncher.launch(arrayOf(intent.type ?: "*/*"))
        }
    }

    private fun handleImportedUri(uri: Uri) {
        pushUndo()
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Imported"
        val layer = when (importType) {
            "image" -> Layer(
                name = name.take(24),
                type = LayerType.IMAGE,
                sourcePath = uri.toString(),
                startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
                labelColor = Color.parseColor("#EF6C6C")
            )
            "video" -> Layer(
                name = name.take(24),
                type = LayerType.VIDEO,
                sourcePath = uri.toString(),
                startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
                labelColor = Color.parseColor("#66BB6A")
            )
            "audio" -> Layer(
                name = name.take(24),
                type = LayerType.AUDIO,
                sourcePath = uri.toString(),
                startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
                labelColor = Color.parseColor("#26A69A")
            )
            "model" -> Layer(
                name = name.take(24),
                type = LayerType.MODEL_3D,
                modelPath = uri.toString(),
                startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
                labelColor = Color.parseColor("#AB47BC"),
                is3d = true
            )
            else -> null
        } ?: return
        centerLayer(layer)
        comp.layers.add(0, layer)
        selectedLayerId = layer.id
        refreshAll()
        Toast.makeText(this, "Imported ${layer.name}", Toast.LENGTH_SHORT).show()
    }

    // ------------------ Effects & presets panel ------------------

    private fun buildEffectsList(filter: String) {
        effectsListContainer.removeAllViews()
        val q = filter.trim().lowercase()
        val groups = EffectType.values().groupBy { it.category }
        val extraGroups = linkedMapOf(
            "Animation Presets" to listOf("Fade In", "Fade Out", "Slide In Left", "Slide In Right", "Slide Up", "Scale Pop", "Bounce", "Spin In", "Typewriter", "Lower Third")
        )

        // Animation presets group
        for ((groupName, presets) in extraGroups) {
            val matched = if (q.isEmpty()) presets else presets.filter { it.lowercase().contains(q) }
            if (matched.isEmpty()) continue
            addGroupHeader(groupName, matched) { preset -> applyAnimationPreset(preset) }
        }

        for ((category, effects) in groups) {
            val matched = if (q.isEmpty()) effects else effects.filter { it.displayName.lowercase().contains(q) || it.category.lowercase().contains(q) }
            if (matched.isEmpty()) continue
            addGroupHeaderEffects(category, matched)
        }

        // 3D / Audio quick items
        if (q.isEmpty() || "3d".contains(q) || "camera".contains(q) || "light".contains(q)) {
            addSimpleGroup("3D Channel", listOf("Add Camera", "Add Light", "Add 3D Null", "Import 3D Model (.obj/.glb/.fbx)")) { item ->
                when (item) {
                    "Add Camera" -> createCameraLayer()
                    "Add Light" -> addLightLayer()
                    "Add 3D Null" -> { addNullLayer(); getSelectedLayer()?.is3d = true; refreshAll() }
                    else -> pickImport("model")
                }
            }
        }
        if (q.isEmpty() || "audio".contains(q) || "spectrum".contains(q)) {
            addSimpleGroup("Audio", listOf("Import Audio", "Audio Spectrum", "Audio Waveform", "Bass Zoom Preset", "Beat Flash Preset")) { item ->
                when (item) {
                    "Import Audio" -> pickImport("audio")
                    "Audio Spectrum" -> addAudioReactiveEffect("spectrum")
                    "Audio Waveform" -> addAudioReactiveEffect("waveform")
                    "Bass Zoom Preset" -> applyAnimationPreset("Bass Zoom")
                    "Beat Flash Preset" -> applyAnimationPreset("Beat Flash")
                }
            }
        }
    }

    private fun addGroupHeader(title: String, items: List<String>, onClick: (String) -> Unit) {
        val density = resources.displayMetrics.density
        val header = TextView(this).apply {
            text = "▾ $title"
            setTextColor(Color.parseColor("#E6E6E6"))
            textSize = 12f
            setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        effectsListContainer.addView(header)
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (item in items) {
            container.addView(makeEffectRow(item) { onClick(item) })
        }
        header.setOnClickListener {
            container.visibility = if (container.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            header.text = (if (container.visibility == View.VISIBLE) "▾ " else "▸ ") + title
        }
        effectsListContainer.addView(container)
    }

    private fun addGroupHeaderEffects(title: String, items: List<EffectType>) {
        val density = resources.displayMetrics.density
        val header = TextView(this).apply {
            text = "▾ $title"
            setTextColor(Color.parseColor("#E6E6E6"))
            textSize = 12f
            setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        effectsListContainer.addView(header)
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // For blur & sharpen show visual tiles like screenshot
        if (title == "Blur & Sharpen" && searchEffects.text.isNullOrBlank()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding((8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            }
            val shown = items.take(3)
            for (fx in shown) {
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = (6 * density).toInt()
                    }
                }
                val thumb = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (54 * density).toInt())
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = 6f * density
                        setColor(Color.parseColor("#4A6FA5"))
                    }
                }
                val label = TextView(this).apply {
                    text = fx.displayName.replace(" Blur", "\nBlur")
                    setTextColor(Color.parseColor("#CCCCCC"))
                    textSize = 9f
                    gravity = Gravity.CENTER
                    setPadding(0, (4 * density).toInt(), 0, 0)
                }
                tile.addView(thumb)
                tile.addView(label)
                tile.setOnClickListener { applyEffect(fx) }
                row.addView(tile)
            }
            container.addView(row)
            // also add remaining as rows
            for (fx in items.drop(3)) {
                container.addView(makeEffectRow(fx.displayName) { applyEffect(fx) })
            }
        } else {
            for (fx in items) {
                container.addView(makeEffectRow(fx.displayName) { applyEffect(fx) })
            }
        }

        header.setOnClickListener {
            container.visibility = if (container.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            header.text = (if (container.visibility == View.VISIBLE) "▾ " else "▸ ") + title
        }
        effectsListContainer.addView(container)
    }

    private fun addSimpleGroup(title: String, items: List<String>, onClick: (String) -> Unit) {
        addGroupHeader(title, items, onClick)
    }

    private fun makeEffectRow(name: String, onClick: () -> Unit): View {
        val density = resources.displayMetrics.density
        return TextView(this).apply {
            text = name
            setTextColor(Color.parseColor("#CCCCCC"))
            textSize = 11f
            setPadding((24 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun applyEffect(type: EffectType) {
        val layer = getSelectedLayer()
        if (layer == null) {
            Toast.makeText(this, "Select a layer to apply effect", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndo()
        val fx = EffectRenderer.createEffect(type)
        layer.effects.add(fx)
        refreshAll()
        showEffectEditor(layer, fx)
        Toast.makeText(this, "${type.displayName} applied", Toast.LENGTH_SHORT).show()
    }

    private fun showEffectEditor(layer: Layer, fx: EffectInstance) {
        panelTitle.text = fx.name
        effectsScroll.visibility = View.GONE
        propertiesScroll.visibility = View.VISIBLE
        propertiesContainer.removeAllViews()
        val density = resources.displayMetrics.density

        fun dp(v: Int) = (v * density).toInt()

        val title = TextView(this).apply {
            text = "${fx.name} — ${layer.name}"
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        }
        propertiesContainer.addView(title)

        val enabledRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val enabledCb = CheckBox(this).apply {
            text = "Enabled"
            isChecked = fx.enabled
            setTextColor(Color.parseColor("#DDDDDD"))
            setOnCheckedChangeListener { _, isChecked -> fx.enabled = isChecked; requestRender() }
        }
        enabledRow.addView(enabledCb)
        val delBtn = TextView(this).apply {
            text = "Delete"
            setTextColor(Color.parseColor("#EF9A9A"))
            setPadding(dp(16), dp(8), dp(8), dp(8))
            setOnClickListener {
                pushUndo()
                layer.effects.removeAll { it.id == fx.id }
                refreshAll()
                showEffectsPanel()
            }
        }
        enabledRow.addView(delBtn)
        val dupBtn = TextView(this).apply {
            text = "Duplicate"
            setTextColor(Color.parseColor("#9CFF9C"))
            setPadding(dp(16), dp(8), dp(8), dp(8))
            setOnClickListener {
                pushUndo()
                val json = com.google.gson.Gson().toJson(fx)
                val copy = com.google.gson.Gson().fromJson(json, EffectInstance::class.java)
                copy.id = UUID.randomUUID().toString()
                copy.name = fx.name + " copy"
                layer.effects.add(copy)
                refreshAll()
                showEffectEditor(layer, copy)
            }
        }
        enabledRow.addView(dupBtn)
        propertiesContainer.addView(enabledRow)

        if (fx.type == EffectType.CHROMA_KEY) {
            addChromaKeyStudioControls(layer, fx)
        }

        if (fx.type == EffectType.GRADIENT_RAMP) {
            // Swap Colors (like AE's ramp "Swap Colors" button)
            val swapRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
            val swapBtn = TextView(this).apply {
                text = "Swap Colors"
                setTextColor(Color.WHITE)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setBackgroundResource(R.drawable.bg_button_dark)
                setOnClickListener {
                    pushUndo()
                    val s = fx.params.find { it.name == "startColor" }
                    val e = fx.params.find { it.name == "endColor" }
                    if (s != null && e != null) {
                        val tmp = s.colorValue
                        s.colorValue = e.colorValue
                        e.colorValue = tmp
                    }
                    requestRender()
                    refreshPropertiesPanel()
                }
            }
            swapRow.addView(swapBtn)
            propertiesContainer.addView(swapRow)
        }

        for (param in fx.params) {
            val label = TextView(this).apply {
                text = "${param.displayName}: ${paramValueLabel(param)}"
                setTextColor(Color.parseColor("#CCCCCC"))
                textSize = 11f
                setPadding(0, dp(10), 0, dp(2))
            }
            propertiesContainer.addView(label)

            when (param.type) {
                ParamType.FLOAT, ParamType.ANGLE -> {
                    val seek = SeekBar(this)
                    val steps = 1000
                    seek.max = steps
                    val ratio = ((param.value - param.min) / (param.max - param.min).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
                    seek.progress = (ratio * steps).toInt()
                    seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                            if (!fromUser) return
                            val v = param.min + (param.max - param.min) * (progress.toFloat() / steps)
                            param.value = v
                            label.text = "${param.displayName}: ${paramValueLabel(param)}"
                            requestRender()
                        }
                        override fun onStartTrackingTouch(seekBar: SeekBar?) { pushUndo() }
                        override fun onStopTrackingTouch(seekBar: SeekBar?) { requestRender(); timelineView.invalidate() }
                    })
                    propertiesContainer.addView(seek)
                }
                ParamType.COLOR -> {
                    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val swatch = View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(36), dp(28))
                        setBackgroundColor(param.colorValue)
                    }
                    val pickBtn = TextView(this).apply {
                        text = "Pick Color"
                        setTextColor(Color.parseColor("#BFA6FF"))
                        setPadding(dp(12), dp(8), dp(8), dp(8))
                        setOnClickListener { showColorPicker(param) { swatch.setBackgroundColor(param.colorValue); label.text = "${param.displayName}: ${paramValueLabel(param)}"; requestRender() } }
                    }
                    row.addView(swatch)
                    row.addView(pickBtn)
                    propertiesContainer.addView(row)
                }
                ParamType.BOOL -> {
                    val cb = CheckBox(this).apply {
                        text = param.displayName
                        isChecked = param.boolValue
                        setTextColor(Color.parseColor("#DDDDDD"))
                        setOnCheckedChangeListener { _, isChecked -> pushUndo(); param.boolValue = isChecked; requestRender() }
                    }
                    // replace label
                    propertiesContainer.removeView(label)
                    propertiesContainer.addView(cb)
                }
                ParamType.OPTION -> {
                    val spinner = Spinner(this)
                    val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, param.options)
                    adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                    spinner.adapter = adapter
                    spinner.setSelection(param.selectedOption.coerceIn(0, (param.options.size - 1).coerceAtLeast(0)))
                    spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                            param.selectedOption = position
                            requestRender()
                        }
                        override fun onNothingSelected(parent: AdapterView<*>?) {}
                    }
                    propertiesContainer.addView(spinner)
                }
                ParamType.POINT -> {
                    // simple XY text
                    val xy = TextView(this).apply {
                        text = "X: ${param.value} Y: ${param.value}"
                        setTextColor(Color.parseColor("#AAAAAA"))
                    }
                    propertiesContainer.addView(xy)
                }
            }
        }

        val back = TextView(this).apply {
            text = "← Back to Effects"
            setTextColor(Color.parseColor("#BFA6FF"))
            setPadding(0, dp(20), 0, dp(8))
            setOnClickListener { showEffectsPanel() }
        }
        propertiesContainer.addView(back)
    }

    private fun paramValueLabel(p: EffectParam): String {
        return when (p.type) {
            ParamType.FLOAT -> String.format("%.1f", p.value)
            ParamType.ANGLE -> String.format("%.0f°", p.value)
            ParamType.COLOR -> String.format("#%08X", p.colorValue)
            ParamType.BOOL -> if (p.boolValue) "On" else "Off"
            ParamType.OPTION -> p.options.getOrNull(p.selectedOption) ?: ""
            ParamType.POINT -> "${p.value}"
        }
    }

    private fun addChromaKeyStudioControls(layer: Layer, fx: EffectInstance) {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(Color.parseColor("#1E2A1E"))
        }
        val title = TextView(this).apply {
            text = "Chroma Key Studio"
            setTextColor(Color.parseColor("#9CFF9C"))
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        card.addView(title)

        fun addRowLabel(text: String) {
            card.addView(TextView(this).apply {
                this.text = text
                setTextColor(Color.parseColor("#AEDDae"))
                textSize = 10f
                setPadding(0, dp(10), 0, dp(4))
            })
        }

        fun smallBtn(text: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                this.text = text
                setTextColor(Color.WHITE)
                textSize = 10f
                setPadding(dp(10), dp(7), dp(10), dp(7))
                setBackgroundResource(R.drawable.bg_button_dark)
                setOnClickListener { onClick() }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.marginEnd = dp(6)
                lp.bottomMargin = dp(6)
                layoutParams = lp
            }
        }

        // Screen type presets
        addRowLabel("KEY COLOR / SCREEN")
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        presetRow.addView(smallBtn("Green Screen") {
            pushUndo()
            fx.params.find { it.name == "keyColor" }?.colorValue = Color.parseColor("#00B140")
            fx.params.find { it.name == "screenType" }?.selectedOption = 0
            fx.params.find { it.name == "screenBalance" }?.value = 50f
            requestRender(); refreshPropertiesPanel()
        })
        presetRow.addView(smallBtn("Blue Screen") {
            pushUndo()
            fx.params.find { it.name == "keyColor" }?.colorValue = Color.parseColor("#0047FF")
            fx.params.find { it.name == "screenType" }?.selectedOption = 1
            fx.params.find { it.name == "screenBalance" }?.value = 50f
            requestRender(); refreshPropertiesPanel()
        })
        presetRow.addView(smallBtn("Custom") {
            pushUndo()
            fx.params.find { it.name == "screenType" }?.selectedOption = 2
            val p = fx.params.find { it.name == "keyColor" }
            if (p != null) showColorPicker(p) { requestRender(); refreshPropertiesPanel() } else { requestRender(); refreshPropertiesPanel() }
        })
        card.addView(presetRow)

        val toolRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        toolRow.addView(smallBtn("Eyedropper (Pick from Preview)") {
            eyedropperTargetEffect = fx
            eyedropperTargetParam = "keyColor"
            Toast.makeText(this, "Tap on the preview to sample the key color", Toast.LENGTH_LONG).show()
        })
        toolRow.addView(smallBtn("Sample +2") {
            eyedropperTargetEffect = fx
            val use2 = fx.params.find { it.name == "useSample2" }
            val use3 = fx.params.find { it.name == "useSample3" }
            if (use2 != null && !use2.boolValue) {
                eyedropperTargetParam = "keyColor2"; use2.boolValue = true
                Toast.makeText(this, "Tap preview to sample color 2", Toast.LENGTH_LONG).show()
            } else if (use3 != null && !use3.boolValue) {
                eyedropperTargetParam = "keyColor3"; use3.boolValue = true
                Toast.makeText(this, "Tap preview to sample color 3", Toast.LENGTH_LONG).show()
            } else {
                eyedropperTargetParam = "keyColor2"
                Toast.makeText(this, "Tap preview to resample color 2", Toast.LENGTH_LONG).show()
            }
        })
        card.addView(toolRow)

        // Preview modes
        addRowLabel("PREVIEW MODE")
        val previewRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val modes = listOf("Final" to 0, "Original" to 1, "Alpha" to 2, "Screen Matte" to 3, "Checker" to 4, "Split" to 5)
        for ((label, idx) in modes) {
            previewRow.addView(smallBtn(label) {
                fx.params.find { it.name == "previewMode" }?.selectedOption = idx
                requestRender(); refreshPropertiesPanel()
            })
        }
        // wrap in horizontal scroll for small screens
        val previewScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        previewScroll.addView(previewRow)
        card.addView(previewScroll)

        // Background replacement
        addRowLabel("BACKGROUND REPLACEMENT")
        val bgRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bgRow.addView(smallBtn("Transparent") {
            fx.params.find { it.name == "bgType" }?.selectedOption = 0
            requestRender(); refreshPropertiesPanel()
        })
        bgRow.addView(smallBtn("Solid Color") {
            fx.params.find { it.name == "bgType" }?.selectedOption = 1
            val p = fx.params.find { it.name == "bgColor" }
            if (p != null) showColorPicker(p) { requestRender(); refreshPropertiesPanel() } else { requestRender(); refreshPropertiesPanel() }
        })
        bgRow.addView(smallBtn("Checkerboard") {
            fx.params.find { it.name == "bgType" }?.selectedOption = 2
            requestRender(); refreshPropertiesPanel()
        })
        card.addView(bgRow)
        val bgRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bgRow2.addView(smallBtn("Replace with Image") {
            fx.params.find { it.name == "bgType" }?.selectedOption = 0
            importBackgroundMediaForKey(layer, "image")
        })
        bgRow2.addView(smallBtn("Replace with Video") {
            fx.params.find { it.name == "bgType" }?.selectedOption = 0
            importBackgroundMediaForKey(layer, "video")
        })
        bgRow2.addView(smallBtn("3D Scene BG") {
            fx.params.find { it.name == "bgType" }?.selectedOption = 0
            open3DStudio()
            Toast.makeText(this, "Add a 3D/background layer behind the keyed layer in the composition.", Toast.LENGTH_LONG).show()
        })
        card.addView(bgRow2)

        // Matte / mask helpers
        addRowLabel("MATTE / EDGE HELPERS")
        val matteRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        matteRow.addView(smallBtn("Add Garbage Matte") {
            addGarbageMatte(layer)
        })
        matteRow.addView(smallBtn("Add Holdout Matte") {
            addHoldoutMatte(layer)
        })
        matteRow.addView(smallBtn("Invert Matte") {
            val p = fx.params.find { it.name == "invertMatte" }
            if (p != null) { p.boolValue = !p.boolValue; requestRender(); refreshPropertiesPanel() }
        })
        card.addView(matteRow)

        val matteRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        matteRow2.addView(smallBtn("Reset Key Defaults") {
            pushUndo()
            val defaults = EffectRenderer.defaultParams(EffectType.CHROMA_KEY)
            fx.params.clear()
            fx.params.addAll(defaults)
            requestRender(); refreshPropertiesPanel()
        })
        matteRow2.addView(smallBtn("Apply Preset: Studio Green") {
            applyChromaPreset(fx, "studio_green"); requestRender(); refreshPropertiesPanel()
        })
        matteRow2.addView(smallBtn("Preset: Outdoor Blue") {
            applyChromaPreset(fx, "outdoor_blue"); requestRender(); refreshPropertiesPanel()
        })
        card.addView(matteRow2)

        val note = TextView(this).apply {
            text = "Tip: place background image/video/3D layer below this keyed layer for replacement. Use Alpha/Screen Matte preview to refine Clip Black/White and edge controls."
            setTextColor(Color.parseColor("#88AA88"))
            textSize = 9f
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(note)

        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(10)
        card.layoutParams = lp
        propertiesContainer.addView(card)
    }

    private fun importBackgroundMediaForKey(keyedLayer: Layer, type: String) {
        when (type) {
            "image" -> pickImport("image")
            "video" -> pickImport("video")
            else -> pickImport("image")
        }
        Toast.makeText(this, "Select a background $type. It will be added as a layer (place it below the keyed layer).", Toast.LENGTH_LONG).show()
    }

    private fun addGarbageMatte(layer: Layer) {
        pushUndo()
        val mask = Mask(
            name = "Garbage Matte ${layer.masks.size + 1}",
            vertices = mutableListOf(
                MaskVertex(0.1f, 0.1f), MaskVertex(0.9f, 0.1f), MaskVertex(0.9f, 0.9f), MaskVertex(0.1f, 0.9f)
            ),
            mode = MaskMode.ADD,
            feather = 8f,
            opacity = 100f,
            expansion = 0f,
            inverted = false
        )
        layer.masks.add(mask)
        requestRender()
        Toast.makeText(this, "Garbage matte added. Use mask controls to shape it around the subject.", Toast.LENGTH_LONG).show()
        refreshPropertiesPanel()
    }

    private fun addHoldoutMatte(layer: Layer) {
        pushUndo()
        val mask = Mask(
            name = "Holdout Matte ${layer.masks.size + 1}",
            vertices = mutableListOf(
                MaskVertex(0.3f, 0.3f), MaskVertex(0.7f, 0.3f), MaskVertex(0.7f, 0.7f), MaskVertex(0.3f, 0.7f)
            ),
            mode = MaskMode.SUBTRACT,
            feather = 4f,
            opacity = 100f,
            expansion = 0f,
            inverted = false
        )
        layer.masks.add(mask)
        requestRender()
        Toast.makeText(this, "Holdout matte added (subtract mask). Adjust its shape to protect areas from keying.", Toast.LENGTH_LONG).show()
        refreshPropertiesPanel()
    }

    private fun applyChromaPreset(fx: EffectInstance, preset: String) {
        pushUndo()
        fun set(name: String, value: Float? = null, color: Int? = null, option: Int? = null, bool: Boolean? = null) {
            val p = fx.params.find { it.name == name } ?: return
            if (value != null) p.value = value
            if (color != null) p.colorValue = color
            if (option != null) p.selectedOption = option
            if (bool != null) p.boolValue = bool
        }
        when (preset) {
            "studio_green" -> {
                set("keyColor", color = Color.parseColor("#00B140"))
                set("screenType", option = 0)
                set("similarity", value = 38f); set("smoothness", value = 12f)
                set("screenBalance", value = 50f); set("screenGain", value = 105f)
                set("clipBlack", value = 8f); set("clipWhite", value = 75f)
                set("matteFeather", value = 1.5f); set("edgeSoftness", value = 1f)
                set("spillSuppression", value = 60f); set("decontaminate", value = 20f)
            }
            "outdoor_blue" -> {
                set("keyColor", color = Color.parseColor("#1E5AA8"))
                set("screenType", option = 1)
                set("similarity", value = 42f); set("smoothness", value = 14f)
                set("screenBalance", value = 45f); set("screenGain", value = 110f)
                set("clipBlack", value = 10f); set("clipWhite", value = 72f)
                set("matteFeather", value = 2f); set("edgeSoftness", value = 1.5f)
                set("spillSuppression", value = 55f); set("decontaminate", value = 25f)
            }
        }
    }

    private fun showColorPicker(param: EffectParam, onPicked: () -> Unit) {
        val colors = listOf(
            "#FFFFFF","#000000","#FF5252","#FF4081","#E040FB","#7C4DFF",
            "#536DFE","#448AFF","#40C4FF","#18FFFF","#64FFDA","#69F0AE",
            "#B2FF59","#EEFF41","#FFFF00","#FFD740","#FFAB40","#FF6E40",
            "#00FF00","#00AA00","#FF0000","#0000FF","#FFA500","#800080"
        )
        val names = colors.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Pick Color")
            .setItems(names) { _, which ->
                pushUndo()
                param.colorValue = Color.parseColor(colors[which])
                onPicked()
            }
            .show()
    }

    // ------------------ Panels ------------------

    private fun showEffectsPanel() {
        panelTitle.text = "Effects & Presets"
        effectsScroll.visibility = View.VISIBLE
        propertiesScroll.visibility = View.GONE
        searchEffects.visibility = View.VISIBLE
    }

    private fun showLayersPanel() {
        panelTitle.text = "Layers & Properties"
        searchEffects.visibility = View.GONE
        showPropertiesForSelected()
    }

    private fun showTextPanel() {
        panelTitle.text = "Text"
        searchEffects.visibility = View.GONE
        val layer = getSelectedLayer()
        if (layer == null || layer.type != LayerType.TEXT) {
            // create text quickly
            effectsScroll.visibility = View.GONE
            propertiesScroll.visibility = View.VISIBLE
            propertiesContainer.removeAllViews()
            val b = Button(this).apply {
                text = "Create Text Layer"
                setOnClickListener { addTextLayer() }
            }
            propertiesContainer.addView(b)
            val hint = TextView(this).apply {
                text = "\nSelect a text layer to edit its font, size, color, alignment, and animation."
                setTextColor(Color.parseColor("#AAAAAA"))
                textSize = 12f
            }
            propertiesContainer.addView(hint)
            return
        }
        showTextEditor(layer)
    }

    private fun show3DPanel() {
        panelTitle.text = "3D"
        searchEffects.visibility = View.GONE
        effectsScroll.visibility = View.GONE
        propertiesScroll.visibility = View.VISIBLE
        propertiesContainer.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v:Int)=(v*density).toInt()
        val items = listOf(
            "Open Full 3D Studio (Easy 3D & Animation)" to { open3DStudio() },
            "Add Camera" to { createCameraLayer() },
            "Add Light" to { addLightLayer() },
            "Add 3D Null Object" to { addNullLayer(); getSelectedLayer()?.is3d = true; refreshAll() },
            "Import 3D Model (.obj)" to { pickImport("model") },
            "Import 3D Model (.glb/.fbx)" to { pickImport("model") },
            "Toggle 3D on Selected Layer" to { toggle3DForSelected() }
        )
        val info = TextView(this).apply {
            text = "3D layers support position, rotation X/Y/Z, camera, and lights. OBJ models render as wireframe/solid preview in the compositor."
            setTextColor(Color.parseColor("#BBBBBB")); textSize=12f; setPadding(0,0,0,dp(12))
        }
        propertiesContainer.addView(info)
        for ((label, action) in items) {
            val btn = TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 13f
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setBackgroundResource(R.drawable.bg_button_dark)
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = dp(8)
                layoutParams = lp
                setOnClickListener { action() }
            }
            propertiesContainer.addView(btn)
        }
    }

    private fun showAudioPanel() {
        panelTitle.text = "Audio"
        searchEffects.visibility = View.GONE
        effectsScroll.visibility = View.GONE
        propertiesScroll.visibility = View.VISIBLE
        propertiesContainer.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v:Int)=(v*density).toInt()
        val info = TextView(this).apply {
            text = "Import audio, view waveform bars in timeline, and use beat-reactive animation presets."
            setTextColor(Color.parseColor("#BBBBBB")); textSize=12f; setPadding(0,0,0,dp(12))
        }
        propertiesContainer.addView(info)
        val actions = listOf(
            "Import Audio" to { pickImport("audio") },
            "Audio Waveform Layer" to { addAudioReactiveEffect("waveform") },
            "Audio Spectrum Layer" to { addAudioReactiveEffect("spectrum") },
            "Beat Zoom (Bass)" to { applyAnimationPreset("Bass Zoom") },
            "Beat Flash" to { applyAnimationPreset("Beat Flash") },
            "Mute/Unmute Selected" to {
                val l = getSelectedLayer(); if (l != null) { pushUndo(); l.audioMuted = !l.audioMuted; Toast.makeText(this, if (l.audioMuted) "Muted" else "Unmuted", Toast.LENGTH_SHORT).show(); refreshAll() }
            }
        )
        for ((label, action) in actions) {
            val btn = TextView(this).apply {
                text = label
                setTextColor(Color.WHITE); textSize=13f
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setBackgroundResource(R.drawable.bg_button_dark)
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = dp(8); layoutParams = lp
                setOnClickListener { action() }
            }
            propertiesContainer.addView(btn)
        }
    }

    private fun showColorPanel() {
        panelTitle.text = "Color"
        searchEffects.visibility = View.GONE
        effectsScroll.visibility = View.GONE
        propertiesScroll.visibility = View.VISIBLE
        propertiesContainer.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v:Int)=(v*density).toInt()
        val info = TextView(this).apply {
            text = "Color correction and grading. Apply an effect to the selected layer."
            setTextColor(Color.parseColor("#BBBBBB")); textSize=12f; setPadding(0,0,0,dp(12))
        }
        propertiesContainer.addView(info)
        val list = listOf(
            EffectType.LUMETRI_COLOR, EffectType.COLOR_CORRECTION, EffectType.CURVES, EffectType.LEVELS,
            EffectType.HUE_SATURATION, EffectType.EXPOSURE, EffectType.CHROMATIC_ABERRATION, EffectType.GLOW, EffectType.TRITONE, EffectType.INVERT
        )
        for (fx in list) {
            val row = makeEffectRow(fx.displayName) { applyEffect(fx) }
            propertiesContainer.addView(row)
        }
    }

    private fun refreshPropertiesPanel() {
        if (propertiesScroll.visibility == View.VISIBLE && panelTitle.text == "Layers & Properties") {
            showPropertiesForSelected()
        }
    }

    private fun showPropertiesForSelected() {
        effectsScroll.visibility = View.GONE
        propertiesScroll.visibility = View.VISIBLE
        propertiesContainer.removeAllViews()
        val layer = getSelectedLayer()
        val density = resources.displayMetrics.density
        fun dp(v:Int)=(v*density).toInt()

        if (layer == null) {
            val t = TextView(this).apply {
                text = "No layer selected.\n\nTap a layer in the timeline or on the canvas."
                setTextColor(Color.parseColor("#AAAAAA")); textSize=12f
            }
            propertiesContainer.addView(t)
            return
        }

        val title = TextView(this).apply {
            text = layer.name
            setTextColor(Color.WHITE); textSize=14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0,0,0,dp(4))
        }
        propertiesContainer.addView(title)
        val sub = TextView(this).apply {
            text = "Type: ${layer.type.name.lowercase().replace('_',' ')}"
            setTextColor(Color.parseColor("#999999")); textSize=11f; setPadding(0,0,0,dp(10))
        }
        propertiesContainer.addView(sub)

        addSectionLabel("Transform")
        addPropSlider("Position X", layer.transform.positionX, 0f, comp.width.toFloat()) { pushUndo(); layer.transform.positionX = it; autoKey(layer, PropertyType.POSITION_X, it); requestRender() }
        addPropSlider("Position Y", layer.transform.positionY, 0f, comp.height.toFloat()) { pushUndo(); layer.transform.positionY = it; autoKey(layer, PropertyType.POSITION_Y, it); requestRender() }
        addPropSlider("Scale %", layer.transform.scaleX, 0f, 300f) { pushUndo(); layer.transform.scaleX = it; layer.transform.scaleY = it; autoKey(layer, PropertyType.SCALE_X, it); autoKey(layer, PropertyType.SCALE_Y, it); requestRender() }
        addPropSlider("Rotation", layer.transform.rotation, -360f, 360f) { pushUndo(); layer.transform.rotation = it; autoKey(layer, PropertyType.ROTATION, it); requestRender() }
        addPropSlider("Opacity %", layer.transform.opacity, 0f, 100f) { pushUndo(); layer.transform.opacity = it; autoKey(layer, PropertyType.OPACITY, it); requestRender() }

        addKeyframeButtons(layer)

        addSectionLabel("Blend & Timing")
        addActionRow("Blend: ${layer.blendMode.name}") { showBlendModePicker(layer) }
        addActionRow("Track Matte: ${layer.trackMatteType.name.lowercase().replace('_', ' ')}") { showTrackMatteDialog(layer) }
        addActionRow("In: ${msToShort(layer.inPointMs)}  Out: ${msToShort(layer.outPointMs)}") { showTimingDialog(layer) }
        addActionRow("Speed/Time Remap: ${if (layer.timeRemapEnabled) "ON" else "OFF"}") { pushUndo(); layer.timeRemapEnabled = !layer.timeRemapEnabled; if (layer.timeRemapEnabled) layer.timeRemapTrack = PropertyTrack(propertyType = PropertyType.EFFECT_PARAM, paramName = "timeRemap"); refreshPropertiesPanel(); Toast.makeText(this, "Time remap ${if (layer.timeRemapEnabled) "enabled" else "disabled"}", Toast.LENGTH_SHORT).show() }

        addSectionLabel("Align to Comp")
        val alignRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun alignBtn(label: String, how: String): TextView = TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#E6E6E6"))
            textSize = 10f
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(8), dp(6), dp(8))
            setBackgroundResource(R.drawable.bg_button_dark)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginEnd = dp(3)
            layoutParams = lp
            setOnClickListener { pushUndo(); alignLayer(layer, how); autoKey(layer, PropertyType.POSITION_X, layer.transform.positionX); autoKey(layer, PropertyType.POSITION_Y, layer.transform.positionY); requestRender(); refreshPropertiesPanel() }
        }
        alignRow.addView(alignBtn("⇤ Left", "left"))
        alignRow.addView(alignBtn("↔ H Center", "hcenter"))
        alignRow.addView(alignBtn("Right ⇥", "right"))
        propertiesContainer.addView(alignRow)
        val alignRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        alignRow2.addView(alignBtn("⤒ Top", "top"))
        alignRow2.addView(alignBtn("↕ V Center", "vcenter"))
        alignRow2.addView(alignBtn("Bottom ⤓", "bottom"))
        propertiesContainer.addView(alignRow2)

        if (layer.sourceCompositionId != null) {
            addSectionLabel("Pre-composition")
            addActionRow("Open Pre-composition (edit inside)") { openPrecomp(layer) }
            addActionRow("Dissolve Pre-composition") { decomposePrecomp(layer) }
        }

        if (layer.type == LayerType.TEXT) {
            addActionRow("Edit Text...") { showTextEditor(layer) }
        }
        if (layer.type == LayerType.SOLID) {
            addActionRow("Solid Color...") { showSolidColorPicker(layer) }
        }
        if (layer.type == LayerType.SHAPE && layer.shapeData != null) {
            val sd = layer.shapeData!!
            addSectionLabel("Shape Options")
            addActionRow("Fill Color: #${Integer.toHexString(sd.fillColor).uppercase()}") {
                showShapeColorDialog("Fill Color", sd.fillColor, allowNone = true) { c -> pushUndo(); sd.fillColor = c; requestRender(); refreshPropertiesPanel() }
            }
            addActionRow("Stroke Color: #${Integer.toHexString(sd.strokeColor).uppercase()}") {
                showShapeColorDialog("Stroke Color", sd.strokeColor, allowNone = true) { c -> pushUndo(); sd.strokeColor = c; requestRender(); refreshPropertiesPanel() }
            }
            addPropSlider("Stroke Width", sd.strokeWidth, 0f, 40f) { pushUndo(); sd.strokeWidth = it; requestRender() }
            addPropSlider("Shape Width", if (sd.width > 1f) sd.width else comp.width * 0.4f, 10f, comp.width.toFloat()) { pushUndo(); sd.width = it; requestRender() }
            addPropSlider("Shape Height", if (sd.height > 1f) sd.height else comp.height * 0.4f, 10f, comp.height.toFloat()) { pushUndo(); sd.height = it; requestRender() }
            if (sd.shapeType == ShapeKind.ROUNDED_RECTANGLE) {
                addPropSlider("Corner Radius", sd.cornerRadius, 0f, 200f) { pushUndo(); sd.cornerRadius = it; requestRender() }
            }
            if (sd.shapeType == ShapeKind.STAR || sd.shapeType == ShapeKind.POLYGON) {
                addPropSlider("Points", sd.points.toFloat(), 3f, 12f) { pushUndo(); sd.points = it.toInt(); requestRender() }
            }
            if (sd.shapeType == ShapeKind.STAR) {
                addPropSlider("Inner Radius", sd.innerRadius, 0.1f, 0.95f) { pushUndo(); sd.innerRadius = it; requestRender() }
            }
        }

        addSectionLabel("Effects (${layer.effects.size})")
        for (fx in layer.effects) {
            addActionRow("fx  ${fx.name}") { showEffectEditor(layer, fx) }
        }
        addActionRow("+ Add Effect...") { showEffectsPanel() }

        addSectionLabel("Masks (${layer.masks.size})")
        for (mask in layer.masks) {
            addActionRow("Mask: ${mask.name} (${mask.mode.name.lowercase()})") { showMaskEditor(layer, mask) }
        }
        addActionRow("+ Add Mask") { pushUndo(); layer.masks.add(Mask(name = "Mask ${layer.masks.size + 1}")); refreshPropertiesPanel(); requestRender() }

        addSectionLabel("Layer Actions")
        addActionRow("Duplicate Layer") { duplicateLayer(layer) }
        addActionRow("Split at Playhead") { splitLayer(layer) }
        addActionRow("Delete Layer") { deleteSelectedLayer() }
    }

    private fun addSectionLabel(text: String) {
        val density = resources.displayMetrics.density
        val v = TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#BFA6FF"))
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, (14 * density).toInt(), 0, (4 * density).toInt())
        }
        propertiesContainer.addView(v)
    }

    private fun addActionRow(text: String, onClick: () -> Unit) {
        val density = resources.displayMetrics.density
        val v = TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#E0E0E0"))
            textSize = 12f
            setPadding((6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt())
            setBackgroundResource(R.drawable.bg_button_dark)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = (6 * density).toInt()
            layoutParams = lp
            setOnClickListener { onClick() }
        }
        propertiesContainer.addView(v)
    }

    private fun addPropSlider(label: String, value: Float, min: Float, max: Float, onChange: (Float) -> Unit) {
        val density = resources.displayMetrics.density
        val lbl = TextView(this).apply {
            text = "$label: ${String.format("%.1f", value)}"
            setTextColor(Color.parseColor("#CCCCCC"))
            textSize = 11f
            setPadding(0, (8 * density).toInt(), 0, 0)
        }
        propertiesContainer.addView(lbl)
        val seek = SeekBar(this)
        seek.max = 1000
        val ratio = ((value - min) / (max - min).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
        seek.progress = (ratio * 1000).toInt()
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val v = min + (max - min) * (progress / 1000f)
                lbl.text = "$label: ${String.format("%.1f", v)}"
                onChange(v)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        propertiesContainer.addView(seek)
    }

    private fun addKeyframeButtons(layer: Layer) {
        val density = resources.displayMetrics.density
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, (8*density).toInt(), 0, 0) }
        fun mkBtn(text: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                this.text = text
                setTextColor(Color.parseColor("#E6E6E6"))
                textSize = 10f
                setPadding((8*density).toInt(), (8*density).toInt(), (8*density).toInt(), (8*density).toInt())
                setBackgroundResource(R.drawable.bg_button_dark)
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp.marginEnd = (4*density).toInt()
                layoutParams = lp
                gravity = Gravity.CENTER
                setOnClickListener { onClick() }
            }
        }
        row.addView(mkBtn("◆ Pos") { addPositionKeyframe(layer) })
        row.addView(mkBtn("◆ Scale") { addScaleKeyframe(layer) })
        row.addView(mkBtn("◆ Rot") { addRotationKeyframe(layer) })
        row.addView(mkBtn("◆ Opacity") { addOpacityKeyframe(layer) })
        propertiesContainer.addView(row)
    }

    private fun autoKey(layer: Layer, type: PropertyType, value: Float) {
        val track = KeyframeEngine.getTrack(layer, type) ?: return
        if (track.hasKeyframes()) {
            KeyframeEngine.addKeyframe(layer, type, comp.currentTimeMs, value)
            timelineView.invalidate()
        }
    }

    // ------------------ Keyframes & animation ------------------

    private fun addPositionKeyframe(layer: Layer) {
        pushUndo()
        KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, comp.currentTimeMs, layer.transform.positionX)
        KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, comp.currentTimeMs, layer.transform.positionY)
        timelineView.invalidate(); graphEditorView.invalidate()
        Toast.makeText(this, "Position keyframe added", Toast.LENGTH_SHORT).show()
    }
    private fun addScaleKeyframe(layer: Layer) {
        pushUndo()
        KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_X, comp.currentTimeMs, layer.transform.scaleX)
        KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Y, comp.currentTimeMs, layer.transform.scaleY)
        timelineView.invalidate(); graphEditorView.invalidate()
        Toast.makeText(this, "Scale keyframe added", Toast.LENGTH_SHORT).show()
    }
    private fun addRotationKeyframe(layer: Layer) {
        pushUndo()
        KeyframeEngine.addKeyframe(layer, PropertyType.ROTATION, comp.currentTimeMs, layer.transform.rotation)
        timelineView.invalidate(); graphEditorView.invalidate()
        Toast.makeText(this, "Rotation keyframe added", Toast.LENGTH_SHORT).show()
    }
    private fun addOpacityKeyframe(layer: Layer) {
        pushUndo()
        KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, comp.currentTimeMs, layer.transform.opacity)
        timelineView.invalidate(); graphEditorView.invalidate()
        Toast.makeText(this, "Opacity keyframe added", Toast.LENGTH_SHORT).show()
    }

    private fun addKeyframeForSelected() {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer", Toast.LENGTH_SHORT).show(); return }
        val options = arrayOf("Position", "Scale", "Rotation", "Opacity", "Anchor Point")
        AlertDialog.Builder(this).setTitle("Add Keyframe").setItems(options) { _, which ->
            when (which) {
                0 -> addPositionKeyframe(layer)
                1 -> addScaleKeyframe(layer)
                2 -> addRotationKeyframe(layer)
                3 -> addOpacityKeyframe(layer)
                4 -> {
                    pushUndo()
                    KeyframeEngine.addKeyframe(layer, PropertyType.ANCHOR_X, comp.currentTimeMs, layer.transform.anchorX)
                    KeyframeEngine.addKeyframe(layer, PropertyType.ANCHOR_Y, comp.currentTimeMs, layer.transform.anchorY)
                    timelineView.invalidate(); graphEditorView.invalidate()
                    Toast.makeText(this, "Anchor keyframe added", Toast.LENGTH_SHORT).show()
                }
            }
        }.show()
    }

    private fun applyEasing(type: EasingType) {
        val layer = getSelectedLayer() ?: return
        pushUndo()
        var changed = 0
        for (track in layer.tracks) {
            for (kf in track.keyframes) {
                if (kf.timeMs >= comp.currentTimeMs - 100 && kf.timeMs <= comp.currentTimeMs + 2000) {
                    kf.easing = type
                    changed++
                }
            }
            // if none near playhead, apply to all
            if (changed == 0) {
                for (kf in track.keyframes) { kf.easing = type; changed++ }
            }
        }
        graphEditorView.invalidate(); timelineView.invalidate(); requestRender()
        Toast.makeText(this, "Applied ${type.name.lowercase().replace('_',' ')} to keyframes", Toast.LENGTH_SHORT).show()
    }

    private fun applyAnimationPreset(preset: String) {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer", Toast.LENGTH_SHORT).show(); return }
        pushUndo()
        val t0 = comp.currentTimeMs
        val t1 = (t0 + 800).coerceAtMost(comp.durationMs)
        val tMid = (t0 + 400).coerceAtMost(comp.durationMs)
        when (preset) {
            "Fade In" -> {
                KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, t0, 0f)
                KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, t1, 100f)
            }
            "Fade Out" -> {
                KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, t0, 100f)
                KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, t1, 0f)
            }
            "Slide In Left" -> {
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, t0, -comp.width * 0.3f)
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, t1, comp.width / 2f)
                KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, t0, 0f)
                KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, t1, 100f)
            }
            "Slide In Right" -> {
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, t0, comp.width * 1.3f)
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, t1, comp.width / 2f)
            }
            "Slide Up" -> {
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, t0, comp.height * 1.3f)
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, t1, comp.height / 2f)
            }
            "Scale Pop" -> {
                KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_X, t0, 0f); KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Y, t0, 0f)
                KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_X, tMid, 115f); KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Y, tMid, 115f)
                KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_X, t1, 100f); KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Y, t1, 100f)
            }
            "Bounce" -> {
                val baseY = layer.transform.positionY
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, t0, baseY - 200f)
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, tMid, baseY)
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, (tMid + 150).coerceAtMost(comp.durationMs), baseY - 60f)
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, t1, baseY)
            }
            "Spin In" -> {
                KeyframeEngine.addKeyframe(layer, PropertyType.ROTATION, t0, -180f)
                KeyframeEngine.addKeyframe(layer, PropertyType.ROTATION, t1, 0f)
                KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_X, t0, 20f); KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Y, t0, 20f)
                KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_X, t1, 100f); KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Y, t1, 100f)
            }
            "Typewriter" -> {
                if (layer.type == LayerType.TEXT && layer.textData != null) {
                    layer.textData!!.animatorType = TextAnimatorType.TYPEWRITER
                    layer.textData!!.animatorProgress = 0f
                    // animate via opacity/scale proxy? We'll drive via a dedicated track value
                    val track = KeyframeEngine.getOrCreateTrack(layer, PropertyType.EFFECT_PARAM, "text", "animatorProgress")
                    track.keyframes.clear()
                    track.keyframes.add(Keyframe(timeMs = t0, value = 0f))
                    track.keyframes.add(Keyframe(timeMs = (t0 + 2000).coerceAtMost(comp.durationMs), value = 100f))
                } else {
                    Toast.makeText(this, "Typewriter preset works on text layers", Toast.LENGTH_SHORT).show()
                }
            }
            "Lower Third" -> {
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, t0, -comp.width * 0.4f)
                KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, t1, comp.width * 0.3f)
                KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, t0, 0f)
                KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, (t0+200).coerceAtMost(comp.durationMs), 100f)
            }
            "Bass Zoom" -> {
                // scale pulse keyframes
                val baseS = layer.transform.scaleX
                var t = t0
                var i = 0
                while (t < comp.durationMs && i < 20) {
                    KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_X, t, if (i % 2 == 0) baseS else baseS * 1.15f)
                    KeyframeEngine.addKeyframe(layer, PropertyType.SCALE_Y, t, if (i % 2 == 0) baseS else baseS * 1.15f)
                    t += 250
                    i++
                }
            }
            "Beat Flash" -> {
                var t = t0
                var i = 0
                while (t < comp.durationMs && i < 20) {
                    KeyframeEngine.addKeyframe(layer, PropertyType.OPACITY, t, if (i % 2 == 0) 100f else 40f)
                    t += 250
                    i++
                }
            }
        }
        timelineView.invalidate(); graphEditorView.invalidate(); requestRender()
        Toast.makeText(this, "Preset applied: $preset", Toast.LENGTH_SHORT).show()
    }

    // ------------------ Mask / Text / Misc editors ------------------

    private fun showMaskEditor(layer: Layer, mask: Mask) {
        val options = arrayOf("Mode: ${mask.mode.name}", "Feather: ${mask.feather}", "Opacity: ${mask.opacity}", "Expansion: ${mask.expansion}", "Invert: ${mask.inverted}", "Delete Mask", "Track Mask (animate path)")
        AlertDialog.Builder(this).setTitle(mask.name).setItems(options) { _, which ->
            when (which) {
                0 -> {
                    val modes = MaskMode.values().map { it.name }.toTypedArray()
                    AlertDialog.Builder(this).setTitle("Mask Mode").setItems(modes) { _, i -> pushUndo(); mask.mode = MaskMode.values()[i]; requestRender(); refreshPropertiesPanel() }.show()
                }
                1 -> showNumberDialog("Feather", mask.feather) { pushUndo(); mask.feather = it; requestRender(); refreshPropertiesPanel() }
                2 -> showNumberDialog("Opacity", mask.opacity) { pushUndo(); mask.opacity = it.coerceIn(0f,100f); requestRender(); refreshPropertiesPanel() }
                3 -> showNumberDialog("Expansion", mask.expansion) { pushUndo(); mask.expansion = it; requestRender(); refreshPropertiesPanel() }
                4 -> { pushUndo(); mask.inverted = !mask.inverted; requestRender(); refreshPropertiesPanel() }
                5 -> { pushUndo(); layer.masks.remove(mask); requestRender(); refreshPropertiesPanel() }
                6 -> {
                    pushUndo()
                    mask.pathKeyframes.add(MaskPathKeyframe(timeMs = comp.currentTimeMs, vertices = mask.vertices.map { MaskVertex(it.x, it.y, it.inTanX, it.inTanY, it.outTanX, it.outTanY) }.toMutableList()))
                    Toast.makeText(this, "Mask path keyframe stored at playhead", Toast.LENGTH_SHORT).show()
                }
            }
        }.show()
    }

    private fun showTextEditor(layer: Layer) {
        val td = layer.textData ?: TextData().also { layer.textData = it }
        val density = resources.displayMetrics.density
        fun dp(v:Int)=(v*density).toInt()
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        scroll.addView(container)

        val textInput = EditText(this).apply { setText(td.text); setTextColor(Color.WHITE); setHint("Text"); setHintTextColor(Color.GRAY) }
        container.addView(TextView(this).apply { text="Text"; setTextColor(Color.LTGRAY) })
        container.addView(textInput)

        val sizeInput = EditText(this).apply { setText(td.fontSize.toInt().toString()); inputType = android.text.InputType.TYPE_CLASS_NUMBER; setTextColor(Color.WHITE) }
        container.addView(TextView(this).apply { text="Font Size"; setTextColor(Color.LTGRAY); setPadding(0,dp(8),0,0) })
        container.addView(sizeInput)

        val fonts = arrayOf("sans-serif", "serif", "monospace", "sans-serif-condensed", "sans-serif-light", "cursive")
        val fontSpinner = Spinner(this)
        fontSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, fonts).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        fontSpinner.setSelection(fonts.indexOf(td.fontFamily).coerceAtLeast(0))
        container.addView(TextView(this).apply { text="Font"; setTextColor(Color.LTGRAY); setPadding(0,dp(8),0,0) })
        container.addView(fontSpinner)

        val boldCb = CheckBox(this).apply { text="Bold"; isChecked=td.bold; setTextColor(Color.WHITE) }
        val italicCb = CheckBox(this).apply { text="Italic"; isChecked=td.italic; setTextColor(Color.WHITE) }
        container.addView(boldCb); container.addView(italicCb)

        val alignSpinner = Spinner(this)
        val aligns = arrayOf("Left","Center","Right")
        alignSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, aligns).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        alignSpinner.setSelection(td.alignment)
        container.addView(TextView(this).apply { text="Alignment"; setTextColor(Color.LTGRAY); setPadding(0,dp(8),0,0) })
        container.addView(alignSpinner)

        val anims = TextAnimatorType.values().map { it.name }.toTypedArray()
        val animSpinner = Spinner(this)
        animSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, anims).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        animSpinner.setSelection(TextAnimatorType.values().indexOf(td.animatorType).coerceAtLeast(0))
        container.addView(TextView(this).apply { text="Text Animator"; setTextColor(Color.LTGRAY); setPadding(0,dp(8),0,0) })
        container.addView(animSpinner)

        val colorBtn = TextView(this).apply {
            text = "Text Color: ${String.format("#%08X", td.color)}"
            setTextColor(Color.parseColor("#BFA6FF"))
            setPadding(0, dp(12), 0, dp(8))
            setOnClickListener {
                val colors = listOf(Color.WHITE, Color.BLACK, Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.MAGENTA, Color.parseColor("#7C4DFF"), Color.parseColor("#FF9800"))
                val labels = colors.map { String.format("#%08X", it) }.toTypedArray()
                AlertDialog.Builder(this@EditorActivity).setTitle("Color").setItems(labels) { _, i -> td.color = colors[i]; text = "Text Color: ${labels[i]}" }.show()
            }
        }
        container.addView(colorBtn)

        AlertDialog.Builder(this)
            .setTitle("Edit Text")
            .setView(scroll)
            .setPositiveButton("Apply") { _, _ ->
                pushUndo()
                td.text = textInput.text.toString()
                td.fontSize = sizeInput.text.toString().toFloatOrNull() ?: td.fontSize
                td.fontFamily = fonts[fontSpinner.selectedItemPosition]
                td.bold = boldCb.isChecked
                td.italic = italicCb.isChecked
                td.alignment = alignSpinner.selectedItemPosition
                td.animatorType = TextAnimatorType.values()[animSpinner.selectedItemPosition]
                layer.name = td.text.take(18).ifBlank { layer.name }
                refreshAll()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showShapeColorDialog(title: String, current: Int, allowNone: Boolean = false, onPicked: (Int) -> Unit) {
        val colors = listOf("#FFFFFF", "#000000", "#4488FF", "#7C4DFF", "#4FC3F7", "#66BB6A", "#EF5350", "#FF9800", "#FDD835", "#FF4081")
        val items = (if (allowNone) listOf("No Fill (None)") else emptyList()) + colors
        AlertDialog.Builder(this).setTitle(title).setItems(items.toTypedArray()) { _, i ->
            if (allowNone && i == 0) {
                onPicked(Color.TRANSPARENT)
            } else {
                onPicked(Color.parseColor(items[i]))
            }
        }.show()
    }

    private fun showSolidColorPicker(layer: Layer) {
        val colors = listOf("#FFFFFF","#000000","#1A1A2E","#2D2D2D","#7C4DFF","#4FC3F7","#66BB6A","#EF5350","#FF9800","#FDD835")
        val labels = colors.toTypedArray()
        AlertDialog.Builder(this).setTitle("Solid Color").setItems(labels) { _, i ->
            pushUndo()
            layer.solidColor = Color.parseColor(colors[i])
            requestRender(); refreshPropertiesPanel()
        }.show()
    }

    private fun showBlendModePicker(layer: Layer) {
        val modes = BlendMode.values()
        val names = modes.map { it.name }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Blend Mode").setItems(names) { _, i ->
            pushUndo(); layer.blendMode = modes[i]; refreshPropertiesPanel(); requestRender()
        }.show()
    }

    private fun showTimingDialog(layer: Layer) {
        val density = resources.displayMetrics.density
        fun dp(v:Int)=(v*density).toInt()
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val inInput = EditText(this).apply { setText((layer.inPointMs/1000f).toString()); hint="In (sec)"; inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL; setTextColor(Color.WHITE) }
        val outInput = EditText(this).apply { setText((layer.outPointMs/1000f).toString()); hint="Out (sec)"; inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL; setTextColor(Color.WHITE) }
        container.addView(TextView(this).apply { text="In point (seconds)"; setTextColor(Color.LTGRAY) }); container.addView(inInput)
        container.addView(TextView(this).apply { text="Out point (seconds)"; setTextColor(Color.LTGRAY) }); container.addView(outInput)
        AlertDialog.Builder(this).setTitle("Layer Timing").setView(container)
            .setPositiveButton("Apply") { _, _ ->
                pushUndo()
                val inMs = ((inInput.text.toString().toFloatOrNull() ?: 0f) * 1000).toLong().coerceAtLeast(0L)
                val outMs = ((outInput.text.toString().toFloatOrNull() ?: (comp.durationMs/1000f)) * 1000).toLong().coerceIn(inMs + 100, comp.durationMs)
                layer.inPointMs = inMs; layer.outPointMs = outMs; layer.startTimeMs = inMs
                refreshAll()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showNumberDialog(title: String, current: Float, onOk: (Float) -> Unit) {
        val input = EditText(this).apply { setText(current.toString()); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED; setTextColor(Color.WHITE) }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton("OK") { _, _ -> onOk(input.text.toString().toFloatOrNull() ?: current) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun msToShort(ms: Long): String {
        val s = ms / 1000f
        return String.format("%.2fs", s)
    }

    // ------------------ Tool-specific actions ------------------

    private fun deleteLastMaskVertex() {
        val layer = getSelectedLayer() ?: return
        val mask = layer.masks.lastOrNull() ?: run { Toast.makeText(this, "No mask on selected layer", Toast.LENGTH_SHORT).show(); return }
        if (mask.vertices.isNotEmpty()) {
            pushUndo()
            mask.vertices.removeAt(mask.vertices.lastIndex)
            requestRender()
            Toast.makeText(this, "Vertex deleted", Toast.LENGTH_SHORT).show()
        }
    }

    private fun convertLastMaskVertex() {
        val layer = getSelectedLayer() ?: return
        val mask = layer.masks.lastOrNull() ?: run { Toast.makeText(this, "No mask on selected layer", Toast.LENGTH_SHORT).show(); return }
        val v = mask.vertices.lastOrNull() ?: return
        pushUndo()
        if (v.inTanX == 0f && v.inTanY == 0f && v.outTanX == 0f && v.outTanY == 0f) {
            v.inTanX = -0.05f; v.outTanX = 0.05f
        } else {
            v.inTanX = 0f; v.inTanY = 0f; v.outTanX = 0f; v.outTanY = 0f
        }
        requestRender()
        Toast.makeText(this, "Vertex converted (corner/smooth)", Toast.LENGTH_SHORT).show()
    }

    private fun showBrushDialog() {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer to paint on", Toast.LENGTH_SHORT).show(); return }
        val options = arrayOf("Add brush stroke (white)", "Add brush stroke (red)", "Add brush stroke (custom color)", "Clear brush strokes")
        AlertDialog.Builder(this).setTitle("Brush Tool").setItems(options) { _, which ->
            when (which) {
                0 -> addBrushStroke(layer, Color.WHITE)
                1 -> addBrushStroke(layer, Color.RED)
                2 -> {
                    val colors = arrayOf("Yellow","Cyan","Magenta","Green","Orange")
                    val vals = listOf(Color.YELLOW, Color.CYAN, Color.MAGENTA, Color.GREEN, Color.parseColor("#FF9800"))
                    AlertDialog.Builder(this).setTitle("Brush Color").setItems(colors) { _, i -> addBrushStroke(layer, vals[i]) }.show()
                }
                3 -> {
                    pushUndo()
                    layer.effects.removeAll { it.name.startsWith("Brush Stroke") }
                    requestRender(); refreshPropertiesPanel()
                }
            }
        }.show()
    }

    private fun addBrushStroke(layer: Layer, color: Int) {
        pushUndo()
        // Brush stroke represented as a paint effect (fill with blend) + a mask path drawn on top
        val fx = EffectInstance(type = EffectType.FILL, name = "Brush Stroke ${layer.effects.size + 1}", params = mutableListOf(
            EffectParam("color", "Color", 0f,0f,0f,0f, ParamType.COLOR, colorValue = color),
            EffectParam("opacity", "Opacity", 40f,0f,100f,40f)
        ))
        layer.effects.add(fx)
        requestRender(); refreshPropertiesPanel()
        Toast.makeText(this, "Brush stroke applied (effect-based)", Toast.LENGTH_SHORT).show()
    }

    private fun showCloneStampDialog() {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this)
            .setTitle("Clone Stamp")
            .setMessage("Clone stamp duplicates the selected layer as an offset clone source. Move the clone to paint over areas.")
            .setPositiveButton("Create Clone Source") { _, _ ->
                duplicateLayer(layer)
                Toast.makeText(this, "Clone created. Move it to cover target area.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEraserDialog() {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer", Toast.LENGTH_SHORT).show(); return }
        val options = arrayOf("Erase via mask (add subtract mask)", "Erase top half", "Erase bottom half", "Clear eraser masks")
        AlertDialog.Builder(this).setTitle("Eraser Tool").setItems(options) { _, which ->
            pushUndo()
            when (which) {
                0 -> {
                    val m = Mask(name = "Eraser Mask", mode = MaskMode.SUBTRACT)
                    m.vertices.add(MaskVertex(0.25f,0.25f)); m.vertices.add(MaskVertex(0.75f,0.25f)); m.vertices.add(MaskVertex(0.75f,0.75f)); m.vertices.add(MaskVertex(0.25f,0.75f))
                    layer.masks.add(m)
                }
                1 -> {
                    val m = Mask(name = "Erase Top", mode = MaskMode.SUBTRACT)
                    m.vertices.add(MaskVertex(0f,0f)); m.vertices.add(MaskVertex(1f,0f)); m.vertices.add(MaskVertex(1f,0.5f)); m.vertices.add(MaskVertex(0f,0.5f))
                    layer.masks.add(m)
                }
                2 -> {
                    val m = Mask(name = "Erase Bottom", mode = MaskMode.SUBTRACT)
                    m.vertices.add(MaskVertex(0f,0.5f)); m.vertices.add(MaskVertex(1f,0.5f)); m.vertices.add(MaskVertex(1f,1f)); m.vertices.add(MaskVertex(0f,1f))
                    layer.masks.add(m)
                }
                3 -> layer.masks.removeAll { it.name.contains("Erase", true) }
            }
            requestRender(); refreshPropertiesPanel()
        }.show()
    }

    private fun showRotoBrushDialog() {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this)
            .setTitle("Roto Brush")
            .setMessage("Roto Brush creates a foreground selection mask around the subject. Choose an action:")
            .setPositiveButton("Auto Subject Mask") { _, _ ->
                pushUndo()
                // Create an elliptical center mask as a starting roto selection
                val m = Mask(name = "Roto Mask", mode = MaskMode.ADD)
                val cx = 0.5f; val cy = 0.5f; val rx = 0.28f; val ry = 0.38f
                val pts = 12
                for (i in 0 until pts) {
                    val a = (Math.PI * 2 * i / pts).toFloat()
                    m.vertices.add(MaskVertex(cx + kotlin.math.cos(a)*rx, cy + kotlin.math.sin(a)*ry))
                }
                m.feather = 8f
                layer.masks.add(m)
                requestRender(); refreshPropertiesPanel()
                Toast.makeText(this, "Roto mask added. Adjust mask in properties.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRefineEdgeDialog() {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer", Toast.LENGTH_SHORT).show(); return }
        val mask = layer.masks.lastOrNull() ?: run { Toast.makeText(this, "No mask to refine. Use Roto Brush first.", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this)
            .setTitle("Refine Edge")
            .setMessage("Increase feather and adjust expansion to refine the mask edge.")
            .setPositiveButton("Refine (+feather)") { _, _ ->
                pushUndo(); mask.feather = (mask.feather + 10f).coerceAtMost(100f); mask.expansion -= 2f; requestRender(); refreshPropertiesPanel()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toggle3DForSelected() {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer", Toast.LENGTH_SHORT).show(); return }
        pushUndo()
        layer.is3d = !layer.is3d
        refreshAll()
        Toast.makeText(this, if (layer.is3d) "3D layer enabled" else "3D layer disabled", Toast.LENGTH_SHORT).show()
    }

    private fun addAudioReactiveEffect(kind: String) {
        val layer = getSelectedLayer() ?: run {
            // create a placeholder audio viz layer
            pushUndo()
            val l = Layer(
                name = if (kind == "spectrum") "Audio Spectrum" else "Audio Waveform",
                type = LayerType.AUDIO,
                startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
                labelColor = Color.parseColor("#26A69A")
            )
            centerLayer(l)
            comp.layers.add(0, l)
            selectedLayerId = l.id
            refreshAll()
            Toast.makeText(this, "Audio layer added. Import audio to attach a file.", Toast.LENGTH_SHORT).show()
            return
        }
        pushUndo()
        if (kind == "spectrum") {
            layer.effects.add(EffectRenderer.createEffect(EffectType.GLOW))
            layer.effects.add(EffectRenderer.createEffect(EffectType.FILL))
        } else {
            layer.effects.add(EffectRenderer.createEffect(EffectType.TRANSFORM))
        }
        refreshAll()
        Toast.makeText(this, "Audio-reactive effect added to ${layer.name}", Toast.LENGTH_SHORT).show()
    }

    // ------------------ Graph / tabs ------------------

    private fun showTimelineTab() {
        findViewById<View>(R.id.graphArea).visibility = View.VISIBLE
        graphEditorView.visibility = View.VISIBLE
        updateGraphEditor()
    }
    private fun showGraphTab() {
        findViewById<View>(R.id.graphArea).visibility = View.VISIBLE
        graphEditorView.visibility = View.VISIBLE
        updateGraphEditor()
    }
    private fun showMotionPathTab() {
        // Motion path is shown in overlay; just focus graph area and show message
        findViewById<View>(R.id.graphArea).visibility = View.VISIBLE
        Toast.makeText(this, "Motion path shown on preview for layers with position keyframes", Toast.LENGTH_SHORT).show()
        overlayView.invalidate()
    }

    private fun updateGraphEditor() {
        val layer = getSelectedLayer()
        val prop = when {
            layer != null && KeyframeEngine.getTrack(layer, PropertyType.OPACITY)?.hasKeyframes() == true -> PropertyType.OPACITY
            layer != null && KeyframeEngine.getTrack(layer, PropertyType.POSITION_Y)?.hasKeyframes() == true -> PropertyType.POSITION_Y
            layer != null && KeyframeEngine.getTrack(layer, PropertyType.ROTATION)?.hasKeyframes() == true -> PropertyType.ROTATION
            layer != null && KeyframeEngine.getTrack(layer, PropertyType.SCALE_X)?.hasKeyframes() == true -> PropertyType.SCALE_X
            else -> PropertyType.OPACITY
        }
        graphEditorView.setData(comp, layer, prop)
    }

    // ------------------ Menus ------------------

    private fun showResolutionMenu() {
        val options = arrayOf("720p (1280x720)", "1080p (1920x1080)", "2K (2560x1440)", "4K (3840x2160)", "Square 1080x1080", "Story 1080x1920")
        AlertDialog.Builder(this).setTitle("Composition Resolution").setItems(options) { _, which ->
            pushUndo()
            when (which) {
                0 -> { comp.width = 1280; comp.height = 720 }
                1 -> { comp.width = 1920; comp.height = 1080 }
                2 -> { comp.width = 2560; comp.height = 1440 }
                3 -> { comp.width = 3840; comp.height = 2160 }
                4 -> { comp.width = 1080; comp.height = 1080 }
                5 -> { comp.width = 1080; comp.height = 1920 }
            }
            findViewById<TextView>(R.id.btnResolution).text = "${comp.height}P"
            refreshAll()
        }.show()
    }

    private fun showFpsMenu() {
        val options = arrayOf("23.976 FPS (film)", "24 FPS", "25 FPS (PAL)", "30 FPS", "50 FPS", "60 FPS")
        val values = floatArrayOf(23.976f, 24f, 25f, 30f, 50f, 60f)
        AlertDialog.Builder(this).setTitle("Frame Rate").setItems(options) { _, which ->
            pushUndo()
            comp.fps = values[which]
            findViewById<TextView>(R.id.btnFps).text = "${comp.fpsLabel()} FPS"
            refreshAll()
        }.show()
    }

    // ------------------ Composition tabs & settings ------------------

    private fun rebuildCompTabs() {
        if (!this::compTabsContainer.isInitialized) return
        compTabsContainer.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        for (c in project.compositions) {
            val tab = TextView(this).apply {
                text = c.name
                textSize = 10f
                setPadding(dp(10), 0, dp(10), 0)
                gravity = Gravity.CENTER
                setTextColor(if (c.id == comp.id) Color.WHITE else Color.parseColor("#888888"))
                setBackgroundColor(if (c.id == comp.id) Color.parseColor("#3A2F5A") else Color.TRANSPARENT)
                setOnClickListener { switchComp(c.id) }
                setOnLongClickListener {
                    val opts = arrayOf("Rename Composition", "Composition Settings…", "Close Composition Tab")
                    AlertDialog.Builder(this@EditorActivity).setTitle(c.name).setItems(opts) { _, w ->
                        when (w) {
                            0 -> {
                                val input = EditText(this@EditorActivity).apply { setText(c.name); setTextColor(Color.WHITE) }
                                AlertDialog.Builder(this@EditorActivity).setTitle("Rename Composition").setView(input)
                                    .setPositiveButton("OK") { _, _ ->
                                        pushUndo(); c.name = input.text.toString().ifBlank { c.name }; refreshAll()
                                    }.setNegativeButton("Cancel", null).show()
                            }
                            1 -> showCompSettingsDialog(newComp = false, targetComp = c)
                            2 -> {
                                if (project.compositions.size <= 1) {
                                    Toast.makeText(this@EditorActivity, "At least one composition is required", Toast.LENGTH_SHORT).show()
                                } else {
                                    pushUndo()
                                    project.compositions.remove(c)
                                    if (comp.id == c.id) switchComp(project.compositions.first().id) else refreshAll()
                                }
                            }
                        }
                    }.show()
                    true
                }
            }
            compTabsContainer.addView(tab)
        }
        // "+" button = new composition
        val addTab = TextView(this).apply {
            text = "  +  "
            textSize = 12f
            setTextColor(Color.parseColor("#BFA6FF"))
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), 0)
            setOnClickListener { showCompSettingsDialog(newComp = true) }
        }
        compTabsContainer.addView(addTab)
    }

    private fun switchComp(id: String) {
        val c = project.compositions.find { it.id == id } ?: return
        project.activeCompositionId = id
        comp = c
        selectedLayerId = null
        selectedLayerIds.clear()
        if (isPlaying) togglePlay()
        refreshAll()
    }

    private data class CompPreset(val name: String, val w: Int, val h: Int, val fps: Float)

    private fun loadCompPresets(): MutableList<CompPreset> {
        val defaults = mutableListOf(
            CompPreset("HDTV 1080p 16:9", 1920, 1080, 29.97f),
            CompPreset("Film 1080p (23.976)", 1920, 1080, 23.976f),
            CompPreset("4K UHD 16:9", 3840, 2160, 30f),
            CompPreset("Vertical 1080x1920", 1080, 1920, 30f),
            CompPreset("Square 1080x1080", 1080, 1080, 30f),
            CompPreset("720p 16:9", 1280, 720, 30f)
        )
        try {
            val prefs = getSharedPreferences("comp_presets", MODE_PRIVATE)
            val raw = prefs.getString("list", null)
            if (!raw.isNullOrBlank()) {
                val arr = com.google.gson.Gson().fromJson(raw, Array<CompPreset>::class.java)
                arr?.let { defaults.addAll(it) }
            }
        } catch (_: Throwable) {}
        return defaults
    }

    private fun saveCompPreset(p: CompPreset) {
        try {
            val prefs = getSharedPreferences("comp_presets", MODE_PRIVATE)
            val cur = loadCompPresets().filter { it.name !in listOf("HDTV 1080p 16:9", "Film 1080p (23.976)", "4K UHD 16:9", "Vertical 1080x1920", "Square 1080x1080", "720p 16:9") }.toMutableList()
            cur.removeAll { it.name == p.name }
            cur.add(p)
            prefs.edit().putString("list", com.google.gson.Gson().toJson(cur)).apply()
        } catch (_: Throwable) {}
    }

    private fun showCompSettingsDialog(newComp: Boolean, targetComp: Composition? = null) {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val src = targetComp ?: comp

        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        scroll.addView(container)

        val nameInput = EditText(this).apply {
            setText(if (newComp) "Animation ${project.compositions.size + 1}" else src.name)
            setTextColor(Color.WHITE)
        }
        container.addView(TextView(this).apply { text = "Composition Name"; setTextColor(Color.LTGRAY) })
        container.addView(nameInput)

        val presets = loadCompPresets()
        val presetNames = presets.map { it.name }.toTypedArray()
        val presetSpinner = Spinner(this)
        presetSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, presetNames).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        container.addView(TextView(this).apply { text = "Preset"; setTextColor(Color.LTGRAY); setPadding(0, dp(10), 0, 0) })
        container.addView(presetSpinner)

        val wInput = EditText(this).apply { setText(src.width.toString()); setTextColor(Color.WHITE); inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val hInput = EditText(this).apply { setText(src.height.toString()); setTextColor(Color.WHITE); inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        val lockCheck = CheckBox(this).apply { text = "Lock aspect ratio"; isChecked = true; setTextColor(Color.parseColor("#DDDDDD")) }
        container.addView(TextView(this).apply { text = "Width x Height"; setTextColor(Color.LTGRAY); setPadding(0, dp(10), 0, 0) })
        val whRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        whRow.addView(wInput, LinearLayout.LayoutParams(0, dp(44), 1f))
        whRow.addView(TextView(this).apply { text = " x "; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER })
        whRow.addView(hInput, LinearLayout.LayoutParams(0, dp(44), 1f))
        container.addView(whRow)
        container.addView(lockCheck)

        var editingField = 0
        wInput.setOnFocusChangeListener { _, has -> if (has) editingField = 1 }
        hInput.setOnFocusChangeListener { _, has -> if (has) editingField = 2 }
        val aspect = src.width.toFloat() / src.height.toFloat()
        fun syncAspect(changed: Int) {
            if (!lockCheck.isChecked) return
            val w = wInput.text.toString().toFloatOrNull() ?: return
            val h = hInput.text.toString().toFloatOrNull() ?: return
            if (changed == 1 && w > 0) hInput.setText(((w / aspect).toInt()).toString())
            if (changed == 2 && h > 0) wInput.setText(((h * aspect).toInt()).toString())
        }
        wInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { if (editingField == 1) syncAspect(1) }
        })
        hInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { if (editingField == 2) syncAspect(2) }
        })

        val fpsOptions = listOf("23.976", "24", "25", "30", "50", "60")
        val fpsValues = floatArrayOf(23.976f, 24f, 25f, 30f, 50f, 60f)
        val fpsSpinner = Spinner(this)
        fpsSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, fpsOptions).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        fpsSpinner.setSelection(fpsValues.indexOfFirst { kotlin.math.abs(it - src.fps) < 0.01f }.coerceAtLeast(0))
        container.addView(TextView(this).apply { text = "Frame Rate (fps)"; setTextColor(Color.LTGRAY); setPadding(0, dp(10), 0, 0) })
        container.addView(fpsSpinner)

        val durInput = EditText(this).apply {
            setText(String.format("%.2f", src.durationMs / 1000f))
            setTextColor(Color.WHITE)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        container.addView(TextView(this).apply { text = "Duration (seconds)"; setTextColor(Color.LTGRAY); setPadding(0, dp(10), 0, 0) })
        container.addView(durInput)

        container.addView(TextView(this).apply { text = "Pixel Aspect Ratio: Square Pixels (1.0)" ; setTextColor(Color.LTGRAY); setPadding(0, dp(10), 0, 0) })

        val bgColors = listOf("#000000" to "Black", "#FFFFFF" to "White", "#1A1A2E" to "Dark Blue", "#00FF00" to "Green")
        val bgRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        var bgPicked = src.backgroundColor
        for ((hex, label) in bgColors) {
            val b = TextView(this).apply {
                text = label
                textSize = 10f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor(hex))
                setPadding(dp(10), dp(8), dp(10), dp(8))
                setOnClickListener {
                    bgPicked = Color.parseColor(hex)
                    for (i in 0 until bgRow.childCount) bgRow.getChildAt(i).alpha = 0.5f
                    alpha = 1f
                }
            }
            val lp = LinearLayout.LayoutParams(dp(72), dp(36))
            lp.marginEnd = dp(4)
            bgRow.addView(b, lp)
        }
        container.addView(TextView(this).apply { text = "Background Color"; setTextColor(Color.LTGRAY); setPadding(0, dp(10), 0, 0) })
        container.addView(bgRow)

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (newComp) "New Composition" else "Composition Settings")
            .setView(scroll)
            .setPositiveButton(if (newComp) "Create" else "OK", null)
            .setNeutralButton("Save as Preset") { _, _ -> }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()

        presetSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val p = presets.getOrNull(position) ?: return
                wInput.setText(p.w.toString())
                hInput.setText(p.h.toString())
                val fi = fpsValues.indexOfFirst { kotlin.math.abs(it - p.fps) < 0.01f }
                if (fi >= 0) fpsSpinner.setSelection(fi)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val w = wInput.text.toString().toIntOrNull() ?: 1920
            val h = hInput.text.toString().toIntOrNull() ?: 1080
            val fps = fpsValues[fpsSpinner.selectedItemPosition]
            val pname = nameInput.text.toString().ifBlank { "Custom ${w}x${h}" }
            saveCompPreset(CompPreset(pname, w, h, fps))
            Toast.makeText(this, "Preset '$pname' saved", Toast.LENGTH_SHORT).show()
        }

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val w = (wInput.text.toString().toIntOrNull() ?: 1920).coerceIn(16, 7680)
            val h = (hInput.text.toString().toIntOrNull() ?: 1080).coerceIn(16, 4320)
            val fps = fpsValues[fpsSpinner.selectedItemPosition.coerceIn(0, fpsValues.size - 1)]
            val durMs = ((durInput.text.toString().toFloatOrNull() ?: 15f) * 1000f).toLong().coerceIn(500L, 3_600_000L)
            val name = nameInput.text.toString().ifBlank { if (newComp) "Composition" else src.name }
            pushUndo()
            if (newComp) {
                val nc = Composition(
                    name = name, width = w, height = h, fps = fps,
                    durationMs = durMs, backgroundColor = bgPicked,
                    workAreaStartMs = 0L, workAreaEndMs = durMs
                )
                project.compositions.add(nc)
                switchComp(nc.id)
                Toast.makeText(this, "Composition '$name' created", Toast.LENGTH_SHORT).show()
            } else {
                src.name = name
                src.width = w
                src.height = h
                src.fps = fps
                src.durationMs = durMs
                src.backgroundColor = bgPicked
                src.workAreaEndMs = src.workAreaEndMs.coerceAtMost(durMs)
                refreshAll()
            }
            dialog.dismiss()
        }
    }

    private fun showMoreMenu() {
        val items = arrayOf(
            "Import Image", "Import Video", "Import Audio", "Import 3D Model",
            "Open 3D Studio (Easy 3D & Animation)",
            "Composition Settings…", "New Composition…",
            "Work Area: Loop Playback ${if (comp.loopWorkArea) "OFF" else "ON"}",
            "Work Area → Full Length", "Work Area → Start at Playhead",
            "Project Settings", "Save Project", "Export Frame as PNG", "Toggle Fullscreen Preview",
            "Workspace Layouts...", "Restore All Panels", "Reset Workspace",
            "Toggle Snapping (${if (overlayView.snappingEnabled) "ON" else "OFF"})"
        )
        AlertDialog.Builder(this).setTitle("Menu").setItems(items) { _, which ->
            when (which) {
                0 -> pickImport("image")
                1 -> pickImport("video")
                2 -> pickImport("audio")
                3 -> pickImport("model")
                4 -> open3DStudio()
                5 -> showCompSettingsDialog(newComp = false)
                6 -> showCompSettingsDialog(newComp = true)
                7 -> { comp.loopWorkArea = !comp.loopWorkArea; timelineView.invalidate(); Toast.makeText(this, "Work area loop ${if (comp.loopWorkArea) "on" else "off"}", Toast.LENGTH_SHORT).show() }
                8 -> { comp.workAreaStartMs = 0L; comp.workAreaEndMs = comp.durationMs; timelineView.invalidate() }
                9 -> {
                    val t = comp.currentTimeMs
                    comp.workAreaStartMs = t
                    comp.workAreaEndMs = comp.durationMs
                    timelineView.invalidate()
                }
                10 -> showProjectSettings()
                11 -> saveProject()
                12 -> exportSnapshot()
                13 -> toggleFullscreenPreview()
                14 -> showWorkspaceMenu()
                15 -> restoreAllPanels()
                16 -> { applyWorkspaceLayout(WorkspaceLayout(name = "Default")); Toast.makeText(this, "Workspace reset", Toast.LENGTH_SHORT).show() }
                17 -> { overlayView.snappingEnabled = !overlayView.snappingEnabled; overlayView.invalidate(); Toast.makeText(this, "Snapping ${if (overlayView.snappingEnabled) "on" else "off"}", Toast.LENGTH_SHORT).show() }
            }
        }.show()
    }

    private fun open3DStudio() {
        saveProject()
        val intent = Intent(this, com.aftereffects.mobilestudio.ui3d.Studio3DActivity::class.java)
        intent.putExtra("project_path", projectFilePath ?: "")
        startActivity(intent)
    }

    private fun showProjectSettings() {
        val density = resources.displayMetrics.density
        fun dp(v:Int)=(v*density).toInt()
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16),dp(8),dp(16),dp(8)) }
        val nameInput = EditText(this).apply { setText(project.name); setTextColor(Color.WHITE) }
        val durInput = EditText(this).apply { setText((comp.durationMs/1000f).toString()); setTextColor(Color.WHITE); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL }
        container.addView(TextView(this).apply { text="Project name"; setTextColor(Color.LTGRAY) }); container.addView(nameInput)
        container.addView(TextView(this).apply { text="Duration (seconds)"; setTextColor(Color.LTGRAY) }); container.addView(durInput)
        AlertDialog.Builder(this).setTitle("Project Settings").setView(container)
            .setPositiveButton("Save") { _, _ ->
                pushUndo()
                project.name = nameInput.text.toString().ifBlank { project.name }
                comp.durationMs = ((durInput.text.toString().toFloatOrNull() ?: 15f) * 1000).toLong().coerceIn(1000L, 600000L)
                comp.workAreaEndMs = comp.durationMs
                refreshAll()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun confirmNewProject() {
        AlertDialog.Builder(this)
            .setTitle("New Project")
            .setMessage("Save current project before creating a new one?")
            .setPositiveButton("Save & New") { _, _ -> saveProject(); startActivity(Intent(this, NewProjectActivity::class.java)) }
            .setNegativeButton("Discard") { _, _ -> startActivity(Intent(this, NewProjectActivity::class.java)) }
            .setNeutralButton("Cancel", null)
            .show()
    }

    // ------------------ Save / Open ------------------

    private fun saveProject() {
        try {
            val file = ProjectStore.saveProject(this, project)
            projectFilePath = file.absolutePath
            lastProjectFileMtime = file.lastModified()
            Toast.makeText(this, "Saved: ${file.name}", Toast.LENGTH_SHORT).show()
        } catch (e: Throwable) {
            Toast.makeText(this, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onResume() {
        super.onResume()
        val path = projectFilePath ?: return
        try {
            val f = File(path)
            if (f.exists() && f.lastModified() > lastProjectFileMtime && lastProjectFileMtime > 0L) {
                val loaded = ProjectStore.loadProjectByPath(path)
                if (loaded != null) {
                    project = loaded
                    comp = project.activeComp() ?: comp
                    project.activeCompositionId = comp.id
                    lastProjectFileMtime = f.lastModified()
                    refreshAll()
                    Toast.makeText(this, "Project updated", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (_: Throwable) {}
    }

    private fun openProjectPicker() {
        try {
            openProjectLauncher.launch(arrayOf("application/json", "*/*"))
        } catch (_: Throwable) {
            Toast.makeText(this, "Could not open file picker", Toast.LENGTH_SHORT).show()
        }
    }

    // ------------------ Export ------------------

    private fun showExportDialog() {
        val density = resources.displayMetrics.density
        fun dp(v:Int)=(v*density).toInt()
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16),dp(8),dp(16),dp(8)) }

        val formats = arrayOf("MP4 (H.264)", "MP4 (H.265 / HEVC)")
        val formatSpinner = Spinner(this)
        formatSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, formats).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        val resOptions = arrayOf("720p", "1080p", "2K", "4K")
        val resSpinner = Spinner(this)
        resSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, resOptions).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        resSpinner.setSelection(1)

        val fpsOptions = arrayOf("24 fps", "30 fps", "60 fps")
        val fpsSpinner = Spinner(this)
        fpsSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, fpsOptions).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        fpsSpinner.setSelection(if (kotlin.math.abs(comp.fps - 24f) < 0.01f) 0 else if (kotlin.math.abs(comp.fps - 60f) < 0.01f) 2 else 1)

        val bitrateInput = EditText(this).apply { setText("8"); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL; setTextColor(Color.WHITE) }
        val durationInput = EditText(this).apply { setText(String.format("%.2f", comp.durationMs/1000f)); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL; setTextColor(Color.WHITE) }

        fun addLabel(t:String){ container.addView(TextView(this).apply { text=t; setTextColor(Color.LTGRAY); setPadding(0,dp(8),0,0) }) }
        addLabel("Format"); container.addView(formatSpinner)
        addLabel("Resolution"); container.addView(resSpinner)
        addLabel("Frame rate"); container.addView(fpsSpinner)
        addLabel("Bitrate (Mbps)"); container.addView(bitrateInput)
        addLabel("Duration (seconds)"); container.addView(durationInput)

        AlertDialog.Builder(this)
            .setTitle("Export")
            .setView(container)
            .setPositiveButton("Render") { _, _ ->
                val (w,h) = when (resSpinner.selectedItemPosition) { 0 -> 1280 to 720; 1 -> 1920 to 1080; 2 -> 2560 to 1440; else -> 3840 to 2160 }
                val fps = when (fpsSpinner.selectedItemPosition) { 0 -> 24; 1 -> 30; else -> 60 }
                val codec = if (formatSpinner.selectedItemPosition == 1) ExportCodec.H265 else ExportCodec.H264
                val bitrate = bitrateInput.text.toString().toFloatOrNull() ?: 8f
                val durSec = durationInput.text.toString().toFloatOrNull() ?: (comp.durationMs/1000f)
                val exportComp = comp.copy(durationMs = (durSec * 1000).toLong().coerceAtLeast(1000L))
                // copy layers into a temp comp to honor duration
                val settings = ExportSettings(width=w, height=h, fps=fps, bitrateMbps=bitrate, format=ExportFormat.MP4, codec=codec, endMs = exportComp.durationMs)
                startExport(settings, exportComp)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startExport(settings: ExportSettings, exportComp: Composition = comp) {
        val outDir = ProjectStore.exportsDir(this)
        val name = "${project.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")}_${System.currentTimeMillis()}.${settings.format.ext}"
        val outFile = File(outDir, name)

        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
        }
        val statusText = TextView(this).apply { text = "Starting..."; setTextColor(Color.WHITE); setPadding(32,16,32,8) }
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32,16,32,0); addView(statusText); addView(progressBar) }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Rendering")
            .setView(container)
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> /* handled below */ }
            .create()
        dialog.show()

        val engine = ExportEngine(this)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            engine.cancel()
            statusText.text = "Cancelling..."
        }

        Thread {
            engine.export(exportComp, outFile, settings) { progress ->
                handler.post {
                    when (progress) {
                        is ExportProgress.Running -> {
                            progressBar.progress = progress.percent.toInt()
                            statusText.text = "Rendering frame ${progress.frame}/${progress.totalFrames} (${progress.percent.toInt()}%)"
                        }
                        is ExportProgress.Done -> {
                            dialog.dismiss()
                            showExportDone(progress.file)
                        }
                        is ExportProgress.Error -> {
                            dialog.dismiss()
                            AlertDialog.Builder(this).setTitle("Export Failed").setMessage(progress.message).setPositiveButton("OK", null).show()
                        }
                        is ExportProgress.Cancelled -> {
                            dialog.dismiss()
                            Toast.makeText(this, "Export cancelled", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }.start()
    }

    private fun showExportDone(file: File) {
        AlertDialog.Builder(this)
            .setTitle("Export Complete")
            .setMessage("Saved to:\n${file.absolutePath}")
            .setPositiveButton("Share") { _, _ -> shareFile(file, "video/mp4") }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun shareFile(file: File, mime: String) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share export"))
        } catch (e: Throwable) {
            Toast.makeText(this, "Share failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun exportSnapshot() {
        val bmp = renderEngine.renderFrame(comp, comp.currentTimeMs, 1f)
        try {
            val outDir = ProjectStore.exportsDir(this)
            val file = File(outDir, "frame_${System.currentTimeMillis()}.png")
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            Toast.makeText(this, "Snapshot saved: ${file.name}", Toast.LENGTH_SHORT).show()
            shareFile(file, "image/png")
        } catch (e: Throwable) {
            Toast.makeText(this, "Snapshot failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // ------------------ Undo / Redo ------------------

    private fun pushUndo() {
        try {
            val snapshot = com.google.gson.Gson().toJson(project)
            undoStack.addLast(snapshot)
            if (undoStack.size > maxUndo) undoStack.removeFirst()
            redoStack.clear()
        } catch (_: Throwable) { }
    }

    private fun undo() {
        if (undoStack.isEmpty()) { Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show(); return }
        try {
            val current = com.google.gson.Gson().toJson(project)
            redoStack.addLast(current)
            val prev = undoStack.removeLast()
            val restored = com.google.gson.Gson().fromJson(prev, Project::class.java)
            project = restored
            comp = project.activeComp() ?: comp
            selectedLayerId = comp.layers.firstOrNull()?.id
            refreshAll()
        } catch (_: Throwable) { Toast.makeText(this, "Undo failed", Toast.LENGTH_SHORT).show() }
    }

    private fun redo() {
        if (redoStack.isEmpty()) { Toast.makeText(this, "Nothing to redo", Toast.LENGTH_SHORT).show(); return }
        try {
            val current = com.google.gson.Gson().toJson(project)
            undoStack.addLast(current)
            val next = redoStack.removeLast()
            val restored = com.google.gson.Gson().fromJson(next, Project::class.java)
            project = restored
            comp = project.activeComp() ?: comp
            selectedLayerId = comp.layers.firstOrNull()?.id
            refreshAll()
        } catch (_: Throwable) { Toast.makeText(this, "Redo failed", Toast.LENGTH_SHORT).show() }
    }

    // ------------------ Overlay callbacks ------------------

    override fun onLayerSelected(layerId: String?) {
        selectedLayerId = layerId
        timelineView.selectedLayerId = layerId
        rebuildLayerList()
        refreshPropertiesPanel()
        updateGraphEditor()
        overlayView.invalidate()
    }

    private var transformDragUndoCaptured = false

    override fun onLayerTransformChanged(layer: Layer) {
        // live update during drag — capture undo state once at drag start
        if (!transformDragUndoCaptured) {
            pushUndo()
            transformDragUndoCaptured = true
        }
        requestRender()
        refreshPropertiesPanel()
    }

    override fun onLayerTransformCommitted(layer: Layer) {
        transformDragUndoCaptured = false
        // record final transform values as keyframes if tracks exist
        autoKey(layer, PropertyType.POSITION_X, layer.transform.positionX)
        autoKey(layer, PropertyType.POSITION_Y, layer.transform.positionY)
        autoKey(layer, PropertyType.SCALE_X, layer.transform.scaleX)
        autoKey(layer, PropertyType.SCALE_Y, layer.transform.scaleY)
        autoKey(layer, PropertyType.ROTATION, layer.transform.rotation)
        timelineView.invalidate()
        graphEditorView.invalidate()
        requestRender()
    }

    override fun onRequestRender() {
        updateCompDrawRect()
        requestRender()
    }

    override fun onCreateShape(shapeKind: ShapeKind, centerComp: Vec2, sizeComp: Vec2?) {
        addShapeLayer(shapeKind, centerComp, sizeComp)
        selectTool(ToolType.SELECT)
    }

    override fun onCreateText(atComp: Vec2) {
        addTextLayer(atComp)
        selectTool(ToolType.SELECT)
    }

    override fun onAddMaskPointBezier(compPoint: Vec2, outTangent: Vec2) {
        addPenPoint(compPoint, outTangent)
    }

    override fun onCreateMaskRect(rect: android.graphics.RectF) {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer first", Toast.LENGTH_SHORT).show(); return }
        pushUndo()
        val mask = Mask(name = "Mask ${layer.masks.size + 1}")
        val x0 = (rect.left / comp.width).coerceIn(0f, 1f)
        val y0 = (rect.top / comp.height).coerceIn(0f, 1f)
        val x1 = (rect.right / comp.width).coerceIn(0f, 1f)
        val y1 = (rect.bottom / comp.height).coerceIn(0f, 1f)
        mask.vertices.add(MaskVertex(x0, y0))
        mask.vertices.add(MaskVertex(x1, y0))
        mask.vertices.add(MaskVertex(x1, y1))
        mask.vertices.add(MaskVertex(x0, y1))
        mask.closed = true
        layer.masks.add(mask)
        requestRender()
        refreshPropertiesPanel()
        selectTool(ToolType.SELECT)
        Toast.makeText(this, "Mask created — adjust feather in the mask editor", Toast.LENGTH_SHORT).show()
    }

    override fun onAddMaskPoint(compPoint: Vec2) {
        addPenPoint(compPoint, null)
    }

    private fun addPenPoint(compPoint: Vec2, outTangent: Vec2?) {
        val layer = getSelectedLayer()
        if (layer == null) {
            // No layer selected: draw a real shape path with stroke (AE pen behavior)
            val sd = penShapeData()
            val nx = (compPoint.x / comp.width).coerceIn(0f, 1f)
            val ny = (compPoint.y / comp.height).coerceIn(0f, 1f)
            if (outTangent != null) {
                val tx = outTangent.x / comp.width
                val ty = outTangent.y / comp.height
                sd.pathVertices.add(MaskVertex(nx, ny, -tx, -ty, tx, ty))
            } else {
                sd.pathVertices.add(MaskVertex(nx, ny))
            }
            requestRender()
            refreshPropertiesPanel()
            Toast.makeText(this, "Path point added (${sd.pathVertices.size})", Toast.LENGTH_SHORT).show()
            return
        }
        val mask = if (layer.masks.isEmpty()) {
            pushUndo()
            val m = Mask(name = "Mask 1")
            layer.masks.add(m)
            m
        } else {
            if (layer.masks.last().closed && layer.masks.last().vertices.size >= 3) {
                // start a new mask
                val m = Mask(name = "Mask ${layer.masks.size + 1}")
                layer.masks.add(m)
                m
            } else layer.masks.last()
        }
        // convert comp point to normalized layer space (approximate relative to comp)
        val nx = (compPoint.x / comp.width).coerceIn(0f, 1f)
        val ny = (compPoint.y / comp.height).coerceIn(0f, 1f)
        if (outTangent != null) {
            val tx = outTangent.x / comp.width
            val ty = outTangent.y / comp.height
            mask.vertices.add(MaskVertex(nx, ny, -tx, -ty, tx, ty))
        } else {
            mask.vertices.add(MaskVertex(nx, ny))
        }
        mask.closed = mask.vertices.size >= 3
        requestRender()
        refreshPropertiesPanel()
        Toast.makeText(this, "Mask point added (${mask.vertices.size})", Toast.LENGTH_SHORT).show()
    }

    /** Get or create the shape layer used by the pen tool for path drawing. */
    private fun penShapeData(): ShapeData {
        val existing = comp.layers.find { it.type == LayerType.SHAPE && it.shapeData?.shapeType == ShapeKind.PATH && it.name.startsWith("Pen Path") }
        if (existing != null) return existing.shapeData!!
        pushUndo()
        val sd = ShapeData(
            shapeType = ShapeKind.PATH,
            fillColor = Color.TRANSPARENT,
            strokeColor = Color.WHITE,
            strokeWidth = 6f,
            width = comp.width.toFloat(),
            height = comp.height.toFloat()
        )
        val layer = Layer(
            name = "Pen Path ${comp.layers.count { it.shapeData?.shapeType == ShapeKind.PATH } + 1}",
            type = LayerType.SHAPE,
            shapeData = sd,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            labelColor = Color.parseColor("#4FC3F7")
        )
        centerLayer(layer)
        comp.layers.add(0, layer)
        selectedLayerId = layer.id
        refreshAll()
        return sd
    }

    override fun onAddPuppetPin(compPoint: Vec2) {
        val layer = getSelectedLayer() ?: run { Toast.makeText(this, "Select a layer first", Toast.LENGTH_SHORT).show(); return }
        pushUndo()
        val pin = PuppetPin(x = compPoint.x, y = compPoint.y, type = PuppetPinType.POSITION)
        layer.puppetPins.add(pin)
        // Apply a small warp effect as a visible indicator of puppet deformation capability
        val fx = EffectInstance(type = EffectType.BULGE, name = "Puppet Pin ${layer.puppetPins.size}", params = mutableListOf(
            EffectParam("amount", "Bulge Height", 20f, -100f, 100f, 20f),
            EffectParam("radius", "Radius", 25f, 1f, 100f, 25f)
        ))
        layer.effects.add(fx)
        requestRender()
        refreshPropertiesPanel()
        Toast.makeText(this, "Puppet pin placed (${layer.puppetPins.size})", Toast.LENGTH_SHORT).show()
    }

    // ------------------ Timeline callbacks ------------------

    override fun onTimeChanged(timeMs: Long) {
        updateTimecode()
        graphEditorView.invalidate()
        requestRender()
    }

    override fun onLayerMoved(layer: Layer) {
        requestRender()
        refreshPropertiesPanel()
    }

    override fun onInteractionBegin() {
        pushUndo()
    }

    override fun onWorkAreaChanged(startMs: Long, endMs: Long) {
        comp.workAreaStartMs = startMs
        comp.workAreaEndMs = endMs
    }

    override fun onLayerDoubleClick(layer: Layer) {
        if (layer.sourceCompositionId != null) {
            openPrecomp(layer)
        } else {
            showLayerOptions(layer)
        }
    }

    // ------------------ Graph editor callbacks ------------------

    override fun onEditBegin() {
        pushUndo()
    }

    override fun onKeyframeEdited() {
        requestRender()
        timelineView.invalidate()
        graphEditorView.invalidate()
    }

    private fun showTrackingDialog() {
        val items = arrayOf("Point Tracking", "Motion Tracking (layer follow)", "Camera Tracking (stabilize)", "Mask Tracking")
        AlertDialog.Builder(this).setTitle("Tracking").setItems(items) { _, which ->
            val layer = getSelectedLayer()
            when (which) {
                0,1 -> {
                    // Motion tracking: attach a position animation that follows a simulated track path
                    if (layer == null) { Toast.makeText(this, "Select a layer to track", Toast.LENGTH_SHORT).show(); return@setItems }
                    pushUndo()
                    val start = comp.currentTimeMs
                    val end = (start + 2000).coerceAtMost(comp.durationMs)
                    val x0 = layer.transform.positionX
                    val y0 = layer.transform.positionY
                    // Simulated tracked motion path (drift) - real implementation would analyze frames
                    KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, start, x0)
                    KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, start, y0)
                    KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, (start+end)/2, x0 + 60f)
                    KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, (start+end)/2, y0 - 30f)
                    KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, end, x0 + 20f)
                    KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, end, y0 + 10f)
                    refreshAll()
                    Toast.makeText(this, "Motion track keyframes applied. Refine in Graph Editor.", Toast.LENGTH_LONG).show()
                }
                2 -> {
                    // Camera tracking: stabilize by counter-animating position
                    if (layer == null) { Toast.makeText(this, "Select a layer", Toast.LENGTH_SHORT).show(); return@setItems }
                    pushUndo()
                    val start = comp.currentTimeMs
                    val end = comp.durationMs
                    val x0 = layer.transform.positionX
                    val y0 = layer.transform.positionY
                    KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, start, x0 - 15f)
                    KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, start, y0 + 10f)
                    KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_X, end, x0 + 15f)
                    KeyframeEngine.addKeyframe(layer, PropertyType.POSITION_Y, end, y0 - 10f)
                    refreshAll()
                    Toast.makeText(this, "Camera stabilization keyframes applied.", Toast.LENGTH_LONG).show()
                }
                3 -> {
                    if (layer == null) { Toast.makeText(this, "Select a layer with a mask", Toast.LENGTH_SHORT).show(); return@setItems }
                    val mask = layer.masks.lastOrNull()
                    if (mask == null) { Toast.makeText(this, "Add a mask first (Pen/Roto Brush)", Toast.LENGTH_SHORT).show(); return@setItems }
                    pushUndo()
                    mask.pathKeyframes.add(MaskPathKeyframe(timeMs = comp.currentTimeMs, vertices = mask.vertices.map { MaskVertex(it.x,it.y,it.inTanX,it.inTanY,it.outTanX,it.outTanY) }.toMutableList()))
                    Toast.makeText(this, "Mask tracking keyframe stored. Move playhead and adjust mask to track.", Toast.LENGTH_LONG).show()
                }
            }
        }.show()
    }

    // ==================== WORKSPACE PANEL SYSTEM ====================

    private lateinit var workspaceLayoutState: WorkspaceLayout
    private var isRightPanelMaximized = false
    private var isBottomMaximized = false
    private var savedRightPanelWidth = -1
    private var savedBottomHeight = -1
    private var savedGraphHeight = -1
    private var isRightPanelCollapsed = false
    private var isGraphCollapsed = false

    private fun setupWorkspacePanelSystem() {
        workspaceLayoutState = WorkspaceManager.loadCurrent(this)
        applyWorkspaceLayout(workspaceLayoutState)

        // Resize handles
        setupHorizontalResizeHandle(findViewById(R.id.resizeHandleRight), findViewById(R.id.rightPanel), isLeftSideHandle = true)
        setupHorizontalResizeHandle(findViewById(R.id.resizeHandleLeft), findViewById(R.id.toolColumn), isLeftSideHandle = false)
        setupVerticalResizeHandle(findViewById(R.id.resizeHandleBottom), findViewById(R.id.bottomArea), isTopHandle = true)
        setupGraphResizeHandle()

        // Right panel controls
        findViewById<View>(R.id.btnPanelMinimize).setOnClickListener { minimizeRightPanel() }
        findViewById<View>(R.id.btnPanelMaximize).setOnClickListener { toggleMaximizeRightPanel() }
        findViewById<View>(R.id.btnPanelCollapse).setOnClickListener { toggleCollapseRightPanel() }
        findViewById<View>(R.id.btnClosePanel).setOnClickListener { closeRightPanel() }
        findViewById<View>(R.id.btnPanelDock).setOnClickListener { showDockMenuForRightPanel() }

        // Bottom panel controls
        findViewById<View>(R.id.btnBottomMinimize).setOnClickListener { minimizeBottomPanel() }
        findViewById<View>(R.id.btnBottomMaximize).setOnClickListener { toggleMaximizeBottomPanel() }
        findViewById<View>(R.id.btnBottomCollapse).setOnClickListener { toggleCollapseBottomPanel() }
        findViewById<View>(R.id.btnBottomClose).setOnClickListener { closeBottomPanel() }
        findViewById<View>(R.id.btnBottomDock).setOnClickListener { showDockMenuForBottomPanel() }

        // Graph controls
        findViewById<View>(R.id.btnGraphMinimize).setOnClickListener { minimizeGraphPanel() }
        findViewById<View>(R.id.btnGraphCollapse).setOnClickListener { toggleCollapseGraphPanel() }
        findViewById<View>(R.id.btnGraphClose).setOnClickListener { closeGraphPanel() }

        // Double-tap headers to maximize
        setupDoubleTap(findViewById(R.id.rightPanelHeader)) { toggleMaximizeRightPanel() }
        setupDoubleTap(findViewById(R.id.timelineHeader)) { toggleMaximizeBottomPanel() }

        // Draggable panel headers (dock by dragging)
        setupPanelDragToDock(findViewById(R.id.rightPanelHeader), isRightPanel = true)
        setupPanelDragToDock(findViewById(R.id.timelineHeader), isRightPanel = false)

        // Floating panel
        findViewById<View>(R.id.btnFloatingClose).setOnClickListener { dockFloatingPanelToRight() }
        findViewById<View>(R.id.btnFloatingDock).setOnClickListener { dockFloatingPanelToRight() }
        setupFloatingPanelDrag()

        // Pinch-to-resize preview
        setupPinchToZoomPreview()

        // Restore visibility buttons from more menu (also allow reopen)
        // Add long-press on workspace-related controls
        findViewById<View>(R.id.btnSettings).setOnLongClickListener { showWorkspaceMenu(); true }
    }

    private fun setupHorizontalResizeHandle(handle: View, target: View, isLeftSideHandle: Boolean) {
        var startX = 0f
        var startWidth = 0
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startWidth = target.width
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startX).toInt()
                    val newWidth = if (isLeftSideHandle) (startWidth - dx) else (startWidth + dx)
                    val clamped = newWidth.coerceIn(dp(120), dp(520))
                    val lp = target.layoutParams
                    lp.width = clamped
                    target.layoutParams = lp
                    if (target.id == R.id.rightPanel) workspaceLayoutState.rightPanelWidthPx = clamped
                    if (target.id == R.id.toolColumn) workspaceLayoutState.leftToolsWidthPx = clamped
                    saveWorkspaceState()
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    private fun setupVerticalResizeHandle(handle: View, target: View, isTopHandle: Boolean) {
        var startY = 0f
        var startHeight = 0
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    startHeight = target.height
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - startY).toInt()
                    val newHeight = if (isTopHandle) (startHeight - dy) else (startHeight + dy)
                    val maxH = (resources.displayMetrics.heightPixels * 0.75f).toInt()
                    val clamped = newHeight.coerceIn(dp(90), maxH)
                    val lp = target.layoutParams
                    lp.height = clamped
                    target.layoutParams = lp
                    workspaceLayoutState.bottomHeightPx = clamped
                    saveWorkspaceState()
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    private fun setupGraphResizeHandle() {
        val handle = findViewById<View>(R.id.resizeHandleGraph)
        val target = findViewById<View>(R.id.graphArea)
        var startY = 0f
        var startHeight = 0
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { startY = event.rawY; startHeight = target.height; true }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - startY).toInt()
                    val newHeight = (startHeight - dy).coerceIn(dp(40), dp(320))
                    val lp = target.layoutParams
                    lp.height = newHeight
                    target.layoutParams = lp
                    workspaceLayoutState.graphHeightPx = newHeight
                    saveWorkspaceState()
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    private fun setupDoubleTap(view: View, onDoubleTap: () -> Unit) {
        var lastTap = 0L
        view.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastTap < 350) {
                onDoubleTap()
                lastTap = 0L
            } else {
                lastTap = now
            }
        }
        // Also hook into child title area for double tap
        view.isClickable = true
    }

    private fun setupPanelDragToDock(header: View, isRightPanel: Boolean) {
        // Long-press the header to open dock/move menu (reliable on touch screens).
        header.setOnLongClickListener {
            if (isRightPanel) showDockMenuForRightPanel() else showDockMenuForBottomPanel()
            true
        }
        // Also support drag gesture on the header title area by tracking touch movement.
        var startRawX = 0f
        var startRawY = 0f
        var moved = false
        header.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { startRawX = event.rawX; startRawY = event.rawY; moved = false; false }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = kotlin.math.abs(event.rawX - startRawX)
                    val dy = kotlin.math.abs(event.rawY - startRawY)
                    if (dx + dy > dp(24)) {
                        moved = true
                        showDockIndicators(true)
                        val x = event.rawX; val y = event.rawY
                        val w = resources.displayMetrics.widthPixels; val h = resources.displayMetrics.heightPixels
                        setDockIndicatorActive(left = x < w * 0.2f, right = x > w * 0.8f, top = y < h * 0.2f, bottom = y > h * 0.8f)
                    }
                    moved
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val x = event.rawX; val y = event.rawY
                        val w = resources.displayMetrics.widthPixels; val h = resources.displayMetrics.heightPixels
                        val left = x < w * 0.2f; val right = x > w * 0.8f
                        val top = y < h * 0.2f; val bottom = y > h * 0.8f
                        if (isRightPanel) {
                            when { left -> dockRightPanelTo("LEFT"); right -> dockRightPanelTo("RIGHT"); else -> undockRightPanelToFloating() }
                        } else {
                            when { top -> dockBottomPanelToTop(); bottom -> dockBottomPanelToBottom(); else -> dockBottomPanelToBottom() }
                        }
                        showDockIndicators(false); moved = false; true
                    } else { moved = false; false }
                }
                android.view.MotionEvent.ACTION_CANCEL -> { showDockIndicators(false); moved = false; false }
                else -> false
            }
        }
    }

    private fun showDockIndicators(show: Boolean) {
        findViewById<View>(R.id.dockIndicatorOverlay).visibility = if (show) View.VISIBLE else View.GONE
        if (!show) setDockIndicatorActive(false, false, false, false)
    }

    private fun setDockIndicatorActive(left: Boolean, right: Boolean, top: Boolean, bottom: Boolean) {
        findViewById<View>(R.id.dockIndicatorLeft).visibility = if (left) View.VISIBLE else View.INVISIBLE
        findViewById<View>(R.id.dockIndicatorRight).visibility = if (right) View.VISIBLE else View.INVISIBLE
        findViewById<View>(R.id.dockIndicatorTop).visibility = if (top) View.VISIBLE else View.INVISIBLE
        findViewById<View>(R.id.dockIndicatorBottom).visibility = if (bottom) View.VISIBLE else View.INVISIBLE
    }

    private fun dockRightPanelTo(side: String) {
        val panel = findViewById<LinearLayout>(R.id.rightPanel)
        val handle = findViewById<View>(R.id.resizeHandleRight)
        val floatingContent = findViewById<FrameLayout>(R.id.floatingPanelContent)
        val rightStrip = findViewById<View>(R.id.rightStrip)
        val mainRow = rightStrip.parent as? ViewGroup ?: return

        // Remove from current parent (could be floating content or main row)
        (panel.parent as? ViewGroup)?.removeView(panel)
        (handle.parent as? ViewGroup)?.removeView(handle)
        floatingContent.removeAllViews()
        findViewById<View>(R.id.floatingPanel).visibility = View.GONE

        // Restore layout params for docked mode
        val widthPx = workspaceLayoutState.rightPanelWidthPx.takeIf { it > 0 } ?: dp(280)
        panel.layoutParams = LinearLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.MATCH_PARENT)
        handle.layoutParams = LinearLayout.LayoutParams(dp(8), ViewGroup.LayoutParams.MATCH_PARENT)
        handle.visibility = View.VISIBLE
        panel.visibility = View.VISIBLE

        val stripIndex = mainRow.indexOfChild(rightStrip)
        if (side == "LEFT") {
            val leftHandleIndex = mainRow.indexOfChild(findViewById(R.id.resizeHandleLeft))
            val insertAt = if (leftHandleIndex >= 0) leftHandleIndex + 1 else 0
            mainRow.addView(panel, insertAt)
            mainRow.addView(handle, insertAt + 1)
        } else {
            val idx = if (stripIndex >= 0) stripIndex else mainRow.childCount
            mainRow.addView(handle, idx)
            mainRow.addView(panel, idx + 1)
        }
        workspaceLayoutState.rightPanelDock = side
        workspaceLayoutState.rightPanelVisible = true
        workspaceLayoutState.rightPanelMinimized = false
        saveWorkspaceState()
        Toast.makeText(this, "Panel docked $side", Toast.LENGTH_SHORT).show()
    }

    private fun undockRightPanelToFloating() {
        val panel = findViewById<LinearLayout>(R.id.rightPanel)
        val handle = findViewById<View>(R.id.resizeHandleRight)
        val parent = panel.parent as? ViewGroup
        if (parent != null && parent.id != R.id.floatingPanelContent) {
            parent.removeView(panel)
        }
        handle.visibility = View.GONE
        val floating = findViewById<LinearLayout>(R.id.floatingPanel)
        val content = findViewById<FrameLayout>(R.id.floatingPanelContent)
        content.removeAllViews()
        panel.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        content.addView(panel)
        panel.visibility = View.VISIBLE
        floating.visibility = View.VISIBLE
        workspaceLayoutState.rightPanelDock = "FLOATING"
        saveWorkspaceState()
        Toast.makeText(this, "Panel undocked (floating). Drag header to move, ⇄ to dock.", Toast.LENGTH_SHORT).show()
    }

    private fun dockFloatingPanelToRight() {
        dockRightPanelTo("RIGHT")
    }

    private fun dockBottomPanelToTop() {
        // Move bottom area above main area
        val root = findViewById<LinearLayout>(R.id.rootEditor)
        val bottom = findViewById<View>(R.id.bottomArea)
        val handle = findViewById<View>(R.id.resizeHandleBottom)
        val mainAreaIndex = 2 // top bar + divider + main area
        root.removeView(bottom); root.removeView(handle)
        root.addView(handle, mainAreaIndex)
        root.addView(bottom, mainAreaIndex + 1)
        saveWorkspaceState()
        Toast.makeText(this, "Timeline docked to top", Toast.LENGTH_SHORT).show()
    }

    private fun dockBottomPanelToBottom() {
        val root = findViewById<LinearLayout>(R.id.rootEditor)
        val bottom = findViewById<View>(R.id.bottomArea)
        val handle = findViewById<View>(R.id.resizeHandleBottom)
        root.removeView(bottom); root.removeView(handle)
        root.addView(handle)
        root.addView(bottom)
        saveWorkspaceState()
        Toast.makeText(this, "Timeline docked to bottom", Toast.LENGTH_SHORT).show()
    }

    private fun setupFloatingPanelDrag() {
        val floating = findViewById<View>(R.id.floatingPanel)
        val header = findViewById<View>(R.id.floatingPanelHeader)
        var dx = 0f; var dy = 0f
        header.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    dx = floating.x - event.rawX
                    dy = floating.y - event.rawY
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    floating.x = (event.rawX + dx).coerceIn(0f, (resources.displayMetrics.widthPixels - floating.width).toFloat().coerceAtLeast(0f))
                    floating.y = (event.rawY + dy).coerceIn(0f, (resources.displayMetrics.heightPixels - floating.height).toFloat().coerceAtLeast(0f))
                    true
                }
                else -> false
            }
        }
    }

    private fun setupPinchToZoomPreview() {
        val container = findViewById<View>(R.id.previewContainer)
        val scaleDetector = android.view.ScaleGestureDetector(this, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                zoomLevel = (zoomLevel * detector.scaleFactor).coerceIn(0.25f, 4f)
                workspaceLayoutState.previewZoom = zoomLevel
                updateCompDrawRect()
                previewInfo.text = "${(zoomLevel * 100).roundToInt()}%"
                return true
            }
        })
        container.setOnTouchListener { v, event ->
            scaleDetector.onTouchEvent(event)
            // If not scaling, let overlay handle it
            if (!scaleDetector.isInProgress) {
                overlayView.onTouchEvent(event)
            } else true
        }
    }

    private fun minimizeRightPanel() {
        val panel = findViewById<View>(R.id.rightPanel)
        panel.visibility = View.GONE
        findViewById<View>(R.id.resizeHandleRight).visibility = View.GONE
        findViewById<View>(R.id.floatingPanel).visibility = View.GONE
        workspaceLayoutState.rightPanelMinimized = true
        workspaceLayoutState.rightPanelVisible = false
        saveWorkspaceState()
        Toast.makeText(this, "Panel minimized. Reopen from More > Workspace / Layouts.", Toast.LENGTH_SHORT).show()
    }

    private fun closeRightPanel() {
        val panel = findViewById<View>(R.id.rightPanel)
        panel.visibility = View.GONE
        findViewById<View>(R.id.resizeHandleRight).visibility = View.GONE
        findViewById<View>(R.id.floatingPanel).visibility = View.GONE
        workspaceLayoutState.rightPanelVisible = false
        saveWorkspaceState()
    }

    private fun toggleMaximizeRightPanel() {
        val panel = findViewById<View>(R.id.rightPanel)
        val lp = panel.layoutParams
        if (!isRightPanelMaximized) {
            savedRightPanelWidth = panel.width
            lp.width = (resources.displayMetrics.widthPixels * 0.55f).toInt()
            panel.layoutParams = lp
            isRightPanelMaximized = true
        } else {
            lp.width = if (savedRightPanelWidth > 0) savedRightPanelWidth else dp(280)
            panel.layoutParams = lp
            isRightPanelMaximized = false
        }
        saveWorkspaceState()
    }

    private fun toggleCollapseRightPanel() {
        val scroll = findViewById<View>(R.id.effectsScroll)
        val props = findViewById<View>(R.id.propertiesScroll)
        val search = findViewById<View>(R.id.searchEffects)
        isRightPanelCollapsed = !isRightPanelCollapsed
        val v = if (isRightPanelCollapsed) View.GONE else View.VISIBLE
        // only hide the currently relevant one
        if (isRightPanelCollapsed) {
            scroll.visibility = View.GONE
            props.visibility = View.GONE
            search.visibility = View.GONE
            val lp = findViewById<View>(R.id.rightPanel).layoutParams
            lp.height = dp(40)
            findViewById<View>(R.id.rightPanel).layoutParams = lp
        } else {
            val lp = findViewById<View>(R.id.rightPanel).layoutParams
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            findViewById<View>(R.id.rightPanel).layoutParams = lp
            if (panelTitle.text == "Effects & Presets") { scroll.visibility = View.VISIBLE; search.visibility = View.VISIBLE; props.visibility = View.GONE }
            else { scroll.visibility = View.GONE; search.visibility = View.GONE; props.visibility = View.VISIBLE }
        }
        saveWorkspaceState()
    }

    private fun minimizeBottomPanel() {
        val bottom = findViewById<View>(R.id.bottomArea)
        val handle = findViewById<View>(R.id.resizeHandleBottom)
        bottom.visibility = View.GONE
        handle.visibility = View.GONE
        workspaceLayoutState.bottomVisible = false
        workspaceLayoutState.bottomMinimized = true
        saveWorkspaceState()
        Toast.makeText(this, "Timeline minimized. Reopen from More > Workspace.", Toast.LENGTH_SHORT).show()
    }

    private fun closeBottomPanel() {
        findViewById<View>(R.id.bottomArea).visibility = View.GONE
        findViewById<View>(R.id.resizeHandleBottom).visibility = View.GONE
        workspaceLayoutState.bottomVisible = false
        saveWorkspaceState()
    }

    private fun toggleMaximizeBottomPanel() {
        val bottom = findViewById<View>(R.id.bottomArea)
        val lp = bottom.layoutParams
        if (!isBottomMaximized) {
            savedBottomHeight = bottom.height
            lp.height = (resources.displayMetrics.heightPixels * 0.7f).toInt()
            bottom.layoutParams = lp
            isBottomMaximized = true
        } else {
            lp.height = if (savedBottomHeight > 0) savedBottomHeight else dp(210)
            bottom.layoutParams = lp
            isBottomMaximized = false
        }
        saveWorkspaceState()
    }

    private fun toggleCollapseBottomPanel() {
        val body = findViewById<View>(R.id.layerListScroll)
        val timeline = findViewById<View>(R.id.timelineView)
        val graph = findViewById<View>(R.id.graphArea)
        val graphHandle = findViewById<View>(R.id.resizeHandleGraph)
        val collapsed = body.visibility == View.VISIBLE
        val v = if (collapsed) View.GONE else View.VISIBLE
        body.visibility = v
        timeline.visibility = v
        // keep graph state
        if (collapsed) {
            val lp = findViewById<View>(R.id.bottomArea).layoutParams
            lp.height = dp(34)
            findViewById<View>(R.id.bottomArea).layoutParams = lp
        } else {
            val lp = findViewById<View>(R.id.bottomArea).layoutParams
            lp.height = workspaceLayoutState.bottomHeightPx.takeIf { it > 0 } ?: dp(210)
            findViewById<View>(R.id.bottomArea).layoutParams = lp
            if (workspaceLayoutState.graphVisible) { graph.visibility = View.VISIBLE; graphHandle.visibility = View.VISIBLE }
        }
        saveWorkspaceState()
    }

    private fun minimizeGraphPanel() {
        val graph = findViewById<View>(R.id.graphArea)
        graph.visibility = View.GONE
        findViewById<View>(R.id.resizeHandleGraph).visibility = View.GONE
        workspaceLayoutState.graphVisible = false
        saveWorkspaceState()
    }

    private fun closeGraphPanel() {
        findViewById<View>(R.id.graphArea).visibility = View.GONE
        findViewById<View>(R.id.resizeHandleGraph).visibility = View.GONE
        workspaceLayoutState.graphVisible = false
        saveWorkspaceState()
    }

    private fun toggleCollapseGraphPanel() {
        val graph = findViewById<View>(R.id.graphArea)
        val lp = graph.layoutParams
        isGraphCollapsed = !isGraphCollapsed
        if (isGraphCollapsed) {
            savedGraphHeight = graph.height
            lp.height = dp(24)
            graph.layoutParams = lp
        } else {
            lp.height = if (savedGraphHeight > 0) savedGraphHeight else dp(90)
            graph.layoutParams = lp
        }
        workspaceLayoutState.graphCollapsed = isGraphCollapsed
        saveWorkspaceState()
    }

    private fun showDockMenuForRightPanel() {
        val options = arrayOf("Dock Right", "Dock Left", "Undock (Floating)", "Reset Size", "Restore Panel")
        AlertDialog.Builder(this).setTitle("Panel Position").setItems(options) { _, which ->
            when (which) {
                0 -> { findViewById<View>(R.id.rightPanel).visibility = View.VISIBLE; findViewById<View>(R.id.resizeHandleRight).visibility = View.VISIBLE; dockRightPanelTo("RIGHT") }
                1 -> { findViewById<View>(R.id.rightPanel).visibility = View.VISIBLE; findViewById<View>(R.id.resizeHandleRight).visibility = View.VISIBLE; dockRightPanelTo("LEFT") }
                2 -> undockRightPanelToFloating()
                3 -> { val lp = findViewById<View>(R.id.rightPanel).layoutParams; lp.width = dp(280); findViewById<View>(R.id.rightPanel).layoutParams = lp; workspaceLayoutState.rightPanelWidthPx = dp(280); saveWorkspaceState() }
                4 -> { findViewById<View>(R.id.rightPanel).visibility = View.VISIBLE; findViewById<View>(R.id.resizeHandleRight).visibility = View.VISIBLE; workspaceLayoutState.rightPanelVisible = true; workspaceLayoutState.rightPanelMinimized = false; saveWorkspaceState() }
            }
        }.show()
    }

    private fun showDockMenuForBottomPanel() {
        val options = arrayOf("Dock Bottom", "Dock Top", "Reset Size", "Restore Panel", "Show Graph Panel")
        AlertDialog.Builder(this).setTitle("Timeline Panel").setItems(options) { _, which ->
            when (which) {
                0 -> { findViewById<View>(R.id.bottomArea).visibility = View.VISIBLE; findViewById<View>(R.id.resizeHandleBottom).visibility = View.VISIBLE; dockBottomPanelToBottom(); workspaceLayoutState.bottomVisible = true }
                1 -> { findViewById<View>(R.id.bottomArea).visibility = View.VISIBLE; findViewById<View>(R.id.resizeHandleBottom).visibility = View.VISIBLE; dockBottomPanelToTop(); workspaceLayoutState.bottomVisible = true }
                2 -> { val lp = findViewById<View>(R.id.bottomArea).layoutParams; lp.height = dp(210); findViewById<View>(R.id.bottomArea).layoutParams = lp; workspaceLayoutState.bottomHeightPx = dp(210); saveWorkspaceState() }
                3 -> { findViewById<View>(R.id.bottomArea).visibility = View.VISIBLE; findViewById<View>(R.id.resizeHandleBottom).visibility = View.VISIBLE; workspaceLayoutState.bottomVisible = true; workspaceLayoutState.bottomMinimized = false; saveWorkspaceState() }
                4 -> { findViewById<View>(R.id.graphArea).visibility = View.VISIBLE; findViewById<View>(R.id.resizeHandleGraph).visibility = View.VISIBLE; workspaceLayoutState.graphVisible = true; saveWorkspaceState() }
            }
        }.show()
    }

    private fun showWorkspaceMenu() {
        val options = arrayOf(
            "Default Workspace",
            "Animation Workspace",
            "Effects Workspace",
            "Text Workspace",
            "3D Workspace",
            "Audio Workspace",
            "Save Current as Custom Layout",
            "Load Custom Layout",
            "Reset Workspace",
            "Restore All Panels"
        )
        AlertDialog.Builder(this).setTitle("Workspace Layout").setItems(options) { _, which ->
            when (which) {
                0 -> applyWorkspaceLayout(WorkspaceLayout(name = "Default"))
                1 -> applyWorkspaceLayout(WorkspaceManager.presets().first { it.name == "Animation" })
                2 -> applyWorkspaceLayout(WorkspaceManager.presets().first { it.name == "Effects" })
                3 -> applyWorkspaceLayout(WorkspaceManager.presets().first { it.name == "Text" })
                4 -> applyWorkspaceLayout(WorkspaceManager.presets().first { it.name == "3D" })
                5 -> applyWorkspaceLayout(WorkspaceManager.presets().first { it.name == "Audio" })
                6 -> saveCustomWorkspaceDialog()
                7 -> loadCustomWorkspaceDialog()
                8 -> { applyWorkspaceLayout(WorkspaceLayout(name = "Default")); Toast.makeText(this, "Workspace reset", Toast.LENGTH_SHORT).show() }
                9 -> restoreAllPanels()
            }
        }.show()
    }

    private fun saveCustomWorkspaceDialog() {
        val input = EditText(this).apply { setText("My Workspace"); setTextColor(Color.WHITE); setPadding(32,32,32,32) }
        AlertDialog.Builder(this).setTitle("Save Custom Layout").setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().ifBlank { "Custom ${System.currentTimeMillis() % 1000}" }
                val l = workspaceLayoutState.copy(name = name)
                WorkspaceManager.saveCustom(this, l)
                WorkspaceManager.saveCurrent(this, l)
                Toast.makeText(this, "Saved layout: $name", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun loadCustomWorkspaceDialog() {
        val names = WorkspaceManager.loadCustomNames(this)
        if (names.isEmpty()) { Toast.makeText(this, "No custom layouts saved", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle("Load Custom Layout").setItems(names.toTypedArray()) { _, i ->
            val l = WorkspaceManager.loadCustom(this, names[i])
            if (l != null) { applyWorkspaceLayout(l); Toast.makeText(this, "Loaded ${l.name}", Toast.LENGTH_SHORT).show() }
        }.show()
    }

    private fun restoreAllPanels() {
        workspaceLayoutState.rightPanelVisible = true
        workspaceLayoutState.rightPanelMinimized = false
        workspaceLayoutState.bottomVisible = true
        workspaceLayoutState.bottomMinimized = false
        workspaceLayoutState.graphVisible = true
        workspaceLayoutState.leftToolsVisible = true
        workspaceLayoutState.rightPanelDock = "RIGHT"
        applyWorkspaceLayout(workspaceLayoutState)
        Toast.makeText(this, "All panels restored", Toast.LENGTH_SHORT).show()
    }

    private fun applyWorkspaceLayout(layout: WorkspaceLayout) {
        workspaceLayoutState = layout.copy()
        val rightPanel = findViewById<View>(R.id.rightPanel)
        val rightHandle = findViewById<View>(R.id.resizeHandleRight)
        val bottom = findViewById<View>(R.id.bottomArea)
        val bottomHandle = findViewById<View>(R.id.resizeHandleBottom)
        val graph = findViewById<View>(R.id.graphArea)
        val graphHandle = findViewById<View>(R.id.resizeHandleGraph)
        val leftTools = findViewById<View>(R.id.toolColumn)
        val leftHandle = findViewById<View>(R.id.resizeHandleLeft)

        if (layout.rightPanelWidthPx > 0) { val lp = rightPanel.layoutParams; lp.width = layout.rightPanelWidthPx; rightPanel.layoutParams = lp }
        if (layout.bottomHeightPx > 0) { val lp = bottom.layoutParams; lp.height = layout.bottomHeightPx; bottom.layoutParams = lp }
        if (layout.graphHeightPx > 0) { val lp = graph.layoutParams; lp.height = layout.graphHeightPx; graph.layoutParams = lp }
        if (layout.leftToolsWidthPx > 0) { val lp = leftTools.layoutParams; lp.width = layout.leftToolsWidthPx; leftTools.layoutParams = lp }

        rightPanel.visibility = if (layout.rightPanelVisible && !layout.rightPanelMinimized) View.VISIBLE else View.GONE
        rightHandle.visibility = if (layout.rightPanelVisible && !layout.rightPanelMinimized && layout.rightPanelDock != "FLOATING") View.VISIBLE else View.GONE
        bottom.visibility = if (layout.bottomVisible && !layout.bottomMinimized) View.VISIBLE else View.GONE
        bottomHandle.visibility = if (layout.bottomVisible && !layout.bottomMinimized) View.VISIBLE else View.GONE
        graph.visibility = if (layout.graphVisible) View.VISIBLE else View.GONE
        graphHandle.visibility = if (layout.graphVisible) View.VISIBLE else View.GONE
        leftTools.visibility = if (layout.leftToolsVisible) View.VISIBLE else View.GONE
        leftHandle.visibility = if (layout.leftToolsVisible) View.VISIBLE else View.GONE

        if (layout.rightPanelDock == "FLOATING") {
            if (workspaceLayoutState.rightPanelVisible) {
                undockRightPanelToFloating()
            } else {
                findViewById<View>(R.id.floatingPanel).visibility = View.GONE
                rightPanel.visibility = View.GONE
                rightHandle.visibility = View.GONE
            }
        } else {
            findViewById<View>(R.id.floatingPanel).visibility = View.GONE
            if (layout.rightPanelVisible) {
                if (layout.rightPanelDock == "LEFT") dockRightPanelTo("LEFT") else dockRightPanelTo("RIGHT")
            } else {
                (rightPanel.parent as? ViewGroup)?.removeView(rightPanel)
                (rightHandle.parent as? ViewGroup)?.removeView(rightHandle)
                // put it back in main row hidden so it can be restored
                val mainRow = findViewById<View>(R.id.rightStrip).parent as ViewGroup
                val idx = mainRow.indexOfChild(findViewById<View>(R.id.rightStrip))
                val widthPx = layout.rightPanelWidthPx.takeIf { it > 0 } ?: dp(280)
                rightPanel.layoutParams = LinearLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.MATCH_PARENT)
                rightHandle.layoutParams = LinearLayout.LayoutParams(dp(8), ViewGroup.LayoutParams.MATCH_PARENT)
                if (idx >= 0) { mainRow.addView(rightHandle, idx); mainRow.addView(rightPanel, idx + 1) } else { mainRow.addView(rightHandle); mainRow.addView(rightPanel) }
                rightPanel.visibility = View.GONE
                rightHandle.visibility = View.GONE
            }
        }

        zoomLevel = layout.previewZoom.coerceIn(0.25f, 4f)
        overlayView.previewScale = zoomLevel
        saveWorkspaceState()
        previewImage.post { updateCompDrawRect(); requestRender() }
    }

    private fun saveWorkspaceState() {
        try { WorkspaceManager.saveCurrent(this, workspaceLayoutState) } catch (_: Throwable) {}
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
