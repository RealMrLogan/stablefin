package io.github.realmrlogan.stablefin.ui

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** Every page of the app, with what it needs to open. */
@Serializable
sealed interface Destination : NavKey {
    @Serializable
    data object Home : Destination

    @Serializable
    data object Library : Destination

    @Serializable
    data object Downloads : Destination

    @Serializable
    data object Storage : Destination

    @Serializable
    data class Settings(val section: SettingsSection? = null) : Destination

    @Serializable
    data class Movie(val id: String) : Destination

    @Serializable
    data class Show(val id: String) : Destination

    @Serializable
    data class Choose(val id: String) : Destination

    /** Chooses episodes of a show to download. */
    @Serializable
    data class ChooseEpisodes(val id: String, val season: Int) : Destination

    @Serializable
    data class Play(val id: String) : Destination

    /** Replaces an expired sign-in. */
    @Serializable
    data object SignIn : Destination

    /** These pages use the whole screen or have a bar of their own at the bottom. */
    val hidesTabs: Boolean get() = this is Movie || this is Show || this is Choose || this is ChooseEpisodes || this is Play || this is SignIn
}

enum class Tab(val root: Destination, val label: String, val icon: () -> ImageVector) {
    Home(Destination.Home, "Home", { Icons.Home }),
    Library(Destination.Library, "Library", { Icons.Library }),
    Downloads(Destination.Downloads, "Downloads", { Icons.Download }),
    Settings(Destination.Settings(), "Settings", { Icons.Settings }),
}

/**
 * Decides which page is showing. Each tab has its own [stacks] entry, which keeps its pages while another tab is
 * open. [visited] lists the tabs that the back button returns to. The last one is showing.
 */
class Navigator(private val stacks: Map<Tab, MutableList<Destination>>, private val visited: MutableList<Tab>) {
    val tab: Tab get() = visited.last()
    val page: Destination get() = stacks.getValue(tab).last()

    /** Opens a page on top of the current one. A second tap on the same link does nothing. */
    fun open(page: Destination) {
        if (page != this.page) stacks.getValue(tab) += page
    }

    /** Shows another page in place of the current one, for pages that are side by side. */
    fun replace(page: Destination) {
        val pages = stacks.getValue(tab)
        pages[pages.lastIndex] = page
    }

    /** What the tab bar does. A tap on the current tab returns to its first page. */
    fun select(tab: Tab) {
        if (tab == this.tab) {
            reset(tab, tab.root)
        } else {
            visited.clear()
            visited += setOf(Tab.Home, tab)
        }
    }

    /** Follows a link to the first page of another tab. The back button returns to where the link was. */
    fun follow(tab: Tab, root: Destination = tab.root) {
        reset(tab, root)
        visited -= tab
        visited += tab
    }

    fun back() {
        val pages = stacks.getValue(tab)
        when {
            pages.size > 1 -> pages.removeAt(pages.lastIndex)
            visited.size > 1 -> visited.removeAt(visited.lastIndex)
        }
    }

    /** Leaves the player after the last picture, for the page of what was watched. */
    fun finish(page: Destination) {
        back()
        open(page)
    }

    private fun reset(tab: Tab, root: Destination) {
        val pages = stacks.getValue(tab)
        while (pages.size > 1) pages.removeAt(pages.lastIndex)
        if (pages.single() != root) pages[0] = root
    }
}
