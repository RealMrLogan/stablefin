package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.ui.ShowActions
import io.github.realmrlogan.stablefin.ui.ShowContent
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import io.github.realmrlogan.stablefin.ui.showState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w1280dp-h800dp-land")
class ShowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private fun show(online: Boolean) {
        val show = ItemEntity("s", ItemType.Series, "Show", "show")
        val episodes = List(3) {
            ItemEntity("e$it", ItemType.Episode, "Title $it", "title $it", seriesId = "s", seriesName = "Show", season = 1, episode = it + 1, runtimeTicks = 36_000_000_000, played = it == 0)
        }
        val state = showState(show, episodes, listOf(DownloadMark("e1", "s", DownloadState.Done, 1f)), null, online)
        val actions = ShowActions(play = { calls += "play $it" }, open = { calls += "open $it" }, download = { calls += "download $it" })
        compose.setContent { StablefinTheme { ShowContent(state, actions) } }
    }

    @Test
    fun `a row opens the episode, and its button plays it`() {
        show(online = true)
        compose.onNodeWithText("Title 2").performClick()
        compose.onNodeWithContentDescription("Play Title 2").performClick()
        compose.onNodeWithText("Play").performClick()
        compose.onNodeWithText("Download").performClick()
        assertEquals("the main button goes on after the watched episode", listOf("open e2", "play e2", "play e1", "download 1"), calls)
    }

    @Test
    fun `without the server, only the download plays`() {
        show(online = false)
        compose.onNodeWithText("The episode on this tablet still plays", substring = true).assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Play Title", substring = true).assertCountEquals(1)
        compose.onNodeWithText("Download").assertIsNotEnabled()
    }
}
