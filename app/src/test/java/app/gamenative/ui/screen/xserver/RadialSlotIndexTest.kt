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

    @Test
    fun wheelKeepsTheAngledSectorPastTheOuterRimAndStillCancelsInTheDeadZone() {
        val deadZone = 38f
        assertEquals(0, wheelSlotIndex(0f, -80f, deadZone, 4))
        assertEquals(0, wheelSlotIndex(0f, -400f, deadZone, 4))
        assertEquals(1, wheelSlotIndex(400f, 0f, deadZone, 4))
        assertEquals(2, wheelSlotIndex(0f, 400f, deadZone, 4))
        assertEquals(3, wheelSlotIndex(-400f, 0f, deadZone, 4))
        assertEquals(-1, wheelSlotIndex(0f, 0f, deadZone, 4))
        assertEquals(-1, wheelSlotIndex(0f, -20f, deadZone, 4))
        assertEquals(-1, wheelSlotIndex(Float.NaN, -80f, deadZone, 4))
        assertEquals(-1, wheelSlotIndex(0f, Float.POSITIVE_INFINITY, deadZone, 4))
        assertEquals(-1, wheelSlotIndex(0f, -80f, deadZone, 0))
    }
}
