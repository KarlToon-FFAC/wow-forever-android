package app.gamenative.actionbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NameplateNumberTrackerTest {
    private val t = NameplateNumberTracker()
    private fun p(x: Int, y: Int) = ActionBarSync.ScreenPoint(x, y)

    @Test fun prefersTheBadgeMarkerOverTheBarAndFallsBackWhenOnlyTheBarIsSeen() {
        val badge = EnemyMarker.badgeIndex(2)
        t.onMarkers(
            mapOf(
                2 to p(400, 300),
                badge to p(350, 298),
                5 to p(800, 200),
            ),
            null,
            10,
        )
        val number2 = NameplateNumberTracker.numberFromBadgeMarker(p(350, 298))
        assertEquals(p(350, 276), number2)
        assertEquals(listOf(2 to number2, 5 to NameplateNumberTracker.fallbackFromBar(p(800, 200))), t.targets(10))
        assertEquals(p(760, 200), NameplateNumberTracker.fallbackFromBar(p(800, 200)))
        assertFalse(t.nextRegion(10) == null) // after a full scan, follow in a box
        assertEquals(1, t.fullScans)
    }

    @Test fun ignoresTargetBarMarkersAndStalePositions() {
        t.onMarkers(mapOf(EnemyMarker.TARGET to p(10, 10), 1 to p(100, 100)), null, 0)
        assertEquals(listOf(1 to NameplateNumberTracker.fallbackFromBar(p(100, 100))), t.targets(0))
        assertTrue(t.targets(NameplateNumberTracker.SHOW_MAX_AGE_MS).isNotEmpty())
        assertTrue(t.targets(NameplateNumberTracker.SHOW_MAX_AGE_MS + 1).isEmpty())
    }

    @Test fun aMissInsideTheFollowBoxDropsThatNumberAndAsksForAFullScan() {
        t.onMarkers(mapOf(EnemyMarker.badgeIndex(3) to p(200, 150)), null, 0)
        val box = t.nextRegion(10)!!
        assertTrue(box.contains(NameplateNumberTracker.numberFromBadgeMarker(p(200, 150))))
        assertTrue(box.contains(p(200, 150)))
        t.onMarkers(emptyMap(), box, 20)
        assertTrue(t.targets(20).isEmpty())
        assertNull(t.nextRegion(20)) // need a full search again
    }

    @Test fun clearForgetsEverything() {
        t.onMarkers(mapOf(EnemyMarker.badgeIndex(1) to p(1, 1)), null, 5)
        t.clear()
        assertFalse(t.hasTargets)
        assertTrue(t.targets(5).isEmpty())
        assertNull(t.nextRegion(5))
        assertEquals(0, t.fullScans)
    }

    @Test fun unionOfPreviewAndHitRegionsIsTheBoundingBoxAndAFullRequestWins() {
        val a = ActionBarSync.ScanRegion(10, 20, 40, 80)
        val b = ActionBarSync.ScanRegion(30, 10, 90, 50)
        val u = ActionBarSync.unionScanRegion(a, b)!!
        assertEquals(ActionBarSync.ScanRegion(10, 10, 90, 80), u)
        assertNull(ActionBarSync.unionScanRegion(a, null))
        assertNull(ActionBarSync.unionScanRegion(null, b))
        assertNull(ActionBarSync.unionScanRegion(null, null))
    }

    @Test fun discoveryScanSlowsDownUntilAPlateOrEnemyWireAppears() {
        assertEquals(NameplateNumberTracker.FULL_SCAN_MS, NameplateNumberTracker.scanInterval(false, false))
        assertEquals(NameplateNumberTracker.SCAN_INTERVAL_MS, NameplateNumberTracker.scanInterval(true, false))
        assertEquals(NameplateNumberTracker.SCAN_INTERVAL_MS, NameplateNumberTracker.scanInterval(false, true))
    }
}
