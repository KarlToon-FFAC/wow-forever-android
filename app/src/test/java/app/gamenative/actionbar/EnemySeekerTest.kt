package app.gamenative.actionbar

import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import org.junit.Assert.*
import org.junit.Test

class EnemySeekerTest {
    private val tab = BindingCombo.of(Binding.KEY_TAB)
    private var now = 1_000L
    private var sequence = 0L
    private var frame: EnemyFrame? = null
    private val pressed = ArrayList<BindingCombo>()
    private val pressTimes = ArrayList<Long>()
    private val urgentLog = ArrayList<Boolean>()
    private val seeker = EnemySeeker(
        press = { pressed += it; pressTimes += now },
        keyCombo = { if (it == 7) tab else BindingCombo.none() },
        frame = { frame },
        sequence = { sequence },
        urgent = { urgentLog += it },
    )

    private fun world(target: Int, alive: Set<Int> = setOf(1, 2, 3, 4), cycleKey: Int = 7, seq: Int = -1,
                      hasTarget: Boolean = target != 0): EnemyFrame =
        EnemyFrame(true, hasTarget, (1..12).map {
            EnemySlot(it, it in alive, it == target, false, true, 0, 0)
        }, cycleKey, targetSeq = seq)
    private fun publish(target: Int, alive: Set<Int> = setOf(1, 2, 3, 4), cycleKey: Int = 7, seq: Int = -1,
                        hasTarget: Boolean = target != 0) {
        frame = world(target, alive, cycleKey, seq, hasTarget); sequence++
    }
    private fun tick(ms: Long = 40) { now += ms; seeker.step(now) }

    /** Drives the job like the main looper does: each step runs after the delay it asked for. */
    private fun run(limitMs: Long = 5_000, onStep: () -> Unit = {}) {
        val end = now + limitMs
        var delay = seeker.step(now)
        while (delay != null && now < end) { now += delay; onStep(); delay = seeker.step(now) }
    }

    // --- Legacy addon (no target sequence): the target number is the only answer. ---

    @Test fun pressesTargetNearestEnemyUntilTheWantedNumberHoldsTheTarget() {
        publish(0)
        seeker.start(3, now)
        assertNotNull(seeker.step(now))
        assertEquals(listOf(tab), pressed)
        // No answer yet: it waits instead of pressing again.
        tick(); tick()
        assertEquals(1, pressed.size)
        publish(1); tick(10)          // Tab landed on #1: press again at once.
        assertEquals(2, pressed.size)
        publish(4); tick(EnemySeeker.MIN_GAP_MS)   // ...on #4: keep going.
        assertEquals(3, pressed.size)
        publish(3)                    // ...on #3: done, nothing more is pressed.
        assertNull(seeker.step(now + 10))
        tick(500)
        assertEquals(3, pressed.size)
        assertFalse(seeker.active)
        assertEquals(EnemySeeker.Outcome.TARGETED, seeker.outcome)
    }

    @Test fun alreadyTargetedOrMissingEnemyPressesNothing() {
        publish(2)
        seeker.start(2, now); assertNull(seeker.step(now))
        assertEquals(EnemySeeker.Outcome.TARGETED, seeker.outcome)
        publish(2, alive = setOf(1, 2))
        seeker.start(4, now); assertNull(seeker.step(now))
        assertEquals(EnemySeeker.Outcome.GONE, seeker.outcome)
        assertTrue(pressed.isEmpty())
        // Each job switched per-frame reads on and straight back off.
        assertEquals(listOf(true, false, true, false), urgentLog)
    }

    @Test fun unknownCycleKeyOrStaleFramesNeverPress() {
        publish(0, cycleKey = 0)
        seeker.start(1, now); assertNull(seeker.step(now))
        frame = null                       // stale: wait, but never press blindly
        seeker.start(1, now)
        assertEquals(EnemySeeker.POLL_MS, seeker.step(now))
        assertNull(seeker.step(now + EnemySeeker.TOTAL_MS + 1))
        assertTrue(pressed.isEmpty())
        assertEquals(false, urgentLog.last())
    }

    @Test fun repeatsAfterTheAnswerTimeoutWhenTheTargetNumberDidNotChange() {
        publish(0)
        seeker.start(2, now); seeker.step(now)
        assertEquals(EnemySeeker.NO_CHANGE_MS, seeker.answerTimeout)
        tick(EnemySeeker.NO_CHANGE_MS - 10)
        assertEquals(1, pressed.size)
        tick(10)                           // Tab may have picked an unnumbered unit: press again.
        assertEquals(2, pressed.size)
    }

    @Test fun givesUpAfterTheAttemptBudget() {
        publish(0)
        seeker.start(4, now); seeker.step(now)
        var guard = 0
        while (seeker.active && guard++ < 200) { publish(0); sequence++; tick(EnemySeeker.MAX_NO_CHANGE_MS) }
        // Four live enemies: at most six presses, then it stops instead of looping forever.
        assertEquals(6, pressed.size)
        assertFalse(seeker.active)
        assertEquals(EnemySeeker.Outcome.BUDGET, seeker.outcome)
    }

    @Test fun cancelStopsAJobAndAnEnemyThatLeavesEndsIt() {
        publish(0)
        seeker.start(3, now); seeker.step(now)
        seeker.cancel()
        assertEquals(EnemySeeker.Outcome.CANCELLED, seeker.outcome)
        assertEquals(listOf(true, false), urgentLog)
        assertNull(seeker.step(now + 500))
        seeker.start(3, now); publish(1, alive = setOf(1, 2, 4))
        assertNull(seeker.step(now + 500))
        assertEquals(1, pressed.size)
        assertEquals(listOf(true, false, true, false), urgentLog)
    }

    // --- Version 4 addon: the target sequence answers every press. ---

    /** The game takes a press [answerMs] later and lands on the next unit of [order]. */
    private fun simulate(order: List<Int>, answerMs: Long, alive: Set<Int> = setOf(1, 2, 3, 4, 5, 6), startSeq: Int = 10) {
        var seq = startSeq
        var hops = 0
        publish(0, alive, seq = seq)
        run {
            val due = pressTimes.getOrNull(hops) ?: return@run
            if (now - due >= answerMs && hops < order.size) {
                seq = (seq + 1) % 256
                publish(order[hops], alive, seq = seq); hops++
            } else { frame = frame; sequence++ } // the reader keeps decoding unchanged frames
        }
    }

    @Test fun fiveHopsFinishInAFractionOfTheOldTime() {
        val started = now
        seeker.start(6, now)
        // Tab visits #1..#5 before #6; the game answers each press two 60 Hz frames later.
        simulate(listOf(1, 2, 3, 4, 5, 6), answerMs = 33)
        assertEquals(EnemySeeker.Outcome.TARGETED, seeker.outcome)
        assertEquals(6, pressed.size)
        val elapsed = now - started
        // Old loop: at least 120 ms between presses (MIN_GAP) plus 40 ms polls, 6 presses ~ 900 ms.
        // New: every hop follows its answer, bounded by the 45 ms gap.
        assertTrue("took $elapsed ms", elapsed <= 6 * 50 + 10)
        val gaps = pressTimes.zipWithNext { a, b -> b - a }
        assertTrue("gaps $gaps", gaps.all { it in EnemySeeker.MIN_GAP_MS..50 })
        assertEquals(listOf(true, false), urgentLog)
    }

    @Test fun unnumberedToUnnumberedHopIsSeenAtOnce() {
        // Target is a thirteenth enemy (no number); Tab moves to another unnumbered one, then to #2.
        publish(0, setOf(1, 2), seq = 40, hasTarget = true)
        seeker.start(2, now); seeker.step(now)
        assertEquals(1, pressed.size)
        now += 30; publish(0, setOf(1, 2), seq = 41, hasTarget = true); seeker.step(now)
        now += EnemySeeker.MIN_GAP_MS - 30; seeker.step(now)
        // Same number (none) and still a target, but the sequence moved: pressed after 45 ms, not 150.
        assertEquals(2, pressed.size)
        assertEquals(EnemySeeker.MIN_GAP_MS, pressTimes[1] - pressTimes[0])
        now += 30; publish(2, setOf(1, 2), seq = 42); assertNull(seeker.step(now))
        assertEquals(EnemySeeker.Outcome.TARGETED, seeker.outcome)
    }

    @Test fun stopsEarlyOnceTabCyclesBackWithoutReachingTheWantedNumber() {
        // #3 is behind the player: Tab only ever alternates #1 and #2.
        seeker.start(3, now)
        simulate(listOf(1, 2, 1, 2, 1, 2, 1, 2), answerMs = 30, alive = setOf(1, 2, 3))
        assertEquals(EnemySeeker.Outcome.CYCLED, seeker.outcome)
        // #1, #2, then #1 again with every other number seen: three presses, not the budget of five.
        assertEquals(3, pressed.size)
        assertFalse(seeker.active)
        assertEquals(false, urgentLog.last())
    }

    @Test fun stopsWhenTabKeepsTheSameTarget() {
        // Only the current target is in front: Tab answers nothing, twice.
        publish(1, setOf(1, 2), seq = 5)
        seeker.start(2, now)
        run { sequence++ }
        assertEquals(EnemySeeker.Outcome.STUCK, seeker.outcome)
        assertEquals(2, pressed.size)
    }

    @Test fun aSlowGameStretchesTheAnswerTimeoutInsteadOfOvershooting() {
        seeker.start(6, now)
        // 120 ms per answer (a heavy scene): no press may ever be sent before the previous landed.
        simulate(listOf(1, 2, 3, 4, 5, 6), answerMs = 120)
        assertEquals(EnemySeeker.Outcome.TARGETED, seeker.outcome)
        assertEquals(6, pressed.size)
        assertTrue(seeker.answerTimeout > EnemySeeker.NO_CHANGE_MS)
        assertTrue(pressTimes.zipWithNext { a, b -> b - a }.all { it >= 120 })
    }
}
