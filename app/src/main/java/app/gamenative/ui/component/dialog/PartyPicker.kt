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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.winlator.inputcontrols.RadialMenu

/** Binds one cell to the player (1) or party1..party4 (2..5); the cell then shows the live name and class colour. */
@Composable
internal fun PartyPicker(current: Int, onSelect: (Int) -> Unit, onClose: () -> Unit) {
    var number by remember(current) { mutableIntStateOf(current.coerceIn(1, RadialMenu.MAX_PARTY_INDEX)) }
    AlertDialog(onDismissRequest = onClose, title = { Text("绑定队友") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth()) {
                for (n in 1..RadialMenu.MAX_PARTY_INDEX) {
                    FilterChip(selected = number == n, onClick = { number = n }, modifier = Modifier.weight(1f).padding(end = 4.dp),
                        label = { Text(RadialMenu.partyLabel(n), maxLines = 1) })
                }
            }
            Text("格子显示该队友的姓名，整格按职业着色并按当前血量百分比填充；松开时按游戏里你自己的「选择自己 / 选择队友 N」按键，" +
                "与姓名字符和服务器无关。队友不在队伍中时不会切换目标。首次使用请保存布局并在游戏中输入 /reload。",
                style = MaterialTheme.typography.bodySmall)
            if (current != 0) TextButton(onClick = { onSelect(0) }) { Text("取消队友绑定") }
        }
    }, confirmButton = { TextButton(onClick = { onSelect(number) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消") } })
}
