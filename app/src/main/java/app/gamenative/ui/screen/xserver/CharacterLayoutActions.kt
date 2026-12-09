package app.gamenative.ui.screen.xserver

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.gamenative.actionbar.ActionBarSync
import app.gamenative.actionbar.WowCharacter
import app.gamenative.ui.screen.wow.ConfigProfileStore
import app.gamenative.ui.screen.wow.GamePath
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.winlator.inputcontrols.ControlsProfile

@Composable
internal fun CharacterLayoutActions(account: Int, live: WowCharacter?, manual: WowCharacter?, onManual: (WowCharacter?) -> Unit,
                                   profiles: List<ControlsProfile>,
                                   bindings: CharacterLayoutBindings, revision: Int, onChanged: () -> Unit,
                                   currentOrientation: LayoutOrientation) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("布局绑定", color = Color.White) }
    if (!open) return
    val context = LocalContext.current
    val status by ActionBarSync.characterState.collectAsState()
    val character = live ?: manual
    val savedRoles by produceState<List<WowCharacter>?>(null, live, context) {
        if (live == null) value = withContext(Dispatchers.IO) {
            val wtf = ConfigProfileStore.liveWtf(File(GamePath.load(context)))
            localWowCharacters(File(wtf, "Account"))
        }
    }
    var choosingRole by remember { mutableStateOf(false) }
    var orientation by remember(currentOrientation) { mutableStateOf(currentOrientation) }
    AlertDialog(onDismissRequest = { open = false }, title = { Text("布局绑定") }, text = {
        Column {
            Text("当前编辑的屏幕方向")
            Row {
                FilterChip(selected = orientation == LayoutOrientation.PORTRAIT, onClick = { orientation = LayoutOrientation.PORTRAIT },
                    label = { Text("竖屏") })
                FilterChip(selected = orientation == LayoutOrientation.LANDSCAPE, onClick = { orientation = LayoutOrientation.LANDSCAPE },
                    label = { Text("横屏") })
            }
            Text(if (orientation == LayoutOrientation.PORTRAIT) "竖屏 · 账号 $account 默认布局" else "横屏 · 账号 $account 默认布局")
            BoundLayoutPicker(profiles, remember(account, revision, orientation) { bindings.get(account, null, orientation) }, "使用手动布局") {
                bindings.set(account, null, it, orientation)
                onChanged()
            }
            Text(if (orientation == LayoutOrientation.PORTRAIT) "竖屏 · 角色专属布局" else "横屏 · 角色专属布局")
            if (live == null) {
                Text("识别状态：${status.message}")
                Box {
                    TextButton(onClick = { choosingRole = true }, enabled = !savedRoles.isNullOrEmpty()) {
                        Text(when {
                            savedRoles == null -> "正在读取本机角色…"
                            savedRoles.isNullOrEmpty() -> "本机还没有已保存的角色"
                            else -> "选择本机角色"
                        })
                    }
                    DropdownMenu(expanded = choosingRole, onDismissRequest = { choosingRole = false }) {
                        DropdownMenuItem(text = { Text("等待自动识别") }, onClick = { choosingRole = false; onManual(null) })
                        savedRoles.orEmpty().forEach { role ->
                            DropdownMenuItem(text = { Text("${role.name} · ${role.realm}") },
                                onClick = { choosingRole = false; onManual(role) })
                        }
                    }
                }
            }
            if (character != null) {
                Text(listOf(character.name, character.realm).filter { it.isNotEmpty() }.joinToString(" · "))
                if (live == null) Text("本次手动选中") else if (live.realm.isEmpty()) Text("已自动识别 · 游戏未提供服务器名")
                BoundLayoutPicker(profiles, remember(account, character, revision, orientation) { bindings.get(account, character, orientation) }, "跟随账号默认布局") {
                    bindings.set(account, character, it, orientation)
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
