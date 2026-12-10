package app.gamenative.actionbar

import java.nio.IntBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavRequestWireTest {
    private val palette = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF)
    private val kindRgb = intArrayOf(0x000000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF0000)

    private fun paint(seq: Int, kind: Int, ox: Int = NavRequestWire.OFFSET_X, oy: Int = 0, swap: Boolean = false): Pair<IntArray, Int> {
        val stride = ox + NavRequestWire.CELLS * NavRequestWire.CELL + 8
        val pixels = IntArray(stride * (oy + 4))
        val v = seq - 1
        val d1 = v / 6
        val d2 = v % 6
        val check = (d1 + d2 + kind) % 6
        val colors = intArrayOf(0x00FFFF, 0xFF0000, 0xFFFFFF, 0xFF00FF, kindRgb[kind], palette[d1], palette[d2], palette[check])
        for (i in colors.indices) {
            val rgb = if (swap) (colors[i] and 0xFF shl 16) or (colors[i] and 0xFF00) or (colors[i] ushr 16 and 0xFF) else colors[i]
            NavRequestWire.paintCell(pixels, stride, ox, oy, i, rgb)
        }
        return pixels to stride
    }

    @Test fun decodesAClickAndANumLockRequestFromTheActionBarEdge() {
        val (pixels, stride) = paint(seq = 1, kind = NavRequestWire.KIND_CLICK)
        val buf = IntBuffer.wrap(pixels)
        val click = NavRequestWire.decode(buf, stride, 4, stride)!!
        assertEquals(1, click.seq)
        assertEquals(NavRequestWire.KIND_CLICK, click.kind)

        val (pixels2, stride2) = paint(seq = 8, kind = NavRequestWire.KIND_NUMLOCK)
        val num = NavRequestWire.decode(IntBuffer.wrap(pixels2), stride2, 4, stride2)!!
        assertEquals(8, num.seq)
        assertEquals(NavRequestWire.KIND_NUMLOCK, num.kind)

        val (pixels3, stride3) = paint(seq = 4, kind = NavRequestWire.KIND_TURN_LEFT)
        val left = NavRequestWire.decode(IntBuffer.wrap(pixels3), stride3, 4, stride3)!!
        assertEquals(4, left.seq)
        assertEquals(NavRequestWire.KIND_TURN_LEFT, left.kind)

        val (pixels4, stride4) = paint(seq = 5, kind = NavRequestWire.KIND_TURN_RIGHT)
        val right = NavRequestWire.decode(IntBuffer.wrap(pixels4), stride4, 4, stride4)!!
        assertEquals(5, right.seq)
        assertEquals(NavRequestWire.KIND_TURN_RIGHT, right.kind)
    }

    @Test fun followsAHintedOriginAndRejectedABrokenChecksum() {
        val ox = 2
        val oy = 1
        val (pixels, stride) = paint(seq = 12, kind = NavRequestWire.KIND_CLICK, ox = ox + NavRequestWire.OFFSET_X, oy = oy)
        val found = NavRequestWire.decode(IntBuffer.wrap(pixels), stride, oy + 4, stride, ox, oy, false)!!
        assertEquals(12, found.seq)

        // Corrupt the check cell.
        NavRequestWire.paintCell(pixels, stride, ox + NavRequestWire.OFFSET_X, oy, 7, 0xFFFFFF)
        assertNull(NavRequestWire.decode(IntBuffer.wrap(pixels), stride, oy + 4, stride, ox, oy, false))
    }

    @Test fun readsABgrFramebufferWhenTheActionBarReportsSwappedChannels() {
        val (pixels, stride) = paint(seq = 3, kind = NavRequestWire.KIND_CLICK, swap = true)
        val found = NavRequestWire.decode(IntBuffer.wrap(pixels), stride, 4, stride, 0, 0, true)!!
        assertEquals(3, found.seq)
        assertEquals(NavRequestWire.KIND_CLICK, found.kind)
    }
}
