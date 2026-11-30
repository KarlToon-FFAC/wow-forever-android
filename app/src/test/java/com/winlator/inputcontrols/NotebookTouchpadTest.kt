package com.winlator.inputcontrols

import android.content.Context
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import com.winlator.widget.InputControlsView
import com.winlator.widget.TouchpadView
import com.winlator.xserver.Pointer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NotebookTouchpadTest {
    @Test
    fun movementButtonsAndWheelKeepSeparateFingerOwnership() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val surface = mock<TouchpadView>()
        val view = mock<InputControlsView>()
        whenever(view.context).thenReturn(context)
        whenever(view.resources).thenReturn(context.resources)
        whenever(view.touchpadView).thenReturn(surface)
        val panel = NotebookTouchpad(view)
        val rect = Rect(0, 0, 1000, 500)
        assertTrue(panel.down(rect, 3, 670f, 470f))
        assertTrue(panel.down(rect, 5, 350f, 200f))
        panel.move(5, 375f, 230f)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_RIGHT, true)
        verify(surface).movePointerFromLookThrough(25f, 30f)
        panel.up(5)
        verify(surface, never()).sendMouseButton(Pointer.Button.BUTTON_RIGHT, false)
        panel.down(rect, 7, 930f, 320f)
        panel.move(7, 930f, 50f)
        verify(surface).sendWheelTicks(org.mockito.ArgumentMatchers.intThat { it > 0 })
        panel.up(7)
        panel.cancel()
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_RIGHT, false)
        verify(surface, never()).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, true)
        panel.down(rect, 8, 920f, 155f)
        panel.up(8)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, true)
        verify(surface).sendMouseButton(Pointer.Button.BUTTON_MIDDLE, false)
    }
}
