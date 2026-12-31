package app.clipforge.media

import java.io.Closeable
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class DeepFilterNetStrength(val attenuationDb: Float) {
    LOW(12f),
    MEDIUM(24f),
    HIGH(40f),
}

internal interface DeepFilterNetFrameProcessor : Closeable {
    val hopSize: Int
    val delaySamples: Int

    fun process(input: FloatArray, output: FloatArray)
}

class DeepFilterNetPcmProcessor internal constructor(
    private val createProcessor: (channels: Int, strength: DeepFilterNetStrength) -> DeepFilterNetFrameProcessor,
) {
    constructor() : this({ channels, strength -> NativeDeepFilterNetFrameProcessor(channels, strength) })

    /**
     * Processes interleaved 48 kHz float32 little-endian PCM and returns the number of frames written.
     * The caller owns both streams. [onProgress] receives the cumulative output frame count.
     */
    suspend fun process(
        input: InputStream,
        output: OutputStream,
        channels: Int,
        strength: DeepFilterNetStrength,
        onProgress: (Long) -> Unit = {},
    ): Long {
        require(channels in 1..2) { "DeepFilterNet requires mono or stereo PCM" }
        val context = currentCoroutineContext()
        context.ensureActive()

        // There are no suspension points while the native session is open.
        return createProcessor(channels, strength).use { processor ->
            val hopSize = processor.hopSize
            var remainingDelay = processor.delaySamples
            val bytesPerFrame = channels * Float.SIZE_BYTES
            check(hopSize in 1..(Int.MAX_VALUE / bytesPerFrame) && remainingDelay >= 0) {
                "Invalid DeepFilterNet hop size or delay"
            }

            val pcmBytes = ByteArray(hopSize * bytesPerFrame)
            val pcm = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN)
            val inputSamples = FloatArray(hopSize * channels)
            val outputSamples = FloatArray(inputSamples.size)
            var inputEnded = false
            var framesRead = 0L
            var framesWritten = 0L

            while (!inputEnded || framesWritten < framesRead) {
                context.ensureActive()
                val bytesRead = if (inputEnded) 0 else input.readHop(pcmBytes, context)
                if (bytesRead % bytesPerFrame != 0) {
                    throw EOFException("Input ended in the middle of a PCM frame")
                }
                if (bytesRead < pcmBytes.size) inputEnded = true
                framesRead += bytesRead / bytesPerFrame
                if (inputEnded && framesRead == framesWritten) break

                val samplesRead = bytesRead / Float.SIZE_BYTES
                for (sample in 0 until samplesRead) {
                    inputSamples[sample] = pcm.getFloat(sample * Float.SIZE_BYTES)
                }
                inputSamples.fill(0f, fromIndex = samplesRead)
                context.ensureActive()
                processor.process(inputSamples, outputSamples)
                context.ensureActive()

                val skippedFrames = minOf(hopSize, remainingDelay)
                remainingDelay -= skippedFrames
                val framesToWrite = minOf((hopSize - skippedFrames).toLong(), framesRead - framesWritten).toInt()
                if (framesToWrite > 0) {
                    val firstSample = skippedFrames * channels
                    for (sample in 0 until framesToWrite * channels) {
                        pcm.putFloat(sample * Float.SIZE_BYTES, outputSamples[firstSample + sample])
                    }
                    output.write(pcmBytes, 0, framesToWrite * bytesPerFrame)
                    framesWritten += framesToWrite
                    onProgress(framesWritten)
                }
            }

            context.ensureActive()
            framesWritten
        }
    }

    private fun InputStream.readHop(buffer: ByteArray, context: CoroutineContext): Int {
        var offset = 0
        while (offset < buffer.size) {
            context.ensureActive()
            val count = read(buffer, offset, buffer.size - offset)
            if (count < 0) break
            if (count == 0) {
                val next = read()
                if (next < 0) break
                buffer[offset++] = next.toByte()
            } else {
                offset += count
            }
        }
        return offset
    }
}
