package app.clipforge.media

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DeepFilterNetPcmProcessorTest {
    @Test
    fun compensatesDelayAcrossHopsAndPreservesStereoFrames() = runBlocking {
        val original = FloatArray(22) { (it + 1) / 32f }
        val native = DelayedProcessor(channels = 2, hopSize = 4, delaySamples = 7)
        val processor = DeepFilterNetPcmProcessor { channels, strength ->
            assertEquals(2, channels)
            assertEquals(24f, strength.attenuationDb, 0f)
            native
        }
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()

        val frames = processor.process(
            input = ShortReadingStream(encode(original)),
            output = output,
            channels = 2,
            strength = DeepFilterNetStrength.MEDIUM,
            onProgress = { progress.add(it) },
        )

        assertEquals(11L, frames)
        assertArrayEquals(encode(original), output.toByteArray())
        assertEquals(listOf(1L, 5L, 9L, 11L), progress)
        assertEquals(5, native.processCalls)
        assertTrue(native.closed)
    }

    @Test
    fun flushesContentShorterThanDelay() = runBlocking {
        val original = encode(floatArrayOf(0.5f, -0.25f))
        val native = DelayedProcessor(channels = 1, hopSize = 4, delaySamples = 8)
        val output = ByteArrayOutputStream()

        val frames = DeepFilterNetPcmProcessor { _, _ -> native }.process(
            ByteArrayInputStream(original), output, 1, DeepFilterNetStrength.HIGH,
        )

        assertEquals(2L, frames)
        assertArrayEquals(original, output.toByteArray())
        assertEquals(3, native.processCalls)
        assertTrue(native.closed)
    }

    @Test
    fun emptyInputDoesNotFlush() = runBlocking {
        val native = DelayedProcessor(channels = 1, hopSize = 4, delaySamples = 6)
        val output = ByteArrayOutputStream()

        val frames = DeepFilterNetPcmProcessor { _, _ -> native }.process(
            ByteArrayInputStream(byteArrayOf()), output, 1, DeepFilterNetStrength.LOW,
        )

        assertEquals(0L, frames)
        assertEquals(0, output.size())
        assertEquals(0, native.processCalls)
        assertTrue(native.closed)
    }

    @Test
    fun rejectsIncompleteFrameAndClosesNativeHandle() = runBlocking {
        val native = DelayedProcessor(channels = 2, hopSize = 4, delaySamples = 0)

        try {
            DeepFilterNetPcmProcessor { _, _ -> native }.process(
                ByteArrayInputStream(encode(floatArrayOf(0.5f))),
                ByteArrayOutputStream(),
                2,
                DeepFilterNetStrength.LOW,
            )
            fail("Expected EOFException")
        } catch (_: EOFException) {
            assertEquals(0, native.processCalls)
            assertTrue(native.closed)
        }
    }

    @Test
    fun cancellationStopsProcessingAndClosesNativeHandle() = runBlocking {
        val native = DelayedProcessor(channels = 1, hopSize = 4, delaySamples = 0)
        val output = ByteArrayOutputStream()
        val job = launch {
            val processingContext = currentCoroutineContext()
            DeepFilterNetPcmProcessor { _, _ -> native }.process(
                ByteArrayInputStream(encode(FloatArray(12))),
                output,
                1,
                DeepFilterNetStrength.LOW,
                onProgress = { processingContext.cancel(CancellationException("Stop processing")) },
            )
        }
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(1, native.processCalls)
        assertEquals(4 * Float.SIZE_BYTES, output.size())
        assertTrue(native.closed)
    }

    private fun encode(samples: FloatArray): ByteArray =
        ByteBuffer.allocate(samples.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            samples.forEach { putFloat(it) }
        }.array()

    private class ShortReadingStream(bytes: ByteArray) : InputStream() {
        private val data = ByteArrayInputStream(bytes)

        override fun read(): Int = data.read()

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
            data.read(bytes, offset, minOf(3, length))
    }

    private class DelayedProcessor(
        channels: Int,
        override val hopSize: Int,
        override val delaySamples: Int,
    ) : DeepFilterNetFrameProcessor {
        private val delay = FloatArray(channels * delaySamples)
        private var cursor = 0
        var processCalls = 0
            private set
        var closed = false
            private set

        override fun process(input: FloatArray, output: FloatArray) {
            processCalls++
            if (delay.isEmpty()) {
                input.copyInto(output)
                return
            }
            input.forEachIndexed { index, sample ->
                output[index] = delay[cursor]
                delay[cursor] = sample
                cursor = (cursor + 1) % delay.size
            }
        }

        override fun close() {
            closed = true
        }
    }
}
