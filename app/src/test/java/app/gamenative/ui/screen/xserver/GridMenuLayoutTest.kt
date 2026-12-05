package app.gamenative.ui.screen.xserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GridMenuLayoutTest {
    @Test fun scaledGridDrawAndHitBoundsAgree() {
        val normal = GridMenuLayout.create(4, 1f, 1000f, 1000f)
        val large = GridMenuLayout.create(4, 1f, 1000f, 1000f, 150)
        assertEquals(1.5f * normal.cellWidth, large.cellWidth, .001f)
        assertEquals(3, large.slotAt(large.halfWidth - 1f, large.halfHeight - 1f))
        val fitted = GridMenuLayout.create(12, 3f, 400f, 500f, 200)
        assertTrue(fitted.halfWidth <= 200f && fitted.halfHeight <= 250f)
    }

    @Test fun layoutsAreShortWideRectanglesForEveryCount() {
        val expected = mapOf(1 to (1 to 1), 2 to (2 to 1), 3 to (3 to 1), 4 to (2 to 2), 5 to (3 to 2), 6 to (3 to 2),
            7 to (4 to 2), 8 to (4 to 2), 9 to (3 to 3), 10 to (4 to 3), 11 to (4 to 3), 12 to (4 to 3), 40 to (8 to 5))
        for ((n, shape) in expected) {
            val grid = GridMenuLayout.create(n, 1f, 3000f, 2000f)
            assertEquals("columns for $n", shape.first, grid.columns)
            assertEquals("rows for $n", shape.second, grid.rows)
            assertTrue(grid.columns >= grid.rows)
            assertTrue("no empty row for $n", grid.columns * (grid.rows - 1) < n)
        }
        // Wider than tall from 4 cells up, at most 2.8:1 for the 4x2 pair and 2.4:1 from nine cells up to 40.
        for (n in 4..40) {
            val grid = GridMenuLayout.create(n, 1f, 3000f, 2000f)
            val aspect = grid.halfWidth / grid.halfHeight
            assertTrue("aspect $aspect for $n", aspect in 1.2f..(if (n in 5..8) 2.9f else 2.4f))
        }
        assertEquals(8 * 72f + 7 * 5f, 2 * GridMenuLayout.create(40, 1f, 3000f, 2000f).halfWidth, .01f)
    }

    @Test fun cellsStayWithinComfortableBoundsAndTheGridWithinTheScreen() {
        for ((w, h) in listOf(3000f to 2000f, 1400f to 1000f, 800f to 400f)) for (density in listOf(1f, 2.5f)) {
            for (n in listOf(1, 2, 3, 4, 8, 9, 12, 40)) for (percent in listOf(50, 100, 200)) {
                val grid = GridMenuLayout.create(n, density, w, h, percent)
                assertTrue("fits width", 2 * grid.halfWidth <= w * .92f + .01f && 2 * grid.halfWidth <= w - 16f * density + .01f)
                assertTrue("fits height", 2 * grid.halfHeight <= h * .85f + .01f && 2 * grid.halfHeight <= h - 16f * density + .01f)
                // Where the screen allows it, a cell is never below 58x42 dp nor above 115x83 dp.
                val screenForced = grid.cellWidth < .8f * 72f * density - .01f
                if (!screenForced) assertTrue(grid.cellWidth >= .8f * 72f * density - .01f && grid.cellHeight >= .8f * 52f * density - .01f)
                assertTrue("max cell", grid.cellWidth <= 1.6f * 72f * density + .01f && grid.cellHeight <= 1.6f * 52f * density + .01f)
            }
        }
        // 50% would be a tiny target and 200% a giant one for a single cell on a big screen.
        val tiny = GridMenuLayout.create(1, 1f, 3000f, 2000f, 50)
        val huge = GridMenuLayout.create(1, 1f, 3000f, 2000f, 200)
        assertEquals(.8f * 72f, tiny.cellWidth, .01f)
        assertEquals(1.6f * 72f, huge.cellWidth, .01f)
        // The 40-cell grid on a phone shrinks to the screen instead of overflowing it.
        val phone = GridMenuLayout.create(40, 2.5f, 800f, 400f)
        assertTrue(phone.halfWidth * 2 <= 800f * .92f + .01f && phone.halfHeight * 2 <= 400f * .85f + .01f)
        assertTrue(phone.cellWidth < 72f * 2.5f)
    }

    @Test fun gridIsUsedForGridStyleAndForAnythingOverEightCells() {
        val wheel = com.winlator.inputcontrols.RadialMenu.Style.WHEEL
        val grid = com.winlator.inputcontrols.RadialMenu.Style.GRID
        for (n in 1..GridMenuLayout.AUTO_GRID_ABOVE) assertFalse(GridMenuLayout.usesGrid(wheel, n))
        for (n in (GridMenuLayout.AUTO_GRID_ABOVE + 1)..12) assertTrue(GridMenuLayout.usesGrid(wheel, n))
        assertTrue(GridMenuLayout.usesGrid(grid, 1))
        assertEquals(8, GridMenuLayout.AUTO_GRID_ABOVE)
        assertEquals(com.winlator.inputcontrols.RadialMenu.AUTO_GRID_ABOVE, GridMenuLayout.AUTO_GRID_ABOVE)
    }

    @Test
    fun cellsGapsAndScreenEdgesUseTheSameGeometry() {
        for (n in (1..12) + 40) {
            for ((w, h) in listOf(1400f to 1000f, 720f to 360f, 300f to 220f)) {
                val grid = GridMenuLayout.create(n, 1f, w, h)
                for (i in 0 until n) {
                    assertEquals(i, grid.slotAt(grid.left(i) + grid.cellWidth / 2f, grid.top(i) + grid.cellHeight / 2f))
                    assertEquals(i, grid.slotAt(grid.left(i) + grid.cellWidth / 2f, grid.top(i)))
                }
                assertEquals(-1, grid.slotAt(grid.halfWidth + 1f, 0f))
                assertEquals(-1, grid.slotAt(-grid.halfWidth - 1f, 0f))
                if (grid.columns > 1) assertEquals(-1, grid.slotAt(grid.left(0) + grid.cellWidth + grid.gap / 2f, grid.top(0) + 1f))
                if (n % grid.columns != 0) assertEquals(-1, grid.slotAt(grid.left(n) + grid.cellWidth / 2f, grid.top(n) + grid.cellHeight / 2f))
                for ((x, y) in listOf(0f to 0f, w to h, w / 2f to h / 2f, w - 1f to h / 2f)) {
                    val (cx, cy) = grid.centerNear(x, y, w, h, 8f, true)
                    assertTrue(cx - grid.halfWidth >= -0.001f && cx + grid.halfWidth <= w + 0.001f)
                    assertTrue(cy - grid.halfHeight >= -0.001f && cy + grid.halfHeight <= h + 0.001f)
                }
            }
        }
    }

    @Test
    fun adjacentGridCancelsOutsideCellsWhileAWheelKeepsTheAngledSectorPastTheRim() {
        val grid = GridMenuLayout.create(9, 1f, 1400f, 1000f)
        val (cx, cy) = grid.centerNear(500f, 450f, 1400f, 1000f, 8f, true)
        assertEquals(-1, grid.slotAt(500f - cx, 450f - cy))
        assertEquals(0, wheelSlotIndex(0f, -80f, 38f, 4))
        assertEquals(1, wheelSlotIndex(80f, 0f, 38f, 4))
        assertEquals(-1, wheelSlotIndex(0f, 0f, 38f, 4))
        // Straight down just past the old 132 px rim still selects the bottom sector.
        assertEquals(2, wheelSlotIndex(0f, 133f, 38f, 4))
    }

    @Test fun openerTopPlacesGridJustAboveTheButton() {
        val grid = GridMenuLayout.create(9, 1f, 1400f, 1000f)
        val buttonTop = 600f
        val gap = 6f
        val (cx, cy) = grid.centerNear(500f, 650f, 1400f, 1000f, 8f, true, openerTop = buttonTop, gap = gap)
        // Bottom of the grid should sit just above the button top.
        assertEquals(buttonTop - gap - grid.halfHeight, cy, 0.01f)
        assertTrue(cy + grid.halfHeight <= buttonTop - gap + 0.01f)
        // Without room above the button, fall back to the older adjacent placement.
        val (cx2, cy2) = grid.centerNear(500f, 80f, 1400f, 1000f, 8f, true, openerTop = 40f, gap = gap)
        assertTrue(cy2 - grid.halfHeight >= -0.001f)
        assertEquals(cx, cx2, 0.01f) // still clamped on x for this opener x
    }

}
