package com.winlator.inputcontrols

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GamepadStateTest {
    @Test
    fun `copying gyro target preserves centered other stick and held controls`() {
        val profileState = GamepadState().apply {
            thumbLX = 0.75f
            thumbLY = -0.5f
        }
        val physicalState = GamepadState().apply {
            thumbLX = 0f
            thumbLY = 0f
            triggerL = 0.6f
            dpad[0] = true
            setPressed(ExternalController.IDX_BUTTON_A.toInt(), true)
        }

        assertTrue(profileState.updateThumbstick(true, 0.2f, -0.3f))
        physicalState.copyThumbstick(profileState, true)

        assertEquals(0f, physicalState.thumbLX, 0f)
        assertEquals(0f, physicalState.thumbLY, 0f)
        assertEquals(0.2f, physicalState.thumbRX, 0f)
        assertEquals(-0.3f, physicalState.thumbRY, 0f)
        assertEquals(0.6f, physicalState.triggerL, 0f)
        assertTrue(physicalState.dpad[0])
        assertTrue(physicalState.isPressed(ExternalController.IDX_BUTTON_A.toInt()))
    }

    @Test
    fun `stick change detection uses serialized axis precision and retains latest float`() {
        val state = GamepadState()
        val subUnitValue = 0.25f / Short.MAX_VALUE

        assertFalse(state.updateThumbstick(true, subUnitValue, 0f))
        assertEquals(subUnitValue, state.thumbRX, 0f)
        assertTrue(state.updateThumbstick(true, 2f / Short.MAX_VALUE, 0f))
        assertTrue(state.updateThumbstick(true, 0f, 0f))
        assertFalse(state.updateThumbstick(true, 0f, 0f))
    }

    @Test
    fun `held sticks are written centred while buttons and triggers still pass`() {
        val state = GamepadState().apply {
            thumbLX = 0.5f; thumbRY = -0.75f; triggerR = 1f
            setPressed(ExternalController.IDX_BUTTON_A.toInt(), true)
        }
        assertTrue(state.sticksDeflected(0.02f))
        val real = java.nio.ByteBuffer.allocate(16).also { state.writeTo(it) }
        val held = java.nio.ByteBuffer.allocate(16).also { state.writeTo(it, true) }
        assertEquals(real.position(), held.position())
        assertEquals(real.getShort(0), held.getShort(0))                // buttons
        for (axis in 0 until 4) assertEquals(0.toShort(), held.getShort(3 + axis * 2))
        assertEquals(GamepadState.encodeThumbAxis(0.5f), real.getShort(3))
        assertEquals(real.get(11), held.get(11)); assertEquals(real.get(12), held.get(12))   // triggers
        assertFalse(GamepadState().sticksDeflected(0.02f))
        assertFalse(GamepadState().apply { thumbRX = 0.01f }.sticksDeflected(0.02f))
    }
}
