package com.aftereffects.mobilestudio.media

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Defensive wrapper around FFmpeg (ffmpeg-kit). Every entry point is failure-safe:
 * returns null/false with a human-readable error instead of crashing. Heavy work runs
 * on a background executor.
 */
object FFmpegBridge {

    data class ProbeResult(
        val durationMs: Long,
        val hasVideo: Boolean,
        val hasAudio: Boolean,
        val width: Int,
        val height: Int,
        val videoCodec: String,
        val audioCodec: String
    )

    @Volatile private var available: Boolean? = null
    @Volatile private var lastError: String = ""
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "ffmpeg-io").apply { isDaemon = true } }

    fun isAvailable(): Boolean {
        available?.let { return it }
        return try {
            com.arthenica.ffmpegkit.FFmpegKitConfig.setLogLevel(com.arthenica.ffmpegkit.LogLevel.AV_LOG_ERROR)
            available = true
            true
        } catch (t: Throwable) {
            lastError = t.message ?: "FFmpeg native library failed to load"
            available = false
            false
        }
    }

    fun error(): String = lastError

    fun runAsync(work: () -> Unit) { io.execute { try { work() } catch (_: Throwable) {} } }

    /** Probe streams/duration. Returns null when FFmpeg can't read the file. */
    fun probe(path: String): ProbeResult? {
        if (!isAvailable()) return null
        return try {
            val session = com.arthenica.ffmpegkit.FFprobeKit.getMediaInformation(path)
            val info = session.mediaInformation ?: run {
                lastError = session.failStackTrace?.take(200) ?: "no media information"
                return null
            }
            var dur = (info.duration ?: "0").toLongOrNull() ?: 0L
            if (dur <= 0) dur = 0L
            var hasV = false; var hasA = false
            var w = 0; var h = 0; var vc = ""; var ac = ""
            for (s in info.streams ?: emptyList()) {
                when (s.type?.lowercase()) {
                    "video" -> {
                        if (!hasV) {
                            hasV = true
                            w = (s.width ?: "0").toIntOrNull() ?: 0
                            h = (s.height ?: "0").toIntOrNull() ?: 0
                            vc = s.codec ?: ""
                        }
                    }
                    "audio" -> { if (!hasA) { hasA = true; ac = s.codec ?: "" } }
                }
            }
            ProbeResult(dur, hasV, hasA, w, h, vc, ac)
        } catch (t: Throwable) {
            lastError = t.message ?: "probe failed"
            null
        }
    }

    private fun exec(args: List<String>): Boolean {
        if (!isAvailable()) return false
        return try {
            val session = com.arthenica.ffmpegkit.FFmpegKit.executeWithArguments(args.toTypedArray())
            val ok = com.arthenica.ffmpegkit.ReturnCode.isSuccess(session.returnCode)
            if (!ok) lastError = (session.failStackTrace ?: "ffmpeg exit ${session.returnCode}").take(300)
            ok
        } catch (t: Throwable) {
            lastError = t.message ?: "ffmpeg execution failed"
            false
        }
    }

    fun cancelAll() {
        try { com.arthenica.ffmpegkit.FFmpegKitConfig.cancel() } catch (_: Throwable) {}
    }

    /** Convert any decodable image (TIFF/EXR/HDR/AVIF/HEIC/...) to PNG. */
    fun convertImageToPng(src: String, dst: String, maxDim: Int = 4096): Boolean {
        File(dst).parentFile?.mkdirs()
        return exec(listOf(
            "-y", "-i", src,
            "-vf", "scale='min($maxDim,iw)':'min($maxDim,ih)':force_original_aspect_ratio=decrease",
            "-pix_fmt", "rgba",
            "-frames:v", "1", dst
        ))
    }

    /** Tone-map HDR/EXR (high bit depth) to 8-bit PNG. */
    fun toneMapToPng(src: String, dst: String, maxDim: Int = 4096): Boolean {
        File(dst).parentFile?.mkdirs()
        return exec(listOf(
            "-y", "-i", src,
            "-vf", "scale='min($maxDim,iw)':'min($maxDim,ih)':force_original_aspect_ratio=decrease,format=rgba,zscale=t=linear:npl=100,tonemap=hable:desat=0,zscale=t=bt709:m=bt709:r=tv,format=rgba",
            "-frames:v", "1", dst
        )) || convertImageToPng(src, dst, maxDim) // fallback without tonemap filter chain
    }

    /** Extract frames from video/animated image to PNG sequence. */
    fun extractFrames(src: String, dstDir: String, fps: Float, maxFrames: Int = 240): List<File> {
        val dir = File(dstDir)
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val pattern = File(dir, "f_%05d.png").absolutePath
        val ok = exec(listOf(
            "-y", "-i", src,
            "-vf", "fps=${fps.coerceIn(0.5f, 60f)}",
            "-frames:v", maxFrames.toString(),
            pattern
        ))
        return if (ok) (dir.listFiles { f -> f.name.startsWith("f_") && f.name.endsWith(".png") }?.sortedBy { it.name } ?: emptyList()) else emptyList()
    }

    /** Extract a single frame (thumbnail / poster). */
    fun extractFrameAt(src: String, dst: String, timeMs: Long): Boolean {
        File(dst).parentFile?.mkdirs()
        val t = (timeMs.coerceAtLeast(0) / 1000.0)
        return exec(listOf("-y", "-ss", String.format("%.3f", t), "-i", src, "-frames:v", "1", "-q:v", "2", dst))
    }

    /**
     * Normalize any video to H.264/AAC MP4 that ExoPlayer + Android can play.
     * [onProgress] receives 0..1 based on encoded time vs probed duration.
     */
    @Volatile var transcodeProgress: Float = 0f

    fun transcodeToMp4(src: String, dst: String, maxDurationMs: Long = 0, onProgress: ((Float) -> Unit)? = null): Boolean {
        File(dst).parentFile?.mkdirs()
        transcodeProgress = 0f
        val info = probe(src)
        val totalMs = (info?.durationMs ?: 0L).coerceAtLeast(1L)
        val listener: (com.arthenica.ffmpegkit.Statistics) -> Unit = { st ->
            try {
                val p = (st.time.toFloat() / totalMs).coerceIn(0f, 1f)
                transcodeProgress = p
                onProgress?.invoke(p)
            } catch (_: Throwable) {}
        }
        return try {
            if (!isAvailable()) return false
            com.arthenica.ffmpegkit.FFmpegKitConfig.enableStatisticsCallback { s -> listener(s) }
            val args = mutableListOf(
                "-y", "-i", src,
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
                "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", "160k",
                "-movflags", "+faststart"
            )
            if (maxDurationMs > 0) { args.add("-t"); args.add(String.format("%.3f", maxDurationMs / 1000.0)) }
            args.add(dst)
            val ok = exec(args)
            if (!ok) {
                // fallback without audio (some sources have broken audio streams)
                exec(listOf("-y", "-i", src, "-an", "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-movflags", "+faststart", dst))
            } else true
        } catch (t: Throwable) {
            lastError = t.message ?: "transcode failed"
            false
        } finally {
            try { com.arthenica.ffmpegkit.FFmpegKitConfig.enableStatisticsCallback(null) } catch (_: Throwable) {}
            transcodeProgress = 1f
        }
    }

    /** Encode a PNG sequence to MP4 (libx264) — used for animated image → video. */
    fun framesToMp4(framesDir: String, dst: String, fps: Float): Boolean =
        exec(listOf("-y", "-framerate", fps.toString(), "-i", "$framesDir/f_%05d.png", "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-movflags", "+faststart", dst))

    /** Encode a PNG sequence to WebM (libvpx-vp9 / vp8 fallback). */
    fun framesToWebM(framesDir: String, dst: String, fps: Float, bitrateMbps: Float): Boolean {
        val br = "${bitrateMbps.coerceIn(0.5f, 80f)}M"
        return exec(listOf("-y", "-framerate", fps.toString(), "-i", "$framesDir/f_%05d.png", "-c:v", "libvpx-vp9", "-b:v", br, "-pix_fmt", "yuv420p", "-row-mt", "1", dst))
            || exec(listOf("-y", "-framerate", fps.toString(), "-i", "$framesDir/f_%05d.png", "-c:v", "libvpx", "-b:v", br, "-pix_fmt", "yuv420p", dst))
    }

    /** Re-encode an exported MP4 to WebM (video only). */
    fun mp4ToWebM(src: String, dst: String, bitrateMbps: Float): Boolean {
        val br = "${bitrateMbps.coerceIn(0.5f, 80f)}M"
        return exec(listOf("-y", "-i", src, "-c:v", "libvpx-vp9", "-b:v", br, "-pix_fmt", "yuv420p", "-row-mt", "1", "-an", dst))
            || exec(listOf("-y", "-i", src, "-c:v", "libvpx", "-b:v", br, "-pix_fmt", "yuv420p", "-an", dst))
    }

    /** Mux an audio track into a silent video export. */
    fun muxAudio(videoPath: String, audioSrc: String, dst: String): Boolean =
        exec(listOf("-y", "-i", videoPath, "-i", audioSrc, "-map", "0:v:0", "-map", "1:a:0?", "-c:v", "copy", "-c:a", "aac", "-shortest", dst))

    /** Extract audio track (for export muxing). */
    fun extractAudio(src: String, dst: String): Boolean =
        exec(listOf("-y", "-i", src, "-vn", "-c:a", "aac", "-b:a", "192k", dst))
}
