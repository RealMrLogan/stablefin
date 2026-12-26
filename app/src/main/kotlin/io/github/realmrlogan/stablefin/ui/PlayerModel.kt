package io.github.realmrlogan.stablefin.ui

import android.content.Context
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
import io.github.realmrlogan.stablefin.core.Quality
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
import io.github.realmrlogan.stablefin.download.defaultAudio
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

data class TrackOption(val label: String, val selected: Boolean, val choose: () -> Unit)

data class PlayerState(
    val title: String = "",
    val source: String = "",
    val local: Boolean = true,
    val playing: Boolean = false,
    val buffering: Boolean = true,
    val durationMs: Long = 0,
    val audio: List<TrackOption> = emptyList(),
    val subtitles: List<TrackOption> = emptyList(),
    val speed: Float = 1f,
    val error: String? = null,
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
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = publish()

            override fun onPlayerError(error: PlaybackException) {
                if (_state.value.local) playConverted() else fail("Streaming stopped. Check the network connection.")
            }

            // Without this, a video with an unknown format would play as sound over a black screen, or in silence.
            override fun onTracksChanged(tracks: Tracks) {
                val missing = listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO).any { tracks.containsType(it) && !tracks.isTypeSupported(it) }
                if (missing && _state.value.local) playConverted()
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

    private suspend fun open() {
        val item = library.get(id) ?: return fail("This video is not in the library.")
        val download = downloads.finished(id)
        runtimeTicks = item.runtimeTicks
        val media = if (download != null) localMedia(download) else stream(item)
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
            player.setMediaItem(stream(item) ?: return@launch, position)
            player.prepare()
        }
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

    private suspend fun stream(item: ItemEntity): MediaItem? {
        val client = connection.client.value ?: return null
        return try {
            val spec = Quality.forBitrate(STREAM_BITRATE, DeviceDecoders.limits(item).largest)
            val audio = item.defaultAudio(settings.settings.value.audioLanguage)?.index
            val started = client.startTranscode(item.id, spec, TrackChoice(audio))
            streamSession = started.playSessionId
            MediaItem.Builder().setUri(started.playlistUrl.toString()).setMimeType(MimeTypes.APPLICATION_M3U8).build()
        } catch (e: IOException) {
            fail("Cannot start streaming. Check the network connection.")
            null
        }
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
                if (found.isEmpty()) found else listOf(TrackOption("Off", found.none { it.selected }) { showSubtitles(null) }) + found
            },
            speed = player.playbackParameters.speed,
        )
    }

    private fun options(type: Int): List<TrackOption> = player.currentTracks.groups
        .filter { it.type == type && it.isSupported }
        .mapIndexed { index, group ->
            val format = group.getTrackFormat(0)
            val label = format.label ?: languageName(format.language) ?: "Track ${index + 1}"
            TrackOption(label, group.isSelected) { if (type == C.TRACK_TYPE_TEXT) showSubtitles(group) else use(group) }
        }

    private fun use(group: Tracks.Group) {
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
                library.sendProgress()
            }
        }
    }

    private companion object {
        const val SAVE_EVERY_MS = 10_000L
        const val STREAM_BITRATE = 4_000_000
        const val STREAMING = "Streaming from your server"
    }
}
