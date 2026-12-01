package app.gamenative.input

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WowButtonIconsTest {
    @Test
    fun humanRacialsUseForeverTexturesAndExactNamesComeFirst() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val icons = WowButtonIcons.entries(context).values.toList()
        val human = searchWowIcons(icons, "人类 种族天赋", 2)
        assertEquals(setOf("感知", "生存意志", "无情", "人类精魂"), human.map { it.chinese }.toSet())
        for ((name, texture) in mapOf(
            "生存意志" to "spell_shadow_charm", "感知" to "spell_nature_sleep",
            "无情" to "ability_rogue_eviscerate", "人类精魂" to "inv_enchant_shardbrilliantsmall",
        )) {
            val first = searchWowIcons(icons, name, 2).first()
            assertEquals(name, first.chinese)
            assertEquals(texture, first.texture)
            assertNotNull(WowButtonIcons.bitmap(context, first.key))
        }
        assertEquals("forever.1259718", searchWowIcons(icons, "自利", 2).first().key)
    }

    @Test
    fun allPlayableRacesAndBothSkyborneFactionsHaveTheirFourTraits() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val icons = WowButtonIcons.entries(context).values.toList()
        // The priest skill named 牧师种族特长 is also a legitimate free-text search result.
        val traits = searchWowIcons(icons, "种族特长 种族天赋", 2)
        assertTrue(searchWowIcons(icons, "种族特长", 2).any { it.chinese == "牧师种族特长" })
        assertEquals(37, traits.size)
        val examples = mapOf(
            "人类" to "感知", "矮人" to "石像形态", "暗夜精灵" to "影遁", "侏儒" to "逃命专家",
            "兽人" to "粉碎诅咒", "亡灵" to "食尸", "牛头人" to "战争践踏", "巨魔" to "极速再生",
            "高阶会天裔" to "阅读魔网", "塑风者天裔" to "天穹视界",
        )
        for ((race, ability) in examples) {
            val found = searchWowIcons(icons, "$race 种族特长", 2)
            assertEquals(race, 4, found.size)
            assertTrue(race, found.any { it.chinese == ability })
        }
        for ((query, texture) in mapOf(
            "光芒勇士 职业天赋" to "ability_paladin_enlightenedjudgements",
            "低吼 宠物技能" to "ability_physical_taunt",
            "试剂机器人 工程学" to "inv_misc_enggizmos_13",
            "钓鱼 常用操作" to "trade_fishing",
        )) {
            val icon = searchWowIcons(icons, query, 2).first { it.texture == texture }
            assertNotNull(WowButtonIcons.bitmap(context, icon.key))
        }
    }

    @Test
    fun searchByLocalizedSkillNameClassAndTextureKey() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val icon = WowButtonIcons.entries(context).getValue("spell_holy_sealofmight")
        for (query in listOf("制裁之锤", "hammer of justice", "圣骑士 制裁", "spell_holy_sealofmight")) {
            assertTrue(query, icon.matches(query.split(" ")))
        }
        val forever = WowButtonIcons.entries(context).values.filter { it.key.startsWith("forever.") }
        assertEquals("spell_holy_holysmite", forever.single { it.chinese == "十字军圣印" }.texture)
        assertEquals("spell_holy_retributionaura", forever.single { it.chinese == "愤怒圣印" }.texture)
        assertTrue(forever.size >= 900)
        assertFalse(icon.matches(listOf("炉石")))
        assertNull(WowButtonIcons.bitmap(context, "../unlisted"))
    }

    @Test
    fun everyCatalogEntryReferencesAPackagedTile() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val entries = WowButtonIcons.entries(context).values
        assertTrue(entries.isNotEmpty())
        assertTrue(entries.any { it.key == "menu.world" && it.matches(listOf("地图")) })
        assertTrue(entries.any { it.key == "menu.characternightelf" && it.matches(listOf("角色")) })
        assertTrue(entries.any { it.category == 3 && it.matches(listOf("盾牌")) })
        assertTrue(entries.count { it.category == 3 } > 10000)
        for (entry in entries.distinctBy { it.page to it.tile }.sortedBy { it.page }) {
            assertTrue(entry.tile >= 0)
            val bitmap = requireNotNull(WowButtonIcons.bitmap(context, entry.key))
            assertEquals(64, bitmap.width)
            assertEquals(64, bitmap.height)
        }
    }
}
