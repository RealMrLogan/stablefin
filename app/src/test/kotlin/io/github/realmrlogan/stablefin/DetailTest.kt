package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.download.usualChoice
import io.github.realmrlogan.stablefin.ui.DetailActions
import io.github.realmrlogan.stablefin.ui.DetailContent
import io.github.realmrlogan.stablefin.ui.DetailState
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import org.junit.Assert.assertEquals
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

    private fun show(item: ItemEntity) {
        // The page has a clock that never stops.
        compose.mainClock.autoAdvance = false
        val actions = DetailActions(restart = { calls += "restart" }, favorite = { calls += "favorite $it" }, played = { calls += "played $it" })
        compose.setContent { StablefinTheme { DetailContent(DetailState(item, null, Settings().usualChoice(item, SimpleTablet), true), {}, actions) } }
        compose.mainClock.advanceTimeBy(100)
    }

    @Test
    fun `a started video shows how far it is and can start over`() {
        show(movie.copy(positionTicks = hour / 2))
        compose.onNodeWithContentDescription("25 percent watched").assertExists()
        compose.onNodeWithText("1 h 30 min left. Ends at", substring = true).assertExists()
        compose.onNodeWithText("Resume stream").assertExists()
        compose.onNodeWithText("Restart").performClick()
        assertEquals(listOf("restart"), calls)
    }

    @Test
    fun `a new video has nothing to restart`() {
        show(movie)
        compose.onNodeWithText("Ends at", substring = true).assertExists()
        compose.onNodeWithText("Restart").assertDoesNotExist()
    }

    @Test
    fun `favorite and played switch on and off`() {
        show(movie.copy(favorite = true))
        compose.onNodeWithText("Favorite").performClick()
        compose.onNodeWithText("Mark as played").performClick()
        assertEquals(listOf("favorite false", "played true"), calls)
    }
}
