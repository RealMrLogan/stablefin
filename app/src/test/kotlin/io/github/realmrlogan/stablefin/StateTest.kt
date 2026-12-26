package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.core.VideoCodec
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.data.TrackKind
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.VideoNeed
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.ui.ChooseBy
import io.github.realmrlogan.stablefin.ui.Format
import io.github.realmrlogan.stablefin.ui.SeasonEdits
import io.github.realmrlogan.stablefin.ui.chooseState
import io.github.realmrlogan.stablefin.ui.escapeLike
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
        "m", ItemType.Movie, "Movie", "movie", runtimeTicks = 2 * hour, sourceBytes = 14_000_000_000, sourceWidth = 1920,
        tracks = listOf(
            Track(1, TrackKind.Audio, "English", "eng", true),
            Track(2, TrackKind.Audio, "Spanish", "spa"),
            Track(3, TrackKind.Subtitle, "English", "eng"),
        ),
    )
    private val tablet = Volume(File("/t"), false, 5_000_000_000, 32_000_000_000)

    @Test
    fun `starts from the download rules`() {
        val state = chooseState(movie, Settings(megabytesPerHour = 1000, audioLanguage = "spa", subtitleLanguage = "eng"), listOf(tablet), SimpleTablet)
        assertEquals(2e9, state.expectedBytes.toDouble(), 1e7)
        assertEquals(2, state.audio?.index)
        assertEquals(3, state.subtitle?.index)
        assertEquals("falls back when there is no card", tablet, state.volume)
        assertTrue(state.fits)
    }

    @Test
    fun `refuses a download that would eat the reserve`() {
        val state = chooseState(movie, Settings(), listOf(tablet), SimpleTablet).copy(by = ChooseBy.Original)
        assertNull(state.spec)
        assertFalse(state.fits)
    }

    @Test
    fun `presets never exceed the source`() {
        val small = movie.copy(sourceBytes = 1_000_000_000)
        val state = chooseState(small, Settings(), listOf(tablet), SimpleTablet)
        assertTrue(state.presets.all { it.estimatedBytes(small.runtimeTicks) <= 1_000_000_000 })
    }

    @Test
    fun `a kept resolution stays when the size changes, and says what it costs`() {
        val state = chooseState(movie, Settings(keepResolution = Resolution.P1080), listOf(tablet), SimpleTablet).copy(bytes = 1_000_000_000)
        assertEquals(Resolution.P1080, state.spec!!.resolution)
        assertEquals("Expect a blocky picture. HEVC or a larger size will help.", trade(state.spec!!, true, true))
        val small = state.copy(bytes = 1_600_000_000)
        assertEquals("Fast or dark scenes may look blocky.", trade(small.spec!!, true, false))
        val hevc = state.copy(codec = VideoCodec.HEVC, bytes = 2_000_000_000)
        assertNull(trade(hevc.spec!!, true, true))
        assertNull(trade(state.copy(keep = null).spec!!, false, true))
    }

    @Test
    fun `offers no more than the source or the device can do`() {
        val old = object : Decoders {
            override fun plays(video: VideoNeed) = video.mime == "video/avc"

            override fun playsAudio(mime: String) = true
        }
        val rules = Settings(keepResolution = Resolution.P1080, codec = VideoCodec.HEVC)
        val state = chooseState(movie.copy(sourceWidth = 1280, sourceHeight = 720), rules, listOf(tablet), old)
        assertEquals(listOf(null, Resolution.P720, Resolution.P480), state.resolutions)
        assertEquals(Resolution.P720, state.keep)
        assertEquals(emptyList<VideoCodec>(), state.codecs)
        assertEquals(VideoCodec.H264, state.spec!!.codec)
    }

    @Test
    fun `season page keeps a resolution and a format too`() {
        val show = movie.copy(id = "s", type = ItemType.Series)
        val episode = movie.copy(id = "e", type = ItemType.Episode, season = 1, episode = 1)
        val edits = SeasonEdits(keep = Resolution.P1080, codec = VideoCodec.HEVC, megabytesPerHour = 300)
        val state = seasonState(show, listOf(episode), emptyList(), edits, Settings(), tablet, true, SimpleTablet)
        val spec = state.choice(episode).spec!!
        assertEquals(Resolution.P1080 to VideoCodec.HEVC, spec.resolution to spec.codec)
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
    fun `sizes and times read naturally`() {
        assertEquals("2.0 GB", Format.size(2_000_000_000))
        assertEquals("640 MB", Format.size(640_000_000))
        assertEquals("1 h 53 min", Format.duration(hour * 113 / 60))
        assertEquals("1:45:12", Format.clock(6_312_000))
    }

    @Test
    fun `search text is taken literally`() = assertEquals("100\\%\\_\\\\", escapeLike("100%_\\"))
}
