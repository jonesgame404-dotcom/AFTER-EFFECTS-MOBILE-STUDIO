package com.aftereffects.mobilestudio.export

import android.content.Context
import android.graphics.Bitmap
import android.media.*
import android.os.Build
import com.aftereffects.mobilestudio.engine.RenderEngine
import com.aftereffects.mobilestudio.model.Composition
import java.io.File
import kotlin.math.max
import kotlin.math.min

data class ExportSettings(
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Int = 30,
    val bitrateMbps: Float = 8f,
    val format: ExportFormat = ExportFormat.MP4,
    val codec: ExportCodec = ExportCodec.H264,
    val transparent: Boolean = false,
    val startMs: Long = 0L,
    val endMs: Long = -1L
)

enum class ExportFormat(val ext: String, val mime: String, val label: String) {
    MP4("mp4", "video/mp4", "MP4"),
    MOV("mov", "video/mp4", "MOV")
}

enum class ExportCodec(val mime: String, val label: String) {
    H264("video/avc", "H.264"),
    H265("video/hevc", "H.265 (HEVC)")
}

sealed class ExportProgress {
    data class Running(val frame: Int, val totalFrames: Int, val percent: Float) : ExportProgress()
    data class Done(val file: File) : ExportProgress()
    data class Error(val message: String) : ExportProgress()
    data class Cancelled(val message: String = "Export cancelled") : ExportProgress()
}

class ExportEngine(private val context: Context) {

    @Volatile
    private var cancelled = false

    fun cancel() { cancelled = true }

    fun export(
        comp: Composition,
        outputFile: File,
        settings: ExportSettings,
        onProgress: (ExportProgress) -> Unit
    ) {
        cancelled = false
        val renderer = RenderEngine(context)
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var videoTrackIndex = -1

        try {
            val width = align2(settings.width.coerceIn(144, 3840))
            val height = align2(settings.height.coerceIn(144, 3840))
            val fps = settings.fps.coerceIn(1, 60)
            val bitrate = (settings.bitrateMbps * 1_000_000f).toInt().coerceIn(500_000, 120_000_000)
            val startMs = settings.startMs.coerceIn(0, comp.durationMs)
            val endMs = if (settings.endMs > 0) settings.endMs.coerceIn(startMs + 1, comp.durationMs) else comp.durationMs
            val durationMs = (endMs - startMs).coerceAtLeast(1)
            val totalFrames = max(1, (durationMs * fps / 1000f).toInt())

            val mime = when (settings.codec) {
                ExportCodec.H264 -> "video/avc"
                ExportCodec.H265 -> "video/hevc"
            }

            val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            encoder = try {
                MediaCodec.createEncoderByType(mime).also {
                    it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
            } catch (_: Throwable) {
                val fallback = MediaFormat.createVideoFormat("video/avc", width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }
                MediaCodec.createEncoderByType("video/avc").also {
                    it.configure(fallback, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
            }

            encoder.start()

            if (outputFile.exists()) outputFile.delete()
            outputFile.parentFile?.mkdirs()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val bufferInfo = MediaCodec.BufferInfo()

            fun drain(endOfStream: Boolean) {
                val timeoutUs = if (endOfStream) 10000L else 0L
                loop@ while (true) {
                    val status = encoder!!.dequeueOutputBuffer(bufferInfo, timeoutUs)
                    when {
                        status == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) break@loop
                        status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                videoTrackIndex = muxer!!.addTrack(encoder!!.outputFormat)
                                muxer!!.start()
                                muxerStarted = true
                            }
                        }
                        status >= 0 -> {
                            val encodedData = encoder!!.getOutputBuffer(status)
                            if (encodedData != null && bufferInfo.size > 0 && muxerStarted) {
                                encodedData.position(bufferInfo.offset)
                                encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                muxer!!.writeSampleData(videoTrackIndex, encodedData, bufferInfo)
                            }
                            encoder!!.releaseOutputBuffer(status, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break@loop
                        }
                        else -> if (!endOfStream) break@loop
                    }
                }
            }

            for (i in 0 until totalFrames) {
                if (cancelled) {
                    onProgress(ExportProgress.Cancelled())
                    try { queueEndOfStream(encoder, 10000) } catch (_: Throwable) {}
                    try { drain(true) } catch (_: Throwable) {}
                    try { encoder.stop() } catch (_: Throwable) {}
                    try { if (muxerStarted) muxer.stop() } catch (_: Throwable) {}
                    try { encoder.release() } catch (_: Throwable) {}
                    try { muxer.release() } catch (_: Throwable) {}
                    renderer.release()
                    try { outputFile.delete() } catch (_: Throwable) {}
                    return
                }

                val timeMs = startMs + (i * 1000L / fps)
                val frameBitmap = renderer.renderFrame(comp, timeMs, 1f)
                val scaled = if (frameBitmap.width == width && frameBitmap.height == height) {
                    frameBitmap
                } else {
                    Bitmap.createScaledBitmap(frameBitmap, width, height, true)
                }

                fun queueFrame(idx: Int) {
                    val image = encoder.getInputImage(idx)
                    val ptsUs = i * 1_000_000L / fps
                    if (image != null) {
                        val iw = image.width
                        val ih = image.height
                        val frameForImage = if (scaled.width == iw && scaled.height == ih) scaled else Bitmap.createScaledBitmap(scaled, iw, ih, true)
                        writeBitmapToYuvImage(frameForImage, image)
                        if (frameForImage !== scaled && !frameForImage.isRecycled) frameForImage.recycle()
                        encoder.queueInputBuffer(idx, 0, frameByteSize(iw, ih), ptsUs, 0)
                    } else {
                        val buf = encoder.getInputBuffer(idx)
                        buf?.clear()
                        if (buf != null) writeBitmapToNv12Buffer(scaled, width, height, buf)
                        encoder.queueInputBuffer(idx, 0, frameByteSize(width, height), ptsUs, 0)
                    }
                }

                val inputIndex = encoder.dequeueInputBuffer(20000L)
                if (inputIndex >= 0) {
                    queueFrame(inputIndex)
                } else {
                    drain(false)
                    val retry = encoder.dequeueInputBuffer(20000L)
                    if (retry >= 0) queueFrame(retry)
                }

                drain(false)

                val pct = ((i + 1).toFloat() / totalFrames * 100f)
                onProgress(ExportProgress.Running(i + 1, totalFrames, pct))

                if (scaled !== frameBitmap && !scaled.isRecycled) scaled.recycle()
                if (!frameBitmap.isRecycled) frameBitmap.recycle()
            }

            queueEndOfStream(encoder, 20000)
            drain(true)

            try { encoder.stop() } catch (_: Throwable) {}
            try { if (muxerStarted) muxer.stop() } catch (_: Throwable) {}
            try { encoder.release() } catch (_: Throwable) {}
            try { muxer.release() } catch (_: Throwable) {}
            renderer.release()

            if (cancelled) {
                try { outputFile.delete() } catch (_: Throwable) {}
                onProgress(ExportProgress.Cancelled())
            } else {
                onProgress(ExportProgress.Done(outputFile))
            }
        } catch (e: Throwable) {
            try { encoder?.stop() } catch (_: Throwable) {}
            try { if (muxerStarted) muxer?.stop() } catch (_: Throwable) {}
            try { encoder?.release() } catch (_: Throwable) {}
            try { muxer?.release() } catch (_: Throwable) {}
            renderer.release()
            onProgress(ExportProgress.Error(e.message ?: "Export failed: ${e.javaClass.simpleName}"))
        }
    }

    private fun queueEndOfStream(encoder: MediaCodec, timeoutUs: Long) {
        val inputIndex = encoder.dequeueInputBuffer(timeoutUs)
        if (inputIndex >= 0) {
            encoder.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
    }

    private fun frameByteSize(width: Int, height: Int): Int = width * height * 3 / 2

    private fun align2(v: Int): Int {
        val even = if (v % 2 == 0) v else v + 1
        return even.coerceAtLeast(2)
    }

    /**
     * Write an ARGB bitmap into a YUV420Flexible MediaCodec Image.
     */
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

        // Y plane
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

        // UV planes (subsampled 2x2)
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

    private fun writeBitmapToNv12Buffer(bitmap: Bitmap, width: Int, height: Int, buffer: java.nio.ByteBuffer) {
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val ySize = width * height
        val uvSize = width * height / 2
        val out = ByteArray(ySize + uvSize)
        var yIndex = 0
        var uvIndex = ySize
        var j = 0
        while (j < height) {
            var i = 0
            while (i < width) {
                val c = pixels[j * width + i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                out[yIndex++] = y.coerceIn(0, 255).toByte()
                if (j % 2 == 0 && i % 2 == 0) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    out[uvIndex++] = u.coerceIn(0, 255).toByte()
                    out[uvIndex++] = v.coerceIn(0, 255).toByte()
                }
                i++
            }
            j++
        }
        buffer.put(out)
        buffer.flip()
    }
}
