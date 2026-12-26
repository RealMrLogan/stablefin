package io.github.realmrlogan.stablefin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityTest {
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
        assertEquals(Resolution.P720, Quality.resolutionFor(8_000_000, sourceWidth = 1280))
        assertEquals(Resolution.P480, Quality.resolutionFor(8_000_000, sourceWidth = 720))
        assertEquals(Resolution.P1080, Quality.resolutionFor(8_000_000, sourceWidth = 3840))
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
