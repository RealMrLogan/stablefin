package io.github.realmrlogan.stablefin.core

import java.util.Locale
import kotlin.math.ceil
import okhttp3.HttpUrl

data class HlsSegment(val url: HttpUrl, val seconds: Double)

/** What the server says it is making. Nulls mean that it did not say. */
data class HlsVariant(val url: HttpUrl, val width: Int?, val height: Int?, val codec: VideoCodec?)

object HlsPlaylist {
    /** Returns the first variant of a master playlist, or null if [text] already lists segments. */
    fun firstVariant(text: String, base: HttpUrl): HlsVariant? {
        val lines = text.lineSequence().map(String::trim).filter { it.isNotEmpty() }.toList()
        val at = lines.indexOfFirst { it.startsWith("#EXT-X-STREAM-INF") }
        if (at < 0) return null
        val url = lines.drop(at + 1).firstOrNull { !it.startsWith("#") }?.let(base::resolve) ?: return null
        val size = RESOLUTION.find(lines[at])?.groupValues
        val codecs = CODECS.find(lines[at])?.groupValues?.get(1).orEmpty()
        return HlsVariant(
            url = url,
            width = size?.get(1)?.toInt(),
            height = size?.get(2)?.toInt(),
            codec = when {
                "hvc1" in codecs || "hev1" in codecs -> VideoCodec.HEVC
                "avc1" in codecs || "avc3" in codecs -> VideoCodec.H264
                else -> null
            },
        )
    }

    fun segments(text: String, base: HttpUrl): List<HlsSegment> {
        val result = ArrayList<HlsSegment>()
        var seconds = 0.0
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF:") ->
                    seconds = line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                line.isEmpty() || line.startsWith("#") -> Unit
                else -> base.resolve(line)?.let { result += HlsSegment(it, seconds) }
            }
        }
        return result
    }

    /** A playlist whose segments sit next to it on disk. */
    fun local(durations: List<Double>, fileName: (Int) -> String): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        appendLine("#EXT-X-PLAYLIST-TYPE:VOD")
        appendLine("#EXT-X-TARGETDURATION:${ceil(durations.maxOrNull() ?: 0.0).toInt()}")
        appendLine("#EXT-X-MEDIA-SEQUENCE:0")
        durations.forEachIndexed { index, seconds ->
            appendLine(String.format(Locale.ROOT, "#EXTINF:%.6f,", seconds))
            appendLine(fileName(index))
        }
        appendLine("#EXT-X-ENDLIST")
    }

    private val RESOLUTION = Regex("RESOLUTION=(\\d+)x(\\d+)")
    private val CODECS = Regex("CODECS=\"([^\"]*)\"")
}
