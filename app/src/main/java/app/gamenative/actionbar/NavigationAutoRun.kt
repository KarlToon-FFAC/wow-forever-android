package app.gamenative.actionbar

import android.content.Context
import android.os.Looper
import app.gamenative.utils.SharedCache
import com.winlator.inputcontrols.Binding
import com.winlator.winhandler.MouseEventFlags
import com.winlator.xserver.Pointer
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import java.io.File
import java.nio.IntBuffer
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * The "导航自动奔跑" control-button function ([Binding.NAVIGATION_AUTO_RUN]).
 *
 * It is not a WoW keybind. A press is delivered by clicking the addon's off-screen button through
 * [CHORD] (`ALT-CTRL-SHIFT-F12`). Because WoW Forever marks `ToggleAutoRun()` and `TurnLeftStart()`
 * as Blizzard-only protected functions, the addon binds legal secure override actions:
 * - [CHORD_AUTORUN] (`ALT-CTRL-SHIFT-F11`) -> `TOGGLEAUTORUN`
 * - [CHORD_TURN_LEFT] (`LEFT`) -> `TURNLEFT` (unmodified key so Wine/X11 key-up never sticks)
 * - [CHORD_TURN_RIGHT] (`RIGHT`) -> `TURNRIGHT` (unmodified key so Wine/X11 key-up never sticks)
 * and paints requests on the pixel strip ([NavRequestWire]).
 *
 * When a real right-mouse button hold is active, turning steers via relative pointer deltas so
 * `LEFT`/`RIGHT` is never converted into strafing. Without right-mouse held (including GamePad
 * Freelook, which WoW does NOT turn on bare mouse moves), plain `KEY_LEFT`/`KEY_RIGHT` is held
 * and automatically released on `KIND_IDLE`, edge actions, or after [TURN_WATCHDOG_MS].
 */
object NavigationAutoRun {
    const val REQUEST_NAME = "nav-request.txt"
    const val DEBUG_LOG_NAME = "nav-debug.log"
    /** Must match `KEY` in Navigation.lua. Not shown in the game's keybinding UI. */
    const val CHORD = "ALT-CTRL-SHIFT-F12"
    /** Must match `AUTORUN_KEY` in Navigation.lua (override-bound to TOGGLEAUTORUN). */
    const val CHORD_AUTORUN = "ALT-CTRL-SHIFT-F11"
    /** Must match `JUMP_KEY` in Navigation.lua (override-bound to JUMP). */
    const val CHORD_JUMP = "ALT-CTRL-SHIFT-F10"
    /** Legacy alias kept for existing tests. */
    const val CHORD_STEER = CHORD_AUTORUN
    /** Must match `TURN_LEFT_KEY` in Navigation.lua (unmodified key bound to TURNLEFT). */
    const val CHORD_TURN_LEFT = "LEFT"
    /** Must match `TURN_RIGHT_KEY` in Navigation.lua (unmodified key bound to TURNRIGHT). */
    const val CHORD_TURN_RIGHT = "RIGHT"

    fun interface Handler { fun onPress() }

    /** Abstraction over [com.winlator.winhandler.WinHandler] so JVM tests never trigger `libevshim` static init. */
    internal interface Win32Input {
        val isConnected: Boolean
        val heldMouseButtons: Int
        val stickIdleMs: Long
        fun sendMouseMove(dx: Int, dy: Int)
    }

    private fun defaultWin32Input(xServer: XServer): Win32Input? =
        xServer.winHandler?.let { handler ->
            object : Win32Input {
                override val isConnected get() = handler.isConnected
                override val heldMouseButtons get() = handler.heldMouseButtons
                override val stickIdleMs get() = handler.stickIdleMs
                override fun sendMouseMove(dx: Int, dy: Int) = handler.mouseEvent(MouseEventFlags.MOVE, dx, dy, 0, true)
            }
        }

    @Volatile var handler: Handler? = null
    @Volatile internal var clock: () -> Long = { System.currentTimeMillis() }
    @Volatile internal var win32InputFactory: (XServer) -> Win32Input? = ::defaultWin32Input

    private val main by lazy { android.os.Handler(Looper.getMainLooper()) }
    private val tick = object : Runnable {
        override fun run() {
            val current = server
            if (current == null) { polling = false; return }
            consume(current)
            if (polling) main.postDelayed(this, POLL_MS)
        }
    }
    private val turnWatchdog = Runnable {
        desiredTurnKey = null
        server?.let { releaseTurn(it, "watchdog") }
    }
    @Volatile private var server: XServer? = null
    @Volatile private var requestFile: File? = null
    @Volatile private var logDir: File? = null
    @Volatile private var wowRootDir: File? = null
    private var polling = false
    private var lastPressMs = Long.MIN_VALUE
    private var lastSeq = 0
    @Volatile private var desiredTurnKey: XKeycode? = null
    @Volatile private var heldTurnKey: XKeycode? = null
    @Volatile private var externalSteeringActive = false
    private var lastMouselookSteerMs = 0L

    // Diagnostic telemetry (thread-safe ring buffer + counters, exported on demand).
    private val diagLock = Any()
    private val diagLines = ArrayDeque<String>(MAX_DIAG_LINES)
    private val framesSeen = AtomicLong()
    private val framesDecoded = AtomicLong()
    private val framesMissed = AtomicLong()
    @Volatile private var lastDecodedSummary = "none"
    @Volatile private var lastDecodedKind = -1
    @Volatile private var lastDecodedSeq = -1
    @Volatile private var lastFrameDim = "0x0"

    @JvmStatic fun setLogContext(context: Context, wowRoot: File? = null) {
        logDir = runCatching { SharedCache.dir(context.applicationContext, "logs") }.getOrNull()
        if (wowRoot != null) wowRootDir = wowRoot
    }

    @JvmStatic fun handle(binding: Binding?, isActionDown: Boolean): Boolean {
        if (binding != Binding.NAVIGATION_AUTO_RUN) return false
        if (isActionDown) {
            val now = clock()
            if (lastPressMs == Long.MIN_VALUE || now - lastPressMs >= REPEAT_GUARD_MS) {
                lastPressMs = now
                app.gamenative.combat.CombatAssistController.stopAutoEngage("已切换至 GPS 导航")
                recordDiag("BTN_TOGGLE", "custom=${handler != null} srv=${server != null} ${serverStateSummary(server)}")
                val custom = handler
                if (custom != null) {
                    custom.onPress()
                } else {
                    server?.let { srv ->
                        desiredTurnKey = null
                        if (heldTurnKey != null) releaseTurn(srv, "toggle")
                        tapChord(srv)
                    }
                }
            }
        }
        return true
    }

    /** At most four autorun taps per file, so a stuck writer cannot mash autorun. */
    internal fun toggleCount(text: String): Int = text.lineSequence().count { it.trim() == "1" }.coerceAtMost(4)

    @JvmStatic fun setRequestFile(file: File?) {
        requestFile = file
        ensurePolling()
    }

    @JvmStatic fun attachServer(xServer: XServer?) {
        val prev = server
        server = xServer
        recordDiag("ATTACH", "server=${xServer != null}")
        if (xServer == null) {
            polling = false
            desiredTurnKey = null
            if (prev != null) main.post { releaseTurn(prev, "detach") }
        } else {
            ensurePolling()
        }
    }

    internal fun resetForTest() {
        handler = null
        clock = { System.currentTimeMillis() }
        win32InputFactory = ::defaultWin32Input
        server = null
        requestFile = null
        logDir = null
        wowRootDir = null
        val stopPolling = polling
        polling = false
        lastPressMs = Long.MIN_VALUE
        lastSeq = 0
        desiredTurnKey = null
        heldTurnKey = null
        externalSteeringActive = false
        lastMouselookSteerMs = 0L
        framesSeen.set(0)
        framesDecoded.set(0)
        framesMissed.set(0)
        lastDecodedSummary = "none"
        lastDecodedKind = -1
        lastDecodedSeq = -1
        lastFrameDim = "0x0"
        synchronized(diagLock) { diagLines.clear() }
        if (stopPolling) main.removeCallbacks(tick)
    }

    /**
     * Reads the addon's color-strip request from a presented game frame. Posted key
     * injections run on the main thread, same as the leftover nav-request.txt poll.
     */
    @JvmStatic @JvmOverloads fun consumePixels(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        hintOx: Int? = null,
        hintOy: Int? = null,
        swapped: Boolean? = null,
        hintRightX: Int? = null,
    ) {
        framesSeen.incrementAndGet()
        lastFrameDim = "${width}x${height}(s=$stride)"
        val decoded = NavRequestWire.decodeDetailed(pixels, width, height, stride, hintOx, hintOy, swapped, hintRightX)
        if (decoded == null) {
            framesMissed.incrementAndGet()
            return
        }
        framesDecoded.incrementAndGet()
        lastDecodedSummary = "seq=${decoded.seq} kind=${kindName(decoded.kind)}(${decoded.kind}) @(${decoded.x},${decoded.y}) cell=${decoded.cellSize} swap=${decoded.swapped}"
        if (decoded.kind != lastDecodedKind || (decoded.kind != NavRequestWire.KIND_IDLE && decoded.seq != lastDecodedSeq)) {
            val prevKind = lastDecodedKind
            lastDecodedKind = decoded.kind
            lastDecodedSeq = decoded.seq
            if (decoded.kind != prevKind || decoded.kind == NavRequestWire.KIND_CLICK || decoded.kind == NavRequestWire.KIND_AUTORUN) {
                recordDiag("DECODE", "$lastDecodedSummary dim=$lastFrameDim ${serverStateSummary(server)}")
            }
        }
        val xServer = server ?: return
        if (externalSteeringActive) return
        when (decoded.kind) {
            NavRequestWire.KIND_IDLE -> {
                lastSeq = 0
                val wasWanted = desiredTurnKey != null || heldTurnKey != null
                desiredTurnKey = null
                if (wasWanted) {
                    main.post { releaseTurn(xServer, "idle") }
                }
                return
            }
            NavRequestWire.KIND_TURN_LEFT -> {
                lastSeq = 0
                desiredTurnKey = XKeycode.KEY_LEFT
                main.post { holdTurn(xServer, XKeycode.KEY_LEFT) }
                return
            }
            NavRequestWire.KIND_TURN_RIGHT -> {
                lastSeq = 0
                desiredTurnKey = XKeycode.KEY_RIGHT
                main.post { holdTurn(xServer, XKeycode.KEY_RIGHT) }
                return
            }
            NavRequestWire.KIND_LOOK_LEFT, NavRequestWire.KIND_LOOK_RIGHT -> {
                lastSeq = 0
                val left = decoded.kind == NavRequestWire.KIND_LOOK_LEFT
                val fallbackKey = if (left) XKeycode.KEY_LEFT else XKeycode.KEY_RIGHT
                // Safety guard: bare mouse moves without right-mouse held rotate 0 degrees in WoW
                // (e.g., stuck GamePad Freelook). Fall back to KEY_LEFT/KEY_RIGHT unless right mouse
                // is actually held on Android.
                if (isRightMouseHeld(xServer)) {
                    desiredTurnKey = null
                    main.post { steerMouselook(xServer, left) }
                } else {
                    if (desiredTurnKey != fallbackKey) {
                        recordDiag("LOOK_FALLBACK_KEY", "left=$left ${serverStateSummary(xServer)}")
                    }
                    desiredTurnKey = fallbackKey
                    main.post { holdTurn(xServer, fallbackKey) }
                }
                return
            }
            NavRequestWire.KIND_CLICK, NavRequestWire.KIND_AUTORUN, NavRequestWire.KIND_JUMP -> {
                if (decoded.seq == lastSeq) return
                lastSeq = decoded.seq
                desiredTurnKey = null
                main.post {
                    releaseTurn(xServer, "edge")
                    when (decoded.kind) {
                        NavRequestWire.KIND_CLICK -> {
                            recordDiag("INJECT", "tap_F12 seq=${decoded.seq}")
                            tapChord(xServer)
                        }
                        NavRequestWire.KIND_AUTORUN -> {
                            recordDiag("INJECT", "tap_F11 seq=${decoded.seq}")
                            tapAutorunChord(xServer)
                        }
                        NavRequestWire.KIND_JUMP -> {
                            recordDiag("INJECT", "tap_F10_jump seq=${decoded.seq}")
                            tapJumpChord(xServer)
                        }
                    }
                }
            }
        }
    }

    /** Formats Android + (if readable) WoW SavedVariables navigation logs and writes nav-debug.log. */
    @JvmStatic fun dumpDiagnostics(context: Context? = null): String {
        if (context != null && logDir == null) setLogContext(context)
        val sb = StringBuilder()
        sb.appendLine("=== WFP Navigation Diagnostics ===")
        sb.appendLine("frames: seen=${framesSeen.get()} decoded=${framesDecoded.get()} missed=${framesMissed.get()} dim=$lastFrameDim")
        sb.appendLine("lastDecoded: $lastDecodedSummary")
        sb.appendLine("softKeyboard: ${SoftKeyboardAssist.diagSummary()}")
        sb.appendLine("turnState: desired=$desiredTurnKey held=$heldTurnKey ${serverStateSummary(server)}")
        sb.appendLine("--- Android Events ---")
        synchronized(diagLock) {
            if (diagLines.isEmpty()) sb.appendLine("(empty)")
            else diagLines.forEach { sb.appendLine(it) }
        }
        val luaTail = readWowSavedDiagLog()
        if (!luaTail.isNullOrBlank()) {
            sb.appendLine("--- WoW SavedVariables WFP_NavigationAssistDB.log ---")
            sb.appendLine(luaTail)
        }
        val report = sb.toString()
        val dir = logDir
        if (dir != null) {
            runCatching {
                dir.mkdirs()
                File(dir, DEBUG_LOG_NAME).writeText(report)
            }
        }
        return report
    }

    private fun readWowSavedDiagLog(): String? {
        val root = wowRootDir ?: return null
        val wtfAccount = File(root, "WTF/Account")
        if (!wtfAccount.isDirectory) return null
        val newest = wtfAccount.listFiles()
            ?.map { File(it, "SavedVariables/WFP_NavigationAssist.lua") }
            ?.filter { it.isFile }
            ?.maxByOrNull { it.lastModified() }
            ?: return null
        return runCatching {
            val text = newest.readText()
            if (text.length <= 6000) text else text.takeLast(6000)
        }.getOrNull()
    }

    internal fun isRightMouseHeld(xServer: XServer): Boolean {
        val x11Right = runCatching { xServer.pointer?.isButtonPressed(Pointer.Button.BUTTON_RIGHT) == true }.getOrDefault(false)
        if (x11Right) return true
        val held = runCatching { win32InputFactory(xServer)?.heldMouseButtons ?: 0 }.getOrDefault(0)
        return (held and MouseEventFlags.RIGHTDOWN) != 0
    }

    private fun serverStateSummary(xServer: XServer?): String {
        if (xServer == null) return "srv=null"
        val x11R = runCatching { xServer.pointer?.isButtonPressed(Pointer.Button.BUTTON_RIGHT) == true }.getOrDefault(false)
        val rel = runCatching { xServer.isRelativeMouseMovement }.getOrDefault(false)
        val lock = runCatching { xServer.isPointerMotionLocked }.getOrDefault(false)
        val wh = runCatching { win32InputFactory(xServer) }.getOrNull()
        val whConn = runCatching { wh?.isConnected == true }.getOrDefault(false)
        val whHeld = runCatching { wh?.heldMouseButtons ?: 0 }.getOrDefault(0)
        val stickIdle = runCatching { wh?.stickIdleMs ?: -1L }.getOrDefault(-1L)
        return "x11R=$x11R rel=$rel lock=$lock whConn=$whConn whHeld=$whHeld stickIdle=${if (stickIdle == Long.MAX_VALUE) "inf" else stickIdle.toString()}"
    }

    private fun recordDiag(tag: String, detail: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(clock()))
        val line = "$ts [$tag] $detail"
        synchronized(diagLock) {
            if (diagLines.size >= MAX_DIAG_LINES) diagLines.removeFirst()
            diagLines.addLast(line)
        }
    }

    private fun kindName(kind: Int): String = when (kind) {
        NavRequestWire.KIND_IDLE -> "IDLE"
        NavRequestWire.KIND_CLICK -> "CLICK"
        NavRequestWire.KIND_AUTORUN -> "AUTORUN"
        NavRequestWire.KIND_TURN_LEFT -> "TURN_L"
        NavRequestWire.KIND_TURN_RIGHT -> "TURN_R"
        NavRequestWire.KIND_LOOK_LEFT -> "LOOK_L"
        NavRequestWire.KIND_LOOK_RIGHT -> "LOOK_R"
        NavRequestWire.KIND_JUMP -> "JUMP"
        else -> "K$kind"
    }

    private fun ensurePolling() {
        if (polling || server == null || requestFile == null) return
        polling = true
        main.postDelayed(tick, POLL_MS)
    }

    private fun consume(xServer: XServer) {
        val file = requestFile ?: return
        if (!file.isFile) return
        val text = runCatching { file.readText() }.getOrNull() ?: return
        if (text.isBlank()) {
            file.delete()
            return
        }
        val cleared = file.delete() || runCatching { file.writeText(""); true }.getOrDefault(false)
        if (!cleared && file.isFile && file.length() > 0) return
        repeat(toggleCount(text)) { tapAutorunChord(xServer) }
    }

    internal fun tapChord(xServer: XServer) = tapModifiersAndKey(xServer, XKeycode.KEY_F12)

    internal fun tapAutorunChord(xServer: XServer) = tapModifiersAndKey(xServer, XKeycode.KEY_F11)

    internal fun tapJumpChord(xServer: XServer) = tapModifiersAndKey(xServer, XKeycode.KEY_F10)

    internal fun tapSteerChord(xServer: XServer) = tapAutorunChord(xServer)

    /**
     * Coordinates steering ownership with Auto-Engage Combat so GPS nav and Auto-Engage never
     * fight over LEFT/RIGHT turn keys.
     */
    @JvmStatic fun setExternalSteeringActive(active: Boolean) {
        externalSteeringActive = active
        if (!active) {
            desiredTurnKey = null
            server?.let { releaseTurn(it, "ext_end") }
        } else {
            desiredTurnKey = null
            server?.let { releaseTurn(it, "ext_takeover") }
        }
    }

    /** Reuses NavigationAutoRun's mouselook-safe steering & watchdog for Auto-Engage pursuit. */
    @JvmStatic fun holdExternalTurn(xServer: XServer, left: Boolean) {
        val key = if (left) XKeycode.KEY_LEFT else XKeycode.KEY_RIGHT
        desiredTurnKey = key
        holdTurn(xServer, key)
    }

    /** Releases any turn key held by Auto-Engage. */
    @JvmStatic fun releaseExternalTurn(xServer: XServer, why: String = "auto_engage") {
        desiredTurnKey = null
        releaseTurn(xServer, why)
    }

    /**
     * Triggers an obstacle-clearance jump. Uses WFP_NavigationAssist's override-bound JUMP chord
     * when the addon is actively streaming, and falls back to Space otherwise.
     */
    @JvmStatic fun tapExternalJump(xServer: XServer) {
        if (framesDecoded.get() > 0L) {
            tapJumpChord(xServer)
        } else {
            xServer.injectKeyPress(XKeycode.KEY_SPACE, 0, false)
            xServer.injectKeyRelease(XKeycode.KEY_SPACE)
        }
    }

    internal fun holdTurn(xServer: XServer, key: XKeycode) {
        if (desiredTurnKey != key) {
            if (desiredTurnKey == null) releaseTurn(xServer, "stale")
            return
        }
        // Only route to relative mouse delta when right mouse button is actually held on Android;
        // otherwise LEFT/RIGHT must be held so TURNLEFT/TURNRIGHT turns cleanly.
        if (isRightMouseHeld(xServer)) {
            steerMouselook(xServer, key == XKeycode.KEY_LEFT)
            return
        }
        if (heldTurnKey != key) {
            releaseTurn(xServer, "switch")
            xServer.injectKeyPress(key, 0, false)
            heldTurnKey = key
            recordDiag("KEY_DOWN", "${key.name} ${serverStateSummary(xServer)}")
        }
        // Arm/feed watchdog AFTER releaseTurn() so releaseTurn's removeCallbacks() never cancels it.
        main.removeCallbacks(turnWatchdog)
        main.postDelayed(turnWatchdog, TURN_WATCHDOG_MS)
    }

    internal fun steerMouselook(xServer: XServer, left: Boolean) {
        main.removeCallbacks(turnWatchdog)
        releaseTurn(xServer, "look")
        val now = clock()
        if (now - lastMouselookSteerMs >= MOUSELOOK_STEER_MS) {
            lastMouselookSteerMs = now
            val dx = if (left) -MOUSELOOK_STEER_DX else MOUSELOOK_STEER_DX
            val win32 = win32InputFactory(xServer)
            if (xServer.isRelativeMouseMovement && win32 != null && win32.isConnected) {
                win32.sendMouseMove(dx, 0)
                recordDiag("LOOK_WIN32", "dx=$dx")
            } else {
                xServer.injectPointerMoveDelta(dx, 0)
                recordDiag("LOOK_X11", "dx=$dx")
            }
        }
    }

    private fun releaseTurn(xServer: XServer, why: String) {
        main.removeCallbacks(turnWatchdog)
        val current = heldTurnKey ?: return
        heldTurnKey = null
        xServer.injectKeyRelease(current)
        recordDiag("KEY_UP", "${current.name} why=$why")
    }

    private fun tapModifiersAndKey(xServer: XServer, key: XKeycode) {
        val mods = listOf(XKeycode.KEY_ALT_L, XKeycode.KEY_CTRL_L, XKeycode.KEY_SHIFT_L)
        val held = xServer.keyboard.pressedKeys
        val pressed = ArrayList<XKeycode>(mods.size)
        for (mod in mods) {
            if (!held.contains(mod.id)) {
                xServer.injectKeyPress(mod, 0, false)
                pressed.add(mod)
            }
        }
        xServer.injectKeyPress(key, 0, false)
        xServer.injectKeyRelease(key)
        for (index in pressed.indices.reversed()) xServer.injectKeyRelease(pressed[index])
    }

    private const val POLL_MS = 100L
    private const val REPEAT_GUARD_MS = 400L
    private const val TURN_WATCHDOG_MS = 250L
    private const val MOUSELOOK_STEER_MS = 35L
    private const val MOUSELOOK_STEER_DX = 22
    private const val MAX_DIAG_LINES = 200
}
