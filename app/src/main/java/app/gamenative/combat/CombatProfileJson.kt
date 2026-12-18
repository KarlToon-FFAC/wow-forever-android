package app.gamenative.combat

import app.gamenative.actionbar.ActionBarSlot
import app.gamenative.actionbar.PowerType
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Schema-validated JSON import/export for [CombatProfile].
 * Uses standard org.json so it runs cleanly in both Android and pure JVM unit tests.
 */
object CombatProfileJson {
    const val SCHEMA_VERSION = 1

    sealed class ParseResult {
        data class Success(val profile: CombatProfile) : ParseResult()
        data class Error(val message: String) : ParseResult()
    }

    fun export(profile: CombatProfile, indentSpaces: Int = 2): String =
        toJson(profile).toString(indentSpaces)

    fun toJson(profile: CombatProfile): JSONObject = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("id", profile.id)
        put("name", profile.name)
        put("description", profile.description)
        put("globalMinIntervalMs", profile.globalMinIntervalMs)
        put("autoTargetMode", profile.autoTargetMode.name)
        put("pauseWhileCasting", profile.pauseWhileCasting)
        put("continuousOnlyInCombat", profile.continuousOnlyInCombat)
        put("autoEngage", autoEngageToJson(profile.autoEngage))
        put("rules", JSONArray().apply {
            profile.rules.forEach { put(ruleToJson(it)) }
        })
    }

    private fun autoEngageToJson(cfg: AutoEngageConfig): JSONObject = JSONObject().apply {
        put("engageDistanceYards", cfg.engageDistanceYards)
        put("postKillBehavior", cfg.postKillBehavior.name)
        put("preferAttackingPlayer", cfg.preferAttackingPlayer)
        put("obstacleAvoidanceEnabled", cfg.obstacleAvoidanceEnabled)
        put("rangeCheckSlotId", cfg.rangeCheckSlotId)
        put("maxApproachMs", cfg.maxApproachMs)
    }

    fun import(jsonText: String): ParseResult {
        val trimmed = jsonText.trim()
        if (trimmed.isEmpty()) return ParseResult.Error("JSON 内容为空")
        val root = try {
            JSONObject(trimmed)
        } catch (e: JSONException) {
            return ParseResult.Error("JSON 格式无效：${e.message}")
        }
        return fromJson(root)
    }

    fun fromJson(root: JSONObject): ParseResult {
        val version = root.optInt("schemaVersion", SCHEMA_VERSION)
        if (version != SCHEMA_VERSION) {
            return ParseResult.Error("不支持的配置版本：$version（当前仅支持版本 $SCHEMA_VERSION）")
        }
        val name = root.optString("name", "").trim()
        if (name.isEmpty()) return ParseResult.Error("缺少必填字段：name（配置名称）")
        val id = root.optString("id", "").trim().ifEmpty { "profile_${System.currentTimeMillis()}" }
        val description = root.optString("description", "")
        val globalMinIntervalMs = root.optLong("globalMinIntervalMs", 180L)
        if (globalMinIntervalMs < 20L || globalMinIntervalMs > 60_000L) {
            return ParseResult.Error("globalMinIntervalMs 超出允许范围（20..60000 ms）")
        }
        val autoTargetName = root.optString("autoTargetMode", AutoTargetMode.ATTACKING_PLAYER_FIRST.name)
        val autoTargetMode = AutoTargetMode.entries.firstOrNull { it.name == autoTargetName }
            ?: return ParseResult.Error("无效的 autoTargetMode：$autoTargetName")
        val pauseWhileCasting = root.optBoolean("pauseWhileCasting", true)
        val continuousOnlyInCombat = root.optBoolean("continuousOnlyInCombat", false)
        val autoEngage = when (val ae = autoEngageFromJson(root.optJSONObject("autoEngage"))) {
            is AutoEngageResult.Ok -> ae.config
            is AutoEngageResult.Err -> return ParseResult.Error(ae.message)
        }

        val rulesArray = root.optJSONArray("rules")
            ?: return ParseResult.Error("缺少必填字段：rules（规则列表）")
        val rules = ArrayList<CombatRule>(rulesArray.length())
        for (i in 0 until rulesArray.length()) {
            val obj = rulesArray.optJSONObject(i)
                ?: return ParseResult.Error("rules[$i] 不是有效的对象")
            when (val r = ruleFromJson(obj, i)) {
                is RuleResult.Ok -> rules.add(r.rule)
                is RuleResult.Err -> return ParseResult.Error(r.message)
            }
        }
        return ParseResult.Success(
            CombatProfile(
                id = id,
                name = name,
                description = description,
                globalMinIntervalMs = globalMinIntervalMs,
                autoTargetMode = autoTargetMode,
                pauseWhileCasting = pauseWhileCasting,
                continuousOnlyInCombat = continuousOnlyInCombat,
                rules = rules,
                autoEngage = autoEngage,
            ),
        )
    }

    private sealed class AutoEngageResult {
        data class Ok(val config: AutoEngageConfig) : AutoEngageResult()
        data class Err(val message: String) : AutoEngageResult()
    }

    private fun autoEngageFromJson(obj: JSONObject?): AutoEngageResult {
        if (obj == null) return AutoEngageResult.Ok(AutoEngageConfig())
        val yards = obj.optInt("engageDistanceYards", 5)
        if (yards !in 2..45) {
            return AutoEngageResult.Err("autoEngage.engageDistanceYards 超出允许范围（2..45 码）")
        }
        val postKillName = obj.optString("postKillBehavior", PostKillBehavior.STOP_AFTER_KILL.name)
        val postKill = PostKillBehavior.entries.firstOrNull { it.name == postKillName }
            ?: return AutoEngageResult.Err("无效的 autoEngage.postKillBehavior：$postKillName")
        val rangeSlot = obj.optInt("rangeCheckSlotId", 0)
        if (rangeSlot != 0 && ActionBarSlot.valid(rangeSlot) == 0) {
            return AutoEngageResult.Err("autoEngage.rangeCheckSlotId 超出允许范围（0 或有效动作条格号）")
        }
        val maxApproachMs = obj.optLong("maxApproachMs", 15_000L)
        if (maxApproachMs < 2_000L || maxApproachMs > 60_000L) {
            return AutoEngageResult.Err("autoEngage.maxApproachMs 超出允许范围（2000..60000 ms）")
        }
        return AutoEngageResult.Ok(
            AutoEngageConfig(
                engageDistanceYards = yards,
                postKillBehavior = postKill,
                preferAttackingPlayer = obj.optBoolean("preferAttackingPlayer", true),
                obstacleAvoidanceEnabled = obj.optBoolean("obstacleAvoidanceEnabled", true),
                rangeCheckSlotId = rangeSlot,
                maxApproachMs = maxApproachMs,
            ),
        )
    }

    private fun ruleToJson(rule: CombatRule): JSONObject = JSONObject().apply {
        put("id", rule.id)
        put("name", rule.name)
        put("enabled", rule.enabled)
        put("mode", rule.mode.name)
        put("minIntervalMs", rule.minIntervalMs)
        put("conditions", JSONArray().apply {
            rule.conditions.forEach { put(conditionToJson(it)) }
        })
        put("action", actionToJson(rule.action))
        rule.sequence?.let { seq ->
            put("sequence", JSONObject().apply {
                put("steps", JSONArray().apply { seq.steps.forEach { put(actionToJson(it)) } })
                put("resetOnCombatEnd", seq.resetOnCombatEnd)
                put("resetOnTargetChange", seq.resetOnTargetChange)
                put("resetTimeoutMs", seq.resetTimeoutMs)
                put("skipIfNotReady", seq.skipIfNotReady)
                put("loop", seq.loop)
            })
        }
    }

    private fun conditionToJson(c: CombatCondition): JSONObject = JSONObject().apply {
        when (c) {
            is CombatCondition.PlayerHp -> {
                put("type", "PLAYER_HP"); put("op", c.op.name); put("percent", c.percent)
            }
            is CombatCondition.TargetHp -> {
                put("type", "TARGET_HP"); put("op", c.op.name); put("percent", c.percent)
            }
            is CombatCondition.PlayerResource -> {
                put("type", "PLAYER_RESOURCE"); put("op", c.op.name); put("percent", c.percent)
                c.powerType?.let { put("powerType", it.name) }
            }
            is CombatCondition.SecondaryResource -> {
                put("type", "SECONDARY_RESOURCE"); put("op", c.op.name); put("value", c.value)
            }
            is CombatCondition.Aura -> {
                put("type", "AURA")
                put("scope", c.scope.name)
                put("matchType", c.matchType.name)
                put("spellId", c.spellId)
                put("auraName", c.auraName)
                put("present", c.present)
                put("minRemainingSec", c.minRemainingSec)
                put("maxRemainingSec", c.maxRemainingSec)
                put("minStacks", c.minStacks)
            }
            is CombatCondition.EnemyCount -> {
                put("type", "ENEMY_COUNT"); put("op", c.op.name); put("count", c.count)
            }
            is CombatCondition.SlotReady -> {
                put("type", "SLOT_READY"); put("slotId", c.slotId)
                put("requireInRange", c.requireInRange); put("requireResource", c.requireResource)
            }
            is CombatCondition.InCombat -> {
                put("type", "IN_COMBAT"); put("expected", c.expected)
            }
            is CombatCondition.HasTarget -> {
                put("type", "HAS_TARGET"); put("expected", c.expected)
                put("requireAttackable", c.requireAttackable)
            }
        }
    }

    private fun actionToJson(a: CombatActionSpec): JSONObject = JSONObject().apply {
        when (a) {
            is CombatActionSpec.ActionBarSlot -> {
                put("type", "ACTION_BAR_SLOT")
                put("slotId", a.slotId)
                put("requireReady", a.requireReady)
                put("requireInRange", a.requireInRange)
                put("requireResource", a.requireResource)
            }
            is CombatActionSpec.KeyCombo -> {
                put("type", "KEY_COMBO")
                put("bindings", JSONArray(a.bindingNames))
            }
            is CombatActionSpec.TargetEnemy -> {
                put("type", "TARGET_ENEMY")
                put("mode", a.mode.name)
            }
            is CombatActionSpec.Extension -> {
                put("type", "EXTENSION")
                put("kind", a.kind)
                put("params", JSONObject(a.params))
            }
        }
    }

    private sealed class RuleResult {
        data class Ok(val rule: CombatRule) : RuleResult()
        data class Err(val message: String) : RuleResult()
    }

    private fun ruleFromJson(obj: JSONObject, index: Int): RuleResult {
        val name = obj.optString("name", "").trim()
        if (name.isEmpty()) return RuleResult.Err("rules[$index] 缺少规则名称 name")
        val id = obj.optString("id", "").trim().ifEmpty { "rule_${index + 1}" }
        val enabled = obj.optBoolean("enabled", true)
        val modeName = obj.optString("mode", RuleExecutionMode.SINGLE_ACTION.name)
        val mode = RuleExecutionMode.entries.firstOrNull { it.name == modeName }
            ?: return RuleResult.Err("rules[$index] 无效的 mode：$modeName")
        val minIntervalMs = obj.optLong("minIntervalMs", 0L)
        if (minIntervalMs < 0L || minIntervalMs > 600_000L) {
            return RuleResult.Err("rules[$index] minIntervalMs 超出范围")
        }

        val conds = ArrayList<CombatCondition>()
        val condArr = obj.optJSONArray("conditions")
        if (condArr != null) {
            for (ci in 0 until condArr.length()) {
                val cObj = condArr.optJSONObject(ci)
                    ?: return RuleResult.Err("rules[$index].conditions[$ci] 不是有效对象")
                val parsed = conditionFromJson(cObj)
                    ?: return RuleResult.Err("rules[$index].conditions[$ci] 条件无效或参数超限")
                conds.add(parsed)
            }
        }

        val actionObj = obj.optJSONObject("action")
        val action = if (actionObj != null) {
            actionFromJson(actionObj)
                ?: return RuleResult.Err("rules[$index].action 动作定义无效")
        } else {
            CombatActionSpec.ActionBarSlot(1)
        }

        val seqObj = obj.optJSONObject("sequence")
        val sequence = if (seqObj != null) {
            val stepsArr = seqObj.optJSONArray("steps")
                ?: return RuleResult.Err("rules[$index].sequence 缺少 steps")
            val steps = ArrayList<CombatActionSpec>(stepsArr.length())
            for (si in 0 until stepsArr.length()) {
                val sObj = stepsArr.optJSONObject(si)
                    ?: return RuleResult.Err("rules[$index].sequence.steps[$si] 不是有效对象")
                val step = actionFromJson(sObj)
                    ?: return RuleResult.Err("rules[$index].sequence.steps[$si] 动作无效")
                steps.add(step)
            }
            if (mode == RuleExecutionMode.SEQUENCE && steps.isEmpty()) {
                return RuleResult.Err("rules[$index] 序列模式至少需要 1 个步骤")
            }
            SequenceConfig(
                steps = steps,
                resetOnCombatEnd = seqObj.optBoolean("resetOnCombatEnd", true),
                resetOnTargetChange = seqObj.optBoolean("resetOnTargetChange", false),
                resetTimeoutMs = seqObj.optLong("resetTimeoutMs", 8_000L).coerceAtLeast(0L),
                skipIfNotReady = seqObj.optBoolean("skipIfNotReady", true),
                loop = seqObj.optBoolean("loop", true),
            )
        } else if (mode == RuleExecutionMode.SEQUENCE) {
            return RuleResult.Err("rules[$index] 为序列模式但缺少 sequence 配置")
        } else null

        return RuleResult.Ok(
            CombatRule(
                id = id,
                name = name,
                enabled = enabled,
                mode = mode,
                conditions = conds,
                action = action,
                sequence = sequence,
                minIntervalMs = minIntervalMs,
            ),
        )
    }

    private fun parseOp(name: String): CompareOp? = CompareOp.entries.firstOrNull { it.name == name }

    private fun conditionFromJson(obj: JSONObject): CombatCondition? {
        return when (obj.optString("type")) {
            "PLAYER_HP" -> {
                val op = parseOp(obj.optString("op")) ?: return null
                val pct = obj.optInt("percent", -1)
                if (pct !in 0..100) return null
                CombatCondition.PlayerHp(op, pct)
            }
            "TARGET_HP" -> {
                val op = parseOp(obj.optString("op")) ?: return null
                val pct = obj.optInt("percent", -1)
                if (pct !in 0..100) return null
                CombatCondition.TargetHp(op, pct)
            }
            "PLAYER_RESOURCE" -> {
                val op = parseOp(obj.optString("op")) ?: return null
                val pct = obj.optInt("percent", -1)
                if (pct !in 0..100) return null
                val ptName = obj.optString("powerType", "")
                val pt = if (ptName.isEmpty()) null else PowerType.entries.firstOrNull { it.name == ptName } ?: return null
                CombatCondition.PlayerResource(op, pct, pt)
            }
            "SECONDARY_RESOURCE" -> {
                val op = parseOp(obj.optString("op")) ?: return null
                val value = obj.optInt("value", -1)
                if (value !in 0..63) return null
                CombatCondition.SecondaryResource(op, value)
            }
            "AURA" -> {
                val scope = AuraScope.entries.firstOrNull { it.name == obj.optString("scope") } ?: return null
                val matchType = AuraMatchType.entries.firstOrNull { it.name == obj.optString("matchType", AuraMatchType.NAME.name) } ?: return null
                val spellId = obj.optInt("spellId", 0)
                val auraName = obj.optString("auraName", "").trim()
                if (matchType == AuraMatchType.SPELL_ID && spellId <= 0) return null
                if (matchType == AuraMatchType.NAME && auraName.isEmpty()) return null
                CombatCondition.Aura(
                    scope = scope,
                    matchType = matchType,
                    spellId = spellId,
                    auraName = auraName,
                    present = obj.optBoolean("present", true),
                    minRemainingSec = obj.optInt("minRemainingSec", 0).coerceAtLeast(0),
                    maxRemainingSec = obj.optInt("maxRemainingSec", 0).coerceAtLeast(0),
                    minStacks = obj.optInt("minStacks", 0).coerceAtLeast(0),
                )
            }
            "ENEMY_COUNT" -> {
                val op = parseOp(obj.optString("op")) ?: return null
                val count = obj.optInt("count", -1)
                if (count !in 0..40) return null
                CombatCondition.EnemyCount(op, count)
            }
            "SLOT_READY" -> {
                val slotId = obj.optInt("slotId", 0)
                if (ActionBarSlot.valid(slotId) == 0) return null
                CombatCondition.SlotReady(
                    slotId = slotId,
                    requireInRange = obj.optBoolean("requireInRange", true),
                    requireResource = obj.optBoolean("requireResource", true),
                )
            }
            "IN_COMBAT" -> CombatCondition.InCombat(obj.optBoolean("expected", true))
            "HAS_TARGET" -> CombatCondition.HasTarget(
                expected = obj.optBoolean("expected", true),
                requireAttackable = obj.optBoolean("requireAttackable", true),
            )
            else -> null
        }
    }

    private fun actionFromJson(obj: JSONObject): CombatActionSpec? {
        return when (obj.optString("type")) {
            "ACTION_BAR_SLOT" -> {
                val slotId = obj.optInt("slotId", 0)
                if (ActionBarSlot.valid(slotId) == 0) return null
                CombatActionSpec.ActionBarSlot(
                    slotId = slotId,
                    requireReady = obj.optBoolean("requireReady", true),
                    requireInRange = obj.optBoolean("requireInRange", true),
                    requireResource = obj.optBoolean("requireResource", true),
                )
            }
            "KEY_COMBO" -> {
                val arr = obj.optJSONArray("bindings") ?: return null
                val names = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim()
                    if (s.isNotEmpty()) names.add(s)
                }
                if (names.isEmpty()) return null
                CombatActionSpec.KeyCombo(names)
            }
            "TARGET_ENEMY" -> {
                val mode = AutoTargetMode.entries.firstOrNull { it.name == obj.optString("mode") } ?: return null
                CombatActionSpec.TargetEnemy(mode)
            }
            "EXTENSION" -> {
                val kind = obj.optString("kind", "").trim()
                if (kind.isEmpty()) return null
                val params = LinkedHashMap<String, String>()
                val pObj = obj.optJSONObject("params")
                if (pObj != null) {
                    val keys = pObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        params[k] = pObj.optString(k, "")
                    }
                }
                CombatActionSpec.Extension(kind, params)
            }
            else -> null
        }
    }
}
