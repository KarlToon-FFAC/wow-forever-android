package app.gamenative.actionbar

import com.winlator.inputcontrols.BindingCombo

/**
 * Selects a numbered enemy even though the game refuses to target `nameplateN` units.
 *
 * The addon relays the key of the player's "target nearest enemy" binding (Tab), for every number
 * whether it holds the current target, and (version 4) a target sequence that steps on every
 * PLAYER_TARGET_CHANGED. Releasing the radial menu on number N presses that key and watches the
 * relay frame by frame: the job ends when N is the target, and otherwise presses again the moment the
 * previous press is seen to land (the sequence moved, or the target number changed), until N appears,
 * the unit disappears, the key is unknown, Tab cycles back without reaching N, or the budget is spent.
 * Stale frames never cause a press, so a vanished unit is never "targeted" blindly. Tab mode only ever
 * presses the cycle key: it never moves or clicks the pointer.
 *
 * While a job runs, [urgent] asks the frame reader to decode every presented frame (instead of every
 * 40 ms), and it is switched off as soon as the job finishes or is cancelled.
 */
internal class EnemySeeker(
    private val press: (BindingCombo) -> Unit,
    private val keyCombo: (Int) -> BindingCombo = ActionBarSync::keyCombo,
    private val frame: (Long) -> EnemyFrame? = { EnemySync.frame(it) },
    private val sequence: () -> Long = { EnemySync.sequence },
    private val urgent: (Boolean) -> Unit = { EnemySync.seeking = it },
) {
    private var wanted = 0
    private var startedAt = 0L
    private var attempts = 0
    private var awaiting = false
    /** The current press has been seen to land (counted once, then only the gap is waited out). */
    private var answered = false
    private var pressedAt = 0L
    private var pressSequence = 0L
    private var beforeIndex = 0
    private var beforeSeq = -1
    private var beforeHasTarget = false
    private var quietHops = 0
    private val visits = IntArray(EnemyWire.MAX_SLOTS + 1)
    /** Learnt press-to-answer latency (ms), so a slow game is never pressed again before it answered. */
    private var latency = INITIAL_LATENCY_MS

    val active: Boolean get() = wanted != 0
    /** Number of cycle-key presses sent by the current or last job. */
    var presses = 0
        private set
    /** Why the current or last job ended (for tests and logs). */
    var outcome: Outcome = Outcome.NONE
        private set

    enum class Outcome { NONE, RUNNING, TARGETED, GONE, NO_KEY, CYCLED, STUCK, BUDGET, TIMEOUT, CANCELLED }

    fun start(index: Int, now: Long) {
        wanted = index; startedAt = now; attempts = 0; presses = 0; awaiting = false; quietHops = 0
        visits.fill(0); outcome = Outcome.RUNNING
        urgent(true)
    }

    fun cancel() {
        if (wanted != 0) outcome = Outcome.CANCELLED
        wanted = 0; awaiting = false; urgent(false)
    }

    /** How long a press may go unanswered before it counts as "Tab did not change the target". */
    val answerTimeout: Long get() = (latency * 3).coerceIn(NO_CHANGE_MS, MAX_NO_CHANGE_MS)

    /** Advances the job. Returns the delay until the next step, or null once finished. */
    fun step(now: Long): Long? {
        if (wanted == 0) return null
        if (now - startedAt > TOTAL_MS) return finish(Outcome.TIMEOUT)
        val current = frame(now) ?: return POLL_MS
        val enemy = current.slot(wanted)
        if (enemy == null || !enemy.exists) return finish(Outcome.GONE)
        if (enemy.target) {
            if (awaiting) learn(now - pressedAt)
            return finish(Outcome.TARGETED)
        }
        if (awaiting && !answered) {
            val landed = sequence() > pressSequence && changed(current)
            if (!landed) {
                if (now - pressedAt < answerTimeout) return FAST_POLL_MS
                // Unanswered: with a sequence this is a real "Tab kept the same target"; without one
                // the target may simply have moved to an unnumbered unit.
                if (current.targetSeq >= 0 && beforeSeq >= 0 && ++quietHops >= MAX_QUIET_HOPS) return finish(Outcome.STUCK)
            } else {
                learn(now - pressedAt)
                quietHops = 0; answered = true
                if (cycled(current)) return finish(Outcome.CYCLED)
            }
        }
        if (awaiting) {
            if (now - pressedAt < MIN_GAP_MS) return MIN_GAP_MS - (now - pressedAt)
            awaiting = false
        }
        val maximum = (current.slots.count { it.exists } + 2).coerceIn(MIN_ATTEMPTS, MAX_ATTEMPTS)
        if (attempts >= maximum) return finish(Outcome.BUDGET)
        val combo = keyCombo(current.cycleKey)
        if (combo.isEmpty) return finish(Outcome.NO_KEY)
        if (attempts == 0) current.targetIndex.takeIf { it != 0 }?.let { visits[it]++ }
        press(combo)
        attempts++; presses++
        awaiting = true; answered = false; pressedAt = now; pressSequence = sequence()
        beforeIndex = current.targetIndex; beforeSeq = current.targetSeq; beforeHasTarget = current.hasTarget
        return FAST_POLL_MS
    }

    private fun changed(current: EnemyFrame): Boolean =
        if (current.targetSeq >= 0 && beforeSeq >= 0) current.targetSeq != beforeSeq
        else current.targetIndex != beforeIndex || current.hasTarget != beforeHasTarget

    /**
     * Tab came back to a numbered unit already seen: once every other live number has been visited,
     * or on a third landing, another lap will not reach [wanted] (it is behind, out of range or hidden).
     */
    private fun cycled(current: EnemyFrame): Boolean {
        val landed = current.targetIndex
        if (landed == 0) return false
        val count = ++visits[landed]
        if (count >= 3) return true
        if (count < 2) return false
        return current.slots.all { !it.exists || it.index == wanted || visits[it.index] > 0 }
    }

    private fun learn(ms: Long) {
        if (ms <= 0) return
        latency = (latency * 3 + ms.coerceAtMost(MAX_NO_CHANGE_MS)) / 4
    }

    private fun finish(why: Outcome): Long? {
        wanted = 0; awaiting = false; outcome = why; urgent(false); return null
    }

    companion object {
        /** Poll while no fresh frame is available at all (stale relay). */
        const val POLL_MS = 40L
        /** Poll while waiting for a press to land: the reader decodes every presented frame meanwhile. */
        const val FAST_POLL_MS = 8L
        /** Hold of the cycle key: long enough for Wine/X11 to deliver a key down and up, nothing more. */
        const val PRESS_MS = 25L
        /** Never press again sooner than this (the key is released and the game took the last press). */
        const val MIN_GAP_MS = 45L
        /** Shortest wait for an answer before pressing again; grows with the learnt latency. */
        const val NO_CHANGE_MS = 150L
        const val MAX_NO_CHANGE_MS = 400L
        const val INITIAL_LATENCY_MS = 50L
        /** Tab answered "same target" this many times in a row (with a known sequence): nothing else to cycle to. */
        const val MAX_QUIET_HOPS = 2
        const val TOTAL_MS = 3_000L
        const val MIN_ATTEMPTS = 3
        const val MAX_ATTEMPTS = 14
    }
}
