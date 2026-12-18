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
 * - Automatic safety pause/stop when QuickMenu, soft keyboard/chat, layout editor, or backgrounding is active
 * - Per-character profile auto-binding
 */
object CombatAssistController {
    private const val LOOP_INTERVAL_MS = 60L

    @Volatile private var xServer: XServer? = null
    @Volatile private var store: CombatProfileStore? = null
    @Volatile private var targetEnemyHandler: ((Int) -> Boolean)? = null
    @Volatile private var activeProfile: CombatProfile = CombatProfileTemplates.generalStarter()
    @Volatile private var strategy: CombatStrategy = RuleBasedCombatStrategy(activeProfile)
    private val runtime = CombatRuntimeState()

    private val continuous = AtomicBoolean(false)
    @Volatile private var quickMenuOpen = false
    @Volatile private var softKeyboardFocused = false
    @Volatile private var editModeOpen = false
    @Volatile private var appPaused = false

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val _uiState = MutableStateFlow(
        CombatAssistUiState(
            activeProfileId = activeProfile.id,
            activeProfileName = activeProfile.name,
        ),
    )
    val uiState: StateFlow<CombatAssistUiState> get() = _uiState

    private val liveExecutor = XServerCombatActionExecutor(
        xServerProvider = { xServer },
        targetEnemyByIndex = { idx -> targetEnemyHandler?.invoke(idx) == true },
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

    @JvmStatic fun initialize(context: Context) {
        if (store == null) {
            store = CombatProfileStore(context.applicationContext)
        }
        reloadActiveProfile(null)
    }

    @JvmStatic fun attachServer(server: XServer?) {
        xServer = server
        if (server == null) stopContinuous("游戏连接已断开")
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

    /** Handles [Binding.COMBAT_ASSIST_TAP] and [Binding.COMBAT_ASSIST_TOGGLE] from touch/controller/radial inputs. */
    @JvmStatic fun handle(binding: Binding, isActionDown: Boolean): Boolean {
        if (binding != Binding.COMBAT_ASSIST_TAP && binding != Binding.COMBAT_ASSIST_TOGGLE) return false
        if (!isActionDown) return true
        if (binding == Binding.COMBAT_ASSIST_TAP) {
            if (!isSafetyBlocked()) stepOnce(isContinuous = false)
        } else {
            toggleContinuous()
        }
        return true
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
        continuous.set(false)
        mainHandler.removeCallbacks(loopRunnable)
        publishState(lastIdle = reason)
    }

    @JvmStatic fun isContinuousActive(): Boolean = continuous.get()

    /** Safety gates: automatically stop/pause continuous fire when UI overlays, chat, or backgrounding occur. */
    fun setQuickMenuOpen(open: Boolean) {
        quickMenuOpen = open
        if (open) stopContinuous("已打开快捷菜单")
        else publishState()
    }

    fun setSoftKeyboardFocused(focused: Boolean) {
        softKeyboardFocused = focused
        if (focused) stopContinuous("聊天/软键盘已激活")
        else publishState()
    }

    fun setEditModeOpen(open: Boolean) {
        editModeOpen = open
        if (open) stopContinuous("布局编辑中")
        else publishState()
    }

    fun setAppPaused(paused: Boolean) {
        appPaused = paused
        if (paused) stopContinuous("应用进入后台")
        else publishState()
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
            safetyPaused = isSafetyBlocked(),
            safetyPauseReason = safetyReason(),
            lastRuleName = lastRule ?: cur.lastRuleName,
            lastIdleReason = lastIdle ?: cur.lastIdleReason,
        )
    }
}
