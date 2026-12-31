package io.github.realmrlogan.stablefin.ui

import android.content.Context
import android.os.Handler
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
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import io.github.realmrlogan.stablefin.core.Downloader
import io.github.realmrlogan.stablefin.core.TICKS_PER_MS
import io.github.realmrlogan.stablefin.data.Chapter
import io.github.realmrlogan.stablefin.data.Connection
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.Library
import io.github.realmrlogan.stablefin.data.PreviewPictures
import io.github.realmrlogan.stablefin.data.Settings
import io.github.realmrlogan.stablefin.data.SettingsStore
import io.github.realmrlogan.stablefin.data.Track
import io.github.realmrlogan.stablefin.data.Trickplay
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.Downloads
import io.github.realmrlogan.stablefin.download.audioTracks
import io.github.realmrlogan.stablefin.download.defaultAudio
import io.github.realmrlogan.stablefin.stream.AutoTrackSelection
import io.github.realmrlogan.stablefin.stream.ConnectionSpeed
import io.github.realmrlogan.stablefin.stream.KeptPieces
import io.github.realmrlogan.stablefin.stream.LoadTimes
import io.github.realmrlogan.stablefin.stream.PatientLoads
import io.github.realmrlogan.stablefin.stream.PausableLoading
import io.github.realmrlogan.stablefin.stream.SlowStream
import io.github.realmrlogan.stablefin.stream.Stream
import io.github.realmrlogan.stablefin.stream.StreamQuality
import io.github.realmrlogan.stablefin.stream.Streams
import io.github.realmrlogan.stablefin.stream.closestTo
import io.github.realmrlogan.stablefin.stream.forAutomatic
import io.github.realmrlogan.stablefin.stream.streamQualities
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/** One entry in a menu of the player: a sound track, a subtitle or a quality. */
data class PlayerOption(val label: String, val selected: Boolean, val choose: () -> Unit)

data class PlayerState(
    val title: String = "",
    val local: Boolean = true,
    val playing: Boolean = false,
    val buffering: Boolean = true,
    /** The connection went away. Playback goes on by itself once it is back. */
    val reconnecting: Boolean = false,
    val durationMs: Long = 0,
    val chapters: List<Chapter> = emptyList(),
    val previews: PreviewSource? = null,
    val audio: List<PlayerOption> = emptyList(),
    val subtitles: List<PlayerOption> = emptyList(),
    /** Empty while a file on this device plays. */
    val qualities: List<PlayerOption> = emptyList(),
    val speed: Float = 1f,
    val error: String? = null,
    /** Whether it makes sense to try again after the [error]. */
    val canRetry: Boolean = false,
    /** Something that went wrong without stopping the video. */
    val notice: String? = null,
    val ended: Boolean = false,
    /** The page of what is playing, once that is known. */
    val page: Destination? = null,
)

/** The episode after the one that is playing. */
data class UpNext(val id: String, val title: String, val detail: String, val stillTag: String?, val isHere: Boolean)

/** The episode right after [id], also when it was watched before. Null if there is none, or if it needs a server that is away. */
internal fun upNext(id: String, all: List<ItemEntity>, here: Set<String>, online: Boolean): UpNext? {
    val current = all.firstOrNull { it.id == id } ?: return null
    // Specials are season 0, and belong to no order.
    if ((current.season ?: 0) == 0 && all.any { (it.season ?: 0) > 0 }) return null
    val next = all.getOrNull(all.indexOf(current) + 1)?.takeIf { online || it.id in here } ?: return null
    return UpNext(next.id, next.name, "S${next.season ?: 0} E${next.episode ?: 0}, ${Format.duration(next.runtimeTicks)}", next.imageTag, next.id in here)
}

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

    val gestures: Boolean get() = settings.settings.value.gestures

    private val streams = Streams { connection.client.value }

    /** Null while a file on this device plays. The player also reads it from its own thread. */
    @Volatile
    private var stream: Stream? = null
    private var item: ItemEntity? = null
    private var download: DownloadEntity? = null
    private var qualities = emptyList<StreamQuality>()

    /** The sound track chosen for a converted stream, which holds only one. */
    private var audio: Track? = null

    /** Whether automatic quality has left the original file because it loaded too slowly. */
    private var leftOriginal = false
    private val slowStream = SlowStream()
    private var changing: Job? = null
    private var reconnects = 0

    private val speed = ConnectionSpeed()
    private val kept = KeptPieces(
        DefaultDataSource.Factory(
            context,
            OkHttpDataSource.Factory(http)
                .setDefaultRequestProperties(connection.client.value?.let { mapOf("Authorization" to it.authorizationHeader) }.orEmpty()),
        ).setTransferListener(speed),
    )
    private val sources = DefaultMediaSourceFactory(kept).setLoadErrorHandlingPolicy(PatientLoads())

    private val loading = PausableLoading()
    private val screen = CompletableDeferred<Unit>()

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(sources)
        .setTrackSelector(DefaultTrackSelector(context, AutoTrackSelection.Factory { stream?.auto }))
        .setLoadControl(loading)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        .setHandleAudioBecomingNoisy(true)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(30_000)
        .build()
        .apply {
            val rules = settings.settings.value
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(rules.audioLanguage)
                .setPreferredTextLanguage(rules.subtitleLanguage)
                // The list of qualities already leaves out what this device cannot show.
                .clearViewportSizeConstraints()
                .build()
        }

    /** Only shows go on by themselves. */
    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    val next: StateFlow<UpNext?> = library.observe(id).map { it?.seriesId }.distinctUntilChanged().flatMapLatest { show ->
        if (show == null) return@flatMapLatest flowOf(null)
        combine(library.episodes(show), downloads.marks(), connection.online) { episodes, marks, online ->
            upNext(id, episodes, marks.filter { it.state == DownloadState.Done }.mapTo(HashSet()) { it.itemId }, online)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        player.addListener(Events())
        player.addAnalyticsListener(Loads())
        viewModelScope.launch { open() }
        viewModelScope.launch { followDetails() }
        viewModelScope.launch {
            while (isActive) {
                delay(1_000)
                watchOriginal()
            }
        }
        viewModelScope.launch {
            while (isActive) {
                delay(SAVE_EVERY_MS)
                if (player.isPlaying) save()
            }
        }
    }

    // region Starting

    private suspend fun open() {
        val item = library.get(id) ?: return fail("This video is not in the library.")
        this.item = item
        download = downloads.finished(id)
        _state.update { it.copy(title = item.fullTitle, local = download != null, page = item.seriesId?.let(Destination::Show) ?: Destination.Movie(id)) }
        player.playWhenReady = true
        withTimeoutOrNull(SCREEN_MS) { screen.await() }
        val start = item.positionTicks / TICKS_PER_MS
        val saved = download
        if (saved == null) startStream(start) else localMedia(saved)?.let { play(null, it, start) }
    }

    /**
     * The place for the video is there, and a phone has turned. The turn replaces the surface, and a decoder that has
     * just started may not survive that well: the one of the Android 15 emulator then shows a black picture every 16.
     */
    fun screenReady() {
        screen.complete(Unit)
    }

    /** Chapters and preview pictures may arrive from the server after playback starts. */
    private suspend fun followDetails() {
        viewModelScope.launch {
            connection.attempt {
                library.refreshItem(id)
                // Playback can start on Home, before the page of the show has loaded the other episodes.
                library.get(id)?.seriesId?.let { library.refreshEpisodes(it) }
            }
        }
        library.observe(id).filterNotNull().map { it.chapters to it.trickplay }.distinctUntilChanged().collect { (chapters, trickplay) ->
            val folder = downloads.finished(id)?.folder?.let(::File)
            val previews = trickplay?.let { PreviewSource(it, PreviewPictures(id, it, folder) { connection.client.value }) }
            _state.update { it.copy(chapters = chapters, previews = previews) }
        }
    }

    private suspend fun startStream(positionMs: Long) {
        try {
            val stream = openStream(settings.settings.value)
            play(stream, stream.media, positionMs)
        } catch (e: IOException) {
            Log.i(TAG, "No stream: $e")
            reconnect(positionMs)
        }
    }

    /** [withOriginal] is off once this device has failed to play that file. */
    private suspend fun knowQualities(withOriginal: Boolean = true): ItemEntity {
        val known = item
        // The page of a video loads its details, but a video can also start from another page.
        if (known?.sourceCodec == null) connection.attempt { library.refreshItem(id) }
        val item = library.get(id) ?: known ?: throw IOException("The video is gone")
        this.item = item
        if (qualities.isEmpty()) qualities = item.streamQualities(DeviceDecoders, settings.settings.value.audioLanguage)
        if (!withOriginal) qualities = qualities.filter { it.spec != null }
        return item
    }

    private suspend fun openStream(rules: Settings): Stream {
        val item = knowQualities()
        if (!rules.autoQuality) {
            val quality = qualities.closestTo(rules.streamBitrate)
            return if (quality.spec == null) streams.original(item, quality) else convert(item, listOf(quality), 0)
        }
        val speed = streams.measure()
        val original = qualities.firstOrNull { it.spec == null }
        val needed = (item.sourceBitrate ?: Long.MAX_VALUE) / SAFE_SHARE
        if (original != null && !leftOriginal && speed >= needed) return streams.original(item, original)
        return convert(item, qualities.forAutomatic(), if (speed > 0) (speed * SAFE_SHARE).toInt() else UNKNOWN_START)
    }

    private suspend fun convert(item: ItemEntity, qualities: List<StreamQuality>, startBitrate: Int) =
        streams.converted(item, qualities, startBitrate, audio ?: item.defaultAudio(settings.settings.value.audioLanguage))

    private fun play(next: Stream?, media: MediaItem, positionMs: Long) {
        val old = stream
        stream = next
        slowStream.jumped()
        val source = sources.createMediaSource(media)
        // On the player's own thread, so that the time of a piece counts before the next one is chosen.
        next?.auto?.let { source.addEventListener(Handler(player.playbackLooper), LoadTimes(next, it, ::stop)) }
        player.setWakeMode(if (next == null) C.WAKE_MODE_NONE else C.WAKE_MODE_NETWORK)
        _state.update { it.copy(local = next == null, error = null, buffering = true) }
        player.setMediaSource(source, positionMs)
        player.prepare()
        if (old != null) stop(old.sessions)
    }

    /** The server would go on converting for nobody. */
    private fun stop(sessions: List<String>) {
        if (sessions.isNotEmpty()) appScope.launch { connection.attempt { streams.stop(sessions) } }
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

    // endregion

    // region Changing the stream

    /**
     * Goes on from the same position in another stream. The old one plays until enough of the new one is here. A
     * change that nobody asked for happens [quietly], and as late as possible.
     */
    private fun change(quietly: Boolean = false, then: () -> Unit = {}, open: suspend () -> Stream) {
        changing?.cancel()
        changing = viewModelScope.launch {
            var next: Stream? = null
            try {
                next = open()
                loading.paused = quietly
                kept.pieces = withTimeoutOrNull(PREPARE_MS) { prepare(next, if (quietly) player.bufferedPosition else player.currentPosition + 3_000) }.orEmpty()
                play(next, next.media, player.currentPosition)
                then()
            } catch (e: IOException) {
                Log.i(TAG, "No other stream: $e")
                if (player.playerError != null) return@launch reconnect(player.currentPosition)
                if (!quietly) _state.update { it.copy(notice = "Cannot change this now. Check the network connection.") }
            } finally {
                loading.paused = false
                if (next != null && stream !== next) stop(next.sessions)
            }
        }
    }

    /** Loads the piece of [next] at [fromMs], and waits until playback gets there. */
    private suspend fun prepare(next: Stream, fromMs: Long): Map<String, ByteArray> {
        val found = mutableMapOf<String, ByteArray>()
        for (piece in streams.pieces(next).filter { it.endMs > fromMs }) {
            // Playback may have passed the piece while it loaded. Then the next one is needed too.
            if (piece.endMs < player.currentPosition + 2_000) continue
            found[piece.url.toString()] = streams.load(piece)
            while (player.isPlaying && player.currentPosition < piece.startMs) delay(50)
            if (!player.isPlaying || player.currentPosition < piece.endMs - 2_000) break
        }
        return found
    }

    private fun choose(quality: StreamQuality?) {
        val rules = settings.settings.value.copy(autoQuality = quality == null, streamBitrate = quality?.bitrate)
        if (quality == null) leftOriginal = false
        change(then = { settings.update { it.copy(autoQuality = rules.autoQuality, streamBitrate = rules.streamBitrate) } }) { openStream(rules) }
    }

    private fun choose(track: Track) {
        audio = track
        val playing = stream ?: return
        change { convert(knowQualities(), playing.qualities, playing.quality.bitrate ?: UNKNOWN_START) }
    }

    /** Replaces a file this device cannot play with a converted stream, from the same position. */
    private fun playConverted() {
        val position = player.currentPosition
        player.stop()
        _state.update { it.copy(local = false, buffering = true) }
        viewModelScope.launch {
            try {
                knowQualities(withOriginal = false)
                if (connection.online.value) startStream(position) else fail("This $thisDevice cannot play this file. Connect to your server to stream a converted copy.")
            } catch (e: IOException) {
                fail(CANNOT_START, canRetry = true)
            }
        }
    }

    /** Automatic quality can only choose among conversions, so it leaves the original file when that is too slow. */
    private fun watchOriginal() {
        val playing = stream?.takeIf { it.isOriginal } ?: return
        val isSlow = slowStream.isTooSlow(
            bufferedMs = player.totalBufferedDuration,
            playing = player.isPlaying,
            stalled = player.playbackState == Player.STATE_BUFFERING && player.playWhenReady,
            complete = player.bufferedPosition >= player.duration - 1_000,
        )
        if (!isSlow || !settings.settings.value.autoQuality || changing?.isActive == true) return
        slowStream.jumped()
        change(quietly = true, then = { leftOriginal = true }) {
            val limit = minOf(speed.bitsPerSecond, playing.quality.bitrate?.toLong() ?: Long.MAX_VALUE)
            // Starts small, because its first piece has to be here before the old stream runs out.
            convert(knowQualities(), qualities.forAutomatic(), (limit * SMALL_SHARE).toInt())
        }
    }

    // endregion

    // region Reconnecting

    /** Opens the stream again, with longer and longer waits. Short gaps never get here, because loads repeat by themselves. */
    private fun reconnect(positionMs: Long) {
        val wait = RECONNECT_WAITS.getOrNull(reconnects++) ?: return fail(STOPPED, canRetry = true)
        _state.update { it.copy(reconnecting = true, buffering = true, error = null) }
        changing?.cancel()
        changing = viewModelScope.launch {
            delay(wait)
            startStream(positionMs)
        }
    }

    fun retry() {
        reconnects = 0
        reconnect(player.currentPosition.takeIf { it > 0 } ?: ((item?.positionTicks ?: 0) / TICKS_PER_MS))
    }

    // endregion

    fun forgetNotice() = _state.update { it.copy(notice = null) }

    private fun fail(message: String, canRetry: Boolean = false) =
        _state.update { it.copy(error = message, canRetry = canRetry, buffering = false, reconnecting = false) }

    private inner class Events : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish()

        override fun onPlayerError(error: PlaybackException) {
            val isNetwork = error.errorCode / 1000 == PlaybackException.ERROR_CODE_IO_UNSPECIFIED / 1000
            when {
                // The old stream ran out while the next one was on its way.
                loading.paused -> Unit
                _state.value.local || (stream?.isOriginal == true && !isNetwork) -> playConverted()
                isNetwork -> reconnect(player.currentPosition)
                else -> fail(STOPPED, canRetry = true)
            }
        }

        // Without this, a video with an unknown format would play as sound over a black screen, or in silence.
        override fun onTracksChanged(tracks: Tracks) {
            val missing = listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO).any { tracks.containsType(it) && !tracks.isTypeSupported(it) }
            if (missing && (_state.value.local || stream?.isOriginal == true)) playConverted()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) reconnects = 0
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) slowStream.jumped()
        }
    }

    /** Notices when the connection goes away and comes back, while the player keeps trying. */
    private inner class Loads : AnalyticsListener {
        override fun onLoadError(time: AnalyticsListener.EventTime, load: LoadEventInfo, data: MediaLoadData, error: IOException, wasCanceled: Boolean) {
            if (stream != null && !wasCanceled) _state.update { it.copy(reconnecting = true) }
        }

        override fun onLoadCompleted(time: AnalyticsListener.EventTime, load: LoadEventInfo, data: MediaLoadData) {
            if (_state.value.reconnecting) _state.update { it.copy(reconnecting = false) }
        }
    }

    private fun publish() = _state.update {
        it.copy(
            playing = player.isPlaying,
            buffering = it.error == null && (player.playbackState == Player.STATE_BUFFERING || (it.reconnecting && player.playbackState == Player.STATE_IDLE)),
            ended = player.playbackState == Player.STATE_ENDED,
            durationMs = player.duration.takeIf { duration -> duration > 0 } ?: it.durationMs,
            audio = audioOptions(),
            subtitles = trackOptions(C.TRACK_TYPE_TEXT).let { found ->
                if (found.isEmpty()) found else listOf(PlayerOption("Off", found.none { it.selected }) { showSubtitles(null) }) + found
            },
            qualities = if (stream == null) emptyList() else qualityOptions(),
            speed = player.playbackParameters.speed,
        )
    }

    private fun qualityOptions(): List<PlayerOption> {
        val auto = settings.settings.value.autoQuality
        val playing = stream?.quality
        return listOf(PlayerOption("Automatic", auto) { choose(null as StreamQuality?) }) +
            qualities.map { PlayerOption(it.label, !auto && it == playing) { choose(it) } }
    }

    private fun audioOptions(): List<PlayerOption> {
        val playing = stream
        if (playing == null || playing.isOriginal) return trackOptions(C.TRACK_TYPE_AUDIO)
        val item = item ?: return emptyList()
        val current = audio ?: item.defaultAudio(settings.settings.value.audioLanguage)
        return item.audioTracks.map { PlayerOption(it.label, it == current) { choose(it) } }
    }

    private fun trackOptions(type: Int): List<PlayerOption> = player.currentTracks.groups
        .filter { it.type == type && it.isSupported && !it.isEmptyCaptions() }
        .mapIndexed { index, group ->
            val format = group.getTrackFormat(0)
            val label = format.label ?: languageName(format.language) ?: "Track ${index + 1}"
            PlayerOption(label, group.isSelected) { if (type == C.TRACK_TYPE_TEXT) showSubtitles(group) else use(group, index) }
        }

    /** ExoPlayer reports captions for every converted video, in case there are some. A conversion never has any. */
    private fun Tracks.Group.isEmptyCaptions(): Boolean {
        val isOriginal = stream?.isOriginal ?: (download?.mediaFile?.endsWith(Downloader.PLAYLIST) != true)
        val format = getTrackFormat(0)
        return !isOriginal && MimeTypes.APPLICATION_CEA608 in listOf(format.sampleMimeType, format.codecs)
    }

    private fun use(group: Tracks.Group, number: Int) {
        if (stream?.isOriginal == true) audio = item?.audioTracks?.getOrNull(number)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0)).build()
    }

    private fun showSubtitles(group: Tracks.Group?) {
        val builder = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, group == null)
        // The language stays chosen when the quality changes.
        if (group != null) builder.setPreferredTextLanguage(group.getTrackFormat(0).language).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
        player.trackSelectionParameters = builder.build()
    }

    fun details(): PlayerDetails = playerDetails(player, item, download, stream, leftOriginal, speed.bitsPerSecond)

    fun save() {
        if (player.playbackState == Player.STATE_IDLE) return
        val position = currentTicks()
        if (position <= 0) return
        appScope.launch { library.recordProgress(id, position, runtimeTicks) }
    }

    private val runtimeTicks: Long get() = item?.runtimeTicks ?: 0

    private fun currentTicks() = if (player.playbackState == Player.STATE_ENDED) runtimeTicks else player.currentPosition * TICKS_PER_MS

    override fun onCleared() {
        val position = currentTicks()
        val sessions = stream?.sessions.orEmpty()
        player.release()
        appScope.launch {
            if (position > 0) library.recordProgress(id, position, runtimeTicks)
            connection.attempt { library.sendChanges() }
            connection.attempt { streams.stop(sessions) }
        }
    }

    private companion object {
        const val TAG = "PlayerModel"
        const val SAVE_EVERY_MS = 10_000L

        /** Longest wait for the screen. A phone does not turn in a small window. */
        const val SCREEN_MS = 1_500L

        /** Longest wait for the first piece of another stream, before it starts without. */
        const val PREPARE_MS = 25_000L
        const val CANNOT_START = "Cannot start streaming. Check the network connection."
        const val STOPPED = "Streaming stopped. Check the network connection."

        /** The part of the measured speed that a stream may use. */
        const val SAFE_SHARE = 0.65
        const val SMALL_SHARE = 0.35

        /** Where to start when the speed is not known. */
        const val UNKNOWN_START = 2_500_000

        /** About four minutes in all. */
        val RECONNECT_WAITS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 30_000L, 60_000L, 60_000L, 60_000L)
    }
}

/** The pictures to show while someone looks for a place in the video. */
class PreviewSource(val trickplay: Trickplay, val pictures: PreviewPictures)
