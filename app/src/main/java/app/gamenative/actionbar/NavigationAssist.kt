package app.gamenative.actionbar

import com.winlator.inputcontrols.Binding
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer

/**
 * Portrait control "GPS 导航奔跑". A press taps Ctrl+Shift+F12, which
 * [WFP_NavigationAssist] binds to its secure `/autorun` button. The addon decides
 * whether that click actually starts; an invalid route leaves the macro empty.
 */
object NavigationAssist {
    const val BINDING_KEY = "CTRL-SHIFT-F12"

    /** Press order, then release order. F12 is last down and first up. */
    val chordDown = listOf(XKeycode.KEY_CTRL_L, XKeycode.KEY_SHIFT_L, XKeycode.KEY_F12)
    val chordUp = listOf(XKeycode.KEY_F12, XKeycode.KEY_SHIFT_L, XKeycode.KEY_CTRL_L)

    /** True when [binding] is this action (consumed). [onPress] runs on the down edge. */
    @JvmStatic fun handle(binding: Binding?, isActionDown: Boolean, onPress: Runnable?): Boolean {
        if (binding != Binding.GPS_NAV_AUTORUN) return false
        if (isActionDown) onPress?.run()
        return true
    }

    @JvmStatic fun tap(xServer: XServer) {
        for (key in chordDown) xServer.injectKeyPress(key, 0, false)
        for (key in chordUp) xServer.injectKeyRelease(key)
    }
}
