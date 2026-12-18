package app.gamenative.combat

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.gamenative.actionbar.WowCharacter
import com.winlator.inputcontrols.Binding
import com.winlator.xserver.XServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicBoolean

data class CombatAssistUiState(
    val activeProfileId: String = "",
    val activeProfileName: String = "",
    val continuousEnabled: Boolean = false,
    val autoEngageEnabled: Boolean = false,
    val autoEngagePhase: AutoEngagePhase = AutoEngagePhase.IDLE,
    val autoEngageStatus: String = "",
    val engageDistanceYards: Int = 5,
    val postKillBehavior: PostKillBehavior = PostKillBehavior.STOP_AFTER_KILL,
    val safetyPaused: Boolean = false,
    val safetyPauseReason: String = "",
    val lastRuleName: String = "",
    val lastIdleReason: String = "",
)

/**
 * Top-level runtime coordinator connecting State Acquisition -> Decision Engine -> Action Execution.
 * Supports:
 * - Single-tap execution ([Binding.COMBAT_ASSIST_TAP])
 * - Locked continuous fire ([Binding.COMBAT_ASSIST_TOGGLE])
 * - One-key Auto-Engage Combat ([Binding.COMBAT_AUTO_ENGAGE_TOGGLE]): target -> approach -> stop & fight
 * - Automatic safety pause/stop when QuickMenu, soft keyboard/chat, layout editor, manual movement,
 *   or backgrounding is active
 * - Per-character profile auto-binding
 */
object CombatAssistController {
    private const val LOOP_INTERVAL_MS = 60L
    private const val AUTO_ENGAGE_INTERVAL_MS = 50L

    @Volatile private var xServer: XServer? = null
    @Volatile private var store: CombatProfileStore? = null
    @Volatile private var targetEnemyHandler: ((Int) -> Boolean)? = null
    @Volatile private var activeProfile: CombatProfile = CombatProfileTemplates.generalStarter()
    @Volatile private var strategy: CombatStrategy = RuleBasedCombatStrategy(activeProfile)
    private val runtime = CombatRuntimeState()

    private val continuous = AtomicBoolean(false)
    private val autoEngageActive = AtomicBoolean(false)
    @Volatile private var quickMenuOpen = false
    @Volatile private var softKeyboardFocused = false
    @Volatile private var editModeOpen = false
    @Volatile private var appPaused = false

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val _uiState = MutableStateFlow(
        CombatAssistUiState(
            activeProfileId = activeProfile.id,
            activeProfileName = activeProfile.name,
            engageDistanceYards = activeProfile.autoEngage.engageDistanceYards,
            postKillBehavior = activeProfile.autoEngage.postKillBehavior,
        ),
    )
    val uiState: StateFlow<CombatAssistUiState> get() = _uiState

    private val liveExecutor = XServerCombatActionExecutor(
        xServerProvider = { xServer },
        targetEnemyByIndex = { idx -> targetEnemyHandler?.invoke(idx) == true },
    )

    private val liveMovement = XServerAutoEngageMovementExecutor(
        xServerProvider = { xServer },
    )

    private val autoEngageEngine = AutoEngageEngine(
        movement = liveMovement,
        actionExecutor = liveExecutor,
        combatStepper = { snap, _ ->
            val decision = strategy.decide(snap, runtime, isContinuous = true)
            if (decision is CombatDecision.Execute) {
                liveExecutor.execute(decision.action, snap)
                publishState(lastRule = decision.ruleName, lastIdle = "")
            }
            decision
        },
    )

    private val loopRunnable = object : Runnable {
        override fun run() {
            if (!continuous.get()) return
            if (!isSafetyBlocked()) {
                stepOnce(isContinuous = true)
            }
            if (continuous.get()) {
                mainHandler.postDelayed(this, LOOP_INTERVAL_MS)
            }
        }
    }

    private val autoEngageRunnable = object : Runnable {
        override fun run() {
            if (!autoEngageActive.get()) return
            if (isSafetyBlocked()) {
                stopAutoEngage(safetyReason())
                return
            }
            val nowMs = SystemClock.uptimeMillis()
            if (autoEngageEngine.phase == AutoEngagePhase.APPROACHING ||
                autoEngageEngine.phase == AutoEngagePhase.AVOIDING_OBSTACLE ||
                autoEngageEngine.phase == AutoEngagePhase.ACQUIRING_TARGET
            ) {
                AutoEngageMarkerTracker.requestRefreshIfDue(nowMs)
            }
            val snap = LiveCombatStateProvider.capture(nowMs)
            val phase = autoEngageEngine.step(snap, activeProfile, nowMs)
            if (phase == AutoEngagePhase.IDLE) {
                autoEngageActive.set(false)
                AutoEngageMarkerTracker.clear()
                publishState()
                return
            }
            publishState()
            if (autoEngageActive.get()) {
                mainHandler.postDelayed(this, AUTO_ENGAGE_INTERVAL_MS)
            }
        }
    }

    @JvmStatic fun initialize(context: Context) {
        if (store == null) {
            store = CombatProfileStore(context.applicationContext)
        }
        reloadActiveProfile(null)
    }

    @JvmStatic fun attachServer(server: XServer?) {
        xServer = server
        if (server == null) {
            stopContinuous("游戏连接已断开")
            stopAutoEngage("游戏连接已断开")
        }
    }

    fun setTargetEnemyHandler(handler: ((Int) -> Boolean)?) {
        targetEnemyHandler = handler
    }

    fun registerExtensionHandler(kind: String, handler: CombatExtensionHandler) {
        liveExecutor.registerExtensionHandler(kind, handler)
    }

    fun profileStore(context: Context): CombatProfileStore {
        return store ?: CombatProfileStore(context.applicationContext).also { store = it }
    }

    fun currentProfile(): CombatProfile = activeProfile

    fun setActiveProfile(profile: CombatProfile) {
        activeProfile = profile
        strategy = RuleBasedCombatStrategy(profile)
        runtime.reset()
        store?.setActiveProfileId(profile.id)
        publishState()
    }

    fun updatePostKillBehavior(behavior: PostKillBehavior) {
        val updated = activeProfile.copy(
            autoEngage = activeProfile.autoEngage.copy(postKillBehavior = behavior),
        )
        store?.saveProfile(updated)
        setActiveProfile(updated)
    }

    internal fun reloadActiveProfile(character: WowCharacter?) {
        val s = store ?: return
        val resolved = s.resolveForCharacter(character)
        if (resolved != activeProfile) {
            activeProfile = resolved
            strategy = RuleBasedCombatStrategy(resolved)
            runtime.reset()
        }
        publishState()
    }

    internal fun onCharacterChanged(character: WowCharacter?) {
        if (character == null) return
        reloadActiveProfile(character)
    }

    /**
     * Handles [Binding.COMBAT_ASSIST_TAP], [Binding.COMBAT_ASSIST_TOGGLE], and
     * [Binding.COMBAT_AUTO_ENGAGE_TOGGLE] from touch/controller/radial inputs.
     */
    @JvmStatic fun handle(binding: Binding, isActionDown: Boolean): Boolean {
        if (!binding.isCombatAssist) return false
        if (!isActionDown) return true
        when (binding) {
            Binding.COMBAT_ASSIST_TAP -> {
                if (!isSafetyBlocked()) stepOnce(isContinuous = false)
            }
            Binding.COMBAT_ASSIST_TOGGLE -> toggleContinuous()
            Binding.COMBAT_AUTO_ENGAGE_TOGGLE -> toggleAutoEngage()
            else -> return false
        }
        return true
    }

    /** Returns true if [binding] represents manual player movement that should immediately stop Auto-Engage. */
    @JvmStatic fun isManualMovementBinding(binding: Binding?): Boolean = when (binding) {
        Binding.KEY_W, Binding.KEY_A, Binding.KEY_S, Binding.KEY_D,
        Binding.KEY_Q, Binding.KEY_E,
        Binding.KEY_UP, Binding.KEY_DOWN, Binding.KEY_LEFT, Binding.KEY_RIGHT,
        Binding.GAMEPAD_LEFT_THUMB_UP, Binding.GAMEPAD_LEFT_THUMB_DOWN,
        Binding.GAMEPAD_LEFT_THUMB_LEFT, Binding.GAMEPAD_LEFT_THUMB_RIGHT,
        Binding.GAMEPAD_DPAD_UP, Binding.GAMEPAD_DPAD_DOWN,
        Binding.GAMEPAD_DPAD_LEFT, Binding.GAMEPAD_DPAD_RIGHT -> true
        else -> false
    }

    /** Called by touch / physical controller input handlers when the user manually moves. */
    @JvmStatic fun onManualMovementInput() {
        if (autoEngageActive.get() || autoEngageEngine.isActive) {
            stopAutoEngage("检测到手动移动，已停止自动打怪")
        }
    }

    fun toggleContinuous(): Boolean {
        val next = !continuous.get()
        setContinuous(next)
        return next
    }

    fun setContinuous(enabled: Boolean) {
        if (enabled) {
            if (isSafetyBlocked()) {
                publishState()
                return
            }
            if (autoEngageActive.get()) stopAutoEngage("已切换至锁定连发")
            if (continuous.compareAndSet(false, true)) {
                mainHandler.removeCallbacks(loopRunnable)
                mainHandler.post(loopRunnable)
            }
        } else {
            stopContinuous("")
        }
        publishState()
    }

    fun stopContinuous(reason: String = "") {
        val wasRunning = continuous.getAndSet(false)
        if (wasRunning) mainHandler.removeCallbacks(loopRunnable)
        publishState(lastIdle = reason)
    }

    @JvmStatic fun isContinuousActive(): Boolean = continuous.get()

    fun toggleAutoEngage(): Boolean {
        val next = !autoEngageActive.get()
        setAutoEngage(next)
        return next
    }

    fun setAutoEngage(enabled: Boolean) {
        if (enabled) {
            if (isSafetyBlocked()) {
                publishState()
                return
            }
            if (continuous.get()) stopContinuous("已切换至一键自动打怪")
            if (autoEngageActive.compareAndSet(false, true)) {
                val nowMs = SystemClock.uptimeMillis()
                autoEngageEngine.start(nowMs)
                AutoEngageMarkerTracker.requestRefreshIfDue(nowMs)
                mainHandler.removeCallbacks(autoEngageRunnable)
                mainHandler.post(autoEngageRunnable)
            }
        } else {
            stopAutoEngage("已手动停止自动打怪")
        }
        publishState()
    }

    @JvmStatic fun stopAutoEngage(reason: String = "") {
        val wasRunning = autoEngageActive.getAndSet(false)
        if (wasRunning) {
            mainHandler.removeCallbacks(autoEngageRunnable)
            AutoEngageMarkerTracker.clear()
        }
        if (wasRunning || autoEngageEngine.isActive) {
            autoEngageEngine.stop(reason)
            publishState()
        }
    }

    @JvmStatic fun isAutoEngageActive(): Boolean = autoEngageActive.get()

    /** Safety gates: automatically stop continuous fire & auto-engage when overlays, chat, or backgrounding occur. */
    fun setQuickMenuOpen(open: Boolean) {
        quickMenuOpen = open
        if (open) {
            stopContinuous("已打开快捷菜单")
            stopAutoEngage("已打开快捷菜单")
        } else publishState()
    }

    fun setSoftKeyboardFocused(focused: Boolean) {
        softKeyboardFocused = focused
        if (focused) {
            stopContinuous("聊天/软键盘已激活")
            stopAutoEngage("聊天/软键盘已激活")
        } else publishState()
    }

    fun setEditModeOpen(open: Boolean) {
        editModeOpen = open
        if (open) {
            stopContinuous("布局编辑中")
            stopAutoEngage("布局编辑中")
        } else publishState()
    }

    fun setAppPaused(paused: Boolean) {
        appPaused = paused
        if (paused) {
            stopContinuous("应用进入后台")
            stopAutoEngage("应用进入后台")
        } else publishState()
    }

    private fun isSafetyBlocked(): Boolean =
        quickMenuOpen || softKeyboardFocused || editModeOpen || appPaused

    private fun safetyReason(): String = when {
        appPaused -> "应用在后台"
        quickMenuOpen -> "快捷菜单打开中"
        softKeyboardFocused -> "聊天/软键盘输入中"
        editModeOpen -> "布局编辑中"
        else -> ""
    }

    internal fun stepOnce(
        isContinuous: Boolean,
        stateProvider: CombatStateProvider = LiveCombatStateProvider,
        executor: CombatActionExecutor = liveExecutor,
        nowMs: Long = SystemClock.uptimeMillis(),
    ): CombatDecision {
        val snap = stateProvider.capture(nowMs)
            ?: return CombatDecision.Idle("等待游戏状态同步").also { publishState(lastIdle = it.reason) }
        val decision = strategy.decide(snap, runtime, isContinuous)
        when (decision) {
            is CombatDecision.Execute -> {
                executor.execute(decision.action, snap)
                publishState(lastRule = decision.ruleName, lastIdle = "")
            }
            is CombatDecision.Idle -> {
                publishState(lastIdle = decision.reason)
            }
        }
        return decision
    }

    private fun publishState(lastRule: String? = null, lastIdle: String? = null) {
        val cur = _uiState.value
        _uiState.value = cur.copy(
            activeProfileId = activeProfile.id,
            activeProfileName = activeProfile.name,
            continuousEnabled = continuous.get(),
            autoEngageEnabled = autoEngageActive.get(),
            autoEngagePhase = autoEngageEngine.phase,
            autoEngageStatus = autoEngageEngine.statusText,
            engageDistanceYards = activeProfile.autoEngage.engageDistanceYards,
            postKillBehavior = activeProfile.autoEngage.postKillBehavior,
            safetyPaused = isSafetyBlocked(),
            safetyPauseReason = safetyReason(),
            lastRuleName = lastRule ?: cur.lastRuleName,
            lastIdleReason = lastIdle ?: cur.lastIdleReason,
        )
    }
}
