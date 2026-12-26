package io.github.realmrlogan.stablefin.download

import io.github.realmrlogan.stablefin.core.Quality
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

/** The choice the app starts from, following the download rules in settings. */
fun Settings.usualChoice(item: ItemEntity): DownloadChoice {
    val range = Quality.sizeRange(item.runtimeTicks, item.sourceBytes)
    val bytes = usualBytes(item.runtimeTicks).coerceIn(range)
    return DownloadChoice(
        spec = if (item.runtimeTicks > 0) Quality.forTargetSize(bytes, item.runtimeTicks, item.sourceWidth, keepResolution, codec) else null,
        audio = item.defaultAudio(audioLanguage),
        subtitle = item.subtitleIn(subtitleLanguage),
        onCard = saveToCard,
    )
}
