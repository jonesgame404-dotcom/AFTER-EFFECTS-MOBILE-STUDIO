package com.aftereffects.mobilestudio.media

/**
 * Media format registry: magic-byte sniffing, capability declarations and error messages.
 * Pure Kotlin (no Android) so it is unit-testable on the JVM.
 */
object MediaFormats {

    /**
     * Plane dimensions (w, h) for a media plane with the given pixel size:
     * longest side = 1, aspect preserved. Pure — unit tested.
     */
    fun planeSizeFor(width: Int, height: Int): Pair<Float, Float> {
        val aspect = if (height > 0) width.toFloat() / height.toFloat() else 16f / 9f
        return if (aspect >= 1f) aspect to 1f else 1f to 1f / aspect
    }

    /** How a format is decoded on this app. */
    enum class DecodePath { NATIVE, IMAGE_DECODER, SVG_LIB, FFPEG, FRAMES, UNSUPPORTED }

    data class FormatInfo(
        val id: String,
        val label: String,
        val exts: List<String>,
        val kind: String,                 // "image" | "video" | "animated"
        val decode: DecodePath,
        val note: String = ""
    )

    val ALL: List<FormatInfo> = listOf(
        // ---- images ----
        FormatInfo("jpeg", "JPEG", listOf("jpg", "jpeg"), "image", DecodePath.NATIVE),
        FormatInfo("png", "PNG", listOf("png"), "image", DecodePath.NATIVE, "16-bit PNG down-converted to 8-bit RGBA"),
        FormatInfo("webp", "WebP", listOf("webp"), "image", DecodePath.NATIVE, "animated WebP plays on Android 9+"),
        FormatInfo("gif", "GIF", listOf("gif"), "animated", DecodePath.FRAMES, "animated GIF plays via extracted frames"),
        FormatInfo("bmp", "BMP", listOf("bmp"), "image", DecodePath.NATIVE),
        FormatInfo("tiff", "TIFF", listOf("tif", "tiff"), "image", DecodePath.FFPEG),
        FormatInfo("heic", "HEIC/HEIF", listOf("heic", "heif"), "image", DecodePath.IMAGE_DECODER, "native on Android 10+; FFmpeg fallback below"),
        FormatInfo("svg", "SVG", listOf("svg"), "image", DecodePath.SVG_LIB, "rasterized at target resolution"),
        FormatInfo("ico", "ICO", listOf("ico"), "image", DecodePath.NATIVE, "largest PNG/BMP entry selected"),
        FormatInfo("avif", "AVIF", listOf("avif"), "image", DecodePath.IMAGE_DECODER, "native on Android 12+; FFmpeg (dav1d) fallback below"),
        FormatInfo("exr", "OpenEXR", listOf("exr"), "image", DecodePath.FFPEG, "tone-mapped to 8-bit RGBA"),
        FormatInfo("hdr", "Radiance HDR", listOf("hdr"), "image", DecodePath.FFPEG, "tone-mapped to 8-bit RGBA"),
        // ---- video ----
        FormatInfo("mp4", "MP4", listOf("mp4", "m4v"), "video", DecodePath.NATIVE),
        FormatInfo("mov", "MOV/QuickTime", listOf("mov", "qt"), "video", DecodePath.NATIVE, "legacy codecs normalized via FFmpeg"),
        FormatInfo("mkv", "Matroska MKV", listOf("mkv"), "video", DecodePath.NATIVE),
        FormatInfo("webm", "WebM", listOf("webm"), "video", DecodePath.NATIVE),
        FormatInfo("avi", "AVI", listOf("avi"), "video", DecodePath.FFPEG, "normalized to MP4 on import"),
        FormatInfo("3gp", "3GP", listOf("3gp", "3g2"), "video", DecodePath.NATIVE),
        FormatInfo("mpegts", "MPEG-TS", listOf("ts", "m2ts", "mts"), "video", DecodePath.NATIVE),
        FormatInfo("mpeg", "MPEG/MPEG-PS", listOf("mpg", "mpeg", "mpe", "vob"), "video", DecodePath.FFPEG, "normalized to MP4 on import"),
        FormatInfo("wmv", "WMV/ASF", listOf("wmv", "asf"), "video", DecodePath.FFPEG, "normalized to MP4 on import"),
        FormatInfo("flv", "FLV", listOf("flv"), "video", DecodePath.FFPEG, "normalized to MP4 on import"),
        FormatInfo("ogv", "Ogg Video", listOf("ogv", "ogg"), "video", DecodePath.FFPEG, "normalized to MP4 on import"),
        // ---- audio (imported with video, exported/muxed) ----
        FormatInfo("mp3", "MP3 Audio", listOf("mp3"), "audio", DecodePath.NATIVE),
        FormatInfo("wav", "WAV Audio", listOf("wav"), "audio", DecodePath.NATIVE),
        FormatInfo("aac", "AAC Audio", listOf("aac", "m4a"), "audio", DecodePath.NATIVE),
        FormatInfo("flac", "FLAC Audio", listOf("flac"), "audio", DecodePath.FFPEG),
    )

    private val byId = ALL.associateBy { it.id }
    private val byExt = HashMap<String, FormatInfo>().apply {
        for (f in ALL) for (e in f.exts) put(e, f)
    }

    fun byExtension(ext: String): FormatInfo? = byExt[ext.lowercase().removePrefix(".")]
    fun byId(id: String): FormatInfo? = byId[id]

    /** Sniff the container/codec from magic bytes. `head` needs >= 16 bytes (fewer tolerated). */
    fun sniff(head: ByteArray): String {
        if (head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()) return "jpeg"
        if (head.size >= 8 && head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() && head[2] == 'N'.code.toByte() && head[3] == 'G'.code.toByte()) return "png"
        if (head.size >= 6 && head[0] == 'G'.code.toByte() && head[1] == 'I'.code.toByte() && head[2] == 'F'.code.toByte()) return "gif"
        if (head.size >= 2 && head[0] == 'B'.code.toByte() && head[1] == 'M'.code.toByte()) return "bmp"
        if (head.size >= 4 && head[0] == 'R'.code.toByte() && head[1] == 'I'.code.toByte() && head[2] == 'F'.code.toByte() && head[3] == 'F'.code.toByte()) {
            if (head.size >= 12 && head[8] == 'W'.code.toByte() && head[9] == 'E'.code.toByte() && head[10] == 'B'.code.toByte() && head[11] == 'P'.code.toByte()) return "webp"
            if (head.size >= 12 && head[8] == 'W'.code.toByte() && head[9] == 'A'.code.toByte() && head[10] == 'V'.code.toByte() && head[11] == 'E'.code.toByte()) return "wav"
            return "avi" // RIFF/AVI
        }
        if (head.size >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() && head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()) return "mkv" // EBML (mkv/webm)
        if (head.size >= 12 && head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() && head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte()) {
            val brand = String(head, 8, minOf(4, head.size - 8), Charsets.US_ASCII)
            return when {
                brand.startsWith("avif") || brand.startsWith("avis") -> "avif"
                brand.startsWith("heic") || brand.startsWith("heix") || brand.startsWith("hevc") || brand.startsWith("mif1") || brand.startsWith("msf1") -> "heic"
                brand.startsWith("qt  ") -> "mov"
                else -> "mp4"
            }
        }
        if (head.size >= 6 && head[0] == 0.toByte() && head[1] == 0.toByte() && head[2] == 1.toByte() && head[3] == 0.toByte()) return "ico"
        if (head.size >= 4 && head[0] == 'I'.code.toByte() && head[1] == 'I'.code.toByte() && (head[2] == 0x2A.toByte())) return "tiff"
        if (head.size >= 4 && head[0] == 'M'.code.toByte() && head[1] == 'M'.code.toByte() && head[2] == 0.toByte() && head[3] == 0x2A.toByte()) return "tiff"
        if (head.size >= 7 && head[0] == 0x76.toByte() && head[1] == 0x2F.toByte() && head[2] == 0x31.toByte() && head[3] == 0x01.toByte()) return "exr" // ?\x2F\x31\x01
        if (head.size >= 4 && head[0] == 0x76.toByte() && head[1] == 0x2F.toByte()) return "exr"
        if (head.size >= 10 && head[0] == '#'.code.toByte() && head[1] == '?'.code.toByte() && head[2] == 'R'.code.toByte() && head[3] == 'A'.code.toByte()) return "hdr"
        if (head.size >= 4 && head[0] == 'O'.code.toByte() && head[1] == 'g'.code.toByte() && head[2] == 'g'.code.toByte() && head[3] == 'S'.code.toByte()) return "ogv"
        if (head.size >= 4 && head[0] == 'F'.code.toByte() && head[1] == 'L'.code.toByte() && head[2] == 'V'.code.toByte()) return "flv"
        if (head.size >= 4 && head[0] == 0x30.toByte() && head[1] == 0x26.toByte() && head[2] == 0xB2.toByte() && head[3] == 0x75.toByte()) return "wmv" // ASF
        if (head.size >= 3 && head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) return "mp3"
        if (head.size >= 4 && head[0] == 0xFF.toByte() && (head[1].toInt() and 0xF0) == 0xF0) return "mp3" // ADTS/AAC or MPEG audio frame
        if (head.size >= 12 && head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() && head[6] == 'y'.code.toByte()) return "mp4"
        if (head.size >= 4 && head[0] == 0x47.toByte()) return "mpegts" // 0x47 sync byte
        if (head.size >= 4 && head[0] == 0x00.toByte() && head[1] == 0x00.toByte() && head[2] == 0x01.toByte() && (head[3].toInt() and 0xF0) == 0xE0) return "mpeg" // MPEG-PS pack/seq
        if (head.size >= 5 && head[0] == '<'.code.toByte()) {
            val s = String(head, 0, minOf(head.size, 256), Charsets.US_ASCII).lowercase()
            if (s.contains("<svg") || s.contains("<?xml")) return "svg"
        }
        return "unknown"
    }

    /**
     * Resolve the format for a file: magic bytes first, extension as fallback.
     * Returns null if neither matches a known format.
     */
    fun resolve(head: ByteArray, fileName: String): FormatInfo? {
        val sniffed = sniff(head)
        byId(sniffed)?.let { return it }
        val ext = fileName.substringAfterLast('.', "")
        return byExtension(ext)
    }

    fun isImage(id: String) = byId[id]?.kind == "image" || byId[id]?.kind == "animated"
    fun isVideo(id: String) = byId[id]?.kind == "video"
    fun isAudio(id: String) = byId[id]?.kind == "audio"

    fun unsupportedMessage(fileName: String): String =
        "Unsupported or unrecognized media format: \"$fileName\".\n\n" +
        "Supported images: JPG, PNG (with alpha), WebP, GIF (animated), BMP, TIFF, HEIC/HEIF, SVG, ICO, AVIF, EXR, HDR.\n" +
        "Supported video: MP4, MOV, MKV, WebM, AVI, 3GP, M4V, MPEG/MPG, TS, WMV, FLV, OGV, animated GIF.\n" +
        "The file could not be recognized by its content or extension."

    fun corruptMessage(fileName: String, detail: String = ""): String =
        "The media file \"$fileName\" could not be decoded — it appears corrupted or uses an unsupported codec." +
        if (detail.isNotBlank()) "\n\nDetails: $detail" else ""
}
