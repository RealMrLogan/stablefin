package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.exoplayer.ExoPlayer
import io.github.realmrlogan.stablefin.ui.IntegratedPlayer
import io.github.realmrlogan.stablefin.ui.PlayerState
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w1280dp-h800dp-land")
class IntegratedPlayerTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `zoom switches and the lock hides every control`() {
        val player = ExoPlayer.Builder(compose.activity).build()
        compose.mainClock.autoAdvance = false
        compose.setContent { StablefinTheme { IntegratedPlayer(player, PlayerState(title = "Movie"), gestures = true) {} } }
        fun tap(text: String) {
            compose.onNodeWithText(text).performClick()
            compose.mainClock.advanceTimeBy(100)
        }
        compose.mainClock.advanceTimeBy(100)
        tap("Zoom")
        compose.onNodeWithText("Fit").assertExists()
        tap("Lock screen")
        compose.onNodeWithText("Fit").assertDoesNotExist()
        compose.onNodeWithText("Movie").assertDoesNotExist()
        tap("Unlock")
        compose.onNodeWithText("Unlock").assertDoesNotExist()
        player.release()
    }
}
