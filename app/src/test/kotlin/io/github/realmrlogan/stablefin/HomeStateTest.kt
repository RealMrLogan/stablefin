package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Poster
import io.github.realmrlogan.stablefin.ui.homeState
import io.github.realmrlogan.stablefin.ui.upNext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeStateTest {
    private fun movie(id: String, position: Long = 0, at: Long = 0, played: Boolean = false) =
        Poster(id, ItemType.Movie, id, 2000, 100, null, null, null, null, null, position, played, at)

    private fun episode(number: Int, position: Long = 0, at: Long = 0, played: Boolean = false, season: Int = 1) =
        Poster("$season-$number", ItemType.Episode, "Episode $number", null, 100, "s", "Show", season, number, null, position, played, at)

    private fun home(started: List<Poster>, downloaded: List<Poster> = emptyList()) = homeState(started, downloaded, emptyList(), true)

    @Test
    fun `streams and downloads stand side by side, with the latest first`() {
        val here = movie("here", 50, at = 1)
        val state = home(listOf(here, movie("streamed", 50, at = 2)), listOf(here, movie("new")))
        assertEquals(listOf("streamed" to false, "here" to true), state.started.map { it.videoId to it.isHere })
        assertEquals("a download is listed once", listOf("new"), state.ready.map { it.videoId })
    }

    @Test
    fun `a finished episode leads to the next one`() {
        val state = home(listOf(episode(1, played = true, at = 5), episode(2), episode(3)))
        assertEquals(listOf("1-2"), state.started.map { it.videoId })
        assertEquals("Play", state.started.single().action)
    }

    @Test
    fun `a show that was watched to its end is over`() {
        assertEquals(emptyList<String>(), home(listOf(episode(1, played = true), episode(2, played = true))).started.map { it.videoId })
    }

    @Test
    fun `other downloads of a show stay in reach while its next episode is on the server`() {
        val started = listOf(episode(1, played = true), episode(2), episode(3))
        val state = home(started, listOf(started[2]))
        assertEquals(listOf("1-2"), state.started.map { it.videoId })
        assertEquals(listOf("1-3"), state.ready.map { it.videoId })
        val keys = (state.started + state.ready).map { it.key }
        assertEquals(keys.distinct(), keys)
    }

    @Test
    fun `watched downloads come last`() {
        assertEquals(listOf("b", "a"), home(emptyList(), listOf(movie("a", played = true), movie("b"))).ready.map { it.videoId })
    }

    private fun item(season: Int, number: Int) = ItemEntity("$season-$number", ItemType.Episode, "", "", season = season, episode = number, runtimeTicks = 1)

    @Test
    fun `up next crosses seasons, and stops where nothing can play`() {
        val all = listOf(item(0, 1), item(1, 1), item(1, 2), item(2, 1))
        fun after(id: String, online: Boolean = true, here: Set<String> = emptySet()) = upNext(id, all, here, online)?.id
        assertEquals("1-2", after("1-1"))
        assertEquals("2-1", after("1-2"))
        assertNull("the last one", after("2-1"))
        assertNull("specials belong to no order", after("0-1"))
        assertNull("offline", after("1-1", online = false))
        assertEquals("1-2", after("1-1", online = false, here = setOf("1-2")))
    }
}
