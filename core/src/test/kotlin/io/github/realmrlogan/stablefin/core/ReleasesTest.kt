package io.github.realmrlogan.stablefin.core

import java.io.IOException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReleasesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val server = MockWebServer()
    private val releases by lazy { Releases(OkHttpClient(), server.url("/latest").toString()) }

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun release(version: String, sha256: String? = null) = AppRelease(version, server.url("/app.apk").toString(), sha256)

    @Test
    fun `finds the app file of the latest release`() = runBlocking<Unit> {
        val json = """{"tag_name":"v0.3.0","draft":false,"assets":[
            {"name":"notes.txt","browser_download_url":"https://x/notes.txt"},
            {"name":"stablefin-0.3.0.apk","browser_download_url":"https://x/a.apk","digest":"sha256:ab12","size":3}]}"""
        server.enqueue(MockResponse(body = json))
        assertEquals(AppRelease("0.3.0", "https://x/a.apk", "ab12"), releases.latest())
    }

    @Test
    fun `no release or no app file means no update`() = runBlocking<Unit> {
        server.enqueue(MockResponse(code = 404))
        assertNull(releases.latest())
        server.enqueue(MockResponse(body = """{"tag_name":"0.3.0","assets":[]}"""))
        assertNull(releases.latest())
    }

    @Test
    fun `compares versions by number`() {
        assertTrue(release("0.10.0").isNewerThan("0.9.0"))
        assertTrue(release("1.0").isNewerThan("0.9.9"))
        assertFalse(release("0.3.0").isNewerThan("0.3.0"))
        assertFalse(release("0.3").isNewerThan("0.3.0"))
        assertFalse(release("0.2.9").isNewerThan("0.3.0"))
    }

    @Test
    fun `keeps a file only if its checksum is right`() = runBlocking<Unit> {
        val target = temp.root.resolve("app.apk")
        server.enqueue(MockResponse(body = "damaged"))
        assertThrows(IOException::class.java) { runBlocking { releases.download(release("1", SUM_OF_ABC), target) } }
        assertEquals("nothing is left behind", 0, temp.root.list()!!.size)

        server.enqueue(MockResponse(body = "abc"))
        releases.download(release("1", SUM_OF_ABC), target)
        assertEquals("abc", target.readText())
    }

    private companion object {
        const val SUM_OF_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    }
}
