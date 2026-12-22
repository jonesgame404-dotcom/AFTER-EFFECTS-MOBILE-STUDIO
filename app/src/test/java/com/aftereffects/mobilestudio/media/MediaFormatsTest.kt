package com.aftereffects.mobilestudio.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaFormatsTest {

    private fun bytes(vararg ints: Int) = ByteArray(ints.size) { ints[it].toByte() }

    @Test
    fun sniffJpeg() {
        assertEquals("jpeg", MediaFormats.sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0, 0, 0)))
    }

    @Test
    fun sniffPng() {
        assertEquals("png", MediaFormats.sniff(bytes(0x89, 'P'.code, 'N'.code, 'G'.code, 0x0D, 0x0A, 0x1A, 0x0A)))
    }

    @Test
    fun sniffGif() {
        assertEquals("gif", MediaFormats.sniff("GIF89a".toByteArray()))
    }

    @Test
    fun sniffBmp() {
        assertEquals("bmp", MediaFormats.sniff(bytes('B'.code, 'M'.code, 0, 0, 0, 0)))
    }

    @Test
    fun sniffWebp() {
        val head = ByteArray(16)
        "RIFF".toByteArray().copyInto(head, 0)
        "WEBP".toByteArray().copyInto(head, 8)
        assertEquals("webp", MediaFormats.sniff(head))
    }

    @Test
    fun sniffAvi() {
        val head = ByteArray(16)
        "RIFF".toByteArray().copyInto(head, 0)
        "AVI ".toByteArray().copyInto(head, 8)
        assertEquals("avi", MediaFormats.sniff(head))
    }

    @Test
    fun sniffWav() {
        val head = ByteArray(16)
        "RIFF".toByteArray().copyInto(head, 0)
        "WAVE".toByteArray().copyInto(head, 8)
        assertEquals("wav", MediaFormats.sniff(head))
    }

    @Test
    fun sniffMkv() {
        assertEquals("mkv", MediaFormats.sniff(bytes(0x1A, 0x45, 0xDF, 0xA3, 0, 0)))
    }

    @Test
    fun sniffMp4() {
        val head = ByteArray(16)
        byteArrayOf(0, 0, 0, 0x18).copyInto(head, 0)
        "ftypisom".toByteArray().copyInto(head, 4)
        assertEquals("mp4", MediaFormats.sniff(head))
    }

    @Test
    fun sniffAvif() {
        val head = ByteArray(16)
        byteArrayOf(0, 0, 0, 0x18).copyInto(head, 0)
        "ftypavif".toByteArray().copyInto(head, 4)
        assertEquals("avif", MediaFormats.sniff(head))
    }

    @Test
    fun sniffHeic() {
        val head = ByteArray(16)
        byteArrayOf(0, 0, 0, 0x18).copyInto(head, 0)
        "ftypheic".toByteArray().copyInto(head, 4)
        assertEquals("heic", MediaFormats.sniff(head))
    }

    @Test
    fun sniffMov() {
        val head = ByteArray(16)
        byteArrayOf(0, 0, 0, 0x18).copyInto(head, 0)
        "ftypqt  ".toByteArray().copyInto(head, 4)
        assertEquals("mov", MediaFormats.sniff(head))
    }

    @Test
    fun sniffTiff() {
        assertEquals("tiff", MediaFormats.sniff(bytes('I'.code, 'I'.code, 0x2A, 0)))
        assertEquals("tiff", MediaFormats.sniff(bytes('M'.code, 'M'.code, 0, 0x2A)))
    }

    @Test
    fun sniffIco() {
        assertEquals("ico", MediaFormats.sniff(bytes(0, 0, 1, 0, 1, 0)))
    }

    @Test
    fun sniffExr() {
        assertEquals("exr", MediaFormats.sniff(bytes(0x76, 0x2F, 0x31, 0x01, 0, 0)))
    }

    @Test
    fun sniffHdr() {
        assertEquals("hdr", MediaFormats.sniff("#?RADIANCE\n".toByteArray()))
    }

    @Test
    fun sniffSvg() {
        assertEquals("svg", MediaFormats.sniff("<?xml version=\"1.0\"?><svg xmlns".toByteArray()))
    }

    @Test
    fun sniffMpegTs() {
        assertEquals("mpegts", MediaFormats.sniff(bytes(0x47, 0x40, 0x00, 0x10)))
    }

    @Test
    fun sniffUnknown() {
        assertEquals("unknown", MediaFormats.sniff(bytes(0x7F, 0x11, 0x22, 0x33, 0x44)))
    }

    @Test
    fun resolvePrefersMagicOverExtension() {
        // PNG bytes named .mp4 must resolve as png
        val png = bytes(0x89, 'P'.code, 'N'.code, 'G'.code, 0x0D, 0x0A, 0x1A, 0x0A)
        assertEquals("png", MediaFormats.resolve(png, "video.mp4")?.id)
    }

    @Test
    fun resolveFallsBackToExtension() {
        val junk = bytes(0x11, 0x22, 0x33)
        assertEquals("tiff", MediaFormats.resolve(junk, "photo.tiff")?.id)
        assertEquals("webm", MediaFormats.resolve(junk, "movie.webm")?.id)
    }

    @Test
    fun resolveUnknownIsNull() {
        assertNull(MediaFormats.resolve(bytes(0x11), "file.qqq"))
    }

    @Test
    fun kindHelpers() {
        assertTrue(MediaFormats.isImage("png"))
        assertTrue(MediaFormats.isImage("gif"))
        assertTrue(MediaFormats.isVideo("mp4"))
        assertTrue(MediaFormats.isVideo("avi"))
        assertTrue(MediaFormats.isAudio("mp3"))
    }

    @Test
    fun everyDeclaredFormatHasDecoderExceptUnsupported() {
        for (f in MediaFormats.ALL) {
            assertNotNull(f.decode)
            assertTrue(f.exts.isNotEmpty())
        }
    }

    @Test
    fun unsupportedMessageListsFormats() {
        val msg = MediaFormats.unsupportedMessage("x.qqq")
        assertTrue(msg.contains("JPG"))
        assertTrue(msg.contains("MP4"))
        assertTrue(msg.contains("x.qqq"))
    }

    @Test
    fun coverTheUserRequestedImageFormats() {
        val required = listOf("jpeg", "png", "webp", "gif", "bmp", "tiff", "heic", "svg", "ico", "avif", "exr", "hdr")
        for (id in required) {
            assertNotNull("missing format: $id", MediaFormats.byId(id))
        }
    }

    @Test
    fun coverTheUserRequestedVideoFormats() {
        val required = listOf("mp4", "mov", "mkv", "avi", "3gp", "mpegts", "mpeg")
        for (id in required) {
            assertNotNull("missing format: $id", MediaFormats.byId(id))
        }
        // m4v is an alias of mp4 ext list
        assertNotNull(MediaFormats.byExtension("m4v"))
        assertNotNull(MediaFormats.byExtension("mpg"))
    }

    @Test
    fun planeSizePreservesAspectLandscape() {
        val (w, h) = MediaFormats.planeSizeFor(1920, 1080)
        assertEquals(1f, h, 1e-6f)
        assertEquals(1920f / 1080f, w, 1e-6f)
    }

    @Test
    fun planeSizePreservesAspectPortrait() {
        val (w, h) = MediaFormats.planeSizeFor(1080, 1920)
        assertEquals(1f, w, 1e-6f)
        assertEquals(1920f / 1080f, h, 1e-6f)
    }

    @Test
    fun planeSizeHandlesSquareAndZero() {
        val (w, h) = MediaFormats.planeSizeFor(500, 500)
        assertEquals(1f, w, 1e-6f)
        assertEquals(1f, h, 1e-6f)
        val (w2, h2) = MediaFormats.planeSizeFor(100, 0) // degenerate -> 16:9
        assertEquals(16f / 9f, w2 / h2, 1e-6f)
    }
}
