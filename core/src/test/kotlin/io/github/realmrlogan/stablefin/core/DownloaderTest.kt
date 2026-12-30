package io.github.realmrlogan.stablefin.core

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val server = MockWebServer()
    private val fake = FakeJellyfin()
    private lateinit var client: JellyfinClient
    private val request = DownloadRequest.Converted("item", Quality.forBitrate(2_000_000), TrackChoice(1, 3))

    @Before
    fun setUp() {
        server.dispatcher = fake
        server.start()
        client = JellyfinClient(
            JellyfinClient.defaultHttpClient(),
            DeviceIdentity("dev", "Test \"tablet\"", "1"),
            server.url("/").toString(),
            token = "secret-token",
            userId = "user",
        )
    }

    @After
    fun tearDown() = server.close()

    private fun downloader(hasSpace: () -> Boolean = { true }) = Downloader(client, hasSpace, retryDelaysMs = listOf(1, 1))

    @Test
    fun `saves every piece, the subtitles and a playlist`() = runBlocking<Unit> {
        val folder = temp.newFolder()
        val seen = mutableListOf<DownloadProgress>()
        val media = downloader().download(request, folder) { seen += it }

        assertEquals(3, folder.listFiles()!!.count { it.extension == "ts" })
        assertEquals("WEBVTT", media.subtitleFile!!.readText())
        assertTrue(media.mediaFile.readText().contains("00002.ts"))
        assertEquals(1f, seen.last().fraction)
        assertFalse(folder.listFiles()!!.any { it.name.endsWith(".part") })
        assertEquals("the server is told to stop", listOf("s1"), fake.stopped)
    }

    @Test
    fun `token is sent in the header and never in a url`() = runBlocking<Unit> {
        downloader().download(request, temp.newFolder())
        fake.requests.forEach {
            assertFalse(it.url.toString(), it.url.toString().contains("secret-token"))
            assertTrue(it.headers["Authorization"]!!.contains("Token=\"secret-token\""))
        }
    }

    @Test
    fun `planned bitrates replace the server's split`() = runBlocking<Unit> {
        downloader().download(request, temp.newFolder())
        val playlist = fake.requests.first { it.url.encodedPath.endsWith("master.m3u8") }.url
        assertEquals("${request.spec.videoBitrate}", playlist.queryParameter("VideoBitrate"))
        assertEquals("128000", playlist.queryParameter("AudioBitrate"))
    }

    @Test
    fun `asks the server to leave the resolution alone`() = runBlocking<Unit> {
        downloader().download(request, temp.newFolder())
        val playlist = fake.requests.first { it.url.encodedPath.endsWith("master.m3u8") }.url
        assertEquals("1", playlist.queryParameter("MaxFramerate"))
        assertEquals("23.976025", playlist.queryParameter("Framerate"))
    }

    @Test
    fun `reports what the server made, also when it was already finished`() = runBlocking<Unit> {
        val folder = temp.newFolder()
        val made = MadeVideo(1280, 720, VideoCodec.H264)
        assertEquals(made, downloader().download(request, folder).made)
        assertEquals(made, downloader().download(request, folder).made)
    }

    @Test
    fun `carries on with pieces saved by the first test version`() = runBlocking<Unit> {
        val folder = temp.newFolder()
        val key = "item|TranscodeSpec(videoBitrate=${request.spec.videoBitrate}, audioBitrate=128000, resolution=P720)" +
            "|TrackChoice(audioIndex=1, subtitleIndex=3)"
        downloader().download(request, folder)
        val durations = File(folder, "manifest.json").readText().substringAfter("\"Durations\":").substringBefore(']') + "]"
        File(folder, "manifest.json").writeText("{\"Key\":\"$key\",\"Durations\":$durations}")
        File(folder, Downloader.PLAYLIST).delete()
        File(folder, "00002.ts").delete()
        fake.pieces.clear()
        assertEquals(720, downloader().download(request, folder).made!!.height)
        assertEquals(listOf("s2:2"), fake.pieces)
    }

    @Test
    fun `continues in a new session after a failure`() = runBlocking<Unit> {
        fake.failOnce += 1
        val folder = temp.newFolder()
        downloader().download(request, folder)
        assertEquals(listOf("s1:0", "s1:1", "s2:1", "s2:2"), fake.pieces)
        assertEquals(listOf("s1", "s2"), fake.stopped)
    }

    @Test
    fun `a damaged piece is fetched again`() = runBlocking<Unit> {
        fake.damageOnce += 1
        val folder = temp.newFolder()
        downloader().download(request, folder)
        assertEquals(188L, File(folder, "00001.ts").length())
    }

    @Test
    fun `cancelling keeps finished pieces and a restart skips them`() = runBlocking<Unit> {
        val folder = temp.newFolder()
        val firstPiece = CompletableDeferred<Unit>()
        fake.stallAt = 1
        val job = launch { downloader().download(request, folder) { firstPiece.complete(Unit) } }
        firstPiece.await()
        job.cancelAndJoin()
        assertEquals(listOf("s1"), fake.stopped)

        fake.stallAt = null
        fake.pieces.clear()
        downloader().download(request, folder)
        assertEquals(listOf("s2:1", "s2:2"), fake.pieces)
    }

    private fun longDownload(folder: File, length: Int = 120, restMs: Long = 300, onProgress: suspend (DownloadProgress) -> Unit = {}) = runBlocking {
        fake.length = length
        Downloader(client, retryDelaysMs = listOf(1, 1), measureMs = 100, restMs = restMs).download(request, folder, onProgress)
        assertEquals(length, folder.listFiles()!!.count { it.extension == "ts" })
        assertEquals("no piece is converted twice", length, fake.pieces.size)
        assertEquals("every conversion is stopped", fake.pieces.map { it.substringBefore(':') }.toSet(), fake.stopped.toSet())
    }

    @Test
    fun `several parts are converted at once while that is faster`() {
        fake.pieceMs = 30
        val seen = mutableListOf<DownloadProgress>()
        longDownload(temp.newFolder()) { seen += it }
        assertTrue("${fake.stopped}", fake.stopped.size >= 5)
        assertEquals("fractions only grow", seen.map { it.fraction }.sorted(), seen.map { it.fraction })
        assertEquals(1f, seen.last().fraction)
    }

    @Test
    fun `a slow server gets a second conversion after a few pieces`() {
        fake.pieceMs = 200
        longDownload(temp.newFolder(), length = 40)
        assertTrue("${fake.pieces}", fake.pieces.indexOfFirst { it.startsWith("s2:") } in 1..12)
    }

    @Test
    fun `reports the current speed and what holds it back`() {
        fake.pieceMs = 100
        val seen = mutableListOf<DownloadProgress>()
        longDownload(temp.newFolder(), length = 20) { seen += it }
        assertTrue(seen.all { !it.isNetworkSlow && (it.speed ?: 1f) > 0 })
        assertTrue("${seen.map { it.conversions }}", seen.maxOf { it.conversions } >= 1)
    }

    @Test
    fun `a busy server gets one conversion at a time`() {
        fake.pieceMs = 100
        fake.isBusy = true
        longDownload(temp.newFolder(), length = 50, restMs = 60_000)
        val sessions = fake.pieces.map { it.substringBefore(':') }
        assertTrue("only the trial used a second one: $sessions", sessions.count { it == "s2" } < 12)
        assertFalse(sessions.zipWithNext().any { (a, b) -> a == "s3" && b == "s1" })
    }

    @Test
    fun `makes room when somebody else needs the server, and comes back`() {
        fake.pieceMs = 30
        val conversions = mutableListOf<Int>()
        longDownload(temp.newFolder(), length = 300) {
            conversions += it.conversions
            if (conversions.size == 150) fake.pieceMs = 150
        }
        assertTrue("$conversions", conversions.take(150).max() >= 3)
        val dropped = conversions.drop(150).indexOf(1)
        assertTrue("$conversions", dropped >= 0)
        assertTrue("$conversions", conversions.drop(150 + dropped).max() > 1)
    }

    @Test
    fun `one conversion does it all if the server refuses more`() {
        fake.pieceMs = 10
        fake.refused = 2..4
        longDownload(temp.newFolder())
    }

    @Test
    fun `different choices discard old pieces`() = runBlocking<Unit> {
        val folder = temp.newFolder()
        downloader().download(request, folder)
        fake.pieces.clear()
        downloader().download(request.copy(spec = Quality.forBitrate(5_000_000)), folder)
        assertEquals(3, fake.pieces.size)
    }

    @Test
    fun `stops at once when space runs out`() {
        assertThrows(LowSpaceException::class.java) {
            runBlocking { downloader(hasSpace = { false }).download(request, temp.newFolder()) }
        }
        assertEquals(emptyList<String>(), fake.pieces)
    }

    @Test
    fun `a storage that takes no files is not mistaken for the server`() {
        for (wanted in listOf(request, DownloadRequest.Original("item", "mkv"))) {
            assertThrows(StorageException::class.java) {
                runBlocking { downloader().download(wanted, File(temp.newFile(), "folder")) }
            }
            // A folder where the file should go cannot be written to.
            val folder = temp.newFolder()
            listOf("00000.ts.part", "original.mkv.part").forEach { File(folder, "$it/inside").mkdirs() }
            fake.requests.clear()
            assertThrows(StorageException::class.java) { runBlocking { downloader().download(wanted, folder) } }
            assertEquals("asked for once", 1, fake.requests.count { it.url.encodedPath.endsWith("0.ts") || it.url.encodedPath.endsWith("/Download") })
        }
    }

    @Test
    fun `does not retry when the account is refused`() {
        fake.deny = true
        val error = assertThrows(HttpException::class.java) {
            runBlocking { downloader().download(request, temp.newFolder()) }
        }
        assertTrue(error.isDenied)
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun `original file resumes where it broke off`() = runBlocking<Unit> {
        fake.cutOriginalOnce = true
        val media = downloader().download(DownloadRequest.Original("item", "mkv"), temp.newFolder())
        assertArrayEquals(fake.original, media.mediaFile.readBytes())
        val ranges = fake.requests.map { it.headers["Range"] }
        assertEquals(null, ranges.first())
        assertNotNull(ranges.last())
    }

    @Test
    fun `an original that broke off after its last byte is not fetched again`() = runBlocking<Unit> {
        val folder = temp.newFolder()
        val file = downloader().download(DownloadRequest.Original("item", "mkv"), folder).mediaFile
        file.renameTo(File(file.path + ".part"))
        File(folder, "validator.txt").writeText("Fri, 25 Dec 2026 22:22:00 GMT")
        val media = downloader().download(DownloadRequest.Original("item", "mkv"), folder)
        assertArrayEquals(fake.original, media.mediaFile.readBytes())
        assertEquals("bytes=399999-", fake.requests.last().headers["Range"])
    }

    @Test
    fun `a finished conversion needs no server`() = runBlocking<Unit> {
        val folder = temp.newFolder()
        val first = downloader().download(request, folder)
        fake.requests.clear()
        assertEquals(first, downloader().download(request, folder))
        assertEquals(0, fake.requests.size)
    }

    @Test
    fun `original file starts over when it changed on the server`() = runBlocking<Unit> {
        fake.cutOriginalOnce = true
        fake.changeAfterCut = true
        val media = downloader().download(DownloadRequest.Original("item", "mkv"), temp.newFolder())
        assertArrayEquals(fake.original, media.mediaFile.readBytes())
    }

    private class FakeJellyfin : Dispatcher() {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val pieces = CopyOnWriteArrayList<String>()
        val stopped = CopyOnWriteArrayList<String>()
        val failOnce = mutableSetOf<Int>()
        val damageOnce = mutableSetOf<Int>()
        var stallAt: Int? = null
        var length = 3

        /** How long one piece takes to convert. A busy server makes only one at a time. */
        var pieceMs = 0L
        var isBusy = false
        private var pieceDoneAt = 0L

        /** Requests for a conversion to turn down, counted from 1. */
        var refused = IntRange.EMPTY
        var deny = false
        var cutOriginalOnce = false
        var changeAfterCut = false
        var original = ByteArray(400_000) { (it * 31).toByte() }
        private var modified = "Fri, 25 Dec 2026 22:22:00 GMT"
        private val sessions = AtomicInteger()

        override fun dispatch(request: RecordedRequest): MockResponse {
            requests += request
            val path = request.url.encodedPath
            val session = request.url.queryParameter("s")
            return when {
                deny -> MockResponse(code = 401)
                path.endsWith("/PlaybackInfo") && sessions.get() + 1 in refused -> json("{}").also { sessions.incrementAndGet() }
                path.endsWith("/PlaybackInfo") -> {
                    val id = "s${sessions.incrementAndGet()}"
                    json(
                        """{"PlaySessionId":"$id","MediaSources":[{"Id":"item","MediaStreams":[{"Index":0,"Type":"Video","ReferenceFrameRate":23.976025}],"TranscodingUrl":
                        "/videos/item/master.m3u8?s=$id&VideoBitrate=1&AudioBitrate=384000&ApiKey=secret-token"}]}""",
                    )
                }
                path.endsWith("master.m3u8") -> text("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,CODECS=\"avc1.640028,mp4a.40.2\",RESOLUTION=1280x720\nmain.m3u8?s=$session\n")
                path.endsWith("main.m3u8") ->
                    text((0 until length).joinToString("\n", "#EXTM3U\n") { "#EXTINF:10, nodesc\nhls1/main/$it.ts?s=$session" })
                path.endsWith(".ts") -> piece(path.substringAfterLast('/').removeSuffix(".ts").toInt(), session!!)
                path.endsWith(".vtt") -> text("WEBVTT")
                path.endsWith("ActiveEncodings") -> {
                    stopped += request.url.queryParameter("playSessionId")!!
                    MockResponse(code = 204)
                }
                path.endsWith("/Download") -> original(request)
                else -> MockResponse(code = 404)
            }
        }

        /** The processor works on between requests, but on one piece at a time, whoever asks. */
        @Synchronized
        private fun waitForProcessor(): Long {
            val now = System.nanoTime() / 1_000_000
            pieceDoneAt = maxOf(pieceDoneAt + pieceMs, now)
            return pieceDoneAt - now
        }

        private fun piece(index: Int, session: String): MockResponse {
            pieces += "$session:$index"
            Thread.sleep(if (isBusy) waitForProcessor() else pieceMs)
            if (failOnce.remove(index)) return MockResponse(code = 500)
            val good = ByteArray(188).also { it[0] = 0x47 }
            val body = if (damageOnce.remove(index)) good.copyOf(100) else good
            return MockResponse.Builder().body(Buffer().write(body)).apply {
                if (stallAt == index) onResponseStart(SocketEffect.Stall)
            }.build()
        }

        private fun original(request: RecordedRequest): MockResponse {
            val range = request.headers["Range"]?.takeIf { request.headers["If-Range"] == modified }
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            val body = original.copyOfRange(from, original.size)
            val builder = MockResponse.Builder()
                .code(if (range != null) 206 else 200)
                .setHeader("Last-Modified", modified)
                .body(Buffer().write(body))
            if (cutOriginalOnce) {
                cutOriginalOnce = false
                builder.onResponseBody(SocketEffect.CloseSocket())
                if (changeAfterCut) {
                    original = original.reversedArray()
                    modified = "Sat, 26 Dec 2026 00:00:00 GMT"
                }
            }
            return builder.build()
        }

        private fun text(body: String) = MockResponse(body = body)

        private fun json(body: String) = MockResponse(body = body)
    }
}
