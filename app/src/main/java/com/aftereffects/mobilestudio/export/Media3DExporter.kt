package com.aftereffects.mobilestudio.export

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Handler
import android.os.Looper
import com.aftereffects.mobilestudio.media.FFmpegBridge
import com.aftereffects.mobilestudio.media.MediaImporter
import com.aftereffects.mobilestudio.ui3d.GLViewportView
import com.aftereffects.mobilestudio.ui3d.SceneRenderer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Semaphore

/**
 * Renders the live 3D viewport to still images (PNG/JPG/WebP) and video (MP4/WebM)
 * by capturing real GL frames. Callback-chained on the main thread so the GL thread
 * stays in lock-step; long runs stay cancel-able.
 */
class Media3DExporter(
    private val glViewport: GLViewportView,
    private val renderer: SceneRenderer
) {

    data class VideoExportSettings(
        val width: Int = 1280,
        val height: Int = 720,
        val fps: Int = 30,
        val bitrateMbps: Float = 8f,
        val format: String = "mp4",       // "mp4" | "webm"
        val h265: Boolean = false,
        val transparent: Boolean = false, // stills only (PNG / WebP-lossless)
        val quality: Int = 90,            // stills quality 1..100
        val startMs: Long = 0L,
        val endMs: Long = -1L
    )

    interface FrameSource {
        /** Set the composition time and update the scene for [tMs]. Called per frame. */
        fun applyTime(tMs: Long)
        fun durationMs(): Long
    }

    sealed class ExportResult {
        data class Progress(val frame: Int, val total: Int, val percent: Float) : ExportResult()
        data class Done(val file: File) : ExportResult()
        data class Error(val message: String) : ExportResult()
    }

    @Volatile private var cancelled = false
    fun cancel() { cancelled = true }

    private val handler = Handler(Looper.getMainLooper())

    // ---------------- stills ----------------

    fun captureStill(
        source: FrameSource,
        timeMs: Long,
        format: String,          // png | jpg | webp | webp_lossless
        quality: Int,
        transparent: Boolean,
        dst: File,
        onDone: (ExportResult) -> Unit
    ) {
        cancelled = false
        handler.post {
            source.applyTime(timeMs)
            renderer.transparentCapture = transparent && (format == "png" || format.startsWith("webp"))
            glViewport.requestRender()
            renderer.requestCapture { buf, w, h ->
                renderer.transparentCapture = false
                try {
                    val bmp = bitmapFromGl(buf, w, h)
                    val ok = MediaImporter.saveBitmap(bmp, format, quality, dst)
                    bmp.recycle()
                    handler.post {
                        if (ok && dst.exists()) onDone(ExportResult.Done(dst))
                        else onDone(ExportResult.Error("Could not encode ${format.uppercase()} image"))
                    }
                } catch (t: Throwable) {
                    handler.post { onDone(ExportResult.Error(t.message ?: "capture failed")) }
                }
            }
        }
    }

    // ---------------- video ----------------

    fun exportVideo(
        source: FrameSource,
        settings: VideoExportSettings,
        dst: File,
        onResult: (ExportResult) -> Unit
    ) {
        cancelled = false
        val startMs = settings.startMs.coerceAtLeast(0L)
        val endMs = if (settings.endMs > 0) settings.endMs else source.durationMs()
        val durationMs = (endMs - startMs).coerceAtLeast(1L)
        val fps = settings.fps.coerceIn(1, 60)
        val totalFrames = ((durationMs * fps) / 1000f).toInt().coerceAtLeast(1)

        if (settings.format == "webm" && !FFmpegBridge.isAvailable()) {
            onResult(ExportResult.Error("WebM export needs the bundled FFmpeg library, which failed to load on this device."))
            return
        }

        if (settings.format == "webm") {
            exportWebMViaFfmpeg(source, settings, startMs, fps, totalFrames, dst, onResult)
        } else {
            exportMp4Hardware(source, settings, startMs, fps, totalFrames, dst, onResult)
        }
    }

    // ---- MP4 via hardware MediaCodec ----

    private fun exportMp4Hardware(
        source: FrameSource,
        settings: VideoExportSettings,
        startMs: Long,
        fps: Int,
        totalFrames: Int,
        dst: File,
        onResult: (ExportResult) -> Unit
    ) {
        try {
            val width = align2(settings.width)
            val height = align2(settings.height)
            val mime = if (settings.h265) "video/hevc" else "video/avc"
            val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, (settings.bitrateMbps * 1_000_000f).toInt().coerceIn(500_000, 120_000_000))
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val encoder = try {
                MediaCodec.createEncoderByType(mime).also { it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
            } catch (_: Throwable) {
                MediaCodec.createEncoderByType("video/avc").also {
                    val f2 = MediaFormat.createVideoFormat("video/avc", width, height).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                        setInteger(MediaFormat.KEY_BIT_RATE, (settings.bitrateMbps * 1_000_000f).toInt().coerceIn(500_000, 120_000_000))
                        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    }
                    it.configure(f2, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
            }
            encoder.start()
            if (dst.exists()) dst.delete()
            dst.parentFile?.mkdirs()
            val muxer = MediaMuxer(dst.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIndex = -1
            var muxerStarted = false
            val info = MediaCodec.BufferInfo()

            fun drain(eos: Boolean) {
                var loops = 0
                while (loops++ < 64) {
                    val idx = encoder.dequeueOutputBuffer(info, if (eos) 10_000 else 0)
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!eos) break; else continue }
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        trackIndex = muxer.addTrack(encoder.outputFormat)
                        muxer.start(); muxerStarted = true
                        continue
                    }
                    if (idx >= 0) {
                        val buf = encoder.getOutputBuffer(idx)
                        if (buf != null && info.size > 0 && muxerStarted) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            muxer.writeSampleData(trackIndex, buf, info)
                        }
                        encoder.releaseOutputBuffer(idx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }

            var frameIdx = 0
            fun nextFrame() {
                if (cancelled) {
                    try { encoder.stop(); encoder.release() } catch (_: Throwable) {}
                    try { if (muxerStarted) muxer.stop(); muxer.release() } catch (_: Throwable) {}
                    dst.delete()
                    onResult(ExportResult.Error("Export cancelled"))
                    return
                }
                if (frameIdx >= totalFrames) {
                    // end of stream
                    try {
                        val inIdx = encoder.dequeueInputBuffer(50_000)
                        if (inIdx >= 0) encoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        drain(true)
                        encoder.stop(); encoder.release()
                        if (muxerStarted) muxer.stop()
                        muxer.release()
                        onResult(ExportResult.Done(dst))
                    } catch (t: Throwable) {
                        try { muxer.release() } catch (_: Throwable) {}
                        onResult(ExportResult.Error(t.message ?: "finalize failed"))
                    }
                    return
                }
                val t = startMs + (frameIdx * 1000L / fps)
                source.applyTime(t)
                glViewport.requestRender()
                renderer.requestCapture { buf, w, h ->
                    val bmp = try {
                        bitmapFromGl(buf, w, h)
                    } catch (_: Throwable) { null }
                    // hop back to main thread so MediaCodec stays single-threaded
                    handler.post {
                        if (bmp == null) {
                            try { encoder.stop(); encoder.release() } catch (_: Throwable) {}
                            try { muxer.release() } catch (_: Throwable) {}
                            onResult(ExportResult.Error("frame capture failed"))
                            return@post
                        }
                        try {
                            val scaled = if (bmp.width != width || bmp.height != height)
                                Bitmap.createScaledBitmap(bmp, width, height, true) else bmp
                            val inIdx = encoder.dequeueInputBuffer(100_000)
                            if (inIdx >= 0) {
                                val img = encoder.getInputImage(inIdx)
                                if (img != null) writeBitmapToYuvImage(scaled, img)
                                val pts = frameIdx * 1_000_000L / fps
                                encoder.queueInputBuffer(inIdx, 0, frameByteSize(width, height), pts, 0)
                            }
                            if (scaled !== bmp) scaled.recycle()
                            bmp.recycle()
                            drain(false)
                            frameIdx++
                            onResult(ExportResult.Progress(frameIdx, totalFrames, frameIdx.toFloat() / totalFrames))
                            nextFrame()
                        } catch (t: Throwable) {
                            try { encoder.stop(); encoder.release() } catch (_: Throwable) {}
                            try { muxer.release() } catch (_: Throwable) {}
                            onResult(ExportResult.Error(t.message ?: "frame encode failed"))
                        }
                    }
                }
            }
            handler.post { nextFrame() }
        } catch (t: Throwable) {
            onResult(ExportResult.Error(t.message ?: "MP4 export failed"))
        }
    }

    // ---- WebM via FFmpeg (PNG sequence → libvpx) ----

    private fun exportWebMViaFfmpeg(
        source: FrameSource,
        settings: VideoExportSettings,
        startMs: Long,
        fps: Int,
        totalFrames: Int,
        dst: File,
        onResult: (ExportResult) -> Unit
    ) {
        val framesDir = File(dst.parentFile ?: glViewport.context.filesDir, dst.nameWithoutExtension + "_frames")
        framesDir.mkdirs()
        framesDir.listFiles()?.forEach { it.delete() }
        var frameIdx = 0

        fun nextFrame() {
            if (cancelled) {
                framesDir.deleteRecursively()
                onResult(ExportResult.Error("Export cancelled"))
                return
            }
            if (frameIdx >= totalFrames) {
                onResult(ExportResult.Progress(totalFrames, totalFrames, 1f))
                FFmpegBridge.runAsync {
                    val ok = FFmpegBridge.framesToWebM(framesDir.absolutePath, dst.absolutePath, fps.toFloat(), settings.bitrateMbps)
                    framesDir.deleteRecursively()
                    handler.post {
                        if (ok && dst.exists()) onResult(ExportResult.Done(dst))
                        else onResult(ExportResult.Error("WebM encoding failed: ${FFmpegBridge.error()}"))
                    }
                }
                return
            }
            val t = startMs + (frameIdx * 1000L / fps)
            source.applyTime(t)
            glViewport.requestRender()
            renderer.requestCapture { buf, w, h ->
                try {
                    val bmp = bitmapFromGl(buf, w, h)
                    val file = File(framesDir, String.format("f_%05d.png", frameIdx + 1))
                    MediaImporter.saveBitmap(bmp, "png", 100, file)
                    bmp.recycle()
                    frameIdx++
                    onResult(ExportResult.Progress(frameIdx, totalFrames, frameIdx.toFloat() / totalFrames))
                    handler.post { nextFrame() }
                } catch (t: Throwable) {
                    framesDir.deleteRecursively()
                    handler.post { onResult(ExportResult.Error(t.message ?: "frame capture failed")) }
                }
            }
        }
        handler.post { nextFrame() }
    }

    // ---------------- helpers ----------------

    private fun bitmapFromGl(buf: ByteBuffer, w: Int, h: Int): Bitmap {
        buf.position(0)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(buf)
        val m = Matrix().apply { postScale(1f, -1f) } // GL is bottom-up
        val flipped = Bitmap.createBitmap(bmp, 0, 0, w, h, m, true)
        if (flipped !== bmp) bmp.recycle()
        return flipped
    }

    private fun align2(v: Int): Int = (if (v % 2 == 0) v else v + 1).coerceIn(16, 3840)

    private fun frameByteSize(width: Int, height: Int): Int = width * height * 3 / 2

    private fun writeBitmapToYuvImage(bitmap: Bitmap, image: Image) {
        val width = image.width
        val height = image.height
        val crop = image.cropRect
        val cw = crop.width()
        val ch = crop.height()
        val argb = IntArray(width * height)
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)

        val planes = image.planes
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        for (row in 0 until ch) {
            for (col in 0 until cw) {
                val srcRow = (crop.top + row).coerceIn(0, height - 1)
                val srcCol = (crop.left + col).coerceIn(0, width - 1)
                val c = argb[srcRow * width + srcCol]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yBuf.put(row * yRowStride + col * yPixelStride, y.coerceIn(0, 255).toByte())
            }
        }

        val uvH = ch / 2
        val uvW = cw / 2
        for (row in 0 until uvH) {
            for (col in 0 until uvW) {
                val srcRow = (crop.top + row * 2).coerceIn(0, height - 1)
                val srcCol = (crop.left + col * 2).coerceIn(0, width - 1)
                val c = argb[srcRow * width + srcCol]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                val uIndex = row * uRowStride + col * uPixelStride
                val vIndex = row * vRowStride + col * vPixelStride
                uBuf.put(uIndex, u.coerceIn(0, 255).toByte())
                vBuf.put(vIndex, v.coerceIn(0, 255).toByte())
            }
        }
    }
}
