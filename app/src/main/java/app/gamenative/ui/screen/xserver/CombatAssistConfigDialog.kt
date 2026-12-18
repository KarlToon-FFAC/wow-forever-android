package app.gamenative.ui.screen.xserver

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import app.gamenative.ui.util.SnackbarManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.actionbar.ActionBarSlot
import app.gamenative.actionbar.ActionBarSync
import app.gamenative.actionbar.PowerType
import app.gamenative.combat.AuraMatchType
import app.gamenative.combat.AuraScope
import app.gamenative.combat.AutoTargetMode
import app.gamenative.combat.EngageRangePreset
import app.gamenative.combat.PostKillBehavior
import app.gamenative.combat.CombatActionSpec
import app.gamenative.combat.CombatAssistController
import app.gamenative.combat.CombatCondition
import app.gamenative.combat.CombatProfile
import app.gamenative.combat.CombatProfileJson
import app.gamenative.combat.CombatProfileTemplates
import app.gamenative.combat.CombatRule
import app.gamenative.combat.CompareOp
import app.gamenative.combat.RuleExecutionMode
import app.gamenative.combat.SequenceConfig
import app.gamenative.ui.theme.PluviaTheme

@Composable
internal fun CombatAssistConfigDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { CombatAssistController.profileStore(context) }
    val liveCharacter by ActionBarSync.character.collectAsState()
    val uiState by CombatAssistController.uiState.collectAsState()

    var profiles by remember { mutableStateOf(store.listProfiles()) }
    var editingProfile by remember {
        mutableStateOf(
            profiles.firstOrNull { it.id == uiState.activeProfileId } ?: store.resolveForCharacter(liveCharacter),
        )
    }
    var boundProfileId by remember(liveCharacter) { mutableStateOf(store.boundProfileId(liveCharacter)) }

    var editingRuleIndex by remember { mutableStateOf<Int?>(null) }
    var showJsonDialog by remember { mutableStateOf(false) }

    fun persist(updated: CombatProfile) {
        editingProfile = updated
        store.saveProfile(updated)
        profiles = store.listProfiles()
        CombatAssistController.setActiveProfile(updated)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.92f),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "半自动输出辅助配置",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "可在按键布局中绑定「输出辅助（单按）」「锁定连发」或「自动接敌打怪（开关）」",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "关闭")
                    }
                }
                HorizontalDivider()

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Profile selector chips
                    Text("方案列表", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        profiles.forEach { p ->
                            val selected = p.id == editingProfile.id
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (selected) PluviaTheme.colors.accentPurple.copy(alpha = 0.22f)
                                        else MaterialTheme.colorScheme.surfaceVariant,
                                    )
                                    .border(
                                        1.dp,
                                        if (selected) PluviaTheme.colors.accentPurple else Color.Transparent,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .clickable {
                                        editingProfile = p
                                        CombatAssistController.setActiveProfile(p)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = p.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val copy = CombatProfileTemplates.generalStarter().copy(
                                    id = "profile_${System.currentTimeMillis()}",
                                    name = "新建方案 ${profiles.size + 1}",
                                )
                                persist(copy)
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("新建")
                        }
                        OutlinedButton(
                            onClick = { showJsonDialog = true },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("JSON 导入/导出")
                        }
                        if (profiles.size > 1) {
                            OutlinedButton(
                                onClick = {
                                    store.deleteProfile(editingProfile.id)
                                    profiles = store.listProfiles()
                                    editingProfile = store.activeProfile()
                                    CombatAssistController.setActiveProfile(editingProfile)
                                    boundProfileId = store.boundProfileId(liveCharacter)
                                },
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "删除方案", modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    // Per-character auto-binding
                    SectionCard(title = "角色自动绑定") {
                        val ch = liveCharacter
                        if (ch == null) {
                            Text(
                                text = "进入游戏世界后将自动识别角色，可在此将当前方案绑定到该角色。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val isBoundHere = boundProfileId == editingProfile.id
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "当前角色：${ch.name}（${ch.realm}）",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = if (isBoundHere) "已自动绑定此方案" else "开启后切换到该角色将自动加载本方案",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = isBoundHere,
                                    onCheckedChange = { bind ->
                                        if (bind) {
                                            store.bindCharacter(ch, editingProfile.id)
                                            boundProfileId = editingProfile.id
                                        } else {
                                            store.unbindCharacter(ch)
                                            boundProfileId = null
                                        }
                                    },
                                )
                            }
                        }
                    }

                    // Global profile settings
                    SectionCard(title = "全局参数") {
                        OutlinedTextField(
                            value = editingProfile.name,
                            onValueChange = { persist(editingProfile.copy(name = it)) },
                            label = { Text("方案名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("无目标自动选敌", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AutoTargetMode.entries.forEach { m ->
                                SelectChip(
                                    label = m.displayName,
                                    selected = editingProfile.autoTargetMode == m,
                                    onClick = { persist(editingProfile.copy(autoTargetMode = m)) },
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("最小触发间隔（防刷屏）", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(100L, 150L, 180L, 250L, 400L).forEach { ms ->
                                SelectChip(
                                    label = "${ms}ms",
                                    selected = editingProfile.globalMinIntervalMs == ms,
                                    onClick = { persist(editingProfile.copy(globalMinIntervalMs = ms)) },
                                )
                            }
                        }
                        ToggleRow(
                            label = "施法/引导时自动暂停",
                            checked = editingProfile.pauseWhileCasting,
                            onCheckedChange = { persist(editingProfile.copy(pauseWhileCasting = it)) },
                        )
                        ToggleRow(
                            label = "锁定连发仅在战斗中生效",
                            checked = editingProfile.continuousOnlyInCombat,
                            onCheckedChange = { persist(editingProfile.copy(continuousOnlyInCombat = it)) },
                        )
                    }

                    // Auto-Engage Combat settings
                    SectionCard(title = "一键自动接敌打怪") {
                        val ae = editingProfile.autoEngage
                        Text(
                            text = "一键自动选敌 → 靠近至有效射程（含转向与绕障）→ 停步按当前策略输出；再按一次或手动移动立即停止",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("接敌距离预设（近战 / 远程）", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            EngageRangePreset.entries.forEach { preset ->
                                SelectChip(
                                    label = preset.displayName,
                                    selected = ae.engageDistanceYards == preset.yards,
                                    onClick = {
                                        persist(editingProfile.copy(autoEngage = ae.copy(engageDistanceYards = preset.yards)))
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = ae.engageDistanceYards.toString(),
                                onValueChange = { raw ->
                                    val v = raw.filter { it.isDigit() }.toIntOrNull()
                                    if (v != null && v in 2..45) {
                                        persist(editingProfile.copy(autoEngage = ae.copy(engageDistanceYards = v)))
                                    }
                                },
                                label = { Text("自定义接敌距离(2-45码)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = ae.rangeCheckSlotId.toString(),
                                onValueChange = { raw ->
                                    val v = raw.filter { it.isDigit() }.toIntOrNull()
                                    if (v != null && v in 0..106) {
                                        persist(editingProfile.copy(autoEngage = ae.copy(rangeCheckSlotId = v)))
                                    }
                                },
                                label = { Text("测距格号(0=自动)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("击杀当前目标后行为", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PostKillBehavior.entries.forEach { behavior ->
                                SelectChip(
                                    label = behavior.displayName,
                                    selected = ae.postKillBehavior == behavior,
                                    onClick = {
                                        persist(editingProfile.copy(autoEngage = ae.copy(postKillBehavior = behavior)))
                                    },
                                )
                            }
                        }
                        ToggleRow(
                            label = "优先接正在打自己的怪",
                            checked = ae.preferAttackingPlayer,
                            onCheckedChange = {
                                persist(editingProfile.copy(autoEngage = ae.copy(preferAttackingPlayer = it)))
                            },
                        )
                        ToggleRow(
                            label = "靠近受阻时自动跳越与侧向绕障",
                            checked = ae.obstacleAvoidanceEnabled,
                            onCheckedChange = {
                                persist(editingProfile.copy(autoEngage = ae.copy(obstacleAvoidanceEnabled = it)))
                            },
                        )
                    }

                    // Rules list
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "输出规则（按从上到下优先级评估）",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(
                            onClick = {
                                val next = CombatRule(
                                    id = "rule_${System.currentTimeMillis()}",
                                    name = "新规则 ${editingProfile.rules.size + 1}",
                                    action = CombatActionSpec.ActionBarSlot(1),
                                )
                                persist(editingProfile.copy(rules = editingProfile.rules + next))
                                editingRuleIndex = editingProfile.rules.lastIndex
                            },
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("添加规则")
                        }
                    }

                    editingProfile.rules.forEachIndexed { idx, rule ->
                        RuleRowCard(
                            index = idx,
                            total = editingProfile.rules.size,
                            rule = rule,
                            onToggle = { enabled ->
                                val list = editingProfile.rules.toMutableList()
                                list[idx] = rule.copy(enabled = enabled)
                                persist(editingProfile.copy(rules = list))
                            },
                            onMoveUp = {
                                if (idx > 0) {
                                    val list = editingProfile.rules.toMutableList()
                                    val tmp = list[idx - 1]
                                    list[idx - 1] = list[idx]
                                    list[idx] = tmp
                                    persist(editingProfile.copy(rules = list))
                                }
                            },
                            onMoveDown = {
                                if (idx < editingProfile.rules.lastIndex) {
                                    val list = editingProfile.rules.toMutableList()
                                    val tmp = list[idx + 1]
                                    list[idx + 1] = list[idx]
                                    list[idx] = tmp
                                    persist(editingProfile.copy(rules = list))
                                }
                            },
                            onEdit = { editingRuleIndex = idx },
                            onDelete = {
                                val list = editingProfile.rules.toMutableList()
                                list.removeAt(idx)
                                persist(editingProfile.copy(rules = list))
                            },
                        )
                    }
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (uiState.continuousEnabled) "连发状态：运行中" else "连发状态：已停止",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.continuousEnabled) PluviaTheme.colors.accentPurple
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = PluviaTheme.colors.accentPurple),
                    ) {
                        Text("完成")
                    }
                }
            }
        }
    }

    val ruleIdx = editingRuleIndex
    if (ruleIdx != null && ruleIdx in editingProfile.rules.indices) {
        RuleEditorDialog(
            initial = editingProfile.rules[ruleIdx],
            onDismiss = { editingRuleIndex = null },
            onSave = { updated ->
                val list = editingProfile.rules.toMutableList()
                list[ruleIdx] = updated
                persist(editingProfile.copy(rules = list))
                editingRuleIndex = null
            },
        )
    }

    if (showJsonDialog) {
        JsonImportExportDialog(
            profile = editingProfile,
            onDismiss = { showJsonDialog = false },
            onImported = { imported ->
                persist(imported)
                showJsonDialog = false
                SnackbarManager.show("已导入方案：${imported.name}")
            },
        )
    }
}

@Composable
private fun RuleRowCard(
    index: Int,
    total: Int,
    rule: CombatRule,
    onToggle: (Boolean) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "#${index + 1} ${rule.name}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val modeSummary = if (rule.mode == RuleExecutionMode.SEQUENCE) {
                        "序列（${rule.sequence?.steps?.size ?: 0}步）"
                    } else {
                        actionSummary(rule.action)
                    }
                    Text(
                        text = "$modeSummary · ${rule.conditions.size} 个条件" +
                            if (rule.minIntervalMs > 0) " · 间隔 ${rule.minIntervalMs}ms" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                IconButton(onClick = onMoveUp, enabled = index > 0, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.ArrowUpward, contentDescription = "上移", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onMoveDown, enabled = index < total - 1, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.ArrowDownward, contentDescription = "下移", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "编辑", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun RuleEditorDialog(
    initial: CombatRule,
    onDismiss: () -> Unit,
    onSave: (CombatRule) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var mode by remember { mutableStateOf(initial.mode) }
    var minIntervalText by remember { mutableStateOf(initial.minIntervalMs.toString()) }
    var singleSlotText by remember {
        mutableStateOf(
            ((initial.action as? CombatActionSpec.ActionBarSlot)?.slotId ?: 1).toString(),
        )
    }
    val seqSlots = remember {
        mutableStateListOf<Int>().apply {
            val steps = initial.sequence?.steps?.mapNotNull { (it as? CombatActionSpec.ActionBarSlot)?.slotId }
            if (!steps.isNullOrEmpty()) addAll(steps) else addAll(listOf(1, 2, 3))
        }
    }
    var seqSkipNotReady by remember { mutableStateOf(initial.sequence?.skipIfNotReady ?: true) }
    var seqResetCombat by remember { mutableStateOf(initial.sequence?.resetOnCombatEnd ?: true) }
    var seqResetTarget by remember { mutableStateOf(initial.sequence?.resetOnTargetChange ?: false) }

    val conditions = remember { mutableStateListOf<CombatCondition>().apply { addAll(initial.conditions) } }
    var newCondType by remember { mutableIntStateOf(0) }
    var newCondOp by remember { mutableStateOf(CompareOp.LTE) }
    var newCondValue by remember { mutableStateOf("35") }
    var newAuraName by remember { mutableStateOf("") }
    var newAuraScope by remember { mutableStateOf(AuraScope.PLAYER_BUFF) }
    var newAuraPresent by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("编辑规则", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("规则名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RuleExecutionMode.entries.forEach { m ->
                            SelectChip(
                                label = m.displayName,
                                selected = mode == m,
                                onClick = { mode = m },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = minIntervalText,
                        onValueChange = { minIntervalText = it.filter(Char::isDigit) },
                        label = { Text("规则最小间隔（ms，0=仅用全局）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (mode == RuleExecutionMode.SINGLE_ACTION) {
                        OutlinedTextField(
                            value = singleSlotText,
                            onValueChange = { singleSlotText = it.filter(Char::isDigit) },
                            label = { Text("动作条格号（1..106）") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text("序列步骤（动作条格号）", style = MaterialTheme.typography.labelMedium)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            seqSlots.forEachIndexed { i, slot ->
                                SelectChip(
                                    label = "#${i + 1}: 格$slot ×",
                                    selected = true,
                                    onClick = { if (seqSlots.size > 1) seqSlots.removeAt(i) },
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            var addStepText by remember { mutableStateOf("1") }
                            OutlinedTextField(
                                value = addStepText,
                                onValueChange = { addStepText = it.filter(Char::isDigit) },
                                label = { Text("添加格号") },
                                singleLine = true,
                                modifier = Modifier.width(120.dp),
                            )
                            OutlinedButton(onClick = {
                                val s = ActionBarSlot.valid(addStepText.toIntOrNull() ?: 0)
                                if (s != 0) seqSlots.add(s)
                            }) { Text("加入序列") }
                        }
                        ToggleRow("未就绪自动跳过到下一步", seqSkipNotReady) { seqSkipNotReady = it }
                        ToggleRow("脱战重置序列", seqResetCombat) { seqResetCombat = it }
                        ToggleRow("切目标重置序列", seqResetTarget) { seqResetTarget = it }
                    }

                    HorizontalDivider()
                    Text("触发条件（全部满足时生效）", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    conditions.forEachIndexed { i, cond ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(conditionSummary(cond), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            IconButton(onClick = { conditions.removeAt(i) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Delete, contentDescription = "移除条件", modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    val condTypes = listOf("玩家血量%", "目标血量%", "蓝/能/怒%", "附近敌人数", "Buff/Debuff", "需要目标")
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        condTypes.forEachIndexed { idx, label ->
                            SelectChip(label = label, selected = newCondType == idx, onClick = { newCondType = idx })
                        }
                    }
                    when (newCondType) {
                        0, 1, 2, 3 -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                listOf(CompareOp.LTE, CompareOp.GTE).forEach { op ->
                                    SelectChip(label = op.symbol, selected = newCondOp == op, onClick = { newCondOp = op })
                                }
                                OutlinedTextField(
                                    value = newCondValue,
                                    onValueChange = { newCondValue = it.filter(Char::isDigit) },
                                    label = { Text(if (newCondType == 3) "敌人数" else "百分比") },
                                    singleLine = true,
                                    modifier = Modifier.width(100.dp),
                                )
                                OutlinedButton(onClick = {
                                    val v = (newCondValue.toIntOrNull() ?: 0).coerceIn(0, if (newCondType == 3) 40 else 100)
                                    val added = when (newCondType) {
                                        0 -> CombatCondition.PlayerHp(newCondOp, v)
                                        1 -> CombatCondition.TargetHp(newCondOp, v)
                                        2 -> CombatCondition.PlayerResource(newCondOp, v)
                                        else -> CombatCondition.EnemyCount(newCondOp, v)
                                    }
                                    conditions.add(added)
                                }) { Text("添加") }
                            }
                        }
                        4 -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AuraScope.entries.forEach { sc ->
                                    SelectChip(label = sc.displayName, selected = newAuraScope == sc, onClick = { newAuraScope = sc })
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Checkbox(checked = newAuraPresent, onCheckedChange = { newAuraPresent = it })
                                Text(if (newAuraPresent) "要求存在" else "要求缺失（用于补 Buff/DOT）", style = MaterialTheme.typography.bodySmall)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = newAuraName,
                                    onValueChange = { newAuraName = it },
                                    label = { Text("法术 ID 或名称") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedButton(onClick = {
                                    val raw = newAuraName.trim()
                                    if (raw.isNotEmpty()) {
                                        val asId = raw.toIntOrNull()
                                        if (asId != null && asId > 0) {
                                            conditions.add(CombatCondition.Aura(newAuraScope, AuraMatchType.SPELL_ID, spellId = asId, present = newAuraPresent))
                                        } else {
                                            conditions.add(CombatCondition.Aura(newAuraScope, AuraMatchType.NAME, auraName = raw, present = newAuraPresent))
                                        }
                                        newAuraName = ""
                                    }
                                }) { Text("添加") }
                            }
                        }
                        5 -> {
                            OutlinedButton(onClick = {
                                conditions.add(CombatCondition.HasTarget(expected = true, requireAttackable = true))
                            }) { Text("添加「需要可攻击目标」") }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        val slot = ActionBarSlot.valid(singleSlotText.toIntOrNull() ?: 1).let { if (it == 0) 1 else it }
                        val seq = if (mode == RuleExecutionMode.SEQUENCE) {
                            SequenceConfig(
                                steps = seqSlots.map { CombatActionSpec.ActionBarSlot(it) },
                                resetOnCombatEnd = seqResetCombat,
                                resetOnTargetChange = seqResetTarget,
                                skipIfNotReady = seqSkipNotReady,
                                loop = true,
                            )
                        } else null
                        onSave(
                            initial.copy(
                                name = name.trim().ifEmpty { initial.name },
                                mode = mode,
                                minIntervalMs = (minIntervalText.toLongOrNull() ?: 0L).coerceIn(0L, 600_000L),
                                action = CombatActionSpec.ActionBarSlot(slot),
                                sequence = seq,
                                conditions = conditions.toList(),
                            ),
                        )
                    }) { Text("保存") }
                }
            }
        }
    }
}

@Composable
private fun JsonImportExportDialog(
    profile: CombatProfile,
    onDismiss: () -> Unit,
    onImported: (CombatProfile) -> Unit,
) {
    val context = LocalContext.current
    var jsonText by remember(profile) { mutableStateOf(CombatProfileJson.export(profile)) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("JSON 导入 / 导出", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = "可直接复制当前方案 JSON 分享，或粘贴他人的 JSON 点击导入。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = jsonText,
                    onValueChange = {
                        jsonText = it
                        errorMsg = null
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
                if (errorMsg != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = errorMsg!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    OutlinedButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("CombatAssistProfile", jsonText))
                        SnackbarManager.show("已复制 JSON 到剪贴板")
                    }) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("复制")
                    }
                    Row {
                        TextButton(onClick = onDismiss) { Text("取消") }
                        Spacer(Modifier.width(6.dp))
                        Button(onClick = {
                            when (val parsed = CombatProfileJson.import(jsonText)) {
                                is CombatProfileJson.ParseResult.Success -> onImported(parsed.profile)
                                is CombatProfileJson.ParseResult.Error -> errorMsg = parsed.message
                            }
                        }) { Text("验证并导入") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun SelectChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (selected) PluviaTheme.colors.accentPurple.copy(alpha = 0.24f)
                else MaterialTheme.colorScheme.surfaceVariant,
            )
            .border(
                1.dp,
                if (selected) PluviaTheme.colors.accentPurple else Color.Transparent,
                RoundedCornerShape(6.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun actionSummary(spec: CombatActionSpec): String = when (spec) {
    is CombatActionSpec.ActionBarSlot -> ActionBarSlot.label(spec.slotId)
    is CombatActionSpec.KeyCombo -> "按键：${spec.bindingNames.joinToString("+")}"
    is CombatActionSpec.TargetEnemy -> "选敌：${spec.mode.displayName}"
    is CombatActionSpec.Extension -> "扩展动作：${spec.kind}"
}

private fun conditionSummary(c: CombatCondition): String = when (c) {
    is CombatCondition.PlayerHp -> "玩家血量 ${c.op.symbol} ${c.percent}%"
    is CombatCondition.TargetHp -> "目标血量 ${c.op.symbol} ${c.percent}%"
    is CombatCondition.PlayerResource -> "${c.powerType?.displayName ?: "资源"} ${c.op.symbol} ${c.percent}%"
    is CombatCondition.SecondaryResource -> "副资源/连击点 ${c.op.symbol} ${c.value}"
    is CombatCondition.Aura -> {
        val target = if (c.matchType == AuraMatchType.SPELL_ID) "ID:${c.spellId}" else c.auraName
        val state = if (c.present) "存在" else "缺失"
        "${c.scope.displayName}「$target」$state"
    }
    is CombatCondition.EnemyCount -> "附近敌人数 ${c.op.symbol} ${c.count}"
    is CombatCondition.SlotReady -> "${ActionBarSlot.label(c.slotId)} 就绪"
    is CombatCondition.InCombat -> if (c.expected) "战斗中" else "非战斗中"
    is CombatCondition.HasTarget -> if (c.expected) "有可攻击目标" else "无目标"
}
