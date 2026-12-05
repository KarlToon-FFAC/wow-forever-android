package app.gamenative.actionbar

import java.nio.IntBuffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class SoftKeyboardAssistTest {
    @After fun clear() { SoftKeyboardAssist.resetForTest() }

    private fun paint(focused: Boolean, seq: Int) {
        val w = SoftKeyboardFocusWire.OFFSET_X + SoftKeyboardFocusWire.CELLS * SoftKeyboardFocusWire.CELL + 8
        val h = 8
        val pixels = IntArray(w * h)
        val ox = SoftKeyboardFocusWire.OFFSET_X
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 0, 0x00FF00FF)
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 1, 0x0000FFFF)
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 2, 0x00FFFF00)
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 3, if (focused) 0x00FFFFFF else 0)
        val v = if (focused) (seq - 1).coerceIn(0, 34) else 0
        val d1 = v / 6
        val d2 = v % 6
        val check = (d1 + d2 + if (focused) 1 else 0) % 6
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 4, SoftKeyboardFocusWire.PALETTE[d1])
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 5, SoftKeyboardFocusWire.PALETTE[d2])
        SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 6, SoftKeyboardFocusWire.PALETTE[check])
        SoftKeyboardAssist.consumePixels(IntBuffer.wrap(pixels), w, h, w)
        ShadowLooper.idleMainLooper()
    }

    @Test fun risingFallingAndRetapWhileFocused() {
        val events = mutableListOf<Boolean>()
        SoftKeyboardAssist.listener = SoftKeyboardAssist.Listener { events.add(it) }
        paint(false, 0) // initial idle: no event
        paint(true, 1)  // focus gain → show
        paint(true, 1)  // same seq: ignore
        paint(true, 2)  // re-tap while focused → show again
        paint(false, 0) // focus loss → hide
        assertEquals(listOf(true, true, false), events)
    }
}
