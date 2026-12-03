package app.gamenative.ui.component.dialog

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.R
import app.gamenative.data.GyroSettings
import app.gamenative.ui.theme.PluviaBackground
import app.gamenative.ui.theme.settingsTileColorsAlt
import com.alorma.compose.settings.ui.SettingsSwitch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GyroSettingsDialog(
    gyroSettings: GyroSettings,
    tiltAvailable: Boolean,
    hasGyroControlAssigned: (Int) -> Boolean,
    onDismiss: () -> Unit,
    onSave: (GyroSettings) -> Unit,
    onAssignControl: (GyroSettings) -> Unit,
    /** Starts a still-pose capture; null hides the button (no gyro view). Returns false if it could not start. */
    calibrate: (((ok: Boolean, moved: Boolean, neutralUp: FloatArray?, bias: FloatArray?) -> Unit) -> Boolean)? = null,
    /** Persists calibration immediately so it survives closing without saving the other edits. */
    onCalibrationChanged: (GyroSettings) -> Unit = {},
) {
    // Calibration is saved on its own, so it must not discard the other unsaved edits.
    var config by remember(gyroSettings.clearCalibration()) { mutableStateOf(gyroSettings) }
    var calibrating by remember { mutableStateOf(false) }
    var calibrationError by remember { mutableStateOf<Int?>(null) }
    val target = config.lastTarget
    val stickOutput = target != GyroSettings.MODE_MOUSE
    val tiltActive = stickOutput && config.tiltSteeringEnabled && tiltAvailable
    val rightStick = target == GyroSettings.MODE_RIGHT_STICK
    val screenRoll = rightStick && config.screenRollSteering && tiltActive
    val maximumTiltDeadzone = minOf(
        GyroSettings.MAX_TILT_DEADZONE_DEGREES,
        config.tiltFullScaleDegrees - GyroSettings.MIN_TILT_ACTIVE_RANGE_DEGREES,
    )
    val needsGyroControl = config.activationMode != GyroSettings.ACTIVATION_ALWAYS &&
        !hasGyroControlAssigned(config.activationMode)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = PluviaBackground,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.gyro_settings_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close))
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                config = config.copyCalibrationTo(
                                    GyroSettings(
                                        mode = config.mode,
                                        lastTarget = config.lastTarget,
                                    ),
                                )
                            },
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.reset_gyro_settings),
                            )
                        }
                        IconButton(onClick = { onSave(config.normalized()) }) {
                            Icon(Icons.Default.Check, contentDescription = stringResource(R.string.save))
                        }
                    },
                )
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp),
            ) {
                SettingsDialogSectionHeader(stringResource(R.string.gyro_section_output))
                SettingsDropdownBlock(
                    title = stringResource(R.string.gyro_output),
                    subtitle = stringResource(R.string.gyro_output_subtitle),
                    value = target,
                    values = listOf(
                        GyroSettings.MODE_LEFT_STICK,
                        GyroSettings.MODE_RIGHT_STICK,
                        GyroSettings.MODE_MOUSE,
                    ),
                    labels = listOf(
                        stringResource(R.string.left_stick),
                        stringResource(R.string.right_stick),
                        stringResource(R.string.mouse),
                    ),
                    onValueChange = { nextTarget ->
                        config = config.copy(
                            lastTarget = nextTarget,
                            mode = if (config.mode == GyroSettings.MODE_DISABLED) {
                                GyroSettings.MODE_DISABLED
                            } else {
                                nextTarget
                            },
                        )
                    },
                )

                if (stickOutput) {
                    GestureBlock {
                        if (tiltAvailable) {
                            if (rightStick) {
                                val style = if (!config.tiltSteeringEnabled) 0 else if (config.screenRollSteering) 2 else 1
                                SettingsDropdownBlock(
                                    title = stringResource(R.string.gyro_motion_style),
                                    subtitle = stringResource(R.string.gyro_screen_roll_help),
                                    value = style,
                                    compact = true,
                                    values = listOf(0, 1, 2),
                                    labels = listOf(stringResource(R.string.gyro_rate_aim), stringResource(R.string.gyro_tilt_steering), stringResource(R.string.gyro_screen_roll)),
                                    onValueChange = { config = config.copy(tiltSteeringEnabled = it != 0, screenRollSteering = it == 2) },
                                )
                            } else {
                                SettingsSwitch(
                                    colors = settingsTileColorsAlt(),
                                    title = { Text(stringResource(R.string.gyro_tilt_steering)) },
                                    subtitle = { Text(stringResource(R.string.gyro_tilt_steering_subtitle)) },
                                    state = config.tiltSteeringEnabled,
                                    onCheckedChange = { config = config.copy(tiltSteeringEnabled = it) },
                                )
                            }
                        } else {
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Text(
                                    text = stringResource(R.string.gyro_tilt_steering),
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = stringResource(R.string.gyro_tilt_unavailable),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }

                SettingsDialogSectionHeader(stringResource(R.string.gyro_section_calibration))
                GestureBlock {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(
                            text = stringResource(R.string.gyro_calibrate_help),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val status = when {
                            calibrating -> stringResource(R.string.gyro_calibrating)
                            calibrationError != null -> stringResource(calibrationError!!)
                            config.isCalibrated -> stringResource(
                                R.string.gyro_calibration_saved,
                                if (config.neutralCalibrated) {
                                    Math.toDegrees(kotlin.math.acos(config.neutralUpZ.coerceIn(-1f, 1f).toDouble())).toFloat()
                                } else 0f,
                                Math.toDegrees(
                                    kotlin.math.sqrt(
                                        (config.gyroBiasX * config.gyroBiasX + config.gyroBiasY * config.gyroBiasY +
                                            config.gyroBiasZ * config.gyroBiasZ).toDouble(),
                                    ),
                                ).toFloat(),
                            )
                            else -> stringResource(R.string.gyro_calibration_none)
                        }
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        Row {
                            TextButton(
                                enabled = calibrate != null && !calibrating,
                                onClick = {
                                    val start = calibrate ?: return@TextButton
                                    calibrationError = null
                                    calibrating = true
                                    val started = start { ok, moved, neutralUp, bias ->
                                        calibrating = false
                                        if (ok) {
                                            val next = config.withCalibration(neutralUp, bias)
                                            config = next
                                            onCalibrationChanged(next)
                                        } else {
                                            calibrationError = if (moved) {
                                                R.string.gyro_calibration_failed_motion
                                            } else {
                                                R.string.gyro_calibration_failed_sensor
                                            }
                                        }
                                    }
                                    if (!started) calibrating = false
                                },
                            ) {
                                Text(stringResource(R.string.gyro_calibrate))
                            }
                            TextButton(
                                enabled = config.isCalibrated && !calibrating,
                                onClick = {
                                    calibrationError = null
                                    val next = config.clearCalibration()
                                    config = next
                                    onCalibrationChanged(next)
                                },
                            ) {
                                Text(stringResource(R.string.gyro_calibration_reset))
                            }
                        }
                    }
                }

                SettingsDialogSectionHeader(stringResource(R.string.gyro_section_activation))
                SettingsDropdownBlock(
                    title = stringResource(R.string.gyro_activation),
                    subtitle = stringResource(R.string.gyro_activation_help),
                    value = config.activationMode,
                    values = listOf(
                        GyroSettings.ACTIVATION_ALWAYS,
                        GyroSettings.ACTIVATION_HOLD,
                        GyroSettings.ACTIVATION_TOGGLE,
                        GyroSettings.ACTIVATION_RATCHET,
                    ),
                    labels = listOf(
                        stringResource(R.string.gyro_activation_always),
                        stringResource(R.string.gyro_activation_hold),
                        stringResource(R.string.gyro_activation_toggle),
                        stringResource(R.string.gyro_activation_ratchet),
                    ),
                    onValueChange = { config = config.copy(activationMode = it) },
                )

                if (needsGyroControl) {
                    GestureBlock {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(
                                text = stringResource(R.string.gyro_control_not_assigned),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            TextButton(
                                onClick = { onAssignControl(config.normalized()) },
                                modifier = Modifier.padding(top = 2.dp),
                            ) {
                                Text(stringResource(R.string.gyro_assign_in_controls_editor))
                            }
                        }
                    }
                }

                SettingsDialogSectionHeader(stringResource(R.string.gyro_section_response))
                if (tiltActive) {
                    if (screenRoll) {
                        SettingsSliderBlock(
                            title = stringResource(R.string.gyro_sensitivity),
                            subtitle = stringResource(R.string.gyro_roll_sensitivity_help),
                            value = 30f / config.tiltFullScaleDegrees,
                            valueRange = .5f..3f,
                            steps = 24,
                            valueText = stringResource(R.string.gyro_percent_value, (3000f / config.tiltFullScaleDegrees).roundToInt()),
                            onValueChange = { gain ->
                                val angle = 30f / gain
                                config = config.copy(tiltFullScaleDegrees = angle, tiltDeadzoneDegrees = minOf(config.tiltDeadzoneDegrees, angle - 1f))
                            },
                        )
                    } else SettingsSliderBlock(
                        title = stringResource(R.string.gyro_tilt_full_scale),
                        subtitle = stringResource(R.string.gyro_tilt_full_scale_subtitle),
                        value = config.tiltFullScaleDegrees,
                        valueRange = GyroSettings.MIN_TILT_FULL_SCALE_DEGREES..
                            GyroSettings.MAX_TILT_FULL_SCALE_DEGREES,
                        steps = 49,
                        valueText = stringResource(
                            R.string.gyro_degrees_value,
                            config.tiltFullScaleDegrees.roundToInt(),
                        ),
                        onValueChange = { fullScale ->
                            config = config.copy(
                                tiltFullScaleDegrees = fullScale,
                                tiltDeadzoneDegrees = minOf(
                                    config.tiltDeadzoneDegrees,
                                    fullScale - GyroSettings.MIN_TILT_ACTIVE_RANGE_DEGREES,
                                ),
                            )
                        },
                    )
                    SettingsSliderBlock(
                        title = stringResource(if (screenRoll) R.string.gyro_roll_threshold else R.string.gyro_tilt_deadzone),
                        subtitle = stringResource(R.string.gyro_tilt_deadzone_subtitle),
                        value = config.tiltDeadzoneDegrees,
                        valueRange = 0f..maximumTiltDeadzone,
                        steps = maximumTiltDeadzone.roundToInt() - 1,
                        valueText = stringResource(
                            R.string.gyro_degrees_value,
                            config.tiltDeadzoneDegrees.roundToInt(),
                        ),
                        onValueChange = { config = config.copy(tiltDeadzoneDegrees = it) },
                    )
                } else {
                    SettingsSliderBlock(
                        title = stringResource(R.string.gyro_sensitivity),
                        subtitle = stringResource(R.string.gyro_sensitivity_subtitle),
                        value = config.sensitivity,
                        valueRange = GyroSettings.MIN_SENSITIVITY..GyroSettings.MAX_SENSITIVITY,
                        steps = 77,
                        valueText = stringResource(
                            R.string.gyro_percent_value,
                            (config.sensitivity * 100f).roundToInt(),
                        ),
                        onValueChange = { config = config.copy(sensitivity = it) },
                    )
                    SettingsSliderBlock(
                        title = stringResource(R.string.gyro_vertical_scale),
                        subtitle = stringResource(R.string.gyro_vertical_scale_subtitle),
                        value = config.verticalScale,
                        valueRange = GyroSettings.MIN_VERTICAL_SCALE..GyroSettings.MAX_VERTICAL_SCALE,
                        steps = 37,
                        valueText = stringResource(
                            R.string.gyro_percent_value,
                            (config.verticalScale * 100f).roundToInt(),
                        ),
                        onValueChange = { config = config.copy(verticalScale = it) },
                    )
                    SettingsSliderBlock(
                        title = stringResource(R.string.gyro_steadying),
                        subtitle = stringResource(R.string.gyro_steadying_subtitle),
                        value = config.steadyingDegreesPerSecond,
                        valueRange = 0f..GyroSettings.MAX_STEADYING_DPS,
                        steps = 19,
                        valueText = stringResource(
                            R.string.gyro_degrees_per_second_value,
                            config.steadyingDegreesPerSecond,
                        ),
                        onValueChange = { config = config.copy(steadyingDegreesPerSecond = it) },
                    )
                }

                SettingsSliderBlock(
                    title = stringResource(R.string.gyro_smoothing),
                    subtitle = stringResource(R.string.gyro_smoothing_subtitle),
                    value = config.smoothingMilliseconds,
                    valueRange = 0f..GyroSettings.MAX_SMOOTHING_MS,
                    steps = 19,
                    valueText = stringResource(
                        R.string.gyro_milliseconds_value,
                        config.smoothingMilliseconds.roundToInt(),
                    ),
                    onValueChange = { config = config.copy(smoothingMilliseconds = it) },
                )

                if (stickOutput) {
                    SettingsSliderBlock(
                        title = stringResource(R.string.gyro_stick_anti_deadzone),
                        subtitle = stringResource(R.string.gyro_stick_anti_deadzone_subtitle),
                        value = config.stickAntiDeadzone,
                        valueRange = 0f..GyroSettings.MAX_STICK_ANTI_DEADZONE,
                        steps = 9,
                        valueText = stringResource(
                            R.string.gyro_percent_value,
                            (config.stickAntiDeadzone * 100f).roundToInt(),
                        ),
                        onValueChange = { config = config.copy(stickAntiDeadzone = it) },
                    )
                }

                GestureBlock {
                    SettingsSwitch(
                        colors = settingsTileColorsAlt(),
                        title = { Text(stringResource(R.string.gyro_invert_horizontal)) },
                        state = config.invertX,
                        onCheckedChange = { config = config.copy(invertX = it) },
                    )
                    if (!tiltActive) {
                        SettingsSwitch(
                            colors = settingsTileColorsAlt(),
                            title = { Text(stringResource(R.string.gyro_invert_vertical)) },
                            state = config.invertY,
                            onCheckedChange = { config = config.copy(invertY = it) },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}
