package io.github.realmrlogan.stablefin

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.realmrlogan.stablefin.core.Session
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class GraphTest {
    @Test
    fun `requests during a sync become one more sync`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val syncs = AtomicInteger()
        val hold = CountDownLatch(1)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.queryParameter("includeItemTypes") == "Movie") syncs.incrementAndGet()
                hold.await()
                return MockResponse(body = """{"Items":[],"TotalRecordCount":0}""")
            }
        }
        server.start()
        val graph = Graph(app)
        graph.settings.signIn(Session(server.url("/").toString(), "user", "token"))
        graph.connection.client.first { it != null }
        graph.start()
        graph.refresh()
        graph.library.syncing.first { it }
        repeat(5) { graph.refresh() }
        hold.countDown()
        delay(1_000)
        assertEquals(2, syncs.get())
        server.close()
    }
}
