package app.gamenative.combat

import android.os.SystemClock
import app.gamenative.actionbar.ActionBarSync
import app.gamenative.actionbar.EnemyMarker
import app.gamenative.actionbar.NavigationAutoRun
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import kotlin.math.abs

enum class AutoEngagePhase(val displayName: String) {
    IDLE("待机"),
    ACQUIRING_TARGET("寻找最近敌人"),
    APPROACHING("靠近目标中"),
    AVOIDING_OBSTACLE("绕开障碍物"),
    ENGAGING("射程内输出中"),
}

enum class TurnDirection {
    NONE,
    LEFT,
    RIGHT,
}

/**
 * Layer 3 (Movement Execution): clean abstraction over forward movement, steering, and obstacle
 * jump injection so [AutoEngageEngine] is 100% testable in pure JVM unit tests.
 */
interface AutoEngageMovementExecutor {
    fun setMoveForward(moving: Boolean)
    fun setTurn(direction: TurnDirection)
    fun tapJump()
    fun stopAll()
}

/**
 * Live XServer movement executor for Auto-Engage Combat.
 *
 * - Forward motion uses deterministic KEY_W press/release (never leaves TOGGLEAUTORUN stuck ON).
 * - Steering and obstacle-clearance jumps reuse [NavigationAutoRun]'s mouselook-safe steering,
 *   turn watchdog, and override-bound JUMP chord, while coordinating turn ownership so GPS
 *   navigation and Auto-Engage never contend for LEFT/RIGHT keys.
 *
 * WoW Forever 1.60.1 constraint note: Blizzard restricts UnitPosition(unit) for hostile units
 * ("target"/"nameplateN" always return nil), so local A* over world enemy (x, y) is not available
 * to addons. Instead, pursuit steers by live nameplate screen-space bearing ([AutoEngageMarkerTracker])
 * combined with coarse [EnemySlot.distanceTier], Blizzard spell range ([ActionSlotState.outOfRange]),
 * and staged jump + lateral detour obstacle avoidance modeled after WFP_NavigationAssist.
 */
class XServerAutoEngageMovementExecutor(
    private val xServerProvider: () -> XServer?,
) : AutoEngageMovementExecutor {
    @Volatile private var forwardHeld = false
    @Volatile private var currentTurn = TurnDirection.NONE
    @Volatile private var steeringClaimed = false

    override fun setMoveForward(moving: Boolean) {
        val srv = xServerProvider()
        if (moving) {
            if (!forwardHeld && srv != null) {
                srv.injectKeyPress(XKeycode.KEY_W, 0, false)
                forwardHeld = true
            }
        } else {
            if (forwardHeld) {
                forwardHeld = false
                srv?.injectKeyRelease(XKeycode.KEY_W)
            }
        }
    }

    override fun setTurn(direction: TurnDirection) {
        val srv = xServerProvider()
        if (direction == TurnDirection.NONE) {
            if (currentTurn != TurnDirection.NONE) {
                currentTurn = TurnDirection.NONE
                if (srv != null) NavigationAutoRun.releaseExternalTurn(srv, "auto_engage_center")
            }
            return
        }
        if (srv == null) return
        if (!steeringClaimed) {
            NavigationAutoRun.setExternalSteeringActive(true)
            steeringClaimed = true
        }
        currentTurn = direction
        NavigationAutoRun.holdExternalTurn(srv, left = direction == TurnDirection.LEFT)
    }

    override fun tapJump() {
        val srv = xServerProvider() ?: return
        NavigationAutoRun.tapExternalJump(srv)
    }

    override fun stopAll() {
        val srv = xServerProvider()
        if (forwardHeld) {
            forwardHeld = false
            srv?.injectKeyRelease(XKeycode.KEY_W)
        }
        if (currentTurn != TurnDirection.NONE) {
            currentTurn = TurnDirection.NONE
            if (srv != null) NavigationAutoRun.releaseExternalTurn(srv, "auto_engage_stop")
        }
        if (steeringClaimed) {
            steeringClaimed = false
            NavigationAutoRun.setExternalSteeringActive(false)
        }
    }
}

/**
 * Lightweight, throttled cache of enemy nameplate screen-space positions from [ActionBarSync].
 * Uses its own independent scan slot so it never interferes with click targeting or previews.
 */
object AutoEngageMarkerTracker {
    private const val SCAN_INTERVAL_MS = 75L
    private const val MARKER_STALE_MS = 450L

    private data class MarkerFrame(
        val markers: Map<Int, ActionBarSync.ScreenPoint>,
        val width: Int,
        val height: Int,
        val originX: Int,
        val originY: Int,
        val observedAtMs: Long,
    )

    @Volatile private var lastFrame: MarkerFrame? = null
    @Volatile private var lastRequestMs = 0L

    fun requestRefreshIfDue(nowMs: Long = SystemClock.uptimeMillis()) {
        if (nowMs - lastRequestMs < SCAN_INTERVAL_MS) return
        lastRequestMs = nowMs
        ActionBarSync.requestAutoEngageScan { markers, w, h, ox, oy ->
            if (w > 0 && h > 0) {
                lastFrame = MarkerFrame(markers, w, h, ox, oy, SystemClock.uptimeMillis())
            }
        }
    }

    fun targetNormPosition(targetIndex: Int?, nowMs: Long = SystemClock.uptimeMillis()): Pair<Float, Float>? {
        val frame = lastFrame ?: return null
        if (nowMs - frame.observedAtMs !in 0..MARKER_STALE_MS) return null
        val pt = (targetIndex?.let { frame.markers[it] })
            ?: frame.markers[EnemyMarker.TARGET]
            ?: (targetIndex?.let { frame.markers[EnemyMarker.badgeIndex(it)] })
            ?: return null
        val nx = ((pt.x - frame.originX).toFloat() / frame.width.toFloat()).coerceIn(0f, 1f)
        val ny = ((pt.y - frame.originY).toFloat() / frame.height.toFloat()).coerceIn(0f, 1f)
        return nx to ny
    }

    fun clear() {
        lastFrame = null
        lastRequestMs = 0L
        ActionBarSync.cancelAutoEngageScan()
    }
}

/** Pure range evaluation combining coarse [EnemySlot.distanceTier] with exact WoW spell [ActionSlotState.outOfRange]. */
object AutoEngageRangeEvaluator {
    fun desiredDistanceTier(yards: Int): Int = when {
        yards <= 10 -> 1
        yards <= 20 -> 2
        yards <= 30 -> 3
        yards <= 40 -> 4
        else -> 5
    }

    /** Picks the explicit [AutoEngageConfig.rangeCheckSlotId], or auto-detects the first attack slot in [profile]. */
    fun resolveRangeCheckSlot(snap: CombatStateSnapshot, profile: CombatProfile): ActionSlotState? {
        val explicit = profile.autoEngage.rangeCheckSlotId
        if (explicit > 0) return snap.slots[explicit]
        for (rule in profile.rules) {
            if (!rule.enabled) continue
            when (rule.mode) {
                RuleExecutionMode.SINGLE_ACTION -> {
                    val a = rule.action
                    if (a is CombatActionSpec.ActionBarSlot && a.requireInRange) {
                        val s = snap.slots[a.slotId]
                        if (s != null) return s
                    }
                }
                RuleExecutionMode.SEQUENCE -> {
                    val steps = rule.sequence?.steps.orEmpty()
                    for (step in steps) {
                        if (step is CombatActionSpec.ActionBarSlot && step.requireInRange) {
                            val s = snap.slots[step.slotId]
                            if (s != null) return s
                        }
                    }
                }
            }
        }
        return null
    }

    fun isInEngageRange(snap: CombatStateSnapshot, profile: CombatProfile): Boolean {
        if (!snap.hasLivingAttackableTarget) return false
        val yards = profile.autoEngage.engageDistanceYards.coerceIn(2, 45)
        val desiredTier = desiredDistanceTier(yards)
        val tier = snap.targetDistanceTier
        val rangeSlot = resolveRangeCheckSlot(snap, profile)

        // Melee (<= 8 yd): tier 1 is <=10 yd, so pair with exact spell range when available.
        if (yards <= 8) {
            if (rangeSlot != null) {
                val tierOk = tier == 0 || tier <= 1
                return tierOk && !rangeSlot.outOfRange
            }
            return tier == 1
        }

        // Mid / Ranged (> 8 yd): honor configured yard tier AND exact spell range when available.
        if (tier in 1..5) {
            if (tier > desiredTier) return false
            return rangeSlot == null || !rangeSlot.outOfRange
        }
        return rangeSlot != null && !rangeSlot.outOfRange
    }
}

/**
 * End-to-end state machine for One-Key Auto-Engage Combat:
 * IDLE -> ACQUIRING_TARGET -> APPROACHING (with steering & AVOIDING_OBSTACLE) -> ENGAGING ->
 * post-kill STOP_AFTER_KILL or CONTINUE_NEXT_ENEMY.
 */
class AutoEngageEngine(
    private val movement: AutoEngageMovementExecutor,
    private val actionExecutor: CombatActionExecutor,
    private val combatStepper: (CombatStateSnapshot, CombatProfile) -> CombatDecision,
) {
    var phase: AutoEngagePhase = AutoEngagePhase.IDLE
        private set

    var statusText: String = ""
        private set

    val isActive: Boolean
        get() = phase != AutoEngagePhase.IDLE

    private var engagedTargetSeenAlive = false
    private var acquireStartedMs = 0L
    private var lastAcquireAttemptMs = 0L
    private var approachStartedMs = 0L
    private var lastProgressMs = 0L
    private var bestTierSeen = Int.MAX_VALUE
    private var lastMarkerY: Float? = null
    private var outOfRangeSinceMs = 0L
    private var lastKnownSide = 1 // -1 = left, +1 = right
    private var stuckStage = 0
    private var detourStartedMs = 0L
    private var detourSide = 1
    private var detourJumpSent = false
    private var skippedTargets = 0

    fun start(nowMs: Long) {
        resetInternalState()
        phase = AutoEngagePhase.ACQUIRING_TARGET
        acquireStartedMs = nowMs
        statusText = "正在寻找最近敌人..."
    }

    fun stop(reason: String = "") {
        movement.stopAll()
        resetInternalState()
        phase = AutoEngagePhase.IDLE
        statusText = reason
    }

    fun step(snap: CombatStateSnapshot?, profile: CombatProfile, nowMs: Long): AutoEngagePhase {
        if (phase == AutoEngagePhase.IDLE) return phase
        if (snap == null) {
            statusText = "等待游戏状态同步..."
            return phase
        }
        if (snap.playerDead) {
            stop("角色已死亡，已停止自动打怪")
            return phase
        }

        val cfg = profile.autoEngage

        // Post-kill transition: we were tracking a living target and it is now dead or cleared.
        if (engagedTargetSeenAlive && !snap.hasLivingAttackableTarget) {
            movement.stopAll()
            engagedTargetSeenAlive = false
            outOfRangeSinceMs = 0L
            stuckStage = 0
            if (cfg.postKillBehavior == PostKillBehavior.STOP_AFTER_KILL) {
                stop("当前目标已击杀，已自动停止")
                return phase
            }
            phase = AutoEngagePhase.ACQUIRING_TARGET
            acquireStartedMs = nowMs
            lastAcquireAttemptMs = 0L
            statusText = "目标已击杀，寻找下一个最近敌人..."
        }

        when (phase) {
            AutoEngagePhase.IDLE -> Unit
            AutoEngagePhase.ACQUIRING_TARGET -> stepAcquiring(snap, profile, nowMs)
            AutoEngagePhase.APPROACHING -> stepApproaching(snap, profile, nowMs)
            AutoEngagePhase.AVOIDING_OBSTACLE -> stepAvoidingObstacle(snap, profile, nowMs)
            AutoEngagePhase.ENGAGING -> stepEngaging(snap, profile, nowMs)
        }
        return phase
    }

    private fun stepAcquiring(snap: CombatStateSnapshot, profile: CombatProfile, nowMs: Long) {
        val cfg = profile.autoEngage
        if (snap.hasLivingAttackableTarget) {
            engagedTargetSeenAlive = true
            skippedTargets = 0
            if (AutoEngageRangeEvaluator.isInEngageRange(snap, profile)) {
                movement.stopAll()
                phase = AutoEngagePhase.ENGAGING
                outOfRangeSinceMs = 0L
                statusText = "已在有效射程内，开始输出"
                combatStepper(snap, profile)
            } else {
                enterApproaching(snap, nowMs, "已锁定目标，正在靠近（目标距离 ${cfg.engageDistanceYards} 码）")
            }
            return
        }

        movement.stopAll()
        if (acquireStartedMs == 0L) acquireStartedMs = nowMs
        if (nowMs - acquireStartedMs >= ACQUIRE_TIMEOUT_MS) {
            stop("附近未发现可攻击敌人，已停止")
            return
        }

        if (nowMs - lastAcquireAttemptMs >= ACQUIRE_INTERVAL_MS) {
            lastAcquireAttemptMs = nowMs
            val targetMode = if (cfg.preferAttackingPlayer) {
                AutoTargetMode.ATTACKING_PLAYER_FIRST
            } else {
                AutoTargetMode.NEAREST
            }
            val preferred = if (cfg.preferAttackingPlayer) {
                snap.attackingPlayerEnemyIndex ?: snap.nearestEnemyIndex
            } else {
                snap.nearestEnemyIndex
            }
            actionExecutor.execute(CombatAction.TargetEnemy(targetMode, preferred), snap)
            statusText = "正在选择最近敌人..."
        }
    }

    private fun stepApproaching(snap: CombatStateSnapshot, profile: CombatProfile, nowMs: Long) {
        val cfg = profile.autoEngage
        if (!snap.hasLivingAttackableTarget) {
            movement.stopAll()
            phase = AutoEngagePhase.ACQUIRING_TARGET
            acquireStartedMs = nowMs
            return
        }

        if (AutoEngageRangeEvaluator.isInEngageRange(snap, profile)) {
            movement.stopAll()
            stuckStage = 0
            outOfRangeSinceMs = 0L
            phase = AutoEngagePhase.ENGAGING
            statusText = "已进入 ${cfg.engageDistanceYards} 码射程，停步输出"
            combatStepper(snap, profile)
            return
        }

        if (nowMs - approachStartedMs >= cfg.maxApproachMs) {
            movement.stopAll()
            if (cfg.postKillBehavior == PostKillBehavior.CONTINUE_NEXT_ENEMY &&
                snap.nearbyEnemyCount > 1 &&
                skippedTargets < MAX_SKIPPED_TARGETS
            ) {
                skippedTargets++
                engagedTargetSeenAlive = false
                phase = AutoEngagePhase.ACQUIRING_TARGET
                acquireStartedMs = nowMs
                lastAcquireAttemptMs = 0L
                actionExecutor.execute(CombatAction.TargetEnemy(AutoTargetMode.NEAREST, null), snap)
                statusText = "当前目标靠近超时，尝试切换下一个敌人..."
                return
            }
            stop("靠近目标超时（可能被障碍物阻挡）")
            return
        }

        // Steering toward target nameplate screen position
        val normX = snap.targetMarkerNormX
        val normY = snap.targetMarkerNormY
        val movingForward: Boolean
        if (normX != null) {
            val err = normX - 0.5f
            if (abs(err) > STEER_DEADZONE) {
                lastKnownSide = if (err < 0f) -1 else 1
                movement.setTurn(if (err < 0f) TurnDirection.LEFT else TurnDirection.RIGHT)
            } else {
                movement.setTurn(TurnDirection.NONE)
            }
            movement.setMoveForward(true)
            movingForward = true
            statusText = "正在靠近目标（约 ${cfg.engageDistanceYards} 码接敌）"
        } else {
            // Target nameplate not visible on screen: turn in place toward last known side until visible.
            movement.setMoveForward(false)
            movement.setTurn(if (lastKnownSide < 0) TurnDirection.LEFT else TurnDirection.RIGHT)
            movingForward = false
            statusText = "正在转向搜寻目标..."
        }

        // Progress tracking & staged obstacle avoidance
        val tier = snap.targetDistanceTier
        val tierImproved = tier in 1..5 && tier < bestTierSeen
        val markerMoved = normY != null && lastMarkerY != null && abs(normY - lastMarkerY!!) >= 0.045f
        if (tierImproved) {
            bestTierSeen = tier
            lastProgressMs = nowMs
            stuckStage = 0
        } else if (markerMoved) {
            lastProgressMs = nowMs
        }
        if (normY != null) lastMarkerY = normY

        if (cfg.obstacleAvoidanceEnabled && movingForward && (nowMs - lastProgressMs) >= STUCK_PROBE_MS) {
            startObstacleAvoidance(nowMs)
        }
    }

    private fun startObstacleAvoidance(nowMs: Long) {
        stuckStage = (stuckStage % 3) + 1
        detourStartedMs = nowMs
        detourJumpSent = false
        detourSide = if (stuckStage == 3) -detourSide else (if (lastKnownSide != 0) -lastKnownSide else 1)
        phase = AutoEngagePhase.AVOIDING_OBSTACLE
        statusText = when (stuckStage) {
            1 -> "检测到阻挡，尝试跳越障碍..."
            2 -> "检测到障碍物，侧向绕行中..."
            else -> "继续绕开障碍物..."
        }
        if (stuckStage == 1) {
            movement.setTurn(TurnDirection.NONE)
            movement.setMoveForward(true)
            movement.tapJump()
            detourJumpSent = true
        }
    }

    private fun stepAvoidingObstacle(snap: CombatStateSnapshot, profile: CombatProfile, nowMs: Long) {
        if (!snap.hasLivingAttackableTarget) {
            movement.stopAll()
            phase = AutoEngagePhase.ACQUIRING_TARGET
            acquireStartedMs = nowMs
            return
        }
        if (AutoEngageRangeEvaluator.isInEngageRange(snap, profile)) {
            movement.stopAll()
            stuckStage = 0
            outOfRangeSinceMs = 0L
            phase = AutoEngagePhase.ENGAGING
            statusText = "绕障后已进入射程，停步输出"
            combatStepper(snap, profile)
            return
        }

        val elapsed = nowMs - detourStartedMs
        when (stuckStage) {
            1 -> {
                movement.setTurn(TurnDirection.NONE)
                movement.setMoveForward(true)
                if (elapsed >= STAGE1_JUMP_MS) {
                    resumeApproachAfterDetour(nowMs)
                }
            }
            2 -> {
                if (elapsed < STAGE2_TURN_MS) {
                    movement.setTurn(if (detourSide < 0) TurnDirection.LEFT else TurnDirection.RIGHT)
                    movement.setMoveForward(true)
                } else if (elapsed < STAGE2_TURN_MS + STAGE2_RUN_MS) {
                    movement.setTurn(TurnDirection.NONE)
                    movement.setMoveForward(true)
                    if (!detourJumpSent) {
                        movement.tapJump()
                        detourJumpSent = true
                    }
                } else {
                    resumeApproachAfterDetour(nowMs)
                }
            }
            else -> {
                if (elapsed < STAGE3_TURN_MS) {
                    movement.setTurn(if (detourSide < 0) TurnDirection.LEFT else TurnDirection.RIGHT)
                    movement.setMoveForward(true)
                } else if (elapsed < STAGE3_TURN_MS + STAGE3_RUN_MS) {
                    movement.setTurn(TurnDirection.NONE)
                    movement.setMoveForward(true)
                    if (!detourJumpSent) {
                        movement.tapJump()
                        detourJumpSent = true
                    }
                } else {
                    resumeApproachAfterDetour(nowMs)
                }
            }
        }
    }

    private fun resumeApproachAfterDetour(nowMs: Long) {
        movement.setTurn(TurnDirection.NONE)
        lastProgressMs = nowMs
        phase = AutoEngagePhase.APPROACHING
        statusText = "绕障完成，继续靠近目标..."
    }

    private fun stepEngaging(snap: CombatStateSnapshot, profile: CombatProfile, nowMs: Long) {
        movement.setMoveForward(false)
        movement.setTurn(TurnDirection.NONE)

        if (!AutoEngageRangeEvaluator.isInEngageRange(snap, profile)) {
            if (outOfRangeSinceMs == 0L) {
                outOfRangeSinceMs = nowMs
            } else if (nowMs - outOfRangeSinceMs >= REAPPROACH_DEBOUNCE_MS) {
                enterApproaching(snap, nowMs, "目标移出射程，重新靠近中...")
                return
            }
        } else {
            outOfRangeSinceMs = 0L
        }

        val decision = combatStepper(snap, profile)
        statusText = when (decision) {
            is CombatDecision.Execute -> "射程内输出：${decision.ruleName}"
            is CombatDecision.Idle -> "射程内输出中"
        }
    }

    private fun enterApproaching(snap: CombatStateSnapshot, nowMs: Long, reason: String) {
        phase = AutoEngagePhase.APPROACHING
        approachStartedMs = nowMs
        lastProgressMs = nowMs
        bestTierSeen = if (snap.targetDistanceTier in 1..5) snap.targetDistanceTier else Int.MAX_VALUE
        lastMarkerY = snap.targetMarkerNormY
        outOfRangeSinceMs = 0L
        stuckStage = 0
        statusText = reason
    }

    private fun resetInternalState() {
        engagedTargetSeenAlive = false
        acquireStartedMs = 0L
        lastAcquireAttemptMs = 0L
        approachStartedMs = 0L
        lastProgressMs = 0L
        bestTierSeen = Int.MAX_VALUE
        lastMarkerY = null
        outOfRangeSinceMs = 0L
        stuckStage = 0
        detourStartedMs = 0L
        detourJumpSent = false
        skippedTargets = 0
    }

    companion object {
        const val STEER_DEADZONE = 0.08f
        const val ACQUIRE_INTERVAL_MS = 260L
        const val ACQUIRE_TIMEOUT_MS = 4_000L
        const val REAPPROACH_DEBOUNCE_MS = 300L
        const val STUCK_PROBE_MS = 1_800L
        const val STAGE1_JUMP_MS = 650L
        const val STAGE2_TURN_MS = 400L
        const val STAGE2_RUN_MS = 900L
        const val STAGE3_TURN_MS = 500L
        const val STAGE3_RUN_MS = 1_100L
        const val MAX_SKIPPED_TARGETS = 2
    }
}
