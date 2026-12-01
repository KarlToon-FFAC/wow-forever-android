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
        val view = object : InputControlsView(ctx) {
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
    }

    @Test
    fun holdingOneSideAllowsAnIndependentTapOnTheOtherSide() {
        val taps = ShooterZoneTaps()
        taps.start(7, 30f, 20f, 5L, Binding.KEY_NUM_LOCK)
        taps.start(4, 90f, 20f, 500L, Binding.KEY_SPACE)
        assertEquals(Binding.KEY_SPACE, taps.finish(4, 90f, 20f, 560L, 8, false))
        assertEquals(Binding.NONE, taps.finish(7, 30f, 20f, 570L, 8, false))
    }
}
