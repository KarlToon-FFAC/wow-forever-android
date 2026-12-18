package app.gamenative.combat

import app.gamenative.actionbar.PowerType

enum class CompareOp(val symbol: String, val label: String) {
    GTE(">=", "大于等于"),
    LTE("<=", "小于等于"),
    GT(">", "大于"),
    LT("<", "小于"),
    EQ("==", "等于");

    fun matches(actual: Int, target: Int): Boolean = when (this) {
        GTE -> actual >= target
        LTE -> actual <= target
        GT -> actual > target
        LT -> actual < target
        EQ -> actual == target
    }
}

enum class AutoTargetMode(val displayName: String) {
    NONE("关闭"),
    NEAREST("最近敌人"),
    ATTACKING_PLAYER_FIRST("优先打自己的怪");
}

enum class RuleExecutionMode(val displayName: String) {
    SINGLE_ACTION("单动作（优先级）"),
    SEQUENCE("序列循环（GSE 增强）");
}

enum class AuraScope(val displayName: String) {
    PLAYER_BUFF("自身 Buff"),
    PLAYER_DEBUFF("自身 Debuff"),
    TARGET_DEBUFF("目标 Debuff");
}

enum class AuraMatchType(val displayName: String) {
    SPELL_ID("法术 ID"),
    NAME("名称");
}

/** Condition attached to a [CombatRule]. All conditions in a rule use AND semantics. */
sealed class CombatCondition {
    data class PlayerHp(val op: CompareOp, val percent: Int) : CombatCondition()
    data class TargetHp(val op: CompareOp, val percent: Int) : CombatCondition()
    data class PlayerResource(
        val op: CompareOp,
        val percent: Int,
        val powerType: PowerType? = null,
    ) : CombatCondition()
    data class SecondaryResource(val op: CompareOp, val value: Int) : CombatCondition()
    data class Aura(
        val scope: AuraScope,
        val matchType: AuraMatchType = AuraMatchType.NAME,
        val spellId: Int = 0,
        val auraName: String = "",
        /** True = require aura present; false = require aura missing (or remaining <= maxRemainingSec). */
        val present: Boolean = true,
        /** When [present] is true: require remaining seconds >= this (0 = ignore). Permanent auras satisfy any min. */
        val minRemainingSec: Int = 0,
        /** When [present] is true: require remaining seconds <= this (0 = ignore). Useful for refresh windows! */
        val maxRemainingSec: Int = 0,
        /** When [present] is true: require stacks >= this (0 = ignore). */
        val minStacks: Int = 0,
    ) : CombatCondition()
    data class EnemyCount(val op: CompareOp, val count: Int) : CombatCondition()
    data class SlotReady(
        val slotId: Int,
        val requireInRange: Boolean = true,
        val requireResource: Boolean = true,
    ) : CombatCondition()
    data class InCombat(val expected: Boolean = true) : CombatCondition()
    data class HasTarget(val expected: Boolean = true, val requireAttackable: Boolean = true) : CombatCondition()
}

/** Action specification stored in a [CombatRule]. */
sealed class CombatActionSpec {
    /** Press the live bound key of WoW action bar slot [slotId] (1..106). */
    data class ActionBarSlot(
        val slotId: Int,
        val requireReady: Boolean = true,
        val requireInRange: Boolean = true,
        val requireResource: Boolean = true,
    ) : CombatActionSpec()

    /** Press a direct hardware key combo by [com.winlator.inputcontrols.Binding] enum names. */
    data class KeyCombo(val bindingNames: List<String>) : CombatActionSpec()

    /** Acquire a target using [mode]. */
    data class TargetEnemy(val mode: AutoTargetMode) : CombatActionSpec()

    /**
     * Reserved extension point for future full-auto combat actions (e.g. navigate, loot, rest, interact).
     * Decoupled so rule/state-machine profiles can carry future action types cleanly.
     */
    data class Extension(val kind: String, val params: Map<String, String> = emptyMap()) : CombatActionSpec()
}

/** Sequence settings for a GSE-style (but state-aware) sequence rule. */
data class SequenceConfig(
    val steps: List<CombatActionSpec>,
    val resetOnCombatEnd: Boolean = true,
    val resetOnTargetChange: Boolean = false,
    val resetTimeoutMs: Long = 8_000L,
    /** If the current step's action bar slot is on CD / out of range / no resource, advance to the next ready step. */
    val skipIfNotReady: Boolean = true,
    val loop: Boolean = true,
)

data class CombatRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val mode: RuleExecutionMode = RuleExecutionMode.SINGLE_ACTION,
    val conditions: List<CombatCondition> = emptyList(),
    val action: CombatActionSpec = CombatActionSpec.ActionBarSlot(1),
    val sequence: SequenceConfig? = null,
    /** Per-rule minimum trigger interval in ms (0 = inherit global only). */
    val minIntervalMs: Long = 0L,
)

enum class PostKillBehavior(val displayName: String) {
    STOP_AFTER_KILL("打完当前目标自动停止"),
    CONTINUE_NEXT_ENEMY("继续接下一个最近敌人");
}

enum class EngageRangePreset(val displayName: String, val yards: Int) {
    MELEE("近战（5码）", 5),
    SHORT_RANGED("中近程（20码）", 20),
    RANGED("远程（28码）", 28);

    companion object {
        fun matching(yards: Int): EngageRangePreset? = entries.firstOrNull { it.yards == yards }
    }
}

/**
 * Settings for one-key Auto-Engage Combat mode (acquire enemy -> approach with steering/obstacle
 * avoidance -> stop at effective range -> fight -> post-kill stop or continue).
 */
data class AutoEngageConfig(
    /** Effective engage distance in yards (melee ~5, ranged ~25-30, allowed 2..45). */
    val engageDistanceYards: Int = 5,
    /** Whether to stop cleanly after current target dies or chain to the next nearest enemy. */
    val postKillBehavior: PostKillBehavior = PostKillBehavior.STOP_AFTER_KILL,
    /** Prioritize enemies currently attacking the player when acquiring a target. */
    val preferAttackingPlayer: Boolean = true,
    /** Enable staged jump + lateral detour obstacle avoidance when approach stalls. */
    val obstacleAvoidanceEnabled: Boolean = true,
    /** Optional WoW action bar slot (1..106) used for exact spell range checks; 0 = auto-detect from rules. */
    val rangeCheckSlotId: Int = 0,
    /** Max duration spent approaching a single target before aborting/switching (ms). */
    val maxApproachMs: Long = 15_000L,
)

data class CombatProfile(
    val id: String,
    val name: String,
    val description: String = "",
    /** Global minimum trigger interval between any two actions (ms). */
    val globalMinIntervalMs: Long = 180L,
    val autoTargetMode: AutoTargetMode = AutoTargetMode.ATTACKING_PLAYER_FIRST,
    val pauseWhileCasting: Boolean = true,
    /** When true, continuous fire waits until the player is in combat. Single-tap still works. */
    val continuousOnlyInCombat: Boolean = false,
    val rules: List<CombatRule> = emptyList(),
    val autoEngage: AutoEngageConfig = AutoEngageConfig(),
)

/** Starter templates so mobile users can start immediately or customize from clear examples. */
object CombatProfileTemplates {
    fun generalStarter(): CombatProfile = CombatProfile(
        id = "template_general",
        name = "通用输出示例（急救+AOE+序列）",
        description = "血量危急自保 → 3怪以上AOE → 常规技能序列循环，无目标自动选打自己的怪",
        globalMinIntervalMs = 180L,
        autoTargetMode = AutoTargetMode.ATTACKING_PLAYER_FIRST,
        pauseWhileCasting = true,
        continuousOnlyInCombat = false,
        rules = listOf(
            CombatRule(
                id = "r_heal",
                name = "低血量急救（动作条1·第5格）",
                enabled = true,
                mode = RuleExecutionMode.SINGLE_ACTION,
                conditions = listOf(
                    CombatCondition.PlayerHp(CompareOp.LTE, 35),
                ),
                action = CombatActionSpec.ActionBarSlot(5),
                minIntervalMs = 1500L,
            ),
            CombatRule(
                id = "r_aoe",
                name = "多目标 AOE（3怪及以上 · 第4格）",
                enabled = true,
                mode = RuleExecutionMode.SINGLE_ACTION,
                conditions = listOf(
                    CombatCondition.HasTarget(expected = true, requireAttackable = true),
                    CombatCondition.EnemyCount(CompareOp.GTE, 3),
                    CombatCondition.PlayerResource(CompareOp.GTE, 20),
                ),
                action = CombatActionSpec.ActionBarSlot(4),
                minIntervalMs = 300L,
            ),
            CombatRule(
                id = "r_seq",
                name = "单体主力序列（1 → 2 → 3 格）",
                enabled = true,
                mode = RuleExecutionMode.SEQUENCE,
                conditions = listOf(
                    CombatCondition.HasTarget(expected = true, requireAttackable = true),
                ),
                action = CombatActionSpec.ActionBarSlot(1),
                sequence = SequenceConfig(
                    steps = listOf(
                        CombatActionSpec.ActionBarSlot(1),
                        CombatActionSpec.ActionBarSlot(2),
                        CombatActionSpec.ActionBarSlot(3),
                    ),
                    resetOnCombatEnd = true,
                    resetOnTargetChange = false,
                    resetTimeoutMs = 8_000L,
                    skipIfNotReady = true,
                    loop = true,
                ),
            ),
        ),
    )

    fun casterStarter(): CombatProfile = CombatProfile(
        id = "template_caster",
        name = "法系输出示例（控蓝+斩杀+补DOT）",
        description = "低血量保命 → 目标斩杀 → 蓝量充足时主力循环",
        globalMinIntervalMs = 200L,
        autoTargetMode = AutoTargetMode.NEAREST,
        pauseWhileCasting = true,
        continuousOnlyInCombat = false,
        autoEngage = AutoEngageConfig(
            engageDistanceYards = EngageRangePreset.RANGED.yards,
            postKillBehavior = PostKillBehavior.STOP_AFTER_KILL,
        ),
        rules = listOf(
            CombatRule(
                id = "c_def",
                name = "保命盾/回血（第6格）",
                conditions = listOf(CombatCondition.PlayerHp(CompareOp.LTE, 40)),
                action = CombatActionSpec.ActionBarSlot(6),
                minIntervalMs = 2000L,
            ),
            CombatRule(
                id = "c_exec",
                name = "低血量斩杀（目标<=20% · 第3格）",
                conditions = listOf(
                    CombatCondition.HasTarget(true, true),
                    CombatCondition.TargetHp(CompareOp.LTE, 20),
                ),
                action = CombatActionSpec.ActionBarSlot(3),
            ),
            CombatRule(
                id = "c_main",
                name = "主力输出（蓝量>=15% · 第1格）",
                conditions = listOf(
                    CombatCondition.HasTarget(true, true),
                    CombatCondition.PlayerResource(CompareOp.GTE, 15, PowerType.MANA),
                ),
                action = CombatActionSpec.ActionBarSlot(1),
            ),
            CombatRule(
                id = "c_wand",
                name = "低蓝兜底技能（第2格）",
                conditions = listOf(CombatCondition.HasTarget(true, true)),
                action = CombatActionSpec.ActionBarSlot(2),
            ),
        ),
    )

    fun allTemplates(): List<CombatProfile> = listOf(generalStarter(), casterStarter())
}
