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

    @Test fun portraitSizeFitsEachDevicesUpperPane() {
        assertEquals("1152x1152", portraitScreenSize(1116, 2480))
        assertEquals("1088x1088", portraitScreenSize(1080, 2400))
        assertEquals("1088x1060", portraitScreenSize(1080, 2340))
        assertEquals("1856x1106", portraitScreenSize(1848, 2448))
    }

    @Test fun launcherOrientationDoesNotChangeTheFullscreenPortraitTarget() {
        assertEquals(portraitScreenSize(1080, 2340), portraitScreenSize(2340, 1080))
    }

    @Test fun resizableWindowUsesItsActualOrientation() {
        assertEquals("1600x450", portraitScreenSize(1600, 1000, rotateToPortrait = false))
    }

    @Test fun unmeasuredWindowHasNoPortraitTarget() {
        assertEquals(null, portraitScreenSize(0, 1080))
        assertEquals(null, portraitScreenSize(1080, 0))
        assertEquals("1280x720", fitScreenSize("1280x720", 0, 0))
    }
}
