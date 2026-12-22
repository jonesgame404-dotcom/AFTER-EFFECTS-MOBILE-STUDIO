package com.aftereffects.mobilestudio.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.File

/**
 * Video import pipeline: probe, normalize un-playable containers via FFmpeg to MP4,
 * generate thumbnails and validate files. All heavy work is background-safe.
 */
object VideoMedia {

    data class VideoAsset(
        val playbackFile: File,      // file ExoPlayer can play (normalized mp4 when needed)
        val originalFile: File,
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val hasAudio: Boolean,
        val thumbPath: String?,
        val formatId: String,
        val normalized: Boolean
    )

    /** Containers/codecs Android's MediaCodec+ExoPlayer handle directly. */
    private val NATIVE_CONTAINERS = setOf("mp4", "mov", "mkv", "mpegts", "3gp")

    sealed class ImportOutcome {
        data class Ready(val asset: VideoAsset) : ImportOutcome()
        data class Progress(val percent: Float, val stage: String) : ImportOutcome()
        data class Failure(val message: String) : ImportOutcome()
    }

    /**
     * Prepare a video file for playback. Synchronous (call from background thread).
     * [onProgress] reports normalization progress 0..1.
     */
    fun prepare(context: Context, file: File, onProgress: ((Float, String) -> Unit)? = null): ImportOutcome {
        val head = MediaImporter.readHead(file)
        if (head.isEmpty()) return ImportOutcome.Failure(MediaFormats.corruptMessage(file.name, "file is empty"))
        val info = MediaFormats.resolve(head, file.name)
            ?: return ImportOutcome.Failure(MediaFormats.unsupportedMessage(file.name))
        if (info.kind == "image") {
            return ImportOutcome.Failure("\"${file.name}\" is an image, not a video. Use Import Image instead.")
        }

        // Probe with Android first
        var width = 0; var height = 0; var duration = 0L
        try {
            val mmr = MediaMetadataRetriever()
            mmr.setDataSource(file.absolutePath)
            width = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            height = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            mmr.release()
        } catch (_: Throwable) {
            // native probe failed → likely needs normalization
            width = 0; height = 0; duration = 0L
        }

        val needsNormalize = width <= 0 || (info.id !in NATIVE_CONTAINERS && info.kind == "video")
        var playback = file
        var normalized = false

        if (needsNormalize && info.kind != "audio") {
            if (!FFmpegBridge.isAvailable()) {
                return ImportOutcome.Failure(
                    MediaFormats.corruptMessage(file.name, "This container/codec needs FFmpeg normalization, which is unavailable on this device.")
                )
            }
            onProgress?.invoke(0f, "Transcoding ${info.label} → MP4…")
            val dst = File(file.parentFile ?: context.filesDir, file.nameWithoutExtension + "_normalized.mp4")
            val ok = FFmpegBridge.transcodeToMp4(file.absolutePath, dst.absolutePath, 0L) { p -> onProgress?.invoke(p, "Transcoding… ${(p * 100).toInt()}%") }
            if (!ok || !dst.exists() || dst.length() < 1024) {
                return ImportOutcome.Failure(MediaFormats.corruptMessage(file.name, FFmpegBridge.error().ifBlank { "transcoding failed" }))
            }
            playback = dst
            normalized = true
            try {
                val mmr = MediaMetadataRetriever()
                mmr.setDataSource(playback.absolutePath)
                width = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: width
                height = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: height
                duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: duration
                mmr.release()
            } catch (_: Throwable) {}
        }

        if (width <= 0 && info.kind == "video") {
            return ImportOutcome.Failure(MediaFormats.corruptMessage(file.name, "no video stream found"))
        }

        // Audio presence (for export muxing)
        val probe = FFmpegBridge.probe(playback.absolutePath)
        val hasAudio = probe?.hasAudio == true

        if (duration <= 0) duration = probe?.durationMs ?: 0L

        // Thumbnail
        onProgress?.invoke(0.9f, "Generating thumbnail…")
        val thumb = generateThumb(playback, (duration / 10).coerceAtLeast(0))

        return ImportOutcome.Ready(VideoAsset(
            playbackFile = playback,
            originalFile = file,
            width = width, height = height,
            durationMs = duration,
            hasAudio = hasAudio,
            thumbPath = thumb,
            formatId = info.id,
            normalized = normalized
        ))
    }

    /** Generate a JPEG thumbnail at [timeMs]. */
    fun generateThumb(file: File, timeMs: Long): String? {
        return try {
            val out = File(file.parentFile ?: file, file.nameWithoutExtension + "_thumb.jpg")
            if (out.exists()) out.delete()
            val mmr = MediaMetadataRetriever()
            mmr.setDataSource(file.absolutePath)
            val bmp: Bitmap? = if (timeMs > 0) {
                mmr.getFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } else {
                mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: mmr.frameAtTime
            }
            mmr.release()
            if (bmp != null) {
                val scaled = if (bmp.width > 320) {
                    val s = 320f / bmp.width
                    Bitmap.createScaledBitmap(bmp, 320, (bmp.height * s).toInt().coerceAtLeast(1), true)
                } else bmp
                out.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                if (scaled !== bmp) scaled.recycle()
                bmp.recycle()
                out.absolutePath
            } else {
                // FFmpeg fallback
                if (FFmpegBridge.extractFrameAt(file.absolutePath, out.absolutePath, timeMs)) out.absolutePath else null
            }
        } catch (_: Throwable) { null }
    }

    /** Grab an exact-time frame as Bitmap (frame-by-frame preview). */
    fun frameAt(file: File, timeMs: Long): Bitmap? {
        return try {
            val mmr = MediaMetadataRetriever()
            mmr.setDataSource(file.absolutePath)
            val bmp = mmr.getFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
            mmr.release()
            bmp
        } catch (_: Throwable) { null }
    }

    /** Get an audio file usable for export muxing (source file itself if it has audio). */
    fun audioSource(asset: VideoAsset): File? = if (asset.hasAudio) asset.playbackFile else null
}
