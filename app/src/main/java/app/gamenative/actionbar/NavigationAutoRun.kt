package app.gamenative.actionbar

import android.os.Looper
import com.winlator.inputcontrols.Binding
import com.winlator.winhandler.MouseEventFlags
import com.winlator.xserver.Pointer
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import java.io.File
import java.nio.IntBuffer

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
 * When right-mouse mouselook is active (Android shooter camera mode), turning is steered via
 * relative pointer deltas (`injectPointerMoveDelta`) instead of holding `LEFT`/`RIGHT` (which
 * WoW converts to strafe during mouselook). Otherwise plain `KEY_LEFT`/`KEY_RIGHT` is held and
 * automatically released on `KIND_IDLE`, edge actions, or after [TURN_WATCHDOG_MS].
 */
object NavigationAutoRun {
    const val REQUEST_NAME = "nav-request.txt"
    /** Must match `KEY` in Navigation.lua. Not shown in the game's keybinding UI. */
    const val CHORD = "ALT-CTRL-SHIFT-F12"
    /** Must match `AUTORUN_KEY` in Navigation.lua (override-bound to TOGGLEAUTORUN). */
    const val CHORD_AUTORUN = "ALT-CTRL-SHIFT-F11"
    /** Legacy alias kept for existing tests. */
    const val CHORD_STEER = CHORD_AUTORUN
    /** Must match `TURN_LEFT_KEY` in Navigation.lua (unmodified key bound to TURNLEFT). */
    const val CHORD_TURN_LEFT = "LEFT"
    /** Must match `TURN_RIGHT_KEY` in Navigation.lua (unmodified key bound to TURNRIGHT). */
    const val CHORD_TURN_RIGHT = "RIGHT"

    fun interface Handler { fun onPress() }

    @Volatile var handler: Handler? = null
    @Volatile internal var clock: () -> Long = { System.currentTimeMillis() }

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
        server?.let { releaseTurn(it) }
    }
    @Volatile private var server: XServer? = null
    @Volatile private var requestFile: File? = null
    private var polling = false
    private var lastPressMs = Long.MIN_VALUE
    private var lastSeq = 0
    @Volatile private var desiredTurnKey: XKeycode? = null
    @Volatile private var heldTurnKey: XKeycode? = null
    private var lastMouselookSteerMs = 0L

    @JvmStatic fun handle(binding: Binding?, isActionDown: Boolean): Boolean {
        if (binding != Binding.NAVIGATION_AUTO_RUN) return false
        if (isActionDown) {
            val now = clock()
            if (lastPressMs == Long.MIN_VALUE || now - lastPressMs >= REPEAT_GUARD_MS) {
                lastPressMs = now
                val custom = handler
                if (custom != null) custom.onPress() else server?.let { tapChord(it) }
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
        if (xServer == null) {
            polling = false
            desiredTurnKey = null
            if (prev != null) main.post { releaseTurn(prev) }
        } else {
            ensurePolling()
        }
    }

    internal fun resetForTest() {
        handler = null
        clock = { System.currentTimeMillis() }
        server = null
        requestFile = null
        val stopPolling = polling
        polling = false
        lastPressMs = Long.MIN_VALUE
        lastSeq = 0
        desiredTurnKey = null
        heldTurnKey = null
        lastMouselookSteerMs = 0L
        if (stopPolling) main.removeCallbacks(tick)
    }

    /**
     * Reads the addon's color-strip request from a presented game frame. Posted key
     * injections run on the main thread, same as the leftover nav-request.txt poll.
     */
    @JvmStatic fun consumePixels(pixels: IntBuffer, width: Int, height: Int, stride: Int,
                                 hintOx: Int? = null, hintOy: Int? = null, swapped: Boolean? = null) {
        val request = NavRequestWire.decode(pixels, width, height, stride, hintOx, hintOy, swapped) ?: return
        val xServer = server ?: return
        when (request.kind) {
            NavRequestWire.KIND_IDLE -> {
                lastSeq = 0
                val wasWanted = desiredTurnKey != null || heldTurnKey != null
                desiredTurnKey = null
                if (wasWanted) {
                    main.post { releaseTurn(xServer) }
                }
                return
            }
            NavRequestWire.KIND_TURN_LEFT -> {
                desiredTurnKey = XKeycode.KEY_LEFT
                main.post { holdTurn(xServer, XKeycode.KEY_LEFT) }
                return
            }
            NavRequestWire.KIND_TURN_RIGHT -> {
                desiredTurnKey = XKeycode.KEY_RIGHT
                main.post { holdTurn(xServer, XKeycode.KEY_RIGHT) }
                return
            }
            NavRequestWire.KIND_LOOK_LEFT -> {
                desiredTurnKey = null
                main.post { steerMouselook(xServer, left = true) }
                return
            }
            NavRequestWire.KIND_LOOK_RIGHT -> {
                desiredTurnKey = null
                main.post { steerMouselook(xServer, left = false) }
                return
            }
            NavRequestWire.KIND_CLICK, NavRequestWire.KIND_AUTORUN -> {
                if (request.seq == lastSeq) return
                lastSeq = request.seq
                desiredTurnKey = null
                main.post {
                    releaseTurn(xServer)
                    when (request.kind) {
                        NavRequestWire.KIND_CLICK -> tapChord(xServer)
                        NavRequestWire.KIND_AUTORUN -> tapAutorunChord(xServer)
                    }
                }
            }
        }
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

    internal fun tapSteerChord(xServer: XServer) = tapAutorunChord(xServer)

    private fun holdTurn(xServer: XServer, key: XKeycode) {
        if (desiredTurnKey != key) {
            if (desiredTurnKey == null) releaseTurn(xServer)
            return
        }
        main.removeCallbacks(turnWatchdog)
        main.postDelayed(turnWatchdog, TURN_WATCHDOG_MS)
        // In shooter mouselook mode (right button held), LEFT/RIGHT would strafe instead of turn.
        // Steer smoothly with small relative pointer deltas instead (cannot stick).
        if (xServer.pointer.isButtonPressed(Pointer.Button.BUTTON_RIGHT)) {
            steerMouselook(xServer, key == XKeycode.KEY_LEFT)
            return
        }
        if (heldTurnKey == key) return
        releaseTurn(xServer)
        xServer.injectKeyPress(key, 0, false)
        heldTurnKey = key
    }

    private fun steerMouselook(xServer: XServer, left: Boolean) {
        main.removeCallbacks(turnWatchdog)
        releaseTurn(xServer)
        val now = clock()
        if (now - lastMouselookSteerMs >= MOUSELOOK_STEER_MS) {
            lastMouselookSteerMs = now
            val dx = if (left) -MOUSELOOK_STEER_DX else MOUSELOOK_STEER_DX
            val handler = xServer.winHandler
            if (handler != null) {
                handler.mouseEvent(MouseEventFlags.MOVE, dx, 0, 0)
            } else {
                xServer.injectPointerMoveDelta(dx, 0)
            }
        }
    }

    private fun releaseTurn(xServer: XServer) {
        main.removeCallbacks(turnWatchdog)
        val current = heldTurnKey ?: return
        heldTurnKey = null
        xServer.injectKeyRelease(current)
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
}
