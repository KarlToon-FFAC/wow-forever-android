package app.gamenative.actionbar

import android.os.SystemClock
import com.winlator.inputcontrols.BindingCombo

/** What a radial party cell shows: its [label] (name or fallback) and the live [member], if known. */
internal data class PartyView(val label: String, val member: PartyMember?)

/** Latest party trailer. Targeting and colours never act on a frame older than [STALE_MS]. */
object PartySync {
    const val STALE_MS = 1500L
    private data class Snapshot(val frame: PartyFrame, val observed: Long)
    @Volatile private var snapshot: Snapshot? = null
    /** Any saved layout binds a radial slot, or a whole nearby-party menu, to party members. */
    @Volatile var enabled = false

    @JvmStatic fun reset() { snapshot = null }

    internal fun update(frame: PartyFrame?, now: Long) {
        if (frame != null) snapshot = Snapshot(frame, now)
    }

    internal fun frame(now: Long = SystemClock.uptimeMillis()): PartyFrame? =
        snapshot?.takeIf { now - it.observed in 0 until STALE_MS }?.frame

    /** The live entry for radial party number [index] (1 player, 2..5 party1..4), or null when stale. */
    internal fun member(index: Int, now: Long = SystemClock.uptimeMillis()): PartyMember? = frame(now)?.member(index)

    /** The player and the group members that exist right now, in radial number order. */
    internal fun present(now: Long = SystemClock.uptimeMillis()): List<PartyMember> = frame(now)?.present.orEmpty()

    /** Name and entry for a cell. Solo, stale or unnamed members fall back to "自己" / "队友N". */
    internal fun view(index: Int, now: Long = SystemClock.uptimeMillis()): PartyView {
        val member = member(index, now)?.takeIf { it.exists }
        val name = member?.name?.trim().orEmpty()
        return PartyView(name.ifEmpty { com.winlator.inputcontrols.RadialMenu.partyLabel(index) }, member)
    }

    /** The player's own target key for party number [index]; empty when the member is absent or the frame stale. */
    internal fun binding(index: Int, now: Long = SystemClock.uptimeMillis()): BindingCombo {
        val member = member(index, now)?.takeIf { it.exists && it.key > 0 } ?: return BindingCombo.none()
        return ActionBarSync.keyCombo(member.key)
    }
}
