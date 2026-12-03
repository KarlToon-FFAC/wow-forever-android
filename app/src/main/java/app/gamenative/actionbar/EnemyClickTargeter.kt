package app.gamenative.actionbar

import com.winlator.winhandler.MouseEventFlags
import com.winlator.winhandler.WinHandler
import com.winlator.xserver.Pointer
import com.winlator.xserver.XServer

/** The game's mouse cursor; positions are X root-window pixels. */
internal interface VirtualPointer {
    /** The cursor can be placed and clicked, and no mouse button is held (a held right button means camera drag). */
    val usable: Boolean
    fun position(): ActionBarSync.ScreenPoint
    fun moveTo(x: Int, y: Int)
    fun pressLeft()
    fun releaseLeft()
}

/**
 * Clicks through the same route ordinary taps use. With Win32 relative input (shooter mode's
 * "Win32 relative mouse" option) X pointer events never reach the game: buttons go through
 * [WinHandler.mouseEvent] and the cursor moves by deltas, with the Win32 cursor position reported
 * back into [XServer.pointer]. Absolute Win32 moves are not used because the wire packs coordinates
 * as signed 16-bit values, which cannot carry the 0..65535 normalised range.
 */
internal class XServerPointer(
    private val xServer: XServer,
    private val win32: () -> Win32Mouse? = { xServer.winHandler?.let(::WinHandlerMouse) },
) : VirtualPointer {
    /** The Win32 side of [WinHandler]: button state this app has sent, and the event channel. */
    interface Win32Mouse {
        val connected: Boolean
        val heldButtons: Int
        fun send(flags: Int, dx: Int, dy: Int)
    }
    private class WinHandlerMouse(private val handler: WinHandler) : Win32Mouse {
        override val connected get() = handler.isConnected
        override val heldButtons get() = handler.heldMouseButtons
        override fun send(flags: Int, dx: Int, dy: Int) = handler.mouseEvent(flags, dx, dy, 0)
    }

    /** Last relative move: where the cursor was when it was sent and where it should end up. */
    private var sentFrom: ActionBarSync.ScreenPoint? = null
    private var sentTo: ActionBarSync.ScreenPoint? = null

    private fun relative(): Win32Mouse? = if (xServer.isRelativeMouseMovement) win32() else null

    override val usable: Boolean get() {
        val pointer = xServer.pointer ?: return false
        if (xServer.isRelativeMouseMovement) {
            val mouse = win32() ?: return false
            return mouse.connected && mouse.heldButtons == 0
        }
        return Pointer.Button.entries.none { pointer.isButtonPressed(it) }
    }
    override fun position() = ActionBarSync.ScreenPoint(xServer.pointer.x.toInt(), xServer.pointer.y.toInt())
    override fun moveTo(x: Int, y: Int) {
        val mouse = relative() ?: run { xServer.injectPointerMove(x, y); return }
        var from = position()
        // No cursor report since the last move yet: count from where that move was going.
        if (from == sentFrom) sentTo?.let { from = it }
        val dx = x - from.x; val dy = y - from.y
        sentFrom = position(); sentTo = ActionBarSync.ScreenPoint(x, y)
        if (dx != 0 || dy != 0) mouse.send(MouseEventFlags.MOVE, dx, dy)
    }
    override fun pressLeft() = button(true)
    override fun releaseLeft() = button(false)
    private fun button(down: Boolean) {
        val mouse = relative()
        if (mouse != null) mouse.send(if (down) MouseEventFlags.LEFTDOWN else MouseEventFlags.LEFTUP, 0, 0)
        else if (down) xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
        else xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
    }
}

/**
 * Selects enemy number N by clicking its health bar, and nothing else. Release asks for one scan of the
 * next presented frame; when N's marker is visible the pointer moves onto it, settles, clicks, holds
 * briefly, releases, waits and only then returns to where it was. WoW reads the cursor once per frame
 * and selects a unit on button-up only if the cursor is still on it, so each step spans several game
 * frames: a press in the same frame as the move hits whatever was under the old position, and a move
 * back in the same frame as the release turns the click into nothing. The relayed frame must then show
 * N as the target within [VERIFY_MS] of the release. A hidden (occluded), duplicate or off-screen marker, a pointer that cannot be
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
    private enum class Phase { IDLE, SCANNING, SETTLE, HOLD, RELEASED, VERIFY }

    private var phase = Phase.IDLE
    private var wanted = 0
    private var phaseAt = 0L
    private var restore: ActionBarSync.ScreenPoint? = null
    private var releasedAt = 0L
    private var corrections = 0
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
                corrections = 0
                phase = Phase.SETTLE; phaseAt = now
                return SETTLE_MS
            }
            Phase.SETTLE -> {
                if (now - phaseAt < SETTLE_MS) return SETTLE_MS - (now - phaseAt)
                val device = pointer()
                val hit = clickedAt
                val at = device.position()
                // A relative move reported back somewhere else (clipping, rounding): aim again.
                if (hit != null && at != restore && !near(at, hit)) {
                    if (corrections >= MAX_CORRECTIONS) {
                        restore?.let { device.moveTo(it.x, it.y) }
                        finish(Outcome.MISSED); return null
                    }
                    corrections++
                    device.moveTo(hit.x, hit.y)
                    phaseAt = now
                    return SETTLE_MS
                }
                device.pressLeft()
                phase = Phase.HOLD; phaseAt = now
                return HOLD_MS
            }
            Phase.HOLD -> {
                if (now - phaseAt < HOLD_MS) return HOLD_MS - (now - phaseAt)
                pointer().releaseLeft()
                releasedAt = now
                phase = Phase.RELEASED; phaseAt = now
                return RESTORE_DELAY_MS
            }
            Phase.RELEASED -> {
                if (now - phaseAt < RESTORE_DELAY_MS) return RESTORE_DELAY_MS - (now - phaseAt)
                restorePointer()
                phase = Phase.VERIFY; phaseAt = now
                return confirmed(now)
            }
            Phase.VERIFY -> return confirmed(now)
        }
    }

    /** Stops the job. A held button is released and the pointer put back first. */
    fun cancel() {
        when (phase) {
            Phase.SCANNING -> scan?.let(cancelScan)
            Phase.SETTLE -> restore?.let { pointer().moveTo(it.x, it.y) }
            Phase.HOLD -> { pointer().releaseLeft(); restorePointer() }
            Phase.RELEASED -> restorePointer()
            else -> Unit
        }
        if (phase != Phase.IDLE) finish(Outcome.CANCELLED)
    }

    private fun confirmed(now: Long): Long? {
        val enemy = frame(now)?.slot(wanted)
        if (enemy != null && enemy.exists && enemy.target) { finish(Outcome.CLICKED); return null }
        if (now - releasedAt < VERIFY_MS) return POLL_MS
        finish(Outcome.MISSED); return null
    }

    private fun restorePointer() {
        restore?.let { pointer().moveTo(it.x, it.y) }
        restore = null
    }

    private fun near(a: ActionBarSync.ScreenPoint, b: ActionBarSync.ScreenPoint) =
        kotlin.math.abs(a.x - b.x) <= 1 && kotlin.math.abs(a.y - b.y) <= 1

    private fun finish(result: Outcome) {
        phase = Phase.IDLE; wanted = 0; scan = null; restore = null; markers = null
        outcome = result
    }

    companion object {
        const val POLL_MS = 16L
        /** No frame presented in this time means no scan; the job just ends. */
        const val SCAN_TIMEOUT_MS = 250L
        /** Move to press: at least three frames at 30 fps, so WoW has picked the unit under the cursor. */
        const val SETTLE_MS = 100L
        /** Press to release, spanning a frame or two like a real tap. */
        const val HOLD_MS = 60L
        /** Release to moving the cursor back, so the button-up is handled with the cursor still on the bar. */
        const val RESTORE_DELAY_MS = 150L
        /** From the release, time for the target change to reach the relayed frame. */
        const val VERIFY_MS = 600L
        const val MAX_CORRECTIONS = 2
    }
}
