package io.github.realmrlogan.stablefin.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy

/** Jellyfin uses PascalCase keys, and new server versions add fields, so unknown keys are ignored. */
@OptIn(ExperimentalSerializationApi::class)
val JellyfinJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    namingStrategy = JsonNamingStrategy { _, _, name -> name.replaceFirstChar(Char::uppercaseChar) }
}

/** Jellyfin counts time in ticks of 100 nanoseconds. */
const val TICKS_PER_MS = 10_000L
const val TICKS_PER_SECOND = 10_000_000L

@Serializable
data class ServerInfo(val id: String = "", val serverName: String = "", val version: String = "")

@Serializable
data class AuthRequest(val username: String, val pw: String)

@Serializable
data class QuickConnectAuth(val secret: String)

@Serializable
data class QuickConnectState(val secret: String, val code: String, val authenticated: Boolean = false)

@Serializable
data class UserDto(val id: String, val name: String = "")

@Serializable
data class AuthResult(val user: UserDto, val accessToken: String, val serverId: String = "")

@Serializable
data class UserData(
    val playbackPositionTicks: Long = 0,
    val played: Boolean = false,
    val isFavorite: Boolean = false,
    val lastPlayedDate: String? = null,
)

@Serializable
data class UserDataUpdate(
    val playbackPositionTicks: Long,
    val played: Boolean,
    val lastPlayedDate: String,
)

@Serializable
data class MediaStream(
    val index: Int,
    val type: String,
    val codec: String? = null,
    val language: String? = null,
    val displayTitle: String? = null,
    val isDefault: Boolean = false,
    val isTextSubtitleStream: Boolean = false,
    val width: Int? = null,
    val height: Int? = null,
    val channels: Int? = null,
    val bitDepth: Int? = null,
    val videoRangeType: String? = null,
    val profile: String? = null,
    val referenceFrameRate: Double? = null,
)

@Serializable
data class MediaSource(
    val id: String,
    val container: String? = null,
    val size: Long? = null,
    val bitrate: Long? = null,
    val runTimeTicks: Long? = null,
    val mediaStreams: List<MediaStream> = emptyList(),
    val defaultAudioStreamIndex: Int? = null,
    val transcodingUrl: String? = null,
)

@Serializable
data class ChapterDto(val startPositionTicks: Long = 0, val name: String? = null)

/** Small pictures of a video, one for each [interval] in milliseconds, on sheets of [tileWidth] by [tileHeight] pictures. */
@Serializable
data class TrickplayDto(
    val width: Int = 0,
    val height: Int = 0,
    val tileWidth: Int = 0,
    val tileHeight: Int = 0,
    val thumbnailCount: Int = 0,
    val interval: Int = 0,
)

@Serializable
data class ItemDto(
    val id: String,
    val name: String = "",
    val type: String = "",
    val sortName: String? = null,
    val productionYear: Int? = null,
    val runTimeTicks: Long? = null,
    val overview: String? = null,
    val genres: List<String> = emptyList(),
    val seriesId: String? = null,
    val seriesName: String? = null,
    val parentIndexNumber: Int? = null,
    val indexNumber: Int? = null,
    val imageTags: Map<String, String> = emptyMap(),
    val backdropImageTags: List<String> = emptyList(),
    val dateCreated: String? = null,
    val userData: UserData? = null,
    val mediaSources: List<MediaSource> = emptyList(),
    /** Null in answers that leave it out. */
    val chapters: List<ChapterDto>? = null,
    /** By version of the video, then by width. */
    val trickplay: Map<String, Map<String, TrickplayDto>>? = null,
)

@Serializable
data class ItemPage(val items: List<ItemDto> = emptyList(), val totalRecordCount: Int = 0)

@Serializable
data class PlaybackInfo(
    val mediaSources: List<MediaSource> = emptyList(),
    val playSessionId: String? = null,
    val errorCode: String? = null,
)
