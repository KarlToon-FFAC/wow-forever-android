package app.gamenative.ui.component.dialog

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import app.gamenative.R
import app.gamenative.data.QuadrantMouseHold
import app.gamenative.data.QuadrantDrag
import app.gamenative.data.ShooterModeConfig
import app.gamenative.data.ShooterQuadrant
import app.gamenative.ui.theme.settingsTileColorsAlt
import com.alorma.compose.settings.ui.SettingsSwitch

@Composable
internal fun QuadrantSettings(config: ShooterModeConfig, onChange: (ShooterModeConfig) -> Unit) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val quadrant = config.quadrants[index]
    fun update(next: ShooterQuadrant) {
        onChange(config.copy(quadrants = config.quadrants.mapIndexed { i, item -> if (i == index) next else item }))
    }
    GestureBlock {
        SettingsSwitch(colors = settingsTileColorsAlt(), title = { Text(stringResource(R.string.quadrant_guides)) },
            state = config.quadrantGuides, onCheckedChange = { onChange(config.copy(quadrantGuides = it)) })
    }
    SettingsDropdownBlock(title = stringResource(R.string.quadrant_choose), subtitle = stringResource(R.string.quadrant_help),
        value = index, values = (0..3).toList(),
        labels = listOf(R.string.quadrant_i, R.string.quadrant_ii, R.string.quadrant_iii, R.string.quadrant_iv).map { stringResource(it) },
        onValueChange = { index = it })
    val quick = SettingsActionCategory(stringResource(R.string.zone_tap_shortcuts), listOf(
        "NONE" to stringResource(R.string.zone_tap_disabled),
        "MOUSE_LEFT_BUTTON" to stringResource(R.string.gesture_action_left_click),
        "MOUSE_RIGHT_BUTTON" to stringResource(R.string.gesture_action_right_click),
        "MOUSE_MIDDLE_BUTTON" to stringResource(R.string.gesture_action_middle_click),
        "KEY_SPACE" to stringResource(R.string.zone_tap_jump),
        "KEY_NUM_LOCK" to stringResource(R.string.zone_tap_run),
    ))
    BindingActionPicker(stringResource(R.string.quadrant_tap), quadrant.tap, true, true,
        ShooterModeConfig.SPRINT_BINDINGS.toSet(), quick) { update(quadrant.copy(tap = it)) }
    val dragLabels = QuadrantDrag.values().map {
        stringResource(when (it) {
            QuadrantDrag.POINTER -> R.string.quadrant_pointer
            QuadrantDrag.LEFT_DRAG -> R.string.gesture_pan_left_click_drag
            QuadrantDrag.RIGHT_DRAG -> R.string.gesture_pan_right_click_drag
            QuadrantDrag.MOVEMENT_STICK -> R.string.left_stick
            QuadrantDrag.RIGHT_STICK -> R.string.right_stick
            QuadrantDrag.HOLD_KEY -> R.string.quadrant_hold
            QuadrantDrag.NONE -> R.string.zone_tap_disabled
        })
    }
    SettingsDropdownBlock(stringResource(R.string.quadrant_drag), stringResource(R.string.quadrant_drag_help),
        quadrant.drag, QuadrantDrag.values().toList(), dragLabels, { update(quadrant.copy(drag = it)) })
    if (quadrant.drag == QuadrantDrag.POINTER) {
        SettingsDropdownBlock(stringResource(R.string.quadrant_mouse_hold), stringResource(R.string.quadrant_mouse_hold_help),
            quadrant.mouseHold, QuadrantMouseHold.entries.toList(),
            listOf(R.string.zone_tap_disabled, R.string.gesture_action_left_click, R.string.gesture_action_right_click).map { stringResource(it) },
            { update(quadrant.copy(mouseHold = it)) })
    }
    if (quadrant.drag == QuadrantDrag.HOLD_KEY) {
        BindingActionPicker(stringResource(R.string.quadrant_hold), quadrant.held, true, true,
            ShooterModeConfig.SPRINT_BINDINGS.toSet(), quick) { update(quadrant.copy(held = it)) }
    }
}
