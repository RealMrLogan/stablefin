package io.github.realmrlogan.stablefin

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import io.github.realmrlogan.stablefin.ui.GestureActions
import io.github.realmrlogan.stablefin.ui.PlayerGestures
import io.github.realmrlogan.stablefin.ui.Side
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "mdpi")
class PlayerGesturesTest {
    private val calls = mutableListOf<String>()
    private var amount = 0f
    private val actions = object : GestureActions {
        override fun tap() = note("tap")
        override fun doubleTap(side: Side) = note("double $side")
        override fun changeVolume(fraction: Float) = note("volume", fraction)
        override fun changeBrightness(fraction: Float) = note("brightness", fraction)
        override fun previewSeek(fraction: Float) = note("seek", fraction)
        override fun finishSeek() = note("done")
        override fun holdSpeed(on: Boolean) = note("speed $on")
        override fun zoom(on: Boolean) = note("zoom $on")
    }
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val gestures = PlayerGestures(context, actions)
    private val view = View(context).apply { layout(0, 0, 1000, 600) }
    private val time get() = SystemClock.uptimeMillis()
    private var downAt = 0L

    private fun note(name: String, by: Float = 0f) {
        if (calls.lastOrNull() != name) calls += name
        amount += by
    }

    private fun touch(action: Int, x: Float, y: Float) {
        if (action == MotionEvent.ACTION_DOWN) downAt = time
        val event = MotionEvent.obtain(downAt, time, action, x, y, 0)
        gestures.onTouch(view, event)
        event.recycle()
        pass(20)
    }

    private fun pass(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun swipe(x: Float, y: Float, dx: Float, dy: Float) {
        touch(MotionEvent.ACTION_DOWN, x, y)
        for (step in 1..10) touch(MotionEvent.ACTION_MOVE, x + dx * step / 10, y + dy * step / 10)
        touch(MotionEvent.ACTION_UP, x + dx, y + dy)
    }

    /** Android takes a second tap within 40 ms for a trembling finger. */
    private fun tap(x: Float) {
        pass(60)
        touch(MotionEvent.ACTION_DOWN, x, 300f)
        touch(MotionEvent.ACTION_UP, x, 300f)
    }

    @Test
    fun `swipes change volume, brightness and position`() {
        swipe(800f, 500f, 0f, -300f)
        assertEquals(listOf("volume"), calls)
        assertTrue("half the height is about half the range: $amount", amount in 0.4f..0.51f)
        calls.clear()
        swipe(200f, 100f, 0f, 300f)
        assertEquals(listOf("brightness"), calls)
        calls.clear()
        amount = 0f
        swipe(300f, 300f, 400f, 20f)
        assertEquals(listOf("seek", "done"), calls)
        assertTrue("to the right is forward: $amount", amount > 0.3f)
    }

    @Test
    fun `a swipe from the edge belongs to Android`() {
        swipe(500f, 5f, 0f, 300f)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `taps show the controls or skip`() {
        tap(500f)
        pass(500)
        tap(100f)
        tap(100f)
        pass(500)
        tap(900f)
        tap(900f)
        pass(500)
        assertEquals(listOf("tap", "double Left", "double Right"), calls)
    }

    @Test
    fun `holding is fast only while it lasts`() {
        touch(MotionEvent.ACTION_DOWN, 500f, 300f)
        pass(1_000)
        assertEquals(listOf("speed true"), calls)
        touch(MotionEvent.ACTION_UP, 500f, 300f)
        assertEquals(listOf("speed true", "speed false"), calls)
    }
}
