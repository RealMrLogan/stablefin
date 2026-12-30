package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.core.DeviceIdentity
import io.github.realmrlogan.stablefin.core.HttpException
import io.github.realmrlogan.stablefin.core.JellyfinClient
import io.github.realmrlogan.stablefin.data.Connection
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class)
class ConnectionTest {
    private fun client() = JellyfinClient(JellyfinClient.defaultHttpClient(), DeviceIdentity("d", "t", "1"), "http://server")
    private val clients = MutableStateFlow<JellyfinClient?>(client())
    private val connection = Connection(clients)

    private fun onlineAfter(error: IOException): Boolean = runBlocking {
        connection.attempt { }
        assertFalse(connection.attempt { throw error })
        connection.online.value
    }

    @Test
    fun `a server that refuses one request is still there`() =
        assertEquals(listOf(true, true, true), listOf(403, 404, 500).map { onlineAfter(HttpException(it, "/")) })

    @Test
    fun `no answer means offline, also when a proxy says so`() {
        assertFalse(onlineAfter(IOException("no route")))
        assertEquals(listOf(false, false, false), listOf(502, 503, 504).map { onlineAfter(HttpException(it, "/")) })
        assertFalse("nothing works with an expired sign-in", onlineAfter(HttpException(401, "/")))
    }

    @Test
    fun `an expired sign-in stays known until it is replaced or works again`() = runBlocking {
        connection.attempt { throw HttpException(401, "/") }
        assertTrue(connection.signInExpired.first())
        connection.attempt { throw IOException("no route") }
        assertTrue("being offline too does not change it", connection.signInExpired.first())

        connection.attempt { }
        assertFalse(connection.signInExpired.first())

        connection.attempt {
            // The new sign-in arrives while a request with the old one is still on its way.
            clients.value = client()
            throw HttpException(401, "/")
        }
        assertFalse(connection.signInExpired.first())
    }

    @Test
    fun `an answer means online`() = runBlocking {
        assertTrue(connection.attempt { })
        assertTrue(connection.online.value)
    }
}
