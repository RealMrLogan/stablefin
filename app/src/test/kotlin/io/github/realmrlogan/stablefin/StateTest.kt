package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.data.TrackKind
import io.github.realmrlogan.stablefin.data.escapeLike
import io.github.realmrlogan.stablefin.data.nextEpisode
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.VideoNeed
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.ui.SeasonEdits
import io.github.realmrlogan.stablefin.ui.SettingsFacts
import io.github.realmrlogan.stablefin.ui.chooseState
import io.github.realmrlogan.stablefin.ui.seasonState
import io.github.realmrlogan.stablefin.ui.trade
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Uses Robolectric because the name of the device comes from Android. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class StateTest {
    private val hour = 36_000_000_000L
    private val movie = ItemEntity(
        "m", ItemType.Movie, "Movie", "movie", runtimeTicks = 2 * hour, sourceBytes = 14_000_000_000, sourceWidth = 1920, sourceCodec = "h264",
        tracks = listOf(
            Track(1, TrackKind.Audio, "English", "eng", true),
            Track(2, TrackKind.Audio, "Spanish", "spa"),
            Track(3, TrackKind.Subtitle, "English", "eng"),
        ),
    )
    private val tablet = Volume(File("/t"), false, 5_000_000_000, 32_000_000_000)

    @Test
    fun `starts from the download rules`() {
        val state = chooseState(movie, Settings(audioLanguage = "spa", subtitleLanguage = "eng"), tablet, SimpleTablet)
        assertEquals(2e9, state.expectedBytes.toDouble(), 1e7)
        assertEquals(2, state.audio?.index)
        assertEquals(3, state.subtitle?.index)
        assertTrue(state.fits)
    }

    @Test
    fun `refuses a download that would eat the reserve`() {
        val state = chooseState(movie, Settings(), tablet, SimpleTablet).copy(bytes = 14_000_000_000)
        assertNull(state.choice.spec)
        assertFalse(state.fits)
    }

    @Test
    fun `sizes never exceed the source`() {
        val small = movie.copy(sourceBytes = 1_000_000_000)
        val state = chooseState(small, Settings(), tablet, SimpleTablet).copy(bytes = 8_000_000_000)
        assertEquals(1_000_000_000, state.size)
        assertEquals(1_000_000_000, state.range.last)
    }

    @Test
    fun `a file smaller than any conversion is kept as it is`() {
        val tiny = movie.copy(sourceBytes = 90_000_000)
        val state = chooseState(tiny, Settings(), tablet, SimpleTablet)
        assertEquals(90_000_000L..90_000_000L, state.range)
        assertEquals(listOf(90_000_000L, 90_000_000L, 90_000_000L), listOf(state.size, state.smaller, state.larger))
        assertNull(state.choice.spec)
    }

    @Test
    fun `a kept resolution stays when the size changes, and says what it costs`() {
        val state = chooseState(movie, Settings(keepResolution = Resolution.P1080), tablet, SimpleTablet).copy(bytes = 1_000_000_000)
        assertEquals(Resolution.P1080, state.choice.spec!!.resolution)
        assertEquals("Low quality at this file size. Increase the size.", trade(state.choice.spec!!, true))
        val small = state.copy(bytes = 1_600_000_000)
        assertEquals("Reduced quality at this file size.", trade(small.choice.spec!!, true))
        assertNull(trade(state.copy(keep = null).choice.spec!!, false))
    }

    @Test
    fun `offers no more than the source or the device can do`() {
        val old = object : Decoders {
            override fun plays(video: VideoNeed) = video.mime == "video/avc"

            override fun playsAudio(mime: String) = true
        }
        val rules = Settings(keepResolution = Resolution.P1080)
        val state = chooseState(movie.copy(sourceWidth = 1280, sourceHeight = 720), rules, tablet, old)
        assertEquals(listOf(null, Resolution.P720, Resolution.P480), state.limits.resolutions)
        assertEquals(Resolution.P720, state.keep)
    }

    @Test
    fun `every choice stays within what the device plays`() {
        val small = object : Decoders {
            override fun plays(video: VideoNeed) = video.width <= if ((video.frameRate ?: 24.0) > 30) 854 else 1280

            override fun playsAudio(mime: String) = true
        }
        val rules = Settings(keepResolution = Resolution.P1080)
        listOf(24.0 to Resolution.P720, 60.0 to Resolution.P480).forEach { (rate, largest) ->
            val item = movie.copy(sourceFrameRate = rate)
            val state = chooseState(item, rules, tablet, small)
            assertEquals(largest, state.limits.resolutions[1])
            assertEquals(largest, state.choice.spec!!.resolution)
            val show = movie.copy(id = "s", type = ItemType.Series)
            val episode = item.copy(id = "e", type = ItemType.Episode, season = 1)
            val season = seasonState(show, listOf(episode), emptyList(), SeasonEdits(keep = Resolution.P1080), rules, tablet, true, small)
            assertEquals(largest, season.choice(episode).spec!!.resolution)
        }
    }

    @Test
    fun `names a resolution as people know it`() {
        assertEquals("1080p", Format.resolution(1920, 800))
        assertEquals("1080p", Format.resolution(1440, 1080))
        assertEquals("720p", Format.resolution(960, 720))
        assertEquals("576p", Format.resolution(720, 576))
        assertEquals("4K", Format.resolution(3840, 1600))
    }

    @Test
    fun `settings leave out what the device does not have`() {
        val facts = SettingsFacts("", hasCard = false, hasMobileData = false, SimpleTablet.limits(), 16_000_000_000)
        assertEquals(listOf(1, 2), facts.reserves)
    }

    @Test
    fun `season page keeps a resolution too`() {
        val show = movie.copy(id = "s", type = ItemType.Series)
        val episode = movie.copy(id = "e", type = ItemType.Episode, season = 1, episode = 1)
        val edits = SeasonEdits(keep = Resolution.P1080, megabytesPerHour = 300)
        val state = seasonState(show, listOf(episode), emptyList(), edits, Settings(), tablet, true, SimpleTablet)
        assertEquals(Resolution.P1080, state.choice(episode).spec!!.resolution)
    }

    @Test
    fun `season page skips specials at first`() {
        val show = movie.copy(id = "s", type = ItemType.Series)
        val episodes = listOf(0, 1, 1, 2).mapIndexed { i, season -> movie.copy(id = "e$i", type = ItemType.Episode, season = season, episode = i) }
        val state = seasonState(show, episodes, emptyList(), SeasonEdits(picked = setOf("e1")), Settings(), tablet, true, SimpleTablet)
        assertEquals(1, state.season)
        assertEquals(listOf("e1", "e2"), state.episodes.map { it.id })
        assertEquals(listOf("e1"), state.chosen.map { it.id })
    }

    @Test
    fun `the next episode follows the last one that was watched`() {
        fun episode(season: Int, number: Int, played: Boolean = false, positionTicks: Long = 0) =
            movie.copy(id = "$season-$number", type = ItemType.Episode, season = season, episode = number, played = played, positionTicks = positionTicks)
        assertEquals("1-1", nextEpisode(listOf(episode(0, 1), episode(1, 1), episode(1, 2)))?.id)
        assertEquals("2-1", nextEpisode(listOf(episode(1, 1), episode(1, 2, played = true), episode(2, 1)))?.id)
        assertEquals("1-2", nextEpisode(listOf(episode(1, 1, played = true), episode(1, 2, positionTicks = 5), episode(1, 3)))?.id)
        assertEquals("1-1", nextEpisode(listOf(episode(1, 1, played = true), episode(1, 2, played = true)))?.id)
        assertEquals(null, nextEpisode(emptyList()))
    }

    @Test
    fun `sizes and times read naturally`() {
        assertEquals("2.0 GB", Format.size(2_000_000_000))
        assertEquals("640 MB", Format.size(640_000_000))
        assertEquals("1 h 53 min", Format.duration(hour * 113 / 60))
        assertEquals("1:45:12", Format.clock(6_312_000))
    }

    @Test
    fun `search text is taken literally`() = assertEquals("100\\%\\_\\\\", escapeLike("100%_\\"))
}
