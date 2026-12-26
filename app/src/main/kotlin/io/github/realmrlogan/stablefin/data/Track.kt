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

class Converters {
    @TypeConverter
    fun tracksToText(tracks: List<Track>): String = if (tracks.isEmpty()) "" else Json.encodeToString(tracks)

    @TypeConverter
    fun textToTracks(text: String): List<Track> = if (text.isEmpty()) emptyList() else Json.decodeFromString(text)
}
