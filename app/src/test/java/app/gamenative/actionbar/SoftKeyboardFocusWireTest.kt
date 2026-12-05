package app.gamenative.actionbar

import java.nio.IntBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftKeyboardFocusWireTest {
    @Test fun decode_focusedAndIdle() {
        val w = SoftKeyboardFocusWire.OFFSET_X + SoftKeyboardFocusWire.CELLS * SoftKeyboardFocusWire.CELL + 8
        val h = 8
        val pixels = IntArray(w * h)
        val ox = SoftKeyboardFocusWire.OFFSET_X
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 0, 0x00FF00FF) // magenta
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 1, 0x0000FFFF) // cyan
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 2, 0x00FFFF00) // yellow
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 3, 0x00FFFFFF) // white = focused
        val buf = IntBuffer.wrap(pixels)
        val focused = SoftKeyboardFocusWire.decode(buf, w, h, w)
        assertNotNull(focused)
        assertTrue(focused!!.focused)

        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 3, 0x00000000)
        val idle = SoftKeyboardFocusWire.decode(IntBuffer.wrap(pixels), w, h, w)
        assertNotNull(idle)
        assertFalse(idle!!.focused)
    }

    @Test fun offset_isPastNavStrip() {
        assertEquals(
            NavRequestWire.OFFSET_X + NavRequestWire.CELLS * NavRequestWire.CELL,
            SoftKeyboardFocusWire.OFFSET_X,
        )
    }

    @Test fun decode_rejectsBrokenSignature() {
        val w = SoftKeyboardFocusWire.OFFSET_X + SoftKeyboardFocusWire.CELLS * SoftKeyboardFocusWire.CELL + 8
        val pixels = IntArray(w * 8)
        assertNull(SoftKeyboardFocusWire.decode(IntBuffer.wrap(pixels), w, 8, w))
    }
}
