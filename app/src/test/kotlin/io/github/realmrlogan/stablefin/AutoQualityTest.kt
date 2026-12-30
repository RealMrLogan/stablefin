package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.data.Chapter
import io.github.realmrlogan.stablefin.data.Trickplay
import io.github.realmrlogan.stablefin.data.TrickplayPicture
import io.github.realmrlogan.stablefin.stream.AutoQuality
import io.github.realmrlogan.stablefin.stream.SlowStream
import io.github.realmrlogan.stablefin.ui.chapterParts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoQualityTest {
    private val steps = listOf(8_000_000, 4_000_000, 2_500_000, 1_500_000, 900_000)
    private var time = 0L

    private fun auto(start: Int) = AutoQuality(steps, start) { time }

    /** Loads pieces of ten seconds, each in [loadMs]. Returns the bitrates chosen after each one. */
    private fun AutoQuality.play(pieces: Int, loadMs: Long, bufferedMs: Long = 40_000): List<Int> = List(pieces) {
        time += maxOf(loadMs, 10_000)
        loaded(steps[chosen], 10_000, loadMs)
        steps[choose(bufferedMs)]
    }

    @Test
    fun `starts at the best bitrate that is not above the wanted one`() {
        assertEquals(4_000_000, steps[auto(5_000_000).chosen])
        assertEquals(900_000, steps[auto(100_000).chosen])
    }

    @Test
    fun `lowers the quality before the video runs out`() {
        val auto = auto(4_000_000)
        assertEquals(4_000_000, auto.play(3, loadMs = 5_000).last())
        // One slow piece is no reason to change while much is loaded. Two are.
        assertEquals(listOf(4_000_000, 1_500_000), auto.play(2, loadMs = 20_000))
        assertEquals(4_000_000, auto.before)
    }

    @Test
    fun `one slow piece is enough when little is loaded`() {
        val auto = auto(4_000_000)
        auto.play(1, loadMs = 1_000)
        assertEquals(2_500_000, auto.play(1, loadMs = 11_000, bufferedMs = 9_000).single())
    }

    @Test
    fun `raises the quality as far as there is room`() {
        assertEquals(8_000_000, auto(1_500_000).play(16, loadMs = 1_000).last())
        assertEquals("One change is enough", listOf(900_000, 900_000, 900_000, 4_000_000), auto(900_000).play(4, loadMs = 1_400))
        assertEquals("Not enough room for twice the bitrate", 4_000_000, auto(4_000_000).play(20, loadMs = 5_000).last())
    }

    @Test
    fun `leaves a quality alone that was too slow, and longer each time`() {
        val auto = auto(8_000_000)
        auto.play(1, 1_000)
        assertEquals(4_000_000, auto.play(1, 11_000, bufferedMs = 5_000).single())
        assertFalse(8_000_000 in auto.play(28, 1_000))
        assertTrue(8_000_000 in auto.play(6, 1_000))
        auto.play(1, 1_000)
        assertEquals(4_000_000, auto.play(1, 11_000, bufferedMs = 5_000).single())
        assertFalse(8_000_000 in auto.play(55, 1_000))
    }

    @Test
    fun `the slow start of a conversion does not count`() {
        val auto = auto(4_000_000)
        assertEquals(4_000_000, auto.play(1, loadMs = 15_000, bufferedMs = 5_000).single())
        auto.play(2, 5_000)
        auto.jumped()
        assertEquals(4_000_000, auto.play(1, loadMs = 15_000, bufferedMs = 5_000).single())
    }

    @Test
    fun `gives up on a piece that would come too late`() {
        val auto = auto(4_000_000)
        auto.play(1, 1_000)
        val piece = 5_000_000L
        assertFalse("Enough is loaded", auto.givesUp(5_000, piece / 10, 10_000, 30_000))
        assertFalse("It is nearly here", auto.givesUp(5_000, piece * 9 / 10, 10_000, 8_000))
        assertTrue(auto.givesUp(5_000, piece / 10, 10_000, 8_000))
        assertEquals(900_000, steps[auto.chosen])
    }

    @Test
    fun `a lost connection does not lower the quality`() {
        val auto = auto(4_000_000)
        auto.play(1, 1_000)
        time += 60_000
        auto.interrupted()
        time += 2_000
        assertFalse("It has only just started again", auto.givesUp(62_000, 0, 10_000, 0))
        assertEquals(4_000_000, auto.play(1, 65_000, bufferedMs = 0).last())
        assertEquals("The next slow piece counts", 900_000, auto.play(2, 40_000, bufferedMs = 5_000).last())
    }

    @Test
    fun `notices an original file that loads too slowly`() {
        val slow = SlowStream()
        assertFalse((0..20).any { slow.isTooSlow(50_000, playing = true, stalled = false, complete = false) })
        assertTrue((0..40).any { slow.isTooSlow(20_000L - it * 500, playing = true, stalled = false, complete = false) })
        assertFalse("All of it is loaded", (0..40).any { slow.isTooSlow(20_000L - it * 500, playing = true, stalled = false, complete = true) })
        slow.jumped()
        assertFalse("A jump may take a moment", (0..6).any { slow.isTooSlow(0, playing = false, stalled = true, complete = false) })
        assertTrue((0..3).any { slow.isTooSlow(0, playing = false, stalled = true, complete = false) })
    }

    @Test
    fun `finds the preview picture closest to a position`() {
        val trickplay = Trickplay(320, 180, columns = 10, rows = 10, count = 130, intervalMs = 10_000)
        assertEquals(2, trickplay.sheets)
        assertEquals(TrickplayPicture(0, 0, 0), trickplay.at(4_000))
        assertEquals(TrickplayPicture(0, 1, 0), trickplay.at(6_000))
        assertEquals(TrickplayPicture(1, 3, 2), trickplay.at(1_230_000))
        assertEquals(TrickplayPicture(1, 9, 2), trickplay.at(9_999_000))
    }

    @Test
    fun `chapters divide the whole bar`() {
        assertEquals(listOf(0f..1f), chapterParts(emptyList(), 100))
        val chapters = listOf(Chapter(25, "B"), Chapter(50, "C"), Chapter(400, "Past the end"))
        assertEquals(listOf(0f..0.25f, 0.25f..0.5f, 0.5f..1f), chapterParts(chapters, 100))
    }
}
