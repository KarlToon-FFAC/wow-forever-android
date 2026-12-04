package app.gamenative.actionbar

import com.winlator.inputcontrols.Binding
import com.winlator.xserver.XKeycode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationAssistTest {
    @Test fun bindingIsAnExtraActionWithAShortLabel() {
        val binding = Binding.GPS_NAV_AUTORUN
        assertTrue(binding.isExtra)
        assertFalse(binding.isKeyboard || binding.isMouse || binding.isGamepad)
        assertTrue(binding in Binding.extraBindingValues())
        assertEquals(binding, Binding.fromString(binding.name))
        assertEquals("GPS 导航奔跑", binding.toString())
        assertEquals("导航", binding.shortLabel())
        assertEquals("CTRL-SHIFT-F12", NavigationAssist.BINDING_KEY)
    }

    @Test fun pressTapsTheChordAndReleaseDoesNot() {
        val presses = mutableListOf<String>()
        assertTrue(NavigationAssist.handle(Binding.GPS_NAV_AUTORUN, true) { presses += "down" })
        assertTrue(NavigationAssist.handle(Binding.GPS_NAV_AUTORUN, false) { presses += "up" })
        assertFalse(NavigationAssist.handle(Binding.KEY_NUM_LOCK, true) { presses += "num" })
        assertFalse(NavigationAssist.handle(null, true) { presses += "nil" })
        assertEquals(listOf("down"), presses)
        assertEquals(
            listOf(XKeycode.KEY_CTRL_L, XKeycode.KEY_SHIFT_L, XKeycode.KEY_F12),
            NavigationAssist.chordDown,
        )
        assertEquals(
            listOf(XKeycode.KEY_F12, XKeycode.KEY_SHIFT_L, XKeycode.KEY_CTRL_L),
            NavigationAssist.chordUp,
        )
    }
}
