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

    @Test fun decode_rejectsColoredFocusCell() {
        val w = 128
        val h = 8
        val pixels = IntArray(w * h)
        val ox = w - 9
        // Signature [M, C, Y], colored cell 3 (red, sig=4, neither black=0 nor white=7), valid d1/d2/check for focused=false
        val colors = intArrayOf(0xFF00FF, 0x00FFFF, 0xFFFF00, 0xFF0000, 0xFF0000, 0xFF0000, 0xFF0000)
        for (i in colors.indices) SoftKeyboardFocusWire.paintCell1x1(pixels, w, ox, 1, i, colors[i])
        assertNull(SoftKeyboardFocusWire.decode(IntBuffer.wrap(pixels), w, h, w))
    }

    @Test fun decode_usesHintRightXOnPaddedFramebuffer() {
        val paddedW = 400
        val gridRight = 320
        val h = 10
        val pixels = IntArray(paddedW * h)
        val ox = gridRight - 9
        val seq = 9
        val v = seq - 1
        val d1 = v / 6
        val d2 = v % 6
        val check = (d1 + d2 + 1) % 6
        val colors = intArrayOf(
            0xFF00FF, 0x00FFFF, 0xFFFF00, 0xFFFFFF,
            SoftKeyboardFocusWire.PALETTE[d1], SoftKeyboardFocusWire.PALETTE[d2], SoftKeyboardFocusWire.PALETTE[check],
        )
        for (y in 1..2) for (i in colors.indices) {
            SoftKeyboardFocusWire.paintCell1x1(pixels, paddedW, ox, y, i, colors[i])
        }
        val state = SoftKeyboardFocusWire.decode(IntBuffer.wrap(pixels), paddedW, h, paddedW, hintRightX = gridRight)
        assertNotNull(state)
        assertTrue(state!!.focused)
        assertEquals(seq, state.seq)
    }

    @Test fun decode_coexistsWithNavStripAcrossAllKindsAndSeqs() {
        val navKindRgb = intArrayOf(0x000000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF0000, 0x00FFFF, 0xFF00FF)
        val w = 128
        val h = 10
        val kbOx = w - 9
        fun maybeSwap(rgb: Int, swap: Boolean) =
            if (swap) ((rgb and 0xFF) shl 16) or (rgb and 0xFF00) or ((rgb ushr 16) and 0xFF) else rgb

        // Check both new layout (-18 -> w-26) and legacy tight layout (-10 -> w-18, plus 0px-gap w-17).
        for (navOx in intArrayOf(w - 26, w - 18, w - 17)) {
            for (swap in booleanArrayOf(false, true)) {
                for (navKind in 0..6) {
                    for (navSeq in 1..NavRequestWire.SEQ_MOD) {
                        for ((kbFocused, kbSeq) in listOf(true to 1, true to 35, false to 0)) {
                            val pixels = IntArray(w * h)
                            val nv = navSeq - 1
                            val nd1 = nv / 6
                            val nd2 = nv % 6
                            val nchk = (nd1 + nd2 + navKind) % 6
                            val navColors = intArrayOf(
                                0x00FFFF, 0xFF0000, 0xFFFFFF, 0xFF00FF,
                                navKindRgb[navKind],
                                SoftKeyboardFocusWire.PALETTE[nd1],
                                SoftKeyboardFocusWire.PALETTE[nd2],
                                SoftKeyboardFocusWire.PALETTE[nchk],
                            )
                            val kv = if (kbFocused) kbSeq - 1 else 0
                            val kd1 = kv / 6
                            val kd2 = kv % 6
                            val kchk = (kd1 + kd2 + if (kbFocused) 1 else 0) % 6
                            val kbColors = intArrayOf(
                                0xFF00FF, 0x00FFFF, 0xFFFF00,
                                if (kbFocused) 0xFFFFFF else 0x000000,
                                SoftKeyboardFocusWire.PALETTE[kd1],
                                SoftKeyboardFocusWire.PALETTE[kd2],
                                SoftKeyboardFocusWire.PALETTE[kchk],
                            )
                            for (y in 1..2) {
                                for (i in navColors.indices) {
                                    NavRequestWire.paintCell1x1(pixels, w, navOx, y, i, maybeSwap(navColors[i], swap))
                                }
                                for (i in kbColors.indices) {
                                    SoftKeyboardFocusWire.paintCell1x1(pixels, w, kbOx, y, i, maybeSwap(kbColors[i], swap))
                                }
                            }
                            val buf = IntBuffer.wrap(pixels)
                            val kb = SoftKeyboardFocusWire.decode(buf, w, h, w, swappedHint = swap)
                            assertNotNull("kb null at navOx=$navOx swap=$swap kind=$navKind seq=$navSeq", kb)
                            assertEquals("kb focused mismatch at navOx=$navOx kind=$navKind seq=$navSeq", kbFocused, kb!!.focused)
                            assertEquals("kb seq mismatch at navOx=$navOx kind=$navKind seq=$navSeq", kbSeq, kb.seq)

                            val nav = NavRequestWire.decode(buf, w, h, w, swappedHint = swap)
                            assertNotNull("nav null at navOx=$navOx swap=$swap kind=$navKind seq=$navSeq", nav)
                            assertEquals(navSeq, nav!!.seq)
                            assertEquals(navKind, nav.kind)
                        }
                    }
                }
            }
        }
    }
}
