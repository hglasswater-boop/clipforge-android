package app.clipforge.media

import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToLong

internal class AudioEnhancementEngine {
    private companion object { val inferenceMutex = Mutex() }
    suspend fun inspect(inputFd: Int): AudioEnhancementSource = withContext(Dispatchers.IO) {
        val result = FFprobeKit.executeWithArguments(arrayOf(
            "-v", "error", "-show_entries",
            "format=duration:stream=index,codec_type,channels,start_time,duration:stream_disposition",
            "-of", "json", "-fd", inputFd.toString(), "fd:",
        ))
        if (!ReturnCode.isSuccess(result.returnCode)) throw MediaCommandException(result.allLogsAsString)
        currentCoroutineContext().ensureActive()
        val json = JSONObject(result.output)
        val streams = json.getJSONArray("streams")
        val all = List(streams.length()) { streams.getJSONObject(it) }
        val audio = all.filter { it.optString("codec_type") == "audio" }
        require(audio.size == 1) { "AI音声補正は音声トラックが1つの動画に対応します" }
        val stream = audio.single()
        val channels = stream.optInt("channels")
        require(channels in 1..2) { "AI音声補正はモノラル/ステレオに対応します" }
        val start = stream.optString("start_time").toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: throw IllegalArgumentException("音声開始時刻を取得できません")
        val duration = stream.optString("duration").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
            ?: json.optJSONObject("format")?.optString("duration")?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
            ?: throw IllegalArgumentException("音声時間を取得できません")
        val flags = stream.optJSONObject("disposition")
        val disposition = flags?.let { values -> values.keys().asSequence().filter { values.optInt(it) == 1 }.joinToString("+") }
            ?.takeIf { it.isNotBlank() } ?: "0"
        AudioEnhancementSource(
            stream.getInt("index"), channels, start, (duration * 1000).roundToLong(),
            all.map { it.getInt("index") }, disposition,
        )
    }

    private suspend fun ffmpeg(args: List<String>, durationMs: Long? = null, progress: (Double) -> Unit = {}) {
        val session = executeCancellableFfmpeg(args, durationMs, progress)
        if (!ReturnCode.isSuccess(session.returnCode)) throw MediaCommandException(
            session.allLogsAsString.ifBlank { "AI音声処理のFFmpegコマンドに失敗しました" },
        )
    }

    suspend fun decode(inputFd: Int, source: AudioEnhancementSource, pcm: File, preview: Boolean = false,
                       onProgress: (Double) -> Unit = {}) {
        val args = audioDecodeArguments(inputFd, source, pcm.absolutePath).toMutableList()
        if (preview) args.addAll(args.size - 1, listOf("-t", "10"))
        ffmpeg(args, if (preview) minOf(10_000L, source.durationMs) else source.durationMs, onProgress)
        require(pcm.length() > 0 && pcm.length() % (4L * source.channels) == 0L) { "PCM音声が空、または不正です" }
    }

    suspend fun enhance(input: File, output: File, channels: Int, strength: DeepFilterNetStrength,
                        onProgress: (Double) -> Unit = {}) = withContext(Dispatchers.IO) {
        val frames = input.length() / (4L * channels)
        inferenceMutex.withLock {
            var lastPercent = -1
            input.inputStream().buffered().use { from ->
                output.outputStream().buffered().use { to ->
                    DeepFilterNetPcmProcessor().process(from, to, channels, strength) { emitted ->
                        val percent = ((emitted.toDouble() / frames).coerceIn(0.0, 1.0) * 100).toInt()
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent / 100.0)
                        }
                    }
                }
            }
        }
        require(output.length() == input.length()) { "補正前後のサンプル数が一致しません" }
    }

    suspend fun mux(inputFd: Int, outputFd: Int, outputName: String, pcm: File,
                    source: AudioEnhancementSource, clarifyVoice: Boolean, normalizeVolume: Boolean,
                    onProgress: (Double) -> Unit) {
        ffmpeg(audioMuxArguments(inputFd, outputFd, outputName, pcm.absolutePath, source, clarifyVoice, normalizeVolume),
            source.durationMs, onProgress)
    }

    suspend fun previewEncode(pcm: File, output: File, channels: Int, voice: Boolean, volume: Boolean) {
        val args = mutableListOf("-hide_banner", "-y", "-f", "f32le", "-ar", "48000",
            "-ac", channels.toString(), "-i", pcm.absolutePath)
        val filters = enhancementFilters(voice, volume)
        if (filters.isNotEmpty()) args += listOf("-af", filters.joinToString(","))
        args += listOf("-c:a", "aac", "-ar", "48000", "-b:a", if (channels == 1) "128k" else "192k", output.absolutePath)
        ffmpeg(args)
    }
}
