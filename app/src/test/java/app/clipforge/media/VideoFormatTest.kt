package app.clipforge.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFormatTest {
    @Test
    fun recognizesSupportedExtensionsWithoutCaseSensitivity() {
        assertTrue(VideoFormat.isSupportedFileName("clip.MOV"))
        assertTrue(VideoFormat.isSupportedFileName("clip.mp4"))
        assertTrue(VideoFormat.isSupportedFileName("clip.mkv"))
        assertFalse(VideoFormat.isSupportedFileName("clip.avi"))
    }

    @Test
    fun mapsMovOutputToQuickTimeMimeAndMuxer() {
        assertEquals("video/quicktime", VideoFormat.mimeType("clip.MOV"))
        assertEquals("mov", VideoFormat.muxer("clip.MOV"))
    }

    @Test
    fun mapsExistingOutputFormats() {
        assertEquals("video/mp4", VideoFormat.mimeType("clip.MP4"))
        assertEquals("video/x-matroska", VideoFormat.mimeType("clip.mkv"))
        assertEquals("mp4", VideoFormat.muxer("clip.mp4"))
        assertEquals("matroska", VideoFormat.muxer("clip.mkv"))
    }
}
