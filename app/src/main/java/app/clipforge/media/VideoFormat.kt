package app.clipforge.media

enum class OutputFormat(val extension: String?, val label: String) {
    ORIGINAL(null, "元の形式"),
    MP4("mp4", "MP4"),
    MOV("mov", "MOV"),
    MKV("mkv", "MKV"),
}

/** Pure output selection defaults and filename construction shared by UI and workflow. */
object OutputFormatPolicy {
    fun defaultForConversion(sourceName: String): OutputFormat =
        if (VideoFormat.extensionOrNull(sourceName) == "mp4") OutputFormat.MOV else OutputFormat.MP4

    fun name(sourceName: String, format: OutputFormat, suffix: String): String? {
        val sourceExtension = VideoFormat.extensionOrNull(sourceName)
        if (format == OutputFormat.ORIGINAL && sourceExtension == null) return null
        val extension = format.extension ?: sourceExtension ?: return null
        val base = sourceName.substringBeforeLast('.', sourceName).ifBlank { "video" }
        return "$base$suffix.$extension"
    }

    fun withSelectedExtension(fileName: String, sourceName: String, format: OutputFormat): String? {
        if (!validFileName(fileName)) return null
        val extension = format.extension ?: VideoFormat.extensionOrNull(sourceName) ?: return null
        val base = if (VideoFormat.isSupportedFileName(fileName)) fileName.substringBeforeLast('.') else fileName
        return base.takeIf(::validFileName)?.let { "$it.$extension" }
    }

    fun resolveName(requestedName: String, sourceName: String, format: OutputFormat, suffix: String): String? =
        if (requestedName.isBlank()) name(sourceName, format, suffix)?.takeIf(::validFileName)
        else withSelectedExtension(requestedName, sourceName, format)

    private fun validFileName(name: String): Boolean =
        name.isNotBlank() && !name.endsWith('.') && !name.endsWith(' ') &&
            name.none { it.code < 32 || it in "/\\:*?\"<>|" }
}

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
