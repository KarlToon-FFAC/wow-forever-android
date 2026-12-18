package app.gamenative.combat

import com.winlator.inputcontrols.Binding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoEngageEngineTest {

    private class FakeMovementExecutor : AutoEngageMovementExecutor {
        var movingForward = false
        var currentTurn = TurnDirection.NONE
        var jumpCount = 0
        var stopAllCount = 0

        override fun setMoveForward(moving: Boolean) {
            movingForward = moving
        }

        override fun setTurn(direction: TurnDirection) {
            currentTurn = direction
        }

        override fun tapJump() {
            jumpCount++
        }

        override fun stopAll() {
            movingForward = false
            currentTurn = TurnDirection.NONE
            stopAllCount++
        }
    }

    private class RecordingActionExecutor : CombatActionExecutor {
        val actions = ArrayList<CombatAction>()
        override fun execute(action: CombatAction, snapshot: CombatStateSnapshot): Boolean {
            actions.add(action)
            return true
        }
    }

    private fun slot(slotId: Int, outOfRange: Boolean = false, onCd: Boolean = false) = ActionSlotState(
        slotId = slotId,
        keyToken = 10 + slotId,
        onCooldown = onCd,
        cooldownSeconds = if (onCd) 3f else 0f,
        outOfResource = false,
        outOfRange = outOfRange,
        active = false,
        itemCount = 0,
    )

    private fun meleeProfile(
        postKill: PostKillBehavior = PostKillBehavior.STOP_AFTER_KILL,
        engageYards: Int = 5,
        obstacleAvoidance: Boolean = true,
        maxApproachMs: Long = 15_000L,
    ) = CombatProfile(
        id = "p_melee",
        name = "近战测试",
        globalMinIntervalMs = 50L,
        rules = listOf(
            CombatRule(
                id = "r1",
                name = "英勇打击",
                action = CombatActionSpec.ActionBarSlot(1, requireInRange = true),
            ),
        ),
        autoEngage = AutoEngageConfig(
            engageDistanceYards = engageYards,
            postKillBehavior = postKill,
            preferAttackingPlayer = true,
            obstacleAvoidanceEnabled = obstacleAvoidance,
            maxApproachMs = maxApproachMs,
        ),
    )

    private fun newEngine(
        movement: FakeMovementExecutor = FakeMovementExecutor(),
        actions: RecordingActionExecutor = RecordingActionExecutor(),
    ): Triple<AutoEngageEngine, FakeMovementExecutor, RecordingActionExecutor> {
        val runtime = CombatRuntimeState()
        val engine = AutoEngageEngine(
            movement = movement,
            actionExecutor = actions,
            combatStepper = { snap, profile ->
                val decision = RuleBasedCombatStrategy(profile).decide(snap, runtime, isContinuous = true)
                if (decision is CombatDecision.Execute) actions.execute(decision.action, snap)
                decision
            },
        )
        return Triple(engine, movement, actions)
    }

    @Test
    fun fullLifecycleStopAfterKill() {
        val (engine, move, actions) = newEngine()
        val profile = meleeProfile(postKill = PostKillBehavior.STOP_AFTER_KILL)

        engine.start(nowMs = 1000L)
        assertEquals(AutoEngagePhase.ACQUIRING_TARGET, engine.phase)

        // 1. No target yet -> triggers target acquisition
        val noTarget = CombatStateSnapshot(
            timestampMs = 1000L,
            nearbyEnemyCount = 2,
            nearestEnemyIndex = 1,
            cycleTargetKeyToken = 99,
        )
        assertEquals(AutoEngagePhase.ACQUIRING_TARGET, engine.step(noTarget, profile, 1000L))
        assertTrue(actions.actions.last() is CombatAction.TargetEnemy)
        assertFalse(move.movingForward)

        // 2. Target acquired at tier 3 (<=30yd), nameplate to the left (0.25) -> approaches & steers left
        val farLeft = CombatStateSnapshot(
            timestampMs = 1100L,
            hasTarget = true,
            targetCanAttack = true,
            targetDistanceTier = 3,
            targetMarkerNormX = 0.25f,
            targetMarkerNormY = 0.40f,
            slots = mapOf(1 to slot(1, outOfRange = true)),
        )
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(farLeft, profile, 1100L))
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(farLeft, profile, 1150L))
        assertTrue(move.movingForward)
        assertEquals(TurnDirection.LEFT, move.currentTurn)

        // 3. Nameplate centered (0.52) -> runs straight
        val centered = farLeft.copy(timestampMs = 1250L, targetDistanceTier = 2, targetMarkerNormX = 0.52f)
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(centered, profile, 1250L))
        assertTrue(move.movingForward)
        assertEquals(TurnDirection.NONE, move.currentTurn)

        // 4. Enters melee range (tier 1 + slot 1 in range) -> stops movement & fires combat skill!
        val inRange = centered.copy(
            timestampMs = 1400L,
            inCombat = true,
            targetDistanceTier = 1,
            slots = mapOf(1 to slot(1, outOfRange = false)),
        )
        assertEquals(AutoEngagePhase.ENGAGING, engine.step(inRange, profile, 1400L))
        assertFalse(move.movingForward)
        assertEquals(TurnDirection.NONE, move.currentTurn)
        assertTrue(actions.actions.any { it is CombatAction.PressActionSlot && it.slotId == 1 })

        // 5. Target dies -> STOP_AFTER_KILL stops cleanly
        val deadTarget = inRange.copy(timestampMs = 1600L, targetDead = true)
        assertEquals(AutoEngagePhase.IDLE, engine.step(deadTarget, profile, 1600L))
        assertFalse(engine.isActive)
        assertFalse(move.movingForward)
        assertEquals(TurnDirection.NONE, move.currentTurn)
    }

    @Test
    fun continueNextEnemyChainsAfterKill() {
        val (engine, move, actions) = newEngine()
        val profile = meleeProfile(postKill = PostKillBehavior.CONTINUE_NEXT_ENEMY)

        engine.start(nowMs = 1000L)
        val inRange = CombatStateSnapshot(
            timestampMs = 1050L,
            hasTarget = true,
            targetCanAttack = true,
            targetDistanceTier = 1,
            slots = mapOf(1 to slot(1, outOfRange = false)),
        )
        assertEquals(AutoEngagePhase.ENGAGING, engine.step(inRange, profile, 1050L))

        // Target 1 dies -> returns to ACQUIRING_TARGET and targets next enemy
        val dead = inRange.copy(timestampMs = 1300L, targetDead = true, nearbyEnemyCount = 1, nearestEnemyIndex = 2)
        assertEquals(AutoEngagePhase.ACQUIRING_TARGET, engine.step(dead, profile, 1300L))
        assertTrue(engine.isActive)
        assertFalse(move.movingForward)
        assertTrue(actions.actions.last() is CombatAction.TargetEnemy)

        // Target 2 acquired out of range -> approaches again
        val target2Far = CombatStateSnapshot(
            timestampMs = 1400L,
            hasTarget = true,
            targetCanAttack = true,
            targetDistanceTier = 3,
            targetMarkerNormX = 0.78f,
            slots = mapOf(1 to slot(1, outOfRange = true)),
        )
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(target2Far, profile, 1400L))
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(target2Far, profile, 1450L))
        assertTrue(move.movingForward)
        assertEquals(TurnDirection.RIGHT, move.currentTurn)
    }

    @Test
    fun midFightReapproachWithDebounceWhenTargetMovesOutOfRange() {
        val (engine, move, _) = newEngine()
        val profile = meleeProfile()

        engine.start(1000L)
        val inRange = CombatStateSnapshot(
            timestampMs = 1000L,
            hasTarget = true,
            targetCanAttack = true,
            targetDistanceTier = 1,
            targetMarkerNormX = 0.50f,
            slots = mapOf(1 to slot(1, outOfRange = false)),
        )
        assertEquals(AutoEngagePhase.ENGAGING, engine.step(inRange, profile, 1000L))

        // Single out-of-range frame at 1100ms stays in ENGAGING (debounce)
        val outOfRange = inRange.copy(
            timestampMs = 1100L,
            targetDistanceTier = 2,
            slots = mapOf(1 to slot(1, outOfRange = true)),
        )
        assertEquals(AutoEngagePhase.ENGAGING, engine.step(outOfRange, profile, 1100L))
        assertFalse(move.movingForward)

        // Sustained out-of-range past REAPPROACH_DEBOUNCE_MS -> re-approaches
        val stillOut = outOfRange.copy(timestampMs = 1450L)
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(stillOut, profile, 1450L))
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(stillOut, profile, 1500L))
        assertTrue(move.movingForward)

        // Back in range -> stops and resumes ENGAGING
        val backInRange = inRange.copy(timestampMs = 1700L)
        assertEquals(AutoEngagePhase.ENGAGING, engine.step(backInRange, profile, 1700L))
        assertFalse(move.movingForward)
    }

    @Test
    fun offscreenTargetTurnsInPlaceWithoutRunningBlindly() {
        val (engine, move, _) = newEngine()
        val profile = meleeProfile()

        engine.start(1000L)
        val offscreen = CombatStateSnapshot(
            timestampMs = 1050L,
            hasTarget = true,
            targetCanAttack = true,
            targetDistanceTier = 3,
            targetMarkerNormX = null,
            slots = mapOf(1 to slot(1, outOfRange = true)),
        )
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(offscreen, profile, 1050L))
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(offscreen, profile, 1100L))
        assertFalse(move.movingForward)
        assertTrue(move.currentTurn != TurnDirection.NONE)
    }

    @Test
    fun obstacleAvoidanceTriggersJumpThenLateralDetourOnStall() {
        val (engine, move, _) = newEngine()
        val profile = meleeProfile(obstacleAvoidance = true)

        engine.start(1000L)
        val stuckSnap = CombatStateSnapshot(
            timestampMs = 1000L,
            hasTarget = true,
            targetCanAttack = true,
            targetDistanceTier = 3,
            targetMarkerNormX = 0.50f,
            targetMarkerNormY = 0.45f,
            slots = mapOf(1 to slot(1, outOfRange = true)),
        )
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(stuckSnap, profile, 1000L))
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(stuckSnap, profile, 1100L))
        assertEquals(0, move.jumpCount)

        // Stall past STUCK_PROBE_MS (1800ms) -> Stage 1 jump!
        assertEquals(AutoEngagePhase.AVOIDING_OBSTACLE, engine.step(stuckSnap, profile, 2900L))
        assertEquals(1, move.jumpCount)
        assertTrue(move.movingForward)

        // Stage 1 finishes after STAGE1_JUMP_MS (650ms) -> back to APPROACHING
        assertEquals(AutoEngagePhase.APPROACHING, engine.step(stuckSnap, profile, 3600L))

        // Stall again past STUCK_PROBE_MS -> Stage 2 lateral detour (turns away + runs + jumps)
        assertEquals(AutoEngagePhase.AVOIDING_OBSTACLE, engine.step(stuckSnap, profile, 5500L))
        assertEquals(AutoEngagePhase.AVOIDING_OBSTACLE, engine.step(stuckSnap, profile, 5600L))
        assertTrue(move.currentTurn != TurnDirection.NONE)
        assertEquals(AutoEngagePhase.AVOIDING_OBSTACLE, engine.step(stuckSnap, profile, 6000L))
        assertEquals(TurnDirection.NONE, move.currentTurn)
        assertEquals(2, move.jumpCount)
    }

    @Test
    fun playerDeathAndManualStopReleaseAllMovementAndTurnCleanly() {
        val (engine, move, _) = newEngine()
        val profile = meleeProfile()

        engine.start(1000L)
        val approaching = CombatStateSnapshot(
            timestampMs = 1050L,
            hasTarget = true,
            targetCanAttack = true,
            targetDistanceTier = 3,
            targetMarkerNormX = 0.20f,
            slots = mapOf(1 to slot(1, outOfRange = true)),
        )
        engine.step(approaching, profile, 1050L)
        engine.step(approaching, profile, 1100L)
        assertTrue(move.movingForward)
        assertEquals(TurnDirection.LEFT, move.currentTurn)

        // Player dies -> stops immediately and releases movement/turn
        val deadPlayer = approaching.copy(timestampMs = 1200L, playerDead = true)
        assertEquals(AutoEngagePhase.IDLE, engine.step(deadPlayer, profile, 1200L))
        assertFalse(move.movingForward)
        assertEquals(TurnDirection.NONE, move.currentTurn)

        // Manual stop while moving -> stops immediately
        engine.start(2000L)
        engine.step(approaching.copy(timestampMs = 2050L), profile, 2050L)
        engine.step(approaching.copy(timestampMs = 2100L), profile, 2100L)
        assertTrue(move.movingForward)
        engine.stop("检测到手动移动")
        assertEquals(AutoEngagePhase.IDLE, engine.phase)
        assertFalse(move.movingForward)
        assertEquals(TurnDirection.NONE, move.currentTurn)
    }

    @Test
    fun meleeVsRangedEngageDistanceThresholds() {
        val melee = meleeProfile(engageYards = 5)
        val ranged = meleeProfile(engageYards = 28)

        // Tier 3 (<=30yd), slot 1 in range: Ranged (28yd) IS in range, Melee (5yd) is NOT
        val at25yd = CombatStateSnapshot(
            timestampMs = 1000L,
            hasTarget = true,
            targetCanAttack = true,
            targetDistanceTier = 3,
            slots = mapOf(1 to slot(1, outOfRange = false)),
        )
        assertFalse(AutoEngageRangeEvaluator.isInEngageRange(at25yd, melee))
        assertTrue(AutoEngageRangeEvaluator.isInEngageRange(at25yd, ranged))

        // Tier 4 (<=40yd): neither 5yd nor 28yd is in range
        val at35yd = at25yd.copy(targetDistanceTier = 4)
        assertFalse(AutoEngageRangeEvaluator.isInEngageRange(at35yd, melee))
        assertFalse(AutoEngageRangeEvaluator.isInEngageRange(at35yd, ranged))

        // Tier 1 (<=10yd) but melee slot still reports outOfRange (e.g. 8yd away): melee NOT in range yet
        val at8yd = at25yd.copy(targetDistanceTier = 1, slots = mapOf(1 to slot(1, outOfRange = true)))
        assertFalse(AutoEngageRangeEvaluator.isInEngageRange(at8yd, melee))

        // Tier 1 and melee slot in range (<=5yd): melee IS in range
        val at4yd = at25yd.copy(targetDistanceTier = 1, slots = mapOf(1 to slot(1, outOfRange = false)))
        assertTrue(AutoEngageRangeEvaluator.isInEngageRange(at4yd, melee))
    }

    @Test
    fun bindingAndManualMovementDetectionWorkCleanly() {
        assertTrue(Binding.COMBAT_AUTO_ENGAGE_TOGGLE.isCombatAssist)
        assertEquals("自动打怪", Binding.COMBAT_AUTO_ENGAGE_TOGGLE.shortLabel())
        assertTrue(CombatAssistController.isManualMovementBinding(Binding.KEY_W))
        assertTrue(CombatAssistController.isManualMovementBinding(Binding.KEY_A))
        assertTrue(CombatAssistController.isManualMovementBinding(Binding.GAMEPAD_LEFT_THUMB_UP))
        assertFalse(CombatAssistController.isManualMovementBinding(Binding.KEY_1))
        assertFalse(CombatAssistController.isManualMovementBinding(Binding.COMBAT_AUTO_ENGAGE_TOGGLE))
    }
}
