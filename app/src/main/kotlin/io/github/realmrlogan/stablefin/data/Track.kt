package io.github.realmrlogan.stablefin.data

import androidx.room.TypeConverter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class TrackKind { Audio, Subtitle }

@Serializable
data class Track(
    val index: Int,
    val kind: TrackKind,
    val label: String,
    val language: String? = null,
    val isDefault: Boolean = false,
    val codec: String? = null,
)

/** A null [name] means that the server knows only where it starts. */
@Serializable
data class Chapter(val startMs: Long, val name: String?)

/** Where to find the small pictures that the server made of a video. */
@Serializable
data class Trickplay(val width: Int, val height: Int, val columns: Int, val rows: Int, val count: Int, val intervalMs: Int) {
    private val onSheet: Int get() = columns * rows

    val sheets: Int get() = (count + onSheet - 1) / onSheet

    /** The picture closest to a position. */
    fun at(positionMs: Long): TrickplayPicture {
        val index = ((positionMs + intervalMs / 2) / intervalMs).toInt().coerceIn(0, count - 1)
        val place = index % onSheet
        return TrickplayPicture(index / onSheet, place % columns, place / columns)
    }
}

data class TrickplayPicture(val sheet: Int, val column: Int, val row: Int)

class Converters {
    @TypeConverter
    fun tracksToText(tracks: List<Track>): String = if (tracks.isEmpty()) "" else Json.encodeToString(tracks)

    @TypeConverter
    fun textToTracks(text: String): List<Track> = if (text.isEmpty()) emptyList() else Json.decodeFromString(text)

    @TypeConverter
    fun chaptersToText(chapters: List<Chapter>): String = if (chapters.isEmpty()) "" else Json.encodeToString(chapters)

    @TypeConverter
    fun textToChapters(text: String): List<Chapter> = if (text.isEmpty()) emptyList() else Json.decodeFromString(text)

    @TypeConverter
    fun trickplayToText(trickplay: Trickplay?): String? = trickplay?.let { Json.encodeToString(it) }

    @TypeConverter
    fun textToTrickplay(text: String?): Trickplay? = text?.let { Json.decodeFromString(it) }
}
