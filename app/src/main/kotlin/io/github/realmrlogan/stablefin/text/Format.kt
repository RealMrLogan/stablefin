package io.github.realmrlogan.stablefin.text

import android.content.res.Resources
import io.github.realmrlogan.stablefin.core.TICKS_PER_SECOND
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadProblem
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Poster
import java.util.Locale

/** What to call this device in the app's texts. Reads the whole screen, so split screen does not change it. */
val thisDevice: String
    get() = if (Resources.getSystem().configuration.smallestScreenWidthDp < 600) "phone" else "tablet"

object Format {
    fun size(bytes: Long): String = when {
        bytes >= 950_000_000 -> "%.1f GB".format(Locale.ROOT, bytes / 1e9)
        else -> "${(bytes / 1e6).toLong().coerceAtLeast(if (bytes > 0) 1 else 0)} MB"
    }

    fun duration(ticks: Long): String {
        val minutes = ((ticks / TICKS_PER_SECOND + 30) / 60).coerceAtLeast(1)
        return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
    }

    fun remaining(ms: Long): String {
        val minutes = (ms + 30_000) / 60_000
        return when {
            minutes < 1 -> "Less than a minute left"
            minutes >= 60 -> "About ${minutes / 60} h ${minutes % 60} min left"
            else -> "About $minutes min left"
        }
    }

    fun rate(bitsPerSecond: Long): String = "%.1f Mbps".format(Locale.ROOT, bitsPerSecond / 1e6)

    fun clock(ms: Long): String {
        val seconds = ms / 1000
        val h = seconds / 3600
        val m = seconds / 60 % 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(Locale.ROOT, h, m, s) else "%d:%02d".format(Locale.ROOT, m, s)
    }

    fun resolution(width: Int?, height: Int?): String? = when {
        width == null || height == null -> null
        maxOf(width, height) > 2600 -> "4K"
        // Wide movies have fewer lines than their name says, and 4:3 videos are narrower.
        maxOf(width, height) > 1900 || minOf(width, height) > 1000 -> "1080p"
        maxOf(width, height) > 1200 || minOf(width, height) > 700 -> "720p"
        maxOf(width, height) > 800 -> "480p"
        else -> "${minOf(width, height)}p"
    }

    fun codec(name: String?): String? = when (name?.lowercase(Locale.ROOT)) {
        null -> null
        "h264" -> "H.264"
        "hevc", "h265" -> "HEVC"
        else -> name.uppercase(Locale.ROOT)
    }

    fun title(item: Poster): String =
        if (item.type == ItemType.Episode) "${item.seriesName.orEmpty()}, ${episodeCode(item)}, ${item.name}" else item.name

    fun episodeCode(item: Poster): String = "S${item.season ?: 0} E${item.episode ?: 0}"

    fun yearAndLength(year: Int?, ticks: Long): String =
        listOfNotNull(year?.toString(), if (ticks > 0) duration(ticks) else null).joinToString(", ")

    fun timeLeft(item: Poster): String = "${duration((item.runtimeTicks - item.positionTicks).coerceAtLeast(0))} left"

    /** Why a download waits or failed, or null if nothing is wrong. */
    fun problem(download: DownloadEntity): String? {
        val storage = if (download.onCard) "microSD card" else "$thisDevice storage"
        return when (DownloadProblem.of(download.error)) {
            DownloadProblem.ServerAway -> "Waiting for the server"
            DownloadProblem.StorageAway -> "Waiting for the $storage"
            DownloadProblem.SignInExpired -> "Sign in again to continue"
            DownloadProblem.NoAnswer -> "The server did not respond"
            DownloadProblem.NoSpace -> "Not enough space"
            DownloadProblem.StorageRefused -> "Cannot save to the $storage"
            DownloadProblem.SourceChanged -> "The video changed on the server"
            DownloadProblem.ConversionRefused -> "The server could not convert this video"
            DownloadProblem.NotAllowed -> "Your account does not have download permission"
            DownloadProblem.Gone -> "The video is no longer on the server"
            null -> download.error
        }
    }

    fun place(download: DownloadEntity) = if (download.onCard) "microSD" else "$thisDevice storage"

    /** The server treats the bitrate as a limit, so a converted file can only come out smaller. */
    fun expected(download: DownloadEntity): String =
        if (download.kind == DownloadKind.Original) size(download.expectedBytes) else "up to ${size(download.expectedBytes)}"

    fun quality(download: DownloadEntity): String =
        if (download.kind == DownloadKind.Original) "original quality" else download.qualityLabel
}
