package app.gamenative.ui.screen.xserver

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.gamenative.R
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.ControlLayer
import com.winlator.widget.InputControlsView
import kotlin.math.roundToInt

@Composable
internal fun BatchButtonAppearanceDialog(view: InputControlsView, onClose: () -> Unit) {
    val buttons = remember(view) { view.selectedButtons }
    val first = buttons.firstOrNull() ?: return
    var size by remember { mutableFloatStateOf(first.scale.coerceIn(.1f, 5f)) }
    var opacity by remember { mutableFloatStateOf(first.getEffectiveButtonOpacity(view.overlayOpacity)) }
    var inherit by remember { mutableStateOf(first.buttonOpacity < 0f) }
    var shape by remember { mutableStateOf(first.shape) }
    var editSize by remember { mutableStateOf(false) }
    var editOpacity by remember { mutableStateOf(false) }
    var editShape by remember { mutableStateOf(false) }
    val eligible = buttons.filter { it.supportsTriggerTiming() }
    var editTiming by remember { mutableStateOf(false) }
    var onRelease by remember { mutableStateOf(eligible.map { it.isActivateOnRelease }.distinct().singleOrNull()) }
    var menu by remember { mutableStateOf(false) }
    val repeatable = buttons.filter { it.type == ControlElement.Type.BUTTON }
    var editAutoRepeat by remember { mutableStateOf(false) }
    var autoRepeat by remember { mutableStateOf(repeatable.map { it.isAutoRepeatEnabled }.distinct().singleOrNull() ?: true) }
    var autoRepeatLockMode by remember { mutableStateOf(repeatable.map { it.autoRepeatLockMode }.distinct().singleOrNull()) }
    var autoRepeatSeconds by remember {
        mutableFloatStateOf((repeatable.firstOrNull()?.autoRepeatIntervalMs ?: ControlElement.DEFAULT_AUTO_REPEAT_INTERVAL_MS) / 1000f)
    }
    val layerEligible = remember(buttons) { buttons.filter { it.type != ControlElement.Type.MODE_SHIFT } }
    var editLayers by remember { mutableStateOf(false) }
    var selectedLayers by remember {
        mutableStateOf<Set<ControlLayer>>(layerEligible.map { it.controlLayers }.distinct().singleOrNull() ?: emptySet())
    }

    AlertDialog(onDismissRequest = onClose,
        title = { Text(stringResource(R.string.batch_edit_count, buttons.size)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.batch_choose_properties))
                if (layerEligible.isNotEmpty()) {
                    BatchOption(stringResource(R.string.batch_control_layer, layerEligible.size), editLayers) { editLayers = it }
                    if (editLayers) {
                        app.gamenative.ui.component.dialog.ControlLayerMultiPicker(
                            selectedLayers = selectedLayers,
                            onLayersChanged = { selectedLayers = it },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            showTitle = false,
                        )
                    }
                }
                if (eligible.isNotEmpty()) {
                    BatchOption(stringResource(R.string.batch_trigger_timing, eligible.size), editTiming) { editTiming = it }
                    if (editTiming) app.gamenative.ui.component.dialog.TriggerTimingPicker(onRelease) { onRelease = it }
                }
                if (repeatable.isNotEmpty()) {
                    BatchOption(stringResource(R.string.batch_auto_repeat, repeatable.size), editAutoRepeat) { editAutoRepeat = it }
                    if (editAutoRepeat) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = autoRepeat, onCheckedChange = { autoRepeat = it })
                            TextButton(onClick = { autoRepeat = !autoRepeat }) { Text(stringResource(R.string.batch_auto_repeat_enable)) }
                        }
                        if (autoRepeat) {
                            app.gamenative.ui.component.dialog.AutoRepeatLockModePicker(autoRepeatLockMode) { autoRepeatLockMode = it }
                            if (autoRepeatLockMode == ControlElement.AutoRepeatLockMode.REPEAT) {
                                Text(stringResource(R.string.batch_auto_repeat_interval, autoRepeatSeconds))
                                Slider(value = autoRepeatSeconds, onValueChange = {
                                    autoRepeatSeconds = app.gamenative.ui.component.dialog.autoRepeatSecondsStep(it)
                                }, valueRange = app.gamenative.ui.component.dialog.AutoRepeatSecondsRange,
                                    steps = app.gamenative.ui.component.dialog.AutoRepeatSecondsSteps)
                            }
                        }
                    }
                }
                BatchOption(stringResource(R.string.batch_size_value, size), editSize) { editSize = it }
                if (editSize) Slider(value = size, onValueChange = { size = (it * 10).roundToInt() / 10f }, valueRange = .1f..5f, steps = 48)
                BatchOption(stringResource(R.string.button_opacity), editOpacity) { editOpacity = it }
                if (editOpacity) {
                    BatchOption(stringResource(R.string.batch_inherit_opacity), inherit) { inherit = it }
                    if (!inherit) {
                        Text("${(opacity * 100).roundToInt()}%")
                        Slider(value = opacity, onValueChange = { opacity = (it * 100).roundToInt() / 100f })
                    }
                }
                BatchOption(stringResource(R.string.shape), editShape) { editShape = it }
                if (editShape) {
                    androidx.compose.foundation.layout.Box {
                        TextButton(onClick = { menu = true }) { Text(stringResource(shape.label())) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            ControlElement.Shape.values().forEach {
                                DropdownMenuItem(text = { Text(stringResource(it.label())) }, onClick = { shape = it; menu = false })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = (editLayers || editSize || editOpacity || editShape || editTiming || editAutoRepeat)
                    && (!editLayers || selectedLayers.isNotEmpty())
                    && (!editTiming || onRelease != null)
                    && (!editAutoRepeat || !autoRepeat || autoRepeatLockMode != null), onClick = {
                view.applyButtonProperties(size.takeIf { editSize }, when {
                    !editOpacity -> null
                    inherit -> ControlElement.INHERIT_BUTTON_OPACITY
                    else -> opacity
                }, shape.takeIf { editShape }, onRelease.takeIf { editTiming },
                    autoRepeat.takeIf { editAutoRepeat },
                    (autoRepeatSeconds * 1000f).roundToInt().takeIf {
                        editAutoRepeat && autoRepeat && autoRepeatLockMode == ControlElement.AutoRepeatLockMode.REPEAT
                    },
                    autoRepeatLockMode.takeIf { editAutoRepeat && autoRepeat },
                    selectedLayers.takeIf { editLayers })
                onClose()
            }) { Text(stringResource(R.string.batch_apply)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun BatchOption(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        TextButton(onClick = { onChange(!checked) }) { Text(label) }
    }
}

private fun ControlElement.Shape.label(): Int = when (this) {
    ControlElement.Shape.CIRCLE -> R.string.batch_shape_circle
    ControlElement.Shape.RECT -> R.string.batch_shape_rect
    ControlElement.Shape.ROUND_RECT -> R.string.batch_shape_round_rect
    ControlElement.Shape.SQUARE -> R.string.batch_shape_square
}
