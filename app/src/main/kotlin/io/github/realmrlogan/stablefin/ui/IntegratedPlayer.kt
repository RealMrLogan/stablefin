package io.github.realmrlogan.stablefin.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.media.AudioManager
import android.provider.Settings.System
import android.view.View
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.getSystemService
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.realmrlogan.stablefin.text.Format
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * ExoPlayer with its own controls, and the extras people know from Jellyfin's integrated player: gestures, zoom and
 * a screen lock.
 */
@OptIn(UnstableApi::class)
@Composable
fun IntegratedPlayer(player: Player, state: PlayerState, gestures: Boolean, onBack: () -> Unit) {
    val activity = LocalActivity.current ?: return
    val touch = remember(player, activity) { IntegratedTouch(player, activity) }
    var controls by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    DisposableEffect(touch) { onDispose(touch::release) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    keepScreenOn = true
                    setShowSubtitleButton(true)
                    setShowPreviousButton(false)
                    setShowNextButton(false)
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { controls = it == View.VISIBLE })
                    if (gestures) attach(touch)
                    this.player = player
                }
            },
            update = { view ->
                view.resizeMode = if (touch.zoomed) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                view.useController = !locked
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        when {
            locked -> Locked { locked = false }
            controls || choosing || state.error != null -> Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(Icons.Back, "Back", onBack)
                Words(state.title, Type.Panel, Modifier.weight(1f), maxLines = 1)
                if (state.qualities.isNotEmpty()) QualityButton(state.qualities) { choosing = it }
                ActionButton(if (touch.zoomed) "Fit" else "Zoom", { touch.zoomed = !touch.zoomed })
                ActionButton("Lock screen", { locked = true })
            }
        }
        touch.message?.let { message ->
            LaunchedEffect(message, touch.isTouching) {
                if (touch.isTouching) return@LaunchedEffect
                delay(MESSAGE_MS)
                touch.message = null
            }
            Pill(message, Modifier.align(Alignment.TopCenter))
        }
        if (state.error != null) {
            Panel(Modifier.align(Alignment.Center)) { Words(state.error, Type.Lead, Modifier.width(460.dp)) }
        }
    }
}

/** Shows the quality in use, and the others on a tap. */
@Composable
private fun QualityButton(options: List<PlayerOption>, onOpen: (Boolean) -> Unit) {
    Picker(options, options.firstOrNull { it.selected } ?: options.first(), { it.label }, { it.choose() }, Modifier.width(210.dp), spoken = "Quality", onOpen = onOpen)
}

@SuppressLint("ClickableViewAccessibility") // A tap reaches performClick through [GestureActions.tap].
@OptIn(UnstableApi::class)
private fun PlayerView.attach(touch: IntegratedTouch) {
    touch.onTap = { performClick() }
    setOnTouchListener(PlayerGestures(context, touch))
}

/** Covers the video, so that nothing but Unlock reacts. */
@Composable
private fun Locked(onUnlock: () -> Unit) {
    var shown by remember { mutableStateOf(true) }
    BackHandler { shown = true }
    LaunchedEffect(shown) {
        delay(UNLOCK_MS)
        shown = false
    }
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Show the unlock button") { shown = true }) {
        if (shown) ActionButton("Unlock", onUnlock, Modifier.align(Alignment.BottomEnd).padding(28.dp))
    }
}

/** Carries out the gestures, and says in [message] what they do. */
private class IntegratedTouch(private val player: Player, private val activity: Activity) : GestureActions {
    var onTap: () -> Unit = {}
    var zoomed by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var isTouching by mutableStateOf(false)
        private set

    private val audio = activity.getSystemService<AudioManager>()
    private var volume = 0f
    private var volumeKnown = false
    private var target: Long? = null
    private var usualSpeed = 1f

    override fun tap() = onTap()

    override fun doubleTap(side: Side) = when (side) {
        Side.Left -> {
            player.seekBack()
            message = "-${player.seekBackIncrement / 1000} s"
        }
        Side.Right -> {
            player.seekForward()
            message = "+${player.seekForwardIncrement / 1000} s"
        }
        Side.Middle -> if (player.isPlaying) player.pause() else player.play()
    }

    override fun previewSeek(fraction: Float) {
        val duration = player.duration.takeIf { it > 0 } ?: return
        isTouching = true
        val start = target ?: player.currentPosition
        val position = (start + fraction * SWIPE_SEEK_MS).toLong().coerceIn(0, duration)
        target = position
        message = "${Format.clock(position)} / ${Format.clock(duration)}"
    }

    override fun finishSeek() {
        target?.let(player::seekTo)
        target = null
        isTouching = false
    }

    override fun changeVolume(fraction: Float) {
        val audio = audio?.takeIf { !it.isVolumeFixed } ?: return
        val steps = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        // A small movement is less than one step, so it adds up here. The volume keys can change it in between.
        if (!volumeKnown || (volume * steps).roundToInt() != now) volume = now.toFloat() / steps
        volumeKnown = true
        volume = (volume + fraction).coerceIn(0f, 1f)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (volume * steps).roundToInt(), 0)
        message = "Volume ${(volume * 100).roundToInt()}%"
    }

    override fun changeBrightness(fraction: Float) {
        val attributes = activity.window.attributes
        val now = attributes.screenBrightness.takeIf { it >= 0 }
            ?: (System.getInt(activity.contentResolver, System.SCREEN_BRIGHTNESS, 128) / 255f)
        val wanted = (now + fraction).coerceIn(0.01f, 1f)
        activity.window.attributes = attributes.apply { screenBrightness = wanted }
        message = "Brightness ${(wanted * 100).roundToInt()}%"
    }

    override fun holdSpeed(on: Boolean) {
        if (on) {
            usualSpeed = player.playbackParameters.speed
            player.setPlaybackSpeed(HOLD_SPEED)
            message = "2x speed"
        } else {
            player.setPlaybackSpeed(usualSpeed)
        }
        isTouching = on
    }

    override fun zoom(on: Boolean) {
        zoomed = on
        message = if (on) "Zoom" else "Fit"
    }

    /** The rest of the app keeps the brightness of the device. */
    fun release() {
        activity.window.attributes = activity.window.attributes.apply { screenBrightness = BRIGHTNESS_OVERRIDE_NONE }
    }
}

/** What a swipe across the whole screen moves the position by. */
private const val SWIPE_SEEK_MS = 120_000L
private const val HOLD_SPEED = 2f
private const val MESSAGE_MS = 800L
private const val UNLOCK_MS = 3_000L
