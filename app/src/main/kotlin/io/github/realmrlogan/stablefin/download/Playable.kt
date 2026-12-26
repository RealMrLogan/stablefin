package io.github.realmrlogan.stablefin.download

import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import io.github.realmrlogan.stablefin.core.Quality
import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.core.VideoCodec
import io.github.realmrlogan.stablefin.data.ItemEntity
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor
import kotlin.math.roundToInt

/** What a decoder has to handle to play a video track. */
data class VideoNeed(val mime: String, val profile: Int?, val width: Int, val height: Int, val frameRate: Double? = null)

/** What this device can decode. Kept apart from the rules so that tests can describe any tablet. */
interface Decoders {
    fun plays(video: VideoNeed): Boolean

    fun playsAudio(mime: String): Boolean
}

/** What a conversion may use so that it plays here: nothing above [largest], and HEVC only if it can go as high. */
data class Limits(val largest: Resolution, val hevc: Boolean) {
    /** The choices for the resolution. Null is automatic. 360p is only for the smallest files. */
    val resolutions: List<Resolution?> = listOf(null) + Resolution.entries.filter { it != Resolution.P360 && it >= largest }

    /** Empty when there is nothing to choose. */
    val codecs: List<VideoCodec> = if (hevc) VideoCodec.entries else emptyList()

    fun codec(wanted: VideoCodec): VideoCodec = if (hevc) wanted else VideoCodec.H264

    /** The nearest choice that is not above [wanted]. */
    fun keep(wanted: Resolution?): Resolution? = wanted?.let { resolutions.firstOrNull { it != null && it >= wanted } }
}

/** Limits for one video, or for this device alone if there is no [item]. */
fun Decoders.limits(item: ItemEntity? = null): Limits {
    fun plays(mime: String, size: Resolution) = plays(VideoNeed(mime, null, size.maxWidth, size.height, item?.sourceFrameRate))
    val source = Quality.largestFor(item?.sourceWidth, item?.sourceHeight)
    val largest = Resolution.entries.firstOrNull { it >= source && plays(MediaFormat.MIMETYPE_VIDEO_AVC, it) } ?: Resolution.P360
    return Limits(largest, plays(MediaFormat.MIMETYPE_VIDEO_HEVC, largest))
}

/** One set of choices for several videos. [Limits.largest] is that of the most detailed one. */
fun Decoders.limits(items: List<ItemEntity>): Limits {
    if (items.isEmpty()) return limits()
    val each = items.map { limits(it) }
    return Limits(each.minOf { it.largest }, each.all { it.hevc })
}

object DeviceDecoders : Decoders {
    private val decoders by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }

    // Asking the system is slow for a whole season, and the answers never change.
    private val answers = ConcurrentHashMap<VideoNeed, Boolean>()

    override fun plays(video: VideoNeed): Boolean = answers.getOrPut(video) { ask(video) }

    private fun ask(video: VideoNeed): Boolean {
        val format = MediaFormat.createVideoFormat(video.mime, video.width, video.height)
        video.profile?.let { format.setInteger(MediaFormat.KEY_PROFILE, it) }
        // Decoders state whole numbers, so 59.94 must not count as more than 59.
        video.frameRate?.let { format.setInteger(MediaFormat.KEY_FRAME_RATE, floor(it).toInt()) }
        return decoders.any { decoder ->
            // A software decoder accepts large videos but cannot keep up with them on a slow tablet.
            val fastEnough = video.width <= SOFTWARE_MAX_WIDTH || !isSoftware(decoder)
            fastEnough && video.mime in decoder.lowerCaseTypes() && decoder.getCapabilitiesForType(video.mime).isFormatSupported(format)
        }
    }

    override fun playsAudio(mime: String) = decoders.any { mime in it.lowerCaseTypes() }

    private fun android.media.MediaCodecInfo.lowerCaseTypes() = supportedTypes.map { it.lowercase(Locale.ROOT) }

    private fun isSoftware(decoder: android.media.MediaCodecInfo) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        decoder.isSoftwareOnly
    } else {
        decoder.name.startsWith("OMX.google.") || decoder.name.startsWith("c2.android.")
    }

    private const val SOFTWARE_MAX_WIDTH = 1280
}

/**
 * Names the part of the original file this device cannot play, or returns null if it should play.
 * Details the server did not report are given the benefit of the doubt.
 */
fun ItemEntity.unplayablePart(decoders: Decoders, audioLanguage: String?): String? {
    val containers = container.orEmpty().split(',').filter { it.isNotBlank() }
    if (containers.isNotEmpty() && containers.none { it in PLAYABLE_CONTAINERS }) return "${containers.first().uppercase(Locale.ROOT)} files"
    return unplayableVideo(decoders) ?: unplayableAudio(decoders, audioLanguage)
}

private fun ItemEntity.unplayableVideo(decoders: Decoders): String? {
    val codec = sourceCodec?.lowercase(Locale.ROOT) ?: return null
    val name = VIDEO_NAMES[codec] ?: codec.uppercase(Locale.ROOT)
    // This kind of Dolby Vision has no ordinary picture underneath, so other decoders show wrong colors.
    if (sourceRange == "DOVI") return "Dolby Vision video"
    val mime = VIDEO_MIMES[codec] ?: return "$name video"
    val depth = sourceBitDepth ?: 8
    // Profiles for editing keep more color or depth than any decoder in a phone or tablet handles.
    if (depth > 10 || STUDIO_PROFILES.any { it in sourceProfile.orEmpty() }) return "studio-quality $name video"
    val profile = when {
        depth > 8 -> TEN_BIT_PROFILES[mime]
        codec == "mpeg4" && "Advanced" in sourceProfile.orEmpty() -> CodecProfileLevel.MPEG4ProfileAdvancedSimple
        else -> null
    }
    val need = VideoNeed(mime, profile, sourceWidth ?: 1920, sourceHeight ?: 1080, sourceFrameRate)
    if (decoders.plays(need)) return null
    val size = if (need.width > 1920) "4K " else ""
    val fast = need.frameRate?.takeIf { it > 31 }?.let { "${it.roundToInt()} fps " }.orEmpty()
    return "$size$fast${if (depth > 8) "10-bit " else ""}$name video"
}

/** One track in the wanted language is enough, because the player picks a track it can play. */
private fun ItemEntity.unplayableAudio(decoders: Decoders, language: String?): String? {
    val wanted = defaultAudio(language) ?: return null
    val candidates = audioTracks.filter { it.language == wanted.language }
    val plays = candidates.any { track ->
        val codec = track.codec?.lowercase(Locale.ROOT) ?: return@any true
        codec.startsWith("pcm_") || AUDIO_MIMES[codec]?.let(decoders::playsAudio) == true
    }
    if (plays) return null
    val codec = wanted.codec.orEmpty().lowercase(Locale.ROOT)
    return "${AUDIO_NAMES[codec] ?: codec.uppercase(Locale.ROOT)} sound"
}

private val PLAYABLE_CONTAINERS = setOf("mkv", "matroska", "webm", "mp4", "m4v", "mov", "3gp", "ts", "mpegts", "m2ts", "flv", "avi", "mpeg", "mpg")

private val VIDEO_MIMES = mapOf(
    "h264" to MediaFormat.MIMETYPE_VIDEO_AVC,
    "hevc" to MediaFormat.MIMETYPE_VIDEO_HEVC,
    "av1" to "video/av01",
    "vp9" to MediaFormat.MIMETYPE_VIDEO_VP9,
    "vp8" to MediaFormat.MIMETYPE_VIDEO_VP8,
    "mpeg4" to MediaFormat.MIMETYPE_VIDEO_MPEG4,
    "mpeg2video" to MediaFormat.MIMETYPE_VIDEO_MPEG2,
)

/** Parts of the names that the server gives to these profiles. */
private val STUDIO_PROFILES = listOf("4:2:2", "4:4:4", "Rext", "Profile 1", "Profile 3", "Professional")

private val TEN_BIT_PROFILES = mapOf(
    MediaFormat.MIMETYPE_VIDEO_AVC to CodecProfileLevel.AVCProfileHigh10,
    MediaFormat.MIMETYPE_VIDEO_HEVC to CodecProfileLevel.HEVCProfileMain10,
    MediaFormat.MIMETYPE_VIDEO_VP9 to CodecProfileLevel.VP9Profile2,
    "video/av01" to 0x2, // AV1ProfileMain10, a constant that only exists from Android 10.
)

private val VIDEO_NAMES = mapOf("h264" to "H.264", "hevc" to "HEVC", "mpeg2video" to "MPEG-2", "mpeg4" to "MPEG-4", "vc1" to "VC-1")

private val AUDIO_MIMES = mapOf(
    "aac" to MediaFormat.MIMETYPE_AUDIO_AAC,
    "mp3" to MediaFormat.MIMETYPE_AUDIO_MPEG,
    "opus" to MediaFormat.MIMETYPE_AUDIO_OPUS,
    "vorbis" to MediaFormat.MIMETYPE_AUDIO_VORBIS,
    "flac" to MediaFormat.MIMETYPE_AUDIO_FLAC,
    "ac3" to MediaFormat.MIMETYPE_AUDIO_AC3,
    "eac3" to MediaFormat.MIMETYPE_AUDIO_EAC3,
    "dts" to "audio/vnd.dts",
    "dca" to "audio/vnd.dts",
    "truehd" to "audio/true-hd",
    "alac" to "audio/alac",
    "mp2" to "audio/mpeg-l2",
)

private val AUDIO_NAMES = mapOf("ac3" to "Dolby Digital", "eac3" to "Dolby Digital Plus", "dts" to "DTS", "dca" to "DTS", "truehd" to "Dolby TrueHD")
