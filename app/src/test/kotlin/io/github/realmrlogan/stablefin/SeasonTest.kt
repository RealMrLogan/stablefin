package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.realmrlogan.stablefin.data.DownloadMark
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.ui.SeasonContent
import io.github.realmrlogan.stablefin.ui.SeasonEdits
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import io.github.realmrlogan.stablefin.ui.seasonState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w411dp-h891dp")
class SeasonTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val show = ItemEntity("s", ItemType.Series, "Show", "show")
    private val episodes = List(3) {
        ItemEntity("e$it", ItemType.Episode, "Title $it", "title $it", seriesId = "s", seriesName = "Show", season = 1, episode = it + 1, runtimeTicks = 36_000_000_000)
    }
    private val tablet = Volume(File("/t"), false, 5_000_000_000, 32_000_000_000)
    private val calls = mutableListOf<String>()

    private fun show(edits: SeasonEdits = SeasonEdits(), online: Boolean = true) {
        val marks = listOf(DownloadMark("e1", "s", DownloadState.Running, 0.42f))
        val state = seasonState(show, episodes, marks, edits, Settings(), tablet, online, SimpleTablet)
        compose.setContent {
            StablefinTheme { SeasonContent(state, { calls += "picked ${it(edits).picked}" }, {}, {}, { calls += "open $it" }, { calls += "play $it" }) }
        }
    }

    @Test
    fun `streams the next episode, opens an episode, and selects one for download`() {
        show()
        compose.onNodeWithText("Stream S1 E1").performClick()
        compose.onNodeWithText("Title 2").performClick()
        compose.onNodeWithContentDescription("Select Title 2").performClick()
        assertEquals(listOf("play e0", "open e2", "picked [e2]"), calls)
    }

    @Test
    fun `an episode that is downloading shows its progress`() {
        show()
        compose.onNodeWithText("1 h 0 min, 42% downloaded", substring = true).assertIsDisplayed()
    }

    @Test
    fun `download options show only for a selection`() {
        show()
        compose.onNodeWithText("Automatic resolution").assertDoesNotExist()
    }

    @Test
    fun `a selection shows the download options`() {
        show(SeasonEdits(picked = setOf("e2")))
        compose.onNodeWithText("Download 1, up to", substring = true).assertIsDisplayed()
    }
}
