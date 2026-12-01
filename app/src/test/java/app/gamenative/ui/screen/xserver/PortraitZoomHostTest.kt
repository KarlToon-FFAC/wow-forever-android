package app.gamenative.ui.screen.xserver

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortraitZoomHostTest {
    @Test
    fun wideGameFillsPanelAndCanPanToEitherSideOrFitTheWholeFrame() {
        val host = PortraitZoomHost(ApplicationProvider.getApplicationContext(), widePan = true)
        val exact = View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY)
        host.measure(exact, exact)
        host.layout(0, 0, 900, 900)
        assertEquals(1600, host.content.width)
        assertEquals(900, host.content.height)
        assertEquals(-350f, host.content.translationX, .01f)
        host.transform(0f, 0f, -900f, 0f, 1f)
        assertEquals(-700f, host.content.translationX, .01f)
        host.transform(0f, 0f, 900f, 0f, 1f)
        assertEquals(0f, host.content.translationX, .01f)
        host.transform(450f, 450f, 450f, 450f, .1f)
        assertEquals(900f, host.content.width * host.content.scaleX, .01f)
    }

    @Test
    fun resetButtonRestoresOriginalFramingWithoutSendingAGameTap() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val context: Context = activity
        for (wide in listOf(false, true)) {
            val panel = android.widget.FrameLayout(context)
            val host = PortraitZoomHost(context, wide)
            panel.addView(host, android.widget.FrameLayout.LayoutParams(600, 600))
            var touches = 0
            host.content.setOnTouchListener { _, _ -> touches++; true }
            host.attachResetButton(panel)
            val button = panel.getChildAt(1)
            activity.setContentView(panel, android.view.ViewGroup.LayoutParams(600, 700))
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            fun layout() {
                val exact = View.MeasureSpec.EXACTLY
                panel.measure(View.MeasureSpec.makeMeasureSpec(600, exact), View.MeasureSpec.makeMeasureSpec(700, exact))
                panel.layout(0, 0, 600, 700)
            }
            layout()
            val startX = host.content.translationX
            assertEquals(View.GONE, button.visibility)
            host.transform(300f, 300f, 300f, 300f, 2f)
            layout()
            assertEquals(View.VISIBLE, button.visibility)
            assertEquals(300f, (button.left + button.right) / 2f, 1f)
            assertTrue(button.bottom >= 650)
            val x = (button.left + button.right) / 2f
            val y = (button.top + button.bottom) / 2f
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(10, 15, action, x, y, 0)
                panel.dispatchTouchEvent(event)
                event.recycle()
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(0, touches)
            assertEquals(1f, host.content.scaleX, 0f)
            assertEquals(startX, host.content.translationX, .01f)
            assertEquals(View.GONE, button.visibility)
        }
    }

    @Test
    fun pinchCancelsGameGestureAndMapsNextTapBackToOriginalPixel() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = PortraitZoomHost(context)
        val received = mutableListOf<Pair<Int, Float>>()
        host.content.addView(View(context).apply {
            setOnTouchListener { _, e -> received.add(e.actionMasked to e.x); true }
        })
        val exact = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
        host.measure(exact, exact)
        host.layout(0, 0, 400, 400)
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, vararg xs: Float) {
            val properties = Array(xs.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val coords = Array(xs.size) { i -> MotionEvent.PointerCoords().apply { x = xs[i]; y = 200f; pressure = 1f } }
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, xs.size, properties, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            host.dispatchTouchEvent(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, 150f)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), 150f, 250f)
        send(MotionEvent.ACTION_MOVE, 100f, 300f)
        send(MotionEvent.ACTION_POINTER_UP or (1 shl 8), 100f, 300f)
        send(MotionEvent.ACTION_UP, 100f)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), received.map { it.first })
        assertEquals(2f, host.content.scaleX, .001f)
        send(MotionEvent.ACTION_DOWN, 300f)
        assertEquals(250f, received.last().second, .01f)
        send(MotionEvent.ACTION_UP, 300f)
        host.transform(200f, 200f, 200f, 200f, 0.01f)
        assertEquals(1f, host.content.scaleX, 0f)
        assertEquals(0f, host.content.translationX, .001f)
    }

    @Test fun threeFingerWheelConsumesTheRestOfTheGestureInBothDisplayModes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (zoom in listOf(false, true)) {
            val host = PortraitZoomHost(context, zoomEnabled = zoom)
            val wheel = mutableListOf<Int>()
            host.onWheel = { _, _, ticks -> wheel.add(ticks) }
            val actions = mutableListOf<Int>()
            host.content.setOnTouchListener { _, event -> actions.add(event.actionMasked); true }
            val exact = View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)
            host.measure(exact, exact)
            host.layout(0, 0, 600, 600)
            fun send(action: Int, count: Int, y: Float) {
                val properties = Array(count) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
                val coords = Array(count) { i -> MotionEvent.PointerCoords().apply { x = 80f + i * 70; this.y = y; pressure = 1f } }
                val e = MotionEvent.obtain(10, 20, action, count, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                try { host.dispatchTouchEvent(e) } finally { e.recycle() }
            }
            val step = 14f * context.resources.displayMetrics.density
            send(MotionEvent.ACTION_DOWN, 1, 130f)
            send(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), 2, 130f)
            send(MotionEvent.ACTION_POINTER_DOWN or (2 shl 8), 3, 130f)
            send(MotionEvent.ACTION_MOVE, 3, 130f + step * 2.2f)
            send(MotionEvent.ACTION_MOVE, 3, 130f - step * 1.2f)
            send(MotionEvent.ACTION_POINTER_UP or (2 shl 8), 3, 130f)
            send(MotionEvent.ACTION_POINTER_UP or (1 shl 8), 2, 130f)
            send(MotionEvent.ACTION_UP, 1, 130f)
            assertEquals(listOf(-2, 3), wheel)
            assertEquals(MotionEvent.ACTION_CANCEL, actions.last())
            assertEquals(1f, host.content.scaleX, 0f)
        }
    }
}
