package app.gamenative.actionbar

import com.winlator.winhandler.MouseEventFlags
import com.winlator.winhandler.WinHandler
import com.winlator.xserver.Pointer
import com.winlator.xserver.XServer
import kotlin.math.abs
import kotlin.math.roundToInt

/** The game's mouse cursor; positions are X root-window pixels. */
internal interface VirtualPointer {
    /** The cursor can be placed and clicked, and no mouse button is held (a held right button means camera drag). */
    val usable: Boolean
    fun position(): ActionBarSync.ScreenPoint
    fun moveTo(x: Int, y: Int)
    fun press(button: NameplateClickButton)
    fun release(button: NameplateClickButton)
    /** While locked, pointer motion from other sources (gyro, touchpad, sticks) is dropped; this pointer's own moves still apply. */
    fun lockMotion(locked: Boolean) {}
    /**
     * While held, every thumbstick (on-screen sticks, gyro as a stick, a controller) reads centred to
     * the game: any stick report puts WoW in gamepad mode, hiding the cursor and making plates unclickable.
     */
    fun holdSticks(held: Boolean) {}
    /** Milliseconds since any thumbstick was off centre (0 while one is), [Long.MAX_VALUE] if never. */
    fun stickIdleMs(): Long = Long.MAX_VALUE
    /** The cursor as last reported, or null while a relative move has not been reported back yet. */
    fun reported(): ActionBarSync.ScreenPoint? = position()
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
    private val sticks: () -> Sticks? = { xServer.winHandler?.let(::WinHandlerSticks) },
) : VirtualPointer {
    /** Every thumbstick the game reads (the winhandler gamepad channels). */
    interface Sticks {
        fun hold(held: Boolean)
        val idleMs: Long
    }
    private class WinHandlerSticks(private val handler: WinHandler) : Sticks {
        override fun hold(held: Boolean) = handler.setSticksHeld(held)
        override val idleMs get() = handler.stickIdleMs
    }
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
    override fun holdSticks(held: Boolean) { sticks()?.hold(held) }
    override fun stickIdleMs(): Long = sticks()?.idleMs ?: Long.MAX_VALUE
    override fun reported(): ActionBarSync.ScreenPoint? {
        val at = position()
        // Relative input: until winhandler reports the cursor back, the X pointer still shows the old spot.
        return if (relative() != null && sentTo != null && at == sentFrom && at != sentTo) null else at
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
    override fun press(button: NameplateClickButton) = button(button, true)
    override fun release(button: NameplateClickButton) = button(button, false)
    override fun lockMotion(locked: Boolean) = xServer.setPointerMotionLocked(locked)
    private fun button(which: NameplateClickButton, down: Boolean) {
        val button = if (which == NameplateClickButton.RIGHT) Pointer.Button.BUTTON_RIGHT else Pointer.Button.BUTTON_LEFT
        val mouse = relative()
        if (mouse != null) mouse.send(MouseEventFlags.getFlagFor(button, down), 0, 0)
        else if (down) xServer.injectPointerButtonPress(button)
        else xServer.injectPointerButtonRelease(button)
    }
}

/**
 * Clicks a nameplate's health bar with the left or right button, and nothing else (no key is ever
 * pressed, so a late "Tab" can never land on another unit; Tab targeting is the separate
 * [EnemySeeker] mode). The plate is either enemy number N ([start]) or the current target's own
 * plate ([startCurrentTarget]).
 *
 * Nameplates move (the mob walks, the camera turns) and a bar is only about a dozen pixels tall, but
 * it is wide. Version 1 chased the plate: move, settle, re-scan, and move again whenever it had
 * shifted by more than 2 px, then retry after 300 ms. A walking mob shifts a few pixels every frame,
 * so the cursor visibly hopped after it two or three times before pressing. Now one click is
 * decisive:
 *  0. from the start the thumbsticks read centred to the game ([VirtualPointer.holdSticks]); if the
 *     game is in gamepad mode, mouselook or free look after stick/gyro input, a one-pixel mouse
 *     move wakes its mouse first and the job waits until the relay shows it back ([Phase.WAKE]);
 *  1. two consecutive frames are scanned before the cursor moves (it covers nothing yet), giving the
 *     plate's position and its motion per frame;
 *  2. the cursor jumps once, straight to where the plate will be when the press is handled (the
 *     motion led by [LEAD_FRAMES] frames), and is never re-aimed at a moving plate;
 *  3. the button goes down only once the game itself has the cursor on that plate: the relay shows
 *     the unit as the game's mouseover ([EnemySlot.hovered]). The drawn cursor moves at once, but
 *     WoW takes the move in a later frame (the frames presented right after the move were simulated
 *     before it), and a press handled before that lands where the cursor WAS: on empty ground, or
 *     on a unit near the old spot. That is why the first press missed most for plates far from the
 *     cursor's old spot (screen sides, a plate that just came into view, a second unit while one is
 *     targeted) and why the next press, with the cursor already there, hit. Without a readable
 *     hover the press waits [SETTLE_FRAMES] presented frames (and [MIN_SETTLE_MS]) instead. It is
 *     held [HOLD_MS] and released. Other pointer motion (gyro, touchpad) is held off from the jump
 *     until the cursor is put back;
 *  4. a numbered enemy not shown targeted within [CONFIRM_MS] gets one more try ([MAX_ATTEMPTS]); it
 *     re-reads the plate and presses where the cursor already is when that is still on the bar.
 * Only a Win32 relative move reported back outside the bar's hit box is corrected
 * ([MAX_CORRECTIONS]); a few pixels of rounding never cause another jump. A hidden (occluded),
 * duplicate or off-screen marker, or a pointer that cannot be warped, ends the job with
 * [Outcome.MISSED] without touching the cursor.
 */
internal class EnemyClickTargeter(
    private val pointer: () -> VirtualPointer,
    private val requestScan: (ActionBarSync.MarkerScanCallback) -> Unit = { ActionBarSync.requestMarkerScan(it) },
    private val cancelScan: (ActionBarSync.MarkerScanCallback) -> Unit = { ActionBarSync.cancelMarkerScan(it) },
    private val frame: (Long) -> EnemyFrame? = { EnemySync.frame(it) },
    /** Count of presented game frames; null when unknown, in which case settling is timed only. */
    private val presents: () -> Long? = { ActionBarSync.presentCount() },
    /** Asks for the relay on every presented frame while a press waits for the game's hover. */
    private val urgentRelay: (Boolean) -> Unit = { EnemySync.urgent = it },
) {
    enum class Outcome { NONE, CLICKED, MISSED, CANCELLED }
    private enum class Phase { IDLE, WAKE, SCANNING, PROBE, SETTLE, HOLD, RELEASED, VERIFY }

    private var phase = Phase.IDLE
    /** Enemy number to click, or [CURRENT_TARGET]. */
    private var wanted = 0
    var button = NameplateClickButton.LEFT
        private set
    private var phaseAt = 0L
    private var restore: ActionBarSync.ScreenPoint? = null
    private var releasedAt = 0L
    private var corrections = 0
    private var movedAt = 0L
    private var presentsAtMove: Long? = null
    /** First sighting of this attempt, for the motion seen by the probe frame. */
    private var first: ActionBarSync.ScreenPoint? = null
    private var firstAt = 0L
    private var firstFrame: Long? = null
    @Volatile private var scan: ActionBarSync.MarkerScanCallback? = null
    @Volatile private var markers: Map<Int, ActionBarSync.ScreenPoint>? = null
    @Volatile private var markersFrame: Long? = null
    private var markersAt = 0L
    private var pendingResult: Outcome? = null
    private var sticksHeld = false
    private var wakeAt = 0L
    private var nudgedAt = 0L
    private var nudgeHome: ActionBarSync.ScreenPoint? = null
    /** Times the job woke the game's mouse, for tests and diagnostics. */
    var wakes = 0
        private set

    val active: Boolean get() = phase != Phase.IDLE
    var outcome = Outcome.NONE
        private set
    /** Where the last press landed, for tests and diagnostics. */
    var clickedAt: ActionBarSync.ScreenPoint? = null
        private set
    /** Presses made by the current or last job. */
    var attempts = 0
        private set
    /** Cursor jumps onto the bar made by the current or last job (the way back is not counted). */
    var jumps = 0
        private set

    /** Clicks enemy number [index] with [button]. A left click on the unit already targeted is skipped. */
    fun start(index: Int, now: Long, button: NameplateClickButton = NameplateClickButton.LEFT) {
        begin(index, button)
        // Left-clicking the current target changes nothing; a right click still acts on it (auto-attack).
        if (button == NameplateClickButton.LEFT && targeted(now)) { finish(Outcome.CLICKED); return }
        if (!pointer().usable) { finish(Outcome.MISSED); return }
        prepareInput(now)
    }

    /**
     * Clicks the current target's own plate with [button]: the plate of the numbered enemy the relay
     * shows targeted, or the dedicated [EnemyMarker.TARGET] marker the addon puts on an unnumbered
     * target (friendly or neutral NPC). No target, or no visible plate, ends quietly without moving.
     */
    fun startCurrentTarget(now: Long, button: NameplateClickButton) {
        begin(CURRENT_TARGET, button)
        val relayed = frame(now)
        if (relayed != null && !relayed.hasTarget) { finish(Outcome.MISSED); return }
        if (!pointer().usable) { finish(Outcome.MISSED); return }
        prepareInput(now)
    }

    /**
     * Before anything moves: the sticks read centred to the game for the whole click, and when the
     * game is not taking the mouse as a mouse (gamepad mode, mouselook or free look after stick or
     * gyro input; or, without a relay answer, a stick moved within [STICK_RECENT_MS]) the mouse is
     * woken first. Leaving gamepad mode the game shows its cursor again, and may put it back where
     * it hid it: a plate aimed at before that is clicked at the wrong spot, the cursor "vanishing".
     */
    private fun prepareInput(now: Long) {
        val device = pointer()
        device.holdSticks(true); sticksHeld = true
        urgentRelay(true)
        val ready = frame(now)?.mouseReady
        if (ready == false || (ready == null && device.stickIdleMs() < STICK_RECENT_MS)) {
            restore = device.position(); device.lockMotion(true)
            wakes++
            wakeAt = now
            nudge(now, restore!!)
            phase = Phase.WAKE; phaseAt = now
            return
        }
        requestFrameScan(Phase.SCANNING, now)
    }

    /** A one-pixel mouse move around [home], alternating sides: plain mouse input for the game. */
    private fun nudge(now: Long, home: ActionBarSync.ScreenPoint) {
        val device = pointer()
        val at = device.position()
        if (nudgeHome != home || at == home) device.moveTo(home.x + 1, home.y) else device.moveTo(home.x, home.y)
        nudgeHome = home
        nudgedAt = now
    }

    /** The game takes the mouse again, or the wait for it is over. */
    private fun awake(now: Long): Boolean = when (frame(now)?.mouseReady) {
        true -> now - wakeAt >= MIN_WAKE_MS
        false -> now - wakeAt >= WAKE_TIMEOUT_MS
        null -> now - wakeAt >= WAKE_BLIND_MS
    }

    private fun begin(index: Int, button: NameplateClickButton) {
        cancel()
        outcome = Outcome.NONE; clickedAt = null; attempts = 0; jumps = 0; wakes = 0
        wanted = index; this.button = button
    }

    /** Advances the job. Returns the delay until the next step, or null once finished. */
    fun step(now: Long): Long? {
        when (phase) {
            Phase.IDLE -> return null
            Phase.WAKE -> {
                if (!awake(now)) {
                    restore?.let { if (now - nudgedAt >= NUDGE_MS) nudge(now, it) }
                    return POLL_MS
                }
                // Read the plates afresh (they moved meanwhile); the jump starts from wherever the
                // game's cursor is now, and the way back still goes to the spot from before the wake.
                nudgeHome = null
                requestFrameScan(Phase.SCANNING, now)
                return POLL_MS
            }
            Phase.SCANNING -> {
                val found = takeMarkers(now, SCAN_TIMEOUT_MS) ?: return if (phase == Phase.IDLE) null else POLL_MS
                val hit = pick(found, now) ?: return end(Outcome.MISSED)
                if (restore == null && !pointer().usable) return end(Outcome.MISSED)
                first = hit; firstAt = markersAt; firstFrame = markersFrame
                // One more frame before moving: the plate's motion, read while the cursor covers nothing.
                requestFrameScan(Phase.PROBE, now)
                return POLL_MS
            }
            Phase.PROBE -> {
                val seen = first ?: return end(Outcome.MISSED)
                val found = takeMarkers(now, PROBE_TIMEOUT_MS, endOnTimeout = false)
                if (found == null) return if (now - phaseAt < PROBE_TIMEOUT_MS) POLL_MS else strike(seen, now)
                // Hidden in this one frame: the first sighting still holds.
                val fresh = pick(found, now) ?: return strike(seen, now)
                return strike(lead(seen, fresh), now)
            }
            Phase.SETTLE -> {
                val target = clickedAt ?: return end(Outcome.MISSED)
                // The cursor is not where it was sent: a relative move reported back off the bar, or
                // the game itself put it back (leaving gamepad mode it may restore the spot it hid
                // the cursor at). Aim again at once instead of pressing there.
                val at = pointer().reported()
                if (at != null && !onBar(at, target)) {
                    if (corrections >= MAX_CORRECTIONS) return end(Outcome.MISSED)
                    corrections++
                    aim(target, now)
                    return POLL_MS
                }
                // Still not taking the mouse (a stick report slipped in): keep feeding it mouse input.
                if (frame(now)?.mouseReady == false && now - nudgedAt >= NUDGE_MS) nudge(now, target)
                if (!settled(now)) return POLL_MS
                return press(now)
            }
            Phase.HOLD -> {
                if (now - phaseAt < HOLD_MS) return HOLD_MS - (now - phaseAt)
                pointer().release(button)
                releasedAt = now
                phase = Phase.RELEASED; phaseAt = now
                return POLL_MS
            }
            Phase.RELEASED -> {
                // The current target's plate was clicked: there is no change of target to wait for.
                if (wanted == CURRENT_TARGET || targeted(now)) return end(Outcome.CLICKED, now)
                if (now - releasedAt < CONFIRM_MS) return POLL_MS
                if (attempts < MAX_ATTEMPTS && pointer().usable) {
                    // The cursor stays on the bar; a fresh read finds where the plate is now.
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
            Phase.SCANNING, Phase.PROBE -> scan?.let(cancelScan)
            Phase.HOLD -> pointer().release(button)
            else -> Unit
        }
        if (phase != Phase.IDLE) end(Outcome.CANCELLED)
    }

    /** The marker this job clicks in one scan, or null when it is not on screen. */
    private fun pick(found: Map<Int, ActionBarSync.ScreenPoint>, now: Long): ActionBarSync.ScreenPoint? {
        if (wanted != CURRENT_TARGET) return found[wanted]
        found[EnemyMarker.TARGET]?.let { return it }
        val index = frame(now)?.targetIndex ?: 0
        return if (index > 0) found[index] else null
    }

    private fun requestFrameScan(next: Phase, now: Long) {
        markers = null
        val callback = object : ActionBarSync.MarkerScanCallback {
            // A scan taken by the present thread just before it was replaced must not answer the new one.
            override fun onMarkers(markers: Map<Int, ActionBarSync.ScreenPoint>) {
                if (scan !== this) return
                markersFrame = presents()
                this@EnemyClickTargeter.markers = markers
            }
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

    /** One decisive jump to [point], or an immediate press when the cursor is already on that bar. */
    private fun strike(point: ActionBarSync.ScreenPoint, now: Long): Long? {
        scan = null
        val device = pointer()
        if (restore == null) {
            if (!device.usable) return end(Outcome.MISSED)
            restore = device.position(); device.lockMotion(true)
        }
        corrections = 0
        val at = device.position()
        if (at == point || (attempts > 0 && onBar(at, point))) {
            // A retry with the cursor still on the bar it clicked: press again without a visible hop.
            clickedAt = at
            return press(now)
        }
        aim(point, now)
        jumps++
        return POLL_MS
    }

    private fun aim(target: ActionBarSync.ScreenPoint, now: Long) {
        urgentRelay(true)
        nudgeHome = null; nudgedAt = now
        pointer().moveTo(target.x, target.y)
        clickedAt = target
        movedAt = now; presentsAtMove = presents()
        phase = Phase.SETTLE; phaseAt = now
    }

    /**
     * The game has taken the move: it reports the plate's unit under the cursor. Without a readable
     * answer, WoW has presented [SETTLE_FRAMES] frames since the move (and at least [MIN_SETTLE_MS]
     * passed), or [SETTLE_MS] passed. A "not under the cursor" answer waits up to [HOVER_WAIT_MS].
     */
    private fun settled(now: Long): Boolean {
        val elapsed = now - movedAt
        when (hovered(now)) {
            true -> return true
            false -> return elapsed >= HOVER_WAIT_MS
            null -> Unit
        }
        if (elapsed >= SETTLE_MS) return true
        val before = presentsAtMove ?: return false
        val count = presents() ?: return false
        return elapsed >= MIN_SETTLE_MS && count - before >= SETTLE_FRAMES
    }

    /**
     * Where a plate seen at [seen] and then at [fresh] will be when the press is handled: its motion per
     * frame, carried [LEAD_FRAMES] frames ahead. Frame counts come from the present counter; when it did
     * not advance between the two reads (or is unknown) the time between them stands in for it.
     */
    private fun lead(seen: ActionBarSync.ScreenPoint, fresh: ActionBarSync.ScreenPoint): ActionBarSync.ScreenPoint {
        val dx = fresh.x - seen.x; val dy = fresh.y - seen.y
        if (abs(dx) <= STILL_PX && abs(dy) <= STILL_PX) return fresh
        val a = firstFrame; val b = markersFrame
        val frames = if (a != null && b != null && b > a) (b - a).toFloat()
            else (markersAt - firstAt).coerceAtLeast(1L) / FRAME_MS_GUESS
        val scale = LEAD_FRAMES / frames
        val lx = (dx * scale).roundToInt().coerceIn(-MAX_LEAD_PX, MAX_LEAD_PX)
        val ly = (dy * scale).roundToInt().coerceIn(-MAX_LEAD_PX, MAX_LEAD_PX)
        return ActionBarSync.ScreenPoint(fresh.x + lx, fresh.y + ly)
    }

    private fun press(now: Long): Long {
        scan = null
        attempts++
        pointer().press(button)
        phase = Phase.HOLD; phaseAt = now
        return HOLD_MS
    }

    /** Whether the game has the clicked unit under its cursor; null when the relay cannot tell. */
    private fun hovered(now: Long): Boolean? {
        val relayed = frame(now) ?: return null
        if (wanted != CURRENT_TARGET) return relayed.slot(wanted)?.takeIf { it.exists }?.hovered
        val index = relayed.targetIndex
        if (index > 0) return relayed.slot(index)?.hovered
        // The unnumbered target only reports a "yes"; anything else is unknown.
        return if (relayed.targetHovered) true else null
    }

    private fun targeted(now: Long) = wanted != CURRENT_TARGET && frame(now)?.slot(wanted)?.let { it.exists && it.target } == true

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

    private fun restorePointer() {
        restore?.let { pointer().moveTo(it.x, it.y) }
        if (restore != null) pointer().lockMotion(false)
        restore = null
    }

    private fun finish(result: Outcome) {
        urgentRelay(false)
        if (sticksHeld) { sticksHeld = false; pointer().holdSticks(false) }
        nudgeHome = null
        phase = Phase.IDLE; wanted = 0; scan = null; restore = null; markers = null; pendingResult = null; first = null
        outcome = result
    }

    companion object {
        /** [wanted] value for the current target's plate (enemy numbers start at 1). */
        private const val CURRENT_TARGET = 0
        const val POLL_MS = 16L
        /** No frame presented in this time means no scan; the job just ends. */
        const val SCAN_TIMEOUT_MS = 250L
        /** No second frame in this time: the cursor jumps to the first sighting without a lead. */
        const val PROBE_TIMEOUT_MS = 70L
        /**
         * Without a hover answer: presented frames after the jump before WoW is sure to have taken
         * it. A presented frame was simulated one to three frames before (the GPU queue), so two were
         * not enough: those could still predate the move.
         */
        const val SETTLE_FRAMES = 4L
        const val MIN_SETTLE_MS = 50L
        /** Settle limit when frames are slow or not counted. */
        const val SETTLE_MS = 150L
        /** The game says the plate is not under the cursor (yet): wait this long for it, then press anyway. */
        const val HOVER_WAIT_MS = 220L
        /** Without a relayed input mode, a stick off centre this recently means the game may be in gamepad mode. */
        const val STICK_RECENT_MS = 2_500L
        /** Waking the mouse: at least this long once the game reports it back (its cursor reappears). */
        const val MIN_WAKE_MS = 20L
        /** The game still reports gamepad mode or mouselook after this: go on anyway. */
        const val WAKE_TIMEOUT_MS = 300L
        /** No input mode in the relay: the wake simply waits this long. */
        const val WAKE_BLIND_MS = 100L
        /** Mouse input is repeated this often while the game has not taken it. */
        const val NUDGE_MS = 50L
        /** Frames from the probe frame until the press is handled: the game's hover showing up, plus the press's own. */
        const val LEAD_FRAMES = 4f
        /** Frame time assumed when the present counter cannot tell (30 fps). */
        const val FRAME_MS_GUESS = 33f
        /** Press to release, spanning a frame or two like a real tap. */
        const val HOLD_MS = 50L
        /** Release to moving the cursor back, so the button-up is handled with the cursor still on the bar. */
        const val RESTORE_DELAY_MS = 100L
        /** Release to giving up on this press and trying once more, staying in Click mode. */
        const val CONFIRM_MS = 260L
        /** From the last release, time for a late target change to reach the relayed frame. */
        const val VERIFY_MS = 600L
        const val MAX_ATTEMPTS = 2
        /** Marker motion up to this many pixels between the two reads counts as still (no lead). */
        const val STILL_PX = 1
        const val MAX_LEAD_PX = 40
        /** Half the bar's hit box around the marker centre: the bar is 10-14 px tall and wide to both sides. */
        const val BAR_HALF_HEIGHT_PX = 3
        const val BAR_HALF_WIDTH_PX = 12
        const val MAX_CORRECTIONS = 1

        internal fun onBar(at: ActionBarSync.ScreenPoint, marker: ActionBarSync.ScreenPoint) =
            abs(at.x - marker.x) <= BAR_HALF_WIDTH_PX && abs(at.y - marker.y) <= BAR_HALF_HEIGHT_PX
    }
}
