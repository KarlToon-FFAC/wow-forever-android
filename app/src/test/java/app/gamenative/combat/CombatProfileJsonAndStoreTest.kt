package app.gamenative.combat

import app.gamenative.actionbar.PowerType
import app.gamenative.actionbar.WowCharacter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CombatProfileJsonAndStoreTest {

    private class InMemoryStorage : CombatProfileStore.KeyValueStorage {
        private val map = HashMap<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    @Test
    fun jsonRoundTripPreservesAllProfileFields() {
        val original = CombatProfile(
            id = "custom_1",
            name = "盗贼全能方案",
            description = "测试完整序列化",
            globalMinIntervalMs = 150L,
            autoTargetMode = AutoTargetMode.NEAREST,
            pauseWhileCasting = false,
            continuousOnlyInCombat = true,
            rules = listOf(
                CombatRule(
                    id = "r1",
                    name = "切割维护",
                    enabled = true,
                    mode = RuleExecutionMode.SINGLE_ACTION,
                    conditions = listOf(
                        CombatCondition.PlayerHp(CompareOp.GTE, 30),
                        CombatCondition.PlayerResource(CompareOp.GTE, 25, PowerType.ENERGY),
                        CombatCondition.SecondaryResource(CompareOp.GTE, 3),
                        CombatCondition.Aura(
                            scope = AuraScope.PLAYER_BUFF,
                            matchType = AuraMatchType.SPELL_ID,
                            spellId = 5171,
                            present = false,
                            maxRemainingSec = 3,
                        ),
                        CombatCondition.EnemyCount(CompareOp.LTE, 2),
                        CombatCondition.SlotReady(7, requireInRange = false, requireResource = true),
                        CombatCondition.InCombat(true),
                        CombatCondition.HasTarget(true, true),
                    ),
                    action = CombatActionSpec.KeyCombo(listOf("KEY_SHIFT_L", "KEY_E")),
                    minIntervalMs = 500L,
                ),
                CombatRule(
                    id = "r2",
                    name = "序列 + 扩展动作",
                    mode = RuleExecutionMode.SEQUENCE,
                    action = CombatActionSpec.ActionBarSlot(1),
                    sequence = SequenceConfig(
                        steps = listOf(
                            CombatActionSpec.ActionBarSlot(1),
                            CombatActionSpec.Extension("loot", mapOf("radius" to "10")),
                        ),
                        resetOnCombatEnd = true,
                        resetOnTargetChange = true,
                        resetTimeoutMs = 5000L,
                        skipIfNotReady = false,
                        loop = true,
                    ),
                ),
            ),
        )

        val json = CombatProfileJson.export(original)
        val parsed = CombatProfileJson.import(json)
        assertTrue(parsed is CombatProfileJson.ParseResult.Success)
        assertEquals(original, (parsed as CombatProfileJson.ParseResult.Success).profile)
    }

    @Test
    fun jsonImportRejectsInvalidInputsWithClearErrors() {
        assertTrue(CombatProfileJson.import("") is CombatProfileJson.ParseResult.Error)
        assertTrue(CombatProfileJson.import("{not valid json") is CombatProfileJson.ParseResult.Error)
        assertTrue(CombatProfileJson.import("""{"schemaVersion":99,"name":"x","rules":[]}""") is CombatProfileJson.ParseResult.Error)
        assertTrue(CombatProfileJson.import("""{"schemaVersion":1,"name":"","rules":[]}""") is CombatProfileJson.ParseResult.Error)
        assertTrue(CombatProfileJson.import("""{"schemaVersion":1,"name":"ok","globalMinIntervalMs":5,"rules":[]}""") is CombatProfileJson.ParseResult.Error)
        assertTrue(CombatProfileJson.import("""{"schemaVersion":1,"name":"ok","rules":[{"name":"seq","mode":"SEQUENCE"}]}""") is CombatProfileJson.ParseResult.Error)
    }

    @Test
    fun perCharacterAutoBindingPrefersPlayerIdAndFallsBackToNameRealm() {
        val store = CombatProfileStore(InMemoryStorage())
        val profiles = store.listProfiles()
        assertTrue(profiles.size >= 2)
        val general = profiles[0]
        val caster = profiles[1]

        val mage = WowCharacter(name = "Jaina", realm = "Azeroth", playerId = "Player-100-ABCD")
        store.bindCharacter(mage, caster.id)

        // Exact match by playerId even if renamed
        assertEquals(caster.id, store.resolveForCharacter(WowCharacter("Other", "Other", "Player-100-ABCD")).id)
        // Fallback match by case-insensitive name@realm when playerId is empty
        assertEquals(caster.id, store.resolveForCharacter(WowCharacter("jaina", "AZEROTH", "")).id)
        // Unbound character falls back to activeProfile
        store.setActiveProfileId(general.id)
        assertEquals(general.id, store.resolveForCharacter(WowCharacter("Thrall", "Azeroth", "Player-200")).id)

        // Deleting a bound profile cleans up its character binding cleanly
        store.deleteProfile(caster.id)
        assertNull(store.boundProfileId(mage))
    }

    @Test
    fun autoEngageConfigJsonRoundTripValidationAndBackwardsCompat() {
        val profile = CombatProfile(
            id = "ae_ranged",
            name = "猎人自动接敌",
            autoEngage = AutoEngageConfig(
                engageDistanceYards = 28,
                postKillBehavior = PostKillBehavior.CONTINUE_NEXT_ENEMY,
                preferAttackingPlayer = false,
                obstacleAvoidanceEnabled = true,
                rangeCheckSlotId = 3,
                maxApproachMs = 12_000L,
            ),
            rules = listOf(
                CombatRule(id = "r1", name = "奥术射击", action = CombatActionSpec.ActionBarSlot(3)),
            ),
        )
        val json = CombatProfileJson.export(profile)
        val parsed = CombatProfileJson.import(json)
        assertTrue(parsed is CombatProfileJson.ParseResult.Success)
        assertEquals(profile.autoEngage, (parsed as CombatProfileJson.ParseResult.Success).profile.autoEngage)

        // Store persistence round-trip
        val storage = InMemoryStorage()
        val store1 = CombatProfileStore(storage)
        store1.saveProfile(profile)
        val store2 = CombatProfileStore(storage)
        val loaded = store2.listProfiles().first { it.id == "ae_ranged" }
        assertEquals(profile.autoEngage, loaded.autoEngage)

        // Legacy v1 JSON without autoEngage field still imports with defaults
        val legacy = CombatProfileJson.import("""{"schemaVersion":1,"name":"legacy","rules":[]}""")
        assertTrue(legacy is CombatProfileJson.ParseResult.Success)
        assertEquals(AutoEngageConfig(), (legacy as CombatProfileJson.ParseResult.Success).profile.autoEngage)

        // Invalid engageDistanceYards / postKillBehavior rejected cleanly
        assertTrue(
            CombatProfileJson.import(
                """{"schemaVersion":1,"name":"bad","autoEngage":{"engageDistanceYards":99},"rules":[]}""",
            ) is CombatProfileJson.ParseResult.Error,
        )
        assertTrue(
            CombatProfileJson.import(
                """{"schemaVersion":1,"name":"bad","autoEngage":{"postKillBehavior":"UNKNOWN"},"rules":[]}""",
            ) is CombatProfileJson.ParseResult.Error,
        )
    }
}
