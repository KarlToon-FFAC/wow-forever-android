package app.gamenative.actionbar

import android.os.SystemClock
import com.winlator.inputcontrols.BindingCombo

/** Latest enemy nameplate trailer. Targeting must never act on a frame older than [STALE_MS]. */
object EnemySync {
    const val STALE_MS = 400L
    private data class Snapshot(val frame: EnemyFrame, val observed: Long)
    @Volatile private var snapshot: Snapshot? = null
    /** Any saved layout binds a radial slot, or a whole nearby-enemies menu, to enemy numbers. */
    @Volatile var enabled = false

    @JvmStatic fun reset() { snapshot = null }

    internal fun update(frame: EnemyFrame?, now: Long) {
        if (frame != null) snapshot = Snapshot(frame, now)
    }

    internal fun frame(now: Long = SystemClock.uptimeMillis()): EnemyFrame? =
        snapshot?.takeIf { now - it.observed in 0 until STALE_MS }?.frame

    /** The live enemy for radial number [index], or null when absent, friendly, dead or stale. */
    internal fun slot(index: Int, now: Long = SystemClock.uptimeMillis()): EnemySlot? =
        frame(now)?.slot(index)?.takeIf { it.exists }

    /** Live non-friendly units in number order; empty when none are visible or the frame is stale. */
    internal fun nearby(now: Long = SystemClock.uptimeMillis()): List<EnemySlot> =
        frame(now)?.slots?.filter { it.exists }.orEmpty()

    @JvmStatic fun binding(index: Int): BindingCombo = binding(index, SystemClock.uptimeMillis())

    internal fun binding(index: Int, now: Long): BindingCombo {
        val enemy = slot(index, now) ?: return BindingCombo.none()
        return ActionBarSync.keyCombo(enemy.key)
    }
}
