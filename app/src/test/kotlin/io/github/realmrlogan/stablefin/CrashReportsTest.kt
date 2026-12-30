package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.crash.withoutPersonalData
import org.junit.Assert.assertEquals
import org.junit.Test

class CrashReportsTest {
    @Test
    fun `a report holds no addresses, names or ids`() {
        val cases = mapOf(
            "GET http://media.example.com:8096/Items?token=abc failed" to "GET <address> failed",
            "Failed to connect to /192.168.1.20:8096" to "Failed to connect to <address>",
            "from myserver/10.0.0.4 (port 5) after" to "from <address> (port 5) after",
            "Unable to resolve host \"media.example.com\": No address" to "Unable to resolve host <address> No address",
            "item 94acb6a3d4b916ac302a41ff67e76ef1 gone" to "item <id> gone",
            "No value for \"Family movie\"" to "No value for \"<text>\"",
        )
        cases.forEach { (text, expected) -> assertEquals(expected, withoutPersonalData(text)) }
        val line = "\tat io.github.realmrlogan.stablefin.ui.HomeKt.Home(Home.kt:52)"
        assertEquals(line, withoutPersonalData(line))
    }
}
