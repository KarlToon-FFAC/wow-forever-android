package com.winlator.widget

import android.content.Context
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import app.gamenative.data.ShooterModeConfig
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.ControlsProfile
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShooterZoneTapTest {
    @Test
    fun shortTapsFireOnReleaseButDraggingAndHoldingDoNot() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val keys = mutableListOf<Pair<Binding, Boolean>>()
        val axes = mutableListOf<Binding>()
        var pendingJumpUp: Runnable? = null
        val view = object : InputControlsView(ctx) {
            override fun postDelayed(action: Runnable, delayMillis: Long): Boolean {
                if (keys.lastOrNull() == (Binding.KEY_SPACE to true)) {
                    assertTrue(delayMillis in 40L..250L)
                    pendingJumpUp = action
                    return true
                }
                return super.postDelayed(action, delayMillis)
            }
            override fun handleInputEvent(binding: Binding, down: Boolean, offset: Float) {
                if (binding.isGamepad) axes += binding
                super.handleInputEvent(binding, down, offset)
            }
            override fun handleInputEvent(binding: Binding, down: Boolean) {
                if (binding.isKeyboard) keys += binding to down else super.handleInputEvent(binding, down)
            }
        }
        view.layout(0, 0, 600, 400)
        view.touchpadView = mockk(relaxed = true)
        view.setProfile(ControlsProfile(ctx, 4))
        val config = ShooterModeConfig(leftTapBinding = "KEY_NUM_LOCK", rightTapBinding = "KEY_SPACE", showRuntimeToggle = false)
        view.setShooterModeConfig(ShooterModeConfig.fromJson(config.toJson()))
        view.setContainerShooterMode(true)
        fun event(action: Int, x: Float, time: Long) {
            val ev = MotionEvent.obtain(0L, time, action, x, 120f, 0)
            try { view.onTouchEvent(ev) } finally { ev.recycle() }
        }
        event(MotionEvent.ACTION_DOWN, 450f, 10)
        assertTrue(keys.isEmpty())
        event(MotionEvent.ACTION_MOVE, 452f, 70)
        event(MotionEvent.ACTION_UP, 450f, 90)
        assertTrue(axes.isEmpty())
        assertEquals(listOf(Binding.KEY_SPACE to true), keys)
        requireNotNull(pendingJumpUp).run()
        event(MotionEvent.ACTION_DOWN, 100f, 100)
        event(MotionEvent.ACTION_UP, 100f, 190)
        assertEquals(listOf(Binding.KEY_SPACE to true, Binding.KEY_SPACE to false,
            Binding.KEY_NUM_LOCK to true, Binding.KEY_NUM_LOCK to false), keys)
        keys.clear()
        event(MotionEvent.ACTION_DOWN, 450f, 300)
        event(MotionEvent.ACTION_MOVE, 510f, 310)
        event(MotionEvent.ACTION_UP, 450f, 330)
        assertTrue(axes.isNotEmpty())
        event(MotionEvent.ACTION_DOWN, 100f, 400)
        event(MotionEvent.ACTION_UP, 100f, 900)
        event(MotionEvent.ACTION_DOWN, 450f, 920)
        event(MotionEvent.ACTION_CANCEL, 450f, 940)
        assertTrue(keys.isEmpty())
        event(MotionEvent.ACTION_DOWN, 100f, 1000)
        view.setRadialMenuOpen(true)
        view.setRadialMenuOpen(false)
        event(MotionEvent.ACTION_UP, 100f, 1050)
        view.setRadialMenuOpen(true)
        event(MotionEvent.ACTION_DOWN, 100f, 1100)
        view.setRadialMenuOpen(false)
        event(MotionEvent.ACTION_UP, 100f, 1150)
        assertTrue(keys.isEmpty())
        event(MotionEvent.ACTION_DOWN, 100f, 1200)
        event(MotionEvent.ACTION_UP, 100f, 1250)
        assertEquals(listOf(Binding.KEY_NUM_LOCK to true, Binding.KEY_NUM_LOCK to false), keys)

        // The same autorun -> jump sequence in the four-quadrant portrait router.
        view.setSeparateGameSurface(true)
        view.layout(0, 0, 600, 200)
        view.setShooterModeConfig(config.copy(quadrantsEnabled = true, quadrants =
            app.gamenative.data.ShooterQuadrant.defaults.mapIndexed { index, quadrant ->
                when (index) {
                    2 -> quadrant.copy(tap = "KEY_NUM_LOCK")
                    3 -> quadrant.copy(tap = "KEY_SPACE")
                    else -> quadrant
                }
            }))
        keys.clear(); axes.clear(); pendingJumpUp = null
        event(MotionEvent.ACTION_DOWN, 100f, 1300)
        event(MotionEvent.ACTION_UP, 100f, 1360)
        event(MotionEvent.ACTION_DOWN, 450f, 1500)
        event(MotionEvent.ACTION_MOVE, 453f, 1530)
        event(MotionEvent.ACTION_UP, 451f, 1560)
        assertEquals(listOf(Binding.KEY_NUM_LOCK to true, Binding.KEY_NUM_LOCK to false, Binding.KEY_SPACE to true), keys)
        requireNotNull(pendingJumpUp).run()
        assertEquals(Binding.KEY_SPACE to false, keys.last())
        assertEquals(4, keys.size)
        assertTrue(axes.isEmpty())
    }

    @Test
    fun holdingOneSideAllowsAnIndependentTapOnTheOtherSide() {
        val taps = ShooterZoneTaps(32f)
        taps.start(7, 30f, 20f, 5L, 0, Binding.KEY_NUM_LOCK, Binding.NONE)
        taps.start(4, 90f, 20f, 500L, 1, Binding.KEY_SPACE, Binding.NONE)
        assertEquals(Binding.KEY_SPACE, taps.finish(4, 90f, 20f, 560L, 8, false))
        assertEquals(Binding.NONE, taps.finish(7, 30f, 20f, 570L, 8, false))
    }
}
