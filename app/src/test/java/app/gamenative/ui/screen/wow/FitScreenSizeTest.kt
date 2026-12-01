package app.gamenative.ui.screen.wow

import org.junit.Assert.assertEquals
import org.junit.Test

class FitScreenSizeTest {

    @Test
    fun sixteenByNineWindow_keepsBaseSize() {
        assertEquals("1920x1080", fitScreenSize("1920x1080", 2400, 1350))
    }

    @Test
    fun foldInnerScreen_keepsPixelBudget() {
        assertEquals("1104x834", fitScreenSize("1280x720", 2448, 1848))
    }

    @Test
    fun portraitWindow_usesLandscapeAspect() {
        assertEquals("1104x834", fitScreenSize("1280x720", 1848, 2448))
    }

    @Test
    fun adreno740Base_onFoldInnerScreen() {
        assertEquals("1658x1252", fitScreenSize("1920x1080", 2448, 1848))
    }

    @Test
    fun widePhone_widensAndShortens() {
        assertEquals("2146x966", fitScreenSize("1920x1080", 2400, 1080))
    }

    @Test
    fun portraitPanel_usesTop45PercentRegardlessOfLauncherOrientation() {
        assertEquals("960x960", fitScreenSize("1280x720", 1080, 2400, portrait = true))
        assertEquals("960x960", fitScreenSize("1280x720", 2400, 1080, portrait = true))
    }

    @Test
    fun portraitCompatibilityModes() {
        assertEquals("1152x1152", fitScreenSize("1920x1080", 1116, 2480, true, PortraitCanvas.SQUARE))
        assertEquals("1280x1024", fitScreenSize("1920x1080", 1080, 2400, true, PortraitCanvas.CLASSIC))
        assertEquals("1920x1080", fitScreenSize("1920x1080", 1080, 2400, true, PortraitCanvas.WIDE))
        assertEquals("1280x720", fitScreenSize("1280x720", 1080, 2400, true, PortraitCanvas.WIDE))
        assertEquals("1080x1080", fitScreenSize("1920x1080", 1080, 2400, true, PortraitCanvas.NATIVE))
        assertEquals("1080x1080", fitScreenSize("1280x720", 2400, 1080, true, PortraitCanvas.NATIVE))
        assertEquals("2146x966", fitScreenSize("1920x1080", 1080, 2400, false, PortraitCanvas.WIDE))
    }

    @Test
    fun unknownWindow_keepsBaseSize() {
        assertEquals("1280x720", fitScreenSize("1280x720", 0, 0))
    }

    @Test fun optionalSplitUsesTheWholeAspectAndSelectedPixelWidth() {
        assertEquals("720x1600", fitScreenSize("1280x720", 1080, 2400, true, PortraitCanvas.HUD_SPLIT))
        assertEquals("1080x2400", fitScreenSize("1920x1080", 2400, 1080, true, PortraitCanvas.HUD_SPLIT))
        assertEquals("1152x1152", fitScreenSize("1920x1080", 1080, 2400, true, PortraitCanvas.SQUARE))
    }
}
