package io.github.realmrlogan.stablefin.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.provider.Settings.System
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.getSystemService
import androidx.media3.common.Player
import io.github.realmrlogan.stablefin.text.Format
import kotlin.math.abs
import kotlin.math.roundToInt

/** What a touch on the video can do. Fractions are of the whole range, and positive means more. */
interface GestureActions {
    fun tap()

    fun doubleTap(side: Side)

    fun changeVolume(fraction: Float)

    fun changeBrightness(fraction: Float)

    /** Moves the position without playing from there yet. */
    fun previewSeek(fraction: Float)

    fun finishSeek()

    fun holdSpeed(on: Boolean)

    fun zoom(on: Boolean)
}

enum class Side { Left, Middle, Right }

internal enum class Swipe { Seek, Volume, Brightness }

/** The left half of the screen sets the brightness and the right half the volume, as in other players. */
internal fun swipeKind(startX: Float, width: Int, dx: Float, dy: Float): Swipe = when {
    abs(dx) > abs(dy) -> Swipe.Seek
    startX < width / 2f -> Swipe.Brightness
    else -> Swipe.Volume
}

internal fun sideOf(x: Float, width: Int): Side = when {
    x < width * 0.35f -> Side.Left
    x > width * 0.65f -> Side.Right
    else -> Side.Middle
}

/** Turns touches that no control has used into [actions]. */
class PlayerGestures(context: Context, private val actions: GestureActions) : View.OnTouchListener {
    private var width = 1
    private var height = 1
    private var swipe: Swipe? = null
    private var holding = false
    private var pinching = false
    private var grew = false

    // Android's own gestures start here: the bars at the top and bottom, and Back at the sides.
    private val edge = 32 * context.resources.displayMetrics.density

    private val detector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                actions.tap()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                actions.doubleTap(sideOf(e.x, width))
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (pinching) return
                holding = true
                actions.holdSpeed(true)
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (e1 == null || pinching || e2.pointerCount > 1 || startsAtEdge(e1)) return false
                val kind = swipe ?: swipeKind(e1.x, width, e2.x - e1.x, e2.y - e1.y).also { swipe = it }
                when (kind) {
                    Swipe.Seek -> actions.previewSeek(-distanceX / width)
                    Swipe.Volume -> actions.changeVolume(distanceY / height)
                    Swipe.Brightness -> actions.changeBrightness(distanceY / height)
                }
                return true
            }
        },
    )

    private val pinch = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                pinching = true
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) = actions.zoom(grew)

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                grew = detector.scaleFactor > 1
                return true
            }
        },
    )

    private fun startsAtEdge(e: MotionEvent) = e.x < edge || e.x > width - edge || e.y < edge || e.y > height - edge

    @SuppressLint("ClickableViewAccessibility") // A tap reaches performClick through [GestureActions.tap].
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        width = view.width.coerceAtLeast(1)
        height = view.height.coerceAtLeast(1)
        pinch.onTouchEvent(event)
        detector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) finish()
        return true
    }

    private fun finish() {
        if (holding) actions.holdSpeed(false)
        if (swipe == Swipe.Seek) actions.finishSeek()
        holding = false
        pinching = false
        swipe = null
    }
}

/** Carries out the gestures, and says in [message] what they do. */
class PlayerTouch(private val player: Player, private val activity: Activity) : GestureActions {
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
