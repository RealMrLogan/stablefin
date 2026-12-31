package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.ui.Destination
import io.github.realmrlogan.stablefin.ui.Navigator
import io.github.realmrlogan.stablefin.ui.SettingsSection
import io.github.realmrlogan.stablefin.ui.Tab
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigatorTest {
    private val navigator = Navigator(Tab.entries.associateWith { mutableListOf(it.root) }, mutableListOf(Tab.Home))
    private val movie = Destination.Movie("m")
    private val rules = Destination.Settings(SettingsSection.Downloads)

    private fun shows(tab: Tab, page: Destination = tab.root) = assertEquals(tab to page, navigator.tab to navigator.page)

    @Test
    fun `every tab works from every page, also after a link`() {
        val ways = listOf<Navigator.() -> Unit>(
            {},
            { open(movie) },
            { open(Destination.Storage) },
            { follow(Tab.Settings, rules) },
            { follow(Tab.Library) },
            { open(movie); follow(Tab.Library); follow(Tab.Settings, rules) },
        )
        for (from in Tab.entries) for (way in ways) for (to in Tab.entries) {
            navigator.select(from)
            navigator.way()
            navigator.select(to)
            assertEquals(to, navigator.tab)
            // A second tap always ends on the first page.
            navigator.select(to)
            shows(to)
        }
    }

    @Test
    fun `a tab keeps its page while another one is open`() {
        navigator.select(Tab.Library)
        navigator.open(movie)
        navigator.select(Tab.Settings)
        shows(Tab.Settings)
        navigator.select(Tab.Library)
        shows(Tab.Library, movie)
    }

    @Test
    fun `back returns to the page with the link`() {
        navigator.follow(Tab.Library)
        navigator.follow(Tab.Settings, rules)
        shows(Tab.Settings, rules)
        navigator.back()
        shows(Tab.Library)
        navigator.back()
        shows(Tab.Home)
        navigator.back()
        shows(Tab.Home)
    }

    @Test
    fun `back leaves a page, then a tab`() {
        navigator.select(Tab.Settings)
        navigator.open(movie)
        navigator.open(movie)
        navigator.back()
        shows(Tab.Settings)
        navigator.back()
        shows(Tab.Home)
    }

    @Test
    fun `the end of a video leads to its page, wherever it was started`() {
        navigator.open(Destination.Play("m"))
        navigator.finish(movie)
        shows(Tab.Home, movie)
        navigator.open(Destination.Play("m"))
        navigator.finish(movie)
        navigator.back()
        shows(Tab.Home)
    }
}
