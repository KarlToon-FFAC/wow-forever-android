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
    /** While locked, pointer motion from other sources (gyro, touchpad, sticks) is dropped; this pointer's own moves still apply. */
    fun lockMotion(locked: Boolean) {}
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
        /** Sends past the motion lock: this is the click's own cursor. */
        fun send(flags: Int, dx: Int, dy: Int)
    }
    private class WinHandlerMouse(private val handler: WinHandler) : Win32Mouse {
        override val connected get() = handler.isConnected
        override val heldButtons get() = handler.heldMouseButtons
        override fun send(flags: Int, dx: Int, dy: Int) = handler.mouseEvent(flags, dx, dy, 0, true)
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
    override fun lockMotion(locked: Boolean) = xServer.setPointerMotionLocked(locked)
    private fun button(down: Boolean) {
        val mouse = relative()
        if (mouse != null) mouse.send(if (down) MouseEventFlags.LEFTDOWN else MouseEventFlags.LEFTUP, 0, 0)
        else if (down) xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
        else xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
    }
}

/**
 * Selects enemy number N by clicking its health bar, and nothing else (no key is ever pressed, so a
 * late "Tab" can never land on another unit; Tab targeting is the separate [EnemySeeker] mode).
 *
 * Nameplates move: the mob walks, the camera turns (gyro or stick), and a bar is only about a dozen
 * pixels tall. A position read from one frame and clicked a fixed 100 ms later is often a few pixels
 * off vertically, which is outside the bar. So the job tracks the marker:
 *  1. one scan of the next frame, then the cursor moves onto N's marker;
 *  2. after [SETTLE_FRAMES] presented frames (WoW has then drawn a frame with the cursor there) the
 *     next frame is scanned again; if the marker moved more than [STABLE_PX] the cursor follows it,
 *     leading by the motion seen between the two scans, at most [MAX_REAIMS] times;
 *  3. press, hold [HOLD_MS], release; other pointer motion (gyro, touchpad) is held off from the first
 *     move until the cursor is put back, so nothing drags the cursor off the bar mid-click;
 *  4. if the relayed frame does not show N targeted within [CONFIRM_MS], one fresh attempt follows
 *     ([MAX_ATTEMPTS]); the cursor only returns once the job is over, never in the frame of a release.
 * A hidden (occluded), duplicate or off-screen marker, or a pointer that cannot be warped, ends the
 * job with [Outcome.MISSED].
 */
internal class EnemyClickTargeter(
    private val pointer: () -> VirtualPointer,
    private val requestScan: (ActionBarSync.MarkerScanCallback) -> Unit = { ActionBarSync.requestMarkerScan(it) },
    private val cancelScan: (ActionBarSync.MarkerScanCallback) -> Unit = { ActionBarSync.cancelMarkerScan(it) },
    private val frame: (Long) -> EnemyFrame? = { EnemySync.frame(it) },
    /** Count of presented game frames; null when unknown, in which case settling is timed only. */
    private val presents: () -> Long? = { ActionBarSync.presentCount() },
) {
    enum class Outcome { NONE, CLICKED, MISSED, CANCELLED }
    private enum class Phase { IDLE, SCANNING, SETTLE, RESCAN, HOLD, RELEASED, VERIFY }

    private var phase = Phase.IDLE
    private var wanted = 0
    private var phaseAt = 0L
    private var restore: ActionBarSync.ScreenPoint? = null
    private var releasedAt = 0L
    private var corrections = 0
    private var reaims = 0
    private var movedAt = 0L
    private var presentsAtMove: Long? = null
    /** Last scanned marker position and when it was read, for leading a moving marker. */
    private var seen: ActionBarSync.ScreenPoint? = null
    private var seenAt = 0L
    @Volatile private var scan: ActionBarSync.MarkerScanCallback? = null
    @Volatile private var markers: Map<Int, ActionBarSync.ScreenPoint>? = null
    private var markersAt = 0L

    val active: Boolean get() = phase != Phase.IDLE
    var outcome = Outcome.NONE
        private set
    /** Where the last press landed, for tests and diagnostics. */
    var clickedAt: ActionBarSync.ScreenPoint? = null
        private set
    /** Presses made by the current or last job. */
    var attempts = 0
        private set

    fun start(index: Int, now: Long) {
        cancel()
        outcome = Outcome.NONE; clickedAt = null; attempts = 0
        wanted = index
        if (targeted(now)) { finish(Outcome.CLICKED); return }
        if (!pointer().usable) { finish(Outcome.MISSED); return }
        seen = null
        requestFrameScan(Phase.SCANNING, now)
    }

    /** Advances the job. Returns the delay until the next step, or null once finished. */
    fun step(now: Long): Long? {
        when (phase) {
            Phase.IDLE -> return null
            Phase.SCANNING -> {
                val found = takeMarkers(now, SCAN_TIMEOUT_MS) ?: return if (phase == Phase.IDLE) null else POLL_MS
                val hit = found[wanted] ?: return end(Outcome.MISSED)
                val device = pointer()
                if (!device.usable && restore == null) return end(Outcome.MISSED)
                if (restore == null) { restore = device.position(); device.lockMotion(true) }
                seen = hit; seenAt = markersAt
                reaims = 0
                aim(hit, now)
                return POLL_MS
            }
            Phase.SETTLE -> {
                if (!settled(now)) return POLL_MS
                val device = pointer()
                val target = clickedAt ?: return end(Outcome.MISSED)
                val at = device.position()
                // A relative move reported back somewhere else (clipping, rounding): aim again.
                if (at != restore && !near(at, target, 1)) {
                    if (corrections >= MAX_CORRECTIONS) return end(Outcome.MISSED)
                    corrections++
                    aim(target, now, keepCorrections = true)
                    return POLL_MS
                }
                if (reaims < MAX_REAIMS) { requestFrameScan(Phase.RESCAN, now); return POLL_MS }
                return press(now)
            }
            Phase.RESCAN -> {
                val found = takeMarkers(now, RESCAN_TIMEOUT_MS, endOnTimeout = false)
                if (found == null) return if (now - phaseAt < RESCAN_TIMEOUT_MS) POLL_MS else press(now)
                val fresh = found[wanted]
                val target = clickedAt
                // Hidden in this frame (the cursor itself may cover it), or still where we aim: click.
                if (fresh == null || target == null || near(fresh, target, STABLE_PX)) return press(now)
                reaims++
                aim(lead(fresh, markersAt), now)
                seen = fresh; seenAt = markersAt
                return POLL_MS
            }
            Phase.HOLD -> {
                if (now - phaseAt < HOLD_MS) return HOLD_MS - (now - phaseAt)
                pointer().releaseLeft()
                releasedAt = now
                phase = Phase.RELEASED; phaseAt = now
                return POLL_MS
            }
            Phase.RELEASED -> {
                if (targeted(now)) return end(Outcome.CLICKED, now)
                if (now - releasedAt < CONFIRM_MS) return POLL_MS
                if (attempts < MAX_ATTEMPTS && pointer().usable) {
                    // The cursor stays on the bar; a fresh scan finds where the plate is now.
                    requestFrameScan(Phase.SCANNING, now)
                    return POLL_MS
                }
                restorePointer()
                phase = Phase.VERIFY; phaseAt = now
                return POLL_MS
            }
            Phase.VERIFY -> {
                pendingResult?.let { result ->
                    if (now - releasedAt < RESTORE_DELAY_MS) return RESTORE_DELAY_MS - (now - releasedAt)
                    return end(result)
                }
                if (targeted(now)) return end(Outcome.CLICKED)
                if (now - releasedAt < VERIFY_MS) return POLL_MS
                return end(Outcome.MISSED)
            }
        }
    }

    /** Stops the job. A held button is released and the pointer put back first. */
    fun cancel() {
        when (phase) {
            Phase.SCANNING, Phase.RESCAN -> scan?.let(cancelScan)
            Phase.HOLD -> pointer().releaseLeft()
            else -> Unit
        }
        if (phase != Phase.IDLE) end(Outcome.CANCELLED)
    }

    private fun requestFrameScan(next: Phase, now: Long) {
        markers = null
        val callback = object : ActionBarSync.MarkerScanCallback {
            // A scan taken by the present thread just before it was replaced must not answer the new one.
            override fun onMarkers(markers: Map<Int, ActionBarSync.ScreenPoint>) { if (scan === this) this@EnemyClickTargeter.markers = markers }
        }
        scan = callback
        phase = next; phaseAt = now
        requestScan(callback)
    }

    /** The pending scan's result, or null while waiting. A timed-out initial scan ends the job. */
    private fun takeMarkers(now: Long, timeout: Long, endOnTimeout: Boolean = true): Map<Int, ActionBarSync.ScreenPoint>? {
        val found = markers
        if (found != null) { scan = null; markers = null; markersAt = now; return found }
        if (now - phaseAt >= timeout) {
            scan?.let(cancelScan); scan = null
            if (endOnTimeout) end(Outcome.MISSED)
        }
        return null
    }

    private fun aim(target: ActionBarSync.ScreenPoint, now: Long, keepCorrections: Boolean = false) {
        pointer().moveTo(target.x, target.y)
        clickedAt = target
        if (!keepCorrections) corrections = 0
        movedAt = now; presentsAtMove = presents()
        phase = Phase.SETTLE; phaseAt = now
    }

    /** WoW has rendered [SETTLE_FRAMES] frames since the move (and at least [MIN_SETTLE_MS] passed), or [SETTLE_MS] passed. */
    private fun settled(now: Long): Boolean {
        val elapsed = now - movedAt
        if (elapsed >= SETTLE_MS) return true
        val before = presentsAtMove ?: return false
        val count = presents() ?: return false
        return elapsed >= MIN_SETTLE_MS && count - before >= SETTLE_FRAMES
    }

    /** Where a moving marker will be by the time the cursor has settled: one more step of the motion seen. */
    private fun lead(fresh: ActionBarSync.ScreenPoint, at: Long): ActionBarSync.ScreenPoint {
        val last = seen ?: return fresh
        if (at <= seenAt) return fresh
        val dx = (fresh.x - last.x).coerceIn(-MAX_LEAD_PX, MAX_LEAD_PX)
        val dy = (fresh.y - last.y).coerceIn(-MAX_LEAD_PX, MAX_LEAD_PX)
        return ActionBarSync.ScreenPoint(fresh.x + dx, fresh.y + dy)
    }

    private fun press(now: Long): Long {
        scan = null
        attempts++
        pointer().pressLeft()
        phase = Phase.HOLD; phaseAt = now
        return HOLD_MS
    }

    private fun targeted(now: Long) = frame(now)?.slot(wanted)?.let { it.exists && it.target } == true

    /** Finishes; the pointer goes back first, after [RESTORE_DELAY_MS] since a release if one happened. */
    private fun end(result: Outcome, now: Long? = null): Long? {
        if (now != null && restore != null && now - releasedAt < RESTORE_DELAY_MS) {
            // Confirmed quickly: still leave the cursor on the bar for the button-up's frame.
            phase = Phase.VERIFY; phaseAt = now
            pendingResult = result
            return RESTORE_DELAY_MS - (now - releasedAt)
        }
        restorePointer()
        finish(result)
        return null
    }
    private var pendingResult: Outcome? = null

    private fun restorePointer() {
        restore?.let { pointer().moveTo(it.x, it.y) }
        if (restore != null) pointer().lockMotion(false)
        restore = null
    }

    private fun near(a: ActionBarSync.ScreenPoint, b: ActionBarSync.ScreenPoint, px: Int) =
        kotlin.math.abs(a.x - b.x) <= px && kotlin.math.abs(a.y - b.y) <= px

    private fun finish(result: Outcome) {
        phase = Phase.IDLE; wanted = 0; scan = null; restore = null; markers = null; pendingResult = null
        outcome = result
    }

    companion object {
        const val POLL_MS = 16L
        /** No frame presented in this time means no scan; the job just ends. */
        const val SCAN_TIMEOUT_MS = 250L
        /** A re-scan that gets no frame in this time clicks where the cursor already is. */
        const val RESCAN_TIMEOUT_MS = 120L
        /** Presented frames after a move before WoW is sure to have the cursor there. */
        const val SETTLE_FRAMES = 2L
        const val MIN_SETTLE_MS = 30L
        /** Settle limit when frames are slow or not counted. */
        const val SETTLE_MS = 100L
        /** Press to release, spanning a frame or two like a real tap. */
        const val HOLD_MS = 60L
        /** Release to moving the cursor back, so the button-up is handled with the cursor still on the bar. */
        const val RESTORE_DELAY_MS = 150L
        /** Release to giving up on this press and trying once more, staying in Click mode. */
        const val CONFIRM_MS = 300L
        /** From the last release, time for a late target change to reach the relayed frame. */
        const val VERIFY_MS = 600L
        const val MAX_ATTEMPTS = 2
        /** A marker within this many pixels of the aim counts as still. */
        const val STABLE_PX = 2
        const val MAX_REAIMS = 2
        const val MAX_LEAD_PX = 40
        const val MAX_CORRECTIONS = 2
    }
}
