package io.github.realmrlogan.stablefin.core

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.Response

sealed interface DownloadRequest {
    val itemId: String

    data class Converted(
        override val itemId: String,
        val spec: TranscodeSpec,
        val tracks: TrackChoice = TrackChoice(),
    ) : DownloadRequest

    data class Original(override val itemId: String, val extension: String) : DownloadRequest
}

/** [fraction] is measured in playing time for conversions, because their final size is unknown. */
data class DownloadProgress(
    val bytes: Long,
    val fraction: Float,
    /** Seconds of video fetched per second, for conversions. */
    val speed: Float? = null,
    val remainingMs: Long? = null,
)

/** [made] is what the server really made, which can differ from what it was asked for. Null for original files. */
data class DownloadedMedia(val mediaFile: File, val subtitleFile: File?, val bytes: Long, val made: MadeVideo? = null)

@Serializable
data class MadeVideo(val width: Int, val height: Int, val codec: VideoCodec)

class LowSpaceException : IOException("Not enough free space")

/**
 * Downloads one video into its own folder and can carry on after any interruption.
 *
 * Jellyfin cannot resume a converted file, because the file does not exist until it has been converted. Asking for HLS
 * instead gives a fixed list of short pieces, and the server can start converting from any of them. Finished pieces
 * stay on disk, so only the piece in flight is lost.
 */
class Downloader(
    private val client: JellyfinClient,
    private val hasSpace: () -> Boolean = { true },
    private val retryDelaysMs: List<Long> = listOf(1_000, 3_000, 8_000, 20_000),
    /** How long to measure the speed before and after adding a conversion. */
    private val measureMs: Long = 20_000,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    suspend fun download(
        request: DownloadRequest,
        folder: File,
        onProgress: suspend (DownloadProgress) -> Unit = {},
    ): DownloadedMedia = withContext(Dispatchers.IO) {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create the download folder")
        when (request) {
            is DownloadRequest.Converted -> converted(request, folder, onProgress)
            is DownloadRequest.Original -> original(request, folder, onProgress)
        }
    }

    // region Converted files

    @Serializable
    private data class Manifest(val key: String, val durations: List<Double>, val made: MadeVideo? = null)

    private class OpenTranscode(val playSessionId: String, val segments: List<HlsSegment>, val made: MadeVideo?)

    private suspend fun converted(
        request: DownloadRequest.Converted,
        folder: File,
        onProgress: suspend (DownloadProgress) -> Unit,
    ): DownloadedMedia {
        val key = keyOf(request)
        finished(folder, key, request.tracks.subtitleIndex != null)?.let { return it }
        var transcode: OpenTranscode? = null
        try {
            var manifest = Manifest(key, emptyList())
            retrying {
                transcode = open(request)
                manifest = Manifest(key, transcode!!.segments.map { it.seconds }, transcode!!.made)
            }
            prepareFolder(folder, manifest)
            val saved = manifest.durations.indices.filter { File(folder, segmentName(it)).isFile }
            val shares = Shares(manifest.durations.indices - saved.toSet())
            val tally = Tally(manifest.durations, onProgress)
            tally.addSaved(saved, saved.sumOf { File(folder, segmentName(it)).length() })
            // From here on the worker closes it.
            val first = transcode
            transcode = null
            coroutineScope {
                val workers = this
                val helpers = launch { addHelpers(shares, tally) { workers.launch { fetchShare(it, shares, request, manifest, folder, null, tally) } } }
                fetchShare(0, shares, request, manifest, folder, first, tally)
                helpers.cancel()
            }
            // What a helper gave up on after the others had finished.
            while (!shares.isDone) fetchShare(0, shares, request, manifest, folder, null, tally)

            val subtitle = request.tracks.subtitleIndex?.let { index ->
                val file = File(folder, SUBTITLE)
                retrying {
                    writeAtomically(file, client.text(client.subtitleUrl(request.itemId, request.itemId, index)))
                }
                file
            }
            val playlist = File(folder, PLAYLIST)
            writeAtomically(playlist, HlsPlaylist.local(manifest.durations, ::segmentName))
            return DownloadedMedia(playlist, subtitle, folderSize(folder), manifest.made)
        } finally {
            transcode?.let { close(it) }
        }
    }

    /**
     * One conversion can leave most of a processor idle: above all a large one. Several at once use the rest,
     * but on a busy server they only take time from the people streaming. So this adds one at a time, and takes it
     * back unless it clearly helps.
     */
    private suspend fun addHelpers(shares: Shares, tally: Tally, start: (worker: Int) -> Unit) {
        // The first pieces include the time a conversion takes to start.
        tally.measure(0, shares)
        var speed = tally.measure(measureMs, shares)
        for (worker in 1 until PARALLEL) {
            if (!shares.add(worker)) return
            start(worker)
            tally.measure(0, shares)
            val faster = tally.measure(measureMs, shares)
            if (faster < speed * WORTHWHILE) return shares.retire(worker)
            speed = faster
        }
    }

    /**
     * Fetches pieces until none are left. Each worker has its own conversion on the server, which moves on by itself
     * from one piece to the next, so a jump gets a new one.
     */
    private suspend fun fetchShare(
        worker: Int,
        shares: Shares,
        request: DownloadRequest.Converted,
        manifest: Manifest,
        folder: File,
        first: OpenTranscode?,
        tally: Tally,
    ) {
        var transcode = first
        var last: Int? = null
        suspend fun leave() {
            transcode?.let { close(it) }
            transcode = null
        }
        try {
            while (true) {
                val index = shares.next(worker) ?: return
                if (last != null && index != last + 1) leave()
                val file = File(folder, segmentName(index))
                try {
                    // After a break the server can hand out a half-written piece from the old session,
                    // so always continue in a new one.
                    retrying(onRetry = { leave() }) {
                        if (!hasSpace()) throw LowSpaceException()
                        val current = transcode ?: open(request).also { transcode = it }
                        if (current.segments.size != manifest.durations.size || !fits(manifest.made, current.made)) throw SourceChangedException()
                        fetchSegment(current.segments[index].url, file)
                    }
                } catch (e: IOException) {
                    // A server that does not manage several conversions at once can still do them one by one.
                    if (worker == 0 || !(isWorthRetrying(e) || e is TranscodeRefusedException)) throw e
                    shares.giveBack(worker, index)
                    return
                }
                last = index
                tally.add(index, file.length())
            }
        } finally {
            leave()
        }
    }

    /** The missing pieces, in one run for each worker. Whoever has none left takes over part of another run. */
    private class Shares(missing: List<Int>) {
        private val runs = MutableList(PARALLEL) { ArrayDeque<Int>() }.also { it[0] = ArrayDeque(missing) }
        private val retired = mutableSetOf<Int>()

        val isDone: Boolean @Synchronized get() = runs.all { it.isEmpty() }

        /** Gives a new worker its run, or returns false if there is too little left to share. */
        @Synchronized
        fun add(worker: Int): Boolean {
            runs[worker] = takeOver() ?: return false
            return true
        }

        /** The worker stops after its current piece, and the others finish its run. */
        @Synchronized
        fun retire(worker: Int) {
            retired += worker
        }

        @Synchronized
        fun next(worker: Int): Int? {
            if (worker in retired) return null
            if (runs[worker].isEmpty()) runs[worker] = takeOver() ?: return null
            return runs[worker].removeFirst()
        }

        @Synchronized
        fun giveBack(worker: Int, index: Int) {
            runs[worker].addFirst(index)
            retired += worker
        }

        private fun takeOver(): ArrayDeque<Int>? {
            retired.firstOrNull { runs[it].isNotEmpty() }?.let { left -> return runs[left].also { runs[left] = ArrayDeque() } }
            val longest = runs.maxBy { it.size }
            if (longest.size < 2 * SHORTEST_RUN) return null
            return ArrayDeque(List(longest.size / 2) { longest.removeLast() }.asReversed())
        }
    }

    /** Adds up what all workers have fetched. */
    private inner class Tally(private val durations: List<Double>, private val onProgress: suspend (DownloadProgress) -> Unit) {
        private val lock = Mutex()
        private val total = durations.sum()
        private val startedAt = nanoTime()
        private var bytes = 0L
        private var seconds = 0.0
        private val fetched = MutableStateFlow(0.0)

        /** Seconds of video fetched per second from now on, over at least [ms] and a few pieces. */
        suspend fun measure(ms: Long, shares: Shares): Double {
            val before = fetched.value
            val from = nanoTime()
            delay(ms)
            fetched.first { it - before >= MEASURED_SECONDS || shares.isDone }
            return (fetched.value - before) / ((nanoTime() - from) / 1e9)
        }

        suspend fun addSaved(indices: List<Int>, size: Long) {
            if (indices.isEmpty()) return
            bytes = size
            seconds = indices.sumOf { durations[it] }
            onProgress(DownloadProgress(bytes, (seconds / total).toFloat()))
        }

        suspend fun add(index: Int, size: Long) = lock.withLock {
            bytes += size
            seconds += durations[index]
            fetched.value += durations[index]
            val elapsed = (nanoTime() - startedAt) / 1e9
            val speed = if (elapsed > 0) fetched.value / elapsed else null
            onProgress(
                DownloadProgress(
                    bytes = bytes,
                    fraction = (seconds / total).toFloat(),
                    speed = speed?.toFloat(),
                    remainingMs = speed?.let { ((total - seconds) / it * 1000).toLong() },
                ),
            )
        }
    }

    /** The playlist is written last, so with it in place nothing is left to ask the server. */
    private fun finished(folder: File, key: String, wantsSubtitles: Boolean): DownloadedMedia? {
        val playlist = File(folder, PLAYLIST).takeIf { it.isFile } ?: return null
        val manifest = readManifest(folder)?.takeIf { it.key == key } ?: return null
        return DownloadedMedia(playlist, File(folder, SUBTITLE).takeIf { wantsSubtitles }, folderSize(folder), manifest.made)
    }

    private suspend fun open(request: DownloadRequest.Converted): OpenTranscode {
        val started = client.startTranscode(request.itemId, request.spec, request.tracks)
        var url = started.playlistUrl
        var text = client.text(url)
        val variant = HlsPlaylist.firstVariant(text, url)
        if (variant != null) {
            url = variant.url
            text = client.text(url)
        }
        val segments = HlsPlaylist.segments(text, url)
        if (segments.isEmpty()) throw IOException("The server returned an empty playlist")
        return OpenTranscode(started.playSessionId, segments, variant?.toMade())
    }

    private fun HlsVariant.toMade(): MadeVideo? {
        return MadeVideo(width ?: return null, height ?: return null, codec ?: return null)
    }

    /** Spells out the parts, so that a new version of the app still recognizes what an older one has saved. */
    private fun keyOf(request: DownloadRequest.Converted): String {
        val spec = request.spec
        val video = "TranscodeSpec(videoBitrate=${spec.videoBitrate}, audioBitrate=${spec.audioBitrate}, resolution=${spec.resolution})"
        val tracks = "TrackChoice(audioIndex=${request.tracks.audioIndex}, subtitleIndex=${request.tracks.subtitleIndex})"
        return "${request.itemId}|$video|$tracks"
    }

    /** Tells the server to stop converting, even when this download was just cancelled. */
    private suspend fun close(transcode: OpenTranscode) {
        withContext(NonCancellable) {
            withTimeoutOrNull(5_000) {
                try {
                    client.stopTranscode(transcode.playSessionId)
                } catch (_: IOException) {
                    // The server also stops idle conversions by itself.
                }
            }
        }
    }

    private suspend fun fetchSegment(url: HttpUrl, target: File) {
        val part = File(target.path + PART)
        client.stream(url, patient = true) { response -> response.copyTo(part) }
        if (!isTransportStream(part)) {
            part.delete()
            throw IOException("The server returned a damaged piece")
        }
        moveInto(part, target)
    }

    private fun prepareFolder(folder: File, manifest: Manifest) {
        val saved = readManifest(folder)
        if (saved != null && saved.key == manifest.key && saved.durations == manifest.durations && fits(saved.made, manifest.made)) {
            if (saved.made == null) writeAtomically(File(folder, MANIFEST), JellyfinJson.encodeToString(manifest))
            return
        }
        // Different choices, or the video changed on the server: old pieces no longer fit.
        folder.listFiles()?.forEach { it.delete() }
        writeAtomically(File(folder, MANIFEST), JellyfinJson.encodeToString(manifest))
    }

    /**
     * Pieces of different videos cannot be joined. The first test version did not note what was made. Its pieces are
     * as asked up to 720p, but where it asked for 1080p the server often made less.
     */
    private fun fits(saved: MadeVideo?, now: MadeVideo?) = when {
        now == null -> true
        saved == null -> now.height <= Resolution.P720.height
        else -> saved == now
    }

    private fun readManifest(folder: File): Manifest? = File(folder, MANIFEST).takeIf { it.isFile }
        ?.let { runCatching { JellyfinJson.decodeFromString<Manifest>(it.readText()) }.getOrNull() }

    // endregion

    // region Original files

    private suspend fun original(
        request: DownloadRequest.Original,
        folder: File,
        onProgress: suspend (DownloadProgress) -> Unit,
    ): DownloadedMedia {
        val target = File(folder, "original." + request.extension.filter(Char::isLetterOrDigit).ifEmpty { "bin" })
        if (target.isFile) return DownloadedMedia(target, null, target.length())
        val part = File(target.path + PART)
        val validator = File(folder, VALIDATOR)
        retrying { fetchRemainder(client.originalFileUrl(request.itemId), part, validator, onProgress) }
        moveInto(part, target)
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
                RandomAccessFile(part, "rw").use { out ->
                    out.setLength(offset)
                    out.seek(offset)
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
            out.write(buffer, 0, read)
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

    // endregion

    /** Retries network trouble, starting over at the shortest delay for every new step. */
    private suspend fun retrying(onRetry: suspend () -> Unit = {}, block: suspend () -> Unit) {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (!isWorthRetrying(e) || attempt >= retryDelaysMs.size) throw e
                onRetry()
                delay(retryDelaysMs[attempt++])
            }
        }
    }

    private fun isWorthRetrying(e: IOException) = when (e) {
        is LowSpaceException, is TranscodeRefusedException, is SourceChangedException -> false
        is HttpException -> !e.isDenied
        else -> true
    }

    private fun Response.copyTo(file: File) {
        file.outputStream().use { out -> body.byteStream().use { it.copyTo(out, BUFFER_BYTES) } }
    }

    private fun isTransportStream(file: File): Boolean {
        val length = file.length()
        if (length == 0L || length % TS_PACKET != 0L) return false
        return file.inputStream().use { it.read() } == TS_SYNC
    }

    private fun writeAtomically(target: File, text: String) {
        val part = File(target.path + PART)
        part.writeText(text)
        moveInto(part, target)
    }

    private fun moveInto(part: File, target: File) {
        if (!part.renameTo(target)) throw IOException("Cannot save ${target.name}")
    }

    companion object {
        /** Conversions at once. More could use up the memory of a small server. */
        private const val PARALLEL = 3

        /** How much faster another conversion has to make the download. */
        private const val WORTHWHILE = 1.25

        private const val MEASURED_SECONDS = 60.0

        /** In pieces. Starting a conversion takes a few seconds, so shorter runs are not worth one. */
        private const val SHORTEST_RUN = 6

        const val PLAYLIST = "index.m3u8"
        const val SUBTITLE = "subtitles.vtt"
        private const val MANIFEST = "manifest.json"
        private const val VALIDATOR = "validator.txt"
        private const val PART = ".part"
        private const val BUFFER_BYTES = 64 * 1024
        private const val REPORT_EVERY_NS = 500_000_000L
        private const val TS_PACKET = 188
        private const val TS_SYNC = 0x47

        fun segmentName(index: Int) = "%05d.ts".format(Locale.ROOT, index)

        fun folderSize(folder: File): Long = folder.listFiles()?.sumOf { it.length() } ?: 0L
    }
}

class SourceChangedException : IOException("The video changed on the server")
