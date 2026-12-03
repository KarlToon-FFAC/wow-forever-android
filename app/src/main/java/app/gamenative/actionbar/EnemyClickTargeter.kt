package app.gamenative.actionbar

import com.winlator.xserver.Pointer
import com.winlator.xserver.XServer

/** The X pointer as seen by the game; positions are root-window pixels. */
internal interface VirtualPointer {
    /** Absolute moves reach the game and no button is held (a held right button means camera drag). */
    val usable: Boolean
    fun position(): ActionBarSync.ScreenPoint
    fun moveTo(x: Int, y: Int)
    fun pressLeft()
    fun releaseLeft()
}

internal class XServerPointer(private val xServer: XServer) : VirtualPointer {
    override val usable: Boolean get() {
        val pointer = xServer.pointer ?: return false
        // Win32 relative input sends deltas straight to the game; an absolute warp would be lost there.
        return !xServer.isRelativeMouseMovement && Pointer.Button.entries.none { pointer.isButtonPressed(it) }
    }
    override fun position() = ActionBarSync.ScreenPoint(xServer.pointer.x.toInt(), xServer.pointer.y.toInt())
    override fun moveTo(x: Int, y: Int) = xServer.injectPointerMove(x, y)
    override fun pressLeft() = xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
    override fun releaseLeft() = xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
}

/**
 * Selects enemy number N by clicking its health bar. Release asks for one scan of the next presented
 * frame; when N's marker is visible the pointer moves onto it, settles, clicks, holds briefly, releases
 * and returns to where it was. The relayed frame must then show N as the target within [VERIFY_MS].
 * A hidden, ambiguous or off-screen marker, a pointer that cannot be warped, or an unconfirmed click
 * hands over to [fallback] (the Tab seeker), so a release never ends in a dead click.
 */
internal class EnemyClickTargeter(
    private val pointer: () -> VirtualPointer,
    private val fallback: (Int) -> Unit,
    private val requestScan: (ActionBarSync.MarkerScanCallback) -> Unit = { ActionBarSync.requestMarkerScan(it) },
    private val cancelScan: (ActionBarSync.MarkerScanCallback) -> Unit = { ActionBarSync.cancelMarkerScan(it) },
    private val frame: (Long) -> EnemyFrame? = { EnemySync.frame(it) },
) {
    enum class Outcome { NONE, CLICKED, FALLBACK, CANCELLED }
    private enum class Phase { IDLE, SCANNING, SETTLE, HOLD, VERIFY }

    private var phase = Phase.IDLE
    private var wanted = 0
    private var phaseAt = 0L
    private var restore: ActionBarSync.ScreenPoint? = null
    private var scan: ActionBarSync.MarkerScanCallback? = null
    @Volatile private var markers: Map<Int, ActionBarSync.ScreenPoint>? = null

    val active: Boolean get() = phase != Phase.IDLE
    var outcome = Outcome.NONE
        private set
    /** Where the last click landed, for tests and diagnostics. */
    var clickedAt: ActionBarSync.ScreenPoint? = null
        private set

    fun start(index: Int, now: Long) {
        cancel()
        outcome = Outcome.NONE; clickedAt = null
        wanted = index
        if (frame(now)?.slot(index)?.let { it.exists && it.target } == true) { finish(Outcome.CLICKED); return }
        if (!pointer().usable) { handOver(); return }
        markers = null
        val callback = ActionBarSync.MarkerScanCallback { found -> markers = found }
        scan = callback
        phase = Phase.SCANNING; phaseAt = now
        requestScan(callback)
    }

    /** Advances the job. Returns the delay until the next step, or null once finished or handed over. */
    fun step(now: Long): Long? {
        when (phase) {
            Phase.IDLE -> return null
            Phase.SCANNING -> {
                val found = markers
                if (found == null) {
                    if (now - phaseAt < SCAN_TIMEOUT_MS) return POLL_MS
                    scan?.let(cancelScan); scan = null
                    return handOver()
                }
                scan = null
                val hit = found[wanted] ?: return handOver()
                val device = pointer()
                if (!device.usable) return handOver()
                restore = device.position()
                device.moveTo(hit.x, hit.y)
                clickedAt = hit
                phase = Phase.SETTLE; phaseAt = now
                return SETTLE_MS
            }
            Phase.SETTLE -> {
                if (now - phaseAt < SETTLE_MS) return SETTLE_MS - (now - phaseAt)
                pointer().pressLeft()
                phase = Phase.HOLD; phaseAt = now
                return HOLD_MS
            }
            Phase.HOLD -> {
                if (now - phaseAt < HOLD_MS) return HOLD_MS - (now - phaseAt)
                releaseAndRestore()
                phase = Phase.VERIFY; phaseAt = now
                return POLL_MS
            }
            Phase.VERIFY -> {
                val enemy = frame(now)?.slot(wanted)
                if (enemy != null && enemy.exists && enemy.target) { finish(Outcome.CLICKED); return null }
                if (now - phaseAt < VERIFY_MS) return POLL_MS
                return handOver()
            }
        }
    }

    /** Stops without a fallback. A held button is released and the pointer put back first. */
    fun cancel() {
        when (phase) {
            Phase.SCANNING -> scan?.let(cancelScan)
            Phase.SETTLE -> restore?.let { pointer().moveTo(it.x, it.y) }
            Phase.HOLD -> releaseAndRestore()
            else -> Unit
        }
        if (phase != Phase.IDLE) finish(Outcome.CANCELLED)
    }

    private fun releaseAndRestore() {
        val device = pointer()
        device.releaseLeft()
        restore?.let { device.moveTo(it.x, it.y) }
        restore = null
    }

    private fun handOver(): Long? {
        val index = wanted
        finish(Outcome.FALLBACK)
        if (index > 0) fallback(index)
        return null
    }

    private fun finish(result: Outcome) {
        phase = Phase.IDLE; wanted = 0; scan = null; restore = null; markers = null
        outcome = result
    }

    companion object {
        const val POLL_MS = 16L
        /** No frame presented in this time means no scan; cycle instead. */
        const val SCAN_TIMEOUT_MS = 250L
        const val SETTLE_MS = 30L
        const val HOLD_MS = 30L
        const val VERIFY_MS = 250L
    }
}
