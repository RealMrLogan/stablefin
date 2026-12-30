package io.github.realmrlogan.stablefin.ui

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.realmrlogan.stablefin.core.TICKS_PER_SECOND
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.stream.Stream
import io.github.realmrlogan.stablefin.stream.StreamQuality
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import java.util.Locale

/** What the player is doing, in a sentence, and the facts behind it. Facts that are not known are left out. */
data class PlayerDetails(val summary: String, val facts: List<Pair<String, String>>)

@OptIn(UnstableApi::class)
internal fun playerDetails(
    player: ExoPlayer,
    item: ItemEntity?,
    download: DownloadEntity?,
    stream: Stream?,
    leftOriginal: Boolean,
    networkBitrate: Long,
): PlayerDetails {
    val size = player.videoSize.takeIf { it.width > 0 }
    val bitrate = when {
        stream?.isOriginal == true -> item?.sourceBitrate
        stream != null -> player.videoFormat?.bitrate?.takeIf { it > 0 }?.toLong() ?: stream.quality.bitrate?.toLong()
        download != null && item != null && item.runtimeTicks > 0 -> (download.bytes * 8.0 * TICKS_PER_SECOND / item.runtimeTicks).toLong()
        else -> null
    }
    val codec = if (stream?.isOriginal == true) Format.codec(item?.sourceCodec) else formatName(player.videoFormat?.sampleMimeType)
    val facts = listOf(
        "Playing" to listOfNotNull(size?.let { Format.resolution(it.width, it.height) }, codec, bitrate?.let(Format::rate)).joinToString(", "),
        "Source" to when {
            stream == null -> "Direct from storage"
            stream.isOriginal -> "Sent as it is"
            else -> "Converted by server"
        },
        "Original" to item?.let {
            listOfNotNull(Format.resolution(it.sourceWidth, it.sourceHeight), Format.codec(it.sourceCodec), it.sourceBitrate?.let(Format::rate)).joinToString(", ")
        }.orEmpty(),
        "Sound" to player.audioFormat?.let { listOfNotNull(formatName(it.sampleMimeType), channels(it.channelCount)).joinToString(", ") }.orEmpty(),
        "Connection" to if (stream == null || networkBitrate == 0L) "" else Format.rate(networkBitrate),
        "Loaded ahead" to if (stream == null) "" else "${player.totalBufferedDuration / 1_000} seconds",
    )
    return PlayerDetails(summary(stream, leftOriginal), facts.filter { it.second.isNotEmpty() })
}

internal fun summary(stream: Stream?, leftOriginal: Boolean): String {
    if (stream == null) return "Playing the file saved on this $thisDevice. No connection needed."
    if (stream.isOriginal) return "Playing the original file, not converted."
    val now = stream.quality
    val auto = stream.auto ?: return "Staying at ${now.shortName}, as you chose."
    val before = stream.qualities.firstOrNull { it.bitrate == auto.before }
    return when {
        before == null && leftOriginal -> "The original file loaded too slowly, so Automatic switched to ${now.shortName}."
        before == null -> "Automatic picked ${now.shortName} for this connection."
        before.bitrate!! < now.bitrate!! -> "Automatic went from ${before.nameNextTo(now)} to ${now.nameNextTo(before)}."
        else -> "Streaming slowed down, so Automatic went from ${before.nameNextTo(now)} to ${now.nameNextTo(before)}."
    }
}

private val StreamQuality.shortName: String get() = spec?.resolution?.label ?: label

/** Two steps can have the same resolution. Then only the bitrate tells them apart. */
private fun StreamQuality.nameNextTo(other: StreamQuality) = if (shortName == other.shortName) label else shortName

private fun formatName(mime: String?): String? = when (val name = mime?.substringAfter('/')) {
    null -> null
    "avc" -> "H.264"
    "hevc" -> "HEVC"
    "av01" -> "AV1"
    "x-vnd.on2.vp9" -> "VP9"
    "mp4a-latm" -> "AAC"
    "mpeg" -> "MP3"
    "ac3" -> "Dolby Digital"
    "eac3", "eac3-joc" -> "Dolby Digital Plus"
    else -> name.uppercase(Locale.ROOT)
}

private fun channels(count: Int): String? = when (count) {
    1 -> "mono"
    2 -> "stereo"
    6 -> "5.1"
    8 -> "7.1"
    else -> null
}
