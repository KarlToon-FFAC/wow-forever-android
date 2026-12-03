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
        override fun press(button: NameplateClickButton) {
            log += if (button == NameplateClickButton.LEFT) "press" else "press right"
            times["press"] = now; presses += now to at; heldAtPress += sticksHeld
        }
        override fun release(button: NameplateClickButton) {
            log += if (button == NameplateClickButton.LEFT) "release" else "release right"
            times["release"] = now
        }
        override fun lockMotion(locked: Boolean) { this.locked = locked; log += if (locked) "lock" else "unlock" }
        /** Thumbstick holds, kept out of [log]; and whether they were held at each press. */
        val stickHolds = mutableListOf<Boolean>()
        var sticksHeld = false
        val heldAtPress = mutableListOf<Boolean>()
        var stickIdle = Long.MAX_VALUE
        override fun holdSticks(held: Boolean) { sticksHeld = held; stickHolds += held }
        override fun stickIdleMs() = stickIdle
        /** The log without the motion lock entries. */
        val moves get() = log.filter { it != "lock" && it != "unlock" }
        /** Cursor jumps onto a bar: every move except the final way back. */
        val hops get() = moves.filter { it.startsWith("move") }.dropLast(1)
    }

    private val pointer = FakePointer()
    private var pending: ActionBarSync.MarkerScanCallback? = null
    private var scans = 0
    private var cancelled = 0
    private var current: EnemyFrame? = frame(target = 0)
    private var now = 1_000L
    /** Game frames at 30 fps; null means the present counter is unknown. */
    private var presentsAt: ((Long) -> Long?) = { (it / 33).coerceAtLeast(1) }
    /** When set, every requested scan is answered with this world by the next presented frame. */
    private var world: ((Long) -> Map<Int, ActionBarSync.ScreenPoint>)? = null
    private var answeredFrame: Long? = null
    /**
     * The game's own hover, as the relay reports it: when set, a numbered plate counts as under the
     * game's cursor only once the cursor has sat on its bar for this long (WoW takes a move frames
     * after the drawn cursor shows it). Null: the relay cannot tell (old addon, secret answer).
     */
    private var gameLagMs: Long? = null
    private val trail = mutableListOf<Pair<Long, ActionBarSync.ScreenPoint>>()
    private var urgent = false
    /** The game's input mode over time, as the relay reports it (0 = unknown, the default). */
    private var modeAt: (Long) -> Int = { 0 }
    private val urgentLog = mutableListOf<Boolean>()

    /** The relayed frame with each live slot's hover word filled in from [gameLagMs]. */
    private fun relayed(): EnemyFrame? {
        val base = current?.copy(inputMode = modeAt(now)) ?: return null
        val lag = gameLagMs ?: return base
        val plates = world?.invoke(now).orEmpty()
        // The game still has the cursor where it was [lag] ms ago (nowhere known yet: on no plate).
        val seen = trail.lastOrNull { it.first <= now - lag }?.second
        val sinceSeen = seen != null && trail.filter { it.first > now - lag }.all { it.second == seen }
        val hoverOf = { k: Int ->
            val plate = plates[k]
            if (plate != null && sinceSeen && EnemyClickTargeter.onBar(seen!!, plate)) EnemySlot.HOVER_YES else EnemySlot.HOVER_NO
        }
        return base.copy(slots = base.slots.map { if (it.exists) it.copy(key = hoverOf(it.index)) else it })
    }

    private fun frame(target: Int, alive: Set<Int> = setOf(1, 2, 3), hasTarget: Boolean = target != 0) = EnemyFrame(true, hasTarget,
        (1..12).map { EnemySlot(it, it in alive, it == target, false, true, 0, 0) }, 303)

    private val targeter = EnemyClickTargeter(
        pointer = { pointer },
        requestScan = { pending = it; scans++ },
        cancelScan = { if (pending === it) { pending = null; cancelled++ } },
        frame = { relayed() },
        presents = { presentsAt(now) },
        urgentRelay = { urgent = it; urgentLog += it },
    )

    /**
     * Runs the job like the main-thread handler does. A scan is answered by the next presented frame only,
     * as on the present thread: two answers never come from the same frame.
     */
    private fun run(maxMs: Long = 3_000, onTick: (Long) -> Unit = {}) {
        var delay: Long? = 0
        val end = now + maxMs
        while (delay != null && now < end) {
            now += delay
            val presented = presentsAt(now)
            world?.let { w ->
                pending?.let { cb ->
                    if (presented == null || presented != answeredFrame) { pending = null; answeredFrame = presented; cb.onMarkers(w(now)) }
                }
            }
            onTick(now)
            if (trail.lastOrNull()?.second != pointer.at) trail += now to pointer.at
            delay = targeter.step(now)
            if (trail.lastOrNull()?.second != pointer.at) trail += now to pointer.at
        }
    }
    private fun at(x: Int, y: Int) = ActionBarSync.ScreenPoint(x, y)
    private fun confirmOnRelease(index: Int) = { _: Long -> if (pointer.log.any { it.startsWith("release") }) current = frame(target = index) }

    @Test fun stillMarkerIsClickedWithOneJumpAndNoCheckAfterMoving() {
        gameLagMs = 40
        world = { mapOf(2 to at(300, 210), 3 to at(900, 100)) }
        val started = now
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("lock", "move 300,210", "press", "release", "move 640,360", "unlock"), pointer.log)
        assertEquals("both reads happen before the cursor moves", 2, scans)
        assertEquals(1, targeter.jumps)
        val movedAt = pointer.times.getValue("move"); val pressedAt = pointer.times.getValue("press")
        val releasedAt = pointer.times.getValue("release")
        assertTrue("pressed only once the game has the cursor there", pressedAt - movedAt >= 40)
        assertTrue("snappy: pressed ${pressedAt - started} ms after the release of the wheel", pressedAt - started <= 140)
        assertTrue(releasedAt - pressedAt >= EnemyClickTargeter.HOLD_MS)
        // The cursor stays on the bar until WoW has handled the button-up.
        assertTrue(pointer.times.getValue("lastMove") - releasedAt >= EnemyClickTargeter.RESTORE_DELAY_MS)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        assertEquals(1, targeter.attempts)
        assertEquals(at(300, 210), targeter.clickedAt)
        assertFalse(targeter.active)
        assertFalse("motion lock released", pointer.locked)
    }

    @Test fun pressWaitsForTheGameToHaveTheCursorOnThePlateHoweverLongItLags() {
        // The drawn cursor is on the plate at once; the game takes the move 120 ms later (slow frames,
        // a long GPU queue). Pressing on the old schedule clicked where the cursor had been.
        gameLagMs = 120
        world = { mapOf(2 to at(80, 210)) }                // far left, far from the cursor's old spot
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        val movedAt = pointer.times.getValue("move"); val pressedAt = pointer.times.getValue("press")
        assertTrue("pressed ${pressedAt - movedAt} ms after the move", pressedAt - movedAt >= 120)
        assertTrue("and right after the game showed the hover", pressedAt - movedAt <= 120 + 2 * EnemyClickTargeter.POLL_MS)
        assertEquals(listOf("move 80,210", "press", "release", "move 640,360"), pointer.moves)
        assertEquals(1, targeter.attempts)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        // The relay is read every frame only while the job runs.
        assertEquals(listOf(true, false), urgentLog.distinct())
        assertFalse(urgent)
    }

    @Test fun gameThatNeverShowsTheHoverIsPressedAfterTheHoverWait() {
        gameLagMs = 100_000
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        val settle = pointer.times.getValue("press") - pointer.times.getValue("move")
        assertTrue("$settle ms", settle >= EnemyClickTargeter.HOVER_WAIT_MS && settle <= EnemyClickTargeter.HOVER_WAIT_MS + 2 * EnemyClickTargeter.POLL_MS)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun relayFramesFromBeforeTheMoveNeverCountAsAHover() {
        // Relay frames older than the move say "not under the cursor": that is never taken as a yes.
        gameLagMs = 60
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertTrue(pointer.times.getValue("press") - pointer.times.getValue("move") >= 60)
    }

    @Test fun settlesForPresentedFramesNotAFixedDelayWithoutAHoverAnswer() {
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

    private fun assertMovingPlateIsHitWithOneJump(vx: Int, vy: Int) {
        gameLagMs = 50
        val start = now
        val plateAt = { t: Long -> at(300 + ((t - start) * vx / 1000).toInt(), 210 + ((t - start) * vy / 1000).toInt()) }
        world = { t -> mapOf(2 to plateAt(t)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        val (pressedAt, where) = pointer.presses.single()
        val truth = plateAt(pressedAt)
        assertTrue("$vx,$vy px/s: press at $where, plate at $truth", EnemyClickTargeter.onBar(where, truth))
        // Never chased: one jump onto the bar, one press, one way back.
        assertEquals("$vx,$vy px/s: ${pointer.log}", 1, pointer.hops.size)
        assertEquals(1, targeter.jumps)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun walkingMobIsHitWithOneLedJumpInsteadOfBeingChased() {
        // The mob walks: the plate slides right at 150 px/s and drifts down at 40 px/s.
        assertMovingPlateIsHitWithOneJump(150, 40)
    }

    @Test fun fastPlateIsStillHitWithOneJump() {
        // Strafing past a running mob: 600 px/s sideways, 90 px/s down. Its first position would miss.
        assertMovingPlateIsHitWithOneJump(600, 90)
        val (pressedAt, _) = pointer.presses.single()
        assertTrue((pressedAt - 1_000) * 600 / 1000 > EnemyClickTargeter.BAR_HALF_WIDTH_PX)
    }

    @Test fun smallWobbleIsNotLedNorChased() {
        var odd = false
        world = { odd = !odd; mapOf(2 to at(if (odd) 300 else 301, 210)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("move 301,210", "press", "release", "move 640,360"), pointer.moves)
    }

    @Test fun markerHiddenInTheSecondFrameIsClickedAtTheFirstSighting() {
        var first = true
        world = { if (first) { first = false; mapOf(2 to at(300, 210)) } else emptyMap() }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.moves)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun noSecondFrameStillJumpsOnceWithoutALead() {
        targeter.start(2, now)
        pending!!.onMarkers(mapOf(2 to at(300, 210)))
        run(onTick = confirmOnRelease(2))           // world is null: the probe frame never comes
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.moves)
        assertEquals(1, cancelled)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun unconfirmedClickIsPressedAgainWithoutAHopWhileTheCursorIsOnTheBar() {
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        val started = now
        run()
        assertEquals(listOf("move 300,210", "press", "release", "press", "release", "move 640,360"), pointer.moves)
        assertEquals(EnemyClickTargeter.MAX_ATTEMPTS, targeter.attempts)
        assertEquals(1, targeter.jumps)
        assertMissedQuietly(pointer.log.toList())
        assertTrue(now - started >= EnemyClickTargeter.CONFIRM_MS + EnemyClickTargeter.VERIFY_MS)
    }

    @Test fun retryAfterThePlateWalkedOffTheBarJumpsOnceMore() {
        var x = 300
        world = { mapOf(2 to at(x, 210)) }
        targeter.start(2, now)
        run(onTick = { if (pointer.log.count { it == "release" } == 1) x = 330 })   // plate moved after the first try
        assertEquals(listOf("move 300,210", "press", "release", "move 330,210", "press", "release", "move 640,360"), pointer.moves)
        assertEquals(EnemyClickTargeter.MAX_ATTEMPTS, targeter.attempts)
        assertMissedQuietly(pointer.log.toList())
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
        world = { if (pointer.log.contains("release")) emptyMap() else mapOf(2 to at(300, 210)) }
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

    @Test fun alreadyTargetedNeedsNoLeftClick() {
        current = frame(target = 2)
        targeter.start(2, now)
        assertNull(pending)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun rightClickUsesTheRightButtonOnBothEdges() {
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now, NameplateClickButton.RIGHT)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("lock", "move 300,210", "press right", "release right", "move 640,360", "unlock"), pointer.log)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        assertEquals(NameplateClickButton.RIGHT, targeter.button)
    }

    @Test fun rightClickOnTheEnemyAlreadyTargetedStillActsOnIt() {
        // Right click = target and start attacking: an already targeted mob still gets the click.
        current = frame(target = 2)
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now, NameplateClickButton.RIGHT)
        run()
        assertEquals(listOf("move 300,210", "press right", "release right", "move 640,360"), pointer.moves)
        assertEquals(1, targeter.attempts)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun otherPointerMotionIsLockedOutFromTheFirstMoveUntilTheCursorIsBack() {
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("lock", "move 300,210", "press", "release", "move 640,360", "unlock"), pointer.log)
    }

    @Test fun cancelAtAnyPointReleasesTheButtonRestoresAndUnlocks() {
        for (button in NameplateClickButton.entries) for (cancelAfter in listOf("move 300,210", "press", "release")) {
            val suffix = if (button == NameplateClickButton.RIGHT && cancelAfter != "move 300,210") " right" else ""
            pointer.log.clear(); current = frame(0)
            world = { mapOf(2 to at(300, 210)) }
            targeter.start(2, now, button)
            run(maxMs = 2_000, onTick = { if (pointer.log.lastOrNull() == cancelAfter + suffix) targeter.cancel() })
            assertEquals(cancelAfter, EnemyClickTargeter.Outcome.CANCELLED, targeter.outcome)
            assertFalse(cancelAfter, pointer.locked)
            assertEquals(cancelAfter, pointer.log.count { it.startsWith("press") }, pointer.log.count { it.startsWith("release") })
            assertEquals(cancelAfter, "move 640,360", pointer.moves.last())
        }
        // Cancelling while still waiting for a frame withdraws the scan.
        world = null
        targeter.start(2, now)
        targeter.cancel()
        assertNull(pending)
    }

    @Test fun timingIsShortButSpansGameFrames() {
        // Without a hover answer, a presented frame may predate the move by up to three frames.
        assertTrue(EnemyClickTargeter.SETTLE_FRAMES >= 4)
        assertTrue(EnemyClickTargeter.MIN_SETTLE_MS >= 50)
        assertTrue(EnemyClickTargeter.SETTLE_MS in 120..180)
        assertTrue(EnemyClickTargeter.HOVER_WAIT_MS in EnemyClickTargeter.SETTLE_MS..260)
        assertTrue(EnemyClickTargeter.HOLD_MS in 40..60)
        assertTrue(EnemyClickTargeter.RESTORE_DELAY_MS in 80..132)
        assertTrue(EnemyClickTargeter.CONFIRM_MS >= EnemyClickTargeter.RESTORE_DELAY_MS)
        assertTrue(EnemyClickTargeter.MAX_CORRECTIONS <= 1)
    }

    @Test fun relativeMoveReportedOffTheBarIsAimedAgainOnce() {
        pointer.landings += 9 to -7               // Win32 cursor report: landed 9,-7 off, above the bar
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("move 300,210", "move 300,210", "press", "release", "move 640,360"), pointer.moves)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun relativeMoveRoundedAFewPixelsButStillOnTheBarIsNotCorrected() {
        pointer.landings += 3 to 1                // pointer rounding: still well inside the bar
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.moves)
    }

    @Test fun cursorThatNeverReachesTheMarkerIsNotClicked() {
        repeat(EnemyClickTargeter.MAX_CORRECTIONS + 1) { pointer.landings += 40 to 40 }
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run()
        val moves = List(EnemyClickTargeter.MAX_CORRECTIONS + 1) { "move 300,210" }
        assertMissedQuietly(listOf("lock") + moves + "move 640,360" + "unlock")
    }

    // "点击当前目标姓名板": the current target's own plate.

    @Test fun currentTargetWithoutANumberIsClickedOnItsTargetMarker() {
        current = frame(target = 0, hasTarget = true)              // a friendly NPC is targeted
        world = { mapOf(EnemyMarker.TARGET to at(500, 300), 2 to at(300, 210)) }
        targeter.startCurrentTarget(now, NameplateClickButton.RIGHT)
        run()
        assertEquals(listOf("lock", "move 500,300", "press right", "release right", "move 640,360", "unlock"), pointer.log)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        assertEquals(1, targeter.attempts)
        assertTrue(pointer.times.getValue("lastMove") - pointer.times.getValue("release") >= EnemyClickTargeter.RESTORE_DELAY_MS)
    }

    @Test fun numberedCurrentTargetIsFoundThroughTheRelayAndLeftClicked() {
        current = frame(target = 3)
        world = { mapOf(2 to at(300, 210), 3 to at(700, 200)) }
        targeter.startCurrentTarget(now, NameplateClickButton.LEFT)
        run()
        assertEquals(listOf("lock", "move 700,200", "press", "release", "move 640,360", "unlock"), pointer.log)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun currentTargetMarkerIsUsedEvenWhenTheRelayIsStale() {
        current = null
        world = { mapOf(EnemyMarker.TARGET to at(500, 300)) }
        targeter.startCurrentTarget(now, NameplateClickButton.LEFT)
        run()
        assertEquals(listOf("move 500,300", "press", "release", "move 640,360"), pointer.moves)
    }

    @Test fun noTargetDoesNothingAtAll() {
        current = frame(target = 0, hasTarget = false)
        world = { mapOf(2 to at(300, 210)) }
        for (button in NameplateClickButton.entries) {
            targeter.startCurrentTarget(now, button)
            assertNull("no scan without a target", pending)
            assertMissedQuietly()
        }
        assertEquals(0, scans)
    }

    @Test fun targetWhosePlateIsNotOnScreenDoesNotTouchTheCursor() {
        // Unnumbered target, no target marker in the frame (plate off screen or hidden).
        current = frame(target = 0, hasTarget = true)
        world = { mapOf(2 to at(300, 210)) }
        targeter.startCurrentTarget(now, NameplateClickButton.RIGHT)
        run()
        assertMissedQuietly()
        // Numbered target whose own marker is hidden behind another plate.
        current = frame(target = 3)
        targeter.startCurrentTarget(now, NameplateClickButton.LEFT)
        run()
        assertMissedQuietly()
        // No frame at all.
        world = null
        targeter.startCurrentTarget(now, NameplateClickButton.LEFT)
        run()
        assertMissedQuietly()
    }

    @Test fun movingCurrentTargetIsAlsoHitWithOneJump() {
        current = frame(target = 0, hasTarget = true)
        val start = now
        val plateAt = { t: Long -> at(500 + ((t - start) * 200 / 1000).toInt(), 300) }
        world = { t -> mapOf(EnemyMarker.TARGET to plateAt(t)) }
        targeter.startCurrentTarget(now, NameplateClickButton.LEFT)
        run()
        val (pressedAt, where) = pointer.presses.single()
        assertTrue(EnemyClickTargeter.onBar(where, plateAt(pressedAt)))
        assertEquals(1, pointer.hops.size)
    }

    // Touching a stick (or gyro-as-right-stick) right before a click.

    private val gamepadMode = EnemyFrame.INPUT_KNOWN or EnemyFrame.INPUT_GAMEPAD
    private val mouseMode = EnemyFrame.INPUT_KNOWN

    @Test fun sticksReadCentredForTheWholeClickAndComeBackAfter() {
        gameLagMs = 40
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        assertTrue("held before the first scan", pointer.sticksHeld)
        run(onTick = confirmOnRelease(2))
        assertEquals(listOf(true, false), pointer.stickHolds)
        assertEquals(listOf(true), pointer.heldAtPress)
        assertFalse(pointer.sticksHeld)
        assertEquals(0, targeter.wakes)
        assertEquals(listOf("lock", "move 300,210", "press", "release", "move 640,360", "unlock"), pointer.log)
    }

    @Test fun gamepadModeIsLeftBeforeTheCursorGoesToThePlate() {
        // The stick was just used: the game is in gamepad mode (cursor hidden, plates take no mouse).
        // A one-pixel mouse move wakes it; only once the relay shows mouse mode does the cursor jump.
        gameLagMs = 40
        var awokeAt: Long? = null
        modeAt = { t -> if (pointer.log.any { it == "move 641,360" } && (awokeAt ?: t.also { awokeAt = it + 50 }) <= t) mouseMode else gamepadMode }
        world = { mapOf(2 to at(80, 210)) }
        targeter.start(2, now)
        assertEquals("no scan while the game is not taking the mouse", 0, scans)
        run(onTick = confirmOnRelease(2))
        val moves = pointer.moves.filter { it.startsWith("move") }
        assertEquals("move 641,360", moves.first())
        val jump = pointer.moves.indexOf("move 80,210")
        assertTrue(pointer.log.toString(), jump > 0 && pointer.moves.subList(0, jump).all { it == "move 641,360" || it == "move 640,360" })
        assertTrue("the plate was read after the wake", scans >= 2)
        assertEquals(1, targeter.wakes)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        assertEquals(1, targeter.attempts)
        assertEquals(listOf(true), pointer.heldAtPress)
        assertEquals("the way back is the spot from before the wake", "move 640,360", pointer.moves.last())
        assertFalse(pointer.locked || pointer.sticksHeld)
    }

    @Test fun mouselookOrFreeLookAfterTheRightStickAlsoWakesTheMouse() {
        for (look in listOf(EnemyFrame.INPUT_MOUSELOOK, EnemyFrame.INPUT_FREELOOK)) {
            pointer.log.clear(); current = frame(0); scans = 0; trail.clear()
            gameLagMs = 40
            modeAt = { if (pointer.log.any { it == "move 641,360" }) mouseMode else mouseMode or look }
            world = { mapOf(2 to at(300, 210)) }
            targeter.start(2, now)
            run(onTick = confirmOnRelease(2))
            assertEquals(1, targeter.wakes)
            assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
            assertTrue(pointer.log.toString(), pointer.moves.indexOf("move 641,360") < pointer.moves.indexOf("move 300,210"))
        }
    }

    @Test fun noRelayedModeButAStickJustMovedStillWakesBriefly() {
        gameLagMs = 40
        pointer.stickIdle = 300
        world = { mapOf(2 to at(300, 210)) }
        val started = now
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(1, targeter.wakes)
        assertEquals("move 641,360", pointer.moves.first())
        assertTrue(pointer.times.getValue("lastMove") >= started + EnemyClickTargeter.WAKE_BLIND_MS)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        // Sticks untouched for long: no wake at all.
        pointer.stickIdle = EnemyClickTargeter.STICK_RECENT_MS + 1; pointer.log.clear(); current = frame(0)
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        assertEquals(0, targeter.wakes)
        assertEquals(listOf("move 300,210", "press", "release", "move 640,360"), pointer.moves)
    }

    @Test fun gameThatStaysInGamepadModeIsFedMouseInputThenClickedAnyway() {
        modeAt = { gamepadMode }
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(onTick = confirmOnRelease(2))
        val nudges = pointer.moves.takeWhile { it != "move 300,210" }
        assertTrue("repeated mouse input while waiting: $nudges", nudges.size >= 3)
        assertTrue(pointer.times.getValue("press") - 1_000 >= EnemyClickTargeter.WAKE_TIMEOUT_MS)
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
        assertFalse(pointer.sticksHeld || pointer.locked)
    }

    @Test fun cursorPutBackByTheGameIsAimedAgainInsteadOfClickedThere() {
        // Leaving gamepad mode the game may return its cursor to the spot it hid it at.
        gameLagMs = 40
        var warped = false
        world = { mapOf(2 to at(80, 210)) }
        targeter.start(2, now)
        run(onTick = {
            if (!warped && pointer.log.lastOrNull() == "move 80,210") { warped = true; pointer.at = at(640, 432) }
            confirmOnRelease(2)(it)
        })
        assertEquals(listOf("move 80,210", "move 80,210", "press", "release", "move 640,360"), pointer.moves)
        assertTrue(EnemyClickTargeter.onBar(pointer.presses.single().second, at(80, 210)))
        assertEquals(EnemyClickTargeter.Outcome.CLICKED, targeter.outcome)
    }

    @Test fun cancelWhileWakingRestoresUnlocksAndFreesTheSticks() {
        modeAt = { gamepadMode }
        world = { mapOf(2 to at(300, 210)) }
        targeter.start(2, now)
        run(maxMs = 60)
        assertTrue(targeter.active && pointer.sticksHeld && pointer.locked)
        targeter.cancel()
        assertEquals(EnemyClickTargeter.Outcome.CANCELLED, targeter.outcome)
        assertFalse(pointer.sticksHeld || pointer.locked)
        assertEquals("move 640,360", pointer.moves.last())
        assertTrue(pointer.log.none { it.startsWith("press") })
    }

    @Test fun noJobLeavesTheSticksHeld() {
        // Ends without a click (no plate, unusable pointer, already targeted): sticks are never left centred.
        targeter.start(2, now); run()
        current = frame(target = 2); targeter.start(2, now)
        pointer.usableNow = false; current = frame(0); targeter.start(2, now)
        assertFalse(pointer.sticksHeld)
        assertEquals(pointer.stickHolds.count { it }, pointer.stickHolds.count { !it })
    }
}
