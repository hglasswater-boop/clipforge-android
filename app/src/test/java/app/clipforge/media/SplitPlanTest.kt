package app.clipforge.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitPlanTest {
    @Test
    fun normalizesPointsToSortedUniqueInteriorPositions() {
        assertEquals(
            listOf(1_000L, 3_000L, 7_500L),
            normalizeSplitPoints(
                durationMs = 10_000L,
                points = listOf(7_500L, 0L, 3_000L, 1_000L, 3_000L, 10_000L, -50L, 10_001L),
            ),
        )
    }

    @Test
    fun nonPositiveDurationHasNoInteriorSplitPoints() {
        assertEquals(emptyList<Long>(), normalizeSplitPoints(0L, listOf(1L, 0L, -1L)))
    }

    @Test
    fun buildsNumberedOutputNamesFromBaseNameAndExtension() {
        assertEquals(
            listOf("video_001.mp4", "video_002.mp4", "video_003.mp4"),
            splitOutputNames("video.mp4", 3),
        )
    }

    @Test
    fun outputNamesPreserveMultiDotBaseAndExtensionCase() {
        assertEquals(
            listOf("family.video_001.MOV", "family.video_002.MOV"),
            splitOutputNames("family.video.MOV", 2),
        )
    }

    @Test
    fun rejectsInvalidOutputCount() {
        for (count in listOf(0, -1)) {
            try {
                splitOutputNames("video.mp4", count)
                throw AssertionError("Expected invalid output count to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
    }

    @Test
    fun buildsOnePassStreamCopySegmentArguments() {
        val input = listOf("-i", "/tmp/source.mov")
        val output = splitSegmentArguments(
            inputArguments = input,
            outputName = "source.mov",
            points = listOf(1_500L, 4_000L),
            outputPattern = "/tmp/source_%03d.mov",
            listPath = "/tmp/segments.csv",
        )

        assertEquals(input, output.take(input.size))
        assertTrue(output.containsAll(listOf("-map", "0", "-c", "copy")))
        assertTrue(output.containsAll(listOf("-f", "segment")))
        assertTrue(output.containsAll(listOf("-segment_times", "1.5,4.0")))
        assertTrue(output.containsAll(listOf("-segment_format", VideoFormat.muxer("source.mov"))))
        assertTrue(output.containsAll(listOf("-segment_list", "/tmp/segments.csv")))
        assertTrue(output.containsAll(listOf("-segment_list_type", "csv")))
        assertTrue(output.containsAll(listOf("-reset_timestamps", "1")))
        assertEquals("/tmp/source_%03d.mov", output.last())
    }

    @Test
    fun reportsActualBoundariesFromCsv() {
        assertEquals(listOf(4.08, 6.08), splitBoundaryTimes(listOf(
            "part-000.mp4,0.0,4.08",
            "part-001.mp4,4.08,6.08",
            "part-002.mp4,6.08,9.08",
        ), 3))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMissingSegments() {
        splitBoundaryTimes(listOf("part-000.mp4,0.0,4.08"), 2)
    }

    @Test
    fun segmentArgumentsDoNotRequireAReferenceVideoStreamOption() {
        val output = splitSegmentArguments(
            inputArguments = listOf("-i", "source.mkv"),
            outputName = "source.mkv",
            points = listOf(2_000L),
            outputPattern = "source_%03d.mkv",
            listPath = "segments.csv",
        )

        assertFalse(output.contains("-reference_stream"))
        assertTrue(output.containsAll(listOf("-segment_times", "2.0")))
    }
}
