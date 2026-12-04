package app.gamenative.actionbar

import app.gamenative.actionbar.ActionBarSync.ScanRegion
import app.gamenative.actionbar.ActionBarSync.ScreenPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.IntBuffer

class NameplatePreviewTrackerTest {
    private val t = NameplatePreviewTracker()

    @Test fun firstScanIsFullThenOnlyTheBoxAroundTheLastMarker() {
        t.select(3)
        assertTrue(t.active)
        assertNull(t.nextRegion(0))
        t.onMarkers(mapOf(3 to ScreenPoint(400, 300), 5 to ScreenPoint(900, 200)), null, 0)
        assertEquals(ScreenPoint(400, 300), t.highlight(10))
        val box = t.nextRegion(10)!!
        assertTrue(box.contains(ScreenPoint(400, 300)))
        assertEquals(400 - NameplatePreviewTracker.REGION_HALF_WIDTH, box.left)
        // The plate moved a little: followed in the box.
        t.onMarkers(mapOf(3 to ScreenPoint(430, 310)), box, 40)
        assertEquals(ScreenPoint(430, 310), t.highlight(50))
        assertTrue(t.nextRegion(50)!!.contains(ScreenPoint(430, 310)))
        assertEquals(1, t.fullScans); assertEquals(1, t.regionScans)
    }

    @Test fun aMarkerMissingFromItsBoxForcesAFullScanAndIsNeverGuessed() {
        t.select(3)
        t.onMarkers(mapOf(3 to ScreenPoint(400, 300)), null, 0)
        val box = t.nextRegion(0)!!
        t.onMarkers(emptyMap(), box, 33)
        assertNull(t.highlight(34))
        assertNull(t.nextRegion(34))
        // A full scan without it: still nothing drawn (off screen, behind a wall, plate hidden).
        t.onMarkers(mapOf(5 to ScreenPoint(10, 10)), null, 66)
        assertNull(t.highlight(70))
        t.onMarkers(mapOf(3 to ScreenPoint(800, 500)), null, 99)
        assertEquals(ScreenPoint(800, 500), t.highlight(100))
    }

    @Test fun anOldPositionFadesAndIsNotUsedForTheBox() {
        t.select(2)
        t.onMarkers(mapOf(2 to ScreenPoint(100, 100)), null, 0)
        assertEquals(ScreenPoint(100, 100), t.highlight(NameplatePreviewTracker.SHOW_MAX_AGE_MS))
        assertNull(t.highlight(NameplatePreviewTracker.SHOW_MAX_AGE_MS + 1))
        assertNull(t.nextRegion(NameplatePreviewTracker.REGION_MAX_AGE_MS + 1))
    }

    @Test fun switchingToANumberSeenByTheLastFullScanIsMarkedAtOnce() {
        t.select(2)
        t.onMarkers(mapOf(2 to ScreenPoint(100, 100), 7 to ScreenPoint(600, 120)), null, 0)
        t.select(7)
        assertEquals(ScreenPoint(600, 120), t.highlight(5))
        assertTrue(t.nextRegion(5)!!.contains(ScreenPoint(600, 120)))
        t.select(9)   // never seen: full scan, nothing drawn
        assertNull(t.highlight(5)); assertNull(t.nextRegion(5))
        t.select(0)
        assertFalse(t.active); assertNull(t.highlight(5))
        t.clear()
        t.select(7)
        assertNull(t.highlight(5))
    }

    @Test fun regionalScanOfAFrameFindsOnlyMarkersInsideTheBox() {
        val width = 1280; val height = 720; val stride = 1280
        val pixels = IntArray(stride * height) { 0xff203040.toInt() }
        EnemyMarker.draw(pixels, stride, 300, 300, 3)
        EnemyMarker.draw(pixels, stride, 900, 500, 4)
        val buffer = IntBuffer.wrap(pixels)
        assertEquals(setOf(3, 4), EnemyMarker.scan(buffer, width, height, stride).keys)
        assertEquals(setOf(3), EnemyMarker.scan(buffer, width, height, stride, false, 200, 240, 460, 400).keys)
        // Through the relay's mapping: a box in X coordinates on a half-size buffer at an offset origin.
        val found = ActionBarSync.locateMarkers(buffer, width, height, stride, 2f, 2f, 100, 50,
            ScanRegion(100 + 400, 50 + 500, 100 + 1000, 50 + 800))
        assertEquals(setOf(3), found.keys)
        assertTrue(ScanRegion(100 + 600, 50 + 590, 100 + 660, 50 + 630).contains(found.getValue(3)))
    }
}
