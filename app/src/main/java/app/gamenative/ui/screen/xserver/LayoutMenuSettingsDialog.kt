package app.gamenative.ui.screen.xserver

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.gamenative.R
import com.winlator.inputcontrols.ControlElement
import kotlin.math.roundToInt

@Composable
internal fun LayoutMenuSettingsDialog(
    menu: ControlElement,
    onDismiss: () -> Unit,
    onSave: (String, Int, Int, Float) -> Unit,
) {
    var name by remember(menu) { mutableStateOf(menu.text.orEmpty()) }
    var width by remember(menu) { mutableIntStateOf(menu.menuWidthPercent) }
    var height by remember(menu) { mutableIntStateOf(menu.menuHeightPercent) }
    var scale by remember(menu) { mutableIntStateOf((menu.scale * 100).roundToInt()) }
    val defaultName = stringResource(R.string.layout_menu)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(defaultName) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.canvas_menu_name)) })
            MenuSizeSlider(R.string.canvas_menu_width, width, 30..100) { width = it }
            MenuSizeSlider(R.string.canvas_menu_height, height, 30..100) { height = it }
            MenuSizeSlider(R.string.canvas_opener_size, scale, 50..300) { scale = it }
        }
    }, confirmButton = {
        TextButton(onClick = { onSave(name.trim().ifEmpty { defaultName }, width, height, scale / 100f) }) { Text(stringResource(android.R.string.ok)) }
    }, dismissButton = {
        TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
    })
}

@Composable
private fun MenuSizeSlider(label: Int, value: Int, range: IntRange, change: (Int) -> Unit) {
    Text("${stringResource(label)}  ${value}%")
    Slider(value.toFloat(), { change((it / 5).roundToInt() * 5) },
        valueRange = range.first.toFloat()..range.last.toFloat(), steps = (range.last - range.first) / 5 - 1)
}
