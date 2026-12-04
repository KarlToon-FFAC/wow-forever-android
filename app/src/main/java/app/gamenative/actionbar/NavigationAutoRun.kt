package app.gamenative.actionbar

import android.os.Looper
import com.winlator.inputcontrols.Binding
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import java.io.File
import java.nio.IntBuffer

/**
 * The "导航自动奔跑" control-button function ([Binding.NAVIGATION_AUTO_RUN]).
 *
 * It is not a WoW keybind. A press is delivered by clicking the addon's off-screen button through
 * one override chord the action-bar spare list does not use, so [ToggleAutoRun] can run as a hardware
 * event. When the addon needs a hardware injection and cannot call [ToggleAutoRun] itself, it paints
 * a color strip at the right edge of the action-bar pixel block ([NavRequestWire]); this object
 * injects the chord (kind 1) or Num Lock (kind 2). [REQUEST_NAME] is only a fallback if a client
 * ever exposes Lua io.
 */
object NavigationAutoRun {
    const val REQUEST_NAME = "nav-request.txt"
    /** Must match `KEY` in Navigation.lua. Not shown in the game's keybinding UI. */
    const val CHORD = "ALT-CTRL-SHIFT-F12"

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
    @Volatile private var server: XServer? = null
    @Volatile private var requestFile: File? = null
    private var polling = false
    private var lastPressMs = Long.MIN_VALUE
    private var lastSeq = 0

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

    /** At most four Num Lock taps per file, so a stuck writer cannot mash autorun. */
    internal fun toggleCount(text: String): Int = text.lineSequence().count { it.trim() == "1" }.coerceAtMost(4)

    @JvmStatic fun setRequestFile(file: File?) {
        requestFile = file
        ensurePolling()
    }

    @JvmStatic fun attachServer(xServer: XServer?) {
        server = xServer
        if (xServer == null) polling = false else ensurePolling()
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
        if (stopPolling) main.removeCallbacks(tick)
    }

    /**
     * Reads the addon's color-strip request from a presented game frame. Posted key
     * injections run on the main thread, same as the leftover nav-request.txt poll.
     */
    @JvmStatic fun consumePixels(pixels: IntBuffer, width: Int, height: Int, stride: Int,
                                 hintOx: Int? = null, hintOy: Int? = null, swapped: Boolean? = null) {
        val request = NavRequestWire.decode(pixels, width, height, stride, hintOx, hintOy, swapped) ?: return
        if (request.kind == NavRequestWire.KIND_IDLE || request.seq == lastSeq) return
        val xServer = server ?: return
        lastSeq = request.seq
        main.post {
            when (request.kind) {
                NavRequestWire.KIND_CLICK -> tapChord(xServer)
                NavRequestWire.KIND_NUMLOCK -> tapNumLock(xServer)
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
        repeat(toggleCount(text)) { tapNumLock(xServer) }
    }

    internal fun tapChord(xServer: XServer) {
        val mods = listOf(XKeycode.KEY_ALT_L, XKeycode.KEY_CTRL_L, XKeycode.KEY_SHIFT_L)
        val held = xServer.keyboard.pressedKeys
        val pressed = ArrayList<XKeycode>(mods.size)
        for (key in mods) {
            if (!held.contains(key.id)) {
                xServer.injectKeyPress(key, 0, false)
                pressed.add(key)
            }
        }
        xServer.injectKeyPress(XKeycode.KEY_F12, 0, false)
        xServer.injectKeyRelease(XKeycode.KEY_F12)
        for (index in pressed.indices.reversed()) xServer.injectKeyRelease(pressed[index])
    }

    private fun tapNumLock(xServer: XServer) {
        xServer.injectKeyPress(XKeycode.KEY_NUM_LOCK, 0, false)
        xServer.injectKeyRelease(XKeycode.KEY_NUM_LOCK)
    }

    private const val POLL_MS = 100L
    private const val REPEAT_GUARD_MS = 400L
}
