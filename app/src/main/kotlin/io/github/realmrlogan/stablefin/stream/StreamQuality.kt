package io.github.realmrlogan.stablefin.stream

import io.github.realmrlogan.stablefin.core.Quality
import io.github.realmrlogan.stablefin.core.TranscodeSpec
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.download.COMPACT_CODECS
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.download.unplayablePart
import io.github.realmrlogan.stablefin.text.Format

/** One choice for streaming. The original file has neither [bitrate] nor [spec], and needs no work from the server. */
data class StreamQuality(val bitrate: Int?, val spec: TranscodeSpec?, val label: String)

private val STREAM_BITRATES = listOf(12_000_000, 8_000_000, 6_000_000, 4_000_000, 2_500_000, 1_500_000, 900_000, 500_000)

/** Best first. Leaves out what this device cannot play, and bitrates that would only inflate the source. */
fun ItemEntity.streamQualities(decoders: Decoders, audioLanguage: String?): List<StreamQuality> {
    val original = StreamQuality(null, null, listOfNotNull("Original", sourceBitrate?.let(Format::rate)).joinToString(", "))
        .takeIf { sourceCodec != null && unplayablePart(decoders, audioLanguage) == null }
    // Newer formats need about half the bitrate of H.264.
    val enough = sourceBitrate?.let { if (sourceCodec in COMPACT_CODECS) it * 2 else it } ?: Long.MAX_VALUE
    val useful = STREAM_BITRATES.filterIndexed { index, _ -> (STREAM_BITRATES.getOrNull(index + 1) ?: 0) < enough }
    val largest = decoders.limits(this).largest
    return listOfNotNull(original) + useful.map {
        val spec = Quality.forBitrate(it, largest)
        StreamQuality(it, spec, "${spec.resolution.label}, ${Format.rate(it.toLong())}")
    }
}

/** The choice for a [bitrate] picked earlier, perhaps for another video. Never one that needs a faster connection. */
fun List<StreamQuality>.closestTo(bitrate: Int?): StreamQuality =
    if (bitrate == null) first() else filter { it.bitrate != null }.let { all -> all.firstOrNull { it.bitrate!! <= bitrate } ?: all.last() }

/** The steps for automatic quality. Above 8 Mbps a picture hardly gets better, but conversion gets slower. */
fun List<StreamQuality>.forAutomatic(): List<StreamQuality> =
    filter { it.bitrate != null }.let { all -> all.filter { it.bitrate in AUTO_BITRATES }.ifEmpty { all.takeLast(1) } }

private val AUTO_BITRATES = setOf(8_000_000, 4_000_000, 2_500_000, 1_500_000, 900_000, 500_000)
