package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import io.github.realmrlogan.stablefin.ui.Overlay
import io.github.realmrlogan.stablefin.ui.PlayerActions
import io.github.realmrlogan.stablefin.ui.PlayerDetails
import io.github.realmrlogan.stablefin.ui.PlayerOverlay
import io.github.realmrlogan.stablefin.ui.PlayerState
import io.github.realmrlogan.stablefin.ui.Progress
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import io.github.realmrlogan.stablefin.ui.UpNext
import io.github.realmrlogan.stablefin.ui.UpNextCard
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
    private val overlay = PlayerOverlay()

    private fun show(playing: Boolean) {
        compose.mainClock.autoAdvance = false
        val state = PlayerState(title = "Movie", playing = playing, buffering = false, durationMs = 600_000)
        val actions = PlayerActions(
            back = { calls += "back" },
            toggle = { calls += "toggle" },
            rewind = { calls += "rewind" },
            forward = { calls += "forward" },
            speed = { calls += "speed $it" },
            seek = { calls += "seek" },
        )
        compose.setContent { StablefinTheme { Overlay(state, overlay, false, { Progress(60_000, 90_000) }, { PlayerDetails("Playing", emptyList()) }, actions) } }
        settle()
    }

    /** Passes changes of the state on to Compose, lets time pass, and lays out the result. */
    private fun settle(ms: Long = 200) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    @Test
    fun `buttons reach the player`() {
        show(playing = false)
        listOf("Back", "Play", "Back 10 seconds", "Forward 30 seconds").forEach { compose.onNodeWithContentDescription(it).performClick() }
        compose.onNodeWithContentDescription("Speed").performClick()
        settle()
        compose.onNodeWithText("1.25x").performClick()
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
        overlay.tap()
        settle()
        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
    }

    @Test
    fun `a locked screen only offers to unlock`() {
        show(playing = true)
        compose.onNodeWithContentDescription("Lock").performClick()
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

    @Test
    fun `a panel keeps the controls open, and a tap closes only the panel`() {
        show(playing = true)
        compose.onNodeWithContentDescription("Playback details").performClick()
        settle(10_000)
        compose.onNodeWithText("Playing").assertIsDisplayed()
        overlay.tap()
        settle()
        compose.onNodeWithText("Playing").assertDoesNotExist()
        compose.onNodeWithContentDescription("Pause").assertIsDisplayed()
    }

    @Test
    fun `dragging moves both times, and only a release moves the video`() {
        show(playing = true)
        listOf("1:00", "-9:00").forEach { compose.onNodeWithText(it).assertExists() }
        val bar = compose.onNodeWithContentDescription("Position")
        bar.performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(1f, 0f))
        }
        settle()
        listOf("1:00", "-9:00").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        assertEquals(emptyList<String>(), calls)
        bar.performTouchInput { up() }
        assertEquals(1, calls.size)
    }

    @Test
    fun `the next episode starts by itself after ten seconds`() {
        upNext()
        settle(8_000)
        assertEquals(emptyList<String>(), calls)
        settle(3_000)
        assertEquals(listOf("next"), calls)
    }

    @Test
    fun `cancel stops the next episode`() {
        upNext()
        compose.onNodeWithText("Cancel").performClick()
        settle(12_000)
        assertEquals(listOf("cancel"), calls)
    }

    private fun upNext() {
        compose.mainClock.autoAdvance = false
        var shown by mutableStateOf(true)
        val next = UpNext("e2", "Second", "S1 E2, 47 min", null, true)
        compose.setContent {
            StablefinTheme {
                if (shown) {
                    UpNextCard(next, { calls += "next" }, {
                        calls += "cancel"
                        shown = false
                    })
                }
            }
        }
        settle()
    }
}
