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
        assertEquals("http://host:8096/jf/videos/1/main.m3u8?x=1", HlsPlaylist.firstVariant(master, base)!!.url.toString())
        assertNull(HlsPlaylist.firstVariant("#EXTM3U\n#EXTINF:6,\n0.ts\n", base))
    }

    @Test
    fun `reads what the server is making`() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,CODECS=\"hvc1.1.4.L120.B0,mp4a.40.2\",RESOLUTION=1920x800,FRAME-RATE=24\nmain.m3u8\n"
        val variant = HlsPlaylist.firstVariant(master, base)!!
        assertEquals(listOf(1920, 800, VideoCodec.HEVC), listOf(variant.width, variant.height, variant.codec))
        assertNull(HlsPlaylist.firstVariant("#EXT-X-STREAM-INF:BANDWIDTH=1\nmain.m3u8", base)!!.codec)
    }

    @Test
    fun `reads segments with durations`() {
        val segments = HlsPlaylist.segments("#EXTM3U\n#EXTINF:6.5, nodesc\r\nhls1/0.ts?q=1\n#EXTINF:2,\nhls1/1.ts\n", base)
        assertEquals(listOf(6.5, 2.0), segments.map { it.seconds })
        assertEquals("http://host:8096/jf/videos/1/hls1/0.ts?q=1", segments[0].url.toString())
    }

    @Test
    fun `local playlist can be read back`() {
        val text = HlsPlaylist.local(listOf(10.0, 3.25), PieceFolder::segmentName)
        assertEquals(listOf(10.0, 3.25), HlsPlaylist.segments(text, base).map { it.seconds })
    }

    @Test
    fun `a master playlist offers each bitrate`() {
        val url = "http://server/main.m3u8?VideoBitrate=1".toHttpUrl()
        val text = HlsPlaylist.master(listOf(MasterVariant(url, 4_000_000, Resolution.P1080), MasterVariant(url, 900_000, Resolution.P480)))
        assertEquals(1080, HlsPlaylist.firstVariant(text, url)?.height)
        assertEquals(VideoCodec.H264, HlsPlaylist.firstVariant(text, url)?.codec)
        assertEquals(2, text.lines().count { it.startsWith("http") })
    }
}
