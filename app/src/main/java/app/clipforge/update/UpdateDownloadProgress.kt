package app.clipforge.update

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class UpdateDownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long?
) {
    val percent: Int?
        get() = totalBytes?.takeIf { it > 0 }?.let {
            (downloadedBytes.toDouble() / it * 100).toInt().coerceIn(0, 100)
        }
}

internal suspend fun copyUpdateDownload(
    input: InputStream,
    output: OutputStream,
    totalBytes: Long?,
    onProgress: suspend (UpdateDownloadProgress) -> Unit
) {
    val total = totalBytes?.takeIf { it > 0 }
    val buffer = ByteArray(64 * 1024)
    var downloaded = 0L
    var last = UpdateDownloadProgress(0, total)
    onProgress(last)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        if (count == 0) continue
        output.write(buffer, 0, count)
        downloaded += count
        if (total != null && downloaded > total) {
            throw IOException("APK download exceeds expected size")
        }
        val progress = UpdateDownloadProgress(downloaded, total)
        if (progress.percent != last.percent || downloaded - last.downloadedBytes >= 1024 * 1024) {
            onProgress(progress)
            last = progress
        }
    }
    if (total != null && downloaded != total) {
        throw IOException("APK download size does not match expected size")
    }
    if (downloaded != last.downloadedBytes) {
        onProgress(UpdateDownloadProgress(downloaded, total))
    }
}
