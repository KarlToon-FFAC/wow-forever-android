package app.gamenative.ui.component.dialog

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.gamenative.actionbar.ActionBarSlot
import app.gamenative.R
import app.gamenative.input.WowButtonIcons
import app.gamenative.ui.component.NoExtractOutlinedTextField
import app.gamenative.ui.component.settings.SettingsListDropdown
import app.gamenative.ui.theme.settingsTileColors
import app.gamenative.ui.theme.settingsTileColorsAlt
import com.alorma.compose.settings.ui.SettingsMenuLink
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.RadialMenu
import java.util.UUID
import kotlin.math.roundToInt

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
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            menus.forEachIndexed { index, menu ->
                SettingsMenuLink(
                    colors = settingsTileColors(),
                    title = { Text(menu.name) },
                    subtitle = {
                        Text(when {
                            menu.id == defaultMenuId -> stringResource(R.string.radial_menu_default_hint)
                            menu.isNearbyEnemies -> NEARBY_ENEMIES_TITLE
                            menu.isRaidMarkers -> RAID_MARKERS_TITLE
                            menu.isNearbyParty -> NEARBY_PARTY_TITLE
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
            TextButton(onClick = { editing = newRadialMenu(newMenuName) }) {
                Icon(Icons.Default.Add, null)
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
internal const val RAID_MARKERS_HINT =
    "打开后九格固定为清除 + 八个游戏内置团队标记，点选后对当前目标打标记（安全宏 /tm）；与周围敌人 / 队伍互斥"
internal const val NEARBY_PARTY_HINT =
    "打开时按当前队伍里实际存在的成员数自动生成 1–5 格（单人 1 格），显示队友姓名；整格按职业着色，并按当前血量百分比填充，无需逐格绑定队友"
internal const val NEARBY_ENEMIES_HINT =
    "打开时按周围可攻击的敌对和中立单位数量自动生成 1–12 格，编号和颜色与姓名板徽标一致；无需逐格绑定敌方 #x"
internal const val THREAT_TITLE = "敌方格显示仇恨信息"
internal const val THREAT_HINT =
    "按你对该单位的仇恨状态给敌方格着色（不在仇恨表保持原背景），你正在攻击的目标天蓝色发光。仇恨目标名字是否写在格上见下方「只显示敌人名字」"
internal const val ENEMY_NAME_ONLY_TITLE = "只显示敌人名字"
internal const val ENEMY_NAME_ONLY_HINT =
    "开启（默认）：格上显示敌人等级和名字，仇恨只靠背景色区分。关闭：有仇恨时改显示仇恨目标名字（会盖住敌人名字，与 1084 前相同）"
internal const val THREAT_RESET = "恢复默认配色"
internal const val NAMEPLATE_PREVIEW_TITLE = "滑动时在姓名板标注"
internal const val NAMEPLATE_PREVIEW_HINT =
    "手指停在敌方格上时，在屏幕上该敌人姓名板的编号标记处叠加品红色脉动光环；松手、取消或移出敌方格即消失。敌人在屏幕外、被遮挡或姓名板未显示时不标注"
/** Settings rows top to bottom: status 3 (most urgent) first. Index = UnitThreatSituation status. */
internal val THREAT_STATE_LABELS = listOf(
    "未持有仇恨，仇恨较低（状态 0）",
    "未持有仇恨，但仇恨较高（状态 1）",
    "不稳定地持有仇恨（状态 2）",
    "稳定持有仇恨（状态 3）",
)
/** Colour choices for a threat state; the defaults (green, yellow, orange, red) are among them. */
internal val THREAT_SWATCHES = listOf(
    0xFFEF4444.toInt(), 0xFFB91C1C.toInt(), 0xFFF97316.toInt(), 0xFFF59E0B.toInt(), 0xFFFACC15.toInt(),
    0xFF84CC16.toInt(), 0xFF22C55E.toInt(), 0xFF14B8A6.toInt(), 0xFF3B82F6.toInt(), 0xFFA855F7.toInt(),
    0xFFEC4899.toInt(), 0xFF6B7280.toInt(),
)
/** Swatches offered for a state: a custom saved colour (not in the list) is kept selectable up front. */
internal fun threatSwatches(current: Int): List<Int> =
    if (current in THREAT_SWATCHES) THREAT_SWATCHES else listOf(current) + THREAT_SWATCHES
/** The threat section shows for menus whose cells can hold enemies. */
internal fun showsThreatSettings(nearbyEnemies: Boolean, nearbyParty: Boolean, enemySlots: Boolean): Boolean =
    nearbyEnemies || (!nearbyParty && enemySlots)
internal const val TAP_BINDING_TITLE = "轻点默认按键"
internal const val TAP_BINDING_HINT = "未选择任何选项直接轻点按钮时触发（例如绑定 Tab 快速选最近敌人）"
internal const val TAP_BINDING_NONE = "无"


/** Resource for the style-picker warning, or null when a wheel can still open as a wheel. */
internal fun radialMenuAutoGridHintRes(
    style: RadialMenu.Style,
    slotCount: Int,
    nearbyEnemies: Boolean,
    nearbyParty: Boolean,
): Int? {
    val limit = RadialMenu.AUTO_GRID_ABOVE
    return when {
        // Party menus cap at five members, so they never trip the wheel limit.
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

@OptIn(ExperimentalMaterial3Api::class)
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
    var tapBinding by remember(menu) { mutableStateOf(menu.tapBindingCombo) }
    var threatDisplay by remember(menu) { mutableStateOf(menu.isThreatDisplay) }
    var enemyNameOnly by remember(menu) { mutableStateOf(menu.isEnemyNameOnly) }
    var nameplatePreview by remember(menu) { mutableStateOf(menu.isNameplatePreview) }
    val threatColorDrafts = remember(menu) { mutableStateListOf<Int>().apply { addAll(menu.threatColors.toList()) } }
    var editingTapBinding by remember { mutableStateOf(false) }
    val initialSlots = remember(menu) { menu.slots.take(RadialMenu.MAX_SLOTS) }
    var slotCount by remember(menu) {
        mutableIntStateOf(initialSlots.size.coerceIn(1, RadialMenu.MAX_SLOTS))
    }
    val slots = remember(menu) {
        mutableStateListOf<RadialSlotDraft>().apply {
            repeat(RadialMenu.MAX_SLOTS) { add(RadialSlotDraft(initialSlots.getOrNull(it))) }
        }
    }
    var choosingRange by remember(menu) { mutableStateOf(false) }
    var actionSlotToEdit by remember(menu) { mutableStateOf<Int?>(null) }
    var enemySlotToEdit by remember(menu) { mutableStateOf<Int?>(null) }
    var partySlotToEdit by remember(menu) { mutableStateOf<Int?>(null) }
    var choosingEnemies by remember(menu) { mutableStateOf(false) }
    var iconSlotToEdit by remember(menu) { mutableStateOf<Int?>(null) }
    var bindingSlotToEdit by remember { mutableStateOf<Int?>(null) }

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
            tapBindingCombo = tapBinding
            isThreatDisplay = threatDisplay
            isEnemyNameOnly = enemyNameOnly
            isNameplatePreview = nameplatePreview
            threatColorDrafts.forEachIndexed { status, color -> setThreatColor(status, color) }
        }
        for (index in 0 until slotCount) {
            nextMenu.addSlot(slots[index].toSlot())
        }
        onSave(nextMenu)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.radial_menu_settings_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close))
                    }
                },
                actions = {
                    IconButton(onClick = ::saveMenu, enabled = menuName.isNotBlank()) {
                        Icon(Icons.Default.Check, contentDescription = stringResource(R.string.save))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            NoExtractOutlinedTextField(
                value = menuName,
                onValueChange = { menuName = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                label = { Text(stringResource(R.string.name)) },
                singleLine = true,
            )
            val styles = listOf(RadialMenu.Style.WHEEL, RadialMenu.Style.GRID)
            val selectedStyle = if (menuStyle in styles) menuStyle else RadialMenu.Style.WHEEL
            SettingsListDropdown(
                colors = settingsTileColors(),
                title = { Text(stringResource(R.string.radial_menu_style)) },
                value = styles.indexOf(selectedStyle),
                items = styles.map {
                    stringResource(when (it) {
                        RadialMenu.Style.WHEEL -> R.string.radial_menu_style_wheel
                        RadialMenu.Style.GRID -> R.string.radial_menu_style_grid
                    })
                },
                onItemSelected = { menuStyle = styles[it] },
            )
            radialMenuAutoGridHintRes(selectedStyle, slotCount, nearbyEnemies, nearbyParty)?.let { hintRes ->
                Text(
                    text = stringResource(hintRes),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    color = MaterialTheme.colorScheme.tertiary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Text(stringResource(R.string.menu_display_size, menuSize))
                Slider(value = menuSize.toFloat(), onValueChange = { menuSize = (it / 10).roundToInt() * 10 },
                    valueRange = 50f..200f, steps = 14)
            }
            com.alorma.compose.settings.ui.SettingsSwitch(
                colors = settingsTileColors(), title = { Text(stringResource(R.string.icon_with_label)) },
                state = displayLabels, onCheckedChange = { displayLabels = it },
            )
            com.alorma.compose.settings.ui.SettingsSwitch(
                colors = settingsTileColors(),
                title = { Text(NEARBY_ENEMIES_TITLE) },
                subtitle = { Text(NEARBY_ENEMIES_HINT) },
                state = nearbyEnemies, onCheckedChange = {
                    nearbyEnemies = it
                    if (it) { nearbyParty = false; raidMarkers = false }
                },
            )
            com.alorma.compose.settings.ui.SettingsSwitch(
                colors = settingsTileColors(),
                title = { Text(NEARBY_PARTY_TITLE) },
                subtitle = { Text(NEARBY_PARTY_HINT) },
                state = nearbyParty, onCheckedChange = {
                    nearbyParty = it
                    if (it) { nearbyEnemies = false; raidMarkers = false }
                },
            )
            com.alorma.compose.settings.ui.SettingsSwitch(
                colors = settingsTileColors(),
                title = { Text(RAID_MARKERS_TITLE) },
                subtitle = { Text(RAID_MARKERS_HINT) },
                state = raidMarkers, onCheckedChange = {
                    raidMarkers = it
                    if (it) {
                        nearbyEnemies = false
                        nearbyParty = false
                        menuStyle = RadialMenu.Style.GRID
                    }
                },
            )
            if (showsThreatSettings(nearbyEnemies, nearbyParty, (0 until slotCount).any { slots[it].enemyIndex > 0 })) {
                com.alorma.compose.settings.ui.SettingsSwitch(
                    colors = settingsTileColors(),
                    title = { Text(THREAT_TITLE) },
                    subtitle = { Text(THREAT_HINT) },
                    state = threatDisplay, onCheckedChange = { threatDisplay = it },
                )
                if (threatDisplay) {
                    for (status in 3 downTo 0) {
                        ThreatColorSetting(THREAT_STATE_LABELS[status], threatColorDrafts[status]) { threatColorDrafts[status] = it }
                    }
                    TextButton(
                        onClick = { RadialMenu.DEFAULT_THREAT_COLORS.forEachIndexed { i, c -> threatColorDrafts[i] = c } },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    ) { Text(THREAT_RESET) }
                    com.alorma.compose.settings.ui.SettingsSwitch(
                        colors = settingsTileColors(),
                        title = { Text(ENEMY_NAME_ONLY_TITLE) },
                        subtitle = { Text(ENEMY_NAME_ONLY_HINT) },
                        state = enemyNameOnly, onCheckedChange = { enemyNameOnly = it },
                    )
                }
                com.alorma.compose.settings.ui.SettingsSwitch(
                    colors = settingsTileColors(),
                    title = { Text(NAMEPLATE_PREVIEW_TITLE) },
                    subtitle = { Text(NAMEPLATE_PREVIEW_HINT) },
                    state = nameplatePreview, onCheckedChange = { nameplatePreview = it },
                )
            }
            SettingsMenuLink(
                colors = settingsTileColors(),
                title = { Text(TAP_BINDING_TITLE) },
                subtitle = { Text(TAP_BINDING_HINT) },
                action = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (tapBinding.isEmpty) TAP_BINDING_NONE else tapBinding.toString(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!tapBinding.isEmpty) {
                            TextButton(onClick = { tapBinding = BindingCombo.none() }) {
                                Text("清除")
                            }
                        }
                    }
                },
                onClick = { editingTapBinding = true },
            )
            // The configured slots are kept (and restored when the switch goes off) but unused.
            if (!nearbyEnemies && !nearbyParty && !raidMarkers) {
                SectionHeader(text = stringResource(R.string.radial_menu_slot_count))
                SlotCountSetting(
                    slotCount = slotCount,
                    onSlotCountChange = ::updateSlotCount,
                )

                SectionHeader(text = stringResource(R.string.quick_presets))
                Row {
                    TextButton(onClick = { choosingRange = true }) { Text(stringResource(R.string.action_range)) }
                    TextButton(onClick = { choosingEnemies = true }) { Text("敌方姓名版 1…N") }
                    // Player on top, then party1..4 clockwise: fixed positions, so flicks become habit.
                    TextButton(onClick = { fillPartySlots(slots); slotCount = RadialMenu.MAX_PARTY_INDEX }) { Text("自己 + 队友 1…4") }
                }
                PresetButtons(
                    onCommonPreset = {
                        applyPreset(
                            listOf(
                                "Inventory" to Binding.KEY_I,
                                "Map" to Binding.KEY_M,
                                "Journal" to Binding.KEY_J,
                                "Quick Save" to Binding.KEY_F5,
                                "Quick Load" to Binding.KEY_F9,
                                "Escape" to Binding.KEY_ESC,
                                "Tab" to Binding.KEY_TAB,
                                "Keyboard" to Binding.SHOW_KEYBOARD,
                            ),
                        )
                    },
                    onWeaponsPreset = {
                        applyPreset((1..8).map { "Weapon $it" to Binding.valueOf("KEY_$it") })
                    },
                )

                SectionHeader(text = stringResource(R.string.radial_menu_slots))
                for (index in 0 until slotCount) {
                    SlotSetting(
                        index = index,
                        label = slots[index].label,
                        binding = slots[index].binding,
                        iconKey = slots[index].icon,
                        actionSlot = slots[index].actionSlot,
                        enemyIndex = slots[index].enemyIndex,
                        partyIndex = slots[index].partyIndex,
                        onEditAction = { actionSlotToEdit = index },
                        onEditEnemy = { enemySlotToEdit = index },
                        onEditParty = { partySlotToEdit = index },
                        count = slotCount,
                        onMove = { target -> slots.moveRadialItem(index, target) },
                        onEditIcon = { iconSlotToEdit = index },
                        onLabelChange = { slots[index] = slots[index].copy(label = it) },
                        onEditBinding = { bindingSlotToEdit = index },
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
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
            slots[index] = slots[index].copy(actionSlot = it, enemyIndex = 0, partyIndex = 0); actionSlotToEdit = null
        }, onClose = { actionSlotToEdit = null })
    }
    enemySlotToEdit?.let { index ->
        EnemyPicker(slots[index].enemyIndex, onSelect = {
            slots[index] = slots[index].copy(enemyIndex = it, actionSlot = 0, partyIndex = 0); enemySlotToEdit = null
        }, onClose = { enemySlotToEdit = null })
    }
    partySlotToEdit?.let { index ->
        PartyPicker(slots[index].partyIndex, onSelect = {
            slots[index] = slots[index].copy(partyIndex = it, actionSlot = 0, enemyIndex = 0); partySlotToEdit = null
        }, onClose = { partySlotToEdit = null })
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
                val binding = if (bindingCombo?.bindings?.contains(Binding.OPEN_RADIAL_MENU) == true) {
                    BindingCombo.none()
                } else {
                    bindingCombo ?: BindingCombo.none()
                }
                tapBinding = binding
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
                } else {
                    bindingCombo ?: BindingCombo.none()
                }
                slots[slotIndex] = slots[slotIndex].copy(binding = binding, actionSlot = 0, enemyIndex = 0, partyIndex = 0)
                bindingSlotToEdit = null
            },
        )
    }
}

@Composable
private fun ThreatColorSetting(label: String, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (color in threatSwatches(selected)) {
                val chosen = color == selected
                Box(
                    Modifier
                        .size(30.dp)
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
private fun SectionHeader(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun PresetButtons(
    onCommonPreset: () -> Unit,
    onWeaponsPreset: () -> Unit,
) {
    val buttonColors = ButtonDefaults.outlinedButtonColors(
        contentColor = MaterialTheme.colorScheme.primary,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = onCommonPreset,
            modifier = Modifier.weight(1f),
            colors = buttonColors,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(stringResource(R.string.radial_menu_preset_common))
        }
        OutlinedButton(
            onClick = onWeaponsPreset,
            modifier = Modifier.weight(1f),
            colors = buttonColors,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(stringResource(R.string.radial_menu_preset_weapons))
        }
    }
}

@Composable
private fun SlotCountSetting(
    slotCount: Int,
    onSlotCountChange: (Int) -> Unit,
) {
    fun changeSlotCount(delta: Int) {
        onSlotCountChange((slotCount + delta).coerceIn(1, RadialMenu.MAX_SLOTS))
    }

    val dpadSlotCountModifier = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionLeft -> {
                changeSlotCount(-1)
                true
            }
            Key.DirectionRight -> {
                changeSlotCount(1)
                true
            }
            else -> false
        }
    }

    SettingsMenuLink(
        modifier = dpadSlotCountModifier,
        colors = settingsTileColors(),
        title = { Text(stringResource(R.string.radial_menu_slot_count)) },
        subtitle = { Text(stringResource(R.string.radial_menu_slot_count_subtitle, slotCount)) },
        onClick = {},
    )
    Row(
        modifier = dpadSlotCountModifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(
            onClick = { changeSlotCount(-1) },
            enabled = slotCount > 1,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                Icons.Default.Remove,
                contentDescription = stringResource(R.string.radial_menu_decrease_slots),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = slotCount.toFloat(),
            onValueChange = { onSlotCountChange(it.roundToInt()) },
            valueRange = 1f..RadialMenu.MAX_SLOTS.toFloat(),
            steps = RadialMenu.MAX_SLOTS - 2,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                activeTickColor = MaterialTheme.colorScheme.primary,
                inactiveTickColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f),
            ),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = slotCount.toString(),
            modifier = Modifier.width(24.dp),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        IconButton(
            onClick = { changeSlotCount(1) },
            enabled = slotCount < RadialMenu.MAX_SLOTS,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = stringResource(R.string.radial_menu_increase_slots),
                tint = MaterialTheme.colorScheme.primary,
            )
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
    var last by remember { mutableIntStateOf(
        if (firstId != null && first + current.size - 1 <= ActionBarSlot.size(bar) && current.indices.all { current[it] == firstId + it })
            first + current.size - 1 else ActionBarSlot.size(bar)) }
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.action_range)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SettingsListDropdown(value = bar - 1, items = (1..ActionBarSlot.STANCE_BAR).map(ActionBarSlot::barName),
                title = { Text(stringResource(R.string.action_range_bar)) }, onItemSelected = {
                    bar = it + 1; first = minOf(first, ActionBarSlot.size(bar)); last = minOf(last, ActionBarSlot.size(bar))
                })
            SettingsListDropdown(value = first - 1, items = (1..ActionBarSlot.size(bar)).map(Int::toString),
                title = { Text(stringResource(R.string.action_range_first)) }, onItemSelected = {
                    first = it + 1; last = maxOf(first, last)
                })
            SettingsListDropdown(value = last - first, items = (first..ActionBarSlot.size(bar)).map(Int::toString),
                title = { Text(stringResource(R.string.action_range_last)) }, onItemSelected = { last = first + it })
            Text(stringResource(R.string.action_range_summary, last - first + 1))
        }
    }, confirmButton = { TextButton(onClick = { apply(actionBarRange(bar, first, last)) }) { Text(stringResource(R.string.batch_apply)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } })
}

internal data class RadialSlotDraft(val label: String, val binding: BindingCombo, val icon: String, val actionSlot: Int = 0,
                                    val enemyIndex: Int = 0, val partyIndex: Int = 0) {
    constructor(slot: RadialMenu.Slot?) : this(slot?.label.orEmpty(), slot?.bindingCombo ?: BindingCombo.none(),
        slot?.wowIconKey.orEmpty(), slot?.actionBarSlot ?: 0, slot?.enemyIndex ?: 0, slot?.partyIndex ?: 0)
    fun toSlot() = RadialMenu.Slot(label, binding).also {
        it.wowIconKey = icon; it.actionBarSlot = actionSlot; it.enemyIndex = enemyIndex; it.partyIndex = partyIndex
    }
}

/** Fills the first five slots with the player and party1..party4 (party numbers 1..5), clearing the rest. */
internal fun fillPartySlots(slots: MutableList<RadialSlotDraft>) {
    for (i in slots.indices) slots[i] = RadialSlotDraft(null).copy(partyIndex = if (i < RadialMenu.MAX_PARTY_INDEX) i + 1 else 0)
}

/** Fills the first [count] slots with enemies 1..count in wheel order, so number k sits at the k-th wedge. */
internal fun fillEnemySlots(slots: MutableList<RadialSlotDraft>, count: Int) {
    for (i in slots.indices) slots[i] = RadialSlotDraft(null).copy(enemyIndex = if (i < count) i + 1 else 0)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SlotSetting(
    index: Int,
    label: String,
    binding: BindingCombo,
    iconKey: String,
    actionSlot: Int,
    enemyIndex: Int,
    partyIndex: Int,
    onEditAction: () -> Unit,
    onEditEnemy: () -> Unit,
    onEditParty: () -> Unit,
    count: Int,
    onMove: (Int) -> Unit,
    onEditIcon: () -> Unit,
    onLabelChange: (String) -> Unit,
    onEditBinding: () -> Unit,
) {
    val bindingText = when {
        enemyIndex > 0 -> RadialMenu.enemyLabel(enemyIndex)
        partyIndex > 0 -> RadialMenu.partyLabel(partyIndex)
        actionSlot > 0 -> app.gamenative.actionbar.ActionBarSlot.label(actionSlot)
        binding.isEmpty -> stringResource(R.string.not_set)
        else -> binding.toString()
    }
    val tileColors = if (index % 2 == 0) settingsTileColorsAlt() else settingsTileColors()
    val context = LocalContext.current
    val image = remember(context, iconKey) {
        if (iconKey.isEmpty()) null else WowButtonIcons.bitmap(context, iconKey)?.asImageBitmap()
    }
    // One Column per slot so the binding row is never covered by the next SettingsMenuLink tile,
    // and reorder arrows stay on-screen (not trapped past a horizontalScroll edge).
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        SettingsMenuLink(
            colors = tileColors,
            title = { Text(stringResource(R.string.radial_menu_slot_title, index + 1)) },
            subtitle = { Text(stringResource(R.string.radial_menu_slot_binding_summary, bindingText)) },
            action = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NoExtractOutlinedTextField(
                        value = label,
                        onValueChange = onLabelChange,
                        modifier = Modifier.width(96.dp),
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
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            TextButton(
                onClick = onEditAction,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) { Text(SLOT_BIND_ACTION, style = MaterialTheme.typography.bodyMedium) }
            TextButton(
                onClick = onEditEnemy,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) { Text(SLOT_BIND_ENEMY, style = MaterialTheme.typography.bodyMedium) }
            TextButton(
                onClick = onEditParty,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) { Text(SLOT_BIND_PARTY, style = MaterialTheme.typography.bodyMedium) }
            if (actionSlot == 0 && enemyIndex == 0 && partyIndex == 0) {
                TextButton(
                    onClick = onEditIcon,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    if (image != null) {
                        Image(image, null, Modifier.size(30.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(R.string.wow_button_icon), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
