package app.gamenative.actionbar

import java.nio.IntBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftKeyboardFocusWireTest {
    private fun paintState(focused: Boolean, seq: Int): Pair<IntArray, Int> {
        val w = SoftKeyboardFocusWire.OFFSET_X + SoftKeyboardFocusWire.CELLS * SoftKeyboardFocusWire.CELL + 8
        val h = 8
        val pixels = IntArray(w * h)
        val ox = SoftKeyboardFocusWire.OFFSET_X
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 0, 0x00FF00FF) // magenta
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 1, 0x0000FFFF) // cyan
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 2, 0x00FFFF00) // yellow
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 3, if (focused) 0x00FFFFFF else 0)
        val v = if (focused) (seq - 1).coerceIn(0, 34) else 0
        val d1 = v / 6
        val d2 = v % 6
        val check = (d1 + d2 + if (focused) 1 else 0) % 6
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 4, SoftKeyboardFocusWire.PALETTE[d1])
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 5, SoftKeyboardFocusWire.PALETTE[d2])
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 6, SoftKeyboardFocusWire.PALETTE[check])
        return pixels to w
    }

    @Test fun decode_focusedAndIdleWithSeq() {
        val (focusedPixels, w) = paintState(true, 1)
        val focused = SoftKeyboardFocusWire.decode(IntBuffer.wrap(focusedPixels), w, 8, w)
        assertNotNull(focused)
        assertTrue(focused!!.focused)
        assertEquals(1, focused.seq)

        val (idlePixels, w2) = paintState(false, 0)
        val idle = SoftKeyboardFocusWire.decode(IntBuffer.wrap(idlePixels), w2, 8, w2)
        assertNotNull(idle)
        assertFalse(idle!!.focused)
        assertEquals(0, idle.seq)
    }

    @Test fun decode_retapSeq() {
        val (p, w) = paintState(true, 12)
        val state = SoftKeyboardFocusWire.decode(IntBuffer.wrap(p), w, 8, w)
        assertEquals(12, state!!.seq)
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
