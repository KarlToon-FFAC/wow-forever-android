package com.winlator.xserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * WoW's autorun is bound to Num Lock. Wine (winex11 keyboard.c, update_lock_state) compares the
 * Num Lock bit of every X KeyPress/KeyRelease state with its own Windows toggle and, when they
 * differ, injects a synthetic VK_NUMLOCK press+release before the real key. These tests drive the
 * X keyboard exactly like the on-screen controls do and replay Wine's check on the events.
 */
@RunWith(RobolectricTestRunner::class)
class KeyboardLockModifierTest {
    private val numLock = XKeycode.KEY_NUM_LOCK.id
    private val capsLock = XKeycode.KEY_CAPS_LOCK.id

    /** Minimal replica of Wine's lock-state reconciliation plus WoW's TOGGLEAUTORUN binding. */
    private class WineAndWow(private val keyboard: Keyboard) : Keyboard.OnKeyboardListener {
        val numLockMask: Long = wineNumLockMask()
        var windowsNumLockToggle = false
        var autorun = false
        var phantomNumLocks = 0

        override fun onKeyPress(keycode: Byte, keysym: Int, autoRepeat: Boolean) = onEvent(keycode, true)
        override fun onKeyRelease(keycode: Byte) = onEvent(keycode, false)

        private fun onEvent(keycode: Byte, press: Boolean) {
            val state = keyboard.modifiersMask.bits // X sends the state from before this event.
            val xNumLockOn = (state and numLockMask) != 0L
            if (keycode != XKeycode.KEY_NUM_LOCK.id && xNumLockOn != windowsNumLockToggle) {
                phantomNumLocks++
                numLockKeyDown()
            }
            if (keycode == XKeycode.KEY_NUM_LOCK.id && press) numLockKeyDown()
        }

        private fun numLockKeyDown() {
            windowsNumLockToggle = !windowsNumLockToggle
            autorun = !autorun
        }

        companion object {
            /** Same derivation as Wine's X11DRV_InitKeyboard: the modifier slot holding Num_Lock. */
            fun wineNumLockMask(): Long {
                val map = Keyboard.getModifierMap()
                val perModifier = Keyboard.KEYCODES_PER_MODIFIER.toInt()
                val index = map.indexOf(XKeycode.KEY_NUM_LOCK.id)
                return if (index < 0) 0L else 1L shl (index / perModifier)
            }
        }
    }

    private val keyboard = Keyboard(null)
    private val game = WineAndWow(keyboard).also { keyboard.addOnKeyboardListener(it) }

    private fun tap(key: XKeycode) {
        keyboard.setKeyPress(key.id, 0, true)
        keyboard.setKeyRelease(key.id)
    }

    @Test
    fun modifierMapPublishesNumLockOnMod2AndCapsLockOnLock() {
        val map = Keyboard.getModifierMap()
        assertEquals(8 * Keyboard.KEYCODES_PER_MODIFIER, map.size)
        assertEquals(0, map.size % 4) // GetModifierMapping reply length is in 4-byte units.
        assertEquals(Keyboard.getModifierFlag(numLock).toLong(), WineAndWow.wineNumLockMask())
        assertEquals(capsLock, map[1 * Keyboard.KEYCODES_PER_MODIFIER])
        assertEquals(XKeycode.KEY_SHIFT_L.id, map[0])
    }

    @Test
    fun numLockStaysLatchedAfterReleaseAndClearsOnNextPress() {
        tap(XKeycode.KEY_NUM_LOCK)
        assertTrue(keyboard.modifiersMask.isSet(16))
        tap(XKeycode.KEY_NUM_LOCK)
        assertFalse(keyboard.modifiersMask.isSet(16))
    }

    @Test
    fun repeatedPressWhileHeldDoesNotToggleAgain() {
        keyboard.setKeyPress(numLock, 0, true)
        keyboard.setKeyPress(numLock, 0, true)
        keyboard.setKeyRelease(numLock)
        assertTrue(keyboard.modifiersMask.isSet(16))
    }

    @Test
    fun capsLockIsLatchedButShiftStaysMomentary() {
        tap(XKeycode.KEY_CAPS_LOCK)
        assertTrue(keyboard.modifiersMask.isSet(2))
        keyboard.setKeyPress(XKeycode.KEY_SHIFT_L.id, 0, true)
        assertTrue(keyboard.modifiersMask.isSet(1))
        keyboard.setKeyRelease(XKeycode.KEY_SHIFT_L.id)
        assertFalse(keyboard.modifiersMask.isSet(1))
        assertTrue(keyboard.modifiersMask.isSet(2))
    }

    @Test
    fun jumpTabAndOtherSimulatedKeysDoNotInterruptAutorun() {
        tap(XKeycode.KEY_NUM_LOCK)
        assertTrue(game.autorun)
        tap(XKeycode.KEY_SPACE)
        tap(XKeycode.KEY_TAB)
        tap(XKeycode.KEY_1)
        keyboard.setKeyPress(XKeycode.KEY_SHIFT_L.id, 0, true)
        keyboard.setKeyRelease(XKeycode.KEY_SHIFT_L.id)
        assertTrue(game.autorun)
        assertEquals(0, game.phantomNumLocks)
        tap(XKeycode.KEY_NUM_LOCK)
        assertFalse(game.autorun)
    }

    @Test
    fun keyAfterAutorunEndedWithoutNumLockDoesNotRestartAutorun() {
        tap(XKeycode.KEY_NUM_LOCK)
        // Autorun ends inside the game without any X key event (gamepad-stick movement,
        // both mouse buttons, a loading screen ...): Wine's Num Lock toggle stays on.
        game.autorun = false
        tap(XKeycode.KEY_TAB)
        tap(XKeycode.KEY_SPACE)
        assertFalse(game.autorun)
        assertEquals(0, game.phantomNumLocks)
        tap(XKeycode.KEY_NUM_LOCK)
        assertTrue(game.autorun)
    }
}
