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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import io.github.realmrlogan.stablefin.data.PlayerKind
import io.github.realmrlogan.stablefin.text.Format
import io.github.realmrlogan.stablefin.text.thisDevice
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(model: PlayerModel, onBack: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val player = model.player
    FullScreen()
    LifecycleStartEffect(player) {
        onStopOrDispose {
            player.pause()
            model.save()
        }
    }
    LaunchedEffect(state.ended) { if (state.ended) onBack() }
    when (model.kind) {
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
