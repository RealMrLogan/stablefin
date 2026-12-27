package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.download.closestTo
import io.github.realmrlogan.stablefin.download.streamQualities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class StreamQualityTest {
    private val movie = ItemEntity(
        "m", ItemType.Movie, "Movie", "movie", runtimeTicks = 36_000_000_000, sourceBitrate = 5_000_000, sourceWidth = 1920, sourceHeight = 1080,
        sourceCodec = "h264", container = "mkv",
    )

    private fun ItemEntity.offered() = streamQualities(SimpleTablet, null)

    @Test
    fun `offers the original, and nothing far above its bitrate`() {
        val labels = movie.offered().map { it.label }
        assertEquals("Original, 5.0 Mbps", labels[0])
        assertEquals("1080p, 6.0 Mbps", labels[1])
        assertEquals("360p, 0.5 Mbps", labels.last())
    }

    @Test
    fun `leaves out an original this device cannot play`() {
        assertTrue(movie.copy(sourceCodec = "vc1").offered().all { it.spec != null })
        assertTrue("unknown details", movie.copy(sourceCodec = null).offered().all { it.spec != null })
    }

    @Test
    fun `never enlarges the picture`() =
        assertTrue(movie.copy(sourceWidth = 1280, sourceHeight = 720).offered().all { it.spec == null || it.spec.resolution >= Resolution.P720 })

    @Test
    fun `finds the earlier choice in another video`() {
        val offered = movie.offered()
        assertNull(offered.closestTo(null).spec)
        assertEquals(2_500_000, offered.closestTo(2_500_000).bitrate)
        assertEquals("no more than asked for", 6_000_000, offered.closestTo(12_000_000).bitrate)
        assertEquals("the least there is", 500_000, offered.closestTo(100_000).bitrate)
    }
}
