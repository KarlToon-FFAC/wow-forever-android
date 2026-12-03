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
 * Selects enemy number N by clicking its health bar, and nothing else. Release asks for one scan of the
 * next presented frame; when N's marker is visible the pointer moves onto it, settles, clicks, holds
 * briefly, releases and returns to where it was. The relayed frame must then show N as the target
 * within [VERIFY_MS]. A hidden (occluded), duplicate or off-screen marker, a pointer that cannot be
 * warped, or an unconfirmed click simply ends the job with [Outcome.MISSED]: no key is ever pressed,
 * so a late "Tab" can never land on a different unit after the player has turned. Tab targeting is a
 * separate mode ([EnemySeeker]), chosen in the shared-mechanics settings.
 */
internal class EnemyClickTargeter(
    private val pointer: () -> VirtualPointer,
    private val requestScan: (ActionBarSync.MarkerScanCallback) -> Unit = { ActionBarSync.requestMarkerScan(it) },
    private val cancelScan: (ActionBarSync.MarkerScanCallback) -> Unit = { ActionBarSync.cancelMarkerScan(it) },
    private val frame: (Long) -> EnemyFrame? = { EnemySync.frame(it) },
) {
    enum class Outcome { NONE, CLICKED, MISSED, CANCELLED }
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
        if (!pointer().usable) { finish(Outcome.MISSED); return }
        markers = null
        val callback = ActionBarSync.MarkerScanCallback { found -> markers = found }
        scan = callback
        phase = Phase.SCANNING; phaseAt = now
        requestScan(callback)
    }

    /** Advances the job. Returns the delay until the next step, or null once finished. */
    fun step(now: Long): Long? {
        when (phase) {
            Phase.IDLE -> return null
            Phase.SCANNING -> {
                val found = markers
                if (found == null) {
                    if (now - phaseAt < SCAN_TIMEOUT_MS) return POLL_MS
                    scan?.let(cancelScan); scan = null
                    finish(Outcome.MISSED); return null
                }
                scan = null
                val hit = found[wanted] ?: run { finish(Outcome.MISSED); return null }
                val device = pointer()
                if (!device.usable) { finish(Outcome.MISSED); return null }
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
                finish(Outcome.MISSED); return null
            }
        }
    }

    /** Stops the job. A held button is released and the pointer put back first. */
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

    private fun finish(result: Outcome) {
        phase = Phase.IDLE; wanted = 0; scan = null; restore = null; markers = null
        outcome = result
    }

    companion object {
        const val POLL_MS = 16L
        /** No frame presented in this time means no scan; the job just ends. */
        const val SCAN_TIMEOUT_MS = 250L
        const val SETTLE_MS = 30L
        const val HOLD_MS = 30L
        const val VERIFY_MS = 250L
    }
}
