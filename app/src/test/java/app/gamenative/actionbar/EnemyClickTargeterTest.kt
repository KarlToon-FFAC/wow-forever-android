package app.gamenative.actionbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EnemyClickTargeterTest {
    private inner class FakePointer(var usableNow: Boolean = true) : VirtualPointer {
        val log = mutableListOf<String>()
        val times = mutableMapOf<String, Long>()
        var at = ActionBarSync.ScreenPoint(640, 360)
        var locked = false
        val presses = mutableListOf<Pair<Long, ActionBarSync.ScreenPoint>>()
        /** Offset a relative move lands at, as a reported Win32 cursor position would show; used once per move. */
        val landings = ArrayDeque<Pair<Int, Int>>()
        override val usable get() = usableNow
        override fun position() = at
        override fun moveTo(x: Int, y: Int) {
            val (ox, oy) = landings.removeFirstOrNull() ?: (0 to 0)
            at = ActionBarSync.ScreenPoint(x + ox, y + oy); log += "move $x,$y"
            times.putIfAbsent("move", now); times["lastMove"] = now
        }
        override fun pressLeft() { log += "press"; times["press"] = now; presses += now to at }
        override fun releaseLeft() { log += "release"; times["release"] = now }
        override fun lockMotion(locked: Boolean) { this.locked = locked; log += if (locked) "lock" else "unlock" }
        /** The log without the motion lock entries. */
        val moves get() = log.filter { it != "lock" && it != "unlock" }
    }

    private val pointer = FakePointer()
    private var pending: ActionBarSync.MarkerScanCallback? = null
    private var scans = 0
    private var cancelled = 0
    private var current: EnemyFrame? = frame(target = 0)
    private var now = 1_000L
    /** Game frames at 30 fps; null means the present counter is unknown. */
    private var presentsAt: ((Long) -> Long?) = { (it / 33).coerceAtLeast(1) }
    /** When set, every requested scan is answered with this world on the next tick. */
    private var world: ((Long) -> Map<Int, ActionBarSync.ScreenPoint>)? = null

    private fun frame(target: Int, alive: Set<Int> = setOf(1, 2, 3)) = EnemyFrame(true, target != 0,
        (1..12).map { EnemySlot(it, it in alive, it == target, false, true, 0, 0) }, 303)

    private val targeter = EnemyClickTargeter(
        pointer = { pointer },
        requestScan = { pending = it; scans++ },
        cancelScan = { if (pending === it) { pending = null; cancelled++ } },
        frame = { current },
        presents = { presentsAt(now) },
    )

    /** Runs the job like the main-thread handler does, answering scans from [world] as frames arrive. */
    private fun run(maxMs: Long = 3_000, onTick: (Long) -> Unit = {}) {
        var delay: Long? = 0
        val end = now + maxMs
        while (delay != null && now < end) {
            now += delay
            world?.let { w -> pending?.let { cb -> pending = null; cb.onMarkers(w(now)) } }
            onTick(now)
            delay = targeter.step(now)
        }
    }
    private fun at(x: Int, y: Int) = ActionBarSync.ScreenPoint(x, y)
    private fun confirmOnRelease(index: Int) = { _: Long -> if (pointer.log.contains("release")) current = frame(target = index) }

    @Test fun stillMarkerIsCheckedOnceMoreThenClickedAtItsCentre() {
        world = { mapOf(2 to at(300, 210), 3 to at(900, 100)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.moves)
        assertEquals("first scan plus one check after settling", 2, scans)
        val movedAt = pointer.times.getValue("move"); val pressedAt = pointer.times.getValue("press")
        val releasedAt = pointer.times.getValue("release")
        assertTrue(pressedAt - movedAt >= EnemyClickTargeter.MIN_SETTLE_MS)
        assertTrue(releasedAt - pressedAt >= EnemyClickTargeter.HOLD_MS)
        // The cursor stays on the bar until WoW has handled the button-up.
        assertTrue(pointer.times.getValue("lastMove") - releasedAt >= EnemyClickTargeter.RESTORE_DELAY_MS)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        assertEquals(1, targeter.attempts)
        assertEquals(at(300, 210), targeter.clickedAt)
        assertFalse(targeter.active)
        assertFalse("motion lock released", pointer.locked)
    }

    @Test fun settlesForTwoPresentedFramesNotAFixedDelay() {
        presentsAt = { it / 16 }                                     // 60 fps
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        val settle = pointer.times.getValue("press") - pointer.times.getValue("move")
        assertTrue("60 fps settles fast ($settle ms)", settle < EnemyClickTargeter.SETTLE_MS)
        // Unknown frame count: the timed limit applies.
        presentsAt = { null }; current = frame(0); pointer.log.clear(); pointer.times.clear()
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertTrue(pointer.times.getValue("press") - pointer.times.getValue("move") >= EnemyClickTargeter.SETTLE_MS)
    }

    @Test fun movingPlateIsFollowedAndLedSoThePressLandsOnIt() {
        val start = now
        // The camera turns: the plate slides right at 150 px/s and drifts down at 40 px/s.
        val plateAt = { t: Long -> at(300 + ((t - start) * 150 / 1000).toInt(), 210 + ((t - start) * 40 / 1000).toInt()) }
        world = { t -> mapOf(2 to plateAt(t)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        val (pressedAt, where) = pointer.presses.single()
        val truth = plateAt(pressedAt)
        assertTrue("press at $where, plate at $truth", abs(where.x - truth.x) <= 4 && abs(where.y - truth.y) <= 3)
        assertTrue("re-aimed", pointer.moves.count { it.startsWith("move") } >= 3)
        // The first position alone would have been far off by then.
        assertTrue(truth.x - 300 > 10)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun markerHiddenOnTheCheckIsClickedWhereTheCursorIs() {
        var first = true
        world = { if (first) { first = false; mapOf(2 to at(300, 210)) } else emptyMap() }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.moves)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun unconfirmedClickIsRetriedOnceWithAFreshScanThenEndsQuietly() {
        var x = 300
        world = { mapOf(2 to at(x, 210)) }
        targeter.start(2, now)
        val started = now
        run(onTick = { if (pointer.log.count { it == "release" } == 1) x = 320 })   // plate moved after the first try
        assertEquals(listOf("move 300,210", "press", "release", "move 320,210", "press", "release", "move 640,360"), pointer.moves)
        assertEquals(EnemyClickTargeter.MAX_ATTEMPTS, targeter.attempts)
        assertMissedQuietly(pointer.log.toList())
        assertTrue(now - started >= EnemyClickTargeter.CONFIRM_MS + EnemyClickTargeter.VERIFY_MS)
    }

    @Test fun secondAttemptThatSelectsTheEnemyCounts() {
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = { if (pointer.log.count { it == "release" } == 2) current = frame(target = 2) })
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        assertEquals(2, targeter.attempts)
        assertEquals("move 640,360", pointer.moves.last())
        assertFalse(pointer.locked)
    }

    @Test fun confirmationBeforeTheRetryDeadlineNeedsNoSecondClick() {
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = { if (pointer.times["release"]?.let { now - it >= EnemyClickTargeter.CONFIRM_MS - 40 } == true) current = frame(target = 2) })
        assertEquals(1, targeter.attempts)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun plateGoneBeforeTheRetryEndsAndRestores() {
        var tries = 0
        world = { if (pointer.log.contains("release")) emptyMap() else mapOf(2 to at(300, 210)).also { tries++ } }
        targeter.start(2, now)
        run()
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.moves)
        assertMissedQuietly(pointer.log.toList())
    }

    @Test fun anotherUnitTargetedByTheClickIsNotCorrectedByAnyKey() {
        world = { mapOf(1 to at(50, 60)) }
        targeter.start(1, now)
        run(onTick = { if (pointer.log.contains("release")) current = frame(target = 3) })   // the click landed on #3
        assertEquals(EnemyClickTargeter.Outcome.MISSED, targeter.outcome)
        assertTrue(pointer.moves.all { it.startsWith("move") || it == "press" || it == "release" })
    }

    private fun assertMissedQuietly(expectedLog: List<String> = emptyList()) {
        assertEquals(EnemyClickTargeter.Outcome.MISSED, targeter.outcome)
        assertFalse(targeter.active)
        assertEquals(expectedLog, pointer.log)
        assertFalse(pointer.locked)
        // The job is over: later steps do nothing, and the targeter has no way to press a key anyway.
        assertNull(targeter.step(now + 5_000))
        assertEquals(expectedLog, pointer.log)
    }

    @Test fun occludedMarkerEndsQuietlyWithoutClicking() {
        targeter.start(3, now)
        pending!!.onMarkers(mapOf(1 to at(10, 10)))   // #3 is behind a tree trunk
        run()
        assertMissedQuietly()
    }

    @Test fun duplicateOrOffScreenMarkerEndsQuietly() {
        targeter.start(2, now)
        pending!!.onMarkers(emptyMap())
        run()
        assertMissedQuietly()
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
        pending!!.onMarkers(mapOf(2 to at(300, 210)))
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

    @Test fun otherPointerMotionIsLockedOutFromTheFirstMoveUntilTheCursorIsBack() {
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("lock", "move 300,210", "press", "release", "move 640,360", "unlock"), pointer.log)
    }

    @Test fun cancelAtAnyPointReleasesTheButtonRestoresAndUnlocks() {
        for (cancelAfter in listOf("move 300,210", "press", "release")) {
            pointer.log.clear(); current = frame(0)
            world = { mapOf(2 to at(300, 210)) }
            targeter.start(2, now)
            run(maxMs = 2_000, onTick = { if (pointer.log.lastOrNull() == cancelAfter) targeter.cancel() })
            assertEquals(cancelAfter, EnemyClickTargeter.Outcome.CANCELLED, targeter.outcome)
            assertFalse(cancelAfter, pointer.locked)
            assertEquals(cancelAfter, pointer.log.count { it == "press" }, pointer.log.count { it == "release" })
            assertEquals(cancelAfter, "move 640,360", pointer.moves.last())
        }
        // Cancelling while still waiting for a frame withdraws the scan.
        world = null
        targeter.start(2, now)
        targeter.cancel()
        assertNull(pending)
    }

    @Test fun timingSpansSeveralGameFrames() {
        assertTrue(EnemyClickTargeter.SETTLE_FRAMES >= 2)
        assertTrue(EnemyClickTargeter.SETTLE_MS >= 99)
        assertTrue(EnemyClickTargeter.HOLD_MS >= 50)
        assertTrue(EnemyClickTargeter.RESTORE_DELAY_MS >= 132)
        assertTrue(EnemyClickTargeter.CONFIRM_MS >= EnemyClickTargeter.RESTORE_DELAY_MS)
    }

    @Test fun relativeMoveReportedOffTargetIsAimedAgain() {
        pointer.landings += 9 to -7               // Win32 cursor report: landed 9,-7 off
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("move 300,210", "move 300,210", "press", "release", "move 640,360"), pointer.moves)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun cursorThatNeverReachesTheMarkerIsNotClicked() {
        repeat(EnemyClickTargeter.MAX_CORRECTIONS + 1) { pointer.landings += 40 to 40 }
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run()
        val moves = List(EnemyClickTargeter.MAX_CORRECTIONS + 1) { "move 300,210" }
        assertMissedQuietly(listOf("lock") + moves + "move 640,360" + "unlock")
    }
}
