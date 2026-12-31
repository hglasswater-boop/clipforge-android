package app.clipforge.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OutputFormatPolicyTest {
    @Test
    fun originalPreservesSourceExtensionAndUsesOperationSuffix() {
        assertEquals("clip_concat.mp4", OutputFormatPolicy.name("clip.MP4", OutputFormat.ORIGINAL, "_concat"))
        assertEquals("clip-cut.mkv", OutputFormatPolicy.name("clip.mkv", OutputFormat.ORIGINAL, "-cut"))
    }

    @Test
    fun explicitFormatReplacesExtensionAndAddsConversionFallbackSuffix() {
        assertEquals("clip_converted.mov", OutputFormatPolicy.name("clip.MKV", OutputFormat.MOV, "_converted"))
        assertEquals("clip_converted.mkv", OutputFormatPolicy.name("clip.mp4", OutputFormat.MKV, "_converted"))
    }

    @Test
    fun conversionDefaultIsMp4ExceptMp4InputDefaultsToMov() {
        assertEquals(OutputFormat.MP4, OutputFormatPolicy.defaultForConversion("clip.mkv"))
        assertEquals(OutputFormat.MP4, OutputFormatPolicy.defaultForConversion("clip.mov"))
        assertEquals(OutputFormat.MOV, OutputFormatPolicy.defaultForConversion("clip.MP4"))
    }

    @Test
    fun unsupportedSourceExtensionCannotUseOriginalFormat() {
        assertNull(OutputFormatPolicy.name("clip.avi", OutputFormat.ORIGINAL, "_converted"))
        assertEquals("clip_converted.mp4", OutputFormatPolicy.name("clip.avi", OutputFormat.MP4, "_converted"))
    }

    @Test
    fun preservesDotsInFilenameStemAndRejectsUnsafeInput() {
        assertEquals("holiday.2026.mp4", OutputFormatPolicy.withSelectedExtension("holiday.2026", "source.mov", OutputFormat.MP4))
        assertNull(OutputFormatPolicy.withSelectedExtension("clip.bad/unsafe", "source.mov", OutputFormat.MP4))
        assertNull(OutputFormatPolicy.withSelectedExtension("clip.", "source.mov", OutputFormat.MP4))
        assertNull(OutputFormatPolicy.withSelectedExtension("clip.mp4 ", "source.mov", OutputFormat.MP4))
    }

    @Test
    fun selectedFormatOverridesTypedExtension() {
        assertEquals("my_export.mkv", OutputFormatPolicy.withSelectedExtension("my_export.MOV", "source.mp4", OutputFormat.MKV))
        assertEquals("my_export.mp4", OutputFormatPolicy.withSelectedExtension("my_export.MOV", "source.mp4", OutputFormat.MP4))
    }
}
