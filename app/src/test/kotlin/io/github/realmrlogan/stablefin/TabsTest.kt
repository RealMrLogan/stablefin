package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.realmrlogan.stablefin.core.Session
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.ui.AppRoot
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Goes through the real pages: a link to another tab once left the tab bar without effect. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w400dp-h800dp")
class TabsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun tab(name: String) = compose.onNode(
        hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab),
    )

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `the tab bar works after links between tabs`() {
        val graph = ApplicationProvider.getApplicationContext<StablefinApp>().graph
        graph.settings.signIn(Session("http://127.0.0.1:1", "user", "token"))
        runBlocking {
            graph.db.items().upsert(listOf("Alpha", "Beta").map { ItemEntity(it, ItemType.Movie, it, it) })
            graph.db.downloads().upsert(listOf(download("Alpha", DownloadState.Done), download("Beta", DownloadState.Paused)))
        }
        compose.setContent { StablefinTheme { AppRoot(graph) } }

        waitFor("MB used")
        compose.onNode(hasText("MB used", substring = true)).performClick()
        tab("Downloads").assertIsSelected()
        tab("Home").performClick()
        tab("Home").assertIsSelected()
        waitFor("Ready to watch")

        tab("Downloads").performClick()
        tab("Downloads").performClick()
        compose.onNodeWithText("Queue").performClick()
        waitFor("Download settings")
        compose.onNodeWithText("Download settings").performClick()
        tab("Settings").assertIsSelected()
        tab("Settings").performClick()
        waitFor("Server and account")
        for (name in listOf("Library", "Home", "Search", "Downloads", "Settings")) {
            tab(name).performClick()
            tab(name).assertIsSelected()
        }
    }

    private fun download(id: String, state: DownloadState) = DownloadEntity(
        id, state, 1, DownloadKind.Converted, qualityLabel = "720p", folder = "/x", onCard = false,
        expectedBytes = 5_000_000, bytes = 5_000_000, mediaFile = "/x/a",
    )
}
