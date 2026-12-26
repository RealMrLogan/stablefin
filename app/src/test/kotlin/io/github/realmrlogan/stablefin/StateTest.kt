package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.data.TrackKind
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.ui.ChooseBy
import io.github.realmrlogan.stablefin.ui.Format
import io.github.realmrlogan.stablefin.ui.SeasonEdits
import io.github.realmrlogan.stablefin.ui.chooseState
import io.github.realmrlogan.stablefin.ui.escapeLike
import io.github.realmrlogan.stablefin.ui.seasonState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun `season page skips specials at first`() {
        val show = movie.copy(id = "s", type = ItemType.Series)
        val episodes = listOf(0, 1, 1, 2).mapIndexed { i, season -> movie.copy(id = "e$i", type = ItemType.Episode, season = season, episode = i) }
        val state = seasonState(show, episodes, emptyList(), SeasonEdits(picked = setOf("e1")), Settings(), tablet, true)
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
