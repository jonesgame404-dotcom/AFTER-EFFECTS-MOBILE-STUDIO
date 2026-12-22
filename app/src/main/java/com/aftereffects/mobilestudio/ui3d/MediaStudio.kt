package com.aftereffects.mobilestudio.ui3d

import android.app.ProgressDialog
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.aftereffects.mobilestudio.media.FFmpegBridge
import com.aftereffects.mobilestudio.media.MediaFormats
import com.aftereffects.mobilestudio.media.MediaImporter
import com.aftereffects.mobilestudio.media.VideoMedia
import com.aftereffects.mobilestudio.model.Composition
import com.aftereffects.mobilestudio.model.Layer
import com.aftereffects.mobilestudio.model.LayerType
import com.aftereffects.mobilestudio.model.MediaData
import java.io.File
import java.util.concurrent.Executors

/**
 * Image/video import flows, media layers, backgrounds and playback sync for 3D Studio.
 */
class MediaStudio(
    private val ctx: Context,
    private val scene: Scene3DState,
    private val glViewport: GLViewportView,
    private val host: Host
) {

    interface Host {
        fun currentComp(): Composition
        fun refreshPanels()
        fun pushUndo()
        fun selectObject(id: String?)
        fun selectedObjectId(): String?
    }

    val controller = MediaLayerController(ctx, scene, glViewport)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor { r -> Thread(r, "media-import").apply { isDaemon = true } }

    companion object {
        const val BG_LAYER_ROLE = "background"
        const val PLANE_LAYER_ROLE = "plane"
        const val TEXTURE_LAYER_ROLE = "texture"
    }

    // ---------------- import: images ----------------

    fun importImage(uri: Uri) {
        val progress = ProgressDialog(ctx).apply {
            setMessage("Importing image…")
            setCancelable(true)
            show()
        }
        bg.execute {
            val result = MediaImporter.import(ctx, uri, "img")
            mainHandler.post {
                try { progress.dismiss() } catch (_: Throwable) {}
                when (result) {
                    is MediaImporter.ImportResult.Image -> offerImageUse(result)
                    is MediaImporter.ImportResult.Failure -> showError("Image import failed", result.message)
                    is MediaImporter.ImportResult.Video -> offerVideoImport(result.file)
                }
            }
        }
    }

    private fun offerImageUse(img: MediaImporter.ImportResult.Image) {
        val label = img.info.label + if (img.animatedFrames != null) " (animated, ${img.animatedFrames.size} frames)" else ""
        val opts = if (img.animatedFrames != null) {
            arrayOf("Add as 3D plane", "Use as scene background", "Apply as texture on selected object", "Play as video (animated)")
        } else {
            arrayOf("Add as 3D plane", "Use as scene background", "Apply as texture on selected object")
        }
        AlertDialog.Builder(ctx)
            .setTitle("Import $label — ${img.bitmap.width}×${img.bitmap.height}")
            .setItems(opts) { _, i ->
                when (i) {
                    0 -> addImagePlane(img)
                    1 -> useImageAsBackground(img)
                    2 -> applyImageAsTexture(img)
                    3 -> animateAsVideo(img)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Create a textured 3D plane layer from a decoded image. */
    private fun addImagePlane(img: MediaImporter.ImportResult.Image) {
        val comp = host.currentComp()
        val layer = Layer(
            name = "Image ${img.info.label}",
            type = LayerType.IMAGE,
            is3d = true,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            labelColor = android.graphics.Color.parseColor("#4FC3F7")
        )
        val file = lastImportedFile(img) ?: return
        layer.mediaData = MediaData(
            kind = if (img.animatedFrames != null) "animated" else "image",
            format = img.info.id,
            originalPath = file.absolutePath,
            playbackPath = file.absolutePath,
            width = img.bitmap.width,
            height = img.bitmap.height,
            hasAlpha = img.hasAlpha,
            framesDir = img.animatedFrames?.firstOrNull()?.parentFile?.absolutePath,
            durationMs = if (img.animatedFrames != null) img.animatedFrames.size * 83L else 0L
        )
        layer.sourcePath = file.absolutePath
        layer.sourceWidth = img.bitmap.width
        layer.sourceHeight = img.bitmap.height
        comp.layers.add(layer)
        host.pushUndo()
        host.selectObject(layer.id)
        host.refreshPanels()
        toast("Image plane added")
    }

    private var pendingImageFile: File? = null
    private fun lastImportedFile(img: MediaImporter.ImportResult.Image): File? = pendingImageFile

    fun rememberFile(file: File) { pendingImageFile = file }

    /** Image import entry that also tracks the source file. */
    fun importImageTracked(uri: Uri) {
        val progress = ProgressDialog(ctx).apply {
            setMessage("Importing image…")
            setCancelable(true)
            show()
        }
        bg.execute {
            val file = MediaImporter.copyToPrivate(ctx, uri, "img")
            val result = if (file != null) {
                pendingImageFile = file
                MediaImporter.importFile(ctx, file)
            } else MediaImporter.ImportResult.Failure("Could not read the selected file.")
            mainHandler.post {
                try { progress.dismiss() } catch (_: Throwable) {}
                when (result) {
                    is MediaImporter.ImportResult.Image -> offerImageUse(result)
                    is MediaImporter.ImportResult.Failure -> showError("Image import failed", result.message)
                    is MediaImporter.ImportResult.Video -> offerVideoImport(result.file)
                }
            }
        }
    }

    private fun useImageAsBackground(img: MediaImporter.ImportResult.Image) {
        val comp = host.currentComp()
        val file = pendingImageFile ?: return
        // single background: remove previous background layers
        comp.layers.removeAll { it.mediaData?.role == BG_LAYER_ROLE }
        val layer = Layer(
            name = "Background ${img.info.label}",
            type = LayerType.IMAGE,
            is3d = false,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = comp.durationMs, durationMs = comp.durationMs,
            labelColor = android.graphics.Color.parseColor("#26A69A")
        )
        layer.mediaData = MediaData(
            kind = "image", format = img.info.id,
            originalPath = file.absolutePath, playbackPath = file.absolutePath,
            width = img.bitmap.width, height = img.bitmap.height, hasAlpha = img.hasAlpha,
            role = BG_LAYER_ROLE
        )
        layer.sourcePath = file.absolutePath
        comp.layers.add(layer)
        val bmp = img.bitmap
        glViewport.queueEvent {
            GLBitmapTexture.delete(scene.backgroundTextureId)
            scene.backgroundVideoTextureId = 0
            scene.backgroundTextureId = GLBitmapTexture.upload(bmp)
        }
        glViewport.requestRender()
        host.pushUndo()
        host.refreshPanels()
        toast("Image set as scene background")
    }

    private fun applyImageAsTexture(img: MediaImporter.ImportResult.Image) {
        val obj = scene.objects.find { it.id == host.selectedObjectId() && !it.isCamera && !it.isLight }
            ?: scene.objects.find { !it.isCamera && !it.isLight }
        val layer = obj?.layerRef
        if (layer == null) { toast("Select a 3D object first"); return }
        val file = pendingImageFile ?: return
        val mat = layer.modelData ?: com.aftereffects.mobilestudio.model.Model3DData().also { layer.modelData = it }
        mat.texturePath = file.absolutePath
        obj.texturePath = file.absolutePath
        obj.textureHasAlpha = img.hasAlpha
        obj.meshGen++ // force texture reload
        glViewport.requestRender()
        host.pushUndo()
        host.refreshPanels()
        toast("Texture applied to '${obj.name}'")
    }

    /** Animated image → real video layer (frames → MP4 via FFmpeg). */
    private fun animateAsVideo(img: MediaImporter.ImportResult.Image) {
        val framesDir = img.animatedFrames?.firstOrNull()?.parentFile
        val file = pendingImageFile
        if (framesDir == null || file == null) { toast("No animation frames available"); return }
        val progress = ProgressDialog(ctx).apply {
            setMessage("Converting animation to MP4…")
            setCancelable(true)
            show()
        }
        bg.execute {
            val dst = File(file.parentFile, file.nameWithoutExtension + "_anim.mp4")
            val ok = FFmpegBridge.framesToMp4(framesDir.absolutePath, dst.absolutePath, 12f)
            mainHandler.post {
                try { progress.dismiss() } catch (_: Throwable) {}
                if (ok && dst.exists()) {
                    addVideoLayerFromFile(dst, "Animation ${img.info.label}", dst.length(), first = true)
                } else {
                    showError("Animation conversion failed", FFmpegBridge.error())
                }
            }
        }
    }

    // ---------------- import: video ----------------

    fun importVideo(uri: Uri) {
        val progress = ProgressDialog(ctx).apply {
            setMessage("Importing video…")
            setCancelable(true)
            show()
        }
        bg.execute {
            val file = MediaImporter.copyToPrivate(ctx, uri, "vid")
            if (file == null) {
                mainHandler.post {
                    try { progress.dismiss() } catch (_: Throwable) {}
                    showError("Video import failed", "Could not read the selected file.")
                }
                return@execute
            }
            val outcome = VideoMedia.prepare(ctx, file) { p, stage ->
                mainHandler.post {
                    try {
                        progress.setMessage("$stage")
                        progress.progress = (p * 100).toInt()
                    } catch (_: Throwable) {}
                }
            }
            mainHandler.post {
                try { progress.dismiss() } catch (_: Throwable) {}
                when (outcome) {
                    is VideoMedia.ImportOutcome.Ready -> offerVideoUse(outcome.asset)
                    is VideoMedia.ImportOutcome.Failure -> showError("Video import failed", outcome.message)
                    is VideoMedia.ImportOutcome.Progress -> {}
                }
            }
        }
    }

    private fun offerVideoImport(file: File) {
        // came from image-import routing when the file is actually a video
        val progress = ProgressDialog(ctx).apply { setMessage("Importing video…"); show() }
        bg.execute {
            val outcome = VideoMedia.prepare(ctx, file)
            mainHandler.post {
                try { progress.dismiss() } catch (_: Throwable) {}
                when (outcome) {
                    is VideoMedia.ImportOutcome.Ready -> offerVideoUse(outcome.asset)
                    is VideoMedia.ImportOutcome.Failure -> showError("Video import failed", outcome.message)
                    else -> {}
                }
            }
        }
    }

    private fun offerVideoUse(asset: VideoMedia.VideoAsset) {
        val fmt = MediaFormats.byId(asset.formatId)?.label ?: asset.formatId
        val info = "$fmt · ${asset.width}×${asset.height} · ${asset.durationMs / 1000}s" + if (asset.normalized) " · normalized to MP4" else ""
        val opts = arrayOf("Add as video plane (playable)", "Use as video background", "Add to timeline as media layer")
        AlertDialog.Builder(ctx)
            .setTitle("Import video — $info")
            .setItems(opts) { _, i ->
                when (i) {
                    0 -> addVideoLayerFromAsset(asset, "Video $fmt", PLANE_LAYER_ROLE)
                    1 -> addVideoLayerFromAsset(asset, "Video BG $fmt", BG_LAYER_ROLE)
                    2 -> addVideoLayerFromAsset(asset, "Video $fmt", PLANE_LAYER_ROLE)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addVideoLayerFromFile(file: File, name: String, durationHint: Long, first: Boolean) {
        bg.execute {
            val outcome = VideoMedia.prepare(ctx, file)
            mainHandler.post {
                when (outcome) {
                    is VideoMedia.ImportOutcome.Ready -> addVideoLayerFromAsset(outcome.asset, name, PLANE_LAYER_ROLE)
                    is VideoMedia.ImportOutcome.Failure -> showError("Video import failed", outcome.message)
                    else -> {}
                }
            }
        }
    }

    private fun addVideoLayerFromAsset(asset: VideoMedia.VideoAsset, name: String, role: String) {
        val comp = host.currentComp()
        if (role == BG_LAYER_ROLE) {
            comp.layers.removeAll { it.mediaData?.role == BG_LAYER_ROLE }
        }
        val layer = Layer(
            name = name,
            type = LayerType.VIDEO,
            is3d = role != BG_LAYER_ROLE,
            startTimeMs = 0L, inPointMs = 0L, outPointMs = asset.durationMs.coerceAtLeast(1000L), durationMs = asset.durationMs.coerceAtLeast(1000L),
            labelColor = android.graphics.Color.parseColor("#EF5350")
        )
        layer.mediaData = MediaData(
            kind = "video",
            format = asset.formatId,
            originalPath = asset.originalFile.absolutePath,
            playbackPath = asset.playbackFile.absolutePath,
            thumbPath = asset.thumbPath,
            width = asset.width, height = asset.height,
            durationMs = asset.durationMs,
            hasAlpha = false,
            role = role
        )
        layer.sourcePath = asset.playbackFile.absolutePath
        layer.sourceWidth = asset.width
        layer.sourceHeight = asset.height
        layer.sourceDurationMs = asset.durationMs
        comp.layers.add(layer)

        // player + GL texture
        val handle = controller.attach(
            layer.id, asset.playbackFile, asset.durationMs,
            loop = true, volume = 1f, muted = false
        )
        if (role == BG_LAYER_ROLE) {
            handle.glTex.onFrameReady = {
                scene.backgroundVideoTextureId = handle.glTex.textureId
                glViewport.requestRender()
            }
            glViewport.queueEvent {
                handle.glTex.initOnGlThread()
                mainHandler.post {
                    scene.backgroundVideoTextureId = handle.glTex.textureId
                    scene.backgroundTextureId = 0
                    glViewport.requestRender()
                }
            }
        }
        host.pushUndo()
        host.selectObject(layer.id)
        host.refreshPanels()
        toast("Video added")
    }

    // ---------------- scene integration ----------------

    /** After rebuildSceneFromComp: re-attach textures/players for all media layers. */
    fun syncMediaLayers() {
        for (layer in host.currentComp().layers) {
            val md = layer.mediaData ?: continue
            if (md.kind == "video") {
                if (!controller.hasPlayer(layer.id)) {
                    val f = File(md.playbackPath)
                    if (f.exists()) {
                        try {
                            val handle = controller.attach(layer.id, f, md.durationMs, md.loop, md.volume, md.muted)
                            if (md.role == BG_LAYER_ROLE) {
                                handle.glTex.onFrameReady = {
                                    scene.backgroundVideoTextureId = handle.glTex.textureId
                                    glViewport.requestRender()
                                }
                            }
                        } catch (_: Throwable) {}
                    }
                }
            } else if (md.role == BG_LAYER_ROLE && scene.backgroundTextureId == 0 && scene.backgroundVideoTextureId == 0) {
                bg.execute {
                    val bmp = decodeBackground(md)
                    if (bmp != null) {
                        glViewport.queueEvent {
                            scene.backgroundTextureId = GLBitmapTexture.upload(bmp)
                            glViewport.requestRender()
                        }
                    }
                }
            }
        }
        controller.rebindScene()
    }

    private fun decodeBackground(md: MediaData): Bitmap? {
        return try {
            val f = File(md.playbackPath)
            if (!f.exists()) return null
            val decoded = MediaImporter.decodeImage(ctx, f)
            decoded?.bitmap
        } catch (_: Throwable) { null }
    }

    /** Ensure a SceneObject3D exists for plane media layers (called from rebuild). */
    fun buildSceneObjectFor(layer: Layer): SceneObject3D? {
        val md = layer.mediaData ?: return null
        if (md.role == BG_LAYER_ROLE) return null // background is fullscreen, not an object
        val aspect = if (md.height > 0) md.width.toFloat() / md.height else 16f / 9f
        val w = if (aspect >= 1f) aspect else 1f
        val h = if (aspect >= 1f) 1f else 1f / aspect
        val mesh = MeshPrimitives.plane(w, h)
        val obj = SceneObject3D(
            id = layer.id,
            name = layer.name,
            mesh = mesh.toMeshData(),
            positionX = layer.transform.positionX / 100f,
            positionY = layer.transform.positionY / 100f,
            positionZ = layer.transform.positionZ / 100f,
            rotationX = layer.transform.rotationX,
            rotationY = layer.transform.rotationY,
            rotationZ = layer.transform.rotationZ,
            scaleX = (layer.transform.scaleX / 100f).coerceAtLeast(0.01f),
            scaleY = (layer.transform.scaleY / 100f).coerceAtLeast(0.01f),
            scaleZ = (layer.transform.scaleZ / 100f).coerceAtLeast(0.01f),
            opacity = 1f,
            visible = layer.visible,
            locked = layer.locked,
            layerRef = layer
        )
        if (md.kind == "video") {
            obj.videoTextureId = controller.handles[layer.id]?.glTex?.textureId ?: 0
            obj.textureHasAlpha = false
        } else {
            obj.texturePath = md.playbackPath
            obj.textureHasAlpha = md.hasAlpha
        }
        obj.textureRotation = md.rotationDeg
        obj.textureFlipH = md.flipH
        obj.textureFlipV = md.flipV
        obj.textureCrop = floatArrayOf(md.cropLeft, md.cropTop, md.cropRight, md.cropBottom)
        return obj
    }

    // ---------------- playback ----------------

    fun inOutMap(): Map<String, Pair<Long, Long>> {
        val m = HashMap<String, Pair<Long, Long>>()
        for (l in host.currentComp().layers) {
            if (l.mediaData?.kind == "video") m[l.id] = l.inPointMs to l.outPointMs
        }
        return m
    }

    fun onTick(compTimeMs: Long, isPlaying: Boolean) {
        controller.syncPlayback(compTimeMs, inOutMap(), isPlaying)
    }

    fun onStep(compTimeMs: Long) {
        controller.stepTo(compTimeMs, inOutMap())
    }

    fun onStop() {
        controller.pauseAll()
        controller.stepTo(0L, inOutMap())
    }

    fun releaseAll() {
        controller.releaseAll()
    }

    // ---------------- misc ----------------

    fun supportedFormatsText(): String {
        val sb = StringBuilder()
        sb.appendLine("IMAGE FORMATS")
        for (f in MediaFormats.ALL.filter { it.kind == "image" || it.kind == "animated" }) {
            sb.appendLine("• ${f.label} (${f.exts.joinToString("/")}) — ${f.decode}${if (f.note.isNotBlank()) ": " + f.note else ""}")
        }
        sb.appendLine()
        sb.appendLine("VIDEO FORMATS")
        for (f in MediaFormats.ALL.filter { it.kind == "video" }) {
            sb.appendLine("• ${f.label} (${f.exts.joinToString("/")}) — ${f.decode}${if (f.note.isNotBlank()) ": " + f.note else ""}")
        }
        sb.appendLine()
        sb.appendLine("EXPORT")
        sb.appendLine("• MP4 (H.264/H.265) · WebM (VP9) · PNG · JPG · WebP")
        if (!FFmpegBridge.isAvailable()) {
            sb.appendLine()
            sb.appendLine("⚠ FFmpeg unavailable: " + FFmpegBridge.error())
        }
        return sb.toString()
    }

    private fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    private fun showError(title: String, message: String) {
        try {
            AlertDialog.Builder(ctx).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
        } catch (_: Throwable) {
            toast("$title: $message")
        }
    }
}
