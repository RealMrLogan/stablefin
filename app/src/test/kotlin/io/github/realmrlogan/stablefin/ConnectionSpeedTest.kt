package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.stream.ConnectionSpeed
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionSpeedTest {
    private var time = 0L
    private val speed = ConnectionSpeed { time }

    private fun receive(times: Int, everyMs: Long) = repeat(times) {
        time += everyMs
        speed.arrived(25_000)
    }

    @Test
    fun `measures only while video arrives`() {
        assertEquals(0, speed.bitsPerSecond)
        receive(10, everyMs = 100)
        assertEquals(2_000_000, speed.bitsPerSecond)
        time += 60_000
        receive(20, everyMs = 100)
        assertEquals("A pause does not count", 2_000_000.0, speed.bitsPerSecond.toDouble(), 100_000.0)
        receive(80, everyMs = 200)
        assertEquals("Follows a change", 1_000_000.0, speed.bitsPerSecond.toDouble(), 10_000.0)
    }
}
