package app.gamenative.actionbar

import com.winlator.inputcontrols.Binding
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TargetNameplateClickTest {
    private val clicks = mutableListOf<NameplateClickButton>()

    @After fun clear() { TargetNameplateClick.handler = null }

    @Test fun bothBindingsAreExtraActionsWithChineseLabels() {
        for (binding in listOf(Binding.CLICK_TARGET_NAMEPLATE_LEFT, Binding.CLICK_TARGET_NAMEPLATE_RIGHT)) {
            assertTrue(binding.isExtra)
            assertTrue(binding.isTargetNameplateClick)
            assertFalse(binding.isKeyboard || binding.isMouse || binding.isGamepad)
            assertTrue(binding in Binding.extraBindingValues())
            assertEquals(binding, Binding.fromString(binding.name))
        }
        assertEquals("点击当前目标姓名板（左键）", Binding.CLICK_TARGET_NAMEPLATE_LEFT.toString())
        assertEquals("点击当前目标姓名板（右键）", Binding.CLICK_TARGET_NAMEPLATE_RIGHT.toString())
        assertEquals("目标左键", Binding.CLICK_TARGET_NAMEPLATE_LEFT.shortLabel())
        assertEquals("目标右键", Binding.CLICK_TARGET_NAMEPLATE_RIGHT.shortLabel())
        assertFalse(Binding.GYRO_MODIFIER.isTargetNameplateClick)
    }

    @Test fun pressStartsTheClickWithItsButtonAndNothingReachesTheGame() {
        TargetNameplateClick.handler = TargetNameplateClick.Handler { clicks += it }
        assertTrue(TargetNameplateClick.handle(Binding.CLICK_TARGET_NAMEPLATE_RIGHT, true))
        assertTrue(TargetNameplateClick.handle(Binding.CLICK_TARGET_NAMEPLATE_RIGHT, false))
        assertTrue(TargetNameplateClick.handle(Binding.CLICK_TARGET_NAMEPLATE_LEFT, true))
        assertEquals(listOf(NameplateClickButton.RIGHT, NameplateClickButton.LEFT), clicks)
        // Other bindings pass through untouched.
        assertFalse(TargetNameplateClick.handle(Binding.MOUSE_RIGHT_BUTTON, true))
        assertFalse(TargetNameplateClick.handle(null, true))
        assertNull(TargetNameplateClick.buttonFor(Binding.KEY_TAB))
        assertEquals(2, clicks.size)
    }

    @Test fun withoutAGameScreenThePressIsSwallowed() {
        assertTrue(TargetNameplateClick.handle(Binding.CLICK_TARGET_NAMEPLATE_LEFT, true))
        assertTrue(clicks.isEmpty())
    }
}
