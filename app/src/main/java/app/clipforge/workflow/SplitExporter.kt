package app.clipforge.workflow

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.clipforge.media.FfmpegMediaEngine
import app.clipforge.media.VideoFormat
import app.clipforge.media.hasAttachedPicture
import app.clipforge.media.normalizeSplitPoints
import app.clipforge.media.playbackVideoStreams
import app.clipforge.media.splitBoundaryTimes
import app.clipforge.media.splitOutputNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

/** Batch output to a SAF folder, never to an existing file. */
class SplitExporter(
    private val cacheRoot: File,
    context: Context,
    private val mediaEngine: FfmpegMediaEngine,
) {
    private val resolver = context.applicationContext.contentResolver

    suspend fun export(
        source: PickedVideo,
        localInputPath: String?,
        treeUri: String,
        outputName: String,
        durationMs: Long,
        points: List<Long>,
        onProgress: (String, Int?) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        require(points.isNotEmpty() && points == normalizeSplitPoints(durationMs, points)) {
            "分割位置が不正です"
        }
        val tree = Uri.parse(treeUri)
        require(DocumentsContract.isTreeUri(tree)) { "保存フォルダを選択してください" }
        val treeId = DocumentsContract.getTreeDocumentId(tree)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, treeId)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeId)
        val names = splitOutputNames(outputName, points.size + 1)
        fun existingNames(): Set<String> {
            val cursor = resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?: error("保存フォルダを確認できません")
            return cursor.use {
                buildSet {
                    while (it.moveToNext()) add(it.getString(0).lowercase(Locale.ROOT))
                }
            }
        }
        fun checkAvailableNames() {
            val existing = existingNames()
            require(names.none { it.lowercase(Locale.ROOT) in existing }) { "同名の分割ファイルが既に存在します" }
        }
        checkAvailableNames()
        val inputSize = localInputPath?.let { File(it).length() } ?: source.sizeBytes
        if (inputSize != null && inputSize > 0L) {
            require(cacheRoot.usableSpace > inputSize && cacheRoot.usableSpace - inputSize >= 64L * 1024 * 1024) {
                "分割用の端末空き容量が不足しています"
            }
        }
        val workDir = File(cacheRoot, "clipforge/split/${UUID.randomUUID()}")
        check(workDir.mkdirs()) { "分割用の一時フォルダを作成できません" }
        val created = mutableListOf<Uri>()
        val extension = requireNotNull(VideoFormat.extensionOrNull(outputName))
        val listFile = File(workDir, "segments.csv")
        val pattern = File(workDir, "part-%03d.$extension").absolutePath
        try {
            onProgress("入力を確認しています", 2)
            val local = localInputPath?.let(::File)
            val signature = if (local != null) {
                require(local.isFile) { "編集用キャッシュが見つかりません" }
                mediaEngine.probe(local)
            } else {
                requireNotNull(resolver.openFileDescriptor(Uri.parse(source.uri), "r")).use {
                    mediaEngine.probeDescriptor(it.fd, source.displayName)
                }
            }
            require(signature.playbackVideoStreams().size == 1 && !signature.hasAttachedPicture()) {
                "複数映像またはカバー画像付きの動画は無劣化分割できません"
            }
            suspend fun render(input: List<String>) {
                mediaEngine.splitLossless(input, outputName, points, pattern, listFile.absolutePath, durationMs) { percent ->
                    onProgress("無劣化分割中 $percent%", 5 + percent * 65 / 100)
                }
            }
            if (local != null) {
                render(listOf("-i", local.absolutePath))
            } else {
                requireNotNull(resolver.openFileDescriptor(Uri.parse(source.uri), "r")).use {
                    render(listOf("-fd", it.fd.toString(), "-i", "fd:"))
                }
            }
            val boundaries = splitBoundaryTimes(listFile.readLines(), names.size)
            val parts = names.indices.map { index ->
                File(workDir, String.format(Locale.ROOT, "part-%03d.%s", index, extension)).also {
                    require(it.isFile && it.length() > 0L) { "分割ファイルを確認できません" }
                }
            }
            // Validate before publishing; providers can assign a different name on collision.
            currentCoroutineContext().ensureActive()
            checkAvailableNames()
            val buffer = ByteArray(1024 * 1024)
            parts.forEachIndexed { index, part ->
                currentCoroutineContext().ensureActive()
                val uri = DocumentsContract.createDocument(resolver, parent, VideoFormat.mimeType(outputName), names[index])
                    ?: error("分割ファイルを作成できません")
                // Never write/delete an existing input even if a provider returns an unexpected URI.
                require(uri.normalizeScheme() != Uri.parse(source.uri).normalizeScheme()) { "入力動画と同じ保存先です" }
                created.add(uri)
                val actualName = resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
                require(actualName == names[index]) { "保存先のファイル名が変更されました" }
                onProgress("分割ファイルを保存中 ${index + 1}/${parts.size}", 70 + index * 29 / parts.size)
                requireNotNull(resolver.openOutputStream(uri, "w")).use { output ->
                    part.inputStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            onProgress("分割ファイルを保存しました", 100)
            val actual = boundaries.joinToString(" / ") { String.format(Locale.ROOT, "%.3f秒", it) }
            "${parts.size}本に分割しました。実際の境界: $actual"
        } catch (error: Throwable) {
            created.asReversed().forEach { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
            throw error
        } finally {
            workDir.deleteRecursively()
        }
    }
}
