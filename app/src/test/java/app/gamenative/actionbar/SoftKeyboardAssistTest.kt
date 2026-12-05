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

    @Test fun risingAndFallingEdgesNotifyOnceEach() {
        val events = mutableListOf<Boolean>()
        SoftKeyboardAssist.listener = SoftKeyboardAssist.Listener { events.add(it) }
        val w = SoftKeyboardFocusWire.OFFSET_X + SoftKeyboardFocusWire.CELLS * SoftKeyboardFocusWire.CELL + 8
        val h = 8
        val pixels = IntArray(w * h)
        val ox = SoftKeyboardFocusWire.OFFSET_X
        fun paint(focused: Boolean) {
            SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 0, 0x00FF00FF)
            SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 1, 0x0000FFFF)
            SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 2, 0x00FFFF00)
            SoftKeyboardFocusWire.paintCell(pixels, w, ox, 0, 3, if (focused) 0x00FFFFFF else 0)
            SoftKeyboardAssist.consumePixels(IntBuffer.wrap(pixels), w, h, w)
            ShadowLooper.idleMainLooper()
        }
        paint(false) // initial idle: no event
        paint(true)
        paint(true)
        paint(false)
        assertEquals(listOf(true, false), events)
    }
}
