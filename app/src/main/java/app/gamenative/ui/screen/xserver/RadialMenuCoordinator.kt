package app.gamenative.ui.screen.xserver

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.graphics.PointF
import android.graphics.drawable.ColorDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.findViewTreeCompositionContext
import app.gamenative.PluviaApp
import app.gamenative.ui.component.dialog.RadialMenuSettingsContent
import app.gamenative.ui.theme.PluviaTheme
import com.winlator.container.Container
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import com.winlator.inputcontrols.ControlLayer
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.ExternalController
import com.winlator.inputcontrols.InputControlsManager
import com.winlator.inputcontrols.RadialMenu
import com.winlator.widget.InputControlsView
import com.winlator.widget.TouchpadView
import com.winlator.xserver.XServer
import timber.log.Timber
import kotlin.math.sqrt

class RadialMenuCoordinator(
    private val context: Context,
    private val host: ViewGroup,
    private val anchor: View,
    private val container: Container,
    private val xServer: XServer,
    private val gameNameProvider: () -> String,
    private val showKeyboard: (View, String) -> Unit,
    private val openQuickMenu: () -> Unit,
    private val onSettingsVisibilityChanged: (Boolean) -> Unit,
) : InputControlsView.RadialMenuListener {
    companion object {
        private const val BINDING_PRESS_MS = 70L

        fun install(
            context: Context,
            host: ViewGroup,
            anchor: View,
            container: Container,
            xServer: XServer,
            gameNameProvider: () -> String,
            showKeyboard: (View, String) -> Unit,
            openQuickMenu: () -> Unit,
            onSettingsVisibilityChanged: (Boolean) -> Unit,
        ): RadialMenuCoordinator {
            PluviaApp.radialMenuCoordinator?.detach()
            return RadialMenuCoordinator(
                context = context,
                host = host,
                anchor = anchor,
                container = container,
                xServer = xServer,
                gameNameProvider = gameNameProvider,
                showKeyboard = showKeyboard,
                openQuickMenu = openQuickMenu,
                onSettingsVisibilityChanged = onSettingsVisibilityChanged,
            ).also { coordinator ->
                coordinator.bindTouchpadView(PluviaApp.touchpadView)
                PluviaApp.radialMenuCoordinator = coordinator
            }
        }
    }

    private enum class Opener { CONTROL, CONTROLLER, GESTURE }

    private val overlayView = RadialMenuOverlayView(context).apply {
        onMenuTouch = { event ->
            // A wheel opened by a screen button shares this surface with other controls.
            // Returning false lets Android route new fingers to their own touch targets.
            opener != Opener.CONTROL && onHostTouchEvent(event)
        }
    }

    private val previewHandler = Handler(Looper.getMainLooper())
    private val previewSelectedSlot = Runnable {
        overlayView.slots.getOrNull(overlayView.selectedIndex())?.let { inputControlsView?.showMenuPreview(it) }
    }

    private var activeControlsProfile: ControlsProfile? = null
    private var inputControlsView: InputControlsView? = null
    private var touchpadView: TouchpadView? = null
    private var physicalControllerHandler: PhysicalControllerHandler? = null
    private var settingsDialog: Dialog? = null
    private var opener: Opener? = null
    private var openMenu: RadialMenu? = null
    private var activeGrid: GridMenuLayout? = null
    private val touchOrigin = PointF()
    private val tapSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var awaitingControlDrag = false
    // True once the finger or stick leaves the center (or highlights a sector). A later
    // return to the dead zone is a cancel, not a light tap of the default binding.
    private var browsedSelection = false
    private var activeTouchPointerId = MotionEvent.INVALID_POINTER_ID
    private val wheelCenter = PointF()
    private val activeDispatchedBindings = mutableListOf<Binding>()
    private var bindingDispatchGeneration = 0
    // nameplateN cannot be targeted directly. The two enemy targeting modes are fully separate: Click
    // mode only clicks the number's health-bar marker (a miss ends quietly, never pressing Tab), and Tab
    // mode only cycles "target nearest enemy" without scanning or clicking.
    // Tab presses are short (PRESS_MS) so the next hop can follow as soon as the last one landed.
    private val enemySeeker = app.gamenative.actionbar.EnemySeeker(press = { combo ->
        dispatchBinding(combo, app.gamenative.actionbar.EnemySeeker.PRESS_MS)
    })
    private val enemySeekStep = object : Runnable {
        override fun run() {
            val delay = enemySeeker.step(android.os.SystemClock.uptimeMillis()) ?: return
            previewHandler.postDelayed(this, delay)
        }
    }
    /** The pointer used for health-bar clicks; replaceable in tests. */
    internal var enemyPointer: app.gamenative.actionbar.VirtualPointer = app.gamenative.actionbar.XServerPointer(xServer)
    internal val enemyClicker = app.gamenative.actionbar.EnemyClickTargeter(pointer = { enemyPointer })
    private val enemyClickStep = object : Runnable {
        override fun run() {
            val delay = enemyClicker.step(android.os.SystemClock.uptimeMillis()) ?: return
            previewHandler.postDelayed(this, delay)
        }
    }

    // Nameplate preview: while the finger rests on an enemy cell, the plate of that number is found by its
    // health-bar marker (its own scan slot, never the click targeter's) and marked above the menu.
    private val nameplateHighlight = NameplateHighlightView(context)
    private val nameplateHits = NameplateNumberHitView(context)
    internal val previewTracker = app.gamenative.actionbar.NameplatePreviewTracker()
    internal val numberTracker = app.gamenative.actionbar.NameplateNumberTracker()
    internal val hitView: NameplateNumberHitView get() = nameplateHits
    /** Maps an X screen point to [host] coordinates; null when the game view cannot be placed. Replaceable in tests. */
    internal var screenToHost: (app.gamenative.actionbar.ActionBarSync.ScreenPoint) -> PointF? = { gameToHost(it) }
    internal val highlightView: NameplateHighlightView get() = nameplateHighlight
    private var previewGeneration = 0
    private var previewCallback: app.gamenative.actionbar.ActionBarSync.PreviewScanCallback? = null
    private val previewStep = Runnable { stepNameplatePreview() }
    private var hitGeneration = 0
    private var hitCallback: app.gamenative.actionbar.ActionBarSync.PreviewScanCallback? = null
    private val hitStep = Runnable { stepNameplateHits() }
    private var hitsStarted = false

    private fun startEnemySeek(index: Int) {
        cancelEnemySeek()
        if (app.gamenative.actionbar.EnemyTargeting.mode(context) == app.gamenative.actionbar.EnemyTargetingMode.CLICK) {
            // Left (select) or right (select and attack / interact), as set in the shared mechanics tab.
            enemyClicker.start(index, android.os.SystemClock.uptimeMillis(), app.gamenative.actionbar.EnemyTargeting.clickButton(context))
            if (enemyClicker.active) previewHandler.postDelayed(enemyClickStep, app.gamenative.actionbar.EnemyClickTargeter.POLL_MS)
        } else startTabSeek(index)
    }

    /**
     * "点击当前目标姓名板": clicks the current target's own nameplate with [button], whatever the targeting
     * mode (it never cycles Tab). No target or no visible plate leaves the cursor alone.
     */
    internal fun clickCurrentTargetNameplate(button: app.gamenative.actionbar.NameplateClickButton) {
        cancelEnemySeek()
        enemyClicker.startCurrentTarget(android.os.SystemClock.uptimeMillis(), button)
        if (enemyClicker.active) previewHandler.postDelayed(enemyClickStep, app.gamenative.actionbar.EnemyClickTargeter.POLL_MS)
    }
    private val targetPlateHandler = app.gamenative.actionbar.TargetNameplateClick.Handler { button ->
        // Input arrives on several threads (touch, controller); the click job runs on the main looper.
        if (Looper.myLooper() == Looper.getMainLooper()) clickCurrentTargetNameplate(button)
        else previewHandler.post { clickCurrentTargetNameplate(button) }
    }
    private val enemyMonitorSelectHandler = app.gamenative.actionbar.EnemyMonitorFace.SelectHandler { index ->
        if (Looper.myLooper() == Looper.getMainLooper()) startEnemySeek(index)
        else previewHandler.post { startEnemySeek(index) }
    }

    private fun startTabSeek(index: Int) {
        previewHandler.removeCallbacks(enemySeekStep)
        enemySeeker.start(index, android.os.SystemClock.uptimeMillis())
        enemySeekStep.run()
    }

    private fun cancelEnemySeek() {
        previewHandler.removeCallbacks(enemyClickStep)
        enemyClicker.cancel()
        previewHandler.removeCallbacks(enemySeekStep)
        enemySeeker.cancel()
    }

    init {
        app.gamenative.actionbar.TargetNameplateClick.handler = targetPlateHandler
        app.gamenative.actionbar.EnemyMonitorFace.selectHandler = enemyMonitorSelectHandler
        nameplateHits.onSelect = { startEnemySeek(it) }
        // Behind the menu and the highlight, and (when present) under the on-screen buttons.
        host.addView(
            nameplateHits,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        startNameplateHits()
        host.addView(
            overlayView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        // Above the menu, so a plate under the wheel or grid is still marked; it never takes touches.
        host.addView(
            nameplateHighlight,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    fun detach() {
        if (app.gamenative.actionbar.TargetNameplateClick.handler === targetPlateHandler) {
            app.gamenative.actionbar.TargetNameplateClick.handler = null
        }
        if (app.gamenative.actionbar.EnemyMonitorFace.selectHandler === enemyMonitorSelectHandler) {
            app.gamenative.actionbar.EnemyMonitorFace.selectHandler = null
        }
        cancelEnemySeek()
        stopNameplateHits()
        onRadialMenuInputCancelled()
        inputControlsView?.setRadialMenuListener(null)
        inputControlsView?.setUnhandledTouchListener(null)
        touchpadView?.setOpenRadialMenuCallback(null)
        settingsDialog?.dismiss()
        settingsDialog = null
        if (overlayView.parent === host) {
            host.removeView(overlayView)
        }
        if (nameplateHighlight.parent === host) host.removeView(nameplateHighlight)
        if (nameplateHits.parent === host) host.removeView(nameplateHits)
    }

    fun bindInputControlsView(view: InputControlsView?) {
        onRadialMenuInputCancelled()
        inputControlsView?.setRadialMenuListener(null)
        inputControlsView?.setUnhandledTouchListener(null)
        inputControlsView = view
        view?.let { overlayView.setControlsStyle(it.primaryColor, it.secondaryColor) }
        view?.setRadialMenuListener(this)
        view?.setUnhandledTouchListener { event ->
            nameplateHits.hitsEnabled && nameplateHits.onTouchEvent(event)
        }
    }

    fun bindTouchpadView(view: TouchpadView?) {
        touchpadView?.setOpenRadialMenuCallback(null)
        touchpadView = view
        view?.setOpenRadialMenuCallback { x, y ->
            val generation = bindingDispatchGeneration
            view.post {
                if (touchpadView === view && generation == bindingDispatchGeneration) openFromGesture(view, x, y)
            }
        }
    }

    fun bindPhysicalControllerHandler(handler: PhysicalControllerHandler?) {
        physicalControllerHandler = handler
    }

    fun setProfile(profile: ControlsProfile?) {
        onRadialMenuInputCancelled()
        activeControlsProfile = profile
    }

    override fun onRadialMenuInputCancelled() {
        close(commit = false)
        cancelBindingDispatches()
    }

    fun showSettingsDialog(): Boolean {
        val profile = getOrCreateGameControlsProfile() ?: return false
        val existingDialog = settingsDialog
        if (existingDialog?.isShowing == true) {
            return true
        }

        onSettingsVisibilityChanged(true)
        val composeView = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        }
        if (!prepareComposeDialogHost(composeView)) {
            Timber.w("Unable to find Compose host owners for radial menu settings dialog")
            onSettingsVisibilityChanged(false)
            return false
        }
        val dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(composeView)
            setOnDismissListener {
                if (settingsDialog === this) {
                    settingsDialog = null
                    onSettingsVisibilityChanged(false)
                }
            }
        }
        settingsDialog = dialog
        composeView.setContent {
            PluviaTheme {
                RadialMenuSettingsContent(
                    profile = profile,
                    onDismiss = { dialog.dismiss() },
                    onSave = {
                        applyProfile(profile)
                        dialog.dismiss()
                    },
                )
            }
        }
        try {
            dialog.show()
        } catch (e: RuntimeException) {
            Timber.e(e, "Failed to show radial menu settings dialog")
            if (settingsDialog === dialog) settingsDialog = null
            onSettingsVisibilityChanged(false)
            return false
        }
        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        return true
    }

    private fun prepareComposeDialogHost(composeView: ComposeView): Boolean {
        val hasParentComposition = anchor.findViewTreeCompositionContext()?.let { compositionContext ->
            composeView.setParentCompositionContext(compositionContext)
            true
        } ?: false

        val hasLifecycleOwner = copyViewTreeOwner(
            className = "androidx.lifecycle.ViewTreeLifecycleOwner",
            target = composeView,
        )
        copyViewTreeOwner(
            className = "androidx.lifecycle.ViewTreeViewModelStoreOwner",
            target = composeView,
        )
        copyViewTreeOwner(
            className = "androidx.savedstate.ViewTreeSavedStateRegistryOwner",
            target = composeView,
        )

        return hasParentComposition || hasLifecycleOwner
    }

    private fun copyViewTreeOwner(className: String, target: View): Boolean {
        return try {
            val ownerClass = Class.forName(className)
            val owner = ownerClass.getMethod("get", View::class.java).invoke(null, anchor) ?: return false
            val setMethod = ownerClass.methods.firstOrNull { method ->
                method.name == "set" &&
                    method.parameterTypes.size == 2 &&
                    method.parameterTypes[0] == View::class.java &&
                    method.parameterTypes[1].isAssignableFrom(owner.javaClass)
            } ?: return false
            setMethod.invoke(null, target, owner)
            true
        } catch (e: ReflectiveOperationException) {
            Timber.d(e, "Unable to copy $className for radial menu settings dialog")
            false
        } catch (e: LinkageError) {
            Timber.d(e, "Unable to link $className for radial menu settings dialog")
            false
        }
    }

    override fun onRadialMenuTouchStart(pointerId: Int, x: Float, y: Float, menuId: String, openerTop: Float): Boolean {
        val view = inputControlsView ?: return false
        val menu = activeProfile()?.getRadialMenu(menuId) ?: return false
        val topInHost = pointFromView(view, x, openerTop).y
        if (!openAt(pointFromView(view, x, y), menu, Opener.CONTROL, openerTop = topInHost)) return false
        activeTouchPointerId = pointerId
        return true
    }

    override fun onRadialMenuTouchMove(pointerId: Int, x: Float, y: Float) {
        if (opener != Opener.CONTROL || pointerId != activeTouchPointerId) return
        inputControlsView?.let { updateSelection(pointFromView(it, x, y)) }
    }

    override fun onRadialMenuTouchEnd(pointerId: Int, commit: Boolean) {
        if (opener == Opener.CONTROL && pointerId == activeTouchPointerId) close(commit)
    }

    override fun onRadialMenuButtonStateChanged(isDown: Boolean) {
        onRadialMenuButtonStateChanged(isDown, commit = true)
    }

    fun onRadialMenuButtonStateChanged(isDown: Boolean, commit: Boolean) {
        if (isDown) openCentered() else if (opener == Opener.CONTROLLER) close(commit)
    }

    fun onRadialMenuVectorChanged(x: Float, y: Float) {
        if (opener != Opener.CONTROLLER) return
        val magnitude = sqrt(x * x + y * y)
        if (magnitude < 0.25f) {
            selectSlot(-1)
            return
        }
        browsedSelection = true
        val grid = activeGrid
        val scale = maxOf(1f, magnitude)
        // The analog vector is normalized before mapping it to a finite visible menu.
        val dx = if (grid != null) x.coerceIn(-1f, 1f) * grid.halfWidth * 0.99f
            else x / scale * overlayView.radiusPx * 0.99f
        val dy = if (grid != null) y.coerceIn(-1f, 1f) * grid.halfHeight * 0.99f
            else y / scale * overlayView.radiusPx * 0.99f
        updateSelection(PointF(wheelCenter.x + dx, wheelCenter.y + dy))
    }

    fun onHostTouchEvent(event: MotionEvent): Boolean {
        if (opener == null || opener == Opener.CONTROL) return false
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (activeTouchPointerId != MotionEvent.INVALID_POINTER_ID) return false
                claimHostPointer(event, event.actionIndex)
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(activeTouchPointerId)
                if (index < 0) return false
                updateSelection(pointFromEventPointer(event, index))
                // Other fingers may still be driving the joystick or camera.
                event.pointerCount == 1
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) != activeTouchPointerId) return false
                updateSelection(pointFromEventPointer(event, event.actionIndex))
                close(commit = (event.flags and MotionEvent.FLAG_CANCELED) == 0)
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                close(commit = false)
                false
            }
            else -> false
        }
    }

    private fun getOrCreateGameControlsProfile(): ControlsProfile? {
        val manager = PluviaApp.inputControlsManager ?: InputControlsManager(context).also {
            PluviaApp.inputControlsManager = it
        }
        val profileId = container.selectedLayoutId()
        var profile = if (profileId != null) manager.getProfile(profileId) else null
        if (profile == null) {
            val allProfiles = manager.getProfiles(false)
            val sourceProfile = manager.getProfile(0)
                ?: allProfiles.firstOrNull { it.id == 2 }
                ?: allProfiles.firstOrNull()
            if (sourceProfile != null) {
                profile = try {
                    val duplicate = manager.duplicateProfile(sourceProfile)
                    duplicate.setName("${gameNameProvider()} - Controls")
                    duplicate.save()
                    container.chooseLayout(duplicate.id)
                    duplicate
                } catch (e: Exception) {
                    Timber.e(e, "Failed to auto-create controls profile for ${container.name}")
                    null
                }
            }
        }
        applyProfile(profile)
        return profile
    }

    private fun applyProfile(profile: ControlsProfile?) {
        setProfile(profile)
        if (profile != null) {
            if (inputControlsView?.profile != null) {
                inputControlsView?.setProfile(profile)
            }
            physicalControllerHandler?.setProfile(profile)
        }
    }

    private fun activeProfile(): ControlsProfile? {
        inputControlsView?.profile?.let { return it }
        activeControlsProfile?.let { return it }

        val manager = PluviaApp.inputControlsManager ?: return null
        val profileId = container.selectedLayoutId()
        val profile = if (profileId != null) manager.getProfile(profileId) else null
        return profile ?: manager.getProfile(0) ?: manager.getProfiles(false).firstOrNull()
    }

    private fun openCentered() {
        val menu = activeProfile()?.defaultRadialMenu ?: return
        val width = host.width.takeIf { it > 0 } ?: anchor.width.takeIf { it > 0 }
            ?: context.resources.displayMetrics.widthPixels
        val height = host.height.takeIf { it > 0 } ?: anchor.height.takeIf { it > 0 }
            ?: context.resources.displayMetrics.heightPixels
        openAt(PointF(width * 0.5f, height * 0.5f), menu, Opener.CONTROLLER)
    }

    private fun openFromGesture(sourceView: View, x: Float, y: Float) {
        val menu = activeProfile()?.defaultRadialMenu ?: return
        openAt(pointFromView(sourceView, x, y), menu, Opener.GESTURE)
    }

    private fun openAt(point: PointF, menu: RadialMenu, source: Opener, openerTop: Float? = null): Boolean {
        if (openMenu != null || (!menu.isNearbyEnemies && !menu.isNearbyParty && !menu.isRaidMarkers && !menu.isLayerSwitch && !menu.isChatChannels && menu.enabledSlots.isEmpty())) return false
        cancelEnemySeek()
        // A nearby-enemies menu takes one cell per unit visible right now; the layout then stays
        // fixed while the finger is down, and release re-checks that the unit is still there.
        val slots = radialSelectionSlots(menu, app.gamenative.actionbar.EnemySync.nearby(),
            app.gamenative.actionbar.PartySync.present(), app.gamenative.chat.ChatWhisperSync.recentTargets())
        inputControlsView?.let { overlayView.setControlsStyle(it.primaryColor, it.secondaryColor) }
        inputControlsView?.setRadialMenuOpen(true)
        openMenu = menu
        opener = source
        touchOrigin.set(point)
        awaitingControlDrag = source == Opener.CONTROL
        browsedSelection = false
        val width = host.width.takeIf { it > 0 }?.toFloat()
            ?: context.resources.displayMetrics.widthPixels.toFloat()
        val height = host.height.takeIf { it > 0 }?.toFloat()
            ?: context.resources.displayMetrics.heightPixels.toFloat()
        val density = context.resources.displayMetrics.density
        overlayView.prepareGeometry(menu, width, height)
        // Grid menus, and wheels with more than eight cells, share one grid layout.
        val grid = if (GridMenuLayout.usesGrid(menu.style, slots.size))
            GridMenuLayout.create(slots.size, density, width, height, menu.sizePercent) else null
        activeGrid = grid
        val center = if (grid != null) {
            val gap = 6f * density
            val (cx, cy) = grid.centerNear(
                point.x, point.y, width, height, 8f * density,
                adjacent = source == Opener.CONTROL,
                openerTop = if (source == Opener.CONTROL) openerTop else null,
                gap = gap,
            )
            PointF(cx, cy)
        } else clampCenter(point)
        wheelCenter.set(center)
        overlayView.show(menu, center.x, center.y, grid, slots, inputControlsView?.activeControlLayer)
        if (menu.isNearbyEnemies || slots.any { it.enemyIndex > 0 }) {
            app.gamenative.actionbar.EnemySync.onNameBitmapsUpdated = { overlayView.postInvalidate() }
            if (app.gamenative.actionbar.EnemySync.nearby().any { it.unitName.isBlank() }) {
                app.gamenative.actionbar.EnemyNameAtlas.requestCapture()
            }
        }
        return true
    }

    private fun close(commit: Boolean) {
        if (openMenu == null) return
        val menu = openMenu!!
        val slot = overlayView.slots.getOrNull(overlayView.selectedIndex())
        val fireDefaultTap = commit && slot == null && !browsedSelection && !menu.tapBindingCombo.isEmpty
        selectSlot(-1)
        stopNameplatePreview(forget = true)
        app.gamenative.actionbar.EnemySync.onNameBitmapsUpdated = null
        overlayView.hide()
        inputControlsView?.setRadialMenuOpen(false)
        openMenu = null
        activeGrid = null
        opener = null
        browsedSelection = false
        activeTouchPointerId = MotionEvent.INVALID_POINTER_ID
        if (commit && slot != null) {
            if (slot.chatCommand.isNotEmpty()) app.gamenative.chat.ChatChannelDispatcher.activate(slot.chatCommand)
            else if (slot.targetLayer != null) inputControlsView?.selectControlLayer(slot.targetLayer)
            else if (slot.enemyIndex > 0) startEnemySeek(slot.enemyIndex)
            else if (slot.raidMark > 0) app.gamenative.actionbar.RaidMarks.apply(slot.raidMark)
            else dispatchBinding(
                if (slot.partyIndex > 0) app.gamenative.actionbar.PartySync.binding(slot.partyIndex)
                else if (slot.actionBarSlot > 0) app.gamenative.actionbar.ActionBarSync.binding(slot.actionBarSlot)
                else slot.bindingCombo,
            )
        } else if (fireDefaultTap) {
            dispatchBinding(menu.tapBindingCombo)
        }
    }

    private fun updateSelection(point: PointF) {
        val menu = openMenu ?: return
        // A clamped wheel may place a sector over the opener. Ignore initial jitter only.
        if (awaitingControlDrag) {
            val dx = point.x - touchOrigin.x
            val dy = point.y - touchOrigin.y
            if (dx * dx + dy * dy <= tapSlop * tapSlop) return
            awaitingControlDrag = false
        }
        val travelX = point.x - touchOrigin.x
        val travelY = point.y - touchOrigin.y
        if (travelX * travelX + travelY * travelY > tapSlop * tapSlop) browsedSelection = true
        val localX = point.x - wheelCenter.x
        val localY = point.y - wheelCenter.y
        val grid = activeGrid
        val index = if (grid != null) grid.slotAt(localX, localY) else when (menu.style) {
            RadialMenu.Style.GRID -> -1
            RadialMenu.Style.WHEEL -> wheelSlotIndex(localX, localY, overlayView.deadZone(),
                overlayView.slots.size)
        }
        val enabled = overlayView.slots.getOrNull(index)?.isEnabled == true
        if (enabled) browsedSelection = true
        selectSlot(if (enabled) index else -1)
    }

    private fun selectSlot(index: Int) {
        val previous = overlayView.selectedIndex()
        if (previous == index) return
        previewHandler.removeCallbacks(previewSelectedSlot)
        overlayView.slots.getOrNull(previous)?.let { inputControlsView?.hideActionPreview(it) }
        overlayView.setSelectedIndex(index)
        updateNameplatePreview()
        // A faint detent each time the finger or stick lands on another sector or cell, not when it leaves them all.
        if (index >= 0) inputControlsView?.performSelectionHaptic()
        if (index >= 0) previewHandler.postDelayed(previewSelectedSlot, ViewConfiguration.getLongPressTimeout().toLong())
    }

    /** Starts, moves or stops the nameplate highlight for the selected cell. */
    private fun updateNameplatePreview() {
        val menu = openMenu
        val number = overlayView.slots.getOrNull(overlayView.selectedIndex())?.takeIf { it.isEnabled }?.enemyIndex ?: 0
        if (menu == null || !menu.isNameplatePreview || number <= 0) {
            // Positions stay known while the menu is open, so stepping back onto an enemy is marked at once.
            stopNameplatePreview(forget = menu == null)
            return
        }
        if (previewTracker.index == number && previewCallback != null) return
        stopNameplatePreview(forget = false)
        previewTracker.select(number)
        drawNameplatePreview()
        stepNameplatePreview()
    }

    /** Asks for the next scan (about 30 per second at most) and redraws; a highlight not seen lately fades out. */
    private fun stepNameplatePreview() {
        previewHandler.removeCallbacks(previewStep)
        if (openMenu == null || !previewTracker.active) return
        val generation = previewGeneration
        val callback = app.gamenative.actionbar.ActionBarSync.PreviewScanCallback { markers, region ->
            // Answered on the present thread; applied on the main thread unless the selection moved on.
            previewHandler.post { if (generation == previewGeneration) onNameplateMarkers(markers, region) }
        }
        previewCallback = callback
        app.gamenative.actionbar.ActionBarSync.requestPreviewScan(callback, previewTracker.nextRegion(android.os.SystemClock.uptimeMillis()))
        drawNameplatePreview()
        previewHandler.postDelayed(previewStep, app.gamenative.actionbar.NameplatePreviewTracker.SCAN_INTERVAL_MS)
    }

    private fun onNameplateMarkers(markers: Map<Int, app.gamenative.actionbar.ActionBarSync.ScreenPoint>,
                                   region: app.gamenative.actionbar.ActionBarSync.ScanRegion?) {
        if (openMenu == null || !previewTracker.active) return
        previewTracker.onMarkers(markers, region, android.os.SystemClock.uptimeMillis())
        drawNameplatePreview()
    }

    private fun drawNameplatePreview() {
        val at = previewTracker.highlight(android.os.SystemClock.uptimeMillis())?.let { screenToHost(it) }
        nameplateHighlight.show(at, previewTracker.index)
    }

    /** Stops scanning and hides the highlight; [forget] also drops every known plate position (menu closed). */
    private fun stopNameplatePreview(forget: Boolean) {
        previewGeneration++
        previewHandler.removeCallbacks(previewStep)
        previewCallback?.let { app.gamenative.actionbar.ActionBarSync.cancelPreviewScan(it) }
        previewCallback = null
        if (forget) previewTracker.clear() else previewTracker.select(0)
        nameplateHighlight.hide()
    }

    private fun startNameplateHits() {
        if (hitsStarted) return
        hitsStarted = true
        stepNameplateHits()
    }

    private fun stopNameplateHits() {
        hitsStarted = false
        hitGeneration++
        previewHandler.removeCallbacks(hitStep)
        hitCallback?.let { app.gamenative.actionbar.ActionBarSync.cancelHitScan(it) }
        hitCallback = null
        numberTracker.clear()
        nameplateHits.targets = emptyList()
        nameplateHits.hitsEnabled = false
        nameplateHits.onSelect = null
    }

    /** Scans visible plates (about 30 per second at most) and refreshes invisible number targets. */
    private fun stepNameplateHits() {
        previewHandler.removeCallbacks(hitStep)
        if (!hitsStarted) return
        val edit = inputControlsView?.isEditMode == true
        val menuOpen = openMenu != null
        nameplateHits.hitsEnabled = !edit && !menuOpen
        val now = android.os.SystemClock.uptimeMillis()
        val living = app.gamenative.actionbar.EnemySync.nearby(now)
        val generation = hitGeneration
        val callback = app.gamenative.actionbar.ActionBarSync.PreviewScanCallback { markers, region ->
            previewHandler.post { if (generation == hitGeneration) onNameplateHitMarkers(markers, region) }
        }
        hitCallback = callback
        // Always search: plates can show numbers before the enemy wire is decoded. An empty
        // nearby() list used to skip the scan, so taps on visible numbers did nothing.
        val discovery = living.isEmpty() && !numberTracker.hasTargets
        app.gamenative.actionbar.ActionBarSync.requestHitScan(
            callback,
            if (discovery) null else numberTracker.nextRegion(now),
        )
        drawNameplateHits()
        previewHandler.postDelayed(
            hitStep,
            app.gamenative.actionbar.NameplateNumberTracker.scanInterval(living.isNotEmpty(), numberTracker.hasTargets),
        )
    }

    private fun onNameplateHitMarkers(markers: Map<Int, app.gamenative.actionbar.ActionBarSync.ScreenPoint>,
                                      region: app.gamenative.actionbar.ActionBarSync.ScanRegion?) {
        if (!hitsStarted) return
        numberTracker.onMarkers(markers, region, android.os.SystemClock.uptimeMillis())
        drawNameplateHits()
    }

    private fun drawNameplateHits() {
        val now = android.os.SystemClock.uptimeMillis()
        nameplateHits.targets = numberTracker.targets(now).mapNotNull { (number, point) ->
            screenToHost(point)?.let { NameplateNumberHitView.Target(number, it.x, it.y) }
        }
    }

    /** Where X screen point [p] is drawn, in [host] coordinates (renderer scaling, view offset and portrait zoom). */
    private fun gameToHost(p: app.gamenative.actionbar.ActionBarSync.ScreenPoint): PointF? {
        val renderer = xServer.renderer ?: return null
        val view = renderer.rendererView as? View ?: return null
        if (!view.isShown || view.width <= 0 || view.height <= 0) return null
        val screen = xServer.screenInfo ?: return null
        val vulkan = renderer as? com.winlator.renderer.VulkanRenderer
        // The cursor-following pan shifts the picture with the pointer; no fixed mapping exists then.
        if (vulkan?.isScreenOffsetYRelativeToCursor == true) return null
        val surfaceW = vulkan?.surfaceWidth?.takeIf { it > 0 } ?: view.width
        val surfaceH = vulkan?.surfaceHeight?.takeIf { it > 0 } ?: view.height
        val mapping = SurfaceMapping.of(vulkan?.outputScalingMode ?: com.winlator.renderer.VulkanRenderer.SCALE_FIT,
            renderer.isFullscreen, surfaceW, surfaceH, screen.width.toInt(), screen.height.toInt()) ?: return null
        val localX = mapping.mapX(p.x.toFloat()) * view.width / surfaceW
        val localY = mapping.mapY(p.y.toFloat()) * view.height / surfaceH
        mapToAncestor(view, host, localX, localY)?.let { return it }
        val a = IntArray(2); val b = IntArray(2)
        view.getLocationOnScreen(a); host.getLocationOnScreen(b)
        return PointF(a[0] - b[0] + localX, a[1] - b[1] + localY)
    }

    private fun pointFromView(sourceView: View, x: Float, y: Float): PointF {
        val sourceLocation = IntArray(2)
        val hostLocation = IntArray(2)
        sourceView.getLocationOnScreen(sourceLocation)
        host.getLocationOnScreen(hostLocation)
        return PointF(
            sourceLocation[0] - hostLocation[0] + x,
            sourceLocation[1] - hostLocation[1] + y,
        )
    }

    private fun claimHostPointer(event: MotionEvent, pointerIndex: Int) {
        if (pointerIndex < 0 || pointerIndex >= event.pointerCount) return
        activeTouchPointerId = event.getPointerId(pointerIndex)
        updateSelection(pointFromEventPointer(event, pointerIndex))
    }

    private fun pointFromEventPointer(event: MotionEvent, pointerIndex: Int): PointF {
        val hostLocation = IntArray(2)
        host.getLocationOnScreen(hostLocation)
        val rawX = event.rawX + (event.getX(pointerIndex) - event.x)
        val rawY = event.rawY + (event.getY(pointerIndex) - event.y)
        return PointF(
            rawX - hostLocation[0],
            rawY - hostLocation[1],
        )
    }

    private fun clampCenter(point: PointF): PointF {
        val width = host.width.takeIf { it > 0 }?.toFloat()
            ?: context.resources.displayMetrics.widthPixels.toFloat()
        val height = host.height.takeIf { it > 0 }?.toFloat()
            ?: context.resources.displayMetrics.heightPixels.toFloat()
        val margin = overlayView.displayRadius() + 8f * context.resources.displayMetrics.density
        fun clampAxis(value: Float, size: Float): Float {
            return if (size <= margin * 2f) size * 0.5f else value.coerceIn(margin, size - margin)
        }
        return PointF(clampAxis(point.x, width), clampAxis(point.y, height))
    }

    private fun dispatchBinding(bindingCombo: BindingCombo, holdMs: Long = BINDING_PRESS_MS) {
        if (bindingCombo.isEmpty || Binding.OPEN_RADIAL_MENU in bindingCombo.bindings) return
        cancelBindingDispatches()

        if (bindingCombo.isSequence) {
            dispatchBindingSequence(bindingCombo)
            return
        }

        val generation = bindingDispatchGeneration
        for (binding in bindingCombo.bindings) {
            if (generation != bindingDispatchGeneration) return
            pressDispatchedBinding(binding)
        }
        host.postDelayed({
            if (generation != bindingDispatchGeneration) return@postDelayed
            bindingCombo.bindings.asReversed().forEach { binding ->
                releaseDispatchedBinding(binding)
            }
        }, holdMs)
    }

    private fun dispatchBindingSequence(bindingCombo: BindingCombo) {
        val generation = bindingDispatchGeneration
        bindingCombo.bindings.forEachIndexed { index, binding ->
            host.postDelayed({
                if (generation != bindingDispatchGeneration) return@postDelayed
                pressDispatchedBinding(binding)
                host.postDelayed({
                    if (generation != bindingDispatchGeneration) return@postDelayed
                    releaseDispatchedBinding(binding)
                }, BINDING_PRESS_MS)
            }, index * bindingCombo.sequenceDelayMs.toLong())
        }
    }

    private fun pressDispatchedBinding(binding: Binding) {
        if (binding != Binding.OPEN_NAVIGATION_MENU && binding != Binding.SHOW_KEYBOARD) {
            activeDispatchedBindings.add(binding)
        }
        applyBinding(binding, true, bindingOffset(binding))
    }

    private fun releaseDispatchedBinding(binding: Binding) {
        if (activeDispatchedBindings.remove(binding)) applyBinding(binding, false, 0f)
    }

    private fun cancelBindingDispatches() {
        bindingDispatchGeneration++
        while (activeDispatchedBindings.isNotEmpty()) {
            val binding = activeDispatchedBindings.removeAt(activeDispatchedBindings.lastIndex)
            applyBinding(binding, false, 0f)
        }
    }

    private fun bindingOffset(binding: Binding): Float {
        return when (binding) {
            Binding.GAMEPAD_LEFT_THUMB_UP,
            Binding.GAMEPAD_LEFT_THUMB_LEFT,
            Binding.GAMEPAD_RIGHT_THUMB_UP,
            Binding.GAMEPAD_RIGHT_THUMB_LEFT,
            -> -1f
            Binding.GAMEPAD_LEFT_THUMB_DOWN,
            Binding.GAMEPAD_LEFT_THUMB_RIGHT,
            Binding.GAMEPAD_RIGHT_THUMB_DOWN,
            Binding.GAMEPAD_RIGHT_THUMB_RIGHT,
            Binding.GAMEPAD_BUTTON_L2,
            Binding.GAMEPAD_BUTTON_R2,
            -> 1f
            else -> 0f
        }
    }

    private fun applyBinding(binding: Binding, isActionDown: Boolean, offset: Float = 0f) {
        if (binding == Binding.NONE || binding == Binding.OPEN_RADIAL_MENU) return
        if (app.gamenative.actionbar.TargetNameplateClick.handle(binding, isActionDown)) return
        if (app.gamenative.actionbar.NavigationAutoRun.handle(binding, isActionDown)) return
        if (app.gamenative.combat.CombatAssistController.handle(binding, isActionDown)) return
        if (binding == Binding.OPEN_NAVIGATION_MENU) {
            if (isActionDown) openQuickMenu()
            return
        }
        if (binding == Binding.SHOW_KEYBOARD) {
            if (isActionDown) showKeyboard(inputControlsView ?: host, "onscreen_keyboard_enabled_from_radial_menu")
            return
        }

        val view = inputControlsView
        if (binding == Binding.GYRO_MODIFIER) {
            view?.handleInputEvent(binding, isActionDown, offset)
            return
        }
        if (view?.profile != null) {
            view.handleInputEvent(binding, isActionDown, offset)
            if (binding.isGamepad) {
                sendCurrentGamepadState(view.profile)
            }
            return
        }

        if (binding.isGamepad) {
            sendGamepadState(binding, isActionDown, offset)
            return
        }

        when (binding) {
            Binding.MOUSE_MOVE_LEFT,
            Binding.MOUSE_MOVE_RIGHT,
            Binding.MOUSE_MOVE_UP,
            Binding.MOUSE_MOVE_DOWN,
            -> {
                if (!isActionDown) return
                val dx = when (binding) {
                    Binding.MOUSE_MOVE_LEFT -> -24
                    Binding.MOUSE_MOVE_RIGHT -> 24
                    else -> 0
                }
                val dy = when (binding) {
                    Binding.MOUSE_MOVE_UP -> -24
                    Binding.MOUSE_MOVE_DOWN -> 24
                    else -> 0
                }
                xServer.injectPointerMoveDelta(dx, dy)
            }
            else -> {
                val pointerButton = binding.pointerButton
                if (isActionDown) {
                    if (pointerButton != null) xServer.injectPointerButtonPress(pointerButton)
                    else binding.inject(xServer, true)
                } else {
                    if (pointerButton != null) xServer.injectPointerButtonRelease(pointerButton)
                    else binding.inject(xServer, false)
                }
            }
        }
    }

    private fun sendGamepadState(binding: Binding, isActionDown: Boolean, offset: Float) {
        val profile = activeProfile() ?: return
        val state = profile.gamepadState
        val winHandler = xServer.winHandler ?: PluviaApp.xServerView?.getxServer()?.winHandler

        val buttonIdx = binding.ordinal - Binding.GAMEPAD_BUTTON_A.ordinal
        if (buttonIdx <= ExternalController.IDX_BUTTON_R2.toInt()) {
            when (buttonIdx) {
                ExternalController.IDX_BUTTON_L2.toInt() -> {
                    state.triggerL = if (isActionDown) offset else 0f
                    state.setPressed(ExternalController.IDX_BUTTON_L2.toInt(), isActionDown)
                }
                ExternalController.IDX_BUTTON_R2.toInt() -> {
                    state.triggerR = if (isActionDown) offset else 0f
                    state.setPressed(ExternalController.IDX_BUTTON_R2.toInt(), isActionDown)
                }
                else -> state.setPressed(buttonIdx, isActionDown)
            }
        } else {
            when (binding) {
                Binding.GAMEPAD_LEFT_THUMB_UP,
                Binding.GAMEPAD_LEFT_THUMB_DOWN,
                -> state.thumbLY = if (isActionDown) offset else 0f
                Binding.GAMEPAD_LEFT_THUMB_LEFT,
                Binding.GAMEPAD_LEFT_THUMB_RIGHT,
                -> state.thumbLX = if (isActionDown) offset else 0f
                Binding.GAMEPAD_RIGHT_THUMB_UP,
                Binding.GAMEPAD_RIGHT_THUMB_DOWN,
                -> state.thumbRY = if (isActionDown) offset else 0f
                Binding.GAMEPAD_RIGHT_THUMB_LEFT,
                Binding.GAMEPAD_RIGHT_THUMB_RIGHT,
                -> state.thumbRX = if (isActionDown) offset else 0f
                Binding.GAMEPAD_DPAD_UP,
                Binding.GAMEPAD_DPAD_RIGHT,
                Binding.GAMEPAD_DPAD_DOWN,
                Binding.GAMEPAD_DPAD_LEFT,
                -> state.dpad[binding.ordinal - Binding.GAMEPAD_DPAD_UP.ordinal] = isActionDown
                else -> Unit
            }
        }

        winHandler?.currentController?.state?.copy(state)
        winHandler?.sendGamepadState()
        winHandler?.sendVirtualGamepadState(state)
    }

    private fun sendCurrentGamepadState(profile: ControlsProfile?) {
        val state = profile?.gamepadState ?: return
        val winHandler = xServer.winHandler ?: PluviaApp.xServerView?.getxServer()?.winHandler
        winHandler?.currentController?.state?.copy(state)
        winHandler?.sendGamepadState()
        winHandler?.sendVirtualGamepadState(state)
    }
}

internal const val NO_NEARBY_ENEMIES = "附近没有非友方目标"
internal const val NO_PARTY_INFO = "暂无队伍信息"

/**
 * The cells a menu shows when it opens: its configured slots, or for a menu bound to nearby
 * non-friendly units one cell per live nameplate number (in number order, so colours match the
 * badges). With nobody around a single inert cell explains why nothing can be chosen.
 */
internal fun radialSelectionSlots(
    menu: RadialMenu,
    nearby: List<app.gamenative.actionbar.EnemySlot>,
    party: List<app.gamenative.actionbar.PartyMember> = emptyList(),
    recentWhispers: List<String> = emptyList(),
): List<RadialMenu.Slot> {
    // Chat channel switcher: Say / Party / Guild / Raid + dynamic recent whisper replies.
    if (menu.isChatChannels && !menu.isNearbyEnemies && !menu.isRaidMarkers && !menu.isNearbyParty && !menu.isLayerSwitch) {
        return app.gamenative.chat.ChatChannelPreset.buildRadialSlots(recentWhispers)
    }
    // Control layer switcher: switch persistently between Base / A / B / C / D.
    if (menu.isLayerSwitch && !menu.isNearbyEnemies && !menu.isRaidMarkers && !menu.isNearbyParty) {
        return listOf(ControlLayer.BASE, ControlLayer.A, ControlLayer.B, ControlLayer.C, ControlLayer.D).map { layer ->
            RadialMenu.Slot().apply { targetLayer = layer }
        }
    }
    // Raid markers: eight built-in icons plus clear, always the same set on the current target.
    if (menu.isRaidMarkers && !menu.isNearbyEnemies) {
        return (listOf(RadialMenu.RAID_MARK_CLEAR) + (1..8).toList()).map { mark ->
            RadialMenu.Slot().apply { raidMark = mark }
        }
    }
    // A party menu mirrors the nearby-enemies pattern: one cell per member that exists right now, in
    // roster order (player first), so a solo player sees one cell and a full group sees five.
    if (menu.isNearbyParty && !menu.isNearbyEnemies) {
        if (party.isEmpty()) return listOf(RadialMenu.Slot(NO_PARTY_INFO, BindingCombo.none()))
        return party.take(RadialMenu.MAX_PARTY_INDEX).map { member -> RadialMenu.Slot().apply { partyIndex = member.index } }
    }
    if (!menu.isNearbyEnemies) return menu.selectionSlots
    if (nearby.isEmpty()) return listOf(RadialMenu.Slot(NO_NEARBY_ENEMIES, BindingCombo.none()))
    return nearby.take(RadialMenu.MAX_SLOTS).map { enemy -> RadialMenu.Slot().apply { enemyIndex = enemy.index } }
}
