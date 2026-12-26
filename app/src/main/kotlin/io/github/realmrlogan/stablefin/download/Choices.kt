package io.github.realmrlogan.stablefin.download

import io.github.realmrlogan.stablefin.core.Quality
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.core.TICKS_PER_SECOND
import io.github.realmrlogan.stablefin.core.TranscodeSpec
import io.github.realmrlogan.stablefin.core.VideoCodec
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.data.TrackKind

/** What the person picked for one video. A null [spec] means the original file. */
data class DownloadChoice(
    val spec: TranscodeSpec?,
    val audio: Track? = null,
    val subtitle: Track? = null,
    val onCard: Boolean = false,
) {
    val kind: DownloadKind get() = if (spec == null) DownloadKind.Original else DownloadKind.Converted

    fun expectedBytes(item: ItemEntity): Long =
        spec?.estimatedBytes(item.runtimeTicks) ?: item.sourceBytes ?: 0
}

/** Such as "720p" or "720p HEVC". H.264 is the usual case, so it goes without saying. */
fun qualityLabel(resolution: String, codec: VideoCodec): String =
    if (codec == VideoCodec.H264) resolution else "$resolution ${codec.label}"

val TranscodeSpec.label: String get() = qualityLabel(resolution.label, codec)

val ItemEntity.audioTracks: List<Track> get() = tracks.filter { it.kind == TrackKind.Audio }
val ItemEntity.subtitleTracks: List<Track> get() = tracks.filter { it.kind == TrackKind.Subtitle }

fun ItemEntity.defaultAudio(language: String?): Track? =
    audioTracks.firstOrNull { language != null && it.language == language }
        ?: audioTracks.firstOrNull { it.isDefault }
        ?: audioTracks.firstOrNull()

fun ItemEntity.subtitleIn(language: String?): Track? =
    if (language == null) null else subtitleTracks.firstOrNull { it.language == language }

fun Settings.usualBytes(runtimeTicks: Long): Long =
    (megabytesPerHour * 1_000_000.0 * runtimeTicks / TICKS_PER_SECOND / 3600).toLong()

/**
 * Whether these choices leave the original file as it is. The details must be known, because a file that turns out not
 * to play is of no use offline.
 */
fun ItemEntity.canCopy(decoders: Decoders, keep: Resolution?, audio: Track?, subtitle: Track?): Boolean =
    keep == null && subtitle == null && audio == defaultAudio(null) &&
        sourceBytes != null && sourceCodec != null && unplayablePart(decoders, null) == null

/** The download that comes closest to [bytes]: a conversion, or the original where it fits and plays here. */
fun ItemEntity.choose(
    bytes: Long,
    keep: Resolution?,
    codec: VideoCodec,
    audio: Track?,
    subtitle: Track?,
    onCard: Boolean,
    decoders: Decoders,
): DownloadChoice {
    val original = DownloadChoice(null, audio, subtitle, onCard)
    // Without a running time the server cannot convert.
    if (runtimeTicks <= 0) return original
    if (bytes >= (sourceBytes ?: Long.MAX_VALUE) && canCopy(decoders, keep, audio, subtitle)) return original
    val limits = decoders.limits(this)
    val size = bytes.coerceIn(Quality.sizeRange(runtimeTicks, sourceBytes))
    return original.copy(spec = Quality.forTargetSize(size, runtimeTicks, limits.largest, keep, limits.codec(codec)))
}

/** The choice the app starts from, following the download rules in settings. */
fun Settings.usualChoice(item: ItemEntity, decoders: Decoders): DownloadChoice = item.choose(
    usualBytes(item.runtimeTicks), keepResolution, codec, item.defaultAudio(audioLanguage), item.subtitleIn(subtitleLanguage), saveToCard, decoders,
)
