package app.gamenative.ui.component.dialog

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import app.gamenative.actionbar.ActionBarSlot
import app.gamenative.R
import app.gamenative.ui.component.settings.SettingsListDropdown

@Composable
internal fun TriggerTimingPicker(onRelease: Boolean?, select: (Boolean) -> Unit) {
    SettingsListDropdown(
        title = { Text(stringResource(R.string.button_trigger_timing)) },
        value = when (onRelease) { false -> 0; true -> 1; null -> -1 },
        items = listOf(stringResource(R.string.button_on_press),
            stringResource(R.string.button_on_release)),
        fallbackDisplay = stringResource(R.string.button_trigger_mixed),
        onItemSelected = { select(it == 1) },
    )
}

@Composable
internal fun ActionBarPicker(current: Int, onSelect: (Int) -> Unit, onClose: () -> Unit) {
    var bar by remember(current) { mutableIntStateOf(if (current > 0) (current-1)/12+1 else 1) }
    var cell by remember(current) { mutableIntStateOf(if (current > 0) (current-1)%12+1 else 1) }
    AlertDialog(onDismissRequest = onClose, title = { Text("绑定游戏动作条") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (row in 0..3) Row(Modifier.fillMaxWidth()) {
                for (col in 1..2) {
                    val number = row*2+col
                    FilterChip(selected = bar == number, onClick = { bar = number }, label = { Text("动作条 $number") },
                        modifier = Modifier.weight(1f).padding(end = 4.dp))
                }
            }
            FilterChip(selected = bar == ActionBarSlot.STANCE_BAR, onClick = {
                bar = ActionBarSlot.STANCE_BAR; cell = minOf(cell, ActionBarSlot.size(bar))
            }, label = { Text(ActionBarSlot.barName(ActionBarSlot.STANCE_BAR)) })
            Text("格子", style = MaterialTheme.typography.titleSmall)
            for (row in 0..2) Row(Modifier.fillMaxWidth()) {
                for (col in 1..4) {
                    val number = row*4+col
                    if (number > ActionBarSlot.size(bar)) continue
                    FilterChip(selected = cell == number, onClick = { cell = number }, label = { Text("$number") },
                        modifier = Modifier.weight(1f).padding(end = 4.dp))
                }
            }
            Text("首次绑定新格子后，保存布局并在游戏中输入 /reload。之后更换格内技能会自动同步。", style = MaterialTheme.typography.bodySmall)
            if (current != 0) TextButton(onClick = { onSelect(0) }) { Text("恢复手动按键") }
        }
    }, confirmButton = { TextButton(onClick = { onSelect((bar-1)*12+cell) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } })
}
