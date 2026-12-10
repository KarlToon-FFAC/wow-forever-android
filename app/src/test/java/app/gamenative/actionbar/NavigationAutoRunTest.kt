package app.gamenative.actionbar

import com.winlator.inputcontrols.Binding
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationAutoRunTest {
    private val presses = mutableListOf<Long>()

    @After fun clear() { NavigationAutoRun.resetForTest() }

    @Test fun bindingIsAnExtraControlFunctionNotAKey() {
        val binding = Binding.NAVIGATION_AUTO_RUN
        assertTrue(binding.isExtra)
        assertTrue(binding.isNavigationAutoRun)
        assertFalse(binding.isKeyboard || binding.isMouse || binding.isGamepad)
        assertFalse(binding.isTargetNameplateClick)
        assertTrue(binding in Binding.extraBindingValues())
        assertEquals(binding, Binding.fromString(binding.name))
        assertEquals("导航自动奔跑", binding.toString())
        assertEquals("导航", binding.shortLabel())
        assertEquals("ALT-CTRL-SHIFT-F12", NavigationAutoRun.CHORD)
        assertEquals("ALT-CTRL-SHIFT-F11", NavigationAutoRun.CHORD_AUTORUN)
        assertEquals("ALT-CTRL-SHIFT-HOME", NavigationAutoRun.CHORD_TURN_LEFT)
        assertEquals("ALT-CTRL-SHIFT-END", NavigationAutoRun.CHORD_TURN_RIGHT)
    }

    @Test fun pressTogglesOnceAndReleaseDoesNot() {
        var now = 1_000L
        NavigationAutoRun.clock = { now }
        NavigationAutoRun.handler = NavigationAutoRun.Handler { presses += now }
        assertTrue(NavigationAutoRun.handle(Binding.NAVIGATION_AUTO_RUN, true))
        assertTrue(NavigationAutoRun.handle(Binding.NAVIGATION_AUTO_RUN, false))
        now += 100
        assertTrue(NavigationAutoRun.handle(Binding.NAVIGATION_AUTO_RUN, true))
        now += 400
        assertTrue(NavigationAutoRun.handle(Binding.NAVIGATION_AUTO_RUN, true))
        assertEquals(listOf(1_000L, 1_500L), presses)
        assertFalse(NavigationAutoRun.handle(Binding.KEY_NUM_LOCK, true))
        assertFalse(NavigationAutoRun.handle(null, true))
        assertEquals(2, presses.size)
    }

    @Test fun launcherRequestCountsNumLockTapsAndCapsThem() {
        assertEquals(0, NavigationAutoRun.toggleCount(""))
        assertEquals(0, NavigationAutoRun.toggleCount("run\nstop\n"))
        assertEquals(1, NavigationAutoRun.toggleCount("1\n"))
        assertEquals(2, NavigationAutoRun.toggleCount("1\n\n1\n"))
        assertEquals(4, NavigationAutoRun.toggleCount("1\n1\n1\n1\n1\n"))
    }
}
