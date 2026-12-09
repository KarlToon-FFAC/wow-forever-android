package app.gamenative.data

import com.winlator.inputcontrols.Binding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShooterModeConfigTest {
    @Test
    fun legacyDeadzoneAppliesToBothAxesUntilChangedSeparately() {
        val original = ShooterModeConfig.fromJson("""{"lookJoystickDeadzone":0.12}""")
        assertEquals(.12f, original.lookJoystickDeadzoneY, .0001f)
        val saved = ShooterModeConfig.fromJson(original.copy(lookJoystickDeadzoneY = .32f).toJson())
        assertEquals(.12f, saved.lookJoystickDeadzone, .0001f)
        assertEquals(.32f, saved.lookJoystickDeadzoneY, .0001f)
    }

    @Test
    fun `invalid json falls back to default config`() {
        assertEquals(ShooterModeConfig(), ShooterModeConfig.fromJson("{not-json"))
    }

    @Test
    fun `Win32 relative mouse input is opt in and survives serialization`() {
        assertFalse(ShooterModeConfig.fromJson("").win32RelativeMouseInput)

        val serialized = ShooterModeConfig(win32RelativeMouseInput = true).toJson()

        assertTrue(ShooterModeConfig.fromJson(serialized).win32RelativeMouseInput)
    }

    @Test
    fun `legacy joystick keys apply to movement and look joysticks`() {
        val config = ShooterModeConfig.fromJson(
            """
            {
                "joystickSize": 2.25,
                "joystickBehavior": "floating"
            }
            """.trimIndent(),
        )

        assertEquals(2.25f, config.movementJoystickSize, 0.001f)
        assertEquals(2.25f, config.lookJoystickSize, 0.001f)
        assertEquals(ShooterModeConfig.JOYSTICK_FLOATING, config.movementJoystickBehavior)
        assertEquals(ShooterModeConfig.JOYSTICK_FLOATING, config.lookJoystickBehavior)
    }

    @Test
    fun `out of range numeric values are clamped`() {
        val config = ShooterModeConfig.fromJson(
            """
            {
                "lookSensitivityX": 20.0,
                "lookSensitivityY": 0.01,
                "lookSmoothing": 2.0,
                "lookDeadzone": -1.0,
                "movementJoystickSize": 9.0,
                "lookJoystickSize": 0.1,
                "movementJoystickDeadzone": -1.0,
                "lookJoystickDeadzone": 9.0,
                "movementStickSensitivity": 10.0,
                "lookStickSensitivity": 0.01,
                "joystickOpacity": 0.0,
                "movementZoneSplit": 2.0,
                "buttonLookThroughDragThreshold": 999,
                "outerRingSprintThreshold": 0.0
            }
            """.trimIndent(),
        )

        assertEquals(10.0f, config.lookSensitivityX, 0.001f)
        assertEquals(0.1f, config.lookSensitivityY, 0.001f)
        assertEquals(0.95f, config.lookSmoothing, 0.001f)
        assertEquals(0.0f, config.lookDeadzone, 0.001f)
        assertEquals(3.0f, config.movementJoystickSize, 0.001f)
        assertEquals(0.5f, config.lookJoystickSize, 0.001f)
        assertEquals(0.0f, config.movementJoystickDeadzone, 0.001f)
        assertEquals(0.75f, config.lookJoystickDeadzone, 0.001f)
        assertEquals(5.0f, config.movementStickSensitivity, 0.001f)
        assertEquals(0.1f, config.lookStickSensitivityX, 0.001f)
        assertEquals(0.1f, config.lookStickSensitivityY, 0.001f)
        val changed = ShooterModeConfig.fromJson(config.copy(lookStickSensitivityY = 2.2f).toJson())
        assertEquals(0.1f, changed.lookStickSensitivityX, 0.001f)
        assertEquals(2.2f, changed.lookStickSensitivityY, 0.001f)
        assertEquals(0.01f, config.joystickOpacity, 0.001f)
        assertEquals(0.90f, config.movementZoneSplit, 0.001f)
        assertEquals(64, config.buttonLookThroughDragThreshold)
        assertEquals(0.5f, config.outerRingSprintThreshold, 0.001f)
    }

    @Test
    fun `sprint binding accepts keyboard and sprint gamepad bindings`() {
        val keyboardConfig = ShooterModeConfig.fromJson("""{"sprintBinding":"${Binding.KEY_R.name}"}""")
        val gamepadConfig = ShooterModeConfig.fromJson("""{"sprintBinding":"${Binding.GAMEPAD_BUTTON_A.name}"}""")

        assertEquals(Binding.KEY_R.name, keyboardConfig.sprintBinding)
        assertEquals(Binding.GAMEPAD_BUTTON_A.name, gamepadConfig.sprintBinding)
    }

    @Test
    fun `sprint binding rejects non sprint gamepad bindings`() {
        val config = ShooterModeConfig.fromJson("""{"sprintBinding":"${Binding.GAMEPAD_LEFT_THUMB_UP.name}"}""")

        assertEquals(ShooterModeConfig.SPRINT_BINDING_SHIFT, config.sprintBinding)
    }

    @Test
    fun landscapeCornerAndDoubleTapSurviveRoundTrip() {
        val original = ShooterModeConfig(
            leftTapBinding = "KEY_SPACE",
            leftDoubleTapBinding = "KEY_NUM_LOCK",
            rightTapBinding = "NONE",
            rightDoubleTapBinding = "KEY_R",
            landscapeCornerRadius = 0.35f,
        )
        val restored = ShooterModeConfig.fromJson(original.toJson())
        assertEquals("KEY_SPACE", restored.leftTapBinding)
        assertEquals("KEY_NUM_LOCK", restored.leftDoubleTapBinding)
        assertEquals("NONE", restored.rightTapBinding)
        assertEquals("KEY_R", restored.rightDoubleTapBinding)
        assertEquals(0.35f, restored.landscapeCornerRadius, 0.0001f)
        assertEquals(0.5f, ShooterModeConfig.fromJson("{}").landscapeCornerRadius, 0.0001f)
    }

    @Test
    fun landscapeJoystickRectsAndSidesSurviveRoundTrip() {
        val original = ShooterModeConfig(
            landscapeLeftJoystickRect = LandscapeJoystickRect(0.0f, 0.4f, 0.3f, 1.0f),
            landscapeRightJoystickRect = LandscapeJoystickRect(0.7f, 0.45f, 1.0f, 1.0f),
            landscapeJoystickSides = ShooterModeConfig.JOYSTICK_SIDES_LEFT,
        )
        val restored = ShooterModeConfig.fromJson(original.toJson())
        assertEquals(0.0f, restored.landscapeLeftJoystickRect!!.left, 0.0001f)
        assertEquals(0.4f, restored.landscapeLeftJoystickRect!!.top, 0.0001f)
        assertEquals(0.3f, restored.landscapeLeftJoystickRect!!.right, 0.0001f)
        assertEquals(1.0f, restored.landscapeLeftJoystickRect!!.bottom, 0.0001f)
        assertEquals(0.7f, restored.landscapeRightJoystickRect!!.left, 0.0001f)
        assertEquals(ShooterModeConfig.JOYSTICK_SIDES_LEFT, restored.landscapeJoystickSides)
    }

    @Test
    fun missingJoystickRectsStayNullForRadiusMigration() {
        val restored = ShooterModeConfig.fromJson("""{"landscapeCornerRadius":0.35}""")
        assertEquals(null, restored.landscapeLeftJoystickRect)
        assertEquals(null, restored.landscapeRightJoystickRect)
        assertEquals(ShooterModeConfig.JOYSTICK_SIDES_BOTH, restored.landscapeJoystickSides)
        assertEquals(0.35f, restored.landscapeCornerRadius, 0.0001f)
    }
}
