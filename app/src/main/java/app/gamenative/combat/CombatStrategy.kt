package app.gamenative.combat

import app.gamenative.actionbar.CombatWire
import app.gamenative.actionbar.WireAura

/** Concrete executable action emitted by the Decision Engine Layer for the Action Execution Layer. */
sealed class CombatAction {
    data class PressActionSlot(val slotId: Int) : CombatAction()
    data class PressKeyCombo(val bindingNames: List<String>) : CombatAction()
    data class TargetEnemy(val mode: AutoTargetMode, val preferredEnemyIndex: Int? = null) : CombatAction()
    /**
     * Reserved extension action for future full-auto combat (e.g. navigation, movement, loot,
     * interact, rest/drink). Executors can register handlers per [kind].
     */
    data class Extension(val kind: String, val params: Map<String, String> = emptyMap()) : CombatAction()
}

/** Result of one decision cycle. */
sealed class CombatDecision {
    data class Execute(
        val action: CombatAction,
        val ruleId: String,
        val ruleName: String,
        val sequenceStepIndex: Int? = null,
    ) : CombatDecision()

    data class Idle(val reason: String) : CombatDecision()
}

/** Mutable runtime state tracked across decision ticks (cooldowns, sequence cursors, combat/target transitions). */
class CombatRuntimeState {
    var lastGlobalActionAtMs: Long = Long.MIN_VALUE
    val lastRuleActionAtMs: MutableMap<String, Long> = HashMap()
    val sequenceStepIndex: MutableMap<String, Int> = HashMap()
    val sequenceLastStepAtMs: MutableMap<String, Long> = HashMap()
    var lastInCombat: Boolean = false
    var lastTargetEnemyIndex: Int? = null
    var lastHasTarget: Boolean = false

    fun reset() {
        lastGlobalActionAtMs = Long.MIN_VALUE
        lastRuleActionAtMs.clear()
        sequenceStepIndex.clear()
        sequenceLastStepAtMs.clear()
        lastInCombat = false
        lastTargetEnemyIndex = null
        lastHasTarget = false
    }
}

/**
 * Layer 2 (Decision Engine): decoupled strategy interface.
 * Future full-auto combat can implement a state-machine [CombatStrategy] (e.g. SEEK -> PULL ->
 * COMBAT(delegates to [RuleBasedCombatStrategy]) -> LOOT -> REST) without changing Layer 1 or Layer 3.
 */
interface CombatStrategy {
    fun decide(
        snapshot: CombatStateSnapshot,
        runtime: CombatRuntimeState,
        isContinuous: Boolean = false,
    ): CombatDecision

    fun reset(runtime: CombatRuntimeState) = runtime.reset()
}

/**
 * Priority + Sequence hybrid strategy engine.
 * Evaluates rules top-to-bottom; supports GSE-style sequences enhanced with live state checks
 * (CD, range, resource, HP, Buff/Debuff, AOE enemy count, auto-target, min trigger intervals).
 */
class RuleBasedCombatStrategy(
    private val profile: CombatProfile,
) : CombatStrategy {

    override fun decide(
        snapshot: CombatStateSnapshot,
        runtime: CombatRuntimeState,
        isContinuous: Boolean,
    ): CombatDecision {
        val now = snapshot.timestampMs
        handleTransitions(snapshot, runtime)

        if (snapshot.playerDead) return CombatDecision.Idle("玩家已死亡")
        if (isContinuous && profile.continuousOnlyInCombat && !snapshot.inCombat) {
            return CombatDecision.Idle("等待进入战斗")
        }
        if (profile.pauseWhileCasting && snapshot.playerCasting) {
            return CombatDecision.Idle("正在施法")
        }
        if (runtime.lastGlobalActionAtMs != Long.MIN_VALUE &&
            now - runtime.lastGlobalActionAtMs < profile.globalMinIntervalMs
        ) {
            return CombatDecision.Idle("全局触发间隔冷却中")
        }

        // First evaluate high-priority rules that do NOT require a living target (e.g. emergency heal/defensive)
        // before auto-targeting, or if we already have a target, evaluate all rules in strict priority order.
        val needsAutoTarget = profile.autoTargetMode != AutoTargetMode.NONE && !snapshot.hasLivingAttackableTarget

        for (rule in profile.rules) {
            if (!rule.enabled) continue
            if (needsAutoTarget && ruleRequiresTarget(rule)) {
                // Before running any target-dependent rule when no valid target exists, acquire a target!
                pickAutoTarget(snapshot, profile.autoTargetMode)?.let { targetAction ->
                    runtime.lastGlobalActionAtMs = now
                    return CombatDecision.Execute(
                        action = targetAction,
                        ruleId = "__auto_target__",
                        ruleName = "自动选敌（${profile.autoTargetMode.displayName}）",
                    )
                }
                continue
            }

            if (!checkRuleInterval(rule, now, runtime)) continue
            if (!evaluateConditions(rule.conditions, snapshot)) continue

            val decision = when (rule.mode) {
                RuleExecutionMode.SINGLE_ACTION -> evaluateSingleAction(rule, snapshot, now, runtime)
                RuleExecutionMode.SEQUENCE -> evaluateSequence(rule, snapshot, now, runtime)
            }
            if (decision != null) return decision
        }

        // Fallback: if no rule fired and we still need a target, try auto-target.
        if (needsAutoTarget) {
            pickAutoTarget(snapshot, profile.autoTargetMode)?.let { targetAction ->
                runtime.lastGlobalActionAtMs = now
                return CombatDecision.Execute(
                    action = targetAction,
                    ruleId = "__auto_target__",
                    ruleName = "自动选敌（${profile.autoTargetMode.displayName}）",
                )
            }
        }

        return CombatDecision.Idle("无满足条件的就绪规则")
    }

    private fun handleTransitions(snapshot: CombatStateSnapshot, runtime: CombatRuntimeState) {
        val combatEnded = runtime.lastInCombat && !snapshot.inCombat
        val targetChanged = (runtime.lastHasTarget && !snapshot.hasTarget) ||
            (runtime.lastTargetEnemyIndex != null && snapshot.targetEnemyIndex != null &&
                runtime.lastTargetEnemyIndex != snapshot.targetEnemyIndex)

        if (combatEnded || targetChanged) {
            for (rule in profile.rules) {
                val seq = rule.sequence ?: continue
                if ((combatEnded && seq.resetOnCombatEnd) || (targetChanged && seq.resetOnTargetChange)) {
                    runtime.sequenceStepIndex.remove(rule.id)
                    runtime.sequenceLastStepAtMs.remove(rule.id)
                }
            }
        }
        runtime.lastInCombat = snapshot.inCombat
        runtime.lastHasTarget = snapshot.hasTarget
        runtime.lastTargetEnemyIndex = snapshot.targetEnemyIndex
    }

    private fun ruleRequiresTarget(rule: CombatRule): Boolean =
        rule.conditions.any {
            (it is CombatCondition.HasTarget && it.expected) ||
                it is CombatCondition.TargetHp ||
                (it is CombatCondition.Aura && it.scope == AuraScope.TARGET_DEBUFF)
        }

    private fun checkRuleInterval(rule: CombatRule, now: Long, runtime: CombatRuntimeState): Boolean {
        if (rule.minIntervalMs <= 0L) return true
        val last = runtime.lastRuleActionAtMs[rule.id] ?: return true
        return now - last >= rule.minIntervalMs
    }

    private fun evaluateSingleAction(
        rule: CombatRule,
        snapshot: CombatStateSnapshot,
        now: Long,
        runtime: CombatRuntimeState,
    ): CombatDecision.Execute? {
        val concrete = resolveActionIfReady(rule.action, snapshot) ?: return null
        runtime.lastGlobalActionAtMs = now
        runtime.lastRuleActionAtMs[rule.id] = now
        return CombatDecision.Execute(concrete, rule.id, rule.name)
    }

    private fun evaluateSequence(
        rule: CombatRule,
        snapshot: CombatStateSnapshot,
        now: Long,
        runtime: CombatRuntimeState,
    ): CombatDecision.Execute? {
        val seq = rule.sequence ?: return null
        val steps = seq.steps
        if (steps.isEmpty()) return null

        val lastStepAt = runtime.sequenceLastStepAtMs[rule.id]
        if (seq.resetTimeoutMs > 0L && lastStepAt != null && now - lastStepAt >= seq.resetTimeoutMs) {
            runtime.sequenceStepIndex[rule.id] = 0
        }

        val startIdx = (runtime.sequenceStepIndex[rule.id] ?: 0).coerceIn(0, steps.lastIndex)
        val maxChecks = if (seq.skipIfNotReady) steps.size else 1
        for (offset in 0 until maxChecks) {
            val idx = if (seq.loop) (startIdx + offset) % steps.size else startIdx + offset
            if (idx >= steps.size) break
            val concrete = resolveActionIfReady(steps[idx], snapshot)
            if (concrete != null) {
                val nextIdx = if (seq.loop) (idx + 1) % steps.size else (idx + 1).coerceAtMost(steps.size - 1)
                runtime.sequenceStepIndex[rule.id] = nextIdx
                runtime.sequenceLastStepAtMs[rule.id] = now
                runtime.lastGlobalActionAtMs = now
                runtime.lastRuleActionAtMs[rule.id] = now
                return CombatDecision.Execute(concrete, rule.id, rule.name, sequenceStepIndex = idx)
            }
        }
        return null
    }

    private fun resolveActionIfReady(spec: CombatActionSpec, snapshot: CombatStateSnapshot): CombatAction? {
        return when (spec) {
            is CombatActionSpec.ActionBarSlot -> {
                if (spec.requireReady) {
                    val slot = snapshot.slots[spec.slotId] ?: return null
                    if (!slot.isReady(spec.requireInRange, spec.requireResource)) return null
                }
                CombatAction.PressActionSlot(spec.slotId)
            }
            is CombatActionSpec.KeyCombo -> {
                if (spec.bindingNames.isEmpty()) null else CombatAction.PressKeyCombo(spec.bindingNames)
            }
            is CombatActionSpec.TargetEnemy -> pickAutoTarget(snapshot, spec.mode)
            is CombatActionSpec.Extension -> CombatAction.Extension(spec.kind, spec.params)
        }
    }

    private fun pickAutoTarget(snapshot: CombatStateSnapshot, mode: AutoTargetMode): CombatAction.TargetEnemy? {
        if (mode == AutoTargetMode.NONE) return null
        val preferred = when (mode) {
            AutoTargetMode.ATTACKING_PLAYER_FIRST ->
                snapshot.attackingPlayerEnemyIndex ?: snapshot.nearestEnemyIndex
            AutoTargetMode.NEAREST -> snapshot.nearestEnemyIndex
            AutoTargetMode.NONE -> null
        }
        if (preferred == null && snapshot.cycleTargetKeyToken <= 0 && snapshot.nearbyEnemyCount <= 0) {
            // Still allow Tab fallback if cycle key is known, otherwise nothing to target.
            return null
        }
        return CombatAction.TargetEnemy(mode, preferred)
    }

    internal fun evaluateConditions(conditions: List<CombatCondition>, snapshot: CombatStateSnapshot): Boolean {
        for (c in conditions) {
            if (!evaluateCondition(c, snapshot)) return false
        }
        return true
    }

    private fun evaluateCondition(c: CombatCondition, s: CombatStateSnapshot): Boolean = when (c) {
        is CombatCondition.PlayerHp ->
            s.playerHpPercent >= 0 && c.op.matches(s.playerHpPercent, c.percent)
        is CombatCondition.TargetHp ->
            s.hasTarget && !s.targetDead && s.targetHpPercent >= 0 && c.op.matches(s.targetHpPercent, c.percent)
        is CombatCondition.PlayerResource ->
            s.playerPowerPercent >= 0 &&
                (c.powerType == null || c.powerType == s.playerPowerType) &&
                c.op.matches(s.playerPowerPercent, c.percent)
        is CombatCondition.SecondaryResource ->
            c.op.matches(s.secondaryPower, c.value)
        is CombatCondition.Aura -> evaluateAuraCondition(c, s)
        is CombatCondition.EnemyCount ->
            c.op.matches(s.nearbyEnemyCount, c.count)
        is CombatCondition.SlotReady ->
            s.slots[c.slotId]?.isReady(c.requireInRange, c.requireResource) == true
        is CombatCondition.InCombat ->
            s.inCombat == c.expected
        is CombatCondition.HasTarget -> {
            val ok = if (c.requireAttackable) s.hasLivingAttackableTarget else (s.hasTarget && !s.targetDead)
            ok == c.expected
        }
    }

    private fun evaluateAuraCondition(c: CombatCondition.Aura, s: CombatStateSnapshot): Boolean {
        val list = when (c.scope) {
            AuraScope.PLAYER_BUFF -> s.playerBuffs
            AuraScope.PLAYER_DEBUFF -> s.playerDebuffs
            AuraScope.TARGET_DEBUFF -> s.targetDebuffs
        }
        val expectedHash = if (c.matchType == AuraMatchType.NAME) CombatWire.nameHash12(c.auraName) else 0
        val match: WireAura? = list.firstOrNull { aura ->
            when (c.matchType) {
                AuraMatchType.SPELL_ID -> c.spellId > 0 && aura.spellId == c.spellId
                AuraMatchType.NAME -> expectedHash != 0 && aura.nameHash == expectedHash
            }
        }
        if (!c.present) {
            // Require missing — if auras were hidden by combat secret protection and list is empty, be conservative
            // when aurasSecret is true to avoid endlessly re-casting a buff we can't verify.
            if (match == null) return !s.aurasSecret || list.isNotEmpty()
            // Optional refresh window: if maxRemainingSec > 0 and remaining <= maxRemainingSec, treat as "needs refresh".
            return c.maxRemainingSec > 0 && match.remainingSeconds in 0..c.maxRemainingSec
        }
        if (match == null) return false
        if (c.minStacks > 0 && match.stacks < c.minStacks) return false
        if (c.minRemainingSec > 0) {
            // Permanent (-1) always satisfies minRemainingSec; secret (-2) does not prove >= min.
            if (match.remainingSeconds == -2) return false
            if (match.remainingSeconds >= 0 && match.remainingSeconds < c.minRemainingSec) return false
        }
        if (c.maxRemainingSec > 0) {
            // Permanent (-1) or secret (-2) cannot satisfy <= maxRemainingSec.
            if (match.remainingSeconds < 0 || match.remainingSeconds > c.maxRemainingSec) return false
        }
        return true
    }
}
