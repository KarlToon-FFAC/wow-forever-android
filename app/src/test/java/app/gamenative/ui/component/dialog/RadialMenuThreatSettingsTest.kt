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
}
