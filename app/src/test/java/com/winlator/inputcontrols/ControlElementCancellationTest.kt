package com.winlator.inputcontrols

import com.winlator.widget.InputControlsView
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ControlElementCancellationTest {
    @Test
    fun releaseModePreviewsWithoutFiringThenExecutesOnceOrCancelsOnExit() {
        val view = mockk<InputControlsView>(relaxed = true)
        every { view.snappingSize } returns 10
        val timer = io.mockk.slot<Runnable>()
        every { view.postDelayed(capture(timer), any()) } returns true
        val key = ControlElement(view).apply {
            setX(50); setY(50); setBindingAt(0, Binding.KEY_A); isActivateOnRelease = true
        }
        assertTrue(key.handleTouchDown(2, 50f, 50f))
        timer.captured.run()
        verify { view.showButtonPreview(key) }
        verify(exactly = 0) { view.handleInputEvent(Binding.KEY_A, any()) }
        assertTrue(key.handleTouchUp(2))
        assertFalse(key.handleTouchUp(2))
        assertTrue(key.handleTouchDown(9, 50f, 50f))
        key.handleTouchMove(9, 500f, 500f)
        key.handleTouchMove(9, 50f, 50f)
        assertFalse(key.handleTouchUp(9))
        timer.captured.run()
        assertTrue(key.handleTouchDown(9, 50f, 50f))
        key.cancelForLayerChange()
        assertFalse(key.handleTouchUp(9))
        verify(exactly = 1) { view.showButtonPreview(key) }
        verify(exactly = 1) { view.handleInputEvent(Binding.KEY_A, true) }
        verify(exactly = 1) { view.handleInputEvent(Binding.KEY_A, false) }
    }

    @Test
    fun `cancelling a held button releases its binding without handling a normal up`() {
        val view = mockk<InputControlsView>(relaxed = true)
        every { view.snappingSize } returns 10
        val element = ControlElement(view).apply {
            setX(50)
            setY(50)
            setBindingAt(0, Binding.KEY_A)
        }

        assertTrue(element.handleTouchDown(7, 50f, 50f))
        assertTrue(element.cancelTouch())
        assertFalse(element.cancelTouch())

        verify(exactly = 1) { view.handleInputEvent(Binding.KEY_A, true) }
        verify(exactly = 1) { view.handleInputEvent(Binding.KEY_A, false) }
    }

    @Test
    fun `cancelling a selected toggle keeps its latched binding active`() {
        val view = mockk<InputControlsView>(relaxed = true)
        every { view.snappingSize } returns 10
        val element = ControlElement(view).apply {
            setX(50)
            setY(50)
            setBindingAt(0, Binding.KEY_A)
            setToggleSwitch(true)
            setSelected(true)
        }

        assertTrue(element.handleTouchDown(8, 50f, 50f))
        assertTrue(element.cancelTouch())

        assertTrue(element.isSelected)
        verify(exactly = 0) { view.handleInputEvent(Binding.KEY_A, true) }
        verify(exactly = 0) { view.handleInputEvent(Binding.KEY_A, false) }
    }

    @Test
    fun `hiding a layer releases an already latched button exactly once`() {
        val view = mockk<InputControlsView>(relaxed = true)
        every { view.snappingSize } returns 10
        val element = ControlElement(view).apply {
            setX(50)
            setY(50)
            setBindingAt(0, Binding.KEY_A)
            setToggleSwitch(true)
        }
        assertTrue(element.handleTouchDown(8, 50f, 50f))
        assertTrue(element.handleTouchUp(8))
        assertTrue(element.isSelected)
        element.cancelForLayerChange()
        element.cancelForLayerChange()

        assertFalse(element.isSelected)
        verify(exactly = 1) { view.handleInputEvent(Binding.KEY_A, true) }
        verify(exactly = 1) { view.handleInputEvent(Binding.KEY_A, false) }
    }

    @Test
    fun `cancelling a held multi-action button releases the entire combo`() {
        val view = mockk<InputControlsView>(relaxed = true)
        every { view.snappingSize } returns 10
        val combo = BindingCombo.fromBindings(listOf(Binding.KEY_CTRL_L, Binding.KEY_A))
        val element = ControlElement(view).apply {
            setX(50)
            setY(50)
            setBindingComboAt(0, combo)
        }

        assertTrue(element.handleTouchDown(9, 50f, 50f))
        assertTrue(element.cancelTouch())

        verify(exactly = 1) { view.handleInputEvent(combo, true) }
        verify(exactly = 1) { view.handleInputEvent(combo, false) }
    }
}
