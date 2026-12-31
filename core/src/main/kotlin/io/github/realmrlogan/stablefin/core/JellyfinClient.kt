package io.github.realmrlogan.stablefin.core

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

class HttpException(val code: Int, path: String) : IOException("HTTP $code for $path") {
    /** The sign-in is no longer valid, or the account lacks permission. Retrying will not help. */
    val isDenied: Boolean get() = code == 401 || code == 403
}

data class DeviceIdentity(val id: String, val name: String, val appVersion: String)

data class Session(val serverUrl: String, val userId: String, val token: String)

/** A conversion the server has agreed to do. [playlistUrl] has the token removed. */
data class Transcode(val playSessionId: String, val playlistUrl: HttpUrl)

data class TrackChoice(val audioIndex: Int? = null, val subtitleIndex: Int? = null)

/** The few Jellyfin endpoints the app needs. The token travels in a header, never in a URL. */
class JellyfinClient(
    private val http: OkHttpClient,
    private val device: DeviceIdentity,
    serverUrl: String,
    private val token: String? = null,
    private val userId: String? = null,
) {
    private val patientHttp by lazy { http.newBuilder().readTimeout(10, TimeUnit.MINUTES).build() }
    private val hastyHttp by lazy { http.newBuilder().callTimeout(4, TimeUnit.SECONDS).build() }

    val baseUrl: HttpUrl = requireNotNull(normalizeServerUrl(serverUrl)) { "Not a server address: $serverUrl" }

    val authorizationHeader: String = buildString {
        append("MediaBrowser Client=\"Stablefin\"")
        append(", Device=\"").append(headerSafe(device.name)).append('"')
        append(", DeviceId=\"").append(headerSafe(device.id)).append('"')
        append(", Version=\"").append(headerSafe(device.appVersion)).append('"')
        if (token != null) append(", Token=\"").append(token).append('"')
    }

    suspend fun serverInfo(): ServerInfo = get(url("System/Info/Public"))

    suspend fun signIn(username: String, password: String): AuthResult =
        post(url("Users/AuthenticateByName"), JellyfinJson.encodeToString(AuthRequest(username, password)))

    suspend fun quickConnectEnabled(): Boolean = get(url("QuickConnect/Enabled"))

    suspend fun quickConnectStart(): QuickConnectState = post(url("QuickConnect/Initiate"), "")

    suspend fun quickConnectState(secret: String): QuickConnectState =
        get(url("QuickConnect/Connect", "secret" to secret))

    suspend fun signInWithQuickConnect(secret: String): AuthResult =
        post(url("Users/AuthenticateWithQuickConnect"), JellyfinJson.encodeToString(QuickConnectAuth(secret)))

    suspend fun signOut() = postUnit(url("Sessions/Logout"), "")

    suspend fun items(types: List<String>, start: Int, limit: Int): ItemPage = get(
        url(
            "Items",
            "userId" to userId,
            "recursive" to "true",
            "includeItemTypes" to types.joinToString(","),
            "fields" to "SortName,Genres,DateCreated",
            "enableImageTypes" to "Primary,Backdrop",
            "sortBy" to "SortName",
            "startIndex" to "$start",
            "limit" to "$limit",
            "enableTotalRecordCount" to "true",
        ),
    )

    suspend fun item(id: String): ItemDto? = get<ItemPage>(
        url(
            "Items",
            "userId" to userId,
            "ids" to id,
            "fields" to "SortName,Genres,DateCreated,Overview,MediaSources,Chapters,Trickplay",
            "enableImageTypes" to "Primary,Backdrop",
        ),
    ).items.firstOrNull()

    suspend fun episodes(seriesId: String): List<ItemDto> = get<ItemPage>(
        url(
            "Shows/$seriesId/Episodes",
            "userId" to userId,
            "fields" to "SortName,DateCreated,Overview,MediaSources,Chapters,Trickplay",
            "enableImageTypes" to "Primary",
            "isMissing" to "false",
        ),
    ).items

    /** The episode to go on with, for each show that was watched lately on any device. */
    suspend fun nextUp(limit: Int): List<ItemDto> = get<ItemPage>(
        url(
            "Shows/NextUp",
            "userId" to userId,
            "limit" to "$limit",
            "enableImageTypes" to "Primary",
            "enableTotalRecordCount" to "false",
        ),
    ).items

    /** A poster or still, or with [backdrop] the wide picture of a movie or show. */
    fun imageUrl(itemId: String, tag: String?, widthPx: Int, backdrop: Boolean = false): String = url(
        "Items/$itemId/Images/${if (backdrop) "Backdrop" else "Primary"}",
        "maxWidth" to "$widthPx",
        "quality" to "80",
        "tag" to tag,
    ).toString()

    suspend fun updateUserData(itemId: String, update: UserDataUpdate) =
        postUnit(url("UserItems/$itemId/UserData", "userId" to userId), JellyfinJson.encodeToString(update))

    suspend fun setFavorite(itemId: String, favorite: Boolean) {
        val url = url("UserFavoriteItems/$itemId", "userId" to userId)
        if (favorite) postUnit(url, "") else executeUnit(request(url).delete().build())
    }

    /** Asks the server to convert a video to HLS and returns its playlist address. */
    suspend fun startTranscode(itemId: String, spec: TranscodeSpec, tracks: TrackChoice): Transcode {
        val path = url("Items/$itemId/PlaybackInfo", "userId" to userId)
        val info: PlaybackInfo = post(path, playbackInfoBody(itemId, spec, tracks).toString())
        val source = info.mediaSources.firstOrNull()
        val relative = source?.transcodingUrl
        val session = info.playSessionId
        if (relative == null || session == null) {
            throw TranscodeRefusedException(info.errorCode)
        }
        val resolved = requireNotNull(resolveAgainstBase(relative)) { "Bad playlist address" }
        // The server splits the total its own way (often 384 kbps for audio), so set the split we planned for.
        val playlist = resolved.newBuilder()
            .removeAllQueryParameters("ApiKey")
            .removeAllQueryParameters("api_key")
            .setQueryParameter("VideoBitrate", "${spec.videoBitrate}")
            .setQueryParameter("AudioBitrate", "${spec.audioBitrate}")
            .apply { source.frameRate?.let { keepResolution(it) } }
            .build()
        return Transcode(session, playlist)
    }

    private val MediaSource.frameRate: Double?
        get() = mediaStreams.firstOrNull { it.type == "Video" }?.referenceFrameRate?.takeIf { it in 1.0..120.0 }

    /**
     * Below about 6 Mbps the server lowers the resolution by itself, and has no switch to turn that off. Its limit
     * rises as the largest allowed frame rate falls, so this allows only one frame per second and then asks for the
     * real frame rate outright, which wins. Tested on Jellyfin 12.4. If a server ignores it, the only effect is the
     * lower resolution, and the finished download says so.
     */
    private fun HttpUrl.Builder.keepResolution(frameRate: Double) =
        setQueryParameter("MaxFramerate", "1").setQueryParameter("Framerate", "$frameRate")

    suspend fun stopTranscode(playSessionId: String) = executeUnit(
        request(url("Videos/ActiveEncodings", "deviceId" to device.id, "playSessionId" to playSessionId)).delete().build(),
    )

    fun originalFileUrl(itemId: String): HttpUrl = url("Items/$itemId/Download")

    /** The untouched file for playing, which the server sends from any position. */
    fun originalStreamUrl(itemId: String): HttpUrl = url("Videos/$itemId/stream", "static" to "true")

    /** One sheet of preview pictures. */
    fun trickplayUrl(itemId: String, width: Int, sheet: Int): HttpUrl = url("Videos/$itemId/Trickplay/$width/$sheet.jpg")

    fun subtitleUrl(itemId: String, mediaSourceId: String, index: Int): HttpUrl =
        url("Videos/$itemId/$mediaSourceId/Subtitles/$index/0/Stream.vtt")

    /** How fast the server sends data right now, in bits per second. Stops after [forMs], however little arrived. */
    suspend fun measureBitrate(forMs: Long = 2_000): Long = execute(request(url("Playback/BitrateTest", "size" to "$TEST_BYTES")).build(), hastyHttp) { response ->
        val input = response.body.byteStream()
        val buffer = ByteArray(32 * 1024)
        val start = System.nanoTime()
        var bytes = 0L
        var elapsed = 0L
        while (elapsed < forMs * 1_000_000) {
            val read = input.read(buffer)
            if (read < 0) break
            bytes += read
            elapsed = System.nanoTime() - start
        }
        bytes * 8_000_000_000 / elapsed.coerceAtLeast(1_000_000)
    }

    suspend fun text(url: HttpUrl): String = execute(request(url).build()) { it.body.string() }

    /**
     * Runs a request and hands the open response to [read] on an I/O thread. A [patient] one waits long enough for a
     * slow server to convert a piece. Giving up sooner would start the conversion over, and it would never get there.
     */
    suspend fun <T> stream(url: HttpUrl, headers: Map<String, String> = emptyMap(), patient: Boolean = false, read: (Response) -> T): T {
        val request = request(url).apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        return execute(request, if (patient) patientHttp else http, read)
    }

    private fun url(path: String, vararg query: Pair<String, String?>): HttpUrl =
        baseUrl.newBuilder().addPathSegments(path).apply {
            query.forEach { (name, value) -> if (value != null) addQueryParameter(name, value) }
        }.build()

    /** The server returns root-relative paths that leave out a reverse proxy's base path. */
    private fun resolveAgainstBase(relative: String): HttpUrl? {
        relative.toHttpUrlOrNull()?.let { return it }
        val base = baseUrl.toString().trimEnd('/')
        val basePath = baseUrl.encodedPath.trimEnd('/')
        val path = if (basePath.isNotEmpty() && relative.startsWith("$basePath/")) relative.removePrefix(basePath) else relative
        return "$base/${path.trimStart('/')}".toHttpUrlOrNull()
    }

    private fun request(url: HttpUrl): Request.Builder {
        // Never hand the token to another host.
        require(url.host == baseUrl.host && url.port == baseUrl.port) { "Unexpected host ${url.host}" }
        return Request.Builder().url(url).header("Authorization", authorizationHeader)
    }

    private suspend inline fun <reified T> get(url: HttpUrl): T = execute(request(url).build(), read = ::decode)

    private suspend inline fun <reified T> post(url: HttpUrl, body: String): T =
        execute(request(url).post(json(body)).build(), read = ::decode)

    private suspend fun postUnit(url: HttpUrl, body: String) = executeUnit(request(url).post(json(body)).build())

    private suspend fun executeUnit(request: Request) = execute(request) { }

    @OptIn(ExperimentalSerializationApi::class)
    private inline fun <reified T> decode(response: Response): T = try {
        response.body.byteStream().use { JellyfinJson.decodeFromStream<T>(it) }
    } catch (e: SerializationException) {
        // The sign-in page of a public Wi-Fi network, for example, answers every request.
        throw IOException("Not an answer from Jellyfin", e)
    }

    private fun json(body: String): RequestBody = body.toRequestBody(JSON_TYPE)

    private suspend fun <T> execute(request: Request, http: OkHttpClient = this.http, read: (Response) -> T): T = withContext(Dispatchers.IO) {
        http.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw HttpException(response.code, request.url.encodedPath)
            read(response)
        }
    }

    companion object {
        private val JSON_TYPE = "application/json".toMediaType()

        /** Accepts what people type, such as `jellyfin.local:8096`. */
        fun normalizeServerUrl(input: String): HttpUrl? {
            val trimmed = input.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
            return "$withScheme/".toHttpUrlOrNull()
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            // The first piece of a conversion can take a while on a slow server.
            .readTimeout(90, TimeUnit.SECONDS)
            .build()

        private fun headerSafe(value: String) = value.filter { it.code in 0x20..0x7e && it != '"' && it != '\\' }

        internal fun playbackInfoBody(itemId: String, spec: TranscodeSpec, tracks: TrackChoice): JsonElement {
            val total = spec.totalBitrate
            return buildJsonObject {
                put("MediaSourceId", itemId)
                put("MaxStreamingBitrate", total)
                tracks.audioIndex?.let { put("AudioStreamIndex", it) }
                // Text subtitles are fetched separately, so the server must not burn any in.
                put("SubtitleStreamIndex", -1)
                put("EnableDirectPlay", false)
                put("EnableDirectStream", false)
                put("EnableTranscoding", true)
                put("AllowVideoStreamCopy", false)
                put("AllowAudioStreamCopy", false)
                putJsonObject("DeviceProfile") {
                    put("MaxStreamingBitrate", total)
                    put("DirectPlayProfiles", JsonArray(emptyList()))
                    put("SubtitleProfiles", buildJsonArray { })
                    putJsonArray("TranscodingProfiles") {
                        add(
                            buildJsonObject {
                                put("Type", "Video")
                                // The server only matches the "Streaming" context here, even for downloads.
                                put("Context", "Streaming")
                                put("Protocol", "hls")
                                put("Container", "ts")
                                put("VideoCodec", "h264")
                                put("AudioCodec", "aac")
                                put("MaxAudioChannels", "2")
                                put("MinSegments", 1)
                                put("SegmentLength", SEGMENT_SECONDS)
                            },
                        )
                    }
                    putJsonArray("CodecProfiles") {
                        add(
                            buildJsonObject {
                                put("Type", "Video")
                                put("Codec", "h264")
                                putJsonArray("Conditions") {
                                    add(condition("LessThanEqual", "Width", "${spec.resolution.maxWidth}"))
                                    add(condition("LessThanEqual", "Height", "${spec.resolution.height}"))
                                    add(condition("EqualsAny", "VideoProfile", "high|main|baseline"))
                                    add(condition("LessThanEqual", "VideoLevel", "41"))
                                    add(condition("LessThanEqual", "VideoBitDepth", "8"))
                                }
                            },
                        )
                    }
                }
            }
        }

        private const val SEGMENT_SECONDS = 10
        private const val TEST_BYTES = 4_000_000

        private fun condition(kind: String, property: String, value: String): JsonObject = JsonObject(
            mapOf(
                "Condition" to JsonPrimitive(kind),
                "Property" to JsonPrimitive(property),
                "Value" to JsonPrimitive(value),
                "IsRequired" to JsonPrimitive(false),
            ),
        )
    }
}

class TranscodeRefusedException(code: String?) : IOException("The server will not convert this video (${code ?: "no reason given"})")

/** Cancels the call when the coroutine is cancelled, so pausing takes effect at once. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { _, value, _ -> value.close() }
            }
        },
    )
}
