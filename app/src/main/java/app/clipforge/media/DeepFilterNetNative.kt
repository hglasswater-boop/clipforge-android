package app.clipforge.media

internal object DeepFilterNetNative {
    init {
        System.loadLibrary("clipforge_df")
    }

    external fun create(channels: Int, attenuation: Float): Long
    external fun hopSize(handle: Long): Int
    external fun delaySamples(handle: Long): Int
    external fun process(handle: Long, input: FloatArray, output: FloatArray)
    external fun destroy(handle: Long)
}

internal class NativeDeepFilterNetFrameProcessor(
    channels: Int,
    strength: DeepFilterNetStrength,
) : DeepFilterNetFrameProcessor {
    private val handle = try {
        DeepFilterNetNative.create(channels, strength.attenuationDb).also {
            check(it != 0L) { "DeepFilterNet could not create a processing session" }
        }
    } catch (error: LinkageError) {
        throw IllegalStateException("この端末ではAI音声補正ライブラリを利用できません", error)
    }

    override val hopSize: Int
        get() = DeepFilterNetNative.hopSize(handle)

    override val delaySamples: Int
        get() = DeepFilterNetNative.delaySamples(handle)

    override fun process(input: FloatArray, output: FloatArray) {
        DeepFilterNetNative.process(handle, input, output)
    }

    override fun close() {
        DeepFilterNetNative.destroy(handle)
    }
}
