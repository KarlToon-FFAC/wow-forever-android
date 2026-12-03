package com.winlator.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.gamenative.data.QuadrantDrag
import app.gamenative.data.QuadrantTapTrigger
import app.gamenative.data.ShooterModeConfig
import app.gamenative.data.ShooterQuadrant
import com.winlator.inputcontrols.Binding
import com.winlator.xserver.Pointer
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShooterQuadrantDoubleTapTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val view = mock<InputControlsView>()
    private val pad = mock<TouchpadView>()

    private fun router(): ShooterQuadrantInput {
        whenever(view.context).thenReturn(context)
        whenever(view.resources).thenReturn(context.resources)
        whenever(view.touchpadView).thenReturn(pad)
        return ShooterQuadrantInput(view)
    }

    private fun ShooterQuadrantInput.tap(id: Int, index: Int, config: ShooterQuadrant, down: Long, up: Long,
                                         x: Float = 300f, y: Float = 300f) {
        down(id, x, y, down, index, config, true)
        finish(id, x, y, up, false)
    }

    private val jumpDouble = ShooterQuadrant.defaults[3].withDoubleTap("KEY_SPACE")
    private val jumpSingle = ShooterQuadrant.defaults[3].withSingleTap("KEY_SPACE")

    @Test fun singleTapFiresOnTheFirstLiftWithNoDoubleTapDelay() {
        val router = router()
        router.tap(1, 3, jumpSingle, 1_000, 1_060)
        verify(view, times(1)).pulseZoneTap(Binding.KEY_SPACE)
        router.tap(1, 3, jumpSingle, 1_100, 1_150)
        verify(view, times(2)).pulseZoneTap(Binding.KEY_SPACE)
    }

    @Test fun doubleTapIgnoresALoneTapAndFiresOnTheSecondQuickTap() {
        val router = router()
        router.tap(1, 3, jumpDouble, 1_000, 1_060)
        verify(view, never()).pulseZoneTap(any())
        router.tap(2, 3, jumpDouble, 1_250, 1_300) // 190 ms after the first lift
        verify(view, times(1)).pulseZoneTap(Binding.KEY_SPACE)
        // The pair is consumed: a third tap starts a new double tap instead of firing again.
        router.tap(3, 3, jumpDouble, 1_400, 1_450)
        verify(view, times(1)).pulseZoneTap(Binding.KEY_SPACE)
        router.tap(4, 3, jumpDouble, 1_600, 1_640)
        verify(view, times(2)).pulseZoneTap(Binding.KEY_SPACE)
    }

    @Test fun doubleTapRejectsSlowFarDraggedOrCrossQuadrantSecondTaps() {
        val router = router()
        val slop = android.view.ViewConfiguration.get(context).scaledDoubleTapSlop.toFloat()
        // Too slow: 301 ms between first lift and second touch.
        router.tap(1, 3, jumpDouble, 0, 50)
        router.tap(2, 3, jumpDouble, 50 + QuadrantDoubleTap.WINDOW_MS + 1, 420)
        // Too far apart.
        router.tap(3, 3, jumpDouble, 1_000, 1_050)
        router.tap(4, 3, jumpDouble, 1_150, 1_200, x = 300f + slop + 5f)
        verify(view, never()).pulseZoneTap(any())
        // Second touch drags: it is a stick drag, not a tap, and resets the pending tap.
        router.tap(5, 3, jumpDouble, 2_000, 2_050)
        router.down(6, 300f, 300f, 2_100, 3, jumpDouble, true)
        router.move(6, 700f, 300f, 2_140)
        router.finish(6, 700f, 300f, 2_180, false)
        router.tap(7, 3, jumpDouble, 2_250, 2_300)
        verify(view, never()).pulseZoneTap(any())
        // A tap in another quadrant never completes this quadrant's double tap.
        router.tap(8, 2, ShooterQuadrant.defaults[2].withDoubleTap("KEY_SPACE"), 3_000, 3_050)
        router.tap(9, 3, jumpDouble, 3_100, 3_150)
        verify(view, never()).pulseZoneTap(any())
        // Inside the window and slop: fires.
        router.tap(10, 3, jumpDouble, 3_300, 3_350, x = 300f + slop / 2f)
        verify(view, times(1)).pulseZoneTap(Binding.KEY_SPACE)
    }

    @Test fun doubleTapMouseButtonClicksOnceAndLongPressDoesNotCount() {
        val router = router()
        val config = ShooterQuadrant.defaults[1].withDoubleTap("MOUSE_MIDDLE_BUTTON")
        router.tap(1, 1, config, 0, 40, 10f, 10f)
        verify(pad, never()).sendMouseButton(any(), any())
        router.tap(2, 1, config, 120, 160, 10f, 10f)
        verify(pad, times(1)).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, true)
        verify(pad, times(1)).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, false)
        clearInvocations(pad)
        router.tap(3, 1, config, 1_000, 1_040, 10f, 10f)
        router.tap(4, 1, config, 1_100, 1_100 + ShooterQuadrantInput.TAP_TIMEOUT_MS + 1, 10f, 10f)
        verify(pad, never()).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, true)
    }

    @Test fun trackerTiming() {
        val tracker = QuadrantDoubleTap(50f)
        assertFalse(tracker.onTap(0, 0f, 0f, 0, 40))
        assertTrue(tracker.isPending(0))
        assertFalse(tracker.onTap(0, 0f, 0f, 45, 60)) // bounce faster than MIN_GAP_MS
        assertTrue(tracker.onTap(0, 10f, 10f, 60 + QuadrantDoubleTap.WINDOW_MS, 400))
        assertFalse(tracker.isPending(0))
        assertFalse(tracker.onTap(1, 0f, 0f, 0, 40))
        tracker.reset(1)
        assertFalse(tracker.onTap(1, 0f, 0f, 100, 140))
    }

    @Test fun singleAndDoubleTapAreMutuallyExclusiveAndPersist() {
        val single = ShooterQuadrant.defaults[0]
        assertEquals("MOUSE_RIGHT_BUTTON", single.singleTapBinding)
        assertEquals("NONE", single.doubleTapBinding)
        val double = single.withDoubleTap("KEY_SPACE")
        assertEquals(QuadrantTapTrigger.DOUBLE, double.activeTapTrigger)
        assertEquals("NONE", double.singleTapBinding)
        assertEquals("KEY_SPACE", double.doubleTapBinding)
        val back = double.withSingleTap("KEY_SPACE")
        assertEquals("KEY_SPACE", back.singleTapBinding)
        assertEquals("NONE", back.doubleTapBinding)
        assertEquals(null, back.copy(tap = "NONE").activeTapTrigger)

        val config = ShooterModeConfig(quadrantsEnabled = true, quadrants = ShooterQuadrant.defaults.mapIndexed { i, q ->
            if (i == 3) q.withDoubleTap("KEY_SPACE") else q
        })
        val restored = ShooterModeConfig.fromJson(config.toJson())
        assertEquals(config, restored)
        assertEquals(QuadrantTapTrigger.DOUBLE, restored.quadrants[3].tapTrigger)

        // Configs saved before double tap existed keep their single-tap bindings.
        val legacy = ShooterQuadrant.read(JSONArray("""[{"tap":"MOUSE_RIGHT_BUTTON","drag":"POINTER"},{},{},{"tap":"KEY_SPACE","drag":"RIGHT_STICK"}]"""))
        assertEquals(QuadrantTapTrigger.SINGLE, legacy[3].tapTrigger)
        assertEquals("KEY_SPACE", legacy[3].singleTapBinding)
        assertEquals(ShooterQuadrant.DEFAULT_SENSITIVITY, legacy[0].sensitivity, 0f)
        assertEquals(QuadrantTapTrigger.SINGLE,
            ShooterQuadrant.read(JSONArray("""[{"tapTrigger":"bogus"}]"""))[0].tapTrigger)
    }

    @Test fun upperQuadrantSensitivityScalesPointerMotionAndPersists() {
        val router = router()
        val q1 = ShooterQuadrant.defaults[0].copy(sensitivity = 2f)
        val q2 = ShooterQuadrant.defaults[1].copy(sensitivity = 0.5f)
        router.down(1, 100f, 10f, 0, 0, q1, true)
        router.move(1, 140f, 10f, 30)
        router.move(1, 150f, 20f, 50)
        router.cancel()
        verify(pad).movePointerFromLookThrough(80f, 0f)
        verify(pad).movePointerFromLookThrough(20f, 20f)
        clearInvocations(pad)
        router.down(2, 10f, 10f, 0, 1, q2, true)
        router.move(2, 50f, 10f, 30)
        router.cancel()
        verify(pad).movePointerFromLookThrough(20f, 0f)
        // Stick quadrants are not touchpads and ignore the setting.
        assertEquals(1f, ShooterQuadrantInput.sensitivity(ShooterQuadrant.defaults[3].copy(sensitivity = 3f)), 0f)
        assertEquals(2f, ShooterQuadrantInput.sensitivity(q1), 0f)

        val config = ShooterModeConfig(quadrants = listOf(q1, q2, ShooterQuadrant.defaults[2], ShooterQuadrant.defaults[3]))
        val restored = ShooterModeConfig.fromJson(config.toJson())
        assertEquals(2f, restored.quadrants[0].sensitivity, 0f)
        assertEquals(0.5f, restored.quadrants[1].sensitivity, 0f)
        val clamped = ShooterQuadrant.read(JSONArray("""[{"sensitivity":9},{"sensitivity":0.01},{"sensitivity":"x"}]"""))
        assertEquals(ShooterQuadrant.MAX_SENSITIVITY, clamped[0].sensitivity, 0f)
        assertEquals(ShooterQuadrant.MIN_SENSITIVITY, clamped[1].sensitivity, 0f)
        assertEquals(ShooterQuadrant.DEFAULT_SENSITIVITY, clamped[2].sensitivity, 0f)
    }

    @Test fun portraitTouchpadPathAlsoScales() {
        val router = router()
        router.setPortraitMouseHoldListener { _, _ -> }
        val q1 = ShooterQuadrant("NONE", QuadrantDrag.POINTER, sensitivity = 3f)
        router.down(1, 0f, 0f, 0, 0, q1, true)
        router.move(1, 80f, 0f, 30)
        router.cancel()
        val dx = org.mockito.kotlin.argumentCaptor<Float>()
        val dy = org.mockito.kotlin.argumentCaptor<Float>()
        verify(pad).movePointerFromTouchpad(dx.capture(), dy.capture(), any())
        // The hysteresis filter trims a few pixels, then the 3× quadrant gain applies.
        assertTrue(dx.firstValue > 80f * 2.5f)
        assertEquals(0f, dy.firstValue, 0f)
    }
}
