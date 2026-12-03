package app.gamenative.ui.component.dialog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import app.gamenative.actionbar.ActionBarSlot
import app.gamenative.actionbar.EnemyPalette
import app.gamenative.R
import app.gamenative.ui.component.settings.SettingsListDropdown
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.RadialMenu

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
internal fun AutoRepeatLockModePicker(
    mode: ControlElement.AutoRepeatLockMode?,
    onChange: (ControlElement.AutoRepeatLockMode) -> Unit,
) {
    SettingsListDropdown(
        title = { Text(stringResource(R.string.button_auto_repeat_mode)) },
        value = when (mode) {
            ControlElement.AutoRepeatLockMode.REPEAT -> 0
            ControlElement.AutoRepeatLockMode.HOLD -> 1
            null -> -1
        },
        items = listOf(
            stringResource(R.string.button_auto_repeat_mode_repeat),
            stringResource(R.string.button_auto_repeat_mode_hold),
        ),
        fallbackDisplay = stringResource(R.string.button_auto_repeat_mode_mixed),
        onItemSelected = {
            onChange(if (it == 1) ControlElement.AutoRepeatLockMode.HOLD else ControlElement.AutoRepeatLockMode.REPEAT)
        },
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

@Composable
private fun EnemyChip(number: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, modifier = modifier, label = { Text("#$number") }, leadingIcon = {
        Box(Modifier.size(14.dp).background(Color(EnemyPalette.color(number)), CircleShape))
    })
}

/** Enemy numbers match the coloured badges the addon draws on nameplate1..12. */
@Composable
internal fun EnemyPicker(current: Int, onSelect: (Int) -> Unit, onClose: () -> Unit) {
    var number by remember(current) { mutableIntStateOf(current.coerceIn(1, RadialMenu.MAX_ENEMY_INDEX)) }
    AlertDialog(onDismissRequest = onClose, title = { Text("绑定敌方姓名版") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (row in 0..2) Row(Modifier.fillMaxWidth()) {
                for (col in 1..4) {
                    val n = row * 4 + col
                    EnemyChip(n, number == n, Modifier.weight(1f).padding(end = 4.dp)) { number = n }
                }
            }
            Text("松开此格时选中游戏里带同号同色徽章的敌人；敌人不存在、已死亡或画面过期时不会切换当前目标。" +
                "首次使用请保存布局并在游戏中输入 /reload。", style = MaterialTheme.typography.bodySmall)
            if (current != 0) TextButton(onClick = { onSelect(0) }) { Text("取消敌方绑定") }
        }
    }, confirmButton = { TextButton(onClick = { onSelect(number) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } })
}

@Composable
internal fun EnemyRangePicker(current: Int, onClose: () -> Unit, apply: (Int) -> Unit) {
    var count by remember { mutableIntStateOf(current.coerceIn(1, RadialMenu.MAX_ENEMY_INDEX)) }
    AlertDialog(onDismissRequest = onClose, title = { Text("敌方姓名版 1…N") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("按顺时针从正上方依次放入敌方 #1…#N，游戏内徽章边缘的小圆点指向对应扇区。", style = MaterialTheme.typography.bodySmall)
            for (row in 0..2) Row(Modifier.fillMaxWidth()) {
                for (col in 1..4) {
                    val n = row * 4 + col
                    EnemyChip(n, count == n, Modifier.weight(1f).padding(end = 4.dp)) { count = n }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { apply(count) }) { Text(stringResource(R.string.batch_apply)) } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } })
}
