package com.winlator.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.ControlLayer
import com.winlator.inputcontrols.ControlsProfile
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class InputControlsViewAutoRepeatTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val keys = mutableListOf<Boolean>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val view = object : InputControlsView(context) {
        // Detached views defer posts until attach; run them on the main looper like an attached view.
        override fun postDelayed(action: Runnable, delayMillis: Long) = mainHandler.postDelayed(action, delayMillis)
        override fun removeCallbacks(action: Runnable): Boolean { mainHandler.removeCallbacks(action); return true }
        override fun handleInputEvent(binding: Binding, down: Boolean) {
            if (binding == Binding.KEY_Q) keys += down else super.handleInputEvent(binding, down)
        }
        override fun getSnappingSize() = 10
        override fun isShown() = true
        override fun hasWindowFocus() = true
    }.apply { touchpadView = mockk(relaxed = true) }
    private val profile = ControlsProfile(context, 77)
    private var time = 1L

    private fun button(x: Int) = ControlElement(view).apply {
        setType(ControlElement.Type.BUTTON)
        setX(x); setY(400)
        setBindingAt(0, Binding.KEY_Q)
        controlLayer = ControlLayer.BASE
        profile.addElement(this)
    }

    private fun touch(action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(1L, time++, action, x, y, 0)
        view.onTouchEvent(event)
        event.recycle()
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun setUpView(): ControlElement {
        view.layout(0, 0, 1000, 800)
        val element = button(300).apply { isAutoRepeatEnabled = true; autoRepeatIntervalMs = 1000 }
        profile.name = "AutoRepeat"
        view.setProfile(profile)
        view.draw(Canvas(Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888)))
        return element
    }

    private fun lock(element: ControlElement) {
        touch(MotionEvent.ACTION_DOWN, 300f, 400f)
        idle(ControlElement.AUTO_REPEAT_LOCK_DELAY_MS + 10)
        assertTrue(element.isAutoRepeatLockBadgeShown)
        val center = element.autoRepeatLockCenter
        touch(MotionEvent.ACTION_MOVE, 300f, (400f + center.y) / 2)
        touch(MotionEvent.ACTION_MOVE, center.x, center.y)
        assertTrue(element.isAutoRepeatLockBadgeHot)
        // Lock badge is drawn on top while hot.
        view.draw(Canvas(Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888)))
        touch(MotionEvent.ACTION_UP, center.x, center.y)
        assertTrue(element.isAutoRepeatLocked)
        assertTrue(view.hasLockedAutoRepeat())
    }

    @Test
    fun touchFlowLocksFiresAndTapUnlocks() {
        val element = setUpView()
        lock(element)
        assertEquals(listOf(true, false), keys)
        view.draw(Canvas(Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888))) // golden glow path
        idle(3100)
        assertEquals(2 + 6, keys.size)
        touch(MotionEvent.ACTION_DOWN, 300f, 400f)
        touch(MotionEvent.ACTION_UP, 300f, 400f)
        assertFalse(element.isAutoRepeatLocked)
        val count = keys.size
        idle(5000)
        assertEquals(count, keys.size)
        assertEquals(keys.count { it }, keys.count { !it })
    }

    @Test
    fun editModeDetachAndProfileChangeStopAllAutoRepeats() {
        val element = setUpView()
        lock(element)
        view.setEditMode(true)
        assertFalse(element.isAutoRepeatLocked)
        view.setEditMode(false)
        idle(5000)
        assertEquals(2, keys.size)

        lock(element)
        view.stopAllAutoRepeats()
        assertFalse(view.hasLockedAutoRepeat())
        idle(5000)
        assertEquals(4, keys.size)

        lock(element)
        view.setProfile(ControlsProfile(context, 78))
        assertFalse(element.isAutoRepeatLocked)
        idle(5000)
        assertEquals(6, keys.size)
    }

    @Test
    fun releasingOffTheBadgeIsAnOrdinaryLongPress() {
        val element = setUpView()
        touch(MotionEvent.ACTION_DOWN, 300f, 400f)
        idle(800)
        assertTrue(element.isAutoRepeatLockBadgeShown)
        touch(MotionEvent.ACTION_UP, 300f, 400f)
        assertFalse(element.isAutoRepeatLocked)
        assertFalse(element.isAutoRepeatLockBadgeShown)
        idle(5000)
        assertEquals(listOf(true, false), keys)
    }

    @Test
    fun batchEditAppliesAutoRepeatToSelectedButtonsAndPersists() {
        view.layout(0, 0, 1000, 800)
        val one = button(120)
        val two = button(340).apply { autoRepeatIntervalMs = 2200 }
        val other = button(550)
        profile.name = "Batch"
        view.setProfile(profile)
        view.setEditMode(true)
        view.draw(Canvas(Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888)))
        view.setMultiSelecting(true)
        for (x in listOf(120f, 340f)) {
            touch(MotionEvent.ACTION_DOWN, x, 400f)
            touch(MotionEvent.ACTION_UP, x, 400f)
        }
        assertEquals(listOf(one, two), view.selectedButtons)
        assertTrue(view.applyButtonProperties(null, null, null, null, true, 2700))
        assertFalse(other.isAutoRepeatEnabled)
        // Only toggling support keeps each button's own interval.
        assertTrue(view.applyButtonProperties(null, .5f, null, null, null, null))
        view.setMultiSelecting(false)
        profile.loadElements(view)
        val loaded = profile.elements
        assertEquals(3, loaded.size)
        for (button in loaded.take(2)) {
            assertTrue(button.isAutoRepeatEnabled)
            assertEquals(2700, button.autoRepeatIntervalMs)
            assertEquals(.5f, button.buttonOpacity, .0001f)
        }
        assertFalse(loaded[2].isAutoRepeatEnabled)
        assertEquals(ControlElement.DEFAULT_AUTO_REPEAT_INTERVAL_MS, loaded[2].autoRepeatIntervalMs)
        assertEquals(ControlElement.AutoRepeatLockMode.REPEAT, loaded[0].autoRepeatLockMode)
        assertEquals(ControlElement.AutoRepeatLockMode.REPEAT, loaded[2].autoRepeatLockMode)
    }

    @Test
    fun batchEditAppliesHoldModeAndTenthSecondInterval() {
        view.layout(0, 0, 1000, 800)
        val one = button(120).apply { autoRepeatIntervalMs = 1800 }
        val two = button(340)
        val other = button(550).apply {
            isAutoRepeatEnabled = true
            autoRepeatLockMode = ControlElement.AutoRepeatLockMode.HOLD
        }
        profile.name = "BatchHold"
        view.setProfile(profile)
        view.setEditMode(true)
        view.draw(Canvas(Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888)))
        view.setMultiSelecting(true)
        for (x in listOf(120f, 340f)) {
            touch(MotionEvent.ACTION_DOWN, x, 400f)
            touch(MotionEvent.ACTION_UP, x, 400f)
        }
        assertEquals(listOf(one, two), view.selectedButtons)
        assertTrue(view.applyButtonProperties(null, null, null, null, true, 100, ControlElement.AutoRepeatLockMode.REPEAT))
        assertTrue(view.applyButtonProperties(null, null, null, null, true, null, ControlElement.AutoRepeatLockMode.HOLD))
        assertEquals(ControlElement.AutoRepeatLockMode.HOLD, other.autoRepeatLockMode)
        view.setMultiSelecting(false)
        // Re-select and apply only opacity, leaving lock settings alone.
        view.setEditMode(true)
        view.setMultiSelecting(true)
        for (x in listOf(120f, 340f)) {
            touch(MotionEvent.ACTION_DOWN, x, 400f)
            touch(MotionEvent.ACTION_UP, x, 400f)
        }
        assertTrue(view.applyButtonProperties(null, .4f, null, null, null, null, null))
        view.setMultiSelecting(false)
        profile.loadElements(view)
        val loaded = profile.elements
        assertEquals(3, loaded.size)
        for (button in loaded.take(2)) {
            assertTrue(button.isAutoRepeatEnabled)
            assertEquals(ControlElement.AutoRepeatLockMode.HOLD, button.autoRepeatLockMode)
            assertEquals(100, button.autoRepeatIntervalMs)
            assertEquals(.4f, button.buttonOpacity, .0001f)
        }
        assertTrue(loaded[2].isAutoRepeatEnabled)
        assertEquals(ControlElement.AutoRepeatLockMode.HOLD, loaded[2].autoRepeatLockMode)
        assertEquals(ControlElement.DEFAULT_AUTO_REPEAT_INTERVAL_MS, loaded[2].autoRepeatIntervalMs)
    }

    @Test
    fun holdModeKeepsKeyDownUntilUnlockAndStopsOnFocusLossOrHide() {
        val element = setUpView()
        element.autoRepeatLockMode = ControlElement.AutoRepeatLockMode.HOLD
        lock(element)
        assertEquals(listOf(true), keys)
        view.draw(Canvas(Bitmap.createBitmap(1000, 800, Bitmap.Config.ARGB_8888)))
        idle(3000)
        assertEquals(listOf(true), keys)
        touch(MotionEvent.ACTION_DOWN, 300f, 400f)
        touch(MotionEvent.ACTION_UP, 300f, 400f)
        assertFalse(element.isAutoRepeatLocked)
        assertEquals(listOf(true, false), keys)

        lock(element)
        view.onWindowFocusChanged(false)
        assertFalse(element.isAutoRepeatLocked)
        assertEquals(listOf(true, false, true, false), keys)

        view.onWindowFocusChanged(true)
        lock(element)
        view.hideProfileForOverlay()
        assertFalse(element.isAutoRepeatLocked)
        assertEquals(listOf(true, false, true, false, true, false), keys)
        assertEquals(keys.count { it }, keys.count { !it })
    }
}
