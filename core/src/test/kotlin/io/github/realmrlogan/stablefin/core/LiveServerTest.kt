package io.github.realmrlogan.stablefin.core

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Checks the client against a real Jellyfin server.
 *
 * STABLEFIN_TEST_SERVER=http://localhost:8096 STABLEFIN_TEST_USER=... STABLEFIN_TEST_PASSWORD=... ./gradlew :core:test
 */
class LiveServerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val server = System.getenv("STABLEFIN_TEST_SERVER").orEmpty()

    @Before
    fun needsServer() = assumeTrue(server.isNotEmpty())

    private suspend fun signedIn(): JellyfinClient {
        val http = JellyfinClient.defaultHttpClient()
        val device = DeviceIdentity("live-test", "Live test", "test")
        val auth = JellyfinClient(http, device, server)
            .signIn(System.getenv("STABLEFIN_TEST_USER"), System.getenv("STABLEFIN_TEST_PASSWORD"))
        return JellyfinClient(http, device, server, auth.accessToken, auth.user.id)
    }

    @Test
    fun `interrupted conversion resumes and respects the size`() = runBlocking<Unit> {
        val client = signedIn()
        val item = client.items(listOf("Movie"), 0, 10).items.first().let { client.item(it.id)!! }
        val source = item.mediaSources.first()
        val subtitle = source.mediaStreams.firstOrNull { it.isTextSubtitleStream }?.index
        val runtime = item.runTimeTicks!!
        val spec = Quality.forTargetSize(20_000_000, runtime)
        val request = DownloadRequest.Converted(item.id, spec, TrackChoice(source.defaultAudioStreamIndex, subtitle))
        val folder = temp.newFolder()

        val interrupted = CompletableDeferred<Unit>()
        val job = launch { Downloader(client).download(request, folder) { if (it.fraction > 0.3f) interrupted.complete(Unit) } }
        interrupted.await()
        job.cancelAndJoin()
        val before = folder.listFiles()!!.filter { it.extension == "ts" }.associate { it.name to it.lastModified() }

        val media = Downloader(client).download(request, folder)
        before.forEach { (name, time) -> assertEquals(name, time, File(folder, name).lastModified()) }
        println("Live download: target 20.0 MB, got ${media.bytes / 1e6} MB, ${spec.resolution.label}")
        assertTrue("about the target size or less", media.bytes < 21_500_000)
        System.getenv("STABLEFIN_KEEP")?.let { folder.copyRecursively(File(it), overwrite = true) }
    }

    /** The server lowers the resolution by itself unless it is worked around. */
    @Test
    fun `keeps 1080p at a low bitrate`() = runBlocking<Unit> {
        val client = signedIn()
        val items = client.items(listOf("Movie"), 0, 50).items.map { client.item(it.id)!! }
        val item = items.first { it.mediaSources.first().mediaStreams.any { stream -> stream.width == 1920 } }
        val spec = Quality.forBitrate(1_000_000, keep = Resolution.P1080)
        val folder = temp.newFolder()
        val made = CompletableDeferred<Unit>()
        val job = launch { Downloader(client).download(DownloadRequest.Converted(item.id, spec), folder) { made.complete(Unit) } }
        made.await()
        job.cancelAndJoin()
        val manifest = File(folder, "manifest.json").readText()
        assertTrue(manifest, manifest.contains("\"Width\":1920") && manifest.contains("\"Codec\":\"H264\""))
    }

    @Test
    fun `progress round trip`() = runBlocking<Unit> {
        val client = signedIn()
        val id = client.items(listOf("Movie"), 0, 1).items.first().id
        client.updateUserData(id, UserDataUpdate(420_000_000, false, "2026-12-26T00:00:00Z"))
        assertEquals(420_000_000, client.item(id)!!.userData!!.playbackPositionTicks)
    }

    @Test
    fun `favorite round trip`() = runBlocking<Unit> {
        val client = signedIn()
        val id = client.items(listOf("Movie"), 0, 1).items.first().id
        listOf(true, false).forEach { on ->
            client.setFavorite(id, on)
            assertEquals(on, client.item(id)!!.userData!!.isFavorite)
        }
    }

    @Test
    fun `the original file streams from any position`() = runBlocking<Unit> {
        val client = signedIn()
        val item = client.items(listOf("Movie"), 0, 1).items.first().let { client.item(it.id)!! }
        val size = item.mediaSources.first().size!!
        val headers = client.stream(client.originalStreamUrl(item.id), mapOf("Range" to "bytes=1000-1999")) { it.code to it.header("Content-Range") }
        assertEquals(206 to "bytes 1000-1999/$size", headers)
    }
}
