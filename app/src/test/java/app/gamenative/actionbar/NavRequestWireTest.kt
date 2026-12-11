package app.gamenative.actionbar

import java.nio.IntBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavRequestWireTest {
    private val palette = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF)
    private val kindRgb = intArrayOf(0x000000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF0000, 0x00FFFF, 0xFF00FF, 0xFFFFFF)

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

        val (pixels5, stride5) = paint(seq = 6, kind = NavRequestWire.KIND_LOOK_LEFT)
        val lookLeft = NavRequestWire.decode(IntBuffer.wrap(pixels5), stride5, 4, stride5)!!
        assertEquals(6, lookLeft.seq)
        assertEquals(NavRequestWire.KIND_LOOK_LEFT, lookLeft.kind)

        val (pixels6, stride6) = paint(seq = 7, kind = NavRequestWire.KIND_LOOK_RIGHT)
        val lookRight = NavRequestWire.decode(IntBuffer.wrap(pixels6), stride6, 4, stride6)!!
        assertEquals(7, lookRight.seq)
        assertEquals(NavRequestWire.KIND_LOOK_RIGHT, lookRight.kind)

        val (pixels7, stride7) = paint(seq = 15, kind = NavRequestWire.KIND_JUMP)
        val jump = NavRequestWire.decode(IntBuffer.wrap(pixels7), stride7, 4, stride7)!!
        assertEquals(15, jump.seq)
        assertEquals(NavRequestWire.KIND_JUMP, jump.kind)
    }

    @Test fun decodesMouselookTurnKindsFromTopRight1x1Strip() {
        val width = 128
        val height = 16
        val ox = width - 18
        val oy = 1
        for ((seq, kind) in listOf(9 to NavRequestWire.KIND_LOOK_LEFT, 10 to NavRequestWire.KIND_LOOK_RIGHT)) {
            val pixels = IntArray(width * height)
            val v = seq - 1
            val d1 = v / 6
            val d2 = v % 6
            val check = (d1 + d2 + kind) % 6
            val colors = intArrayOf(0x00FFFF, 0xFF0000, 0xFFFFFF, 0xFF00FF, kindRgb[kind], palette[d1], palette[d2], palette[check])
            for (i in colors.indices) NavRequestWire.paintCell1x1(pixels, width, ox, oy, i, colors[i])
            val decoded = NavRequestWire.decode(IntBuffer.wrap(pixels), width, height, width)!!
            assertEquals(seq, decoded.seq)
            assertEquals(kind, decoded.kind)
        }

        // Padded framebuffer where UIParent perimeter ends before framebuffer width (hintRightX)
        // using the current -18px offset (gridRight - 26) well clear of the soft-keyboard strip.
        val paddedW = 400
        val gridRight = 320
        val padded = IntArray(paddedW * height)
        val seq = 14
        val kind = NavRequestWire.KIND_TURN_LEFT
        val d1 = (seq - 1) / 6
        val d2 = (seq - 1) % 6
        val check = (d1 + d2 + kind) % 6
        val colors = intArrayOf(0x00FFFF, 0xFF0000, 0xFFFFFF, 0xFF00FF, kindRgb[kind], palette[d1], palette[d2], palette[check])
        for (y in 1..2) for (i in colors.indices) NavRequestWire.paintCell1x1(padded, paddedW, gridRight - 26, y, i, colors[i])
        val detailed = NavRequestWire.decodeDetailed(IntBuffer.wrap(padded), paddedW, height, paddedW, hintRightX = gridRight)!!
        assertEquals(seq, detailed.seq)
        assertEquals(kind, detailed.kind)
        assertEquals(gridRight - 26, detailed.x)
        assertEquals(1, detailed.y)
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
