package io.github.realmrlogan.stablefin.ui

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.realmrlogan.stablefin.text.thisDevice
import kotlinx.coroutines.delay

@SuppressLint("ClickableViewAccessibility") // The controls on top can do everything that a gesture does.
@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(model: PlayerModel, onBack: () -> Unit, onNext: (String) -> Unit, onEnd: (Destination) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val next by model.next.collectAsStateWithLifecycle()
    val leave = { state.page?.let(onEnd) ?: onBack() }
    val player = model.player
    val activity = LocalActivity.current ?: return
    val touch = remember(player, activity) { PlayerTouch(player, activity) }
    val overlay = remember { PlayerOverlay() }
    val actions = remember(player, onBack) {
        PlayerActions(
            back = onBack,
            toggle = { if (player.isPlaying) player.pause() else player.play() },
            rewind = player::seekBack,
            forward = player::seekForward,
            seek = player::seekTo,
            speed = player::setPlaybackSpeed,
            zoom = { touch.zoomed = !touch.zoomed },
            retry = model::retry,
        )
    }
    DisposableEffect(touch) { onDispose(touch::release) }
    LifecycleStartEffect(player) {
        onStopOrDispose {
            player.pause()
            model.save()
        }
    }
    LaunchedEffect(state.ended, next == null) { if (state.ended && next == null) leave() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    useController = false
                    keepScreenOn = true
                    // A still picture is better than a black one while another stream starts.
                    setKeepContentOnPlayerReset(true)
                    if (model.gestures) {
                        touch.onTap = overlay::tap
                        setOnTouchListener(PlayerGestures(context, touch))
                    } else {
                        setOnClickListener { overlay.tap() }
                    }
                    this.player = player
                    (videoSurfaceView as SurfaceView).holder.addCallback(
                        object : SurfaceHolder.Callback {
                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                if (thisDevice != "phone" || this@apply.width > this@apply.height) model.screenReady()
                            }

                            override fun surfaceCreated(holder: SurfaceHolder) = Unit

                            override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
                        },
                    )
                }
            },
            update = { it.resizeMode = if (touch.zoomed) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        Overlay(state, overlay, touch.zoomed, { Progress(player.currentPosition, player.bufferedPosition) }, model::details, actions)
        if (state.ended) next?.let { UpNextCard(it, { onNext(it.id) }, leave, Modifier.align(Alignment.BottomEnd)) }
        val message = touch.message ?: state.notice ?: "Connection lost. Reconnecting".takeIf { state.reconnecting && state.buffering }
        if (message != null) Pill(message, Modifier.align(Alignment.TopCenter))
        LaunchedEffect(touch.message, touch.isTouching) {
            if (touch.isTouching) return@LaunchedEffect
            delay(MESSAGE_MS)
            touch.message = null
        }
        LaunchedEffect(state.notice) {
            delay(NOTICE_MS)
            model.forgetNotice()
        }
    }
}

private const val MESSAGE_MS = 800L
private const val NOTICE_MS = 5_000L

/** A short message over the video. */
@Composable
private fun Pill(text: String, modifier: Modifier = Modifier) = Words(
    text,
    Type.Section,
    modifier.padding(top = 84.dp).clip(RoundedCornerShape(Tide.PanelRadius)).background(Tide.Deep).padding(20.dp, 12.dp),
)

data class Progress(val positionMs: Long, val loadedMs: Long)

/** What lies over the video: the controls, one open panel at most, or nothing. */
class PlayerOverlay {
    var controls by mutableStateOf(true)
    var locked by mutableStateOf(false)
    var panel by mutableStateOf<PlayerPanel?>(null)

    /** Where a finger on the progress bar is. */
    var target by mutableStateOf<Long?>(null)

    /** Counts the touches, because the controls stay for a while after each one. */
    var touches by mutableIntStateOf(0)

    fun tap() {
        if (panel != null) panel = null else controls = !controls
    }
}

/** Shows the controls on a tap, hides them during playback, and ignores everything but Unlock while locked. */
@Composable
fun Overlay(
    state: PlayerState,
    overlay: PlayerOverlay,
    zoomed: Boolean,
    progress: () -> Progress,
    details: () -> PlayerDetails,
    actions: PlayerActions,
) = with(overlay) {
    BackHandler(enabled = locked || panel != null) { if (locked) controls = true else panel = null }
    LaunchedEffect(controls, locked, state.playing, touches, panel, target) {
        if (controls && state.playing && panel == null && target == null) {
            delay(HIDE_AFTER_MS)
            controls = false
        }
    }
    Box(Modifier.fillMaxSize()) {
        when {
            locked -> Box(
                Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Show the unlock button") { controls = true },
            ) {
                if (controls) ActionButton("Unlock", { locked = false }, Modifier.align(Alignment.BottomEnd).padding(24.dp), icon = Icons.Lock)
            }
            controls || state.error != null -> {
                var now by remember { mutableStateOf(progress()) }
                LaunchedEffect(progress, target, touches) {
                    while (true) {
                        now = progress()
                        delay(500)
                    }
                }
                PlayerControls(state, now, overlay, zoomed, details, actions)
            }
            state.buffering -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(56.dp), color = Tide.Buoy)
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
    val zoom: () -> Unit = {},
    val retry: () -> Unit = {},
)

/** Turns a phone sideways and hides the bars of Android, for as long as videos play. */
@Composable
fun FullScreen() {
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
