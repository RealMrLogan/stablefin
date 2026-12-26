package io.github.realmrlogan.stablefin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityTest {
    @Test
    fun `4 to 3 and tall videos keep their lines where they can`() {
        assertEquals(Resolution.P480, Quality.largestFor(640, 480))
        assertEquals(Resolution.P720, Quality.largestFor(720, 576))
        assertEquals(Resolution.P1080, Quality.largestFor(1440, 1080))
        assertEquals(Resolution.P1080, Quality.largestFor(1080, 1920))
        assertEquals(Resolution.P1080, Quality.largestFor(null, null))
    }

    private val twoHours = 2 * 3600 * TICKS_PER_SECOND

    @Test
    fun `target size comes back as the estimate`() {
        val target = 2_000_000_000L
        val spec = Quality.forTargetSize(target, twoHours)
        assertEquals(target.toDouble(), spec.estimatedBytes(twoHours).toDouble(), target * 0.001)
        assertEquals(Resolution.P720, spec.resolution)
    }

    @Test
    fun `resolution follows bitrate`() {
        assertEquals(Resolution.P1080, Quality.resolutionFor(3_000_000))
        assertEquals(Resolution.P720, Quality.resolutionFor(2_999_999))
        assertEquals(Resolution.P480, Quality.resolutionFor(1_399_999))
        assertEquals(Resolution.P360, Quality.resolutionFor(699_999))
    }

    @Test
    fun `never scales up`() {
        assertEquals(Resolution.P720, Quality.resolutionFor(8_000_000, Quality.largestFor(1280, 720)))
        assertEquals(Resolution.P480, Quality.resolutionFor(8_000_000, Quality.largestFor(720, 480)))
        assertEquals(Resolution.P1080, Quality.resolutionFor(8_000_000, Quality.largestFor(3840, 2160)))
    }

    @Test
    fun `a kept resolution ignores the bitrate but not the source`() {
        assertEquals(Resolution.P1080, Quality.forBitrate(500_000, keep = Resolution.P1080).resolution)
        assertEquals(Resolution.P720, Quality.forBitrate(500_000, largest = Resolution.P720, keep = Resolution.P1080).resolution)
        assertEquals(Resolution.P480, Quality.forBitrate(8_000_000, keep = Resolution.P480).resolution)
        assertEquals(Quality.forBitrate(1_500_000).totalBitrate, Quality.forBitrate(1_500_000, keep = Resolution.P1080).totalBitrate)
    }

    @Test
    fun `strain counts steps above the comfortable resolution`() {
        fun strain(bitrate: Int, codec: VideoCodec = VideoCodec.H264) =
            Quality.strain(Quality.forBitrate(bitrate, keep = Resolution.P1080, codec = codec))
        assertEquals(listOf(0, 1, 2, 3), listOf(4_000_000, 2_000_000, 1_000_000, 500_000).map { strain(it) })
        assertEquals(0, strain(3_000_000))
        assertEquals(0, strain(2_000_000, VideoCodec.HEVC))
        assertEquals(-2, Quality.strain(Quality.forBitrate(4_000_000, keep = Resolution.P480)))
    }

    @Test
    fun `HEVC keeps more detail at the same bitrate`() {
        assertEquals(Resolution.P1080, Quality.resolutionFor(2_000_000, codec = VideoCodec.HEVC))
        assertEquals(Resolution.P720, Quality.resolutionFor(1_000_000, codec = VideoCodec.HEVC))
        assertEquals(Resolution.P360, Quality.resolutionFor(450_000, codec = VideoCodec.HEVC))
    }

    @Test
    fun `tiny and huge targets stay in range`() {
        assertTrue(Quality.forTargetSize(1, twoHours).videoBitrate >= 250_000)
        val huge = Quality.forTargetSize(Long.MAX_VALUE / 100, twoHours)
        assertTrue(huge.videoBitrate + huge.audioBitrate <= Quality.MAX_TOTAL_BITRATE)
    }

    @Test
    fun `size range never exceeds the source`() {
        assertEquals(1_000_000_000L, Quality.sizeRange(twoHours, 1_000_000_000L).last)
        val small = Quality.sizeRange(twoHours, 1)
        assertTrue(small.first < small.last)
    }
}
