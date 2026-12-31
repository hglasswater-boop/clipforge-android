package app.clipforge.media

import java.util.Locale
import kotlin.math.roundToLong

internal data class AudioEnhancementSource(
    val audioIndex: Int,
    val channels: Int,
    val startSeconds: Double,
    val durationMs: Long,
    val streamIndices: List<Int>,
    val disposition: String,
) {
    init {
        require(channels in 1..2)
        require(startSeconds.isFinite())
        require(durationMs > 0)
        require(streamIndices.count { it == audioIndex } == 1)
    }

    // Two temporary float32 PCM files at 48 kHz, channel count preserved.
    val pcmBytesForTwoFiles: Long
        get() = Math.multiplyExact(durationMs, 48L * channels * 4 * 2)
}

internal fun audioDecodeArguments(inputFd: Int, source: AudioEnhancementSource, rawPath: String): List<String> =
    listOf(
        "-hide_banner", "-y", "-protocol_whitelist", "file,fd,crypto,data",
        "-copyts", "-fd", inputFd.toString(), "-i", "fd:",
        "-map", "0:${source.audioIndex}",
        "-af", "aresample=48000:async=1:first_pts=${(source.startSeconds * 48000).roundToLong()},asetpts=PTS-STARTPTS",
        "-ar", "48000", "-ac", source.channels.toString(),
        "-c:a", "pcm_f32le", "-f", "f32le", rawPath,
    )

internal fun audioMuxArguments(
    inputFd: Int,
    outputFd: Int,
    outputName: String,
    rawPath: String,
    source: AudioEnhancementSource,
    clarifyVoice: Boolean,
    normalizeVolume: Boolean,
): List<String> = buildList {
    addAll(listOf(
        "-hide_banner", "-y", "-protocol_whitelist", "file,fd,crypto,data",
        "-copyts", "-fd", inputFd.toString(), "-i", "fd:",
        "-itsoffset", "%.6f".format(Locale.US, source.startSeconds),
        "-f", "f32le", "-ar", "48000", "-ac", source.channels.toString(), "-i", rawPath,
    ))
    source.streamIndices.forEach { index ->
        addAll(listOf("-map", if (index == source.audioIndex) "1:a:0" else "0:$index"))
    }
    addAll(listOf("-map_metadata", "0", "-map_metadata:s:a:0", "0:s:a:0", "-map_chapters", "0",
        "-disposition:a:0", source.disposition, "-c", "copy", "-c:a:0", "aac",
        "-ar:a:0", "48000", "-b:a:0", if (source.channels == 1) "128k" else "192k"))
    val filters = enhancementFilters(clarifyVoice, normalizeVolume)
    if (filters.isNotEmpty()) addAll(listOf("-filter:a:0", filters.joinToString(",")))
    addAll(listOf("-f", VideoFormat.muxer(outputName), "-fd", outputFd.toString(), "fd:"))
}

internal fun enhancementFilters(clarifyVoice: Boolean, normalizeVolume: Boolean): List<String> = buildList {
    if (clarifyVoice) add("highpass=f=80,equalizer=f=2500:t=q:w=1:g=3")
    if (normalizeVolume) add("loudnorm=I=-16:TP=-1.5:LRA=11")
}
