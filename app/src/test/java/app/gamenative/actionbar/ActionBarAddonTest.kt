package app.gamenative.actionbar

import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.RadialMenu
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionBarAddonTest {
    private fun enemy(index: Int) = RadialMenu.Slot().apply { enemyIndex = index }

    @Test fun enemyConfigCarriesCountAndWheelDirectionsOnlyWhenUsed() {
        val wheel = RadialMenu().apply {
            addSlot(enemy(1)); addSlot(RadialMenu.Slot()); addSlot(enemy(2))
            addSlot(RadialMenu.Slot("Bag", Binding.KEY_B)); addSlot(enemy(3))
        }
        val grid = RadialMenu().apply { id = "grid"; style = RadialMenu.Style.GRID; addSlot(enemy(5)); addSlot(enemy(1)) }
        val profile = JSONObject().put("radialMenus", JSONArray().put(grid.toJSONObject()).put(wheel.toJSONObject()))
        // Wheels skip blank slots: 1 at the top, 2 to the right, Bag below, 3 to the left. Grids have no direction.
        val enemies = ActionBarAddon.collectEnemies(profile)
        assertEquals(mapOf(1 to 0, 2 to 90, 3 to 270, 5 to null), enemies)
        assertEquals("local _, ns = ...\nns.slots = {1,97}\nns.enemy = {count=5, dirs={[1]=0,[2]=90,[3]=270}}\n",
            ActionBarAddon.slotsLua(listOf(1, 97), enemies))
        assertEquals("local _, ns = ...\nns.slots = {1,97}\n", ActionBarAddon.slotsLua(listOf(1, 97), emptyMap()))
        assertTrue(ActionBarAddon.collect(profile).isEmpty())
    }

    @Test fun quickDirectionsKeepBlankSlotsInTheirAngles() {
        val menu = RadialMenu().apply {
            style = RadialMenu.Style.DIRECTIONAL
            addSlot(RadialMenu.Slot()); addSlot(enemy(4)); addSlot(RadialMenu.Slot()); addSlot(enemy(7))
        }
        val profile = JSONObject().put("radialMenus", JSONArray().put(menu.toJSONObject()))
        assertEquals(mapOf(4 to 90, 7 to 270), ActionBarAddon.collectEnemies(profile))
    }

    @Test fun nearbyEnemiesMenuEnablesAllTwelveNumbersWithoutDirections() {
        val nearby = RadialMenu().apply { id = "near"; style = RadialMenu.Style.GRID; isNearbyEnemies = true; addSlot(RadialMenu.Slot()) }
        val wheel = RadialMenu().apply { addSlot(enemy(1)); addSlot(enemy(2)) }
        val profile = JSONObject().put("radialMenus", JSONArray().put(nearby.toJSONObject()).put(wheel.toJSONObject()))
        val enemies = ActionBarAddon.collectEnemies(profile)
        assertEquals((1..12).toList(), enemies.keys.toList())
        // A fixed wheel elsewhere still gives its numbers a flick direction.
        assertEquals(0, enemies[1]); assertEquals(180, enemies[2]); assertEquals(null, enemies[3])
        assertTrue(ActionBarAddon.slotsLua(emptyList(), enemies).contains("ns.enemy = {count=12, dirs={[1]=0,[2]=180}}"))
    }

    @Test fun targetNameplateButtonTurnsOnPlateMarkersWithoutEnemyNumbers() {
        val wheel = RadialMenu().apply { addSlot(RadialMenu.Slot("", Binding.CLICK_TARGET_NAMEPLATE_RIGHT)) }
        val profile = JSONObject().put("radialMenus", JSONArray().put(wheel.toJSONObject()))
        assertTrue(ActionBarAddon.usesTargetNameplateClick(profile.toString()))
        assertTrue(ActionBarAddon.usesTargetNameplateClick("{\"elements\":[{\"bindings\":[\"CLICK_TARGET_NAMEPLATE_LEFT\"]}]}"))
        assertEquals(false, ActionBarAddon.usesTargetNameplateClick("{\"elements\":[{\"bindings\":[\"KEY_TAB\"]}]}"))
        assertTrue(ActionBarAddon.collectEnemies(profile).isEmpty())
        assertEquals("local _, ns = ...\nns.slots = {}\nns.enemy = {count=0, target=true, dirs={}}\n",
            ActionBarAddon.slotsLua(emptyList(), emptyMap(), targetPlate = true))
        assertEquals("local _, ns = ...\nns.slots = {1}\nns.enemy = {count=2, target=true, dirs={[1]=0}}\n",
            ActionBarAddon.slotsLua(listOf(1), sortedMapOf(1 to 0, 2 to null), targetPlate = true))
    }
}
