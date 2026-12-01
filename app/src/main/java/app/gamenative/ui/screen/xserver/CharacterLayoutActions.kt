package app.gamenative.ui.screen.xserver

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import app.gamenative.actionbar.WowCharacter
import com.winlator.inputcontrols.ControlsProfile

@Composable
internal fun CharacterLayoutActions(account: Int, character: WowCharacter?, profiles: List<ControlsProfile>,
                                   bindings: CharacterLayoutBindings, revision: Int, onChanged: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("布局绑定", color = Color.White) }
    if (!open) return
    AlertDialog(onDismissRequest = { open = false }, title = { Text("布局绑定") }, text = {
        Column {
            Text("账号 $account 默认布局")
            BoundLayoutPicker(profiles, remember(account, revision) { bindings.get(account, null) }, "使用手动布局") {
                bindings.set(account, null, it)
                onChanged()
            }
            if (character == null) Text("进入角色后，可设置这个角色的专属布局。")
            else {
                Text("${character.name} · ${character.realm}")
                BoundLayoutPicker(profiles, remember(account, character, revision) { bindings.get(account, character) }, "跟随账号默认布局") {
                    bindings.set(account, character, it)
                    onChanged()
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { open = false }) { Text("完成") } })
}

@Composable
private fun BoundLayoutPicker(profiles: List<ControlsProfile>, selected: Int?, fallback: String, choose: (Int?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selectedProfile = profiles.find { it.id == selected }
    Box {
        TextButton(onClick = { expanded = true }) { Text(selectedProfile?.name ?: fallback) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(if (selectedProfile == null) "✓  $fallback" else fallback) },
                onClick = { expanded = false; choose(null) })
            profiles.forEach { p ->
                DropdownMenuItem(text = { Text(if (p.id == selected) "✓  ${p.name}" else p.name) },
                    onClick = { expanded = false; choose(p.id) })
            }
        }
    }
}
