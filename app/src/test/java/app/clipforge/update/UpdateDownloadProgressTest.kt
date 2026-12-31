package app.clipforge.update

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDownloadProgressTest {
    @Test
    fun percentageUsesBytesWritten() {
        assertEquals(0, UpdateDownloadProgress(0, 100).percent)
        assertEquals(33, UpdateDownloadProgress(1, 3).percent)
        assertEquals(100, UpdateDownloadProgress(100, 100).percent)
        assertEquals(50, UpdateDownloadProgress(Long.MAX_VALUE / 2 + 1, Long.MAX_VALUE).percent)
    }

    @Test
    fun unknownTotalDoesNotInventPercentage() {
        assertNull(UpdateDownloadProgress(100, null).percent)
        assertNull(UpdateDownloadProgress(100, 0).percent)
        assertNull(UpdateDownloadProgress(100, -1).percent)
    }

    @Test
    fun copyReportsRealBytesAndPreservesContent() = runBlocking {
        val source = ByteArray(150_000) { it.toByte() }
        val output = ByteArrayOutputStream()
        val updates = mutableListOf<UpdateDownloadProgress>()
        copyUpdateDownload(ByteArrayInputStream(source), output, source.size.toLong()) {
            assertEquals(output.size().toLong(), it.downloadedBytes)
            updates.add(it)
        }
        assertArrayEquals(source, output.toByteArray())
        assertEquals(0, updates.first().percent)
        assertEquals(100, updates.last().percent)
        assertTrue(updates.zipWithNext().all { (a, b) -> a.downloadedBytes < b.downloadedBytes })
    }

    @Test
    fun unknownLengthReportsBytesAtEnd() = runBlocking {
        val updates = mutableListOf<UpdateDownloadProgress>()
        val source = ByteArray(9000)
        copyUpdateDownload(ByteArrayInputStream(source), ByteArrayOutputStream(), null) {
            updates.add(it)
        }
        assertEquals(9000L, updates.last().downloadedBytes)
        assertTrue(updates.all { it.percent == null })
    }

    @Test
    fun rejectsTruncatedResponse() = runBlocking {
        val error = runCatching {
            copyUpdateDownload(ByteArrayInputStream(ByteArray(3)), ByteArrayOutputStream(), 4) {}
        }.exceptionOrNull()
        assertTrue(error is java.io.IOException)
    }
}
