package app.gamenative.ui.component.dialog

import com.winlator.inputcontrols.ControlElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlAppearanceFillPreviewTest {
    @Test fun commonPresetsIncludeBlackAndWhite() {
        assertTrue(controlColorPresets.contains(0xffffff))
        assertTrue(controlColorPresets.contains(0x000000))
        // Black is a real fill, not the "no fill" sentinel.
        assertTrue(0x000000 != ControlElement.DEFAULT_BUTTON_FILL_COLOR)
        assertEquals(-1, ControlElement.DEFAULT_BUTTON_FILL_COLOR)
    }

    @Test fun emptyFillFieldMeansNoFillWhileBlackIsOpaque() {
        assertFalse(ControlElement.DEFAULT_BUTTON_FILL_COLOR >= 0)
        assertEquals(0, 0x000000 and 0x00ffffff)
    }
}
