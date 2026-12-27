package io.github.realmrlogan.stablefin.ui

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import io.github.realmrlogan.stablefin.core.Downloader
import io.github.realmrlogan.stablefin.core.TICKS_PER_MS
import io.github.realmrlogan.stablefin.core.TrackChoice
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.PlayerKind
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.StreamQuality
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.closestTo
import io.github.realmrlogan.stablefin.download.defaultAudio
import io.github.realmrlogan.stablefin.download.streamQualities
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** One entry in a menu of the player: a sound track, a subtitle or a quality. */
data class PlayerOption(val label: String, val selected: Boolean, val choose: () -> Unit)

data class PlayerState(
    val title: String = "",
    val source: String = "",
    val local: Boolean = true,
    val playing: Boolean = false,
    val buffering: Boolean = true,
    val durationMs: Long = 0,
    val audio: List<PlayerOption> = emptyList(),
    val subtitles: List<PlayerOption> = emptyList(),
    /** Empty while a file on this device plays. */
    val qualities: List<PlayerOption> = emptyList(),
    val speed: Float = 1f,
    val error: String? = null,
    /** Something that went wrong without stopping the video. */
    val notice: String? = null,
    val ended: Boolean = false,
)

/** Plays the copy on the tablet if there is one, and streams otherwise. */
@OptIn(UnstableApi::class)
class PlayerModel(
    private val id: String,
    context: Context,
    http: OkHttpClient,
    private val library: Library,
    private val downloads: Downloads,
    private val connection: Connection,
    private val settings: SettingsStore,
    private val appScope: CoroutineScope,
) : ViewModel() {
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state
    private var streamSession: String? = null
    private var runtimeTicks = 0L
    private var qualities = emptyList<StreamQuality>()
    private var quality: StreamQuality? = null
    private var changing: Job? = null

    /** The sound track chosen while the original file streamed, by its number on the server. */
    private var audioIndex: Int? = null

    /** Which player screen the person chose. */
    val kind: PlayerKind get() = settings.settings.value.player

    val gestures: Boolean get() = settings.settings.value.gestures

    val player: ExoPlayer = run {
        val network = OkHttpDataSource.Factory(http)
            .setDefaultRequestProperties(connection.client.value?.let { mapOf("Authorization" to it.authorizationHeader) }.orEmpty())
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, network)))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
            .apply { trackSelectionParameters = trackSelectionParameters.buildUpon().setPreferredAudioLanguage(settings.settings.value.audioLanguage).build() }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = publish()

            override fun onPlayerError(error: PlaybackException) {
                val network = error.errorCode / 1000 == PlaybackException.ERROR_CODE_IO_UNSPECIFIED / 1000
                if (isUnconverted && (_state.value.local || !network)) playConverted() else fail("Streaming stopped. Check the network connection.")
            }

            // Without this, a video with an unknown format would play as sound over a black screen, or in silence.
            override fun onTracksChanged(tracks: Tracks) {
                val missing = listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO).any { tracks.containsType(it) && !tracks.isTypeSupported(it) }
                if (missing && isUnconverted) playConverted()
            }
        })
        viewModelScope.launch { open() }
        viewModelScope.launch {
            while (isActive) {
                delay(SAVE_EVERY_MS)
                if (player.isPlaying) save()
            }
        }
    }

    /** Whether the player got a file as it is, which may hold something this device cannot play. */
    private val isUnconverted: Boolean get() = _state.value.local || quality?.spec == null

    private suspend fun open() {
        val item = library.get(id) ?: return fail("This video is not in the library.")
        val download = downloads.finished(id)
        runtimeTicks = item.runtimeTicks
        val media = if (download != null) localMedia(download) else firstStream(item)
        _state.value = _state.value.copy(
            title = item.fullTitle,
            local = download != null,
            source = download?.let { "Playing from ${Format.place(it)}, ${it.qualityLabel}" } ?: STREAMING,
        )
        if (media == null) return
        player.setMediaItem(media, item.positionTicks / TICKS_PER_MS)
        player.playWhenReady = true
        player.prepare()
    }

    /** Replaces a file this device cannot play with a converted stream, from the same position. */
    private fun playConverted() {
        val position = player.currentPosition
        player.stop()
        _state.value = _state.value.copy(local = false, source = STREAMING, buffering = true)
        viewModelScope.launch {
            val item = library.get(id)
            if (item == null || !connection.online.value) {
                return@launch fail("This $thisDevice cannot play this file. Connect to your server to stream a converted copy.")
            }
            qualities = item.streamQualities().filter { it.spec != null }
            val media = tryStream(item, qualities.closestTo(settings.settings.value.streamBitrate ?: Int.MAX_VALUE))
            if (media == null) return@launch fail(CANNOT_START)
            player.setMediaItem(media, position)
            player.prepare()
        }
    }

    /** Goes on from the same position in another quality. The old stream plays until the new one is there. */
    private fun change(to: StreamQuality) {
        if (to == quality && _state.value.error == null) return
        changing?.cancel()
        changing = viewModelScope.launch {
            val old = streamSession
            val item = library.get(id) ?: return@launch
            val media = tryStream(item, to)
            if (media == null) {
                _state.value = _state.value.copy(notice = "Cannot change the quality. Check the network connection.")
                return@launch
            }
            settings.update { it.copy(streamBitrate = to.bitrate) }
            _state.value = _state.value.copy(error = null, buffering = true)
            player.setMediaItem(media, player.currentPosition)
            player.prepare()
            // The server would go on converting for nobody.
            if (old != null) connection.attempt { connection.client.value?.stopTranscode(old) }
        }
    }

    fun forgetNotice() {
        _state.value = _state.value.copy(notice = null)
    }

    private fun localMedia(download: DownloadEntity): MediaItem? {
        val file = download.mediaFile?.let(::File)?.takeIf { it.isFile }
        if (file == null) {
            fail(if (download.onCard) "File not found. Insert the microSD card." else "File not found. Download it again.")
            return null
        }
        val subtitles = download.subtitleFile?.let { path ->
            MediaItem.SubtitleConfiguration.Builder(File(path).toUri())
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLabel(download.subtitleLabel)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }
        return MediaItem.Builder().setUri(file.toUri())
            .setMimeType(if (file.name == Downloader.PLAYLIST) MimeTypes.APPLICATION_M3U8 else null)
            .setSubtitleConfigurations(listOfNotNull(subtitles))
            .build()
    }

    private fun ItemEntity.streamQualities() = streamQualities(DeviceDecoders, settings.settings.value.audioLanguage)

    private suspend fun firstStream(known: ItemEntity): MediaItem? {
        // The page of a video loads its details, but a video can also start from another page.
        if (known.sourceCodec == null) connection.attempt { library.refreshItem(id) }
        val item = library.get(id) ?: known
        qualities = item.streamQualities()
        val media = tryStream(item, qualities.closestTo(settings.settings.value.streamBitrate))
        if (media == null) fail(CANNOT_START)
        return media
    }

    /** Asks the server for a stream. Returns null, and changes nothing, if that fails. */
    private suspend fun tryStream(item: ItemEntity, wanted: StreamQuality): MediaItem? {
        val client = connection.client.value ?: return null
        val media = if (wanted.spec == null) {
            streamSession = null
            MediaItem.Builder().setUri(client.originalStreamUrl(item.id).toString()).build()
        } else {
            val audio = audioIndex ?: item.defaultAudio(settings.settings.value.audioLanguage)?.index
            val started = try {
                client.startTranscode(item.id, wanted.spec, TrackChoice(audio))
            } catch (e: IOException) {
                Log.i("PlayerModel", "No stream: $e")
                return null
            }
            streamSession = started.playSessionId
            MediaItem.Builder().setUri(started.playlistUrl.toString()).setMimeType(MimeTypes.APPLICATION_M3U8).build()
        }
        quality = wanted
        return media
    }

    private fun fail(message: String) {
        _state.value = _state.value.copy(error = message, buffering = false)
    }

    private fun publish() {
        _state.value = _state.value.copy(
            playing = player.isPlaying,
            buffering = player.playbackState == Player.STATE_BUFFERING,
            ended = player.playbackState == Player.STATE_ENDED,
            durationMs = player.duration.takeIf { it > 0 } ?: 0,
            audio = options(C.TRACK_TYPE_AUDIO),
            subtitles = options(C.TRACK_TYPE_TEXT).let { found ->
                if (found.isEmpty()) found else listOf(PlayerOption("Off", found.none { it.selected }) { showSubtitles(null) }) + found
            },
            qualities = if (_state.value.local) emptyList() else qualities.map { PlayerOption(it.label, it == quality) { change(it) } },
            speed = player.playbackParameters.speed,
        )
    }

    private fun options(type: Int): List<PlayerOption> = player.currentTracks.groups
        .filter { it.type == type && it.isSupported }
        .mapIndexed { index, group ->
            val format = group.getTrackFormat(0)
            val label = format.label ?: languageName(format.language) ?: "Track ${index + 1}"
            PlayerOption(label, group.isSelected) { if (type == C.TRACK_TYPE_TEXT) showSubtitles(group) else use(group, index) }
        }

    private fun use(group: Tracks.Group, number: Int) {
        val streamsOriginal = !_state.value.local && quality?.spec == null
        if (streamsOriginal) viewModelScope.launch { audioIndex = library.get(id)?.audioTracks?.getOrNull(number)?.index }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build()
    }

    private fun showSubtitles(group: Tracks.Group?) {
        val builder = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, group == null)
        if (group != null) builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
        player.trackSelectionParameters = builder.build()
    }

    fun save() {
        if (player.playbackState == Player.STATE_IDLE) return
        val position = if (player.playbackState == Player.STATE_ENDED) runtimeTicks else player.currentPosition * TICKS_PER_MS
        if (position <= 0) return
        appScope.launch { library.recordProgress(id, position, runtimeTicks) }
    }

    override fun onCleared() {
        val position = if (player.playbackState == Player.STATE_ENDED) runtimeTicks else player.currentPosition * TICKS_PER_MS
        val session = streamSession
        player.release()
        appScope.launch {
            if (position > 0) library.recordProgress(id, position, runtimeTicks)
            connection.attempt {
                if (session != null) connection.client.value?.stopTranscode(session)
                library.sendChanges()
            }
        }
    }

    private companion object {
        const val SAVE_EVERY_MS = 10_000L
        const val CANNOT_START = "Cannot start streaming. Check the network connection."
        const val STREAMING = "Streaming from your server"
    }
}
