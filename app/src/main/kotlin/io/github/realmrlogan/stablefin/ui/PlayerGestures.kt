package io.github.realmrlogan.stablefin.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs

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
