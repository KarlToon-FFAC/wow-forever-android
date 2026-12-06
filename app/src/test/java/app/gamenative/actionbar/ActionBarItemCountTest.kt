package app.gamenative.actionbar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActionBarItemCountTest {
    @Test fun barModeHighBitsCarryItemCountWithoutBreakingCooldownNibble() {
        // mode = 1 (timer) | (20 << 4) item stack of 20
        val packed = 1 + (20 shl 4)
        assertEquals(1, packed and 15)
        assertEquals(20, packed ushr 4)
        val reading = SlotReading(1, 135826, 0f, 0f, bar = 0.5f, barMode = packed and 15, count = packed ushr 4)
        assertEquals(20, reading.count)
        assertTrue(reading.usesBar)
        assertEquals(0, SlotReading(1, 1, 0f, 0f).count)
    }

    @Test fun cornerCountDrawsOnlyWhenPositiveAndStaysInLowerRight() {
        fun paint(count: Int): Bitmap {
            val b = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.GREEN)
            ActionBarFace.drawCornerCount(Canvas(b), RectF(0f, 0f, 100f, 100f), count, 255)
            return b
        }
        val empty = paint(0)
        assertEquals(Color.GREEN, empty.getPixel(90, 90))
        val stack = paint(12)
        // Lower-right should no longer be pure green (count glyph + outline).
        assertTrue((70..99).any { x -> (70..99).any { y -> stack.getPixel(x, y) != Color.GREEN } })
        // Upper-left stays untouched.
        assertEquals(Color.GREEN, stack.getPixel(10, 10))
    }

    @Test fun decodeBarsReadsItemCountFromHighBits() {
        val lines = WirePixels.csv("relay-cooldown-bar-frames.csv")
        val words = lines[0].toMutableList()
        val barStart = 24 + 7 * 4 + 1 + ActionBarWire.IDENTITY_CELLS + EnemyWire.CELLS
        // Four slots in that fixture: stamp counts 5, 0, 99, 1 onto their mode words.
        val counts = listOf(5, 0, 99, 1)
        for (i in counts.indices) {
            val low = words[barStart + 3 + i] and 15
            words[barStart + 3 + i] = low + (counts[i] shl 4)
        }
        words[barStart + 7] = (barStart until barStart + 7).fold(0) { sum, i -> wireSum(sum, words[i]) }
        val frame = WirePixels(words, 4).apply {
            lines[1].forEachIndexed { i, f -> strip(i, f / 4095f) }
        }.decode()!!
        val ids = listOf(1, 2, 3, 97)
        for ((id, want) in ids.zip(counts)) {
            assertEquals("slot $id", want, frame.slots[id]!!.count)
            assertEquals(1, frame.slots[id]!!.barMode and 15)
        }
    }
}
