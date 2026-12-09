package app.gamenative.ui.screen.xserver

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.actionbar.ActionBarSync
import app.gamenative.actionbar.WowCharacter
import app.gamenative.ui.screen.wow.ConfigProfileStore
import app.gamenative.ui.screen.wow.GamePath
import com.winlator.inputcontrols.ControlsProfile
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun CharacterLayoutActions(
    account: Int,
    live: WowCharacter?,
    manual: WowCharacter?,
    onManual: (WowCharacter?) -> Unit,
    profiles: List<ControlsProfile>,
    bindings: CharacterLayoutBindings,
    revision: Int,
    onChanged: () -> Unit,
    currentOrientation: LayoutOrientation,
) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("布局绑定", color = Color.White) }
    if (!open) return
    val context = LocalContext.current
    val status by ActionBarSync.characterState.collectAsState()
    val character = live ?: manual
    val savedRoles by produceState<List<WowCharacter>?>(null, live, context) {
        if (live == null) {
            value = withContext(Dispatchers.IO) {
                val wtf = ConfigProfileStore.liveWtf(File(GamePath.load(context)))
                localWowCharacters(File(wtf, "Account"))
            }
        }
    }
    var choosingRole by remember { mutableStateOf(false) }
    var orientation by remember(currentOrientation) { mutableStateOf(currentOrientation) }
    val configuration = LocalConfiguration.current
    // Landscape phones are short: put the account and character bindings next to each other
    // so the character's layout list is on screen without scrolling.
    val sideBySide = configuration.screenWidthDp > configuration.screenHeightDp
    // A plain Dialog instead of AlertDialog: AlertDialog gives its text slot a weighted share of a
    // height-limited window and does not scroll, so on short landscape screens the last child (the
    // character layout list) was measured with zero height and vanished. Here the header (title,
    // 竖屏/横屏 chips, 完成) is one compact row and the body below scrolls inside the bounded window.
    Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(if (sideBySide) 0.94f else 0.92f)
                .heightIn(max = configuration.screenHeightDp.dp * 0.94f),
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF2B2B2E),
            // AlertDialog used to provide a light content color; a plain Surface defaults to the
            // theme's onSurface (dark), which made the body text nearly black on this dark dialog.
            contentColor = Color(0xFFE6E1E5),
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                // Portrait is narrow: title on the first line with 完成, the 竖屏/横屏 chips on the next line,
                // so 完成 is never pushed off the right edge. Landscape keeps everything on one line.
                val doneButton: @Composable () -> Unit = {
                    TextButton(onClick = { open = false }) { Text("完成") }
                }
                val orientationChipColors = FilterChipDefaults.filterChipColors(
                    labelColor = Color(0xFFE6E1E5),
                    selectedContainerColor = Color(0xFFE8DEF8),
                    selectedLabelColor = Color(0xFF1D192B),
                )
                val orientationChips: @Composable () -> Unit = {
                    Text("屏幕方向", color = Color(0xFFBDBDBD))
                    Spacer(Modifier.width(8.dp))
                    FilterChip(
                        selected = orientation == LayoutOrientation.PORTRAIT, onClick = { orientation = LayoutOrientation.PORTRAIT },
                        label = { Text("竖屏") },
                        colors = orientationChipColors,
                    )
                    Spacer(Modifier.width(8.dp))
                    FilterChip(
                        selected = orientation == LayoutOrientation.LANDSCAPE, onClick = { orientation = LayoutOrientation.LANDSCAPE },
                        label = { Text("横屏") },
                        colors = orientationChipColors,
                    )
                }
                if (sideBySide) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("布局绑定", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                        Spacer(Modifier.width(20.dp))
                        orientationChips()
                        Spacer(Modifier.weight(1f))
                        doneButton()
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("布局绑定", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                        Spacer(Modifier.weight(1f))
                        doneButton()
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        orientationChips()
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    val accountSection: @Composable () -> Unit = {
                        Text(if (orientation == LayoutOrientation.PORTRAIT) "竖屏 · 账号 $account 默认布局" else "横屏 · 账号 $account 默认布局")
                        BoundLayoutPicker(
                            profiles,
                            remember(account, revision, orientation) {
                                bindings.get(account, null, orientation)
                            },
                            "使用手动布局", {
                                bindings.set(account, null, it, orientation)
                                onChanged()
                            },
                        )
                    }
                    val characterSection: @Composable () -> Unit = {
                        Text(if (orientation == LayoutOrientation.PORTRAIT) "竖屏 · 角色专属布局" else "横屏 · 角色专属布局")
                        if (live == null) {
                            Text("识别状态：${status.message}")
                            Box {
                                TextButton(onClick = { choosingRole = true }, enabled = !savedRoles.isNullOrEmpty()) {
                                    Text(
                                        when {
                                            savedRoles == null -> "正在读取本机角色…"
                                            savedRoles.isNullOrEmpty() -> "本机还没有已保存的角色"
                                            else -> "选择本机角色"
                                        },
                                    )
                                }
                                DropdownMenu(expanded = choosingRole, onDismissRequest = { choosingRole = false }) {
                                    DropdownMenuItem(text = { Text("等待自动识别") }, onClick = {
                                        choosingRole = false
                                        onManual(null)
                                    })
                                    savedRoles.orEmpty().forEach { role ->
                                        DropdownMenuItem(
                                            text = { Text("${role.name} · ${role.realm}") },
                                            onClick = {
                                                choosingRole = false
                                                onManual(role)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (character != null) {
                            Text(listOf(character.name, character.realm).filter { it.isNotEmpty() }.joinToString(" · "))
                            if (live == null) {
                                Text("本次手动选中")
                            } else if (live.realm.isEmpty()) {
                                Text("已自动识别 · 游戏未提供服务器名")
                            }
                            BoundLayoutPicker(
                                profiles,
                                remember(account, character, revision, orientation) {
                                    bindings.get(account, character, orientation)
                                },
                                "跟随账号默认布局", {
                                    bindings.set(account, character, it, orientation)
                                    onChanged()
                                },
                            )
                        }
                    }
                    if (sideBySide) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            Column(Modifier.weight(1f)) { accountSection() }
                            Column(Modifier.weight(1f)) { characterSection() }
                        }
                    } else {
                        accountSection()
                        characterSection()
                    }
                }
            }
        }
    }
}

/**
 * Inline list of saved layouts, one row per choice, instead of a dropdown button.
 * On short landscape screens the AlertDialog text slot is height-limited; the old dialog
 * content did not scroll, so the last child (the character layout picker) was measured with
 * zero height and disappeared. The content now scrolls, and every saved layout name is listed
 * inline with the current binding marked by a filled radio button and "（当前）".
 */
@Composable
private fun BoundLayoutPicker(
    profiles: List<ControlsProfile>,
    selected: Int?,
    fallback: String,
    choose: (Int?) -> Unit,
) {
    val selectedProfile = profiles.find { it.id == selected }
    val currentName = selectedProfile?.name?.takeIf { it.isNotBlank() } ?: fallback
    Text("当前：$currentName", color = Color(0xFFD0BCFF))
    LayoutChoiceRow(label = fallback, checked = selectedProfile == null) { choose(null) }
    profiles.forEach { p ->
        val name = p.name?.takeIf { it.isNotBlank() } ?: "未命名布局 ${p.id}"
        LayoutChoiceRow(label = name, checked = p.id == selected) { choose(p.id) }
    }
    if (profiles.isEmpty()) Text("还没有保存的布局，请先在布局编辑器中保存一个布局。")
}

@Composable
private fun LayoutChoiceRow(label: String, checked: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = checked, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = checked, onClick = null)
        Text(if (checked) "$label（当前）" else label, modifier = Modifier.padding(start = 4.dp))
    }
}
