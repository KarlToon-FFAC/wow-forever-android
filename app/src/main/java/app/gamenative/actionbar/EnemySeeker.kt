package app.gamenative.actionbar

import com.winlator.inputcontrols.BindingCombo

/**
 * Selects a numbered enemy even though the game refuses to target `nameplateN` units.
 *
 * The addon relays the key of the player's "target nearest enemy" binding (Tab) and, for every number,
 * whether it holds the current target. Releasing the radial menu on number N therefore presses that key
 * and reads the next frame: the job ends when N is the target, and otherwise presses again, once per
 * answer, until N appears, the unit disappears, the key is unknown or the attempt budget is spent.
 * Stale frames never cause a press, so a vanished unit is never "targeted" blindly.
 */
internal class EnemySeeker(
    private val press: (BindingCombo) -> Unit,
    private val keyCombo: (Int) -> BindingCombo = ActionBarSync::keyCombo,
    private val frame: (Long) -> EnemyFrame? = { EnemySync.frame(it) },
    private val sequence: () -> Long = { EnemySync.sequence },
) {
    private var wanted = 0
    private var startedAt = 0L
    private var attempts = 0
    private var awaiting = false
    private var pressedAt = 0L
    private var pressSequence = 0L
    private var before = 0

    val active: Boolean get() = wanted != 0
    /** Number of cycle-key presses sent by the current or last job. */
    var presses = 0
        private set

    fun start(index: Int, now: Long) {
        wanted = index; startedAt = now; attempts = 0; presses = 0; awaiting = false
    }

    fun cancel() { wanted = 0; awaiting = false }

    /** Advances the job. Returns the delay until the next step, or null once finished. */
    fun step(now: Long): Long? {
        if (wanted == 0) return null
        if (now - startedAt > TOTAL_MS) return finish()
        val current = frame(now) ?: return POLL_MS
        val enemy = current.slot(wanted)
        if (enemy == null || !enemy.exists || enemy.target) return finish()
        if (awaiting) {
            val answered = sequence() > pressSequence && current.targetIndex != before
            if (!answered && now - pressedAt < SETTLE_MS) return POLL_MS
            if (now - pressedAt < MIN_GAP_MS) return POLL_MS
            awaiting = false
        }
        val maximum = (current.slots.count { it.exists } + 2).coerceIn(MIN_ATTEMPTS, MAX_ATTEMPTS)
        if (attempts >= maximum) return finish()
        val combo = keyCombo(current.cycleKey)
        if (combo.isEmpty) return finish()
        press(combo)
        attempts++; presses++
        awaiting = true; pressedAt = now; pressSequence = sequence(); before = current.targetIndex
        return POLL_MS
    }

    private fun finish(): Long? { wanted = 0; awaiting = false; return null }

    companion object {
        const val POLL_MS = 40L
        /** Wait this long for a changed target before pressing again (the target may be unnumbered). */
        const val SETTLE_MS = 350L
        const val MIN_GAP_MS = 120L
        const val TOTAL_MS = 4_000L
        const val MIN_ATTEMPTS = 3
        const val MAX_ATTEMPTS = 14
    }
}
