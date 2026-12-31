package io.github.realmrlogan.stablefin

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.github.realmrlogan.stablefin.core.HttpException
import io.github.realmrlogan.stablefin.core.Session
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.ui.AppRoot
import io.github.realmrlogan.stablefin.ui.SignInModel
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w400dp-h800dp")
class SignInAgainTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val graph = ApplicationProvider.getApplicationContext<StablefinApp>().graph
    private val server = MockWebServer()
    private var account = "user"

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when {
                request.url.encodedPath.endsWith("AuthenticateByName") -> MockResponse(body = """{"User":{"Id":"$account"},"AccessToken":"new"}""")
                else -> MockResponse(body = "{}")
            }
        }
        server.start()
        graph.settings.signIn(Session(server.url("/").toString(), "user", "old"))
        runBlocking {
            graph.connection.client.first { it != null }
            graph.library.keep(listOf(ItemEntity("a", ItemType.Movie, "Alpha", "Alpha")))
            graph.downloadTable.upsert(
                listOf(DownloadEntity("a", DownloadState.Done, 1, DownloadKind.Original, qualityLabel = "Original", folder = "/x", onCard = false, expectedBytes = 1)),
            )
            graph.connection.attempt { throw HttpException(401, "/") }
        }
        compose.setContent { StablefinTheme { AppRoot(graph) } }
        waitFor("Your sign-in has expired")
        waitFor("On this phone")
        compose.onNodeWithText("Play").assertExists("downloads stay in reach")
        compose.onNodeWithText("Sign in").performClick()
        waitFor("Your downloads stay")
        compose.onNodeWithContentDescription("Username").performTextInput("me")
        compose.onNodeWithText("Sign in").performScrollTo().performClick()
    }

    @After
    fun tearDown() = server.close()

    private fun waitFor(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `the same account goes on where it was`() {
        waitFor("Alpha")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("has expired", substring = true)).fetchSemanticsNodes().isEmpty() }
        assertEquals("new", graph.settings.session.value?.token)
        assertNotNull(runBlocking { graph.downloads.finished("a") })
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class OtherAccountTest {
    @Test
    fun `another account does not take over the downloads`() = runBlocking {
        val graph = ApplicationProvider.getApplicationContext<StablefinApp>().graph
        val server = MockWebServer()
        server.start()
        server.enqueue(MockResponse(body = """{"User":{"Id":"somebody else"},"AccessToken":"new"}"""))
        val old = Session(server.url("/").toString(), "user", "old")
        graph.settings.signIn(old)
        val model = SignInModel(graph.settings, graph::clientFor)
        model.signIn(old.serverUrl, "other", "")
        while (model.state.value.error == null) {
            ShadowLooper.idleMainLooper()
            delay(10)
        }
        assertEquals(old, graph.settings.session.value)
        server.close()
    }
}
