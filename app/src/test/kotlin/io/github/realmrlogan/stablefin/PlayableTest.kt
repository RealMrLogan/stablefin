package io.github.realmrlogan.stablefin

import io.github.realmrlogan.stablefin.core.Resolution
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.ItemType
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.data.TrackKind
import io.github.realmrlogan.stablefin.download.Decoders
import io.github.realmrlogan.stablefin.download.VideoNeed
import io.github.realmrlogan.stablefin.download.Volume
import io.github.realmrlogan.stablefin.download.unplayablePart
import io.github.realmrlogan.stablefin.ui.chooseState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** A tablet with H.264 and HEVC up to 1080p, 8 bits, and AAC. */
internal object SimpleTablet : Decoders {
    override fun plays(video: VideoNeed) = video.mime in setOf("video/avc", "video/hevc") && video.profile == null && video.width <= 1920

    override fun playsAudio(mime: String) = mime == "audio/mp4a-latm"
}

class PlayableTest {
    private val movie = ItemEntity(
        "m", ItemType.Movie, "Movie", "movie", runtimeTicks = 72_000_000_000, sourceBytes = 9_000_000_000, sourceWidth = 1920,
        sourceHeight = 1080, sourceCodec = "h264", sourceBitDepth = 8, sourceRange = "SDR", container = "mkv",
        tracks = listOf(Track(1, TrackKind.Audio, "English", "eng", true, "aac")),
    )

    private fun audio(vararg tracks: Pair<String, String>) =
        movie.copy(tracks = tracks.mapIndexed { i, (language, codec) -> Track(i, TrackKind.Audio, codec, language, i == 0, codec) })

    private fun problem(item: ItemEntity, language: String? = null) = item.unplayablePart(SimpleTablet, language)

    @Test
    fun `ordinary files are kept as they are`() {
        assertNull(problem(movie))
        assertNull(problem(movie.copy(sourceCodec = "hevc", container = "mov,mp4,m4a")))
        assertNull(problem(movie.copy(sourceProfile = "Main", sourceFrameRate = 23.976)))
    }

    @Test
    fun `names what the tablet cannot play`() {
        assertEquals("VC-1 video", problem(movie.copy(sourceCodec = "vc1")))
        assertEquals("10-bit HEVC video", problem(movie.copy(sourceCodec = "hevc", sourceBitDepth = 10)))
        assertEquals("4K HEVC video", problem(movie.copy(sourceCodec = "hevc", sourceWidth = 3840, sourceHeight = 2160)))
        assertEquals("Dolby Vision video", problem(movie.copy(sourceCodec = "hevc", sourceRange = "DOVI")))
        assertEquals("ASF files", problem(movie.copy(container = "asf")))
        assertEquals("DTS sound", problem(audio("eng" to "dts")))
    }

    @Test
    fun `one playable track in the wanted language is enough`() {
        assertNull(problem(audio("eng" to "truehd", "eng" to "aac")))
        assertEquals("Dolby TrueHD sound", problem(audio("eng" to "truehd", "spa" to "aac")))
        assertNull(problem(audio("eng" to "truehd", "spa" to "aac"), "spa"))
    }

    @Test
    fun `missing details do not block the original`() {
        assertNull(problem(movie.copy(sourceCodec = null, sourceBitDepth = null, container = null, tracks = emptyList())))
    }

    @Test
    fun `names formats that few decoders handle`() {
        assertEquals("studio-quality H.264 video", problem(movie.copy(sourceProfile = "High 4:2:2")))
        assertEquals("studio-quality HEVC video", problem(movie.copy(sourceCodec = "hevc", sourceProfile = "Rext", sourceBitDepth = 12)))
        val slow = object : Decoders by SimpleTablet {
            override fun plays(video: VideoNeed) = (video.frameRate ?: 0.0) <= 30
        }
        assertEquals("60 fps H.264 video", movie.copy(sourceFrameRate = 59.94).unplayablePart(slow, null))
    }

    private val storage = Volume(File("/a"), false, 50_000_000_000, 60_000_000_000)

    @Test
    fun `the original is offered only where it plays`() {
        val large = movie.copy(sourceBytes = 20_000_000_000)
        val state = chooseState(large, Settings(), storage, SimpleTablet).copy(bytes = 20_000_000_000)
        assertNull(state.choice.spec)
        val converted = state.copy(bytes = state.smaller)
        assertNotNull("one step down is the largest conversion", converted.choice.spec)
        assertNull("and one step up is the original again", converted.copy(bytes = converted.larger).choice.spec)
        assertNotNull("a chosen resolution needs a conversion", state.copy(keep = Resolution.P720).choice.spec)

        val hevc = audio("eng" to "dts").copy(sourceCodec = "hevc", sourceBytes = 2_000_000_000)
        assertEquals("H.264 needs more room than HEVC", 4_000_000_000, chooseState(hevc, Settings(), storage, SimpleTablet).range.last)
        val dts = chooseState(audio("eng" to "dts"), Settings(), storage, SimpleTablet).copy(bytes = 20_000_000_000)
        assertNotNull(dts.choice.spec)
        assertEquals("the size reaches the best the server can make", 9e9, dts.expectedBytes.toDouble(), 1e8)
    }
}
