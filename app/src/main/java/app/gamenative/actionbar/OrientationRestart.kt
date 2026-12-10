package app.gamenative.actionbar

import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer

/**
 * Injects the override chords bound by [OrientationAssistAddon]:
 * landscape = ALT-CTRL-SHIFT-F10, portrait = ALT-CTRL-SHIFT-INSERT.
 */
object OrientationRestart {
    const val CHORD_LANDSCAPE = "ALT-CTRL-SHIFT-F10"
    const val CHORD_PORTRAIT = "ALT-CTRL-SHIFT-INSERT"

    @JvmStatic
    fun tapForPortrait(xServer: XServer) = tapModifiersAndKey(xServer, XKeycode.KEY_INSERT)

    @JvmStatic
    fun tapForLandscape(xServer: XServer) = tapModifiersAndKey(xServer, XKeycode.KEY_F10)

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
