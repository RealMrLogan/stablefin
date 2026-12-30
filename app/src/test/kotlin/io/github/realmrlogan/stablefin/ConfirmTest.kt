package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.DownloadWithItem
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Poster
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.ui.Queue
import io.github.realmrlogan.stablefin.ui.QueueActions
import io.github.realmrlogan.stablefin.ui.QueueState
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import io.github.realmrlogan.stablefin.ui.StorageContent
import io.github.realmrlogan.stablefin.ui.StorageState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w1280dp-h800dp-land")
class ConfirmTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val removed = mutableListOf<List<String>>()

    private fun row(id: String, state: DownloadState) = DownloadWithItem(
        DownloadEntity(id, state, 1, DownloadKind.Converted, qualityLabel = "720p", folder = "/x", onCard = false, expectedBytes = 9_000_000, bytes = 5_000_000),
        Poster(id, ItemType.Movie, id, 2000, 36_000_000_000, null, null, null, null, null, 0, true, 0),
    )

    private fun tap(text: String) = compose.onNodeWithText(text).performClick()

    @Test
    fun `cancelling a download asks first`() {
        val state = QueueState(listOf(row("Alpha", DownloadState.Paused)), emptyMap(), Settings())
        compose.setContent { StablefinTheme { Queue(state, QueueActions(remove = { removed += listOf(it) })) } }
        compose.onNodeWithContentDescription("Cancel Alpha").performClick()
        tap("Keep")
        assertEquals(emptyList<List<String>>(), removed)
        compose.onNodeWithContentDescription("Cancel Alpha").performClick()
        tap("Cancel download")
        assertEquals(listOf(listOf("Alpha")), removed)
    }

    @Test
    fun `removing a downloaded video asks first`() {
        val state = StorageState(listOf(row("Beta", DownloadState.Done)), emptyList())
        compose.setContent { StablefinTheme { StorageContent(state, {}, { removed += it }) } }
        tap("Select watched")
        tap("Remove")
        compose.onNodeWithText("Remove this download?").assertExists()
        tap("Cancel")
        assertEquals(emptyList<List<String>>(), removed)
        compose.onNodeWithText("Remove this download?").assertDoesNotExist()
    }
}
