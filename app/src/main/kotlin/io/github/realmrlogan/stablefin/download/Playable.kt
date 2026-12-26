package io.github.realmrlogan.stablefin.download

import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import io.github.realmrlogan.stablefin.core.Quality
import io.github.realmrlogan.stablefin.data.ItemEntity
import java.util.Locale

/** What a decoder has to handle to play a video track. */
data class VideoNeed(val mime: String, val profile: Int?, val width: Int, val height: Int)

/** What this device can decode. Kept apart from the rules so that tests can describe any tablet. */
interface Decoders {
    fun plays(video: VideoNeed): Boolean

    fun playsAudio(mime: String): Boolean
}

/** Whether a conversion to HEVC would play here, at the most detail this source can give. */
fun Decoders.playsHevc(sourceWidth: Int? = null): Boolean = Quality.largestFor(sourceWidth).let {
    plays(VideoNeed(MediaFormat.MIMETYPE_VIDEO_HEVC, null, it.maxWidth, it.height))
}

object DeviceDecoders : Decoders {
    private val decoders by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }

    override fun plays(video: VideoNeed): Boolean {
        val format = MediaFormat.createVideoFormat(video.mime, video.width, video.height)
        video.profile?.let { format.setInteger(MediaFormat.KEY_PROFILE, it) }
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
    val deep = (sourceBitDepth ?: 8) > 8
    val need = VideoNeed(mime, if (deep) TEN_BIT_PROFILES[mime] else null, sourceWidth ?: 1920, sourceHeight ?: 1080)
    if (decoders.plays(need)) return null
    val size = if (need.width > 1920) "4K " else ""
    return "$size${if (deep) "10-bit " else ""}$name video"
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
