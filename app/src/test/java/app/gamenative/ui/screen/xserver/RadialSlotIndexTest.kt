package app.gamenative.ui.screen.xserver

import org.junit.Assert.assertEquals
import org.junit.Test

class RadialSlotIndexTest {
    @Test
    fun fourSectorsStartAtTopAndTrackClockwise() {
        assertEquals(0, radialSlotIndex(0f, -40f, 18f, 4))
        assertEquals(1, radialSlotIndex(40f, 0f, 18f, 4))
        assertEquals(2, radialSlotIndex(0f, 40f, 18f, 4))
        assertEquals(3, radialSlotIndex(-40f, 0f, 18f, 4))
    }

    @Test
    fun returningToCenterOrAnEmptyMenuDoesNotSelectAnAction() {
        assertEquals(-1, radialSlotIndex(6f, -6f, 18f, 12))
        assertEquals(-1, radialSlotIndex(80f, 0f, 18f, 0))
        assertEquals(0, radialSlotIndex(-40f, 0f, 18f, 1))
    }
}
