package app.gamenative.ui.component.dialog

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.R
import app.gamenative.actionbar.ActionBarSlot
import app.gamenative.input.WowButtonIcons
import app.gamenative.ui.component.NoExtractOutlinedTextField
import app.gamenative.ui.component.settings.SettingsListDropdown
import app.gamenative.ui.theme.settingsTileColors
import app.gamenative.ui.theme.settingsTileColorsAlt
import com.alorma.compose.settings.ui.SettingsMenuLink
import com.alorma.compose.settings.ui.SettingsSwitch
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import com.winlator.inputcontrols.ControlLayer
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.RadialMenu
import java.util.UUID
import kotlin.math.roundToInt

private enum class RadialMenuMode(val chipLabel: String) {
    CUSTOM("自定义槽位"),
    LAYER_SWITCH("切换控件层"),
    NEARBY_ENEMIES("周围敌方"),
    NEARBY_PARTY("当前队伍"),
    RAID_MARKERS("团队标记"),
    CHAT_CHANNELS("发言频道"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadialMenuSettingsContent(
    profile: ControlsProfile,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    var menus by remember(profile) { mutableStateOf(profile.radialMenus.toList()) }
    val defaultMenuId = remember(profile) { profile.defaultRadialMenu.id }
    var editing by remember(profile) { mutableStateOf<RadialMenu?>(null) }
    var deleting by remember(profile) { mutableStateOf<RadialMenu?>(null) }
    val newMenuName = stringResource(R.string.radial_menu_new_name, menus.size + 1)
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.radial_menu_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, stringResource(R.string.close))
                    }
                },
                actions = {
                    IconButton(onClick = {
                        profile.setRadialMenus(menus, defaultMenuId)
                        profile.save()
                        onSave()
                    }) {
                        Icon(Icons.Default.Check, stringResource(R.string.save))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            menus.forEachIndexed { index, menu ->
                EditorSectionCard {
                    SettingsMenuLink(
                        colors = settingsTileColors(),
                        title = { Text(menu.name, fontWeight = FontWeight.SemiBold) },
                        subtitle = {
                            Text(when {
                                menu.id == defaultMenuId -> stringResource(R.string.radial_menu_default_hint)
                                menu.isLayerSwitch -> LAYER_SWITCH_TITLE
                                menu.isNearbyEnemies -> NEARBY_ENEMIES_TITLE
                                menu.isRaidMarkers -> RAID_MARKERS_TITLE
                                menu.isNearbyParty -> NEARBY_PARTY_TITLE
                                menu.isChatChannels -> CHAT_CHANNELS_TITLE
                                else -> stringResource(R.string.radial_menu_slot_count_subtitle, menu.slots.size)
                            })
                        },
                        action = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                MenuOrderButtons(index, menus.size) { target ->
                                    menus = menus.toMutableList().apply { moveRadialItem(index, target) }
                                }
                                if (menu.id != defaultMenuId) IconButton(onClick = { deleting = menu }) {
                                    Icon(Icons.Default.Delete, stringResource(R.string.delete))
                                }
                            }
                        },
                        onClick = { editing = menu },
                    )
                }
            }
            OutlinedButton(
                onClick = { editing = newRadialMenu(newMenuName) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.radial_menu_create))
            }
        }
    }

    editing?.let { menu ->
        RadialMenuEditorDialog(
            menu = menu,
            onDismiss = { editing = null },
            onSave = { updated ->
                menus = replaceRadialMenu(menus, updated)
                editing = null
            },
        )
    }
    deleting?.let { menu ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.radial_menu_delete_title, menu.name)) },
            text = { Text(stringResource(R.string.radial_menu_delete_hint)) },
            confirmButton = {
                TextButton(onClick = {
                    menus = menus.filterNot { it.id == menu.id }
                    deleting = null
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

internal const val NEARBY_ENEMIES_TITLE = "绑定到周围非友方（敌对 + 中立单位）"
internal const val NEARBY_PARTY_TITLE = "绑定到当前队伍（自己 + 队友）"
internal const val RAID_MARKERS_TITLE = "团队标记（星星 / 月亮等）"
internal const val LAYER_SWITCH_TITLE = "切换屏幕控件层（基础 / A / B / C / D）"
internal const val LAYER_SWITCH_HINT =
    "打开后固定显示 基础层 / A 层 / B 层 / C 层 / D 层，滑入松手即可持久切换当前按键层，不影响上半屏触控。"
internal const val CHAT_CHANNELS_TITLE = "发言频道（本地 / 队伍 / 公会 / 团队 / 动态私聊回复）"
internal const val CHAT_CHANNELS_HINT =
    "打开后快速切换 本地(/s) / 队伍(/p) / 公会(/g) / 团队(/ra) 与动态「回复 XX」私聊对象，选完自动打开聊天框并弹出手机键盘。"
internal const val RAID_MARKERS_HINT =
    "打开后九格固定为清除 + 八个游戏内置团队标记，点选后对当前目标打标记（安全宏 /tm）。"
internal const val NEARBY_PARTY_HINT =
    "打开时按当前队伍实际人数生成 1–5 格，按职业着色并显示血量百分比。"
internal const val NEARBY_ENEMIES_HINT =
    "打开时按周围可攻击单位数量自动生成 1–12 格，编号与颜色和姓名板徽标一致。"
internal const val THREAT_TITLE = "敌方格显示仇恨信息"
internal const val THREAT_HINT =
    "按你对该单位的仇恨状态给敌方格着色（不在仇恨表保持原背景），你正在攻击的目标天蓝色发光。仇恨目标名字是否写在格上见下方「只显示敌人名字」"
internal const val ENEMY_NAME_ONLY_TITLE = "只显示敌人名字"
internal const val ENEMY_NAME_ONLY_HINT =
    "开启（默认）：格上显示敌人等级和名字，仇恨只靠背景色区分。关闭：有仇恨时改显示仇恨目标名字（会盖住敌人名字，与 1084 前相同）"
internal const val THREAT_RESET = "恢复默认配色"
internal const val NAMEPLATE_PREVIEW_TITLE = "滑动时在姓名板标注"
internal const val NAMEPLATE_PREVIEW_HINT =
    "手指停在敌方格上时，在屏幕上该敌人姓名板的编号标记处叠加品红色脉动光环；松手、取消或移出敌方格即消失。"
internal val THREAT_STATE_LABELS = listOf(
    "未持有仇恨，仇恨较低（状态 0）",
    "未持有仇恨，但仇恨较高（状态 1）",
    "不稳定地持有仇恨（状态 2）",
    "稳定持有仇恨（状态 3）",
)
internal val THREAT_SWATCHES = listOf(
    0xFFEF4444.toInt(), 0xFFB91C1C.toInt(), 0xFFF97316.toInt(), 0xFFF59E0B.toInt(), 0xFFFACC15.toInt(),
    0xFF84CC16.toInt(), 0xFF22C55E.toInt(), 0xFF14B8A6.toInt(), 0xFF3B82F6.toInt(), 0xFFA855F7.toInt(),
    0xFFEC4899.toInt(), 0xFF6B7280.toInt(),
)
internal fun threatSwatches(current: Int): List<Int> =
    if (current in THREAT_SWATCHES) THREAT_SWATCHES else listOf(current) + THREAT_SWATCHES
internal fun showsThreatSettings(nearbyEnemies: Boolean, nearbyParty: Boolean, enemySlots: Boolean): Boolean =
    nearbyEnemies || (!nearbyParty && enemySlots)
internal const val TAP_BINDING_TITLE = "轻点默认按键"
internal const val TAP_BINDING_HINT = "未选择任何选项直接轻点按钮时触发（例如绑定 Tab 快速选最近敌人）"
internal const val TAP_BINDING_NONE = "无"

internal fun radialMenuAutoGridHintRes(
    style: RadialMenu.Style,
    slotCount: Int,
    nearbyEnemies: Boolean,
    nearbyParty: Boolean,
): Int? {
    val limit = RadialMenu.AUTO_GRID_ABOVE
    return when {
        nearbyParty && !nearbyEnemies -> null
        nearbyEnemies && style == RadialMenu.Style.WHEEL -> R.string.radial_menu_style_auto_grid_hint_nearby
        !nearbyEnemies && !nearbyParty && slotCount > limit -> R.string.radial_menu_style_auto_grid_hint
        else -> null
    }
}

internal fun newRadialMenu(name: String): RadialMenu = RadialMenu().apply {
    id = UUID.randomUUID().toString()
    this.name = name
    repeat(4) { addSlot(RadialMenu.Slot()) }
}

internal fun replaceRadialMenu(menus: List<RadialMenu>, menu: RadialMenu): List<RadialMenu> =
    if (menus.any { it.id == menu.id }) menus.map { if (it.id == menu.id) menu else it }
    else menus + menu

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RadialMenuEditorDialog(
    menu: RadialMenu,
    onDismiss: () -> Unit,
    onSave: (RadialMenu) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        RadialMenuEditor(menu, onDismiss, onSave)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RadialMenuEditor(
    menu: RadialMenu,
    onDismiss: () -> Unit,
    onSave: (RadialMenu) -> Unit,
) {
    var menuName by remember(menu) { mutableStateOf(menu.name) }
    var menuStyle by remember(menu) { mutableStateOf(menu.style) }
    var menuSize by remember(menu) { mutableIntStateOf(menu.sizePercent) }
    var displayLabels by remember(menu) { mutableStateOf(menu.showIconLabels) }
    var nearbyEnemies by remember(menu) { mutableStateOf(menu.isNearbyEnemies) }
    var raidMarkers by remember(menu) { mutableStateOf(menu.isRaidMarkers && !menu.isNearbyEnemies) }
    var nearbyParty by remember(menu) { mutableStateOf(menu.isNearbyParty && !menu.isNearbyEnemies && !menu.isRaidMarkers) }
    var layerSwitch by remember(menu) { mutableStateOf(menu.isLayerSwitch && !menu.isNearbyEnemies && !menu.isRaidMarkers && !menu.isNearbyParty) }
    var chatChannels by remember(menu) { mutableStateOf(menu.isChatChannels && !menu.isNearbyEnemies && !menu.isRaidMarkers && !menu.isNearbyParty && !menu.isLayerSwitch) }
    var tapBinding by remember(menu) { mutableStateOf(menu.tapBindingCombo) }
    var threatDisplay by remember(menu) { mutableStateOf(menu.isThreatDisplay) }
    var enemyNameOnly by remember(menu) { mutableStateOf(menu.isEnemyNameOnly) }
    var nameplatePreview by remember(menu) { mutableStateOf(menu.isNameplatePreview) }
    var threatColorsExpanded by remember { mutableStateOf(false) }
    val threatColorDrafts = remember(menu) { mutableStateListOf<Int>().apply { addAll(menu.threatColors.toList()) } }
    var editingTapBinding by remember { mutableStateOf(false) }

    val initialSlots = remember(menu) { menu.slots.take(RadialMenu.MAX_SLOTS) }
    var slotCount by remember(menu) { mutableIntStateOf(initialSlots.size.coerceIn(1, RadialMenu.MAX_SLOTS)) }
    val slots = remember(menu) {
        mutableStateListOf<RadialSlotDraft>().apply {
            repeat(RadialMenu.MAX_SLOTS) { add(RadialSlotDraft(initialSlots.getOrNull(it))) }
        }
    }
    var choosingRange by remember(menu) { mutableStateOf(false) }
    var actionSlotToEdit by remember(menu) { mutableStateOf<Int?>(null) }
    var enemySlotToEdit by remember(menu) { mutableStateOf<Int?>(null) }
    var partySlotToEdit by remember(menu) { mutableStateOf<Int?>(null) }
    var layerSlotToEdit by remember(menu) { mutableStateOf<Int?>(null) }
    var raidMarkSlotToEdit by remember(menu) { mutableStateOf<Int?>(null) }
    var choosingEnemies by remember(menu) { mutableStateOf(false) }
    var iconSlotToEdit by remember(menu) { mutableStateOf<Int?>(null) }
    var bindingSlotToEdit by remember { mutableStateOf<Int?>(null) }

    val activeMode = when {
        nearbyEnemies -> RadialMenuMode.NEARBY_ENEMIES
        raidMarkers -> RadialMenuMode.RAID_MARKERS
        nearbyParty -> RadialMenuMode.NEARBY_PARTY
        layerSwitch -> RadialMenuMode.LAYER_SWITCH
        chatChannels -> RadialMenuMode.CHAT_CHANNELS
        else -> RadialMenuMode.CUSTOM
    }

    fun selectMode(mode: RadialMenuMode) {
        nearbyEnemies = mode == RadialMenuMode.NEARBY_ENEMIES
        raidMarkers = mode == RadialMenuMode.RAID_MARKERS
        nearbyParty = mode == RadialMenuMode.NEARBY_PARTY
        layerSwitch = mode == RadialMenuMode.LAYER_SWITCH
        chatChannels = mode == RadialMenuMode.CHAT_CHANNELS
        if (mode == RadialMenuMode.RAID_MARKERS) menuStyle = RadialMenu.Style.GRID
    }

    fun updateSlotCount(nextCount: Int) {
        slotCount = nextCount.coerceIn(1, RadialMenu.MAX_SLOTS)
    }

    fun applyPreset(preset: List<Pair<String, Binding>>) {
        slotCount = preset.size.coerceIn(1, RadialMenu.MAX_SLOTS)
        for (index in 0 until RadialMenu.MAX_SLOTS) {
            val choice = preset.getOrNull(index)
            slots[index] = RadialSlotDraft(choice?.first.orEmpty(), BindingCombo.of(choice?.second), "")
        }
    }

    fun saveMenu() {
        val nextMenu = RadialMenu().apply {
            id = menu.id
            name = menuName.trim()
            style = menuStyle
            sizePercent = menuSize
            showIconLabels = displayLabels
            isNearbyEnemies = nearbyEnemies
            isRaidMarkers = raidMarkers && !nearbyEnemies
            isNearbyParty = nearbyParty && !nearbyEnemies && !raidMarkers
            isLayerSwitch = layerSwitch && !nearbyEnemies && !raidMarkers && !nearbyParty
            isChatChannels = chatChannels && !nearbyEnemies && !raidMarkers && !nearbyParty && !layerSwitch
            tapBindingCombo = tapBinding
            isThreatDisplay = threatDisplay
            isEnemyNameOnly = enemyNameOnly
            isNameplatePreview = nameplatePreview
            threatColorDrafts.forEachIndexed { status, color -> setThreatColor(status, color) }
        }
        for (index in 0 until slotCount) nextMenu.addSlot(slots[index].toSlot())
        onSave(nextMenu)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.radial_menu_settings_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
                },
                actions = {
                    IconButton(onClick = ::saveMenu, enabled = menuName.isNotBlank()) {
                        Icon(Icons.Default.Check, stringResource(R.string.save))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Card 1: Basic & Display
            EditorSectionCard("基础与显示") {
                NoExtractOutlinedTextField(
                    value = menuName,
                    onValueChange = { menuName = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactChoiceChip(
                        label = "轮盘样式",
                        selected = menuStyle == RadialMenu.Style.WHEEL,
                        onClick = { menuStyle = RadialMenu.Style.WHEEL },
                        modifier = Modifier.weight(1f),
                    )
                    CompactChoiceChip(
                        label = "网格样式",
                        selected = menuStyle == RadialMenu.Style.GRID,
                        onClick = { menuStyle = RadialMenu.Style.GRID },
                        modifier = Modifier.weight(1f),
                    )
                }
                radialMenuAutoGridHintRes(menuStyle, slotCount, nearbyEnemies, nearbyParty)?.let { hintRes ->
                    Text(
                        text = stringResource(hintRes),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.tertiary,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("缩放 $menuSize%", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(84.dp))
                    Slider(
                        value = menuSize.toFloat(),
                        onValueChange = { menuSize = (it / 10).roundToInt() * 10 },
                        valueRange = 50f..200f,
                        steps = 14,
                        modifier = Modifier.weight(1f),
                    )
                }
                SettingsSwitch(
                    colors = settingsTileColors(),
                    title = { Text(stringResource(R.string.icon_with_label)) },
                    state = displayLabels,
                    onCheckedChange = { displayLabels = it },
                )
                SettingsMenuLink(
                    colors = settingsTileColors(),
                    title = { Text(TAP_BINDING_TITLE) },
                    subtitle = { Text(if (tapBinding.isEmpty) TAP_BINDING_HINT else tapBinding.toString()) },
                    action = {
                        if (!tapBinding.isEmpty) {
                            TextButton(onClick = { tapBinding = BindingCombo.none() }) { Text("清除") }
                        }
                    },
                    onClick = { editingTapBinding = true },
                )
            }

            // Card 2: Unified Menu Mode Selector (5 modes in one clean group)
            EditorSectionCard("菜单功能模式") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RadialMenuMode.values().forEach { mode ->
                        CompactChoiceChip(
                            label = mode.chipLabel,
                            selected = activeMode == mode,
                            onClick = { selectMode(mode) },
                        )
                    }
                }
                val modeDesc = when (activeMode) {
                    RadialMenuMode.CUSTOM -> "手动编排 1–12 个格子，可自由混合按键、动作条、切控件层、队友或敌方目标。"
                    RadialMenuMode.LAYER_SWITCH -> LAYER_SWITCH_HINT
                    RadialMenuMode.NEARBY_ENEMIES -> NEARBY_ENEMIES_HINT
                    RadialMenuMode.NEARBY_PARTY -> NEARBY_PARTY_HINT
                    RadialMenuMode.RAID_MARKERS -> RAID_MARKERS_HINT
                    RadialMenuMode.CHAT_CHANNELS -> CHAT_CHANNELS_HINT
                }
                Text(
                    text = modeDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            // Conditional Card: Threat & Nameplate Settings
            if (showsThreatSettings(nearbyEnemies, nearbyParty, activeMode == RadialMenuMode.CUSTOM && (0 until slotCount).any { slots[it].enemyIndex > 0 })) {
                EditorSectionCard("仇恨与姓名板联动") {
                    SettingsSwitch(
                        colors = settingsTileColors(),
                        title = { Text(THREAT_TITLE) },
                        subtitle = { Text(THREAT_HINT) },
                        state = threatDisplay,
                        onCheckedChange = { threatDisplay = it },
                    )
                    if (threatDisplay) {
                        SettingsSwitch(
                            colors = settingsTileColors(),
                            title = { Text(ENEMY_NAME_ONLY_TITLE) },
                            subtitle = { Text(ENEMY_NAME_ONLY_HINT) },
                            state = enemyNameOnly,
                            onCheckedChange = { enemyNameOnly = it },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = { threatColorsExpanded = !threatColorsExpanded }) {
                                Text(if (threatColorsExpanded) "收起四级仇恨配色 ▲" else "展开自定义四级仇恨配色 ▼")
                            }
                            if (threatColorsExpanded) {
                                TextButton(onClick = { RadialMenu.DEFAULT_THREAT_COLORS.forEachIndexed { i, c -> threatColorDrafts[i] = c } }) {
                                    Text(THREAT_RESET)
                                }
                            }
                        }
                        if (threatColorsExpanded) {
                            for (status in 3 downTo 0) {
                                ThreatColorSetting(THREAT_STATE_LABELS[status], threatColorDrafts[status]) {
                                    threatColorDrafts[status] = it
                                }
                            }
                        }
                    }
                    SettingsSwitch(
                        colors = settingsTileColors(),
                        title = { Text(NAMEPLATE_PREVIEW_TITLE) },
                        subtitle = { Text(NAMEPLATE_PREVIEW_HINT) },
                        state = nameplatePreview,
                        onCheckedChange = { nameplatePreview = it },
                    )
                }
            }

            // Card 3: Slots & Presets (only in Custom mode)
            if (activeMode == RadialMenuMode.CUSTOM) {
                EditorSectionCard("槽位与快速预设") {
                    SlotCountSetting(slotCount = slotCount, onSlotCountChange = ::updateSlotCount)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(onClick = { choosingRange = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                            Text(stringResource(R.string.action_range), style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(onClick = { fillLayerSlots(slots); slotCount = 5 }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                            Text("切层 Base~D", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(onClick = { choosingEnemies = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                            Text("敌方 1…N", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(onClick = { fillPartySlots(slots); slotCount = RadialMenu.MAX_PARTY_INDEX }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                            Text("自己 + 队友", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(onClick = {
                            applyPreset(listOf(
                                "Inventory" to Binding.KEY_I,
                                "Map" to Binding.KEY_M,
                                "Journal" to Binding.KEY_J,
                                "Quick Save" to Binding.KEY_F5,
                                "Quick Load" to Binding.KEY_F9,
                                "Escape" to Binding.KEY_ESC,
                                "Tab" to Binding.KEY_TAB,
                                "Keyboard" to Binding.SHOW_KEYBOARD,
                            ))
                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                            Text(stringResource(R.string.radial_menu_preset_common), style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(onClick = {
                            applyPreset((1..8).map { "Weapon $it" to Binding.valueOf("KEY_$it") })
                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                            Text(stringResource(R.string.radial_menu_preset_weapons), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                for (index in 0 until slotCount) {
                    SlotSetting(
                        index = index,
                        draft = slots[index],
                        onEditAction = { actionSlotToEdit = index },
                        onEditEnemy = { enemySlotToEdit = index },
                        onEditParty = { partySlotToEdit = index },
                        onEditLayer = { layerSlotToEdit = index },
                        onEditRaidMark = { raidMarkSlotToEdit = index },
                        count = slotCount,
                        onMove = { target -> slots.moveRadialItem(index, target) },
                        onEditIcon = { iconSlotToEdit = index },
                        onLabelChange = { slots[index] = slots[index].copy(label = it) },
                        onEditBinding = { bindingSlotToEdit = index },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (choosingRange) ActionRangePicker(slots.take(slotCount).map { it.actionSlot }, onClose = { choosingRange = false }) { range ->
        for (i in slots.indices) {
            slots[i] = RadialSlotDraft(null).copy(actionSlot = if (i < range.count()) range.first + i else 0)
        }
        slotCount = range.count()
        choosingRange = false
    }
    actionSlotToEdit?.let { index ->
        ActionBarPicker(slots[index].actionSlot, onSelect = {
            slots[index] = slots[index].copy(actionSlot = it, enemyIndex = 0, partyIndex = 0, targetLayer = null, raidMark = 0)
            actionSlotToEdit = null
        }, onClose = { actionSlotToEdit = null })
    }
    enemySlotToEdit?.let { index ->
        EnemyPicker(slots[index].enemyIndex, onSelect = {
            slots[index] = slots[index].copy(enemyIndex = it, actionSlot = 0, partyIndex = 0, targetLayer = null, raidMark = 0)
            enemySlotToEdit = null
        }, onClose = { enemySlotToEdit = null })
    }
    partySlotToEdit?.let { index ->
        PartyPicker(slots[index].partyIndex, onSelect = {
            slots[index] = slots[index].copy(partyIndex = it, actionSlot = 0, enemyIndex = 0, targetLayer = null, raidMark = 0)
            partySlotToEdit = null
        }, onClose = { partySlotToEdit = null })
    }
    layerSlotToEdit?.let { index ->
        ControlLayerPicker(slots[index].targetLayer, onSelect = { layer ->
            slots[index] = slots[index].copy(targetLayer = layer, actionSlot = 0, enemyIndex = 0, partyIndex = 0, raidMark = 0)
            layerSlotToEdit = null
        }, onClose = { layerSlotToEdit = null })
    }
    raidMarkSlotToEdit?.let { index ->
        RaidMarkPicker(slots[index].raidMark, onSelect = { mark ->
            slots[index] = slots[index].copy(raidMark = mark, actionSlot = 0, enemyIndex = 0, partyIndex = 0, targetLayer = null)
            raidMarkSlotToEdit = null
        }, onClose = { raidMarkSlotToEdit = null })
    }
    if (choosingEnemies) EnemyRangePicker(slotCount, onClose = { choosingEnemies = false }) { count ->
        fillEnemySlots(slots, count)
        slotCount = count
        choosingEnemies = false
    }
    iconSlotToEdit?.let { index ->
        WowButtonIconPicker(onSelect = { key ->
            slots[index] = slots[index].copy(icon = key)
            iconSlotToEdit = null
        }, onClose = { iconSlotToEdit = null })
    }
    if (editingTapBinding) {
        ControllerBindingDialog(
            buttonName = TAP_BINDING_TITLE,
            currentBinding = tapBinding.primaryBinding.takeIf { it != Binding.NONE },
            currentBindingCombo = tapBinding,
            onDismiss = { editingTapBinding = false },
            onBindingSelected = {},
            onBindingComboSelected = { bindingCombo ->
                tapBinding = if (bindingCombo?.bindings?.contains(Binding.OPEN_RADIAL_MENU) == true) {
                    BindingCombo.none()
                } else bindingCombo ?: BindingCombo.none()
                editingTapBinding = false
            },
        )
    }
    bindingSlotToEdit?.let { slotIndex ->
        ControllerBindingDialog(
            buttonName = stringResource(R.string.radial_menu_slot_binding, slotIndex + 1),
            currentBinding = slots[slotIndex].binding.primaryBinding.takeIf { it != Binding.NONE },
            currentBindingCombo = slots[slotIndex].binding,
            onDismiss = { bindingSlotToEdit = null },
            onBindingSelected = {},
            onBindingComboSelected = { bindingCombo ->
                val binding = if (bindingCombo?.bindings?.contains(Binding.OPEN_RADIAL_MENU) == true) {
                    BindingCombo.none()
                } else bindingCombo ?: BindingCombo.none()
                slots[slotIndex] = slots[slotIndex].copy(binding = binding, actionSlot = 0, enemyIndex = 0, partyIndex = 0, targetLayer = null, raidMark = 0)
                bindingSlotToEdit = null
            },
        )
    }
}

@Composable
private fun ControlLayerPicker(
    current: ControlLayer?,
    onSelect: (ControlLayer?) -> Unit,
    onClose: () -> Unit,
) {
    val layers = listOf(ControlLayer.BASE, ControlLayer.A, ControlLayer.B, ControlLayer.C, ControlLayer.D)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(SLOT_BIND_LAYER) },
        text = {
            Column {
                layers.forEach { layer ->
                    val label = RadialMenu.layerLabel(layer)
                    TextButton(
                        onClick = { onSelect(layer) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (current == layer) "✓ $label" else label)
                    }
                }
                if (current != null) {
                    TextButton(onClick = { onSelect(null) }, modifier = Modifier.fillMaxWidth()) {
                        Text("清除控件层切换")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun RaidMarkPicker(
    current: Int,
    onSelect: (Int) -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("选择团队标记") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (mark in 1..RadialMenu.MAX_RAID_MARK) {
                    val label = RadialMenu.raidMarkLabel(mark)
                    TextButton(onClick = { onSelect(mark) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (current == mark) "✓ $label" else label)
                    }
                }
                if (current > 0) {
                    TextButton(onClick = { onSelect(0) }, modifier = Modifier.fillMaxWidth()) { Text("清除") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun ThreatColorSetting(label: String, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (color in threatSwatches(selected)) {
                val chosen = color == selected
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(color))
                        .border(if (chosen) 3.dp else 1.dp, if (chosen) MaterialTheme.colorScheme.onSurface else Color(0x66000000), CircleShape)
                        .clickable { onSelect(color) },
                )
            }
        }
    }
}

@Composable
private fun SlotCountSetting(
    slotCount: Int,
    onSlotCountChange: (Int) -> Unit,
) {
    fun changeSlotCount(delta: Int) = onSlotCountChange((slotCount + delta).coerceIn(1, RadialMenu.MAX_SLOTS))
    val dpadModifier = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionLeft -> { changeSlotCount(-1); true }
            Key.DirectionRight -> { changeSlotCount(1); true }
            else -> false
        }
    }
    Row(
        modifier = dpadModifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("槽位数", style = MaterialTheme.typography.bodyMedium)
        IconButton(onClick = { changeSlotCount(-1) }, enabled = slotCount > 1, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.Remove, stringResource(R.string.radial_menu_decrease_slots), tint = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = slotCount.toFloat(),
            onValueChange = { onSlotCountChange(it.roundToInt()) },
            valueRange = 1f..RadialMenu.MAX_SLOTS.toFloat(),
            steps = RadialMenu.MAX_SLOTS - 2,
            colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.primary, activeTrackColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.weight(1f),
        )
        Text(slotCount.toString(), modifier = Modifier.width(22.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        IconButton(onClick = { changeSlotCount(1) }, enabled = slotCount < RadialMenu.MAX_SLOTS, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.Add, stringResource(R.string.radial_menu_increase_slots), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

internal fun <T> MutableList<T>.moveRadialItem(from: Int, to: Int) {
    if (from in indices && to in indices && from != to) add(to, removeAt(from))
}

internal fun actionBarRange(bar: Int, first: Int, last: Int): IntRange {
    require(bar in 1..ActionBarSlot.STANCE_BAR && first in 1..ActionBarSlot.size(bar) && last in first..ActionBarSlot.size(bar))
    val offset = (bar - 1) * 12
    return (offset + first)..(offset + last)
}

@Composable
private fun ActionRangePicker(current: List<Int>, onClose: () -> Unit, apply: (IntRange) -> Unit) {
    val firstId = current.firstOrNull()?.takeIf { ActionBarSlot.valid(it) != 0 }
    var bar by remember { mutableIntStateOf(if (firstId == null) 1 else (firstId - 1) / 12 + 1) }
    var first by remember { mutableIntStateOf(if (firstId == null) 1 else (firstId - 1) % 12 + 1) }
    var last by remember {
        mutableIntStateOf(
            if (firstId != null && first + current.size - 1 <= ActionBarSlot.size(bar) && current.indices.all { current[it] == firstId + it })
                first + current.size - 1 else ActionBarSlot.size(bar),
        )
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.action_range)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SettingsListDropdown(
                    value = bar - 1,
                    items = (1..ActionBarSlot.STANCE_BAR).map(ActionBarSlot::barName),
                    title = { Text(stringResource(R.string.action_range_bar)) },
                    onItemSelected = { bar = it + 1; first = minOf(first, ActionBarSlot.size(bar)); last = minOf(last, ActionBarSlot.size(bar)) },
                )
                SettingsListDropdown(
                    value = first - 1,
                    items = (1..ActionBarSlot.size(bar)).map(Int::toString),
                    title = { Text(stringResource(R.string.action_range_first)) },
                    onItemSelected = { first = it + 1; last = maxOf(first, last) },
                )
                SettingsListDropdown(
                    value = last - first,
                    items = (first..ActionBarSlot.size(bar)).map(Int::toString),
                    title = { Text(stringResource(R.string.action_range_last)) },
                    onItemSelected = { last = first + it },
                )
                Text(stringResource(R.string.action_range_summary, last - first + 1))
            }
        },
        confirmButton = { TextButton(onClick = { apply(actionBarRange(bar, first, last)) }) { Text(stringResource(R.string.batch_apply)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

internal data class RadialSlotDraft(
    val label: String,
    val binding: BindingCombo,
    val icon: String,
    val actionSlot: Int = 0,
    val enemyIndex: Int = 0,
    val partyIndex: Int = 0,
    val targetLayer: ControlLayer? = null,
    val raidMark: Int = 0,
) {
    constructor(slot: RadialMenu.Slot?) : this(
        label = slot?.label.orEmpty(),
        binding = slot?.bindingCombo ?: BindingCombo.none(),
        icon = slot?.wowIconKey.orEmpty(),
        actionSlot = slot?.actionBarSlot ?: 0,
        enemyIndex = slot?.enemyIndex ?: 0,
        partyIndex = slot?.partyIndex ?: 0,
        targetLayer = slot?.targetLayer,
        raidMark = slot?.raidMark ?: 0,
    )

    fun toSlot() = RadialMenu.Slot(label, binding).also {
        it.wowIconKey = icon
        it.actionBarSlot = actionSlot
        it.enemyIndex = enemyIndex
        it.partyIndex = partyIndex
        it.targetLayer = targetLayer
        it.raidMark = raidMark
    }
}

internal fun fillPartySlots(slots: MutableList<RadialSlotDraft>) {
    for (i in slots.indices) slots[i] = RadialSlotDraft(null).copy(partyIndex = if (i < RadialMenu.MAX_PARTY_INDEX) i + 1 else 0)
}

internal fun fillEnemySlots(slots: MutableList<RadialSlotDraft>, count: Int) {
    for (i in slots.indices) slots[i] = RadialSlotDraft(null).copy(enemyIndex = if (i < count) i + 1 else 0)
}

internal fun fillLayerSlots(slots: MutableList<RadialSlotDraft>) {
    val layers = listOf(ControlLayer.BASE, ControlLayer.A, ControlLayer.B, ControlLayer.C, ControlLayer.D)
    for (i in slots.indices) slots[i] = RadialSlotDraft(null).copy(targetLayer = layers.getOrNull(i))
}

@Composable
private fun MenuOrderButtons(index: Int, count: Int, onMove: (Int) -> Unit) {
    IconButton(enabled = index > 0, onClick = { onMove(index - 1) }) {
        Icon(Icons.Default.KeyboardArrowUp, stringResource(R.string.radial_move_up))
    }
    IconButton(enabled = index + 1 < count, onClick = { onMove(index + 1) }) {
        Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.radial_move_down))
    }
}

internal const val SLOT_BIND_ACTION = "绑定游戏动作条"
internal const val SLOT_BIND_ENEMY = "绑定敌方姓名板"
internal const val SLOT_BIND_PARTY = "绑定队友"
internal const val SLOT_BIND_LAYER = "切控件层"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SlotSetting(
    index: Int,
    draft: RadialSlotDraft,
    onEditAction: () -> Unit,
    onEditEnemy: () -> Unit,
    onEditParty: () -> Unit,
    onEditLayer: () -> Unit,
    onEditRaidMark: () -> Unit,
    count: Int,
    onMove: (Int) -> Unit,
    onEditIcon: () -> Unit,
    onLabelChange: (String) -> Unit,
    onEditBinding: () -> Unit,
) {
    val bindingText = when {
        draft.targetLayer != null -> RadialMenu.layerLabel(draft.targetLayer)
        draft.raidMark > 0 -> RadialMenu.raidMarkLabel(draft.raidMark)
        draft.enemyIndex > 0 -> RadialMenu.enemyLabel(draft.enemyIndex)
        draft.partyIndex > 0 -> RadialMenu.partyLabel(draft.partyIndex)
        draft.actionSlot > 0 -> ActionBarSlot.label(draft.actionSlot)
        draft.binding.isEmpty -> stringResource(R.string.not_set)
        else -> draft.binding.toString()
    }
    val tileColors = if (index % 2 == 0) settingsTileColorsAlt() else settingsTileColors()
    val context = LocalContext.current
    val image = remember(context, draft.icon) {
        if (draft.icon.isEmpty()) null else WowButtonIcons.bitmap(context, draft.icon)?.asImageBitmap()
    }
    EditorSectionCard {
        SettingsMenuLink(
            colors = tileColors,
            title = { Text(stringResource(R.string.radial_menu_slot_title, index + 1)) },
            subtitle = { Text(stringResource(R.string.radial_menu_slot_binding_summary, bindingText)) },
            action = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NoExtractOutlinedTextField(
                        value = draft.label,
                        onValueChange = onLabelChange,
                        modifier = Modifier.width(88.dp),
                        placeholder = { Text(stringResource(R.string.radial_menu_slot_label_hint)) },
                        textStyle = MaterialTheme.typography.bodySmall,
                        singleLine = true,
                    )
                    MenuOrderButtons(index, count, onMove)
                }
            },
            onClick = onEditBinding,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CompactChoiceChip("按键", draft.actionSlot == 0 && draft.enemyIndex == 0 && draft.partyIndex == 0 && draft.targetLayer == null && draft.raidMark == 0 && !draft.binding.isEmpty, onEditBinding)
            CompactChoiceChip(SLOT_BIND_ACTION, draft.actionSlot > 0, onEditAction)
            CompactChoiceChip(SLOT_BIND_LAYER, draft.targetLayer != null, onEditLayer)
            CompactChoiceChip(SLOT_BIND_PARTY, draft.partyIndex > 0, onEditParty)
            CompactChoiceChip(SLOT_BIND_ENEMY, draft.enemyIndex > 0, onEditEnemy)
            CompactChoiceChip("标记", draft.raidMark > 0, onEditRaidMark)
            if (draft.actionSlot == 0 && draft.enemyIndex == 0 && draft.partyIndex == 0) {
                OutlinedButton(
                    onClick = onEditIcon,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    if (image != null) {
                        Image(image, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(stringResource(R.string.wow_button_icon), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
