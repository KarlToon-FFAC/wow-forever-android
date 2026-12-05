package app.gamenative.actionbar

import com.winlator.inputcontrols.RadialMenu
import com.winlator.xserver.XKeycode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RaidMarksTest {
    @Test fun chordsMatchActionBarsFKeys() {
        assertEquals("ALT-CTRL-SHIFT-F1", RaidMarks.chordFor(RadialMenu.RAID_MARK_CLEAR))
        assertEquals("ALT-CTRL-SHIFT-F2", RaidMarks.chordFor(1))
        assertEquals("ALT-CTRL-SHIFT-F9", RaidMarks.chordFor(8))
        assertEquals(XKeycode.KEY_F1, RaidMarks.keycodeFor(RadialMenu.RAID_MARK_CLEAR))
        assertEquals(XKeycode.KEY_F9, RaidMarks.keycodeFor(8))
        assertNull(RaidMarks.chordFor(0))
        assertNull(RaidMarks.keycodeFor(10))
    }
}
