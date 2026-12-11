package app.gamenative.ui.component.dialog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.R
import app.gamenative.actionbar.ActionBarSlot
import app.gamenative.actionbar.PartyMonitorFace
import app.gamenative.ui.component.NoExtractOutlinedTextField
import app.gamenative.ui.component.settings.SettingsListDropdown
import app.gamenative.ui.component.settings.SettingsTextField
import app.gamenative.ui.theme.settingsTileColors
import app.gamenative.ui.theme.settingsTileColorsAlt
import app.gamenative.ui.util.SnackbarManager
import com.alorma.compose.settings.ui.SettingsMenuLink
import com.alorma.compose.settings.ui.SettingsSwitch
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.ControlLayer
import com.winlator.inputcontrols.RadialMenu
import com.winlator.widget.InputControlsView
import java.util.Locale
import kotlin.math.roundToInt

internal fun ControlLayer.labelResource(): Int = when (this) {
    ControlLayer.SHARED -> R.string.control_layer_shared
    ControlLayer.BASE -> R.string.control_layer_base
    ControlLayer.A -> R.string.control_layer_a
    ControlLayer.B -> R.string.control_layer_b
    ControlLayer.C -> R.string.control_layer_c
    ControlLayer.D -> R.string.control_layer_d
}

private fun bindingShortLabel(binding: Binding?): String = bindingShortLabelText(binding?.toString())
private fun bindingShortLabel(bindingCombo: BindingCombo?): String = bindingShortLabelText(bindingCombo?.toString())
private fun bindingShortLabelText(value: String?): String = value.orEmpty()
    .replace("NUMPAD ", "NP")
    .replace("BUTTON ", "")
    .replace("SHOW KEYBOARD", "KEY")

private enum class EditorTab(val title: String) {
    FUNCTION("功能与绑定"),
    FEEL("触发与手感"),
    APPEARANCE("尺寸与外观"),
}

private enum class ButtonActionMode(val title: String) {
    KEY("按键/宏"),
    ACTION_BAR("动作条"),
    RADIAL_MENU("径向菜单"),
}

private enum class ColorTarget(val title: String) {
    STROKE("边框/文字"),
    FILL("背景填充"),
    ACTIVE("按下高亮"),
}

/**
 * Compact 3-tab element configuration dialog combining function/bindings, trigger feel,
 * and unified appearance controls without sprawling vertical boilerplate.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ElementEditorDialog(
    element: ControlElement,
    view: InputControlsView,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val context = LocalContext.current
    val types = remember { ControlElement.Type.values() }

    val originalScale by remember { mutableFloatStateOf(element.scale) }
    val originalText by remember { mutableStateOf(element.text) }
    val originalType by remember { mutableStateOf(element.type) }
    val originalShape by remember { mutableStateOf(element.shape) }
    val originalLayers = remember(element) { element.controlLayers }
    val originalModeShiftTarget = remember(element) { element.modeShiftTarget }
    val originalPartyLayout = remember(element) { element.partyMonitorLayout }
    val originalPartyShowSelf = remember(element) { element.isPartyMonitorShowSelf }
    val originalEnemyLayout = remember(element) { element.enemyMonitorLayout }
    val originalEnemyMaxCount = remember(element) { element.enemyMonitorMaxCount }
    val originalActionSlot = remember(element) { element.actionBarSlot }
    val originalWowIconKey = remember(element) { element.wowIconKey }
    val originalShowIconLabel = remember(element) { element.showIconLabel }
    val originalIconLabelScale = remember(element) { element.iconLabelScale }
    val originalBindings by remember {
        mutableStateOf((0 until element.bindingCount).map { element.getBindingComboAt(it) })
    }

    var onRelease by remember(element) { mutableStateOf(element.isActivateOnRelease) }
    var autoRepeat by remember(element) { mutableStateOf(element.isAutoRepeatEnabled) }
    var autoRepeatLockMode by remember(element) { mutableStateOf(element.autoRepeatLockMode) }
    var autoRepeatSeconds by remember(element) { mutableFloatStateOf(element.autoRepeatIntervalMs / 1000f) }
    var actionSlot by remember(element) { mutableIntStateOf(element.actionBarSlot) }
    var choosingAction by remember(element) { mutableStateOf(false) }
    var wowIconKey by remember(element) { mutableStateOf(element.wowIconKey) }
    var showIconLabel by remember(element) { mutableStateOf(element.showIconLabel) }
    var iconLabelScale by remember(element) { mutableFloatStateOf(element.iconLabelScale) }
    var sensitivity by remember(element) { mutableFloatStateOf(element.touchpadSensitivity) }
    var deadzoneX by remember(element) { mutableFloatStateOf(element.stickDeadzoneX) }
    var deadzoneY by remember(element) { mutableFloatStateOf(element.stickDeadzoneY) }
    var stickX by remember(element) { mutableFloatStateOf(element.stickSensitivityX) }
    var stickY by remember(element) { mutableFloatStateOf(element.stickSensitivityY) }
    var choosingWowIcon by remember(element) { mutableStateOf(false) }
    var controlLayers by remember(element) { mutableStateOf<Set<ControlLayer>>(originalLayers) }
    var targetLayer by remember(element) { mutableStateOf(element.modeShiftTarget) }
    var radialMenuId by remember(element) { mutableStateOf(element.radialMenuId) }
    var menus by remember(element) { mutableStateOf(view.profile?.radialMenus.orEmpty().toList()) }
    var menuListEdited by remember(element) { mutableStateOf(false) }
    var editingMenu by remember(element) { mutableStateOf<RadialMenu?>(null) }
    var partyLayout by remember(element) { mutableIntStateOf(element.partyMonitorLayout) }
    var partyShowSelf by remember(element) { mutableStateOf(element.isPartyMonitorShowSelf) }
    var enemyLayout by remember(element) { mutableIntStateOf(element.enemyMonitorLayout) }
    var enemyMaxCount by remember(element) { mutableIntStateOf(element.enemyMonitorMaxCount) }

    val defaultMenuId = view.profile?.defaultRadialMenu?.id ?: RadialMenu.DEFAULT_ID
    val selectedMenu = if (radialMenuId == RadialMenu.DEFAULT_ID) menus.find { it.id == defaultMenuId }
        else menus.find { it.id == radialMenuId }

    var hasUnsavedChanges by remember { mutableStateOf(false) }
    var showExitConfirmation by remember { mutableStateOf(false) }

    val initialDisplayText = remember(element) {
        val customText = element.text
        if (!customText.isNullOrEmpty()) customText
        else {
            val binding = element.getBindingComboAt(0)
            if (!binding.isEmpty) {
                var text = bindingShortLabel(binding)
                if (text.length > 7) {
                    val sb = StringBuilder()
                    for (part in text.split(" ")) {
                        if (part.isNotEmpty() && part != "+" && part != "->") sb.append(part[0])
                    }
                    text = (if (binding.primaryBinding.isMouse) "M" else "") + sb
                }
                text
            } else ""
        }
    }

    var currentScale by remember { mutableFloatStateOf(element.scale) }
    var currentText by remember { mutableStateOf(initialDisplayText) }
    var currentTextEdited by remember { mutableStateOf(false) }
    var bindingSlotToEdit by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var bindingsRefreshKey by remember { mutableIntStateOf(0) }
    var currentTypeIndex by remember { mutableIntStateOf(element.type.ordinal) }
    var currentShape by remember { mutableStateOf(element.shape) }
    var showSizeAdjuster by remember { mutableStateOf(false) }

    val movementTypeOptions = listOf("wasd", "arrow_keys", "gamepad_left_stick")
    val movementTypeLabels = listOf(
        stringResource(R.string.movement_wasd),
        stringResource(R.string.movement_arrow_keys),
        stringResource(R.string.movement_gamepad_left_stick),
    )
    val lookTypeOptions = listOf("mouse", "gamepad_right_stick")
    val lookTypeLabels = listOf(
        stringResource(R.string.look_type_mouse),
        stringResource(R.string.look_type_gamepad_right_stick),
    )
    var currentMovementTypeIndex by remember { mutableIntStateOf(movementTypeOptions.indexOf(element.shooterMovementType).coerceAtLeast(0)) }
    var currentLookTypeIndex by remember { mutableIntStateOf(lookTypeOptions.indexOf(element.shooterLookType).coerceAtLeast(0)) }
    var currentLookSensitivity by remember { mutableFloatStateOf(element.shooterLookSensitivity) }
    var currentJoystickSize by remember { mutableFloatStateOf(element.shooterJoystickSize) }
    val originalMovementType by remember { mutableStateOf(element.shooterMovementType) }
    val originalLookType by remember { mutableStateOf(element.shooterLookType) }
    val originalLookSensitivity by remember { mutableFloatStateOf(element.shooterLookSensitivity) }
    val originalJoystickSize by remember { mutableFloatStateOf(element.shooterJoystickSize) }

    val rangeTypes = listOf(
        ControlElement.Range.FROM_A_TO_Z,
        ControlElement.Range.FROM_0_TO_9,
        ControlElement.Range.FROM_F1_TO_F12,
    )
    val rangeTypeLabels = listOf(
        stringResource(R.string.range_a_to_z),
        stringResource(R.string.range_1_to_0),
        stringResource(R.string.range_f1_to_f12),
    )
    var currentRangeTypeIndex by remember { mutableIntStateOf(rangeTypes.indexOf(element.range).coerceAtLeast(0)) }
    var currentOrientation by remember { mutableIntStateOf(element.orientation.toInt()) }
    var currentVisibleSegments by remember { mutableIntStateOf(element.bindingCount) }
    var currentScrollLocked by remember { mutableStateOf(element.isScrollLocked) }
    val originalRange by remember { mutableStateOf(element.range) }
    val originalOrientation by remember { mutableIntStateOf(element.orientation.toInt()) }
    val originalVisibleSegments by remember { mutableIntStateOf(element.bindingCount) }
    val originalScrollLocked by remember { mutableStateOf(element.isScrollLocked) }

    var currentToggleSwitch by remember { mutableStateOf(element.isToggleSwitch) }
    val originalToggleSwitch by remember { mutableStateOf(element.isToggleSwitch) }
    var currentButtonColor by remember { mutableIntStateOf(element.buttonColor) }
    var currentButtonColorText by remember { mutableStateOf(rgbToHex(element.buttonColor)) }
    var currentButtonFillColor by remember { mutableIntStateOf(element.buttonFillColor) }
    var currentButtonFillColorText by remember {
        mutableStateOf(if (element.buttonFillColor < 0) "" else rgbToHex(element.buttonFillColor))
    }
    var currentButtonActiveColor by remember { mutableIntStateOf(element.buttonActiveColor) }
    var currentButtonActiveColorCustom by remember { mutableStateOf(element.hasCustomButtonActiveColor()) }
    var currentButtonActiveColorText by remember { mutableStateOf(rgbToHex(element.buttonActiveColor)) }
    var currentButtonOpacityInherited by remember { mutableStateOf(element.buttonOpacity < 0f) }
    var currentButtonOpacity by remember {
        mutableFloatStateOf(if (element.buttonOpacity >= 0f) element.buttonOpacity else view.overlayOpacity)
    }
    var currentButtonStrokeScale by remember { mutableFloatStateOf(element.buttonStrokeScale) }
    var currentLookThrough by remember { mutableStateOf(element.lookThroughSetting) }
    var currentLegacyShooterLookThrough by remember { mutableStateOf(element.shooterLookThroughSetting) }
    val originalControlAppearances by remember {
        mutableStateOf(view.profile?.elements?.associateWith { ControlAppearance.capture(it) }.orEmpty())
    }

    val selectedType = types[currentTypeIndex]
    val hasFeelTab = selectedType == ControlElement.Type.BUTTON ||
        selectedType == ControlElement.Type.STICK ||
        selectedType == ControlElement.Type.SHOOTER_MODE ||
        selectedType == ControlElement.Type.RANGE_BUTTON ||
        element.usesTouchpadSurface()
    val visibleTabs = remember(hasFeelTab) {
        if (hasFeelTab) listOf(EditorTab.FUNCTION, EditorTab.FEEL, EditorTab.APPEARANCE)
        else listOf(EditorTab.FUNCTION, EditorTab.APPEARANCE)
    }
    var selectedTab by remember { mutableStateOf(EditorTab.FUNCTION) }
    LaunchedEffect(visibleTabs) {
        if (selectedTab !in visibleTabs) selectedTab = EditorTab.FUNCTION
    }

    var buttonMode by remember(element) {
        mutableStateOf(
            when {
                element.actionBarSlot > 0 -> ButtonActionMode.ACTION_BAR
                (0..1).any { element.getBindingComboAt(it).contains(Binding.OPEN_RADIAL_MENU) } -> ButtonActionMode.RADIAL_MENU
                else -> ButtonActionMode.KEY
            },
        )
    }
    var activeColorTarget by remember { mutableStateOf(ColorTarget.STROKE) }

    fun applyCurrentControlAppearance() {
        element.setButtonColor(currentButtonColor)
        element.setButtonFillColor(currentButtonFillColor)
        element.setButtonActiveColor(currentButtonActiveColor, currentButtonActiveColorCustom)
        element.setButtonOpacity(
            if (currentButtonOpacityInherited) ControlElement.INHERIT_BUTTON_OPACITY else currentButtonOpacity,
        )
        element.setButtonStrokeScale(currentButtonStrokeScale)
        element.setShooterLookThrough(currentLegacyShooterLookThrough)
        element.lookThroughSetting = currentLookThrough
    }

    fun currentAppearance() = ControlAppearance(
        scale = currentScale,
        color = currentButtonColor,
        activeColor = currentButtonActiveColor,
        activeColorCustom = currentButtonActiveColorCustom,
        opacity = if (currentButtonOpacityInherited) ControlElement.INHERIT_BUTTON_OPACITY else currentButtonOpacity,
        strokeScale = currentButtonStrokeScale,
        lookThrough = currentLookThrough,
        legacyShooterLookThrough = currentLegacyShooterLookThrough,
        fillColor = currentButtonFillColor,
    )

    fun saveChanges() {
        element.setScale(currentScale)
        element.setText(if (!currentTextEdited) originalText else currentText.ifEmpty { null })
        element.isActivateOnRelease = onRelease
        element.isAutoRepeatEnabled = autoRepeat && selectedType == ControlElement.Type.BUTTON
        element.autoRepeatLockMode = autoRepeatLockMode
        element.autoRepeatIntervalMs = (autoRepeatSeconds * 1000f).roundToInt()
        element.actionBarSlot = if (selectedType == ControlElement.Type.BUTTON) actionSlot else 0
        element.wowIconKey = wowIconKey
        element.showIconLabel = showIconLabel
        element.iconLabelScale = iconLabelScale
        element.touchpadSensitivity = sensitivity
        element.setStickDeadzones(deadzoneX, deadzoneY)
        element.setStickSensitivity(stickX, stickY)
        element.partyMonitorLayout = partyLayout
        element.isPartyMonitorShowSelf = partyShowSelf
        element.enemyMonitorLayout = enemyLayout
        element.enemyMonitorMaxCount = enemyMaxCount

        if (element.type != selectedType) {
            element.setTypeWithoutReset(selectedType)
        }
        element.setShape(currentShape)
        if (selectedType == ControlElement.Type.MODE_SHIFT) {
            element.setControlLayer(ControlLayer.SHARED)
        } else if (controlLayers.isNotEmpty()) {
            element.setControlLayers(controlLayers)
        }
        element.modeShiftTarget = targetLayer
        element.radialMenuId = radialMenuId
        if (menuListEdited) view.profile?.setRadialMenus(menus, defaultMenuId)

        if (selectedType == ControlElement.Type.SHOOTER_MODE) {
            element.shooterMovementType = movementTypeOptions[currentMovementTypeIndex]
            element.shooterLookType = lookTypeOptions[currentLookTypeIndex]
            element.shooterLookSensitivity = currentLookSensitivity
            element.shooterJoystickSize = currentJoystickSize
        }
        if (selectedType == ControlElement.Type.RANGE_BUTTON) {
            element.setRange(rangeTypes[currentRangeTypeIndex])
            element.setOrientation(currentOrientation.toByte())
            element.setBindingCount(currentVisibleSegments)
            element.isScrollLocked = currentScrollLocked
        }
        if (selectedType == ControlElement.Type.BUTTON) {
            element.setToggleSwitch(currentToggleSwitch)
        }

        applyCurrentControlAppearance()
        view.reconcileLayerSelection()
        view.profile?.save()
        view.invalidate()
        hasUnsavedChanges = false
    }

    LaunchedEffect(currentScale) {
        element.setScale(currentScale)
        view.invalidate()
    }
    LaunchedEffect(currentText, currentTextEdited) {
        if (currentTextEdited) {
            element.setText(currentText.ifEmpty { null })
            view.invalidate()
        }
    }
    LaunchedEffect(
        currentButtonColor,
        currentButtonFillColor,
        currentButtonActiveColor,
        currentButtonActiveColorCustom,
        currentButtonOpacity,
        currentButtonOpacityInherited,
        currentButtonStrokeScale,
        currentLookThrough,
        currentLegacyShooterLookThrough,
        currentTypeIndex,
    ) {
        applyCurrentControlAppearance()
        view.invalidate()
    }
    LaunchedEffect(currentShape) {
        element.setShape(currentShape)
        view.invalidate()
    }
    LaunchedEffect(partyLayout, partyShowSelf) {
        element.partyMonitorLayout = partyLayout
        element.isPartyMonitorShowSelf = partyShowSelf
        view.invalidate()
    }
    LaunchedEffect(enemyLayout, enemyMaxCount) {
        element.enemyMonitorLayout = enemyLayout
        element.enemyMonitorMaxCount = enemyMaxCount
        view.invalidate()
    }
    LaunchedEffect(showIconLabel, iconLabelScale, actionSlot, wowIconKey, selectedType) {
        element.actionBarSlot = if (selectedType == ControlElement.Type.BUTTON) actionSlot else 0
        element.wowIconKey = wowIconKey
        element.showIconLabel = showIconLabel
        element.iconLabelScale = iconLabelScale
        view.invalidate()
    }

    val layersValid = selectedType == ControlElement.Type.MODE_SHIFT || controlLayers.isNotEmpty()
    val typeNames = types.map {
        when (it) {
            ControlElement.Type.BUTTON -> "普通按钮"
            ControlElement.Type.D_PAD -> "方向十字键"
            ControlElement.Type.RANGE_BUTTON -> "滚动条按钮"
            ControlElement.Type.STICK -> "虚拟摇杆"
            ControlElement.Type.TRACKPAD -> "触控板"
            ControlElement.Type.SHOOTER_MODE -> "动态双摇杆"
            ControlElement.Type.MODE_SHIFT -> "切层按键"
            ControlElement.Type.NOTEBOOK_TOUCHPAD -> "笔记本触摸板"
            ControlElement.Type.MOUSE_WHEEL -> "独立滚轮"
            ControlElement.Type.PARTY_MONITOR -> stringResource(R.string.party_monitor_control)
            ControlElement.Type.ENEMY_MONITOR -> stringResource(R.string.enemy_monitor_control)
        }
    }

    Dialog(
        onDismissRequest = { if (hasUnsavedChanges) showExitConfirmation = true else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true, dismissOnClickOutside = false),
    ) {
        if (showSizeAdjuster) {
            SizeAdjusterOverlay(
                element = element,
                view = view,
                currentScale = currentScale,
                onScaleChange = { currentScale = it; hasUnsavedChanges = true },
                onConfirm = { showSizeAdjuster = false },
                onCancel = {
                    currentScale = originalScale
                    element.setScale(originalScale)
                    view.invalidate()
                    showSizeAdjuster = false
                },
                onReset = {
                    currentScale = 1.0f
                    element.setScale(1.0f)
                    hasUnsavedChanges = true
                    view.invalidate()
                },
            )
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                topBar = {
                    CenterAlignedTopAppBar(
                        title = {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = typeNames.getOrElse(currentTypeIndex) { selectedType.name },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = stringResource(R.string.element_position_size, element.x.toInt(), element.y.toInt(), currentScale),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = { if (hasUnsavedChanges) showExitConfirmation = true else onDismiss() }) {
                                Icon(Icons.Default.Close, stringResource(R.string.close))
                            }
                        },
                        actions = {
                            IconButton(enabled = layersValid, onClick = { saveChanges(); onSave() }) {
                                Icon(Icons.Default.Save, stringResource(R.string.save))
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
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Compact Sticky Header: Live Preview + Type & Layer in one card
                    EditorSectionCard {
                        val isActionBarButton = selectedType == ControlElement.Type.BUTTON && actionSlot > 0
                        val defaultActionSlotLabel = if (actionSlot > 96) "${actionSlot - 96}" else "${(actionSlot - 1) % 12 + 1}"
                        val previewCenterText = if (isActionBarButton) {
                            if (actionSlot > 96) "姿·${actionSlot - 96}" else "${(actionSlot - 1) / 12 + 1}·${(actionSlot - 1) % 12 + 1}"
                        } else {
                            currentText.ifEmpty { bindingShortLabel(element.getBindingAt(0)).ifEmpty { "A" } }
                        }
                        val previewCornerLabel = if (isActionBarButton && showIconLabel) {
                            val custom = if (currentTextEdited || !originalText.isNullOrEmpty()) currentText else ""
                            custom.ifEmpty { defaultActionSlotLabel }
                        } else null
                        ControlAppearancePreview(
                            type = selectedType,
                            text = previewCenterText,
                            shape = currentShape,
                            orientation = currentOrientation,
                            segmentCount = currentVisibleSegments,
                            color = currentButtonColor,
                            activeColor = currentButtonActiveColor,
                            opacity = currentButtonOpacity,
                            strokeScale = currentButtonStrokeScale,
                            fillColor = currentButtonFillColor,
                            cornerLabel = previewCornerLabel,
                            cornerLabelScale = iconLabelScale,
                        )
                        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                            SettingsListDropdown(
                                colors = settingsTileColors(),
                                title = { Text("控件类型", style = MaterialTheme.typography.labelMedium) },
                                value = currentTypeIndex,
                                items = typeNames,
                                onItemSelected = { index ->
                                    val newType = types[index]
                                    currentTypeIndex = index
                                    currentShape = when (newType) {
                                        ControlElement.Type.STICK,
                                        ControlElement.Type.SHOOTER_MODE -> ControlElement.Shape.CIRCLE
                                        ControlElement.Type.MOUSE_WHEEL,
                                        ControlElement.Type.NOTEBOOK_TOUCHPAD,
                                        ControlElement.Type.TRACKPAD,
                                        ControlElement.Type.RANGE_BUTTON,
                                        ControlElement.Type.PARTY_MONITOR,
                                        ControlElement.Type.ENEMY_MONITOR -> ControlElement.Shape.ROUND_RECT
                                        else -> currentShape
                                    }
                                    element.setTypeWithoutReset(newType)
                                    hasUnsavedChanges = true
                                    bindingsRefreshKey++
                                    view.invalidate()
                                },
                            )
                        }
                        if (selectedType != ControlElement.Type.MODE_SHIFT) {
                            ControlLayerMultiPicker(
                                selectedLayers = controlLayers,
                                onLayersChanged = {
                                    controlLayers = it
                                    hasUnsavedChanges = true
                                },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }
                    }

                    // Segmented Tab Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        visibleTabs.forEach { tab ->
                            val active = selectedTab == tab
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(9.dp),
                                color = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                                contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                onClick = { selectedTab = tab },
                            ) {
                                Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = tab.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    // Tab Body
                    when (selectedTab) {
                        EditorTab.FUNCTION -> {
                            when {
                                selectedType == ControlElement.Type.PARTY_MONITOR ||
                                    selectedType == ControlElement.Type.ENEMY_MONITOR -> {
                                    EditorSectionCard("监控面板模式") {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            val partyIdx = types.indexOf(ControlElement.Type.PARTY_MONITOR)
                                            val enemyIdx = types.indexOf(ControlElement.Type.ENEMY_MONITOR)
                                            CompactChoiceChip(
                                                label = "队友监控",
                                                selected = selectedType == ControlElement.Type.PARTY_MONITOR,
                                                onClick = {
                                                    if (partyIdx >= 0 && currentTypeIndex != partyIdx) {
                                                        currentTypeIndex = partyIdx
                                                        currentShape = ControlElement.Shape.ROUND_RECT
                                                        element.setTypeWithoutReset(ControlElement.Type.PARTY_MONITOR)
                                                        hasUnsavedChanges = true
                                                        view.invalidate()
                                                    }
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                            CompactChoiceChip(
                                                label = "敌人监控",
                                                selected = selectedType == ControlElement.Type.ENEMY_MONITOR,
                                                onClick = {
                                                    if (enemyIdx >= 0 && currentTypeIndex != enemyIdx) {
                                                        currentTypeIndex = enemyIdx
                                                        currentShape = ControlElement.Shape.ROUND_RECT
                                                        element.setTypeWithoutReset(ControlElement.Type.ENEMY_MONITOR)
                                                        hasUnsavedChanges = true
                                                        view.invalidate()
                                                    }
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                    if (selectedType == ControlElement.Type.PARTY_MONITOR) {
                                        EditorSectionCard("队友网格配置") {
                                            Text(
                                                text = "网格排列样式",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                            )
                                            val layouts = listOf(
                                                PartyMonitorFace.LAYOUT_GRID_2X3 to "双列网格",
                                                PartyMonitorFace.LAYOUT_VERTICAL_1X5 to "单列纵向",
                                                PartyMonitorFace.LAYOUT_HORIZONTAL_5X1 to "单行横向",
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                layouts.forEach { (id, title) ->
                                                    CompactChoiceChip(
                                                        label = title,
                                                        selected = partyLayout == id,
                                                        onClick = { partyLayout = id; hasUnsavedChanges = true },
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                            }
                                            SettingsSwitch(
                                                colors = settingsTileColors(),
                                                title = { Text("包含自己") },
                                                subtitle = { Text("常驻显示血量百分比、职业颜色与仇恨警戒，点击直接选中") },
                                                state = partyShowSelf,
                                                onCheckedChange = { partyShowSelf = it; hasUnsavedChanges = true },
                                            )
                                        }
                                    } else {
                                        EditorSectionCard("敌人网格配置") {
                                            Text(
                                                text = "网格排列样式",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                            )
                                            val enemyLayouts = listOf(
                                                app.gamenative.actionbar.EnemyMonitorFace.LAYOUT_GRID_2X4 to "双列网格",
                                                app.gamenative.actionbar.EnemyMonitorFace.LAYOUT_GRID_4X2 to "四列网格",
                                                app.gamenative.actionbar.EnemyMonitorFace.LAYOUT_VERTICAL_1X8 to "单列纵向",
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                enemyLayouts.forEach { (id, title) ->
                                                    CompactChoiceChip(
                                                        label = title,
                                                        selected = enemyLayout == id,
                                                        onClick = { enemyLayout = id; hasUnsavedChanges = true },
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Text(
                                                    text = "显示上限 $enemyMaxCount 个",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.width(104.dp),
                                                )
                                                Slider(
                                                    value = enemyMaxCount.toFloat(),
                                                    onValueChange = {
                                                        enemyMaxCount = app.gamenative.actionbar.EnemyMonitorFace.clampMaxCount(it.roundToInt())
                                                        hasUnsavedChanges = true
                                                    },
                                                    valueRange = 1f..app.gamenative.actionbar.EnemyMonitorFace.MAX_DISPLAY_COUNT.toFloat(),
                                                    steps = app.gamenative.actionbar.EnemyMonitorFace.MAX_DISPLAY_COUNT - 2,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            Text(
                                                text = "最多显示 8 个敌人；优先显示 Boss、距离最近与高等级敌人，带仇恨底色与当前目标高亮，点击格子直接选中",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                                selectedType == ControlElement.Type.MODE_SHIFT -> {
                                    EditorSectionCard(stringResource(R.string.mode_shift_target)) {
                                        val targets = listOf(ControlLayer.A, ControlLayer.B, ControlLayer.C, ControlLayer.D)
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            targets.forEach { target ->
                                                CompactChoiceChip(
                                                    label = stringResource(target.labelResource()),
                                                    selected = targetLayer == target,
                                                    onClick = { targetLayer = target; hasUnsavedChanges = true },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                        }
                                        Text(
                                            text = stringResource(R.string.mode_shift_target_hint),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                                selectedType == ControlElement.Type.BUTTON -> {
                                    EditorSectionCard("触发方式") {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            ButtonActionMode.values().forEach { mode ->
                                                CompactChoiceChip(
                                                    label = mode.title,
                                                    selected = buttonMode == mode,
                                                    onClick = {
                                                        buttonMode = mode
                                                        if (mode == ButtonActionMode.RADIAL_MENU &&
                                                            (0..1).none { element.getBindingComboAt(it).contains(Binding.OPEN_RADIAL_MENU) }
                                                        ) {
                                                            actionSlot = 0
                                                            element.setBindingAt(0, Binding.OPEN_RADIAL_MENU)
                                                            hasUnsavedChanges = true
                                                            bindingsRefreshKey++
                                                            view.invalidate()
                                                        } else if (mode == ButtonActionMode.ACTION_BAR && actionSlot == 0) {
                                                            choosingAction = true
                                                        } else if (mode == ButtonActionMode.KEY) {
                                                            if (actionSlot != 0) {
                                                                actionSlot = 0
                                                                hasUnsavedChanges = true
                                                            }
                                                            if ((0..1).any { element.getBindingComboAt(it).contains(Binding.OPEN_RADIAL_MENU) }) {
                                                                element.setBindingAt(0, Binding.NONE)
                                                                hasUnsavedChanges = true
                                                                bindingsRefreshKey++
                                                                view.invalidate()
                                                            }
                                                        }
                                                    },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                        }

                                        when (buttonMode) {
                                            ButtonActionMode.KEY -> key(bindingsRefreshKey) {
                                                for (i in 0..1) {
                                                    val slotLabel = stringResource(if (i == 0) R.string.primary_action else R.string.secondary_action)
                                                    SettingsMenuLink(
                                                        colors = settingsTileColors(),
                                                        title = { Text(slotLabel) },
                                                        subtitle = { Text(element.getBindingComboAt(i).toString()) },
                                                        onClick = { bindingSlotToEdit = i to slotLabel },
                                                    )
                                                }
                                            }
                                            ButtonActionMode.ACTION_BAR -> {
                                                SettingsMenuLink(
                                                    colors = settingsTileColors(),
                                                    title = { Text("绑定游戏动作条") },
                                                    subtitle = { Text(ActionBarSlot.label(actionSlot)) },
                                                    onClick = { choosingAction = true },
                                                )
                                            }
                                            ButtonActionMode.RADIAL_MENU -> {
                                                SettingsListDropdown(
                                                    colors = settingsTileColors(),
                                                    title = { Text(stringResource(R.string.radial_menu)) },
                                                    value = menus.indexOfFirst { it === selectedMenu },
                                                    fallbackDisplay = stringResource(R.string.radial_menu_missing),
                                                    items = menus.map { it.name },
                                                    onItemSelected = { radialMenuId = menus[it].id; hasUnsavedChanges = true },
                                                )
                                                val nextName = stringResource(R.string.radial_menu_new_name, menus.size + 1)
                                                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    OutlinedButton(
                                                        enabled = selectedMenu != null,
                                                        onClick = { editingMenu = selectedMenu },
                                                        modifier = Modifier.weight(1f),
                                                    ) { Text(stringResource(R.string.radial_menu_edit_selected)) }
                                                    OutlinedButton(
                                                        onClick = { editingMenu = newRadialMenu(nextName) },
                                                        modifier = Modifier.weight(1f),
                                                    ) { Text(stringResource(R.string.radial_menu_create)) }
                                                }
                                            }
                                        }
                                    }
                                }
                                selectedType == ControlElement.Type.RANGE_BUTTON || selectedType == ControlElement.Type.SHOOTER_MODE -> {
                                    EditorSectionCard(stringResource(R.string.bindings)) {
                                        SettingsMenuLink(
                                            colors = settingsTileColors(),
                                            title = { Text(stringResource(R.string.bindings_auto_generated)) },
                                            subtitle = { Text(stringResource(R.string.bindings_auto_generated_subtitle)) },
                                            enabled = false,
                                            onClick = {},
                                        )
                                    }
                                }
                                element.usesTouchpadSurface() -> {
                                    EditorSectionCard(if (selectedType == ControlElement.Type.MOUSE_WHEEL) "滚轮说明" else "触摸板说明") {
                                        Text(
                                            text = if (selectedType == ControlElement.Type.MOUSE_WHEEL) stringResource(R.string.standalone_mouse_wheel_help)
                                            else "上半部分移动光标，底部左/右键，右侧条控制滚轮。可在「触发与手感」页调整速度。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                        )
                                    }
                                }
                                else -> key(bindingsRefreshKey) {
                                    EditorSectionCard(stringResource(R.string.bindings)) {
                                        if (selectedType == ControlElement.Type.D_PAD || selectedType == ControlElement.Type.STICK) {
                                            VirtualControlPresets(element, view) {
                                                hasUnsavedChanges = true
                                                bindingsRefreshKey++
                                            }
                                        }
                                        for (i in 0 until 4) {
                                            val directionResId = when (i) {
                                                0 -> R.string.direction_up
                                                1 -> R.string.direction_right
                                                2 -> R.string.direction_down
                                                else -> R.string.direction_left
                                            }
                                            val slotLabel = if (selectedType == ControlElement.Type.TRACKPAD) {
                                                stringResource(directionResId) + stringResource(R.string.mouse_suffix)
                                            } else stringResource(directionResId)
                                            SettingsMenuLink(
                                                colors = settingsTileColors(),
                                                title = { Text(slotLabel) },
                                                subtitle = { Text(element.getBindingComboAt(i).toString()) },
                                                onClick = { bindingSlotToEdit = i to slotLabel },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        EditorTab.FEEL -> {
                            when {
                                selectedType == ControlElement.Type.BUTTON -> {
                                    EditorSectionCard("按键手感与连发") {
                                        if (actionSlot > 0 || (0..1).none { element.getBindingComboAt(it).contains(Binding.OPEN_RADIAL_MENU) }) {
                                            TriggerTimingPicker(onRelease) { onRelease = it; hasUnsavedChanges = true }
                                        }
                                        SettingsSwitch(
                                            colors = settingsTileColorsAlt(),
                                            title = { Text(stringResource(R.string.button_toggleable)) },
                                            subtitle = { Text(stringResource(R.string.button_toggleable_subtitle)) },
                                            state = currentToggleSwitch,
                                            onCheckedChange = { currentToggleSwitch = it; element.setToggleSwitch(it); hasUnsavedChanges = true },
                                        )
                                        SettingsSwitch(
                                            colors = settingsTileColorsAlt(),
                                            title = { Text(stringResource(R.string.button_look_through)) },
                                            subtitle = { Text(stringResource(R.string.button_look_through_subtitle)) },
                                            state = currentLookThrough == true,
                                            onCheckedChange = { currentLookThrough = it; hasUnsavedChanges = true },
                                        )
                                        SettingsSwitch(
                                            colors = settingsTileColorsAlt(),
                                            title = { Text(stringResource(R.string.button_auto_repeat)) },
                                            subtitle = { Text(stringResource(R.string.button_auto_repeat_subtitle)) },
                                            state = autoRepeat,
                                            onCheckedChange = { autoRepeat = it; hasUnsavedChanges = true },
                                        )
                                        if (autoRepeat) {
                                            AutoRepeatLockModePicker(autoRepeatLockMode) {
                                                autoRepeatLockMode = it; hasUnsavedChanges = true
                                            }
                                            if (autoRepeatLockMode == ControlElement.AutoRepeatLockMode.REPEAT) {
                                                AutoRepeatIntervalSlider(autoRepeatSeconds) {
                                                    autoRepeatSeconds = it; hasUnsavedChanges = true
                                                }
                                            }
                                        }
                                    }
                                }
                                selectedType == ControlElement.Type.STICK -> {
                                    EditorSectionCard("摇杆死区与灵敏度") {
                                        StickDeadzoneSlider(R.string.look_deadzone_x, deadzoneX, element.defaultStickDeadzone(true)) {
                                            deadzoneX = it; hasUnsavedChanges = true
                                        }
                                        StickDeadzoneSlider(R.string.look_deadzone_y, deadzoneY, element.defaultStickDeadzone(false)) {
                                            deadzoneY = it; hasUnsavedChanges = true
                                        }
                                        StickAxisSlider(stringResource(R.string.look_sensitivity_x), stickX) {
                                            stickX = it; hasUnsavedChanges = true
                                        }
                                        StickAxisSlider(stringResource(R.string.look_sensitivity_y), stickY) {
                                            stickY = it; hasUnsavedChanges = true
                                        }
                                    }
                                }
                                element.usesTouchpadSurface() -> {
                                    EditorSectionCard("灵敏度") {
                                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                            val wheel = selectedType == ControlElement.Type.MOUSE_WHEEL
                                            Text(stringResource(if (wheel) R.string.standalone_wheel_speed else R.string.notebook_pointer_speed, sensitivity))
                                            Slider(
                                                value = sensitivity,
                                                onValueChange = { sensitivity = (it * 10).roundToInt() / 10f; hasUnsavedChanges = true },
                                                valueRange = .1f..3f,
                                                steps = 28,
                                            )
                                        }
                                    }
                                }
                                selectedType == ControlElement.Type.RANGE_BUTTON -> {
                                    EditorSectionCard(stringResource(R.string.range_button_settings)) {
                                        SettingsListDropdown(
                                            colors = settingsTileColors(),
                                            title = { Text(stringResource(R.string.range_type)) },
                                            value = currentRangeTypeIndex,
                                            items = rangeTypeLabels,
                                            onItemSelected = { index ->
                                                currentRangeTypeIndex = index
                                                element.setRange(rangeTypes[index])
                                                val newMax = rangeTypes[index].max.toInt()
                                                if (currentVisibleSegments > newMax) {
                                                    currentVisibleSegments = newMax
                                                    element.setBindingCount(newMax)
                                                }
                                                hasUnsavedChanges = true
                                                view.invalidate()
                                            },
                                        )
                                        SettingsListDropdown(
                                            colors = settingsTileColors(),
                                            title = { Text(stringResource(R.string.range_orientation)) },
                                            value = currentOrientation,
                                            items = listOf(stringResource(R.string.range_orientation_horizontal), stringResource(R.string.range_orientation_vertical)),
                                            onItemSelected = { index ->
                                                currentOrientation = index
                                                element.setOrientation(index.toByte())
                                                hasUnsavedChanges = true
                                                view.invalidate()
                                            },
                                        )
                                        val maxSegments = rangeTypes[currentRangeTypeIndex].max.toInt()
                                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text("可见格数：$currentVisibleSegments", modifier = Modifier.width(104.dp), style = MaterialTheme.typography.bodyMedium)
                                            Slider(
                                                value = currentVisibleSegments.toFloat(),
                                                onValueChange = {
                                                    val newCount = it.roundToInt().coerceIn(1, maxSegments)
                                                    currentVisibleSegments = newCount
                                                    element.setBindingCount(newCount)
                                                    hasUnsavedChanges = true
                                                    view.invalidate()
                                                },
                                                valueRange = 1f..maxSegments.toFloat(),
                                                steps = (maxSegments - 2).coerceAtLeast(0),
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        SettingsSwitch(
                                            colors = settingsTileColorsAlt(),
                                            title = { Text(stringResource(R.string.range_lock_scrolling)) },
                                            state = currentScrollLocked,
                                            onCheckedChange = { currentScrollLocked = it; element.isScrollLocked = it; hasUnsavedChanges = true },
                                        )
                                    }
                                }
                                selectedType == ControlElement.Type.SHOOTER_MODE -> {
                                    EditorSectionCard(stringResource(R.string.shooter_mode_settings)) {
                                        SettingsListDropdown(
                                            colors = settingsTileColors(),
                                            title = { Text(stringResource(R.string.movement_type)) },
                                            value = currentMovementTypeIndex,
                                            items = movementTypeLabels,
                                            onItemSelected = { currentMovementTypeIndex = it; hasUnsavedChanges = true },
                                        )
                                        SettingsListDropdown(
                                            colors = settingsTileColors(),
                                            title = { Text(stringResource(R.string.look_type)) },
                                            value = currentLookTypeIndex,
                                            items = lookTypeLabels,
                                            onItemSelected = { currentLookTypeIndex = it; hasUnsavedChanges = true },
                                        )
                                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text("视角灵敏 ${String.format(Locale.US, "%.1fx", currentLookSensitivity)}", modifier = Modifier.width(108.dp), style = MaterialTheme.typography.bodySmall)
                                            Slider(value = currentLookSensitivity, onValueChange = { currentLookSensitivity = it; hasUnsavedChanges = true }, valueRange = 0.1f..10.0f, modifier = Modifier.weight(1f))
                                        }
                                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text("摇杆大小 ${String.format(Locale.US, "%.1fx", currentJoystickSize)}", modifier = Modifier.width(108.dp), style = MaterialTheme.typography.bodySmall)
                                            Slider(value = currentJoystickSize, onValueChange = { currentJoystickSize = it; hasUnsavedChanges = true }, valueRange = 0.5f..3.0f, modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }

                        EditorTab.APPEARANCE -> {
                            EditorSectionCard("尺寸与形状") {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "缩放 ${String.format(Locale.US, "%.1fx", currentScale)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.width(76.dp),
                                    )
                                    Slider(
                                        value = currentScale.coerceIn(0.2f, 4.0f),
                                        onValueChange = { currentScale = (it * 10).roundToInt() / 10f; hasUnsavedChanges = true },
                                        valueRange = 0.2f..4.0f,
                                        steps = 37,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedButton(onClick = { showSizeAdjuster = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                                        Text("透视微调", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                val availableShapes = when (selectedType) {
                                    ControlElement.Type.MODE_SHIFT, ControlElement.Type.BUTTON -> ControlElement.Shape.values().toList()
                                    else -> emptyList()
                                }
                                if (availableShapes.size > 1) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        availableShapes.forEach { shape ->
                                            val label = when (shape) {
                                                ControlElement.Shape.CIRCLE -> "圆形"
                                                ControlElement.Shape.RECT -> "直角矩形"
                                                ControlElement.Shape.ROUND_RECT -> "圆角矩形"
                                                ControlElement.Shape.SQUARE -> "圆角方形"
                                            }
                                            CompactChoiceChip(
                                                label = label,
                                                selected = currentShape == shape,
                                                onClick = { currentShape = shape; hasUnsavedChanges = true },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                                if (selectedType != ControlElement.Type.PARTY_MONITOR &&
                                    selectedType != ControlElement.Type.ENEMY_MONITOR
                                ) {
                                    val strokeWidthItems = listOf(
                                        stringResource(R.string.control_stroke_width_thin),
                                        stringResource(R.string.control_stroke_width_default),
                                        stringResource(R.string.control_stroke_width_thick),
                                        stringResource(R.string.control_stroke_width_extra_thick),
                                    )
                                    val strokeIndex = closestStrokeWidthIndex(currentButtonStrokeScale)
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text("线宽", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(42.dp))
                                        strokeWidthItems.forEachIndexed { idx, label ->
                                            CompactChoiceChip(
                                                label = label,
                                                selected = strokeIndex == idx,
                                                onClick = { currentButtonStrokeScale = controlStrokeWidthScales[idx]; hasUnsavedChanges = true },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                            }

                            if (selectedType == ControlElement.Type.BUTTON || selectedType == ControlElement.Type.MODE_SHIFT) {
                                val displaysMenuName = (0..1).any { element.getBindingComboAt(it).contains(Binding.OPEN_RADIAL_MENU) }
                                val label = when {
                                    currentTextEdited || !originalText.isNullOrEmpty() -> currentText
                                    selectedType == ControlElement.Type.MODE_SHIFT -> targetLayer.name
                                    displaysMenuName -> selectedMenu?.name.orEmpty()
                                    selectedType == ControlElement.Type.BUTTON && actionSlot > 0 -> ""
                                    else -> currentText
                                }
                                EditorSectionCard("文字与图标") {
                                    SettingsTextField(
                                        colors = settingsTileColors(),
                                        title = { Text(stringResource(R.string.label_text)) },
                                        value = label,
                                        onValueChange = {
                                            currentText = it
                                            currentTextEdited = true
                                            if (selectedType == ControlElement.Type.BUTTON && actionSlot > 0 && it.isNotBlank() && !showIconLabel) {
                                                showIconLabel = true
                                            }
                                            hasUnsavedChanges = true
                                        },
                                        action = {
                                            IconButton(onClick = {
                                                if (selectedType == ControlElement.Type.BUTTON && actionSlot > 0) {
                                                    currentText = ""
                                                    currentTextEdited = true
                                                    element.setText(null)
                                                } else {
                                                    currentText = initialDisplayText
                                                    currentTextEdited = false
                                                    element.setText(originalText)
                                                }
                                                hasUnsavedChanges = true
                                                view.invalidate()
                                            }) {
                                                Icon(Icons.Default.Refresh, null, Modifier.size(20.dp))
                                            }
                                        },
                                    )
                                    if (selectedType == ControlElement.Type.MODE_SHIFT || actionSlot == 0) {
                                        SettingsMenuLink(
                                            colors = settingsTileColors(),
                                            title = { Text(stringResource(R.string.wow_button_icon)) },
                                            subtitle = {
                                                val entry = remember(wowIconKey) {
                                                    if (wowIconKey.isBlank()) null else app.gamenative.input.WowButtonIcons.entries(context)[wowIconKey]
                                                }
                                                if (entry == null) Text(stringResource(R.string.wow_icon_clear))
                                                else Row(verticalAlignment = Alignment.CenterVertically) {
                                                    val image = remember(entry.key) { app.gamenative.input.WowButtonIcons.bitmap(context, entry.key)?.asImageBitmap() }
                                                    if (image != null) androidx.compose.foundation.Image(image, null, Modifier.size(28.dp))
                                                    Spacer(Modifier.width(8.dp))
                                                    Text(if (context.resources.configuration.locales[0].language == "zh") entry.chinese else entry.english)
                                                }
                                            },
                                            onClick = { choosingWowIcon = true },
                                        )
                                    }
                                    val isActionSlotButton = selectedType == ControlElement.Type.BUTTON && actionSlot > 0
                                    SettingsSwitch(
                                        colors = settingsTileColors(),
                                        title = {
                                            Text(
                                                stringResource(
                                                    if (isActionSlotButton) R.string.action_bar_corner_label
                                                    else R.string.icon_with_label,
                                                ),
                                            )
                                        },
                                        subtitle = if (isActionSlotButton) {
                                            { Text(stringResource(R.string.action_bar_corner_label_subtitle)) }
                                        } else null,
                                        state = showIconLabel,
                                        onCheckedChange = { showIconLabel = it; hasUnsavedChanges = true },
                                    )
                                    if (showIconLabel) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = stringResource(R.string.icon_label_font_size, iconLabelScale),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.width(102.dp),
                                            )
                                            Slider(
                                                value = iconLabelScale.coerceIn(
                                                    ControlElement.MIN_ICON_LABEL_SCALE,
                                                    ControlElement.MAX_ICON_LABEL_SCALE,
                                                ),
                                                onValueChange = {
                                                    iconLabelScale = (it * 10f).roundToInt() / 10f
                                                    hasUnsavedChanges = true
                                                },
                                                valueRange = ControlElement.MIN_ICON_LABEL_SCALE..ControlElement.MAX_ICON_LABEL_SCALE,
                                                steps = 19,
                                                modifier = Modifier.weight(1f),
                                            )
                                            TextButton(
                                                onClick = {
                                                    iconLabelScale = ControlElement.DEFAULT_ICON_LABEL_SCALE
                                                    hasUnsavedChanges = true
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                            ) {
                                                Text(stringResource(R.string.reset), style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }

                            EditorSectionCard("统一配色与透明度") {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ColorTarget.values().forEach { target ->
                                        CompactChoiceChip(
                                            label = target.title,
                                            selected = activeColorTarget == target,
                                            onClick = { activeColorTarget = target },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                val hexValue = when (activeColorTarget) {
                                    ColorTarget.STROKE -> currentButtonColorText
                                    ColorTarget.FILL -> currentButtonFillColorText
                                    ColorTarget.ACTIVE -> currentButtonActiveColorText
                                }
                                val previewRgb = when (activeColorTarget) {
                                    ColorTarget.STROKE -> currentButtonColor
                                    ColorTarget.FILL -> if (currentButtonFillColor < 0) 0 else currentButtonFillColor
                                    ColorTarget.ACTIVE -> currentButtonActiveColor
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .background(Color(0xFF000000L or (previewRgb.toLong() and 0xFFFFFFL)), CircleShape)
                                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
                                    )
                                    NoExtractOutlinedTextField(
                                        value = hexValue,
                                        onValueChange = { v ->
                                            val upper = v.uppercase(Locale.US)
                                            when (activeColorTarget) {
                                                ColorTarget.STROKE -> {
                                                    currentButtonColorText = upper
                                                    parseRgbHex(v)?.let { currentButtonColor = it; hasUnsavedChanges = true }
                                                }
                                                ColorTarget.FILL -> {
                                                    currentButtonFillColorText = upper
                                                    if (v.isBlank()) {
                                                        currentButtonFillColor = ControlElement.DEFAULT_BUTTON_FILL_COLOR
                                                        hasUnsavedChanges = true
                                                    } else parseRgbHex(v)?.let { currentButtonFillColor = it; hasUnsavedChanges = true }
                                                }
                                                ColorTarget.ACTIVE -> {
                                                    currentButtonActiveColorText = upper
                                                    parseRgbHex(v)?.let {
                                                        currentButtonActiveColor = it
                                                        currentButtonActiveColorCustom = true
                                                        hasUnsavedChanges = true
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        placeholder = { Text(if (activeColorTarget == ColorTarget.FILL) "留空 = 无填充" else "#FFFFFF") },
                                        singleLine = true,
                                    )
                                    if (activeColorTarget == ColorTarget.FILL && currentButtonFillColor != ControlElement.DEFAULT_BUTTON_FILL_COLOR) {
                                        TextButton(onClick = {
                                            currentButtonFillColor = ControlElement.DEFAULT_BUTTON_FILL_COLOR
                                            currentButtonFillColorText = ""
                                            hasUnsavedChanges = true
                                        }) { Text("无填充") }
                                    }
                                }
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    controlColorPresets.forEach { preset ->
                                        val isSelected = when (activeColorTarget) {
                                            ColorTarget.FILL -> currentButtonFillColor >= 0 && (preset and 0x00ffffff) == (currentButtonFillColor and 0x00ffffff)
                                            else -> (preset and 0x00ffffff) == (previewRgb and 0x00ffffff)
                                        }
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .background(Color(0xFF000000L or (preset.toLong() and 0xFFFFFFL)), CircleShape)
                                                .border(
                                                    width = if (isSelected) 3.dp else 1.dp,
                                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                                    shape = CircleShape,
                                                )
                                                .clickable {
                                                    when (activeColorTarget) {
                                                        ColorTarget.STROKE -> {
                                                            currentButtonColor = preset
                                                            currentButtonColorText = rgbToHex(preset)
                                                        }
                                                        ColorTarget.FILL -> {
                                                            currentButtonFillColor = preset
                                                            currentButtonFillColorText = rgbToHex(preset)
                                                        }
                                                        ColorTarget.ACTIVE -> {
                                                            currentButtonActiveColor = preset
                                                            currentButtonActiveColorCustom = true
                                                            currentButtonActiveColorText = rgbToHex(preset)
                                                        }
                                                    }
                                                    hasUnsavedChanges = true
                                                },
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = if (currentButtonOpacityInherited) "透明度(全局)" else "透明度 ${(currentButtonOpacity * 100).roundToInt()}%",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.width(84.dp),
                                    )
                                    Slider(
                                        value = currentButtonOpacity,
                                        onValueChange = { currentButtonOpacity = it; currentButtonOpacityInherited = false; hasUnsavedChanges = true },
                                        valueRange = 0f..1f,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = {
                                        currentButtonOpacityInherited = true
                                        currentButtonOpacity = view.overlayOpacity
                                        hasUnsavedChanges = true
                                    }) { Text("跟随全局", style = MaterialTheme.typography.labelSmall) }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            showCopyAppearanceDialog(context, element, view) { appearance ->
                                                currentScale = appearance.scale
                                                currentButtonColor = appearance.color
                                                currentButtonColorText = rgbToHex(appearance.color)
                                                currentButtonFillColor = appearance.fillColor
                                                currentButtonFillColorText = if (appearance.fillColor < 0) "" else rgbToHex(appearance.fillColor)
                                                currentButtonActiveColor = appearance.activeColor
                                                currentButtonActiveColorCustom = appearance.activeColorCustom
                                                currentButtonActiveColorText = rgbToHex(appearance.activeColor)
                                                currentButtonOpacityInherited = appearance.opacity < 0f
                                                currentButtonOpacity = if (appearance.opacity >= 0f) appearance.opacity else view.overlayOpacity
                                                currentButtonStrokeScale = appearance.strokeScale
                                                currentLookThrough = appearance.lookThrough
                                                currentLegacyShooterLookThrough = appearance.legacyShooterLookThrough
                                                hasUnsavedChanges = true
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                                    ) { Text(stringResource(R.string.copy), style = MaterialTheme.typography.labelSmall) }

                                    OutlinedButton(
                                        onClick = {
                                            val appearance = currentAppearance()
                                            view.profile?.elements?.forEach { appearance.applyTo(it) }
                                            view.invalidate()
                                            hasUnsavedChanges = true
                                            SnackbarManager.show(context.getString(R.string.toast_applied_button_appearance))
                                        },
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                                    ) { Text(stringResource(R.string.apply_all), style = MaterialTheme.typography.labelSmall) }

                                    OutlinedButton(
                                        onClick = {
                                            currentButtonColor = ControlElement.DEFAULT_BUTTON_COLOR
                                            currentButtonColorText = rgbToHex(ControlElement.DEFAULT_BUTTON_COLOR)
                                            currentButtonFillColor = ControlElement.DEFAULT_BUTTON_FILL_COLOR
                                            currentButtonFillColorText = ""
                                            currentButtonActiveColor = ControlElement.DEFAULT_BUTTON_ACTIVE_COLOR
                                            currentButtonActiveColorCustom = false
                                            currentButtonActiveColorText = rgbToHex(ControlElement.DEFAULT_BUTTON_ACTIVE_COLOR)
                                            currentButtonOpacityInherited = true
                                            currentButtonOpacity = view.overlayOpacity
                                            currentScale = 1.0f
                                            element.setScale(1.0f)
                                            currentButtonStrokeScale = ControlElement.DEFAULT_BUTTON_STROKE_SCALE
                                            currentLookThrough = ControlElement.DEFAULT_LOOK_THROUGH
                                            currentLegacyShooterLookThrough = true
                                            view.invalidate()
                                            hasUnsavedChanges = true
                                        },
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                                    ) { Text(stringResource(R.string.reset), style = MaterialTheme.typography.labelSmall) }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }

    editingMenu?.let { menu ->
        RadialMenuEditorDialog(
            menu = menu,
            onDismiss = { editingMenu = null },
            onSave = { updated ->
                menus = replaceRadialMenu(menus, updated)
                radialMenuId = updated.id
                menuListEdited = true
                hasUnsavedChanges = true
                editingMenu = null
            },
        )
    }

    bindingSlotToEdit?.let { (slotIndex, slotLabel) ->
        val currentBinding = element.getBindingAt(slotIndex)
        val currentBindingCombo = element.getBindingComboAt(slotIndex)
        ControllerBindingDialog(
            buttonName = slotLabel,
            currentBinding = currentBinding,
            currentBindingCombo = currentBindingCombo,
            onDismiss = { bindingSlotToEdit = null },
            onBindingSelected = {},
            onBindingComboSelected = { bindingCombo ->
                if (bindingCombo != null) element.setBindingComboAt(slotIndex, bindingCombo)
                else element.setBindingAt(slotIndex, Binding.NONE)

                if (element.type == ControlElement.Type.BUTTON && slotIndex == 0) {
                    actionSlot = 0
                    val customText = element.text
                    if (customText.isNullOrEmpty() || customText == bindingShortLabel(currentBindingCombo)) {
                        element.setText(null)
                        currentTextEdited = false
                        val newBindingText = bindingShortLabel(bindingCombo)
                        currentText = if (newBindingText.length > 7) {
                            val sb = StringBuilder()
                            for (part in newBindingText.split(" ")) {
                                if (part.isNotEmpty() && part != "+" && part != "->") sb.append(part[0])
                            }
                            (if (bindingCombo?.primaryBinding?.isMouse == true) "M" else "") + sb
                        } else newBindingText
                    }
                }
                hasUnsavedChanges = true
                view.invalidate()
                bindingSlotToEdit = null
                bindingsRefreshKey++
            },
        )
    }

    if (choosingAction) ActionBarPicker(actionSlot, onSelect = {
        actionSlot = it
        buttonMode = if (it > 0) ButtonActionMode.ACTION_BAR else ButtonActionMode.KEY
        hasUnsavedChanges = true
        choosingAction = false
    }, onClose = { choosingAction = false })

    if (choosingWowIcon) WowButtonIconPicker(onSelect = { key ->
        if (key != wowIconKey) { wowIconKey = key; hasUnsavedChanges = true }
        choosingWowIcon = false
    }, onClose = { choosingWowIcon = false })

    if (showExitConfirmation) {
        AlertDialog(
            onDismissRequest = { showExitConfirmation = false },
            title = { Text(stringResource(R.string.unsaved_changes)) },
            text = { Text(stringResource(R.string.unsaved_changes_message)) },
            confirmButton = {
                TextButton(enabled = layersValid, onClick = { saveChanges(); showExitConfirmation = false; onDismiss() }) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    element.setScale(originalScale)
                    element.setTypeWithoutReset(originalType)
                    element.setControlLayers(originalLayers)
                    element.modeShiftTarget = originalModeShiftTarget
                    element.partyMonitorLayout = originalPartyLayout
                    element.isPartyMonitorShowSelf = originalPartyShowSelf
                    element.enemyMonitorLayout = originalEnemyLayout
                    element.enemyMonitorMaxCount = originalEnemyMaxCount
                    element.shape = originalShape
                    if (originalType == ControlElement.Type.RANGE_BUTTON) {
                        element.setRange(originalRange)
                        element.setOrientation(originalOrientation.toByte())
                        element.setBindingCount(originalVisibleSegments)
                        element.isScrollLocked = originalScrollLocked
                    } else if (element.bindingCount != originalBindings.size) {
                        element.setBindingCount(originalBindings.size)
                    }
                    originalBindings.forEachIndexed { index, binding -> element.setBindingComboAt(index, binding) }
                    element.shooterMovementType = originalMovementType
                    element.shooterLookType = originalLookType
                    element.shooterLookSensitivity = originalLookSensitivity
                    element.shooterJoystickSize = originalJoystickSize
                    element.setToggleSwitch(originalToggleSwitch)
                    element.actionBarSlot = originalActionSlot
                    element.wowIconKey = originalWowIconKey
                    element.showIconLabel = originalShowIconLabel
                    element.iconLabelScale = originalIconLabelScale
                    element.setText(originalText)
                    originalControlAppearances.forEach { (control, appearance) -> appearance.applyTo(control) }
                    view.invalidate()
                    showExitConfirmation = false
                    onDismiss()
                }) { Text(stringResource(R.string.discard)) }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ControlLayerMultiPicker(
    selectedLayers: Set<ControlLayer>,
    onLayersChanged: (Set<ControlLayer>) -> Unit,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    val isEmpty = selectedLayers.isEmpty()
    val isShared = ControlLayer.SHARED in selectedLayers
    val hintText = when {
        isEmpty -> stringResource(R.string.control_layer_hint_empty)
        isShared -> stringResource(R.string.control_layer_hint_shared)
        else -> stringResource(R.string.control_layer_hint_multi)
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showTitle) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.control_layer),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = hintText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isEmpty) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Text(
                text = hintText,
                style = MaterialTheme.typography.labelSmall,
                color = if (isEmpty) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ControlLayer.values().forEach { layer ->
                CompactChoiceChip(
                    label = stringResource(layer.labelResource()),
                    selected = layer in selectedLayers,
                    onClick = { onLayersChanged(ControlLayer.toggleSelection(selectedLayers, layer)) },
                )
            }
        }
    }
}

@Composable
internal fun EditorSectionCard(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f)),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            if (!title.isNullOrEmpty()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            content()
        }
    }
}

@Composable
internal fun CompactChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        onClick = onClick,
    ) {
        Box(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SizeAdjusterOverlay(
    element: ControlElement,
    view: InputControlsView,
    currentScale: Float,
    onScaleChange: (Float) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onReset: () -> Unit,
) {
    val isElementInTopPortion = element.y < (view.height.toFloat() * 0.6f)
    Box(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .wrapContentHeight()
                .widthIn(max = 400.dp)
                .align(if (isElementInTopPortion) Alignment.BottomCenter else Alignment.TopCenter)
                .padding(16.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
            tonalElevation = 4.dp,
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.adjust_size), style = MaterialTheme.typography.labelLarge)
                    Text(String.format(Locale.US, "%.1fx", currentScale), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = currentScale,
                    onValueChange = { onScaleChange((it * 10).roundToInt() / 10f) },
                    valueRange = 0.1f..5.0f,
                    steps = 48,
                    modifier = Modifier.fillMaxWidth().height(32.dp),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = { showCopySizeDialog(view.context, element, view, onScaleChange) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Default.FileCopy, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(2.dp))
                        Text(stringResource(R.string.copy), style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = onReset, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)) {
                        Text(stringResource(R.string.reset), style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)) {
                        Icon(Icons.Default.Close, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(2.dp))
                        Text(stringResource(R.string.cancel), style = MaterialTheme.typography.labelSmall)
                    }
                    Button(onClick = onConfirm, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)) {
                        Icon(Icons.Default.Check, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(2.dp))
                        Text(stringResource(R.string.done), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

private fun showCopySizeDialog(
    context: android.content.Context,
    currentElement: ControlElement,
    view: InputControlsView,
    onSizeCopied: (Float) -> Unit,
) {
    val otherElements = view.profile?.elements?.filter { it != currentElement }.orEmpty()
    if (otherElements.isEmpty()) {
        SnackbarManager.show(context.getString(R.string.toast_no_elements_to_copy))
        return
    }
    val elementNames = otherElements.map { element ->
        val typeStr = element.type.name.replace("_", " ")
        val scaleStr = String.format(Locale.US, "%.2fx", element.scale)
        val label = if (!element.text.isNullOrEmpty()) element.text
        else element.getBindingAt(0)?.takeIf { it != Binding.NONE }?.toString()?.take(15)
            ?: context.getString(R.string.binding_none)
        "$typeStr • $scaleStr • $label"
    }.toTypedArray()

    android.app.AlertDialog.Builder(context)
        .setTitle(context.getString(R.string.copy_size_from_element))
        .setItems(elementNames) { _, which ->
            val selectedElement = otherElements[which]
            onSizeCopied(selectedElement.scale)
            SnackbarManager.show(context.getString(R.string.toast_copied_size, selectedElement.scale))
        }
        .setNegativeButton(context.getString(R.string.cancel), null)
        .show()
}

@Composable
private fun VirtualControlPresets(
    element: ControlElement,
    view: InputControlsView,
    onPresetsApplied: () -> Unit = {},
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(R.string.quick_presets),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                OutlinedButton(onClick = { applyVirtualPreset(element, VirtualPresetType.WASD, view); onPresetsApplied() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)) {
                    Text(stringResource(R.string.preset_wasd), style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(onClick = { applyVirtualPreset(element, VirtualPresetType.ARROW_KEYS, view); onPresetsApplied() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)) {
                    Text(stringResource(R.string.preset_arrows), style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(onClick = { applyVirtualPreset(element, VirtualPresetType.MOUSE_MOVE, view); onPresetsApplied() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)) {
                    Text(stringResource(R.string.preset_mouse), style = MaterialTheme.typography.labelSmall)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                OutlinedButton(onClick = { applyVirtualPreset(element, VirtualPresetType.DPAD, view); onPresetsApplied() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)) {
                    Text(stringResource(R.string.preset_dpad), style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(onClick = { applyVirtualPreset(element, VirtualPresetType.LEFT_STICK, view); onPresetsApplied() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)) {
                    Text(stringResource(R.string.preset_left_stick), style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(onClick = { applyVirtualPreset(element, VirtualPresetType.RIGHT_STICK, view); onPresetsApplied() }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)) {
                    Text(stringResource(R.string.preset_right_stick), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private enum class VirtualPresetType {
    WASD, ARROW_KEYS, MOUSE_MOVE, DPAD, LEFT_STICK, RIGHT_STICK,
}

private fun applyVirtualPreset(element: ControlElement, presetType: VirtualPresetType, view: InputControlsView) {
    val bindings = when (presetType) {
        VirtualPresetType.WASD -> listOf(Binding.KEY_W, Binding.KEY_D, Binding.KEY_S, Binding.KEY_A)
        VirtualPresetType.ARROW_KEYS -> listOf(Binding.KEY_UP, Binding.KEY_RIGHT, Binding.KEY_DOWN, Binding.KEY_LEFT)
        VirtualPresetType.MOUSE_MOVE -> listOf(Binding.MOUSE_MOVE_UP, Binding.MOUSE_MOVE_RIGHT, Binding.MOUSE_MOVE_DOWN, Binding.MOUSE_MOVE_LEFT)
        VirtualPresetType.DPAD -> listOf(Binding.GAMEPAD_DPAD_UP, Binding.GAMEPAD_DPAD_RIGHT, Binding.GAMEPAD_DPAD_DOWN, Binding.GAMEPAD_DPAD_LEFT)
        VirtualPresetType.LEFT_STICK -> listOf(Binding.GAMEPAD_LEFT_THUMB_UP, Binding.GAMEPAD_LEFT_THUMB_RIGHT, Binding.GAMEPAD_LEFT_THUMB_DOWN, Binding.GAMEPAD_LEFT_THUMB_LEFT)
        VirtualPresetType.RIGHT_STICK -> listOf(Binding.GAMEPAD_RIGHT_THUMB_UP, Binding.GAMEPAD_RIGHT_THUMB_RIGHT, Binding.GAMEPAD_RIGHT_THUMB_DOWN, Binding.GAMEPAD_RIGHT_THUMB_LEFT)
    }
    bindings.forEachIndexed { index, binding -> element.setBindingAt(index, binding) }
    view.invalidate()
}

@Composable
private fun StickAxisSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text("$label  ${String.format(Locale.getDefault(), "%.1f×", value)}")
        Slider(value = value, onValueChange = { onChange((it * 10).roundToInt() / 10f) }, valueRange = .1f..5f, steps = 48)
    }
}

@Composable
private fun StickDeadzoneSlider(label: Int, setting: Float, fallback: Float, onChange: (Float) -> Unit) {
    val value = if (setting < 0f) fallback else setting
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text("${stringResource(label)}  ${(value * 100).roundToInt()}%")
        Slider(value = value, onValueChange = { onChange((it * 100).roundToInt() / 100f) }, valueRange = 0f..0.75f, steps = 74)
    }
}

val AutoRepeatSecondsRange = ControlElement.AUTO_REPEAT_MIN_MS / 1000f..ControlElement.AUTO_REPEAT_MAX_MS / 1000f
val AutoRepeatSecondsSteps =
    (ControlElement.AUTO_REPEAT_MAX_MS - ControlElement.AUTO_REPEAT_MIN_MS) / ControlElement.AUTO_REPEAT_STEP_MS - 1

@Composable
fun AutoRepeatIntervalSlider(seconds: Float, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.button_auto_repeat_interval), style = MaterialTheme.typography.labelLarge)
            Text(stringResource(R.string.button_auto_repeat_interval_value, seconds), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = seconds.coerceIn(AutoRepeatSecondsRange.start, AutoRepeatSecondsRange.endInclusive),
            onValueChange = { onChange(autoRepeatSecondsStep(it)) },
            valueRange = AutoRepeatSecondsRange,
            steps = AutoRepeatSecondsSteps,
            modifier = Modifier.fillMaxWidth().height(32.dp),
        )
    }
}

fun autoRepeatSecondsStep(value: Float): Float =
    ControlElement.clampAutoRepeatInterval((value * 1000f).roundToInt()) / 1000f
