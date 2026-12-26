package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.realmrlogan.stablefin.ui.PlayerActions
import io.github.realmrlogan.stablefin.ui.PlayerState
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import io.github.realmrlogan.stablefin.ui.TouchLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w1280dp-h800dp-land")
class PlayerControlsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private fun show(playing: Boolean) {
        compose.mainClock.autoAdvance = false
        val state = PlayerState(title = "Movie", source = "Playing from tablet storage", playing = playing, buffering = false, durationMs = 600_000)
        val actions = PlayerActions(
            back = { calls += "back" },
            toggle = { calls += "toggle" },
            rewind = { calls += "rewind" },
            forward = { calls += "forward" },
            speed = { calls += "speed $it" },
        )
        compose.setContent { StablefinTheme { TouchLayer(state, { 60_000 }, actions) } }
        settle()
    }

    private fun settle(ms: Long = 200) = compose.mainClock.advanceTimeBy(ms)

    @Test
    fun `buttons reach the player`() {
        show(playing = false)
        listOf("Back", "Play", "Back 10 seconds", "Forward 30 seconds").forEach { compose.onNodeWithContentDescription(it).performClick() }
        compose.onNodeWithText("Speed: 1x").performClick()
        assertEquals(listOf("back", "toggle", "rewind", "forward", "speed 1.25"), calls)
        compose.onNodeWithText("1:00").assertIsDisplayed()
    }

    @Test
    fun `controls stay while paused`() {
        show(playing = false)
        settle(20_000)
        compose.onNodeWithContentDescription("Play").assertIsDisplayed()
    }

    @Test
    fun `controls hide during playback and return on a tap`() {
        show(playing = true)
        settle(5_000)
        compose.onNodeWithContentDescription("Pause").assertDoesNotExist()
        tapScreen()
        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
    }

    @Test
    fun `a locked screen only offers to unlock`() {
        show(playing = true)
        compose.onNodeWithText("Lock screen").performClick()
        settle()
        compose.onNodeWithContentDescription("Pause").assertDoesNotExist()
        settle(5_000)
        compose.onNodeWithText("Unlock").assertDoesNotExist()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        settle()
        assertFalse("Back must not leave a locked player", compose.activity.isFinishing)
        compose.onNodeWithText("Unlock").performClick()
        settle()
        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
        assertEquals(emptyList<String>(), calls)
    }

    private fun tapScreen() {
        compose.onRoot().performTouchInput {
            down(center.copy(y = height * 0.75f))
            up()
        }
        settle()
    }
}
