package app.gamenative.ui.component.dialog

import com.winlator.inputcontrols.RadialMenu
import org.junit.Assert.*
import org.junit.Test

class RadialMenuThreatSettingsTest {
    @Test fun labelsFollowUnitThreatSituation() {
        assertEquals(4, THREAT_STATE_LABELS.size)
        assertTrue(THREAT_STATE_LABELS[3].startsWith("稳定持有仇恨"))
        assertTrue(THREAT_STATE_LABELS[2].startsWith("不稳定地持有仇恨"))
        assertTrue(THREAT_STATE_LABELS[1].contains("较高"))
        assertTrue(THREAT_STATE_LABELS[0].contains("较低"))
    }

    @Test fun swatchesOfferEveryDefaultAndKeepACustomColour() {
        for (c in RadialMenu.DEFAULT_THREAT_COLORS) assertTrue(c in THREAT_SWATCHES)
        assertEquals(THREAT_SWATCHES, threatSwatches(RadialMenu.DEFAULT_THREAT_COLORS[3]))
        val custom = 0xFF102030.toInt()
        assertEquals(custom, threatSwatches(custom).first())
    }

    @Test fun sectionOnlyForMenusThatHoldEnemies() {
        assertTrue(showsThreatSettings(nearbyEnemies = true, nearbyParty = false, enemySlots = false))
        assertTrue(showsThreatSettings(nearbyEnemies = false, nearbyParty = false, enemySlots = true))
        assertFalse(showsThreatSettings(nearbyEnemies = false, nearbyParty = true, enemySlots = true))
        assertFalse(showsThreatSettings(nearbyEnemies = false, nearbyParty = false, enemySlots = false))
    }

    @Test fun enemyNameOnlyCopyMentionsBackgroundAndLegacyCaption() {
        assertEquals("只显示敌人名字", ENEMY_NAME_ONLY_TITLE)
        assertTrue(ENEMY_NAME_ONLY_HINT.contains("背景色"))
        assertTrue(ENEMY_NAME_ONLY_HINT.contains("关闭"))
        assertTrue(THREAT_HINT.contains("只显示敌人名字"))
    }
}
