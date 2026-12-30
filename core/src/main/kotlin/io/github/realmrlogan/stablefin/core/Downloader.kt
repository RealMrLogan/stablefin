package io.github.realmrlogan.stablefin.core

import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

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
    /** Seconds of video fetched per second over the last minute, for conversions. */
    val speed: Float? = null,
    val remainingMs: Long? = null,
    /** How many conversions the server runs for this download. */
    val conversions: Int = 0,
    /** Whether receiving the pieces takes longer than waiting for the server to make them. */
    val isNetworkSlow: Boolean = false,
)

/** [made] is what the server really made, which can differ from what it was asked for. Null for original files. */
data class DownloadedMedia(val mediaFile: File, val subtitleFile: File?, val bytes: Long, val made: MadeVideo? = null)

@Serializable
data class MadeVideo(val width: Int, val height: Int, val codec: VideoCodec)

class LowSpaceException : IOException("Not enough free space")

/** The phone, tablet or memory card did not take the file. The server and the network are fine. */
class StorageException(message: String, cause: IOException? = null) : IOException(message, cause)

class SourceChangedException : IOException("The video changed on the server")

/** Downloads one video into its own folder and can carry on after any interruption. */
class Downloader(
    private val client: JellyfinClient,
    private val hasSpace: () -> Boolean = { true },
    retryDelaysMs: List<Long> = listOf(1_000, 3_000, 8_000, 20_000),
    /** How long to measure the speed before and after adding a conversion. */
    private val measureMs: Long = 20_000,
    /** How long to leave a busy server alone before trying several conversions again. */
    private val restMs: Long = 10 * 60_000,
    /** Each one takes memory on the server: about 0.2 GB, and 0.6 GB for a 4K original. */
    private val maxConversions: Int = 6,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val retrying = Retrying(retryDelaysMs)

    suspend fun download(
        request: DownloadRequest,
        folder: File,
        onProgress: suspend (DownloadProgress) -> Unit = {},
    ): DownloadedMedia = withContext(Dispatchers.IO) {
        if (!folder.isDirectory && !folder.mkdirs()) throw StorageException("Cannot create the download folder")
        when (request) {
            is DownloadRequest.Converted ->
                ConvertedDownload(client, hasSpace, retrying, measureMs, restMs, maxConversions, nanoTime).download(request, PieceFolder(folder), onProgress)
            is DownloadRequest.Original -> OriginalDownload(client, hasSpace, retrying, nanoTime).download(request, folder, onProgress)
        }
    }

    companion object {
        const val PLAYLIST = "index.m3u8"
    }
}
