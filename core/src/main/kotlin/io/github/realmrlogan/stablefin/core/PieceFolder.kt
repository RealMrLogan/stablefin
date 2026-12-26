package io.github.realmrlogan.stablefin.core

import java.io.File
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable

/** What a folder with converted pieces holds. [key] says what was asked for. */
@Serializable
internal data class Manifest(val key: String, val durations: List<Double>, val made: MadeVideo? = null)

/** The folder of one converted video: its pieces, the list of them, and the finished playlist. */
internal class PieceFolder(private val folder: File) {
    fun piece(index: Int) = File(folder, segmentName(index))

    fun savedPieces(manifest: Manifest): List<Int> = manifest.durations.indices.filter { piece(it).isFile }

    /** The playlist is written last, so with it in place nothing is left to ask the server. */
    fun finished(key: String, wantsSubtitles: Boolean): DownloadedMedia? {
        if (!playlist.isFile) return null
        val manifest = readManifest()?.takeIf { it.key == key } ?: return null
        return media(manifest, subtitle.takeIf { wantsSubtitles })
    }

    fun finish(manifest: Manifest, subtitles: String?): DownloadedMedia {
        if (subtitles != null) subtitle.replaceWith(subtitles)
        playlist.replaceWith(HlsPlaylist.local(manifest.durations, ::segmentName))
        return media(manifest, subtitle.takeIf { subtitles != null })
    }

    /** Keeps the pieces that fit [manifest] and discards everything else. */
    fun prepare(manifest: Manifest) {
        val saved = readManifest()
        if (saved != null && saved.key == manifest.key && saved.durations == manifest.durations && fits(saved.made, manifest.made)) {
            if (saved.made == null) write(manifest)
            return
        }
        // Different choices, or the video changed on the server: old pieces no longer fit.
        folder.listFiles()?.forEach { it.delete() }
        write(manifest)
    }

    private val playlist = File(folder, Downloader.PLAYLIST)
    private val subtitle = File(folder, "subtitles.vtt")
    private val manifestFile = File(folder, "manifest.json")

    private fun media(manifest: Manifest, subtitle: File?) =
        DownloadedMedia(playlist, subtitle, folder.listFiles()?.sumOf { it.length() } ?: 0L, manifest.made)

    private fun write(manifest: Manifest) = manifestFile.replaceWith(JellyfinJson.encodeToString(manifest))

    private fun readManifest(): Manifest? = manifestFile.takeIf { it.isFile }
        ?.let { runCatching { JellyfinJson.decodeFromString<Manifest>(it.readText()) }.getOrNull() }

    companion object {
        fun segmentName(index: Int) = "%05d.ts".format(Locale.ROOT, index)

        /**
         * Pieces of different videos cannot be joined. The first test version did not note what was made. Its pieces are
         * as asked up to 720p, but where it asked for 1080p the server often made less.
         */
        fun fits(saved: MadeVideo?, now: MadeVideo?) = when {
            now == null -> true
            saved == null -> now.height <= Resolution.P720.height
            else -> saved == now
        }
    }
}
