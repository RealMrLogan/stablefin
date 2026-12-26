package io.github.realmrlogan.stablefin.download

import io.github.realmrlogan.stablefin.core.DownloadProgress
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.text.Format

/** Below this, a download takes about as long as watching the video, and people ask why. */
private const val SLOW = 1.5f

/** Says what holds a slow conversion back, or null if it is fast enough. */
fun slowReason(item: ItemEntity, progress: DownloadProgress): String? {
    val speed = progress.speed ?: return null
    if (speed >= SLOW) return null
    if (progress.isNetworkSlow) return "The connection to the server is slow."
    val source = listOfNotNull(
        Format.resolution(item.sourceWidth, item.sourceHeight),
        Format.codec(item.sourceCodec),
        item.sourceBitDepth?.takeIf { it > 8 }?.let { "$it-bit" },
        item.sourceRange?.takeIf { it != "SDR" && it != "Unknown" },
    ).joinToString(" ")
    return "The server is slow to convert this video. Original: $source. Conversions at once: ${progress.conversions}."
}
