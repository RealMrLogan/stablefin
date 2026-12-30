package io.github.realmrlogan.stablefin.core

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.Response

/** Fetches an original file, and resumes it at the byte where it stopped. */
internal class OriginalDownload(
    private val client: JellyfinClient,
    private val hasSpace: () -> Boolean,
    private val retrying: Retrying,
    private val nanoTime: () -> Long,
) {
    suspend fun download(
        request: DownloadRequest.Original,
        folder: File,
        onProgress: suspend (DownloadProgress) -> Unit,
    ): DownloadedMedia {
        val target = File(folder, "original." + request.extension.filter(Char::isLetterOrDigit).ifEmpty { "bin" })
        if (target.isFile) return DownloadedMedia(target, null, target.length())
        val part = target.unfinished
        val validator = File(folder, "validator.txt")
        retrying { fetchRemainder(client.originalFileUrl(request.itemId), part, validator, onProgress) }
        part.moveInto(target)
        validator.delete()
        return DownloadedMedia(target, null, target.length())
    }

    private suspend fun fetchRemainder(
        url: HttpUrl,
        part: File,
        validator: File,
        onProgress: suspend (DownloadProgress) -> Unit,
    ) {
        // Asks for the last saved byte again. If the file was complete but not yet renamed, asking for what comes
        // after it would be refused, and the whole download would start over.
        val have = if (validator.isFile) (part.length() - 1).coerceAtLeast(0) else 0L
        val headers = if (have > 0) mapOf("Range" to "bytes=$have-", "If-Range" to validator.readText()) else emptyMap()
        val scope = CoroutineScope(currentCoroutineContext())
        try {
            client.stream(url, headers) { response ->
                val append = response.code == 206
                val offset = if (append) have else 0L
                response.header("Last-Modified")?.let(validator::writeText) ?: validator.delete()
                val total = response.body.contentLength().let { if (it < 0) -1 else it + offset }
                onStorage { RandomAccessFile(part, "rw") }.use { out ->
                    onStorage {
                        out.setLength(offset)
                        out.seek(offset)
                    }
                    copyReporting(response, out, offset, total, scope, onProgress)
                }
            }
        } catch (e: HttpException) {
            if (e.code != 416) throw e
            part.delete()
            throw IOException("The partial file no longer matches", e)
        }
    }

    private fun copyReporting(
        response: Response,
        out: RandomAccessFile,
        offset: Long,
        total: Long,
        scope: CoroutineScope,
        onProgress: suspend (DownloadProgress) -> Unit,
    ) {
        val buffer = ByteArray(BUFFER_BYTES)
        val input = response.body.byteStream()
        val startedAt = nanoTime()
        var written = offset
        var reportAt = startedAt
        while (true) {
            scope.ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            onStorage { out.write(buffer, 0, read) }
            written += read
            val now = nanoTime()
            if (now >= reportAt) {
                reportAt = now + REPORT_EVERY_NS
                if (!hasSpace()) throw LowSpaceException()
                val rate = (written - offset) / ((now - startedAt) / 1e9).coerceAtLeast(1e-3)
                val progress = DownloadProgress(
                    bytes = written,
                    fraction = if (total > 0) written.toFloat() / total else 0f,
                    remainingMs = if (total > 0 && rate > 0) ((total - written) / rate * 1000).toLong() else null,
                )
                runBlocking { onProgress(progress) }
            }
        }
        if (total > 0 && written != total) throw IOException("The connection closed early")
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
        const val REPORT_EVERY_NS = 500_000_000L
    }
}
