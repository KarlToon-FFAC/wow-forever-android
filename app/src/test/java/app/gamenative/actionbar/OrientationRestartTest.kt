package app.gamenative.actionbar

import org.junit.Assert.assertEquals
import org.junit.Test

class OrientationRestartTest {
    @Test fun chordsMatchAddonBindings() {
        assertEquals("ALT-CTRL-SHIFT-F10", OrientationRestart.CHORD_LANDSCAPE)
        assertEquals("ALT-CTRL-SHIFT-INSERT", OrientationRestart.CHORD_PORTRAIT)
    }
}
