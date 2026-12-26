package io.github.realmrlogan.stablefin.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

enum class Resolution(val maxWidth: Int, val height: Int) {
    P1080(1920, 1080),
    P720(1280, 720),
    P480(854, 480),
    P360(640, 360),
    ;

    val label: String get() = "${height}p"
}

/** What to ask the server for. Bitrates are in bits per second. */
data class TranscodeSpec(
    val videoBitrate: Int,
    val audioBitrate: Int,
    val resolution: Resolution,
) {
    /** Size on disk if the video needs its whole bitrate. Simple scenes come out smaller. */
    fun estimatedBytes(runtimeTicks: Long): Long =
        (withContainer(videoBitrate + audioBitrate) * runtimeTicks / TICKS_PER_SECOND / 8).roundToLong()

    companion object {
        // MPEG-TS adds packet headers, plus padding that costs about the same every second whatever the bitrate.
        // Measured on Jellyfin 12.4.
        private const val CONTAINER_FACTOR = 1.02
        private const val CONTAINER_FIXED = 50_000

        fun withContainer(streams: Int): Double = streams * CONTAINER_FACTOR + CONTAINER_FIXED

        fun withoutContainer(total: Int): Int = ((total - CONTAINER_FIXED) / CONTAINER_FACTOR).toInt()
    }
}

object Quality {
    private const val MIN_VIDEO_BITRATE = 250_000

    /**
     * The server caps the bitrate but aims for constant quality, so a higher cap stops helping at some point.
     * Above this, a file is unlikely to grow, and the size picker stops here.
     */
    const val MAX_TOTAL_BITRATE = 12_000_000

    /** Fixed choices, best first. */
    val presets: List<TranscodeSpec> = listOf(
        forBitrate(8_000_000),
        forBitrate(4_000_000),
        forBitrate(2_500_000),
        forBitrate(1_500_000),
        forBitrate(900_000),
        forBitrate(500_000),
    )

    fun audioBitrateFor(totalBitrate: Int): Int = when {
        totalBitrate >= 3_000_000 -> 192_000
        totalBitrate >= 1_000_000 -> 128_000
        else -> 96_000
    }

    /** Never scales up: a 720p source stays at 720p or below. */
    fun resolutionFor(totalBitrate: Int, sourceWidth: Int? = null): Resolution {
        val byBitrate = when {
            totalBitrate >= 3_000_000 -> Resolution.P1080
            totalBitrate >= 1_400_000 -> Resolution.P720
            totalBitrate >= 700_000 -> Resolution.P480
            else -> Resolution.P360
        }
        if (sourceWidth == null) return byBitrate
        val bySource = Resolution.entries.lastOrNull { it.maxWidth >= sourceWidth } ?: Resolution.P1080
        return if (bySource.maxWidth < byBitrate.maxWidth) bySource else byBitrate
    }

    /** [totalBitrate] covers video, audio and container. */
    fun forBitrate(totalBitrate: Int, sourceWidth: Int? = null): TranscodeSpec {
        val total = min(totalBitrate, MAX_TOTAL_BITRATE)
        val audio = audioBitrateFor(total)
        val video = TranscodeSpec.withoutContainer(total) - audio
        return TranscodeSpec(max(video, MIN_VIDEO_BITRATE), audio, resolutionFor(total, sourceWidth))
    }

    fun forTargetSize(bytes: Long, runtimeTicks: Long, sourceWidth: Int? = null): TranscodeSpec {
        require(runtimeTicks > 0) { "Runtime is unknown" }
        val total = bytes * 8.0 * TICKS_PER_SECOND / runtimeTicks
        return forBitrate(min(total, MAX_TOTAL_BITRATE.toDouble()).toInt(), sourceWidth)
    }

    /** Smallest and largest sizes worth offering for a video. */
    fun sizeRange(runtimeTicks: Long, sourceBytes: Long?): LongRange {
        val smallest = forBitrate(0).estimatedBytes(runtimeTicks)
        val largest = forBitrate(MAX_TOTAL_BITRATE).estimatedBytes(runtimeTicks)
        val cap = if (sourceBytes != null && sourceBytes > smallest) min(largest, sourceBytes) else largest
        return smallest..cap
    }
}
