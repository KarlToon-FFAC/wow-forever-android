package app.gamenative.actionbar

import android.os.SystemClock

/** Latest combat-state trailer (player resource, HP, target HP, buffs/debuffs). */
object CombatSync {
    const val STALE_MS = 650L
    private data class Snapshot(val frame: CombatFrame, val observed: Long)
    @Volatile private var snapshot: Snapshot? = null
    @Volatile var sequence = 0L
        private set

    @JvmStatic fun reset() {
        snapshot = null
    }

    internal fun update(frame: CombatFrame?, now: Long) {
        if (frame != null) {
            snapshot = Snapshot(frame, now)
            sequence++
        }
    }

    fun frame(now: Long = SystemClock.uptimeMillis()): CombatFrame? =
        snapshot?.takeIf { now - it.observed in 0 until STALE_MS }?.frame
}
