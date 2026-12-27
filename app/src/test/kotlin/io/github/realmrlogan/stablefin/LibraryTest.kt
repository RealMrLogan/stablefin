package io.github.realmrlogan.stablefin

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.realmrlogan.stablefin.core.DeviceIdentity
import io.github.realmrlogan.stablefin.core.JellyfinClient
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadKind
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.StablefinDatabase
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class LibraryTest {
    private val server = MockWebServer()
    private val fake = FakeServer()
    private lateinit var db: StablefinDatabase
    private lateinit var library: Library
    private var now = Instant.parse("2026-12-25T20:00:00Z").toEpochMilli()

    @Before
    fun setUp() {
        server.dispatcher = fake
        server.start()
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StablefinDatabase::class.java).build()
        val client = JellyfinClient(
            JellyfinClient.defaultHttpClient(), DeviceIdentity("d", "t", "1"), server.url("/").toString(), "token", "user",
        )
        library = Library(db.items(), { client }, { now })
    }

    @After
    fun tearDown() {
        db.close()
        server.close()
    }

    @Test
    fun `sync copies the library and drops what the server removed`() = runBlocking<Unit> {
        fake.movies = listOf("a", "b")
        library.sync()
        assertEquals("Movie a", db.items().get("a")!!.name)

        fake.movies = listOf("a")
        library.sync()
        assertNull(db.items().get("b"))
    }

    @Test
    fun `downloaded videos stay when the server removes them`() = runBlocking<Unit> {
        fake.movies = listOf("a")
        library.sync()
        db.downloads().upsert(
            listOf(DownloadEntity("a", DownloadState.Done, 1, DownloadKind.Original, qualityLabel = "Original", folder = "/x", onCard = false, expectedBytes = 1)),
        )
        fake.movies = emptyList()
        library.sync()
        assertNotNull(db.items().get("a"))
    }

    @Test
    fun `progress made offline reaches the server and is not overwritten`() = runBlocking<Unit> {
        fake.movies = listOf("a")
        library.sync()
        library.recordProgress("a", 500, 10_000)
        library.sync()
        assertEquals(1, fake.updates.size)
        assertTrue(fake.updates.single().contains("\"PlaybackPositionTicks\":500"))
        assertNull(db.items().get("a")!!.dirtyAt)
    }

    @Test
    fun `newer progress from another device wins`() = runBlocking<Unit> {
        fake.movies = listOf("a")
        library.sync()
        library.recordProgress("a", 500, 10_000)
        fake.userData = """{"PlaybackPositionTicks":9000,"Played":false,"LastPlayedDate":"2026-12-26T08:00:00Z"}"""
        library.sync()
        assertEquals(0, fake.updates.size)
        assertEquals(9000, db.items().get("a")!!.positionTicks)
    }

    @Test
    fun `watching to the credits marks it watched`() = runBlocking<Unit> {
        fake.movies = listOf("a")
        library.sync()
        library.recordProgress("a", 9_500, 10_000)
        val item = db.items().get("a")!!
        assertTrue(item.played)
        assertEquals(0, item.positionTicks)
    }

    @Test
    fun `a favorite set offline stays, and reaches the server`() = runBlocking<Unit> {
        fake.movies = listOf("a")
        library.sync()
        library.setFavorite("a", true)
        library.refreshItem("a")
        assertTrue("the older server copy must not win", db.items().get("a")!!.favorite)

        library.sendChanges()
        library.setFavorite("a", false)
        library.sendChanges()
        assertEquals(listOf("POST /UserFavoriteItems/a", "DELETE /UserFavoriteItems/a"), fake.favorites)
        assertFalse(db.items().get("a")!!.favoriteDirty)
        assertEquals("watch progress is not touched", 0, fake.updates.size)
    }

    @Test
    fun `marking as played forgets the position and reaches the server`() = runBlocking<Unit> {
        fake.movies = listOf("a")
        library.sync()
        library.recordProgress("a", 500, 10_000)
        library.setPlayed("a", true)
        library.sendChanges()
        assertTrue(fake.updates.single().contains("\"PlaybackPositionTicks\":0,\"Played\":true"))
        library.setPlayed("a", false)
        library.sendChanges()
        assertTrue(fake.updates.last().contains("\"Played\":false"))
    }

    private class FakeServer : Dispatcher() {
        var movies = emptyList<String>()
        var userData = """{"PlaybackPositionTicks":0,"Played":false}"""
        val updates = CopyOnWriteArrayList<String>()
        val favorites = CopyOnWriteArrayList<String>()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val url = request.url
            if ("UserFavoriteItems" in url.encodedPath) {
                favorites += "${request.method} ${url.encodedPath}"
                return MockResponse(body = "{}")
            }
            if (request.method == "POST") {
                updates += request.body!!.utf8()
                return MockResponse(body = "{}")
            }
            val ids = url.queryParameter("ids")
            val found = when {
                ids != null -> movies.filter { it == ids }
                url.queryParameter("includeItemTypes") == "Movie" -> movies
                else -> emptyList()
            }
            val items = found.joinToString { """{"Id":"$it","Name":"Movie $it","Type":"Movie","RunTimeTicks":10000,"UserData":$userData}""" }
            return MockResponse(body = """{"Items":[$items],"TotalRecordCount":${found.size}}""")
        }
    }
}
