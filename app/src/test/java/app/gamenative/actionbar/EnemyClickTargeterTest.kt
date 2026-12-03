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
        /** Offset a relative move lands at, as a reported Win32 cursor position would show; used once per move. */
        val landings = ArrayDeque<Pair<Int, Int>>()
        override val usable get() = usableNow
        override fun position() = at
        override fun moveTo(x: Int, y: Int) {
            val (ox, oy) = landings.removeFirstOrNull() ?: (0 to 0)
            at = ActionBarSync.ScreenPoint(x + ox, y + oy); log += "move $x,$y"; times.putIfAbsent("move", now)
            times["lastMove"] = now
        }
        override fun pressLeft() { log += "press"; times["press"] = now }
        override fun releaseLeft() { log += "release"; times["release"] = now }
    }

    private val pointer = FakePointer()
    private var pending: ActionBarSync.MarkerScanCallback? = null
    private var cancelled = 0
    private var current: EnemyFrame? = frame(target = 0)
    private var now = 1_000L

    private fun frame(target: Int, alive: Set<Int> = setOf(1, 2, 3)) = EnemyFrame(true, target != 0,
        (1..12).map { EnemySlot(it, it in alive, it == target, false, true, 0, 0) }, 303)

    private val targeter = EnemyClickTargeter(
        pointer = { pointer },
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
        // The cursor stays on the bar until WoW has handled the button-up.
        assertTrue(pointer.times.getValue("lastMove") - releasedAt >= EnemyClickTargeter.RESTORE_DELAY_MS)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        assertEquals(ActionBarSync.ScreenPoint(300, 210), targeter.clickedAt)
        assertFalse(targeter.active)
    }

    private fun assertMissedQuietly(expectedLog: List<String> = emptyList()) {
        assertEquals(EnemyClickTargeter.Outcome.MISSED, targeter.outcome)
        assertFalse(targeter.active)
        assertEquals(expectedLog, pointer.log)
        // The job is over: later steps do nothing, and the targeter has no way to press a key anyway.
        assertNull(targeter.step(now + 5_000))
        assertEquals(expectedLog, pointer.log)
    }

    @Test fun occludedMarkerEndsQuietlyWithoutClicking() {
        targeter.start(3, now)
        pending!!.onMarkers(mapOf(1 to ActionBarSync.ScreenPoint(10, 10)))   // #3 is behind a tree trunk
        run()
        assertMissedQuietly()
    }

    @Test fun duplicateOrOffScreenMarkerEndsQuietly() {
        // The scanner drops a number seen in two places, so the wanted number is simply absent.
        targeter.start(2, now)
        pending!!.onMarkers(emptyMap())
        run()
        assertMissedQuietly()
    }

    @Test fun unconfirmedClickEndsAfterTheVerifyWindowWithoutAnythingElse() {
        targeter.start(1, now)
        pending!!.onMarkers(mapOf(1 to ActionBarSync.ScreenPoint(50, 60)))
        val started = now
        run()
        assertMissedQuietly(listOf("move 50,60", "press", "release", "move 640,360"))
        assertTrue(now - started >= EnemyClickTargeter.SETTLE_MS + EnemyClickTargeter.HOLD_MS + EnemyClickTargeter.VERIFY_MS)
    }

    @Test fun anotherUnitTargetedByTheClickIsNotCorrected() {
        targeter.start(1, now)
        pending!!.onMarkers(mapOf(1 to ActionBarSync.ScreenPoint(50, 60)))
        run { if (pointer.log.contains("release")) current = frame(target = 3) }   // the click landed on #3
        assertMissedQuietly(listOf("move 50,60", "press", "release", "move 640,360"))
    }

    @Test fun noFrameMeansNoScanAndTheJobJustEnds() {
        targeter.start(2, now)
        run()
        assertEquals(1, cancelled)
        assertNull(pending)
        assertMissedQuietly()
    }

    @Test fun relativeMouseOrAHeldButtonEndsImmediately() {
        pointer.usableNow = false
        targeter.start(2, now)
        assertNull(pending)
        assertMissedQuietly()
    }

    @Test fun pointerBecomingUnusableAfterTheScanEndsBeforeMoving() {
        targeter.start(2, now)
        pending!!.onMarkers(mapOf(2 to ActionBarSync.ScreenPoint(300, 210)))
        pointer.usableNow = false                       // right button went down meanwhile
        run()
        assertMissedQuietly()
    }

    @Test fun alreadyTargetedNeedsNothing() {
        current = frame(target = 2)
        targeter.start(2, now)
        assertNull(pending)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun cancelMidClickReleasesAndRestores() {
        targeter.start(2, now)
        pending!!.onMarkers(mapOf(2 to ActionBarSync.ScreenPoint(300, 210)))
        now += 16; targeter.step(now)          // moved
        now += EnemyClickTargeter.SETTLE_MS - 1; targeter.step(now)
        assertEquals("still settling", listOf("move 300,210"), pointer.log)
        now += 1; targeter.step(now)           // pressed
        assertEquals(listOf("move 300,210", "press"), pointer.log)
        targeter.cancel()
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.log)
        assertEquals(EnemyClickTargeter.Outcome.CANCELLED, targeter.outcome)
        assertNull(targeter.step(now + 100))
        // Cancelling while still waiting for a frame withdraws the scan.
        targeter.start(2, now)
        targeter.cancel()
        assertNull(pending)
    }

    @Test fun timingSpansSeveralGameFrames() {
        // At 30 fps a frame is 33 ms: the press waits three frames after the move, the cursor stays four
        // more after the release.
        assertTrue(EnemyClickTargeter.SETTLE_MS >= 99)
        assertTrue(EnemyClickTargeter.HOLD_MS >= 50)
        assertTrue(EnemyClickTargeter.RESTORE_DELAY_MS >= 132)
    }

    @Test fun cancelAfterReleaseOnlyRestores() {
        targeter.start(2, now)
        pending!!.onMarkers(mapOf(2 to ActionBarSync.ScreenPoint(300, 210)))
        now += 16; targeter.step(now)
        now += EnemyClickTargeter.SETTLE_MS; targeter.step(now)
        now += EnemyClickTargeter.HOLD_MS; targeter.step(now)
        assertEquals(listOf("move 300,210", "press", "release"), pointer.log)
        now += EnemyClickTargeter.RESTORE_DELAY_MS / 2; targeter.step(now)
        assertEquals("cursor still on the bar", listOf("move 300,210", "press", "release"), pointer.log)
        targeter.cancel()
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.log)
        assertEquals(EnemyClickTargeter.Outcome.CANCELLED, targeter.outcome)
    }

    @Test fun relativeMoveReportedOffTargetIsAimedAgain() {
        pointer.landings += 9 to -7               // Win32 cursor report: landed 9,-7 off
        targeter.start(2, now)
        pending!!.onMarkers(mapOf(2 to ActionBarSync.ScreenPoint(300, 210)))
        run { if (pointer.log.contains("release")) current = frame(target = 2) }
        assertEquals(listOf("move 300,210", "move 300,210", "press", "release", "move 640,360"), pointer.log)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun cursorThatNeverReachesTheMarkerIsNotClicked() {
        repeat(EnemyClickTargeter.MAX_CORRECTIONS + 1) { pointer.landings += 40 to 40 }
        targeter.start(2, now)
        pending!!.onMarkers(mapOf(2 to ActionBarSync.ScreenPoint(300, 210)))
        run()
        val moves = List(EnemyClickTargeter.MAX_CORRECTIONS + 1) { "move 300,210" }
        assertMissedQuietly(moves + "move 640,360")
    }
}
