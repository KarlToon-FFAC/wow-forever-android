package app.gamenative.ui.component.dialog

import app.gamenative.R
import com.winlator.inputcontrols.RadialMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadialMenuAutoGridHintTest {
    @Test
    fun staticMenusWarnOnlyOnceTheyPassTheWheelLimit() {
        for (count in 1..RadialMenu.AUTO_GRID_ABOVE) {
            assertNull(radialMenuAutoGridHintRes(RadialMenu.Style.WHEEL, count, false, false))
            assertNull(radialMenuAutoGridHintRes(RadialMenu.Style.GRID, count, false, false))
        }
        for (count in (RadialMenu.AUTO_GRID_ABOVE + 1)..RadialMenu.MAX_SLOTS) {
            assertEquals(
                R.string.radial_menu_style_auto_grid_hint,
                radialMenuAutoGridHintRes(RadialMenu.Style.WHEEL, count, false, false),
            )
            // Already a grid, but the same cap still applies if the user switches back to a wheel.
            assertEquals(
                R.string.radial_menu_style_auto_grid_hint,
                radialMenuAutoGridHintRes(RadialMenu.Style.GRID, count, false, false),
            )
        }
    }

    @Test
    fun nearbyEnemyWheelsWarnAboutTheLiveUnitCapWhilePartyMenusDoNot() {
        assertEquals(
            R.string.radial_menu_style_auto_grid_hint_nearby,
            radialMenuAutoGridHintRes(RadialMenu.Style.WHEEL, 1, nearbyEnemies = true, nearbyParty = false),
        )
        assertNull(radialMenuAutoGridHintRes(RadialMenu.Style.GRID, 1, nearbyEnemies = true, nearbyParty = false))
        // Party rosters cap at five members, so a wheel never falls back to a grid.
        assertNull(radialMenuAutoGridHintRes(RadialMenu.Style.WHEEL, 5, nearbyEnemies = false, nearbyParty = true))
        assertNull(radialMenuAutoGridHintRes(RadialMenu.Style.GRID, 12, nearbyEnemies = false, nearbyParty = true))
        // Nearby enemies wins when both flags are somehow on, matching menu loading.
        assertEquals(
            R.string.radial_menu_style_auto_grid_hint_nearby,
            radialMenuAutoGridHintRes(RadialMenu.Style.WHEEL, 12, nearbyEnemies = true, nearbyParty = true),
        )
    }
}
