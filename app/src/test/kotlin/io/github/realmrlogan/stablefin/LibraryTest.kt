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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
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

    @Test
    fun `a change the server refuses does not hold up the others`() = runBlocking<Unit> {
        fake.movies = listOf("a", "b")
        library.sync()
        library.recordProgress("a", 500, 10_000)
        library.recordProgress("b", 600, 10_000)
        fake.refuseUpdatesOf = "a"
        fake.movies = listOf("a", "b", "c")
        library.sync()
        assertNotNull("the refused change waits for the next time", db.items().get("a")!!.dirtyAt)
        assertNull(db.items().get("b")!!.dirtyAt)
        assertNotNull("and the library still arrives", db.items().get("c"))
    }

    @Test
    fun `an incomplete list removes nothing`() = runBlocking<Unit> {
        fake.movies = listOf("a", "b")
        library.sync()
        fake.movies = listOf("a")
        fake.missing = 1
        library.sync()
        assertNotNull(db.items().get("b"))
    }

    @Test
    fun `signing out during a sync leaves nothing behind`() = runBlocking<Unit> {
        fake.movies = listOf("a")
        fake.hold = CountDownLatch(1)
        val sync = launch(Dispatchers.Default) { library.sync() }
        library.syncing.first { it }
        val clear = launch(Dispatchers.Default) { library.clear() }
        delay(200)
        fake.hold!!.countDown()
        joinAll(sync, clear)
        assertNull(db.items().get("a"))
    }

    @Test
    fun `progress saved while the library is written is kept`() = runBlocking<Unit> {
        fake.movies = listOf("a")
        library.sync()
        var progress: Job? = null
        db.items().merge(listOf("a")) { known ->
            progress = launch(Dispatchers.Default) { library.recordProgress("a", 500, 10_000) }
            // Long enough for the other write to come in between, if it could.
            Thread.sleep(200)
            known.values.map { it.copy(name = "New name") }
        }
        progress!!.join()
        val item = db.items().get("a")!!
        assertEquals("New name" to 500L, item.name to item.positionTicks)
    }

    @Test
    fun `an answer from before a change was sent does not undo it`() = runBlocking<Unit> {
        fake.movies = listOf("a")
        library.sync()
        val late = CountDownLatch(1)
        fake.holdOnce = late
        val refresh = launch(Dispatchers.Default) { library.refreshItem("a") }
        while (fake.holdOnce != null) delay(10)
        library.setFavorite("a", true)
        library.sendChanges()
        fake.userData = """{"PlaybackPositionTicks":0,"Played":false,"IsFavorite":true}"""
        late.countDown()
        refresh.join()
        assertTrue(db.items().get("a")!!.favorite)
    }

    @Test
    fun `an episode watched on another device brings its show along`() = runBlocking<Unit> {
        fake.episodes = listOf(1 to true, 2 to false, 3 to false)
        library.sync()
        assertEquals(listOf("e1", "e2", "e3"), library.started().first().map { it.id })
        library.sync()
        assertEquals("the show is not loaded again", 1, fake.episodeLists.get())
    }

    @Test
    fun `wide pictures come with movies`() = runBlocking<Unit> {
        fake.movies = listOf("a")
        library.sync()
        assertEquals("wide", db.items().get("a")!!.backdropTag)
    }

    private class FakeServer : Dispatcher() {
        var movies = emptyList<String>()
        var refuseUpdatesOf: String? = null

        /** How many videos the server counts but does not list. */
        var missing = 0
        var hold: CountDownLatch? = null

        /** Holds back the next answer, which still says what was true when it was asked for. */
        @Volatile var holdOnce: CountDownLatch? = null
        var userData = """{"PlaybackPositionTicks":0,"Played":false}"""

        /** The number of each episode of show "s", and whether it was watched. The second one comes next. */
        var episodes = emptyList<Pair<Int, Boolean>>()
        val episodeLists = AtomicInteger()
        val updates = CopyOnWriteArrayList<String>()
        val favorites = CopyOnWriteArrayList<String>()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val url = request.url
            if ("UserFavoriteItems" in url.encodedPath) {
                favorites += "${request.method} ${url.encodedPath}"
                return MockResponse(body = "{}")
            }
            if (request.method == "POST") {
                if (refuseUpdatesOf?.let { "/$it/" in url.encodedPath } == true) return MockResponse(code = 500)
                updates += request.body!!.utf8()
                return MockResponse(body = "{}")
            }
            hold?.await()
            val userData = userData
            holdOnce?.let {
                holdOnce = null
                it.await()
            }
            if (url.encodedPath.startsWith("/Shows/")) {
                val isNext = url.encodedPath.endsWith("NextUp")
                if (!isNext) episodeLists.incrementAndGet()
                val found = if (isNext) episodes.drop(1).take(1) else episodes
                val items = found.joinToString { (number, played) ->
                    """{"Id":"e$number","Name":"Episode $number","Type":"Episode","SeriesId":"s","ParentIndexNumber":1,"IndexNumber":$number,"UserData":{"Played":$played}}"""
                }
                return MockResponse(body = """{"Items":[$items]}""")
            }
            val ids = url.queryParameter("ids")
            val found = when {
                ids != null -> movies.filter { it == ids }
                url.queryParameter("includeItemTypes") == "Movie" -> movies
                else -> emptyList()
            }
            val items = found.joinToString { """{"Id":"$it","Name":"Movie $it","Type":"Movie","RunTimeTicks":10000,"BackdropImageTags":["wide"],"UserData":$userData}""" }
            return MockResponse(body = """{"Items":[$items],"TotalRecordCount":${found.size + missing}}""")
        }
    }
}
