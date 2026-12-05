package app.gamenative.ui.screen.xserver

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.roundToInt
import androidx.test.core.app.ApplicationProvider
import com.winlator.xserver.Pointer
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
    fun resetAppearsAtTopCenterOfControlsAndOnlyInterceptsTapsOnTheVisibleButton() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val exact = View.MeasureSpec.EXACTLY
        for (wide in listOf(false, true)) {
            val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val host = PortraitZoomHost(activity, wide)
            val controls = FrameLayout(activity)
            root.addView(host, LinearLayout.LayoutParams(-1, 0, 45f))
            root.addView(controls, LinearLayout.LayoutParams(-1, 0, 55f))
            var gameTaps = 0
            var controlTaps = 0
            host.content.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_UP) gameTaps++
                true
            }
            controls.addView(View(activity).apply {
                setOnTouchListener { _, e ->
                    if (e.actionMasked == MotionEvent.ACTION_UP) controlTaps++
                    true
                }
            })
            val floatingControls = host.attachFloatingControls(controls)
            val button = floatingControls.getChildAt(0)
            val hint = PortraitMouseHoldHint(activity)
            floatingControls.addView(hint, LinearLayout.LayoutParams(-2, -2))
            activity.setContentView(root, android.view.ViewGroup.LayoutParams(600, 1200))
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            fun layout() {
                root.measure(View.MeasureSpec.makeMeasureSpec(600, exact), View.MeasureSpec.makeMeasureSpec(1200, exact))
                root.layout(0, 0, 600, 1200)
            }
            fun tap(x: Float, y: Float) {
                val now = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(now, now, action, x, y, 0)
                    root.dispatchTouchEvent(event)
                    event.recycle()
                }
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                layout()
            }

            layout()
            val startX = host.content.translationX
            assertEquals(View.GONE, button.visibility)
            host.transform(300f, 250f, 300f, 250f, 2f)
            layout()
            assertEquals(View.VISIBLE, button.visibility)
            assertEquals(host.bottom, controls.top)
            assertEquals((4 * activity.resources.displayMetrics.density).roundToInt(), floatingControls.top)
            assertEquals(controls.width / 2f, floatingControls.left + (button.left + button.right) / 2f, 1f)
            val x = floatingControls.left + (button.left + button.right) / 2f
            val y = controls.top + floatingControls.top + (button.top + button.bottom) / 2f
            hint.updateUpper(Pointer.Button.BUTTON_LEFT, false)
            layout()
            assertTrue(hint.top >= button.bottom)
            val hintY = controls.top + floatingControls.top + (hint.top + hint.bottom) / 2f
            tap(controls.width / 2f, hintY)
            assertEquals(1, controlTaps)
            hint.updateUpper(null, false)
            layout()
            tap(2f, y)
            assertEquals(2, controlTaps)
            assertEquals(View.VISIBLE, button.visibility)
            tap(x, y)
            assertEquals(2, controlTaps)
            assertEquals(0, gameTaps)
            assertEquals(1f, host.content.scaleX, 0f)
            assertEquals(startX, host.content.translationX, .01f)
            assertEquals(View.GONE, button.visibility)
            tap(x, y)
            assertEquals(3, controlTaps)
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

    // ── Edge auto-pan ────────────────────────────────────────────────

    private class EdgeRig(val host: PortraitZoomHost) {
        val start = SystemClock.uptimeMillis()
        val contentActions = mutableListOf<Int>()
        init {
            host.content.setOnTouchListener { _, e -> contentActions.add(e.actionMasked); true }
            val exact = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
            host.measure(exact, exact)
            host.layout(0, 0, 400, 400)
        }
        fun send(action: Int, vararg pts: Float) {
            val n = pts.size / 2
            val props = Array(n) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val coords = Array(n) { i -> MotionEvent.PointerCoords().apply { x = pts[2 * i]; y = pts[2 * i + 1]; pressure = 1f } }
            val e = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, n, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { host.dispatchTouchEvent(e) } finally { e.recycle() }
        }
        fun zoom2x() { host.transform(200f, 200f, 200f, 200f, 2f) }
        fun drag(x0: Float, y0: Float, x1: Float, y1: Float) {
            send(MotionEvent.ACTION_DOWN, x0, y0)
            send(MotionEvent.ACTION_MOVE, (x0 + x1) / 2, (y0 + y1) / 2)
            send(MotionEvent.ACTION_MOVE, x1, y1)
        }
    }

    private fun newHost() = PortraitZoomHost(ApplicationProvider.getApplicationContext<Context>())

    @Test fun edgeAutoPanNeverStartsWhenNotZoomedOrFingerStaysInSafeCenter() {
        val rig = EdgeRig(newHost())
        rig.drag(200f, 200f, 5f, 200f)
        assertFalse(rig.host.isEdgePanning)
        assertFalse(rig.host.autoPanStep(0.1f))
        rig.send(MotionEvent.ACTION_UP, 5f, 200f)
        rig.zoom2x()
        rig.drag(150f, 150f, 250f, 250f)
        assertFalse(rig.host.isEdgePanning)
        assertEquals(0f to 0f, rig.host.edgePressure)
        rig.send(MotionEvent.ACTION_UP, 250f, 250f)
    }

    @Test fun edgeBandIsTenPercentClampedTo28To40DpAndSpeedIsProportional() {
        val rig = EdgeRig(newHost())
        rig.zoom2x()
        val density = rig.host.resources.displayMetrics.density
        val band = (400 * PortraitZoomHost.EDGE_FRACTION).coerceIn(28f * density, 40f * density)
        // Finger just outside the band does nothing; half way in is 0.5; on the border is 1.
        rig.drag(200f, 200f, band + 2f, 200f)
        assertFalse(rig.host.isEdgePanning)
        rig.send(MotionEvent.ACTION_MOVE, band / 2f, 200f)
        assertTrue(rig.host.isEdgePanning)
        assertEquals(0.5f, rig.host.edgePressure.first, .01f)
        val before = rig.host.content.translationX
        assertTrue(rig.host.autoPanStep(0.05f))
        val half = rig.host.content.translationX - before
        assertEquals(PortraitZoomHost.EDGE_MAX_SPEED_DP_PER_S * density * 0.05f * 0.5f, half, .5f)
        rig.send(MotionEvent.ACTION_MOVE, 0f, 200f)
        assertEquals(1f, rig.host.edgePressure.first, .001f)
        val b2 = rig.host.content.translationX
        rig.host.autoPanStep(0.05f)
        assertEquals(half * 2, rig.host.content.translationX - b2, .5f)
        rig.send(MotionEvent.ACTION_UP, 0f, 200f)
    }

    @Test fun eachEdgeAndCornerPansTheViewportTowardTheFingerAndClampsAtTheBounds() {
        data class Case(val x: Float, val y: Float, val dx: Int, val dy: Int)
        // Scale 2 on 400x400: translation range is -400..0. Start centred at (-200,-200).
        val cases = listOf(
            Case(2f, 200f, +1, 0), Case(398f, 200f, -1, 0), Case(200f, 2f, 0, +1), Case(200f, 398f, 0, -1),
            Case(2f, 2f, +1, +1), Case(398f, 398f, -1, -1), Case(2f, 398f, +1, -1), Case(398f, 2f, -1, +1),
        )
        for (c in cases) {
            val rig = EdgeRig(newHost())
            rig.zoom2x()
            val sx = rig.host.content.translationX
            val sy = rig.host.content.translationY
            rig.drag(200f, 200f, c.x, c.y)
            assertTrue(rig.host.isEdgePanning)
            assertTrue(rig.host.autoPanStep(0.05f))
            assertEquals(c.dx, Math.signum(rig.host.content.translationX - sx).toInt())
            assertEquals(c.dy, Math.signum(rig.host.content.translationY - sy).toInt())
            repeat(200) { rig.host.autoPanStep(0.05f) }
            assertEquals(if (c.dx > 0) 0f else if (c.dx < 0) -400f else sx, rig.host.content.translationX, .01f)
            assertEquals(if (c.dy > 0) 0f else if (c.dy < 0) -400f else sy, rig.host.content.translationY, .01f)
            assertFalse(rig.host.autoPanStep(0.05f)) // already at the bound: no movement, no overshoot
            rig.send(MotionEvent.ACTION_UP, c.x, c.y)
        }
    }

    @Test fun edgePanStopsWhenFingerReturnsInsideLiftsCancelsOrZoomResets() {
        fun scenario(end: (EdgeRig) -> Unit) {
            val rig = EdgeRig(newHost())
            rig.zoom2x()
            rig.drag(200f, 200f, 4f, 200f)
            assertTrue(rig.host.isEdgePanning)
            end(rig)
            assertFalse(rig.host.isEdgePanning)
            val tx = rig.host.content.translationX
            assertFalse(rig.host.autoPanStep(0.1f))
            assertEquals(tx, rig.host.content.translationX, 0f)
        }
        scenario { it.send(MotionEvent.ACTION_MOVE, 200f, 200f) }
        scenario { it.send(MotionEvent.ACTION_UP, 4f, 200f) }
        scenario { it.send(MotionEvent.ACTION_CANCEL, 4f, 200f) }
        scenario { it.host.transform(200f, 200f, 200f, 200f, 0.01f) }
        scenario { it.host.layout(0, 0, 401, 401) }
    }

    @Test fun edgePanStopsWhenTheHostIsDetached() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val host = newHost()
        val container = FrameLayout(activity)
        container.addView(host, FrameLayout.LayoutParams(400, 400))
        activity.setContentView(container, android.view.ViewGroup.LayoutParams(400, 400))
        val exact = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
        container.measure(exact, exact)
        container.layout(0, 0, 400, 400)
        val rig = EdgeRig(host)
        rig.zoom2x()
        rig.drag(200f, 200f, 4f, 200f)
        assertTrue(host.isEdgePanning)
        container.removeView(host)
        assertFalse(host.isEdgePanning)
    }

    @Test fun aTapOrRestingFingerInTheEdgeBandDoesNotArmAutoPan() {
        val rig = EdgeRig(newHost())
        rig.zoom2x()
        rig.send(MotionEvent.ACTION_DOWN, 3f, 200f)
        rig.send(MotionEvent.ACTION_MOVE, 4f, 201f)
        assertFalse(rig.host.isEdgePanning)
        rig.send(MotionEvent.ACTION_UP, 4f, 201f)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP), rig.contentActions)
    }

    @Test fun edgePanKeepsGameTouchesFlowingToTheContentAndDisabledZoomNeverPans() {
        val rig = EdgeRig(newHost())
        rig.zoom2x()
        rig.drag(200f, 200f, 3f, 200f)
        rig.send(MotionEvent.ACTION_UP, 3f, 200f)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP), rig.contentActions)
        val off = EdgeRig(PortraitZoomHost(ApplicationProvider.getApplicationContext<Context>(), zoomEnabled = false))
        off.host.transform(200f, 200f, 200f, 200f, 2f)
        off.drag(200f, 200f, 3f, 200f)
        assertFalse(off.host.isEdgePanning)
    }

    @Test fun pinchFocusNearAnEdgeAutoPansAndStopsWhenAFingerLifts() {
        val rig = EdgeRig(newHost())
        rig.zoom2x()
        val sx = rig.host.content.translationX
        rig.send(MotionEvent.ACTION_DOWN, 200f, 200f)
        rig.send(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), 200f, 200f, 240f, 200f)
        rig.send(MotionEvent.ACTION_MOVE, 120f, 200f, 160f, 200f)
        assertFalse(rig.host.isEdgePanning)
        rig.send(MotionEvent.ACTION_MOVE, 12f, 200f, 52f, 200f) // focus 32 px from the left edge, span unchanged
        assertTrue(rig.host.isEdgePanning)
        assertTrue(rig.host.edgePressure.first > 0f)
        val moved = rig.host.content.translationX
        assertTrue(rig.host.autoPanStep(0.05f))
        assertTrue(rig.host.content.translationX > moved)
        assertTrue(rig.host.content.translationX <= 0f)
        rig.send(MotionEvent.ACTION_MOVE, 200f, 200f, 240f, 200f)
        assertFalse(rig.host.isEdgePanning)
        rig.send(MotionEvent.ACTION_MOVE, 8f, 200f, 48f, 200f)
        assertTrue(rig.host.isEdgePanning)
        rig.send(MotionEvent.ACTION_POINTER_DOWN or (2 shl 8), 8f, 200f, 48f, 200f, 100f, 100f)
        assertFalse(rig.host.isEdgePanning) // third finger belongs to the wheel gesture
        rig.send(MotionEvent.ACTION_UP, 20f, 200f)
        assertFalse(rig.host.isEdgePanning)
        assertTrue(rig.host.content.translationX != sx)
    }

    @Test
    fun restoreButtonAboveConsumingOverlayStillResets() {
        // Mirrors production after #20: full-screen InputControlsView under a pass-through chrome
        // that only hosts the restore column. Shooter-style consumers below must not steal the tap.
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val exact = View.MeasureSpec.EXACTLY
        val root = FrameLayout(activity)
        val host = PortraitZoomHost(activity)
        val consumer = View(activity).apply {
            setOnTouchListener { _, _ -> true } // eats every tap, like shooter quadrants
        }
        val chrome = FrameLayout(activity).apply { isClickable = false }
        root.addView(host, FrameLayout.LayoutParams(-1, -1))
        root.addView(consumer, FrameLayout.LayoutParams(-1, -1))
        root.addView(chrome, FrameLayout.LayoutParams(-1, -1))
        val inset = 540 // 45% of 1200
        val floating = host.attachFloatingControls(chrome, inset)
        val button = floating.getChildAt(0)
        activity.setContentView(root, android.view.ViewGroup.LayoutParams(600, 1200))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        fun layout() {
            root.measure(View.MeasureSpec.makeMeasureSpec(600, exact), View.MeasureSpec.makeMeasureSpec(1200, exact))
            root.layout(0, 0, 600, 1200)
            host.setFloatingControlsTopInset(inset)
        }
        layout()
        host.transform(300f, 250f, 300f, 250f, 2f)
        layout()
        assertEquals(View.VISIBLE, button.visibility)
        assertEquals(inset + (4 * activity.resources.displayMetrics.density).roundToInt(), floating.top)
        val x = floating.left + (button.left + button.right) / 2f
        val y = floating.top + (button.top + button.bottom) / 2f
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now, action, x, y, 0)
            root.dispatchTouchEvent(event)
            event.recycle()
        }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1f, host.content.scaleX, 0f)
        assertEquals(View.GONE, button.visibility)
    }

}

