package app.clipforge.media

/** Supported container filename extensions and their output metadata. */
object VideoFormat {
    private data class Spec(
        val mimeType: String,
        val muxer: String,
        val quickTimeTags: Boolean,
    )

    private val formats = mapOf(
        "mp4" to Spec("video/mp4", "mp4", true),
        "mkv" to Spec("video/x-matroska", "matroska", false),
        "mov" to Spec("video/quicktime", "mov", true),
    )

    val extensions = formats.keys.toList()
    val mimeTypes = formats.values.map(Spec::mimeType)

    fun extensionOrNull(fileName: String): String? =
        fileName.substringAfterLast('.', "").lowercase().takeIf(formats::containsKey)

    fun isSupportedFileName(fileName: String): Boolean = extensionOrNull(fileName) != null

    fun mimeType(fileName: String): String = specFor(fileName).mimeType

    fun muxer(fileName: String): String = specFor(fileName).muxer

    fun usesQuickTimeVideoTags(fileName: String): Boolean =
        specFor(fileName).quickTimeTags

    private fun specFor(fileName: String): Spec =
        extensionOrNull(fileName)?.let(formats::get)
            ?: throw IllegalArgumentException("Output must end in .mp4, .mkv, or .mov")
}
