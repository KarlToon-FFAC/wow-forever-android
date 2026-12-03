package com.winlator.inputcontrols

import com.winlator.widget.InputControlsView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ControlElementClickHapticsTest {
    private fun dpad(view: InputControlsView) = ControlElement(view).apply {
        setType(ControlElement.Type.D_PAD)
        setX(100)
        setY(100)
        setBindingAt(0, Binding.KEY_W)
        setBindingAt(1, Binding.KEY_D)
        setBindingAt(2, Binding.KEY_S)
        setBindingAt(3, Binding.KEY_A)
    }

    private fun viewMock() = mock<InputControlsView>().also { whenever(it.snappingSize).thenReturn(10) }

    @Test
    fun dpadFirstTouchLeavesTheTickToThePressHaptic() {
        val view = viewMock()
        assertTrue(dpad(view).handleTouchDown(1, 100f, 40f))
        verify(view, never()).performSelectionHaptic()
    }

    @Test
    fun dpadTicksLightlyWhenSlidingOntoANewDirection() {
        val view = viewMock()
        val element = dpad(view)
        element.handleTouchDown(1, 100f, 40f)   // up
        element.handleTouchMove(1, 160f, 100f)  // right: new direction
        verify(view, times(1)).performSelectionHaptic()
        element.handleTouchMove(1, 162f, 101f)  // same direction, jitter: silent
        verify(view, times(1)).performSelectionHaptic()
        element.handleTouchMove(1, 100f, 160f)  // down
        verify(view, times(2)).performSelectionHaptic()
        element.handleTouchMove(1, 100f, 100f)  // back to centre releases: silent
        verify(view, times(2)).performSelectionHaptic()
    }

    @Test
    fun sticksNeverTickWhileDragging() {
        val view = viewMock()
        val stick = ControlElement(view).apply {
            setType(ControlElement.Type.STICK)
            setX(100)
            setY(100)
        }
        stick.handleTouchDown(1, 100f, 100f)
        for (x in 100..160 step 10) stick.handleTouchMove(1, x.toFloat(), 100f)
        verify(view, never()).performSelectionHaptic()
        verify(view, never()).performTapHaptic()
    }
}
