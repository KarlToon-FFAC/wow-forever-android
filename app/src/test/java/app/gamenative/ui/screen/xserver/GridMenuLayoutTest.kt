package app.gamenative.ui.screen.xserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GridMenuLayoutTest {
    @Test fun scaledGridDrawAndHitBoundsAgree() {
        val normal = GridMenuLayout.create(4, 1f, 1000f, 1000f)
        val large = GridMenuLayout.create(4, 1f, 1000f, 1000f, 200)
        org.junit.Assert.assertEquals(2f * normal.cellWidth, large.cellWidth, .001f)
        org.junit.Assert.assertEquals(3, large.slotAt(large.halfWidth - 1f, large.halfHeight - 1f))
        val fitted = GridMenuLayout.create(12, 3f, 400f, 500f, 200)
        org.junit.Assert.assertTrue(fitted.halfWidth <= 200f && fitted.halfHeight <= 250f)
    }

    @Test
    fun cellsGapsAndScreenEdgesUseTheSameGeometry() {
        for (n in 1..12) {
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
    fun adjacentGridAndBoundedWheelCancelOutsideTheirItems() {
        val grid = GridMenuLayout.create(9, 1f, 1400f, 1000f)
        val (cx, cy) = grid.centerNear(500f, 450f, 1400f, 1000f, 8f, true)
        assertEquals(-1, grid.slotAt(500f - cx, 450f - cy))
        assertEquals(0, wheelSlotIndex(0f, -80f, 38f, 132f, 4))
        assertEquals(1, wheelSlotIndex(80f, 0f, 38f, 132f, 4))
        assertEquals(-1, wheelSlotIndex(0f, 0f, 38f, 132f, 4))
        assertEquals(-1, wheelSlotIndex(0f, 133f, 38f, 132f, 4))
    }
}
