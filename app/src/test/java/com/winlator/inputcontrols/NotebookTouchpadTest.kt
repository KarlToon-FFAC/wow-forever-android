package com.winlator.inputcontrols

import android.content.Context
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.hypot
import androidx.test.core.app.ApplicationProvider
import com.winlator.widget.InputControlsView
import com.winlator.widget.TouchpadView
import com.winlator.xserver.Pointer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.floatThat
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NotebookTouchpadTest {
    @Test
    fun standaloneWheelUsesTheWholeStripAndKeepsTheFingerOutsideItsBounds() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val surface = mock<TouchpadView>()
        val view = mock<InputControlsView>()
        whenever(view.context).thenReturn(context)
        whenever(view.resources).thenReturn(context.resources)
        whenever(view.snappingSize).thenReturn(10)
        whenever(view.maxWidth).thenReturn(1000)
        whenever(view.maxHeight).thenReturn(600)
        whenever(view.touchpadView).thenReturn(surface)
        val wheel = ControlElement(view).apply {
            type = ControlElement.Type.MOUSE_WHEEL; setX(100); setY(100); setScale(1.5f)
        }
        val x = wheel.boundingBox.left + 1f
        assertFalse(wheel.handleTouchDown(2, x - 20, 100f))
        assertTrue(wheel.handleTouchDown(4, x, 100f))
        assertEquals(4, wheel.currentPointerId)
        wheel.handleTouchMove(4, x - 60, -100f)
        wheel.finishNotebookTouch(4, x - 60, 200f, false)
        verify(surface).sendWheelTicks(org.mockito.ArgumentMatchers.intThat { it > 0 })
        verify(surface).sendWheelTicks(org.mockito.ArgumentMatchers.intThat { it < 0 })
        verify(surface, never()).sendMouseButton(any(), any())
        assertTrue(wheel.handleTouchDown(5, x, 100f))
        assertTrue(wheel.finishNotebookTouch(5, x, 100f, true))
        verify(surface, never()).sendMouseButton(any(), any())
        assertTrue(wheel.handleTouchDown(6, x, 100f))
        assertTrue(wheel.finishNotebookTouch(6, x, 100f, false))
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, true)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, false)
        verify(surface, never()).sendSwipeWheelTicks(any())
        assertEquals("MOUSE_WHEEL", wheel.toJSONObject().getString("type"))
    }

    @Test
    fun movementButtonsAndWheelKeepSeparateFingerOwnership() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val surface = mock<TouchpadView>()
        val view = mock<InputControlsView>()
        whenever(view.context).thenReturn(context)
        whenever(view.resources).thenReturn(context.resources)
        whenever(view.touchpadView).thenReturn(surface)
        val element = ControlElement(view)
        val panel = NotebookTouchpad(view, element)
        val rect = Rect(0, 0, 1000, 500)
        assertTrue(panel.down(rect, 3, 670f, 470f))
        assertTrue(panel.down(rect, 5, 350f, 200f))
        val radius = 2f * context.resources.displayMetrics.density
        panel.move(5, 350f + radius / 2f, 200f, 1f)
        verify(surface, never()).movePointerFromTouchpad(any(), any(), any())
        panel.move(5, 375f, 230f, 1f)
        val movementFraction = 1f - radius / hypot(25f, 30f)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_RIGHT, true)
        verify(surface).movePointerFromTouchpad(
            floatThat { abs(it - 25f * movementFraction) < .001f },
            floatThat { abs(it - 30f * movementFraction) < .001f }, any(),
        )
        panel.up(5)
        verify(surface, never()).sendMouseButton(Pointer.Button.BUTTON_RIGHT, false)
        panel.down(rect, 7, 930f, 320f)
        panel.move(7, 930f, 50f, 1f)
        verify(surface).sendWheelTicks(org.mockito.ArgumentMatchers.intThat { it > 0 })
        panel.move(7, 930f, 320f, 1f)
        verify(surface).sendWheelTicks(org.mockito.ArgumentMatchers.intThat { it < 0 })
        verify(surface, never()).sendSwipeWheelTicks(any())
        panel.up(7)
        panel.cancel()
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_RIGHT, false)
        verify(surface, never()).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, true)
        verify(surface, never()).sendMouseButton(Pointer.Button.BUTTON_LEFT, true)
        panel.down(rect, 9, 300f, 180f)
        panel.move(9, 301f, 181f, 3f)
        panel.up(9)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_LEFT, true)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_LEFT, false)
        clearInvocations(surface)
        panel.down(rect, 9, 300f, 180f)
        panel.move(9, 340f, 200f, .5f)
        panel.move(9, 300f, 180f, .5f)
        panel.up(9)
        val halfMovementFraction = .5f * (1f - radius / hypot(40f, 20f))
        verify(surface).movePointerFromTouchpad(
            floatThat { abs(it - 40f * halfMovementFraction) < .001f },
            floatThat { abs(it - 20f * halfMovementFraction) < .001f }, any(),
        )
        panel.down(rect, 9, 300f, 180f)
        panel.cancelPointer(9)
        // The second contact after a click starts a left drag and releases exactly once.
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_LEFT, true)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_LEFT, false)
        clearInvocations(surface)
        panel.down(rect, 2, 120f, 450f)
        panel.move(2, 120f, 450f + radius / 2f, 1f)
        verify(surface, never()).movePointerFromTouchpad(any(), any(), any())
        panel.move(2, 160f, 450f, 1f)
        panel.cancel()
        inOrder(surface) {
            verify(surface).sendMouseButton(Pointer.Button.BUTTON_LEFT, true)
            verify(surface).movePointerFromTouchpad(eq(40f - radius), eq(0f), any())
            verify(surface).sendMouseButton(Pointer.Button.BUTTON_LEFT, false)
        }
        panel.down(rect, 8, 920f, 155f)
        panel.up(8)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, true)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, false)

        element.scale = .8f
        clearInvocations(surface)
        panel.down(rect, 10, 710f, 250f)
        panel.up(10)
        panel.down(rect, 11, 320f, 310f)
        panel.up(11)
        panel.down(rect, 12, 360f, 310f)
        panel.up(12)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, true)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_LEFT, true)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_RIGHT, true)
    }
}
