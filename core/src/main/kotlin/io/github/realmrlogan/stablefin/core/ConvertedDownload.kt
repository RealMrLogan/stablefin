package io.github.realmrlogan.stablefin.core

import java.io.File
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl

/**
 * Downloads a converted video in pieces, with as many conversions at once as the server has room for.
 *
 * Jellyfin cannot resume a converted file, because the file does not exist until it has been converted. Asking for HLS
 * instead gives a fixed list of short pieces, and the server can start converting from any of them. Finished pieces
 * stay on disk, so only the piece in flight is lost.
 */
internal class ConvertedDownload(
    private val client: JellyfinClient,
    private val hasSpace: () -> Boolean,
    private val retrying: Retrying,
    private val measureMs: Long,
    private val restMs: Long,
    private val maxConversions: Int,
    private val nanoTime: () -> Long,
) {
    private class OpenTranscode(val playSessionId: String, val segments: List<HlsSegment>, val made: MadeVideo?)

    suspend fun download(
        request: DownloadRequest.Converted,
        folder: PieceFolder,
        onProgress: suspend (DownloadProgress) -> Unit,
    ): DownloadedMedia {
        val key = keyOf(request)
        folder.finished(key, request.tracks.subtitleIndex != null)?.let { return it }
        val first = retrying { open(request) }
        val manifest = Manifest(key, first.segments.map { it.seconds }, first.made)
        val job = try {
            folder.prepare(manifest)
            val saved = folder.savedPieces(manifest)
            val tally = SpeedTally(manifest.durations, nanoTime, onProgress)
            tally.addSaved(saved, saved.sumOf { folder.piece(it).length() })
            Job(request, folder, manifest, PieceShares(manifest.durations.indices - saved.toSet()), tally)
        } catch (e: Throwable) {
            close(first)
            throw e
        }
        job.fetchAll(first)
        val subtitles = request.tracks.subtitleIndex?.let { index ->
            retrying { client.text(client.subtitleUrl(request.itemId, request.itemId, index)) }
        }
        return folder.finish(manifest, subtitles)
    }

    /** One video on its way: what was asked for, where it goes, and how the work is shared. */
    private inner class Job(
        private val request: DownloadRequest.Converted,
        private val folder: PieceFolder,
        private val manifest: Manifest,
        private val shares: PieceShares,
        private val tally: SpeedTally,
    ) {
        /** Uses the conversion that is already open, and closes it. */
        suspend fun fetchAll(first: OpenTranscode) {
            coroutineScope {
                val workers = this
                val helpers = launch { balance { worker -> workers.launch { fetchShare(worker) } } }
                fetchShare(MAIN_WORKER, first)
                helpers.cancel()
            }
            // What a helper gave up on after the others had finished.
            while (!shares.isDone) fetchShare(MAIN_WORKER)
        }

        /**
         * One conversion can leave most of a processor idle. Several at once use the rest, but on a busy server they only
         * take time from the people streaming. So this adds one at a time while that clearly helps. If the download
         * becomes much slower later, somebody else needs the server: this drops to one conversion, and tries again
         * after a rest.
         */
        private suspend fun balance(start: (worker: Int) -> Unit) {
            while (true) {
                val helpers = mutableListOf<Int>()
                val speed = addHelpers(helpers, start)
                while (helpers.isNotEmpty()) {
                    val now = tally.measure(3 * measureMs, helpers.size + 1, shares)
                    if (now >= speed * MUCH_SLOWER && !shares.isDone) continue
                    helpers.forEach(shares::retire)
                    helpers.clear()
                }
                delay(restMs)
            }
        }

        /** Fills [helpers] while each one more makes the download clearly faster. Returns the speed with all of them. */
        private suspend fun addHelpers(helpers: MutableList<Int>, start: (worker: Int) -> Unit): Double {
            // The first pieces include the time a conversion takes to start.
            tally.measure(0, 1, shares)
            var speed = tally.measure(measureMs, 1, shares)
            while (helpers.size + 1 < maxConversions) {
                val worker = shares.add() ?: break
                start(worker)
                helpers += worker
                val running = helpers.size + 1
                tally.measure(0, running, shares)
                val faster = tally.measure(measureMs, running, shares)
                if (faster < speed * (1 + WORTHWHILE / running)) {
                    shares.retire(worker)
                    helpers -= worker
                    break
                }
                speed = faster
            }
            return speed
        }

        /**
         * Fetches pieces until none are left. Each worker has its own conversion on the server, which moves on by itself
         * from one piece to the next, so a jump gets a new one.
         */
        private suspend fun fetchShare(worker: Int, first: OpenTranscode? = null) {
            var transcode = first
            var last: Int? = null
            if (first != null) tally.conversions.incrementAndGet()
            suspend fun leave() {
                transcode?.let {
                    tally.conversions.decrementAndGet()
                    close(it)
                }
                transcode = null
            }
            try {
                while (true) {
                    val index = shares.next(worker) ?: return
                    if (last != null && index != last + 1) leave()
                    val file = folder.piece(index)
                    try {
                        // After a break the server can hand out a half-written piece from the old session,
                        // so always continue in a new one.
                        retrying(onRetry = { leave() }) {
                            if (!hasSpace()) throw LowSpaceException()
                            val current = transcode ?: open(request).also {
                                transcode = it
                                tally.conversions.incrementAndGet()
                            }
                            if (!manifest.fits(current)) throw SourceChangedException()
                            fetchSegment(current.segments[index].url, file, tally)
                        }
                    } catch (e: IOException) {
                        // A server that does not manage several conversions at once can still do them one by one.
                        if (worker == MAIN_WORKER || !(e.isWorthRetrying() || e is TranscodeRefusedException)) throw e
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
    }

    private fun Manifest.fits(transcode: OpenTranscode) =
        transcode.segments.size == durations.size && PieceFolder.fits(made, transcode.made)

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

    private suspend fun fetchSegment(url: HttpUrl, target: File, tally: SpeedTally) {
        val part = target.unfinished
        val askedAt = nanoTime()
        client.stream(url, patient = true) { response ->
            val answeredAt = nanoTime()
            part.receive(response.body.byteStream())
            tally.timed(waiting = answeredAt - askedAt, receiving = nanoTime() - answeredAt)
        }
        if (!isTransportStream(part)) {
            part.delete()
            throw IOException("The server returned a damaged piece")
        }
        part.moveInto(target)
    }

    private fun isTransportStream(file: File): Boolean {
        val length = file.length()
        if (length == 0L || length % TS_PACKET != 0L) return false
        return file.inputStream().use { it.read() } == TS_SYNC
    }

    private companion object {
        /** The one that always runs. The others only help. */
        const val MAIN_WORKER = 0

        /** How much of a fair share another conversion has to add. On an idle server it adds a whole one. */
        const val WORTHWHILE = 0.5

        /** Films vary, so a smaller drop says nothing about the server. */
        const val MUCH_SLOWER = 0.6

        const val TS_PACKET = 188
        const val TS_SYNC = 0x47
    }
}
