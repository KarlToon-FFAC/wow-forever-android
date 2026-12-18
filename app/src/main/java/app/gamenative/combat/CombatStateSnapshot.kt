package app.gamenative.combat

import android.os.SystemClock
import app.gamenative.actionbar.ActionBarSync
import app.gamenative.actionbar.AuraKind
import app.gamenative.actionbar.CombatSync
import app.gamenative.actionbar.EnemySlot
import app.gamenative.actionbar.EnemySync
import app.gamenative.actionbar.EnemyThreat
import app.gamenative.actionbar.PartySync
import app.gamenative.actionbar.PowerType
import app.gamenative.actionbar.WireAura

/** Live state of one WoW action bar slot (1..106) from the pixel relay. */
data class ActionSlotState(
    val slotId: Int,
    val keyToken: Int,
    val onCooldown: Boolean,
    val cooldownSeconds: Float,
    val outOfResource: Boolean,
    val outOfRange: Boolean,
    val active: Boolean,
    val itemCount: Int,
) {
    fun isReady(requireInRange: Boolean = true, requireResource: Boolean = true): Boolean {
        if (keyToken <= 0) return false
        if (onCooldown) return false
        if (requireResource && outOfResource) return false
        if (requireInRange && outOfRange) return false
        return true
    }
}

/** Unified, immutable snapshot of all combat-relevant real-time signals. */
data class CombatStateSnapshot(
    val timestampMs: Long,
    val characterName: String = "",
    val characterRealm: String = "",
    val characterPlayerId: String = "",
    val inCombat: Boolean = false,
    val playerDead: Boolean = false,
    val playerCasting: Boolean = false,
    /** 0..100 or -1 when unknown. */
    val playerHpPercent: Int = -1,
    val playerPowerType: PowerType = PowerType.MANA,
    /** 0..100 or -1 when unknown. */
    val playerPowerPercent: Int = -1,
    val secondaryPower: Int = 0,
    val secondaryPowerMax: Int = 0,
    val hasTarget: Boolean = false,
    val targetCanAttack: Boolean = false,
    val targetDead: Boolean = false,
    /** 0..100 or -1 when unknown / no target. */
    val targetHpPercent: Int = -1,
    val playerBuffs: List<WireAura> = emptyList(),
    val playerDebuffs: List<WireAura> = emptyList(),
    val targetDebuffs: List<WireAura> = emptyList(),
    val aurasSecret: Boolean = false,
    /** Visible live non-friendly enemies from EnemyMonitor. */
    val nearbyEnemyCount: Int = 0,
    /** Visible enemies currently targeting / attacking the player. */
    val attackingPlayerCount: Int = 0,
    /** EnemyMonitor radial index (1..12) of the nearest live enemy, if any. */
    val nearestEnemyIndex: Int? = null,
    /** EnemyMonitor radial index (1..12) of the highest-priority enemy attacking the player, if any. */
    val attackingPlayerEnemyIndex: Int? = null,
    /** EnemyMonitor radial index (1..12) of the current target, if numbered. */
    val targetEnemyIndex: Int? = null,
    /** Key token for the player's "target nearest enemy" (Tab) binding, 0 if unknown. */
    val cycleTargetKeyToken: Int = 0,
    /** Coarse distance tier (0=unknown, 1=<=10yd, 2=<=20yd, 3=<=30yd, 4=<=40yd, 5=>40yd) of current target. */
    val targetDistanceTier: Int = 0,
    /** Coarse distance tier of the nearest visible enemy (0=unknown, 1..5). */
    val nearestEnemyDistanceTier: Int = 0,
    /** Normalized screen X (0..1, 0.5=center) of current target's nameplate marker, or null if not visible. */
    val targetMarkerNormX: Float? = null,
    /** Normalized screen Y (0..1) of current target's nameplate marker, or null if not visible. */
    val targetMarkerNormY: Float? = null,
    /** Live action bar slot states keyed by logical slot id (1..106). */
    val slots: Map<Int, ActionSlotState> = emptyMap(),
) {
    val hasLivingAttackableTarget: Boolean
        get() = hasTarget && !targetDead && targetCanAttack
}

/** Layer 1 (State Acquisition): captures a [CombatStateSnapshot] from the game or a test double. */
fun interface CombatStateProvider {
    fun capture(nowMs: Long): CombatStateSnapshot?
}

/**
 * Live state provider unifying [CombatSync], [ActionBarSync], [EnemySync], and [PartySync].
 * Read-only; never mutates game state.
 */
object LiveCombatStateProvider : CombatStateProvider {
    override fun capture(nowMs: Long): CombatStateSnapshot? {
        val combat = CombatSync.frame(nowMs)
        val enemies = EnemySync.frame(nowMs)
        val party = PartySync.frame(nowMs)
        val slotReadings = ActionBarSync.allReadings(nowMs)
        if (combat == null && enemies == null && slotReadings.isEmpty()) return null

        val character = ActionBarSync.character.value
        val playerParty = party?.member(1)
        val playerHp = when {
            combat != null && combat.playerHpPercent >= 0 -> combat.playerHpPercent
            playerParty != null && playerParty.healthPercent >= 0 -> playerParty.healthPercent
            else -> -1
        }

        val liveEnemies = enemies?.slots?.filter { it.exists }.orEmpty()
        val attackingPlayer = liveEnemies.filter {
            it.holder == EnemyThreat.HOLDER_PLAYER || (it.threatStatus ?: -1) >= EnemyThreat.STATUS_2
        }
        val nearestEnemy = liveEnemies.minWithOrNull(
            compareBy<EnemySlot>(
                { if (it.distanceTier == EnemySlot.DIST_UNKNOWN) Int.MAX_VALUE else it.distanceTier },
                { it.index },
            ),
        )
        val topAttacker = attackingPlayer.minWithOrNull(
            compareBy<EnemySlot>(
                { if (it.holder == EnemyThreat.HOLDER_PLAYER) 0 else 1 },
                { if (it.distanceTier == EnemySlot.DIST_UNKNOWN) Int.MAX_VALUE else it.distanceTier },
                { it.index },
            ),
        )

        val slots = HashMap<Int, ActionSlotState>(slotReadings.size)
        for ((slotId, r) in slotReadings) {
            val isStance = slotId > 96
            val outOfResource = (r.flags and 1) != 0
            val outOfRange = !isStance && (r.flags and 2) != 0
            val active = isStance && (r.flags and 4) != 0
            val onCd = if (r.usesBar) r.bar > 0.02f && (r.barMode and 4) == 0 else r.seconds > 0.15f
            slots[slotId] = ActionSlotState(
                slotId = slotId,
                keyToken = r.key,
                onCooldown = onCd,
                cooldownSeconds = r.seconds,
                outOfResource = outOfResource,
                outOfRange = outOfRange,
                active = active,
                itemCount = r.count,
            )
        }

        val inCombat = (combat?.inCombat == true) || (enemies?.inCombat == true)
        val hasTarget = (combat?.hasTarget == true) || (enemies?.hasTarget == true)
        val targetCanAttack = combat?.targetCanAttack ?: (enemies?.targetIndex?.let { it > 0 } ?: false)
        val targetIdx = enemies?.targetIndex?.takeIf { it > 0 }
        val targetSlot = targetIdx?.let { idx -> liveEnemies.firstOrNull { it.index == idx } }
        val markerPos = AutoEngageMarkerTracker.targetNormPosition(targetIdx, nowMs)

        return CombatStateSnapshot(
            timestampMs = nowMs,
            characterName = character?.name.orEmpty(),
            characterRealm = character?.realm.orEmpty(),
            characterPlayerId = character?.playerId.orEmpty(),
            inCombat = inCombat,
            playerDead = combat?.playerDead ?: (playerParty?.dead == true),
            playerCasting = combat?.playerCasting == true,
            playerHpPercent = playerHp,
            playerPowerType = combat?.powerType ?: PowerType.MANA,
            playerPowerPercent = combat?.playerPowerPercent ?: -1,
            secondaryPower = combat?.secondaryPower ?: 0,
            secondaryPowerMax = combat?.secondaryPowerMax ?: 0,
            hasTarget = hasTarget,
            targetCanAttack = targetCanAttack,
            targetDead = combat?.targetDead == true,
            targetHpPercent = combat?.targetHpPercent ?: -1,
            playerBuffs = combat?.auras?.filter { it.kind == AuraKind.PLAYER_BUFF }.orEmpty(),
            playerDebuffs = combat?.auras?.filter { it.kind == AuraKind.PLAYER_DEBUFF }.orEmpty(),
            targetDebuffs = combat?.auras?.filter { it.kind == AuraKind.TARGET_DEBUFF }.orEmpty(),
            aurasSecret = combat?.aurasSecret == true,
            nearbyEnemyCount = liveEnemies.size,
            attackingPlayerCount = attackingPlayer.size,
            nearestEnemyIndex = nearestEnemy?.index,
            attackingPlayerEnemyIndex = topAttacker?.index,
            targetEnemyIndex = targetIdx,
            cycleTargetKeyToken = enemies?.cycleKey ?: 0,
            targetDistanceTier = targetSlot?.distanceTier ?: 0,
            nearestEnemyDistanceTier = nearestEnemy?.distanceTier ?: 0,
            targetMarkerNormX = markerPos?.first,
            targetMarkerNormY = markerPos?.second,
            slots = slots,
        )
    }

    fun captureNow(): CombatStateSnapshot? = capture(SystemClock.uptimeMillis())
}
