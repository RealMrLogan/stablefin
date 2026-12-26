package io.github.realmrlogan.stablefin.ui

import android.content.pm.ActivityInfo
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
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
import androidx.media3.ui.PlayerView
import io.github.realmrlogan.stablefin.Graph
import io.github.realmrlogan.stablefin.core.Downloader
import io.github.realmrlogan.stablefin.core.Quality
import io.github.realmrlogan.stablefin.core.TICKS_PER_MS
import io.github.realmrlogan.stablefin.core.TrackChoice
import io.github.realmrlogan.stablefin.data.DownloadEntity
import io.github.realmrlogan.stablefin.data.DownloadState
import io.github.realmrlogan.stablefin.data.ItemEntity
import io.github.realmrlogan.stablefin.data.PlayerKind
import io.github.realmrlogan.stablefin.download.DeviceDecoders
import io.github.realmrlogan.stablefin.download.defaultAudio
import io.github.realmrlogan.stablefin.download.limits
import io.github.realmrlogan.stablefin.download.thisDevice
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
class PlayerModel(private val graph: Graph, private val id: String) : ViewModel() {
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state
    private var streamSession: String? = null
    private var runtimeTicks = 0L

    val player: ExoPlayer = run {
        val app = graph.context
        val network = OkHttpDataSource.Factory(graph.http)
            .setDefaultRequestProperties(graph.client.value?.let { mapOf("Authorization" to it.authorizationHeader) }.orEmpty())
        ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(app, network)))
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
        val item = graph.db.items().get(id) ?: return fail("This video is not in the library.")
        val download = graph.db.downloads().get(id)?.takeIf { it.state == DownloadState.Done }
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
            val item = graph.db.items().get(id)
            if (item == null || !graph.online.value) {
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
        val client = graph.client.value ?: return null
        return try {
            val spec = Quality.forBitrate(STREAM_BITRATE, DeviceDecoders.limits(item).largest)
            val audio = item.defaultAudio(graph.settings.settings.value.audioLanguage)?.index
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
        graph.scope.launch { graph.library.recordProgress(id, position, runtimeTicks) }
    }

    override fun onCleared() {
        val position = if (player.playbackState == Player.STATE_ENDED) runtimeTicks else player.currentPosition * TICKS_PER_MS
        val session = streamSession
        player.release()
        graph.scope.launch {
            if (position > 0) graph.library.recordProgress(id, position, runtimeTicks)
            graph.tryOnline {
                if (session != null) graph.client.value?.stopTranscode(session)
                graph.library.sendProgress()
            }
        }
    }

    private companion object {
        const val SAVE_EVERY_MS = 10_000L
        const val STREAM_BITRATE = 4_000_000
        const val STREAMING = "Streaming from your server"
    }
}

@Composable
fun PlayerScreen(graph: Graph, id: String, onBack: () -> Unit) {
    val model = viewModel { PlayerModel(graph, id) }
    val state by model.state.collectAsStateWithLifecycle()
    val player = model.player
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    FullScreen()
    LifecycleStartEffect(player) {
        onStopOrDispose {
            player.pause()
            model.save()
        }
    }
    LaunchedEffect(state.ended) { if (state.ended) onBack() }
    when (settings.player) {
        PlayerKind.Standard -> StandardPlayer(player, state, onBack)
        PlayerKind.Stablefin -> StablefinPlayer(player, state, onBack)
    }
}

/** Media3's own player screen. It already has seeking, speed, audio and subtitle menus. */
@OptIn(UnstableApi::class)
@Composable
private fun StandardPlayer(player: Player, state: PlayerState, onBack: () -> Unit) {
    var controls by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    keepScreenOn = true
                    setShowSubtitleButton(true)
                    setShowPreviousButton(false)
                    setShowNextButton(false)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setControllerVisibilityListener(
                        PlayerView.ControllerVisibilityListener { controls = it == View.VISIBLE },
                    )
                    this.player = player
                }
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (controls || state.error != null) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(Icons.Back, "Back", onBack)
                Words(state.title, Type.Panel, maxLines = 1)
            }
        }
        if (state.error != null) {
            Panel(Modifier.align(Alignment.Center)) { Words(state.error, Type.Lead, Modifier.width(460.dp)) }
        }
    }
}

@Composable
private fun StablefinPlayer(player: Player, state: PlayerState, onBack: () -> Unit) {
    val actions = remember(player, onBack) {
        PlayerActions(
            back = onBack,
            toggle = { if (player.isPlaying) player.pause() else player.play() },
            rewind = player::seekBack,
            forward = player::seekForward,
            seek = player::seekTo,
            speed = player::setPlaybackSpeed,
        )
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    useController = false
                    keepScreenOn = true
                    this.player = player
                }
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        TouchLayer(state, player::getCurrentPosition, actions)
    }
}

/** Shows the controls on a tap, hides them during playback, and ignores everything but Unlock while locked. */
@Composable
fun TouchLayer(state: PlayerState, positionMs: () -> Long, actions: PlayerActions) {
    var controls by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var touches by remember { mutableIntStateOf(0) }

    BackHandler(enabled = locked) { controls = true }
    LaunchedEffect(controls, locked, state.playing, touches) {
        if (controls && state.playing) {
            delay(HIDE_AFTER_MS)
            controls = false
        }
    }
    Box(
        Modifier.fillMaxSize().clickable(
            remember { MutableInteractionSource() },
            indication = null,
            onClickLabel = "Show or hide the controls",
        ) { controls = !controls },
    ) {
        when {
            locked -> if (controls) {
                ActionButton("Unlock", { locked = false }, Modifier.align(Alignment.BottomEnd).padding(28.dp))
            }
            controls || state.error != null -> {
                var position by remember { mutableLongStateOf(positionMs()) }
                LaunchedEffect(positionMs) {
                    while (true) {
                        position = positionMs()
                        delay(500)
                    }
                }
                PlayerControls(state, position, actions.copy(lock = { locked = true }, touched = { touches++ }))
            }
        }
    }
}

private const val HIDE_AFTER_MS = 4_000L

data class PlayerActions(
    val back: () -> Unit = {},
    val toggle: () -> Unit = {},
    val rewind: () -> Unit = {},
    val forward: () -> Unit = {},
    val seek: (Long) -> Unit = {},
    val speed: (Float) -> Unit = {},
    val lock: () -> Unit = {},
    val touched: () -> Unit = {},
)

@Composable
fun PlayerControls(state: PlayerState, positionMs: Long, actions: PlayerActions) {
    fun touch(block: () -> Unit): () -> Unit = {
        actions.touched()
        block()
    }
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().background(Tide.Deep).padding(28.dp, 16.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(Icons.Back, "Back", actions.back)
            Words(state.title, Type.Panel, Modifier.weight(1f), maxLines = 1)
            if (state.local && state.source.isNotEmpty()) MarkBadge(Mark.OnTablet, size = 24.dp)
            Words(state.source, Type.Label)
        }
        if (state.error != null) {
            Panel(Modifier.align(Alignment.Center)) { Words(state.error, Type.Lead, Modifier.width(460.dp)) }
        } else {
            Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(44.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundControl(76.dp, Tide.Deep, "Back 10 seconds", touch(actions.rewind)) { Words("-10", Type.Lead) }
                RoundControl(108.dp, Tide.Buoy, if (state.playing) "Pause" else "Play", touch(actions.toggle)) {
                    if (state.buffering) {
                        Words("Loading", Type.Button, color = Tide.OnBuoy)
                    } else {
                        Icon(if (state.playing) Icons.Pause else Icons.Play, null, Modifier.size(52.dp), tint = Tide.OnBuoy)
                    }
                }
                RoundControl(76.dp, Tide.Deep, "Forward 30 seconds", touch(actions.forward)) { Words("+30", Type.Lead) }
            }
            Bottom(state, positionMs, actions, ::touch, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun Bottom(state: PlayerState, positionMs: Long, actions: PlayerActions, touch: (() -> Unit) -> () -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth().background(Tide.Deep).padding(28.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        var dragging by remember { mutableStateOf(false) }
        var target by remember { mutableFloatStateOf(0f) }
        val duration = state.durationMs.coerceAtLeast(1)
        val shown = if (dragging) target.toLong() else positionMs.coerceIn(0, duration)
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(Format.clock(shown), Type.Strong)
            FlatSlider(
                value = shown.toFloat(),
                range = 0f..duration.toFloat(),
                description = "Position",
                onChange = {
                    dragging = true
                    target = it
                    actions.touched()
                },
                modifier = Modifier.weight(1f),
                onDone = {
                    actions.seek(target.toLong())
                    dragging = false
                },
            )
            Words("-${Format.clock(duration - shown)}", Type.Strong)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.audio.size > 1) TrackPicker("Audio", state.audio)
            if (state.subtitles.isNotEmpty()) TrackPicker("Subtitles", state.subtitles)
            val speeds = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
            ActionButton(
                "Speed: ${state.speed.toString().removeSuffix(".0")}x",
                touch { actions.speed(speeds[(speeds.indexOf(state.speed) + 1) % speeds.size]) },
            )
            Spacer(Modifier.weight(1f))
            ActionButton("Lock screen", actions.lock, emphasis = Emphasis.Outline)
        }
    }
}

@Composable
private fun TrackPicker(kind: String, options: List<TrackOption>) {
    Picker(
        options,
        options.firstOrNull { it.selected } ?: options.first(),
        { it.label },
        { it.choose() },
        Modifier.width(260.dp).semanticsLabel(kind),
    )
}

@Composable
private fun RoundControl(size: Dp, color: Color, description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(color).clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .semanticsLabel(description),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun FullScreen() {
    val activity = LocalActivity.current ?: return
    // Video is wide, and a phone is usually held upright. A tablet is large enough either way.
    if (thisDevice == "phone") {
        DisposableEffect(activity) {
            val before = activity.requestedOrientation
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            onDispose { activity.requestedOrientation = before }
        }
    }
    val window = activity.window
    DisposableEffect(window) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
