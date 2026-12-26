package io.github.realmrlogan.stablefin.core

import java.util.Locale
import kotlin.math.ceil
import okhttp3.HttpUrl

data class HlsSegment(val url: HttpUrl, val seconds: Double)

object HlsPlaylist {
    /** Returns the first variant of a master playlist, or null if [text] already lists segments. */
    fun firstVariant(text: String, base: HttpUrl): HttpUrl? {
        if (!text.contains("#EXT-X-STREAM-INF")) return null
        return entries(text).firstNotNullOfOrNull { base.resolve(it) }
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

    private fun entries(text: String) = text.lineSequence().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }
}
