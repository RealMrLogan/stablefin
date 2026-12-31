package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.download.usualChoice
import io.github.realmrlogan.stablefin.ui.DetailActions
import io.github.realmrlogan.stablefin.ui.DetailContent
import io.github.realmrlogan.stablefin.ui.DetailState
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w1280dp-h800dp-land")
class DetailTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val hour = 36_000_000_000L
    private val movie = ItemEntity("m", ItemType.Movie, "Movie", "movie", runtimeTicks = 2 * hour)
    private val calls = mutableListOf<String>()

    private fun show(item: ItemEntity, download: DownloadEntity? = null, online: Boolean = true) {
        // The page has a clock that never stops.
        compose.mainClock.autoAdvance = false
        val actions = DetailActions(play = { calls += "play" }, restart = { calls += "restart" }, favorite = { calls += "favorite $it" }, played = { calls += "played $it" })
        compose.setContent { StablefinTheme { DetailContent(DetailState(item, download, Settings().usualChoice(item, SimpleTablet), online), {}, actions) } }
        compose.mainClock.advanceTimeBy(100)
    }

    @Test
    fun `a started video shows how far it is and can start over`() {
        show(movie.copy(positionTicks = hour / 2))
        compose.onNodeWithContentDescription("25 percent watched").assertExists()
        compose.onNodeWithText("1 h 30 min left").assertExists()
        compose.onNodeWithText("Ends at", substring = true).assertExists()
        compose.onNodeWithText("Resume").assertExists()
        compose.onNodeWithText("Restart").performClick()
        assertEquals(listOf("restart"), calls)
    }

    @Test
    fun `playing comes before downloading`() {
        show(movie)
        val play = compose.onNodeWithText("Play").getUnclippedBoundsInRoot()
        val download = compose.onNodeWithText("Download").getUnclippedBoundsInRoot()
        assertTrue(play.top < download.top)
        compose.onNodeWithText("Play").performClick()
        assertEquals(listOf("play"), calls)
    }

    @Test
    fun `an episode names its show and shows how far its download is`() {
        val episode = movie.copy(type = ItemType.Episode, seriesName = "Pioneer One", season = 1, episode = 3)
        val running = DownloadEntity("m", DownloadState.Running, 1, DownloadKind.Converted, qualityLabel = "720p", folder = "/x", onCard = false, expectedBytes = 10_000_000, bytes = 5_000_000, fraction = 0.5f)
        show(episode, running)
        compose.onNodeWithText("Pioneer One, S1 E3").assertExists()
        compose.onNodeWithText("2 h 0 min").assertExists()
        compose.onNodeWithText("Play").assertIsEnabled()
        compose.onNodeWithText("50% downloaded", substring = true).assertExists()
    }

    @Test
    fun `a new video has nothing to restart`() {
        show(movie)
        compose.onNodeWithText("Ends at", substring = true).assertExists()
        compose.onNodeWithText("Restart").assertDoesNotExist()
    }

    @Test
    fun `a watched movie offers to play again`() {
        show(movie.copy(played = true))
        compose.onNodeWithText("Play again").performClick()
        compose.onAllNodesWithText("Watched").assertCountEquals(2)
        assertEquals(listOf("play"), calls)
    }

    @Test
    fun `without the server, a movie that is not here says why it cannot play`() {
        show(movie, online = false)
        compose.onNodeWithText("Play").assertIsNotEnabled()
        compose.onNodeWithText("This plays when your server is back.").assertExists()
    }

    @Test
    fun `favorite and played switch on and off`() {
        show(movie.copy(favorite = true))
        compose.onNodeWithText("Favorite").performClick()
        compose.onNodeWithText("Mark as watched").performClick()
        assertEquals(listOf("favorite false", "played true"), calls)
    }
}
