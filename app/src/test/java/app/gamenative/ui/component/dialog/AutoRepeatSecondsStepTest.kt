package app.gamenative.ui.component.dialog

import com.winlator.inputcontrols.ControlElement
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoRepeatSecondsStepTest {
    @Test
    fun stepsAndClampsToOneTenthSecondBetweenMinAndMax() {
        assertEquals(0.1f, AutoRepeatSecondsRange.start, 0.0001f)
        assertEquals(3.0f, AutoRepeatSecondsRange.endInclusive, 0.0001f)
        assertEquals(28, AutoRepeatSecondsSteps)
        assertEquals(0.1f, autoRepeatSecondsStep(0.04f), 0.0001f)
        assertEquals(0.1f, autoRepeatSecondsStep(0.1f), 0.0001f)
        assertEquals(0.1f, autoRepeatSecondsStep(0.14f), 0.0001f)
        assertEquals(0.2f, autoRepeatSecondsStep(0.15f), 0.0001f)
        assertEquals(1.5f, autoRepeatSecondsStep(1.5f), 0.0001f)
        assertEquals(3.0f, autoRepeatSecondsStep(3.04f), 0.0001f)
        assertEquals(ControlElement.AUTO_REPEAT_MIN_MS / 1000f, autoRepeatSecondsStep(-10f), 0.0001f)
        assertEquals(ControlElement.AUTO_REPEAT_MAX_MS / 1000f, autoRepeatSecondsStep(99f), 0.0001f)
    }
}
