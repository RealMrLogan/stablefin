package io.github.realmrlogan.stablefin.stream

import android.os.SystemClock
import android.util.Base64
import android.util.Log
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import io.github.realmrlogan.stablefin.core.HlsPlaylist
import io.github.realmrlogan.stablefin.core.JellyfinClient
import io.github.realmrlogan.stablefin.core.MasterVariant
import io.github.realmrlogan.stablefin.core.TrackChoice
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.download.subtitleTracks
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl

/** A stream that is ready to play. [auto] is null for the original file and for one fixed quality. */
class Stream(val media: MediaItem, val qualities: List<StreamQuality>, val auto: AutoQuality?, private val conversions: List<Conversion>) {
    class Conversion(val session: String, val playlist: HttpUrl)

    val isOriginal: Boolean get() = conversions.isEmpty()

    /** What loads now. */
    val quality: StreamQuality get() = qualities[auto?.chosen ?: 0]

    /** The conversion for each bitrate that the player reports. */
    fun session(bitrate: Int): String? = conversions.getOrNull(qualities.indexOfFirst { it.bitrate == bitrate })?.session

    val sessions: List<String> get() = conversions.map { it.session }

    internal val first: Conversion? get() = conversions.getOrNull(auto?.chosen ?: 0)
}

/** Asks the server for streams. */
class Streams(private val client: () -> JellyfinClient?) {
    private fun connected() = client() ?: throw IOException("Not signed in")

    /** In bits per second, or zero if the server did not answer in time. */
    suspend fun measure(): Long = try {
        withTimeoutOrNull(MEASURE_MS) { connected().measureBitrate() } ?: 0
    } catch (e: IOException) {
        Log.i(TAG, "Speed unknown: $e")
        0
    }

    fun original(item: ItemEntity, quality: StreamQuality): Stream =
        Stream(MediaItem.fromUri(connected().originalStreamUrl(item.id).toString()), listOf(quality), null, emptyList())

    /** One or more [qualities], best first. With more than one, playback starts near [startBitrate] and adapts. */
    suspend fun converted(item: ItemEntity, qualities: List<StreamQuality>, startBitrate: Int, audio: Track?): Stream {
        val client = connected()
        val conversions = coroutineScope {
            qualities.map { quality ->
                async {
                    val started = client.startTranscode(item.id, requireNotNull(quality.spec), TrackChoice(audio?.index))
                    // The server's own list holds only one quality. This one leads straight to the pieces.
                    val playlist = started.playlistUrl.toString().replace("/master.m3u8", "/main.m3u8")
                    Stream.Conversion(started.playSessionId, started.playlistUrl.resolve(playlist)!!)
                }
            }.awaitAll()
        }
        val list = HlsPlaylist.master(qualities.zip(conversions) { quality, made -> MasterVariant(made.playlist, quality.bitrate!!, quality.spec!!.resolution) })
        val media = MediaItem.Builder()
            .setUri("data:${MimeTypes.APPLICATION_M3U8};base64,${Base64.encodeToString(list.toByteArray(), Base64.NO_WRAP)}")
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setSubtitleConfigurations(item.subtitleTracks.map { it.toConfiguration(client, item) })
            .build()
        val auto = if (qualities.size > 1) AutoQuality(qualities.map { it.bitrate!! }, startBitrate, SystemClock::elapsedRealtime) else null
        return Stream(media, qualities, auto, conversions)
    }

    /** Makes the server convert the piece at [positionMs] now, so that a change of quality needs no pause. */
    suspend fun warmUp(stream: Stream, positionMs: Long) {
        val playlist = stream.first?.playlist ?: return
        withTimeoutOrNull(WARM_UP_MS) {
            val client = connected()
            var end = 0.0
            val piece = HlsPlaylist.segments(client.text(playlist), playlist).firstOrNull {
                end += it.seconds
                end * 1_000 > positionMs
            } ?: return@withTimeoutOrNull
            client.stream(piece.url, patient = true) { it.body.source().request(1) }
        }
    }

    suspend fun stop(sessions: List<String>) {
        val client = client() ?: return
        sessions.forEach { client.stopTranscode(it) }
    }

    private fun Track.toConfiguration(client: JellyfinClient, item: ItemEntity) =
        MediaItem.SubtitleConfiguration.Builder(client.subtitleUrl(item.id, item.id, index).toString().toUri())
            .setMimeType(MimeTypes.TEXT_VTT)
            .setLabel(label)
            .setLanguage(language)
            .build()

    private companion object {
        const val TAG = "Streams"
        const val MEASURE_MS = 3_000L
        const val WARM_UP_MS = 10_000L
    }
}
