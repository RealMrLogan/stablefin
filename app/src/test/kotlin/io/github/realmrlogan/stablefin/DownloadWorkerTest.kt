package io.github.realmrlogan.stablefin

import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker.Result
import androidx.work.testing.TestListenableWorkerBuilder
import io.github.realmrlogan.stablefin.core.Session
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.download.DownloadWorker
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class DownloadWorkerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<StablefinApp>()
    private val server = MockWebServer()
    private val gone = mutableSetOf<String>()

    @Before
    fun setUp() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when {
                gone.any { it in request.url.encodedPath } -> MockResponse(code = 404)
                request.url.encodedPath.endsWith("/Download") -> MockResponse(body = "video")
                else -> MockResponse(body = "{}")
            }
        }
        server.start()
        app.graph.settings.signIn(Session(server.url("/").toString(), "user", "token"))
        app.graph.connection.client.first { it != null }
        app.graph.library.keep(listOf("a", "b").map { ItemEntity(it, ItemType.Movie, it, it) })
    }

    @After
    fun tearDown() = server.close()

    private fun row(id: String, position: Long, folder: File, onCard: Boolean = false) = DownloadEntity(
        id, DownloadState.Queued, position, DownloadKind.Original,
        qualityLabel = "Original", extension = "mkv", folder = folder.path, onCard = onCard, expectedBytes = 5,
    )

    private fun work(attempt: Int = 0): Result = runBlocking {
        TestListenableWorkerBuilder<DownloadWorker>(app).setRunAttemptCount(attempt).build().doWork()
    }

    private fun outcome(id: String) = runBlocking { app.graph.downloadTable.get(id)!!.let { it.state to it.error } }

    private fun queue(vararg rows: DownloadEntity) = runBlocking { app.graph.downloadTable.upsert(rows.toList()) }

    @Test
    fun `works through the queue, past a video that is gone`() {
        gone += "Items/a/"
        queue(row("a", 1, temp.newFolder()), row("b", 2, temp.newFolder()))
        assertEquals(Result.success(), work(attempt = 5))
        assertEquals(DownloadState.Failed to "The video is no longer on the server", outcome("a"))
        assertEquals(DownloadState.Done to null, outcome("b"))
    }

    @Test
    fun `a missing card is named, tried again, and in the end skipped`() {
        val missing = File(temp.newFile(), "folder")
        queue(row("a", 1, missing, onCard = true), row("b", 2, temp.newFolder()))
        assertEquals(Result.retry(), work())
        assertEquals(DownloadState.Queued to "Waiting for the microSD card", outcome("a"))
        assertEquals(Result.success(), work(attempt = 5))
        assertEquals(DownloadState.Failed to "Cannot save to the microSD card", outcome("a"))
        assertEquals(DownloadState.Done to null, outcome("b"))
    }
}
