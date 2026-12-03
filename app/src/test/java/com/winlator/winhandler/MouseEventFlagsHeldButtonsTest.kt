package com.winlator.winhandler

import org.junit.Assert.assertEquals
import org.junit.Test

class MouseEventFlagsHeldButtonsTest {
    @Test fun tracksWin32ButtonsSentByTheRelativePath() {
        var held = 0
        held = MouseEventFlags.updateHeldButtons(held, MouseEventFlags.RIGHTDOWN)
        assertEquals(MouseEventFlags.RIGHTDOWN, held)
        held = MouseEventFlags.updateHeldButtons(held, MouseEventFlags.MOVE)
        assertEquals("a move keeps the button", MouseEventFlags.RIGHTDOWN, held)
        held = MouseEventFlags.updateHeldButtons(held, MouseEventFlags.LEFTDOWN)
        assertEquals(MouseEventFlags.RIGHTDOWN or MouseEventFlags.LEFTDOWN, held)
        held = MouseEventFlags.updateHeldButtons(held, MouseEventFlags.RIGHTUP)
        assertEquals(MouseEventFlags.LEFTDOWN, held)
        held = MouseEventFlags.updateHeldButtons(held, MouseEventFlags.LEFTUP)
        assertEquals(0, held)
        held = MouseEventFlags.updateHeldButtons(held, MouseEventFlags.MIDDLEDOWN)
        held = MouseEventFlags.updateHeldButtons(held, MouseEventFlags.MIDDLEUP or MouseEventFlags.WHEEL)
        assertEquals(0, held)
    }
}
