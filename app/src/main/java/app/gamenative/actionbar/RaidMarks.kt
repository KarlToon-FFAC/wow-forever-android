package app.gamenative.actionbar

import android.os.Looper
import com.winlator.inputcontrols.RadialMenu
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer

/**
 * Applies WoW's built-in raid-target markers on the current target.
 *
 * The ActionBars addon binds off-screen [SecureActionButtonTemplate] macros (`/tm N`) to
 * ALT-CTRL-SHIFT-F1..F9. The radial 「团队标记」 menu injects those chords so Blizzard's secure
 * handler sets the mark from a hardware click (addon Lua must not call SetRaidTarget — Forever
 * treats that as ADDON_ACTION_FORBIDDEN and disables WFP_ActionBars).
 *
 * Mark ids match [RadialMenu]: 1..8 star..skull, [RadialMenu.RAID_MARK_CLEAR] clears.
 * Chord map (matches ActionBars WFP_RaidMark index): F1 → clear, F2..F9 → marks 1..8.
 */
object RaidMarks {
    /** Must match ActionBars.lua WFP_RaidMark bindings. */
    const val CHORD_PREFIX = "ALT-CTRL-SHIFT-F"

    @Volatile private var server: XServer? = null
    private val main by lazy { android.os.Handler(Looper.getMainLooper()) }

    @JvmStatic fun attachServer(xServer: XServer?) {
        server = xServer
    }

    /** Injects the hardware chord for [mark] (1..8 or [RadialMenu.RAID_MARK_CLEAR]). */
    @JvmStatic fun apply(mark: Int): Boolean {
        val key = keycodeFor(mark) ?: return false
        val xServer = server ?: return false
        main.post { tapModifiersAndKey(xServer, key) }
        return true
    }

    internal fun keycodeFor(mark: Int): XKeycode? = when (mark) {
        RadialMenu.RAID_MARK_CLEAR -> XKeycode.KEY_F1
        1 -> XKeycode.KEY_F2
        2 -> XKeycode.KEY_F3
        3 -> XKeycode.KEY_F4
        4 -> XKeycode.KEY_F5
        5 -> XKeycode.KEY_F6
        6 -> XKeycode.KEY_F7
        7 -> XKeycode.KEY_F8
        8 -> XKeycode.KEY_F9
        else -> null
    }

    /** Chord string ActionBars binds for [mark]; null when [mark] is not a raid mark id. */
    internal fun chordFor(mark: Int): String? {
        val key = keycodeFor(mark) ?: return null
        val n = key.name.removePrefix("KEY_F")
        return "$CHORD_PREFIX$n"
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
}
