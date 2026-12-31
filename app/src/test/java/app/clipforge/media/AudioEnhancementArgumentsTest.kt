package app.clipforge.media

import org.junit.Assert.*
import org.junit.Test

class AudioEnhancementArgumentsTest {
    private val audio = AudioEnhancementSource(1, 2, 0.125, 10_000, listOf(0, 1, 2), "default+original")

    @Test fun decodeSelectsExactlyOneAudioWithoutDownmix() {
        val args = audioDecodeArguments(3, audio, "/cache/in.pcm")
        assertTrue(args.windowed(2).contains(listOf("-map", "0:1")))
        assertTrue(args.windowed(2).contains(listOf("-ac", "2")))
        assertTrue(args.windowed(2).contains(listOf("-ar", "48000")))
        assertTrue(args.windowed(2).contains(listOf("-f", "f32le")))
        assertTrue(args[args.indexOf("-af") + 1].endsWith(",asetpts=PTS-STARTPTS"))
    }

    @Test fun encodePreservesOtherStreamsOrderAndMetadata() {
        val args = audioMuxArguments(3, 4, "out.mp4", "/cache/enhanced.pcm", audio, true, true)
        assertEquals(listOf("0:0", "1:a:0", "0:2"), args.indices.filter { args[it] == "-map" }.map { args[it+1] })
        assertTrue(args.windowed(2).contains(listOf("-c", "copy")))
        assertTrue(args.windowed(2).contains(listOf("-c:a:0", "aac")))
        assertTrue(args.windowed(2).contains(listOf("-map_metadata:s:a:0", "0:s:a:0")))
        assertTrue(args.windowed(2).contains(listOf("-map_chapters", "0")))
        assertTrue(args.windowed(2).contains(listOf("-disposition:a:0", "default+original")))
        assertTrue(args.windowed(2).contains(listOf("-itsoffset", "0.125000")))
        assertFalse(args.contains("-shortest"))
    }

    @Test fun optionalFiltersAreIndependent() {
        val no = audioMuxArguments(3, 4, "out.mkv", "in.pcm", audio, false, false)
        val voice = audioMuxArguments(3, 4, "out.mkv", "in.pcm", audio, true, false)
        val volume = audioMuxArguments(3, 4, "out.mkv", "in.pcm", audio, false, true)
        assertFalse(no.contains("-filter:a:0"))
        assertTrue(voice[voice.indexOf("-filter:a:0")+1].contains("equalizer"))
        assertFalse(voice[voice.indexOf("-filter:a:0")+1].contains("loudnorm"))
        assertTrue(volume[volume.indexOf("-filter:a:0")+1].contains("loudnorm"))
        assertFalse(volume[volume.indexOf("-filter:a:0")+1].contains("equalizer"))
    }

    @Test fun cacheEstimateIncludesBothPcmFiles() {
        assertEquals(7_680_000L, audio.pcmBytesForTwoFiles)
    }
}
