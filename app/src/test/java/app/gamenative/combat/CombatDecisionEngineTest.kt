package app.gamenative.combat

import app.gamenative.actionbar.AuraKind
import app.gamenative.actionbar.CombatWire
import app.gamenative.actionbar.PowerType
import app.gamenative.actionbar.WireAura
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CombatDecisionEngineTest {

    private fun readySlot(id: Int, onCd: Boolean = false, outOfRange: Boolean = false, outOfRes: Boolean = false) =
        id to ActionSlotState(
            slotId = id,
            keyToken = id,
            onCooldown = onCd,
            cooldownSeconds = if (onCd) 5f else 0f,
            outOfResource = outOfRes,
            outOfRange = outOfRange,
            active = false,
            itemCount = 0,
        )

    private fun baseSnap(
        ts: Long = 1000L,
        inCombat: Boolean = true,
        playerHp: Int = 100,
        powerType: PowerType = PowerType.MANA,
        powerPct: Int = 100,
        secondary: Int = 0,
        hasTarget: Boolean = true,
        targetCanAttack: Boolean = true,
        targetDead: Boolean = false,
        targetHp: Int = 100,
        casting: Boolean = false,
        enemies: Int = 1,
        nearestEnemy: Int? = 1,
        attackerEnemy: Int? = null,
        targetEnemy: Int? = 1,
        buffs: List<WireAura> = emptyList(),
        debuffs: List<WireAura> = emptyList(),
        targetDebuffs: List<WireAura> = emptyList(),
        aurasSecret: Boolean = false,
        slots: Map<Int, ActionSlotState> = mapOf(
            readySlot(1), readySlot(2), readySlot(3), readySlot(4), readySlot(5),
        ),
    ) = CombatStateSnapshot(
        timestampMs = ts,
        inCombat = inCombat,
        playerCasting = casting,
        playerHpPercent = playerHp,
        playerPowerType = powerType,
        playerPowerPercent = powerPct,
        secondaryPower = secondary,
        hasTarget = hasTarget,
        targetCanAttack = targetCanAttack,
        targetDead = targetDead,
        targetHpPercent = targetHp,
        playerBuffs = buffs,
        playerDebuffs = debuffs,
        targetDebuffs = targetDebuffs,
        aurasSecret = aurasSecret,
        nearbyEnemyCount = enemies,
        attackingPlayerCount = if (attackerEnemy != null) 1 else 0,
        nearestEnemyIndex = nearestEnemy,
        attackingPlayerEnemyIndex = attackerEnemy,
        targetEnemyIndex = targetEnemy,
        cycleTargetKeyToken = 99,
        slots = slots,
    )

    @Test
    fun priorityEmergencyHealPreemptsAoeAndSequence() {
        val profile = CombatProfileTemplates.generalStarter()
        val strategy = RuleBasedCombatStrategy(profile)
        val rt = CombatRuntimeState()

        // Low HP (30%) with 4 enemies -> emergency heal (slot 5) must fire first!
        val d1 = strategy.decide(baseSnap(ts = 1000, playerHp = 30, enemies = 4), rt)
        assertTrue(d1 is CombatDecision.Execute)
        assertEquals(CombatAction.PressActionSlot(5), (d1 as CombatDecision.Execute).action)
        assertEquals("r_heal", d1.ruleId)

        // Next tick (1300ms): heal rule is within its 1500ms minInterval -> AOE (slot 4) fires!
        val d2 = strategy.decide(baseSnap(ts = 1300, playerHp = 30, enemies = 4), rt)
        assertEquals(CombatAction.PressActionSlot(4), (d2 as CombatDecision.Execute).action)
        assertEquals("r_aoe", d2.ruleId)

        // Single target (enemies = 1), HP recovered -> Sequence steps 1 -> 2 -> 3!
        val d3 = strategy.decide(baseSnap(ts = 1600, playerHp = 90, enemies = 1), rt)
        assertEquals(CombatAction.PressActionSlot(1), (d3 as CombatDecision.Execute).action)
        assertEquals(0, d3.sequenceStepIndex)

        val d4 = strategy.decide(baseSnap(ts = 1900, playerHp = 90, enemies = 1), rt)
        assertEquals(CombatAction.PressActionSlot(2), (d4 as CombatDecision.Execute).action)
        assertEquals(1, d4.sequenceStepIndex)

        val d5 = strategy.decide(baseSnap(ts = 2200, playerHp = 90, enemies = 1), rt)
        assertEquals(CombatAction.PressActionSlot(3), (d5 as CombatDecision.Execute).action)
        assertEquals(2, d5.sequenceStepIndex)
    }

    @Test
    fun sequenceSkipsNotReadySlotAndResetsOnCombatEnd() {
        val profile = CombatProfile(
            id = "seq_test",
            name = "Seq",
            globalMinIntervalMs = 100L,
            rules = listOf(
                CombatRule(
                    id = "seq",
                    name = "Sequence",
                    mode = RuleExecutionMode.SEQUENCE,
                    conditions = listOf(CombatCondition.InCombat(true)),
                    sequence = SequenceConfig(
                        steps = listOf(
                            CombatActionSpec.ActionBarSlot(1),
                            CombatActionSpec.ActionBarSlot(2),
                            CombatActionSpec.ActionBarSlot(3),
                        ),
                        resetOnCombatEnd = true,
                        skipIfNotReady = true,
                        loop = true,
                    ),
                ),
            ),
        )
        val strategy = RuleBasedCombatStrategy(profile)
        val rt = CombatRuntimeState()

        // Step 0 (slot 1) executes
        val d1 = strategy.decide(baseSnap(ts = 1000), rt) as CombatDecision.Execute
        assertEquals(CombatAction.PressActionSlot(1), d1.action)

        // Step 1 (slot 2) is on CD -> skips to step 2 (slot 3)!
        val slotsWithCd = mapOf(readySlot(1), readySlot(2, onCd = true), readySlot(3))
        val d2 = strategy.decide(baseSnap(ts = 1200, slots = slotsWithCd), rt) as CombatDecision.Execute
        assertEquals(CombatAction.PressActionSlot(3), d2.action)
        assertEquals(2, d2.sequenceStepIndex)

        // Next tick (slot 1 executes -> cursor at step 1), then leave combat -> resets cursor from 1 back to 0!
        val d2b = strategy.decide(baseSnap(ts = 1350, inCombat = true), rt) as CombatDecision.Execute
        assertEquals(0, d2b.sequenceStepIndex)
        val idle = strategy.decide(baseSnap(ts = 1500, inCombat = false), rt)
        assertTrue(idle is CombatDecision.Idle)
        val d3 = strategy.decide(baseSnap(ts = 1650, inCombat = true), rt) as CombatDecision.Execute
        assertEquals(CombatAction.PressActionSlot(1), d3.action)
        assertEquals(0, d3.sequenceStepIndex)
    }

    @Test
    fun evaluatesBuffDebuffAndResourceAndRangeConditions() {
        val dotHash = CombatWire.nameHash12("腐蚀术")
        val profile = CombatProfile(
            id = "aura_res",
            name = "Aura & Resource",
            globalMinIntervalMs = 100L,
            rules = listOf(
                CombatRule(
                    id = "reapply_dot",
                    name = "补腐蚀术",
                    conditions = listOf(
                        CombatCondition.Aura(
                            scope = AuraScope.TARGET_DEBUFF,
                            matchType = AuraMatchType.NAME,
                            auraName = "腐蚀术",
                            present = false,
                            maxRemainingSec = 3, // refresh when missing or <= 3s
                        ),
                    ),
                    action = CombatActionSpec.ActionBarSlot(2),
                ),
                CombatRule(
                    id = "finisher",
                    name = "5星终结技",
                    conditions = listOf(
                        CombatCondition.SecondaryResource(CompareOp.GTE, 5),
                        CombatCondition.PlayerResource(CompareOp.GTE, 35, PowerType.ENERGY),
                    ),
                    action = CombatActionSpec.ActionBarSlot(3),
                ),
                CombatRule(
                    id = "filler",
                    name = "常规填充",
                    action = CombatActionSpec.ActionBarSlot(1),
                ),
            ),
        )
        val strategy = RuleBasedCombatStrategy(profile)
        val rt = CombatRuntimeState()

        // Missing target debuff -> casts slot 2
        val d1 = strategy.decide(baseSnap(ts = 1000, powerType = PowerType.ENERGY, powerPct = 80), rt) as CombatDecision.Execute
        assertEquals("reapply_dot", d1.ruleId)

        // Debuff present with 10s remaining, 5 combo points & 40% energy -> casts finisher (slot 3)
        val dotFresh = WireAura(AuraKind.TARGET_DEBUFF, spellId = 172, nameHash = dotHash, stacks = 1, remainingSeconds = 10)
        val d2 = strategy.decide(
            baseSnap(ts = 1200, powerType = PowerType.ENERGY, powerPct = 40, secondary = 5, targetDebuffs = listOf(dotFresh)),
            rt,
        ) as CombatDecision.Execute
        assertEquals("finisher", d2.ruleId)

        // Debuff present with only 2s remaining -> refresh window triggers reapply_dot!
        val dotExpiring = WireAura(AuraKind.TARGET_DEBUFF, spellId = 172, nameHash = dotHash, stacks = 1, remainingSeconds = 2)
        val d3 = strategy.decide(
            baseSnap(ts = 1400, powerType = PowerType.ENERGY, powerPct = 40, secondary = 5, targetDebuffs = listOf(dotExpiring)),
            rt,
        ) as CombatDecision.Execute
        assertEquals("reapply_dot", d3.ruleId)

        // Slot 1 out of range -> skipped, returns Idle
        val outOfRangeSlots = mapOf(readySlot(1, outOfRange = true), readySlot(2), readySlot(3))
        val d4 = strategy.decide(
            baseSnap(ts = 1600, powerType = PowerType.ENERGY, powerPct = 10, secondary = 0, targetDebuffs = listOf(dotFresh), slots = outOfRangeSlots),
            rt,
        )
        assertTrue(d4 is CombatDecision.Idle)
    }

    @Test
    fun autoTargetsAttackerFirstAndRespectsGlobalIntervalAndCastingPause() {
        val profile = CombatProfile(
            id = "auto_t",
            name = "AutoTarget",
            globalMinIntervalMs = 200L,
            autoTargetMode = AutoTargetMode.ATTACKING_PLAYER_FIRST,
            pauseWhileCasting = true,
            rules = listOf(
                CombatRule(
                    id = "atk",
                    name = "Attack",
                    conditions = listOf(CombatCondition.HasTarget(true, true)),
                    action = CombatActionSpec.ActionBarSlot(1),
                ),
            ),
        )
        val strategy = RuleBasedCombatStrategy(profile)
        val rt = CombatRuntimeState()

        // No target, enemy 3 is attacking player while enemy 1 is nearest -> picks attacker 3!
        val d1 = strategy.decide(
            baseSnap(ts = 1000, hasTarget = false, targetCanAttack = false, enemies = 3, nearestEnemy = 1, attackerEnemy = 3),
            rt,
        ) as CombatDecision.Execute
        assertEquals(CombatAction.TargetEnemy(AutoTargetMode.ATTACKING_PLAYER_FIRST, 3), d1.action)

        // Within globalMinIntervalMs (1100ms - 1000ms = 100ms < 200ms) -> Idle
        val d2 = strategy.decide(baseSnap(ts = 1100), rt)
        assertTrue(d2 is CombatDecision.Idle)

        // Casting -> Idle
        val d3 = strategy.decide(baseSnap(ts = 1300, casting = true), rt)
        assertTrue(d3 is CombatDecision.Idle)

        // Done casting, past interval -> executes slot 1
        val d4 = strategy.decide(baseSnap(ts = 1350, casting = false), rt) as CombatDecision.Execute
        assertEquals(CombatAction.PressActionSlot(1), d4.action)
    }
}
