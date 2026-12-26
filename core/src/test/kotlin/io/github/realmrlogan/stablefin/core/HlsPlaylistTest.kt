package io.github.realmrlogan.stablefin.core

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HlsPlaylistTest {
    private val base = "http://host:8096/jf/videos/1/master.m3u8?a=b".toHttpUrl()

    @Test
    fun `finds the variant in a master playlist`() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nmain.m3u8?x=1\n"
        assertEquals("http://host:8096/jf/videos/1/main.m3u8?x=1", HlsPlaylist.firstVariant(master, base).toString())
        assertNull(HlsPlaylist.firstVariant("#EXTM3U\n#EXTINF:6,\n0.ts\n", base))
    }

    @Test
    fun `reads segments with durations`() {
        val segments = HlsPlaylist.segments("#EXTM3U\n#EXTINF:6.5, nodesc\r\nhls1/0.ts?q=1\n#EXTINF:2,\nhls1/1.ts\n", base)
        assertEquals(listOf(6.5, 2.0), segments.map { it.seconds })
        assertEquals("http://host:8096/jf/videos/1/hls1/0.ts?q=1", segments[0].url.toString())
    }

    @Test
    fun `local playlist can be read back`() {
        val text = HlsPlaylist.local(listOf(10.0, 3.25), Downloader::segmentName)
        assertEquals(listOf(10.0, 3.25), HlsPlaylist.segments(text, base).map { it.seconds })
    }
}
