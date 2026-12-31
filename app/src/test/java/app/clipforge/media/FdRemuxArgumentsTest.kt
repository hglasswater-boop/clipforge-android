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
}
