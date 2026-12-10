package app.gamenative.ui.screen.wow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InGameOrientationTest {
    @Test fun parseSize_readsWxH() {
        assertEquals(1152 to 1152, InGameOrientation.parseSize("1152x1152"))
        assertEquals(1920 to 1080, InGameOrientation.parseSize("1920X1080"))
        assertNull(InGameOrientation.parseSize("bad"))
        assertNull(InGameOrientation.parseSize("0x1080"))
    }

    @Test fun targetScreenSize_portraitUsesUpperPane() {
        assertEquals("1152x1152", InGameOrientation.targetScreenSize(true, 1116, 2480, "1920x1080"))
    }

    @Test fun targetScreenSize_landscapeFitsBudget() {
        assertEquals("1920x1080", InGameOrientation.targetScreenSize(false, 2400, 1350, "1920x1080"))
    }

    @Test fun sizeForSwitch_prefersStored() {
        assertEquals(
            "1088x1088",
            InGameOrientation.sizeForSwitch(
                toPortrait = true,
                storedPortrait = "1088x1088",
                storedLandscape = "1920x1080",
                windowWidth = 1116,
                windowHeight = 2480,
                landscapeBaseSize = "1920x1080",
            ),
        )
        assertEquals(
            "1658x1252",
            InGameOrientation.sizeForSwitch(
                toPortrait = false,
                storedPortrait = "1088x1088",
                storedLandscape = "1658x1252",
                windowWidth = 2448,
                windowHeight = 1848,
                landscapeBaseSize = "1920x1080",
            ),
        )
    }

    @Test fun sizeForSwitch_recomputesWhenStoredMissing() {
        assertEquals(
            "1152x1152",
            InGameOrientation.sizeForSwitch(
                toPortrait = true,
                storedPortrait = null,
                storedLandscape = null,
                windowWidth = 1116,
                windowHeight = 2480,
                landscapeBaseSize = "1920x1080",
            ),
        )
    }

    @Test fun constantsLua_embedsBothSizes() {
        val lua = InGameOrientation.constantsLua("1152x1152", "1920x1080")
        assertTrue(lua.contains("WFP_OrientationAssist_Portrait = \"1152x1152\""))
        assertTrue(lua.contains("WFP_OrientationAssist_Landscape = \"1920x1080\""))
    }
}
