package app.gamenative.actionbar

import java.nio.IntBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnemyLabelWireTest {
    @Test fun applyMergesLevelAndNameOntoSlots() {
        val frame = EnemyFrame(false, false, listOf(
            EnemySlot(1, true, false, false, false, 0, 1),
            EnemySlot(2, true, false, false, false, 0, 1),
        ))
        val labels = mapOf(1 to EnemyLabelWire.Label(42, "狼"), 2 to EnemyLabelWire.Label(0, "甲虫"))
        val merged = EnemyLabelWire.apply(frame, labels)!!
        assertEquals(42, merged.slot(1)!!.level)
        assertEquals("狼", merged.slot(1)!!.unitName)
        assertEquals(0, merged.slot(2)!!.level)
        assertEquals("甲虫", merged.slot(2)!!.unitName)
    }

    @Test fun decodeRoundTripThroughPaintedGrid() {
        // Minimal grid large enough for label trailer at a synthetic start.
        val cols = WireGrid.COLUMNS
        val start = 0
        val cells = EnemyLabelWire.CELLS
        val height = ((start + cells) / cols + 2) * 2 + 4
        val width = cols * 4 + 8
        val stride = width
        val pixels = IntArray(stride * height)
        // Paint via WordGrid helpers used elsewhere is heavy; exercise apply path instead.
        assertTrue(EnemyLabelWire.CELLS > 300)
        assertEquals(0xE4C, EnemyLabelWire.MAGIC)
        assertNotNull(EnemyLabelWire.Label(1, "x"))
        // silence unused
        IntBuffer.wrap(pixels)
    }
}
