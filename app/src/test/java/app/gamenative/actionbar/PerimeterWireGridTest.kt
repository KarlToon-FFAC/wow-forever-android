package app.gamenative.actionbar

import java.nio.IntBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests Perimeter Micro-Frame v2: 1x1 cells distributed round-robin across the 4 outer 1px borders,
 * 18x1 compact strips, 6x6 cooldown dials, BGR channel swap, and Top-Right 1x1 nav/keyboard strips.
 */
class PerimeterWireGridTest {

    private class Builder(val gridW: Int = 720, val gridH: Int = 360, val ox: Int = 1, val oy: Int = 1) {
        val width = gridW + 4
        val height = gridH + 4
        val stride = width
        val pixels = IntArray(stride * height) { 0xFF203040.toInt() } // simulated non-black game scene

        private fun wordToRgb(v: Int): Int {
            fun ch(shift: Int): Int {
                val n = v ushr shift and 15
                return n * n + 2 * n
            }
            return (0xFF shl 24) or (ch(8) shl 16) or (ch(4) shl 8) or ch(0)
        }

        private fun cellPos(i: Int): Pair<Int, Int> {
            if (i < 20) return i to 0
            val k = i - 20
            val side = k % 4
            val step = k / 4
            return when (side) {
                0 -> {
                    val span = maxOf(32, gridW - 52)
                    (24 + step % span) to (step / span)
                }
                1 -> {
                    val span = maxOf(32, gridH - 8)
                    (gridW - 1 - step / span) to (4 + step % span)
                }
                2 -> {
                    val span = maxOf(32, gridW - 8)
                    (gridW - 5 - step % span) to (gridH - 1 - step / span)
                }
                else -> {
                    val span = maxOf(32, gridH - 8)
                    (step / span) to (gridH - 5 - step % span)
                }
            }
        }

        fun paintHeader() {
            putWord(0, 0x0FF)
            putWord(1, 0xF0F)
            putWord(2, 0xFF0)
            putWord(3, 0x0F0)
            for (n in 0..15) putWord(4 + n, n * 273)
            pixels[(oy) * stride + ox + 20] = wordToRgb(gridW)
            pixels[(oy) * stride + ox + 21] = wordToRgb(gridH)
        }

        fun putWord(index: Int, word: Int) {
            val (lx, ly) = cellPos(index)
            pixels[(oy + ly) * stride + ox + lx] = wordToRgb(word)
        }

        fun paintStrip(slot: Int, fill: Float) {
            val perLine = maxOf(4, (gridW - 16) / 18)
            val evenOdd = slot % 2
            val half = slot / 2
            val line = half / perLine
            val col = half % perLine
            val x0 = ox + 8 + col * 18
            val y0 = oy + if (evenOdd == 0) (gridH - 3 - line) else (2 + line)
            val lit = fill.coerceIn(0f, 1f) * 16f
            pixels[y0 * stride + x0] = 0xFF000000.toInt()
            pixels[y0 * stride + x0 + 17] = 0xFF000000.toInt()
            for (p in 0 until 16) {
                val lv = (lit - p).coerceIn(0f, 1f)
                val c = (lv * 255 + 0.5f).toInt()
                pixels[y0 * stride + x0 + 1 + p] = (0xFF shl 24) or (c shl 16) or (c shl 8) or c
            }
        }

        fun swapChannels() {
            for (i in pixels.indices) {
                val c = pixels[i]
                pixels[i] = (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or (c ushr 16 and 0xFF)
            }
        }
    }

    @Test
    fun decodesOneByOneFourEdgePerimeterActionEnemyAndPartyWithThreat() {
        val b = Builder()
        b.paintHeader()

        // Encode 1 action slot with preview + character identity + party + enemy
        val slotWords = listOf(1, 27, 135826 / 4096, 135826 % 4096, 200, 4095, 29)
        val beat = 7
        val header = 128 + 1
        var sum = wireSum(beat, header)
        b.putWord(20, beat)
        b.putWord(21, header)
        fun emitAction(pos: Int, v: Int) {
            b.putWord(pos, v)
            sum = wireSum(sum, v)
        }
        var pos = 22
        emitAction(pos++, 0) // dismissKey
        slotWords.forEach { emitAction(pos++, it) }
        b.putWord(pos++, sum)
        b.putWord(pos++, 0x0FF) // tail signature = 3

        // Identity (magic 0xBA8, "Thrall", "", "")
        val nameBytes = "Thrall".encodeToByteArray()
        val idStart = pos
        var idSum = 0
        fun emitId(p: Int, v: Int) {
            b.putWord(p, v)
            idSum = wireSum(idSum, v)
        }
        emitId(idStart, 0xBA8)
        emitId(idStart + 1, nameBytes.size)
        emitId(idStart + 2, 0)
        emitId(idStart + 3, 0)
        nameBytes.forEachIndexed { idx, byte -> emitId(idStart + 4 + idx, byte.toInt() and 0xFF) }
        b.putWord(idStart + 4 + nameBytes.size, idSum)

        // Bar trailer (1 slot with StatusBar cooldown at bank 17)
        val barStart = 24 + 7 + 1 + ActionBarWire.IDENTITY_CELLS + EnemyWire.CELLS
        var barSum = 0
        listOf(ActionBarWire.BAR_MAGIC, beat, 1, 1).forEachIndexed { i, v ->
            b.putWord(barStart + i, v)
            barSum = wireSum(barSum, v)
        }
        b.putWord(barStart + 4, barSum)
        b.paintStrip(17, 0.75f)

        // Party trailer (player Paladin 100% + party1 Warrior unknown HP via perimeter strip, threatStatus 3)
        val partyStart = PartyWire.start(1)
        var pSum = 0
        fun emitP(p: Int, v: Int) {
            b.putWord(p, v)
            pSum = wireSum(pSum, v)
        }
        emitP(partyStart, PartyWire.MAGIC)
        emitP(partyStart + 1, PartyWire.VERSION)
        emitP(partyStart + 2, PartyWire.ENTRIES)
        emitP(partyStart + 3, 0)
        val p0Bits = 1 + 2 * 2 // exists + PALADIN
        val p1Bits = 1 + 1 * 2 + 4 * 128 // exists + WARRIOR + threatStatus 3 (code 4)
        val p0Base = partyStart + 4
        emitP(p0Base, p0Bits); emitP(p0Base + 1, 10); emitP(p0Base + 2, 1); emitP(p0Base + 3, 88)
        b.putWord(p0Base + 4, 'A'.code); pSum = wireSum(pSum, 'A'.code)
        val p1Base = p0Base + PartyWire.ENTRY_CELLS
        emitP(p1Base, p1Bits); emitP(p1Base + 1, 11); emitP(p1Base + 2, 1); emitP(p1Base + 3, PartyWire.UNKNOWN_HEALTH)
        b.putWord(p1Base + 4, 'B'.code); pSum = wireSum(pSum, 'B'.code)
        for (e in 2 until PartyWire.ENTRIES) {
            val base = p0Base + e * PartyWire.ENTRY_CELLS
            emitP(base, 0); emitP(base + 1, 0); emitP(base + 2, 0); emitP(base + 3, PartyWire.UNKNOWN_HEALTH)
        }
        b.putWord(partyStart + 4 + PartyWire.ENTRIES * PartyWire.ENTRY_CELLS, pSum)
        b.paintStrip(1, 0.50f)

        val frame = ActionBarWire.decode(IntBuffer.wrap(b.pixels), b.width, b.height, b.stride, readIdentity = true)
        assertNotNull(frame)
        assertEquals(7, frame!!.heartbeat)
        assertEquals("Thrall", frame.identity?.character?.name)
        assertEquals(0.75f, frame.slots[1]!!.bar, 0.08f)
        val party = frame.party!!
        assertEquals(88, party.member(1)!!.healthPercent)
        assertEquals(-1, party.member(1)!!.threatStatus)
        assertEquals(50, party.member(2)!!.healthPercent)
        assertTrue(party.member(2)!!.healthMeasured)
        assertEquals(3, party.member(2)!!.threatStatus)

        // Verify BGR channel swap still locates and decodes the perimeter grid identically.
        b.swapChannels()
        val swappedFrame = ActionBarWire.decode(IntBuffer.wrap(b.pixels), b.width, b.height, b.stride, readIdentity = true)
        assertNotNull(swappedFrame)
        assertEquals("Thrall", swappedFrame!!.identity?.character?.name)
        assertEquals(50, swappedFrame.party!!.member(2)!!.healthPercent)
    }

    @Test
    fun decodesTopRightOneByOneNavAndSoftKeyboardStrips() {
        val w = 720
        val h = 160
        val pixels = IntArray(w * h) { 0xFF334455.toInt() }
        val navOx = w - 18
        // kind=1 (CLICK), d1=0 (red), d2=0 (red) -> seq = 1, check = (0 + 0 + 1) % 6 = 1 (green)
        val navColors = intArrayOf(0x00FFFF, 0xFF0000, 0xFFFFFF, 0xFF00FF, 0x00FF00, 0xFF0000, 0xFF0000, 0x00FF00)
        navColors.forEachIndexed { idx, rgb -> NavRequestWire.paintCell1x1(pixels, w, navOx, 1, idx, rgb) }

        val kbOx = w - 9
        // focused=true, seq=1 (d1=0, d2=0, check=(0+0+1)%6=1 -> 0x00FF00)
        val kbColors = intArrayOf(0xFF00FF, 0x00FFFF, 0xFFFF00, 0xFFFFFF, 0xFF0000, 0xFF0000, 0x00FF00)
        kbColors.forEachIndexed { idx, rgb -> SoftKeyboardFocusWire.paintCell1x1(pixels, w, kbOx, 1, idx, rgb) }

        val nav = NavRequestWire.decode(IntBuffer.wrap(pixels), w, h, w)
        assertNotNull(nav)
        assertEquals(1, nav!!.seq)
        assertEquals(NavRequestWire.KIND_CLICK, nav.kind)

        val kb = SoftKeyboardFocusWire.decode(IntBuffer.wrap(pixels), w, h, w)
        assertNotNull(kb)
        assertTrue(kb!!.focused)
        assertEquals(1, kb.seq)
        assertFalse(nav.seq != kb.seq)
    }
}
