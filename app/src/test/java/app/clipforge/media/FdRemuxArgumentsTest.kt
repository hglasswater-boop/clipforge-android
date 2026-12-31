package app.clipforge.media

import org.junit.Assert.assertEquals
import org.junit.Test

class FdRemuxArgumentsTest {
    @Test
    fun `maps every stream and copies into selected muxer`() {
        assertEquals(
            listOf(
                "-hide_banner", "-y",
                "-protocol_whitelist", "file,fd,crypto,data",
                "-fd", "140", "-i", "fd:",
                "-map", "0", "-c", "copy",
                "-f", "matroska", "-fd", "141", "fd:",
            ),
            fdRemuxArguments(inputFd = 140, outputFd = 141, outputName = "out.mkv"),
        )
    }

    @Test
    fun `selects mov muxer for uppercase extension`() {
        assertEquals("mov", fdRemuxArguments(1, 2, "out.MOV").let { it[it.indexOf("-f") + 1] })
    }

    @Test
    fun `selects mp4 muxer for uppercase extension`() {
        assertEquals("mp4", fdRemuxArguments(1, 2, "out.MP4").let { it[it.indexOf("-f") + 1] })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unsupported output extension`() {
        fdRemuxArguments(1, 2, "out.avi")
    }
}
