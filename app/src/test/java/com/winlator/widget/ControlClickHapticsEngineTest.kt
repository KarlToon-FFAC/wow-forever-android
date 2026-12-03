package com.winlator.widget

import android.content.Context
import android.os.Vibrator
import android.provider.Settings
import android.view.View
import androidx.test.core.app.ApplicationProvider
import app.gamenative.haptics.ClickHapticSettings
import app.gamenative.haptics.ClickHapticStrength
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Drives the real engine against Robolectric's vibrator: enable switch, system switch, rate limit, fallbacks. */
@RunWith(RobolectricTestRunner::class)
class ControlClickHapticsEngineTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var viewPulses = 0
    private val view = object : View(context) {
        override fun performHapticFeedback(feedbackConstant: Int): Boolean { viewPulses++; return true }
        override fun performHapticFeedback(feedbackConstant: Int, flags: Int): Boolean { viewPulses++; return true }
    }
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    private val shadow = shadowOf(vibrator)

    @Before @After fun reset() {
        context.getSharedPreferences("wow_shared_mechanics", Context.MODE_PRIVATE).edit().clear().commit()
        ClickHapticSettings.clearCache()
        Settings.System.putInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1)
        shadow.setHasVibrator(true)
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.VIBRATE)
        shadow.setSupportedPrimitives(listOf(ControlClickHaptics.PRIMITIVE_TICK, ControlClickHaptics.PRIMITIVE_CLICK))
    }

    private fun motorPulses() = if (shadow.isVibrating) shadow.primitiveSegmentsInPrimitiveEffects.orEmpty().size else 0
    private fun lastPrimitive() = shadow.primitiveSegmentsInPrimitiveEffects!!.last()

    @Test
    fun staysSilentUntilTheUserTurnsItOn() {
        val engine = ControlClickHaptics(view)
        engine.press()
        engine.select()
        assertEquals(0, motorPulses() + viewPulses)
    }

    @Test
    fun playsAPrimitiveOnPressOnceEnabled() {
        ClickHapticSettings.setEnabled(context, true)
        ClickHapticSettings.setStrength(context, ClickHapticStrength.STRONG)
        ControlClickHaptics(view).press()
        assertEquals(1, motorPulses())
        assertEquals(ControlClickHaptics.PRIMITIVE_CLICK, lastPrimitive().id)
        assertEquals(0, viewPulses)
    }

    @Test
    fun strengthChangeAppliesToTheNextTap() {
        ClickHapticSettings.setEnabled(context, true)
        val engine = ControlClickHaptics(view)
        ClickHapticSettings.setStrength(context, ClickHapticStrength.LIGHT)
        engine.press()
        val light = lastPrimitive().scale
        vibrator.cancel()
        ClickHapticSettings.setStrength(context, ClickHapticStrength.STRONG)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(ControlClickHaptics.PRESS_MIN_GAP_MS + 10, java.util.concurrent.TimeUnit.MILLISECONDS)
        engine.press()
        assertEquals(1, motorPulses())
        assertTrue(light < lastPrimitive().scale)
    }

    @Test
    fun systemTouchFeedbackSwitchDoesNotSilenceTheAppOption() {
        // Regression: many ROMs ship "touch feedback" off; the user's explicit in-app switch must still vibrate.
        ClickHapticSettings.setEnabled(context, true)
        Settings.System.putInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 0)
        view.isHapticFeedbackEnabled = false
        ControlClickHaptics(view).press()
        assertEquals(1, motorPulses())
    }

    @Test
    fun viewFallbackAlsoIgnoresTheSystemSwitches() {
        ClickHapticSettings.setEnabled(context, true)
        Settings.System.putInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 0)
        shadow.setHasVibrator(false)
        ControlClickHaptics(view).press()
        assertEquals(1, viewPulses)
    }

    @Test
    fun previewPlaysImmediatelyEvenInsideTheRateLimit() {
        ClickHapticSettings.setEnabled(context, true)
        val engine = ControlClickHaptics(view)
        engine.press()
        vibrator.cancel()
        engine.preview()   // frozen clock: a normal press would be dropped here
        assertEquals(1, motorPulses())
    }

    @Test
    fun previewIsSilentWhileTheOptionIsOff() {
        ControlClickHaptics(view).preview()
        assertEquals(0, motorPulses() + viewPulses)
    }

    @Test
    fun everyStrengthIsClearlyFeltOnAPrimitiveMotor() {
        ClickHapticSettings.setEnabled(context, true)
        for (s in ClickHapticStrength.entries) {
            vibrator.cancel()
            ClickHapticSettings.setStrength(context, s)
            ControlClickHaptics(view).press()
            assertEquals(1, motorPulses())
            assertTrue("$s scale ${lastPrimitive().scale}", lastPrimitive().scale >= .5f)
        }
    }

    @Test
    fun aBurstOfTapsInsideTheMinimumGapReachesTheMotorOnce() {
        ClickHapticSettings.setEnabled(context, true)
        val engine = ControlClickHaptics(view)
        engine.press()
        assertEquals(1, motorPulses())
        vibrator.cancel()
        repeat(20) { engine.press(); engine.select() }   // the clock is frozen: all inside the gap
        assertEquals(0, motorPulses())
    }

    @Test
    fun aMissingVibratorFallsBackToTheViewKeyboardTap() {
        ClickHapticSettings.setEnabled(context, true)
        shadow.setHasVibrator(false)
        ControlClickHaptics(view).press()
        assertEquals(0, motorPulses())
        assertEquals(1, viewPulses)
    }

    @Test
    fun withoutTheVibratePermissionItUsesTheViewTapInsteadOfCrashing() {
        ClickHapticSettings.setEnabled(context, true)
        shadowOf(context as android.app.Application).denyPermissions(android.Manifest.permission.VIBRATE)
        ControlClickHaptics(view).press()
        assertEquals(0, motorPulses())
        assertEquals(1, viewPulses)
    }
}
