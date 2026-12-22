package com.aftereffects.mobilestudio.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Unified image import pipeline. Decodes every supported image format to Bitmap(s)
 * with memory-safe subsampling for high-resolution sources. Never throws to caller:
 * failures return a Result with a clear message.
 */
object MediaImporter {

    sealed class ImportResult {
        data class Image(
            val bitmap: Bitmap,
            val info: MediaFormats.FormatInfo,
            val hasAlpha: Boolean,
            val animatedFrames: List<File>? = null,
            val sourceFile: File? = null
        ) : ImportResult()
        data class Video(val file: File, val info: MediaFormats.FormatInfo, val normalized: Boolean) : ImportResult()
        data class Failure(val message: String) : ImportResult()
    }

    data class DecodedImage(val bitmap: Bitmap, val hasAlpha: Boolean, val frames: List<File>?)

    private const val MAX_DIM = 4096f
    private const val MAX_BYTES = 64L * 1024 * 1024 // 64 MP-ish safety cap after subsampling

    /** Copy a content URI into app storage and return the private file. */
    fun copyToPrivate(context: Context, uri: Uri, tag: String): File? {
        return try {
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.replace(Regex("[^A-Za-z0-9._-]"), "_") ?: "media"
            val file = File(dir, "${tag}_${System.currentTimeMillis()}_$name")
            context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { out -> input.copyTo(out) }
            } ?: return null
            if (file.length() == 0L) { file.delete(); return null }
            file
        } catch (_: Throwable) { null }
    }

    fun readHead(file: File, n: Int = 32): ByteArray {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val b = ByteArray(n)
                val read = raf.read(b)
                if (read <= 0) ByteArray(0) else b.copyOf(read)
            }
        } catch (_: Throwable) { ByteArray(0) }
    }

    /** Full import routing: image decode vs video normalization vs failure. */
    fun import(context: Context, uri: Uri, tag: String = "imp"): ImportResult {
        val file = copyToPrivate(context, uri, tag)
            ?: return ImportResult.Failure("Could not read the selected file (no access or empty file).")
        return importFile(context, file)
    }

    fun importFile(context: Context, file: File): ImportResult {
        val head = readHead(file)
        if (head.isEmpty()) return ImportResult.Failure(MediaFormats.corruptMessage(file.name, "file is empty"))
        val info = MediaFormats.resolve(head, file.name)
            ?: return ImportResult.Failure(MediaFormats.unsupportedMessage(file.name))
        return when {
            info.kind == "image" || info.kind == "animated" -> {
                val decoded = decodeImage(context, file, info)
                if (decoded == null) ImportResult.Failure(MediaFormats.corruptMessage(file.name, FFmpegBridge.error()))
                else ImportResult.Image(decoded.bitmap, info, decoded.hasAlpha, decoded.frames, file)
            }
            info.kind == "video" -> ImportResult.Video(file, info, false)
            info.kind == "audio" -> ImportResult.Video(file, info, false)
            else -> ImportResult.Failure(MediaFormats.unsupportedMessage(file.name))
        }
    }

    /** Decode an image file of any supported format. Returns null on failure. */
    fun decodeImage(context: Context, file: File, info: MediaFormats.FormatInfo? = null): DecodedImage? {
        val fmt = info ?: MediaFormats.resolve(readHead(file), file.name) ?: return null
        return when (fmt.decode) {
            MediaFormats.DecodePath.NATIVE -> {
                if (fmt.id == "gif") decodeAnimatedOrStill(context, file, fmt)
                else if (fmt.id == "ico") decodeIco(file)
                else decodeBitmapFile(file)
            }
            MediaFormats.DecodePath.IMAGE_DECODER -> decodeWithImageDecoder(context, file, fmt)
            MediaFormats.DecodePath.SVG_LIB -> decodeSvg(context, file)
            MediaFormats.DecodePath.FRAMES -> decodeAnimatedOrStill(context, file, fmt)
            MediaFormats.DecodePath.FFPEG -> decodeViaFfmpeg(file, fmt)
            MediaFormats.DecodePath.UNSUPPORTED -> null
        }
    }

    // ---------- native BitmapFactory with safe subsampling ----------

    private fun decodeBitmapFile(file: File): DecodedImage? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val w = bounds.outWidth.toFloat(); val h = bounds.outHeight.toFloat()
            while (w / sample > MAX_DIM || h / sample > MAX_DIM || (w / sample) * (h / sample) * 4f > MAX_BYTES) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            if (bmp.config != Bitmap.Config.ARGB_8888) {
                val copy = bmp.copy(Bitmap.Config.ARGB_8888, false)
                if (copy != null) { if (copy !== bmp) bmp.recycle(); bmp = copy }
            }
            // preserve camera orientation (EXIF) for JPEG/WebP/TIFF-ish sources
            bmp = applyExifOrientation(file, bmp)
            val alpha = bmp.hasAlpha() || file.extension.lowercase() == "png"
            if (alpha && !bmp.hasAlpha()) {
                val copy = bmp.copy(Bitmap.Config.ARGB_8888, true)
                if (copy != null) { if (copy !== bmp) bmp.recycle(); bmp = copy }
            }
            DecodedImage(bmp, alpha, null)
        } catch (t: Throwable) { null }
    }

    /** Rotate/flip a bitmap to match its EXIF orientation tag. */
    fun applyExifOrientation(file: File, bmp: Bitmap): Bitmap {
        return try {
            val exif = android.media.ExifInterface(file.absolutePath)
            val orient = exif.getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            )
            val m = Matrix()
            when (orient) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                else -> return bmp
            }
            val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (out !== bmp) bmp.recycle()
            out
        } catch (_: Throwable) { bmp }
    }

    // ---------- ImageDecoder path (API 28+): HEIC, AVIF-on-12+, animated WebP ----------

    private fun decodeWithImageDecoder(context: Context, file: File, fmt: MediaFormats.FormatInfo): DecodedImage? {
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val src = android.graphics.ImageDecoder.createSource(file)
                var animated = false
                val drawable = android.graphics.ImageDecoder.decodeDrawable(src, object : android.graphics.ImageDecoder.OnHeaderDecodedListener {
                    override fun onHeaderDecoded(decoder: android.graphics.ImageDecoder, info: android.graphics.ImageDecoder.ImageInfo, source: android.graphics.ImageDecoder.Source) {
                        decoder.isMutableRequired = true
                        val sz = info.size
                        val iw = sz.width.toInt()
                        val ih = sz.height.toInt()
                        if (iw > MAX_DIM || ih > MAX_DIM) {
                            val s = (max(iw, ih) / MAX_DIM).toInt()
                            decoder.setTargetSampleSize(s.coerceAtLeast(1))
                        }
                    }
                })
                if (drawable is android.graphics.drawable.AnimatedImageDrawable) {
                    animated = true
                    drawable.start()
                }
                if (animated) {
                    // For animated content provide frame extraction so playback is real everywhere
                    val frames = FFmpegBridge.extractFrames(file.absolutePath, framesDir(file).absolutePath, 12f, 180)
                    if (frames.isNotEmpty()) {
                        return DecodedImage(drawableToBitmap(drawable), true, frames)
                    }
                }
                val bmp = drawableToBitmap(drawable)
                return DecodedImage(bmp, bmp.hasAlpha(), null)
            } catch (_: Throwable) {
                // fall through to FFmpeg
            }
        }
        return decodeViaFfmpeg(file, fmt)
    }

    private fun drawableToBitmap(d: android.graphics.drawable.Drawable): Bitmap {
        val w = (d.intrinsicWidth).coerceAtLeast(1)
        val h = (d.intrinsicHeight).coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, c.width, c.height)
        d.draw(c)
        return bmp
    }

    // ---------- animated GIF/WebP ----------

    private fun decodeAnimatedOrStill(context: Context, file: File, fmt: MediaFormats.FormatInfo): DecodedImage? {
        // still fallback first frame
        var still: Bitmap? = decodeBitmapFile(file)?.bitmap
        if (still == null && Build.VERSION.SDK_INT >= 28) {
            still = try {
                val d = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(file))
                drawableToBitmap(d)
            } catch (_: Throwable) { null }
        }
        if (still == null) {
            // ffmpeg first frame
            val tmp = File(context.cacheDir, "giffirst_${System.currentTimeMillis()}.png")
            if (FFmpegBridge.extractFrameAt(file.absolutePath, tmp.absolutePath, 0)) {
                still = BitmapFactory.decodeFile(tmp.absolutePath)
                tmp.delete()
            }
        }
        if (still == null) return null
        // animation detection: GIF header or (WebP with ANIM/ANMF chunk or animated via probe)
        val frames = detectAnimated(file, fmt) ?: return DecodedImage(still, true, null)
        return DecodedImage(still, true, frames)
    }

    private fun detectAnimated(file: File, fmt: MediaFormats.FormatInfo): List<File>? {
        val dir = framesDir(file)
        val probe = FFmpegBridge.probe(file.absolutePath)
        val animated = when {
            fmt.id == "gif" -> {
                // GIF: check image count > 1 cheaply via ffmpeg frame extraction only when trailer present
                true
            }
            fmt.id == "webp" -> {
                val head = readHead(file, 64)
                String(head).contains("ANMF") || String(head).contains("ANIM")
            }
            else -> false
        }
        if (!animated) return null
        val frames = FFmpegBridge.extractFrames(file.absolutePath, dir.absolutePath, 12f, 180)
        return if (frames.size > 1) frames else null
    }

    fun framesDir(file: File): File =
        File(file.parentFile ?: file, file.nameWithoutExtension + "_frames")

    // ---------- SVG via androidsvg ----------

    private fun decodeSvg(context: Context, file: File): DecodedImage? {
        return try {
            val svg = com.caverock.androidsvg.SVG.getFromInputStream(file.inputStream()) ?: return null
            var w = svg.documentWidth.toInt().coerceAtLeast(1)
            var h = svg.documentHeight.toInt().coerceAtLeast(1)
            if (svg.documentWidth <= 0f || svg.documentHeight <= 0f) {
                // try viewBox
                val vb = svg.documentViewBox
                if (vb != null && vb.width() > 0 && vb.height() > 0) {
                    w = vb.width().toInt(); h = vb.height().toInt()
                } else { w = 1024; h = 1024 }
            }
            var scale = 1f
            if (max(w, h) > MAX_DIM) scale = MAX_DIM / max(w, h)
            val bw = (w * scale).roundToInt().coerceAtLeast(1)
            val bh = (h * scale).roundToInt().coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.TRANSPARENT)
            svg.setDocumentWidth(bw.toFloat())
            svg.setDocumentHeight(bh.toFloat())
            svg.renderToCanvas(canvas)
            DecodedImage(bmp, true, null)
        } catch (t: Throwable) {
            // Some SVGs fail in androidsvg — try ffmpeg rasterization
            decodeViaFfmpeg(file, MediaFormats.byId("png") ?: return null)
        }
    }

    // ---------- ICO parser (largest PNG/BMP entry) ----------

    private fun decodeIco(file: File): DecodedImage? {
        return try {
            val bytes = file.readBytes()
            if (bytes.size < 6) return null
            val type = (bytes[2].toInt() and 0xFF) or ((bytes[3].toInt() and 0xFF) shl 8)
            if (type != 1) return null // not ICO
            val count = (bytes[4].toInt() and 0xFF) or ((bytes[5].toInt() and 0xFF) shl 8)
            var bestOffset = -1; var bestSize = 0
            for (i in 0 until count) {
                val e = 6 + i * 16
                if (e + 16 > bytes.size) break
                val w = bytes[e].toInt() and 0xFF
                val h = bytes[e + 1].toInt() and 0xFF
                val size = (bytes[e + 8].toInt() and 0xFF) or ((bytes[e + 9].toInt() and 0xFF) shl 8) or
                        ((bytes[e + 10].toInt() and 0xFF) shl 16) or ((bytes[e + 11].toInt() and 0xFF) shl 24)
                val off = (bytes[e + 12].toInt() and 0xFF) or ((bytes[e + 13].toInt() and 0xFF) shl 8) or
                        ((bytes[e + 14].toInt() and 0xFF) shl 16) or ((bytes[e + 15].toInt() and 0xFF) shl 24)
                val dim = (if (w == 0) 256 else w) * (if (h == 0) 256 else h)
                if (dim > bestSize && off in bytes.indices && size > 0 && off + size <= bytes.size) {
                    bestSize = dim; bestOffset = off
                }
            }
            if (bestOffset < 0) return null
            val entry = bytes.copyOfRange(bestOffset, bestOffset + (0.coerceAtLeast(bytes.size - bestOffset)))
            // PNG entry?
            var bmp: Bitmap? = null
            if (entry.size > 8 && entry[0] == 0x89.toByte() && entry[1] == 'P'.code.toByte()) {
                bmp = BitmapFactory.decodeByteArray(entry, 0, entry.size)
            }
            if (bmp == null) {
                // BMP/DIB entry: ico DIB has no file header and AND mask; decode via manual construction
                bmp = decodeIcoDib(entry)
            }
            if (bmp == null) return null
            DecodedImage(bmp, true, null)
        } catch (_: Throwable) { null }
    }

    private fun decodeIcoDib(entry: ByteArray): Bitmap? {
        return try {
            if (entry.size < 40) return null
            val bb = ByteArrayInputStream(entry)
            val hdr = ByteArray(40)
            bb.read(hdr)
            fun le32(o: Int) = (hdr[o].toInt() and 0xFF) or ((hdr[o + 1].toInt() and 0xFF) shl 8) or ((hdr[o + 2].toInt() and 0xFF) shl 16) or ((hdr[o + 3].toInt() and 0xFF) shl 24)
            fun le16(o: Int) = (hdr[o].toInt() and 0xFF) or ((hdr[o + 1].toInt() and 0xFF) shl 8)
            val w = le32(4)
            var h = le32(8)
            val bpp = le16(14)
            if (w <= 0 || h <= 0) return null
            h = h / 2 // includes AND mask
            val pixels = IntArray(w * h)
            val rowBytes = ((w * bpp + 31) / 32) * 4
            when (bpp) {
                32 -> {
                    for (y in 0 until h) {
                        for (x in 0 until w) {
                            val o = 40 + ((h - 1 - y) * rowBytes) + x * 4
                            if (o + 3 >= entry.size) continue
                            val b = entry[o].toInt() and 0xFF
                            val g = entry[o + 1].toInt() and 0xFF
                            val r = entry[o + 2].toInt() and 0xFF
                            val a = entry[o + 3].toInt() and 0xFF
                            pixels[y * w + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
                24 -> {
                    for (y in 0 until h) {
                        for (x in 0 until w) {
                            val o = 40 + ((h - 1 - y) * rowBytes) + x * 3
                            if (o + 2 >= entry.size) continue
                            val b = entry[o].toInt() and 0xFF
                            val g = entry[o + 1].toInt() and 0xFF
                            val r = entry[o + 2].toInt() and 0xFF
                            pixels[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
                else -> return null
            }
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) { null }
    }

    // ---------- FFmpeg fallback (TIFF / EXR / HDR / AVIF / HEIC / anything decodable) ----------

    private fun decodeViaFfmpeg(file: File, fmt: MediaFormats.FormatInfo): DecodedImage? {
        if (!FFmpegBridge.isAvailable()) return null
        val out = File(file.parentFile ?: file, file.nameWithoutExtension + "_conv.png")
        if (out.exists()) out.delete()
        val ok = if (fmt.id == "exr" || fmt.id == "hdr") {
            FFmpegBridge.toneMapToPng(file.absolutePath, out.absolutePath)
        } else {
            FFmpegBridge.convertImageToPng(file.absolutePath, out.absolutePath)
        }
        if (!ok) return null
        val bmp = BitmapFactory.decodeFile(out.absolutePath)
        out.delete()
        if (bmp == null) return null
        return DecodedImage(bmp, bmp.hasAlpha(), null)
    }

    // ---------- texture-safe bitmap for GL upload ----------

    /** Scale to power-of-two-ish bound accepted by GL and rotate by [rotationDeg]. */
    fun textureReady(bmp: Bitmap, rotationDeg: Float = 0f, maxTexSize: Int = 2048): Bitmap {
        var out = bmp
        val maxDim = max(out.width, out.height)
        if (maxDim > maxTexSize) {
            val s = maxTexSize.toFloat() / maxDim
            out = Bitmap.createScaledBitmap(out, (out.width * s).toInt().coerceAtLeast(1), (out.height * s).toInt().coerceAtLeast(1), true)
        }
        if (rotationDeg != 0f || false) {
            val m = Matrix().apply { postRotate(rotationDeg) }
            out = Bitmap.createBitmap(out, 0, 0, out.width, out.height, m, true)
        }
        return out
    }

    fun crop(bmp: Bitmap, l: Float, t: Float, r: Float, b: Float): Bitmap {
        val x = (l.coerceIn(0f, 0.99f) * bmp.width).toInt()
        val y = (t.coerceIn(0f, 0.99f) * bmp.height).toInt()
        val w = ((r.coerceIn(0.01f, 1f) - l.coerceIn(0f, 0.99f)) * bmp.width).toInt().coerceAtLeast(1)
        val h = ((b.coerceIn(0.01f, 1f) - t.coerceIn(0f, 0.99f)) * bmp.height).toInt().coerceAtLeast(1)
        return Bitmap.createBitmap(bmp, x.coerceIn(0, bmp.width - 1), y.coerceIn(0, bmp.height - 1), w.coerceAtMost(bmp.width - x), h.coerceAtMost(bmp.height - y))
    }

    fun flip(bmp: Bitmap, h: Boolean, v: Boolean): Bitmap {
        if (!h && !v) return bmp
        val m = Matrix().apply { postScale(if (h) -1f else 1f, if (v) -1f else 1f) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    /** Compress to png/jpg/webp preserving alpha where the format supports it. */
    fun saveBitmap(bmp: Bitmap, format: String, quality: Int, dst: File): Boolean {
        dst.parentFile?.mkdirs()
        return try {
            val fmt = when (format.lowercase()) {
                "jpg", "jpeg" -> Bitmap.CompressFormat.JPEG
                "webp" -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                "webp_lossless" -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                else -> Bitmap.CompressFormat.PNG
            }
            val q = quality.coerceIn(1, 100)
            dst.outputStream().use { bmp.compress(fmt, q, it) }
            dst.length() > 0
        } catch (_: Throwable) { false }
    }
}
