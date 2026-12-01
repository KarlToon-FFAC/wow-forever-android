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
