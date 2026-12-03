package app.gamenative.actionbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnemyClickTargeterTest {
    private inner class FakePointer(var usableNow: Boolean = true) : VirtualPointer {
        val log = mutableListOf<String>()
        val times = mutableMapOf<String, Long>()
        var at = ActionBarSync.ScreenPoint(640, 360)
        override val usable get() = usableNow
        override fun position() = at
        override fun moveTo(x: Int, y: Int) { at = ActionBarSync.ScreenPoint(x, y); log += "move $x,$y"; times.putIfAbsent("move", now) }
        override fun pressLeft() { log += "press"; times["press"] = now }
        override fun releaseLeft() { log += "release"; times["release"] = now }
    }

    private val pointer = FakePointer()
    private var pending: ActionBarSync.MarkerScanCallback? = null
    private var cancelled = 0
    private val fallbacks = mutableListOf<Int>()
    private var current: EnemyFrame? = frame(target = 0)
    private var now = 1_000L

    private fun frame(target: Int, alive: Set<Int> = setOf(1, 2, 3)) = EnemyFrame(true, target != 0,
        (1..12).map { EnemySlot(it, it in alive, it == target, false, true, 0, 0) }, 303)

    private val targeter = EnemyClickTargeter(
        pointer = { pointer },
        fallback = { fallbacks += it },
        requestScan = { pending = it },
        cancelScan = { if (pending === it) { pending = null; cancelled++ } },
        frame = { current },
    )

    /** Runs the job like the main-thread handler does, delivering the frame hook as time passes. */
    private fun run(maxMs: Long = 1_000, onTick: (Long) -> Unit = {}) {
        var delay: Long? = 0
        val end = now + maxMs
        while (delay != null && now < end) {
            now += delay
            onTick(now)
            delay = targeter.step(now)
        }
    }

    @Test fun clicksTheMarkerAndRestoresThePointer() {
        targeter.start(2, now)
        assertTrue(targeter.active)
        val scan = pending!!
        pending = null
        scan.onMarkers(mapOf(2 to ActionBarSync.ScreenPoint(300, 210), 3 to ActionBarSync.ScreenPoint(900, 100)))
        run { if (pointer.log.contains("release")) current = frame(target = 2) }
        val movedAt = pointer.times.getValue("move"); val pressedAt = pointer.times.getValue("press")
        val releasedAt = pointer.times.getValue("release")
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.log)
        assertTrue(pressedAt - movedAt >= EnemyClickTargeter.SETTLE_MS)
        assertTrue(releasedAt - pressedAt >= EnemyClickTargeter.HOLD_MS)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        assertEquals(ActionBarSync.ScreenPoint(300, 210), targeter.clickedAt)
        assertFalse(targeter.active)
        assertTrue(fallbacks.isEmpty())
    }

    @Test fun hiddenMarkerFallsBackToTabWithoutClicking() {
        targeter.start(3, now)
        pending!!.onMarkers(mapOf(1 to ActionBarSync.ScreenPoint(10, 10)))
        run()
        assertTrue(pointer.log.isEmpty())
        assertEquals(listOf(3), fallbacks)
        assertEquals(EnemyClickTargeter.Outcome.FALLBACK, targeter.outcome)
    }

    @Test fun unconfirmedClickFallsBackAfterTheVerifyWindow() {
        targeter.start(1, now)
        pending!!.onMarkers(mapOf(1 to ActionBarSync.ScreenPoint(50, 60)))
        val started = now
        run()
        assertEquals(listOf("move 50,60", "press", "release", "move 640,360"), pointer.log)
        assertEquals(listOf(1), fallbacks)
        assertTrue(now - started >= EnemyClickTargeter.SETTLE_MS + EnemyClickTargeter.HOLD_MS + EnemyClickTargeter.VERIFY_MS)
    }

    @Test fun noFrameMeansNoScanAndAFallback() {
        targeter.start(2, now)
        run()
        assertEquals(1, cancelled)
        assertNull(pending)
        assertEquals(listOf(2), fallbacks)
        assertTrue(pointer.log.isEmpty())
    }

    @Test fun relativeMouseOrAHeldButtonGoesStraightToTab() {
        pointer.usableNow = false
        targeter.start(2, now)
        assertNull(pending)
        assertEquals(listOf(2), fallbacks)
        assertFalse(targeter.active)
    }

    @Test fun alreadyTargetedNeedsNothing() {
        current = frame(target = 2)
        targeter.start(2, now)
        assertNull(pending)
        assertTrue(fallbacks.isEmpty())
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun cancelMidClickReleasesAndRestores() {
        targeter.start(2, now)
        pending!!.onMarkers(mapOf(2 to ActionBarSync.ScreenPoint(300, 210)))
        now += 16; targeter.step(now)          // moved
        now += 30; targeter.step(now)          // pressed
        assertEquals(listOf("move 300,210", "press"), pointer.log)
        targeter.cancel()
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.log)
        assertEquals(EnemyClickTargeter.Outcome.CANCELLED, targeter.outcome)
        assertNull(targeter.step(now + 100))
        assertTrue(fallbacks.isEmpty())
        // Cancelling while still waiting for a frame withdraws the scan.
        targeter.start(2, now)
        targeter.cancel()
        assertNull(pending)
    }
}
