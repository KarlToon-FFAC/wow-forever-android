package app.gamenative.actionbar

import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.RadialMenu
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun legacyDirectionalMenusLoadAsWheelsAndSkipBlankAngles() {
        val json = JSONObject()
            .put("style", "DIRECTIONAL")
            .put("slots", JSONArray()
                .put(JSONObject())
                .put(enemy(4).toJSONObject())
                .put(JSONObject())
                .put(enemy(7).toJSONObject()))
        val menu = RadialMenu.fromJSONObject(json)
        assertEquals(RadialMenu.Style.WHEEL, menu.style)
        val profile = JSONObject().put("radialMenus", JSONArray().put(menu.toJSONObject()))
        // Wheels skip blanks, so 4 is at the top and 7 is opposite it.
        assertEquals(mapOf(4 to 0, 7 to 180), ActionBarAddon.collectEnemies(profile))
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

    @Test fun partyIsEnabledByAnyPartySlotOrAWholePartyMenuAndWrittenToSlotsLua() {
        fun party(index: Int) = RadialMenu.Slot().apply { partyIndex = index }
        fun profile(vararg menus: RadialMenu) = JSONObject().put("radialMenus", JSONArray().apply { menus.forEach { put(it.toJSONObject()) } })
        assertFalse(ActionBarAddon.collectParty(JSONObject()))
        assertFalse(ActionBarAddon.collectParty(profile(RadialMenu().apply { addSlot(enemy(1)); addSlot(RadialMenu.Slot("Bag", Binding.KEY_B)) })))
        assertTrue(ActionBarAddon.collectParty(profile(RadialMenu().apply { addSlot(RadialMenu.Slot()); addSlot(party(4)) })))
        assertTrue(ActionBarAddon.collectParty(profile(RadialMenu().apply { isNearbyParty = true })))
        // The party roster never needs enemy numbering and vice versa.
        assertTrue(ActionBarAddon.collect(profile(RadialMenu().apply { addSlot(party(1)) })).isEmpty())
        assertTrue(ActionBarAddon.collectEnemies(profile(RadialMenu().apply { isNearbyParty = true })).isEmpty())
        assertEquals("local _, ns = ...\nns.slots = {1}\nns.party = true\n", ActionBarAddon.slotsLua(listOf(1), emptyMap(), party = true))
        assertEquals("local _, ns = ...\nns.slots = {}\nns.party = true\nns.enemy = {count=3, dirs={}}\n",
            ActionBarAddon.slotsLua(emptyList(), mapOf(3 to null), party = true))
        assertEquals("local _, ns = ...\nns.slots = {1}\n", ActionBarAddon.slotsLua(listOf(1), emptyMap(), party = false))
    }

    @Test fun collectRaidMarksAndSlotsLua() {
        fun profile(vararg menus: RadialMenu) = JSONObject().put("radialMenus", JSONArray().apply { menus.forEach { put(it.toJSONObject()) } })
        assertFalse(ActionBarAddon.collectRaidMarks(JSONObject()))
        assertTrue(ActionBarAddon.collectRaidMarks(profile(RadialMenu().apply { isRaidMarkers = true })))
        val withSlot = RadialMenu.Slot().apply { raidMark = 3 }
        assertTrue(ActionBarAddon.collectRaidMarks(profile(RadialMenu().apply { addSlot(withSlot) })))
        assertEquals(
            "local _, ns = ...\nns.slots = {1}\nns.raidMarks = true\n",
            ActionBarAddon.slotsLua(listOf(1), emptyMap(), raidMarks = true),
        )
        assertEquals("local _, ns = ...\nns.slots = {1}\n", ActionBarAddon.slotsLua(listOf(1), emptyMap(), raidMarks = false))
    }

    @Test fun partyMonitorElementTurnsOnPartySync() {
        val withMonitor = JSONObject().put(
            "elements",
            JSONArray().put(JSONObject().put("type", "PARTY_MONITOR")),
        )
        assertTrue(ActionBarAddon.collectParty(withMonitor))
    }

    @Test fun enemyMonitorElementTurnsOnEnemyAndThreatSyncAndFullNameAtlas() {
        val withEnemyMonitor = JSONObject().put(
            "elements",
            JSONArray().put(JSONObject().put("type", "ENEMY_MONITOR")),
        )
        val enemies = ActionBarAddon.collectEnemies(withEnemyMonitor)
        assertEquals((1..12).toList(), enemies.keys.toList())
        assertTrue(ActionBarAddon.collectThreat(withEnemyMonitor))
        assertEquals(
            "local _, ns = ...\nns.slots = {}\nns.party = true\nns.enemy = {count=12, threat=true, dirs={}}\n",
            ActionBarAddon.slotsLua(emptyList(), enemies, threat = true),
        )

        // Regression guard for Forever 1.60.1 space-separated enemy names: WFP_EnemyNameAtlas must
        // query GetUnitName(unit, false) BEFORE UnitName(unit), because UnitName splits first/surname.
        val assetsDir = listOf(java.io.File("src/main/assets"), java.io.File("app/src/main/assets"))
            .first { it.isDirectory }
        val lua = java.io.File(assetsDir, "actionbar/ActionBars.lua").readText(Charsets.UTF_8)
        val showAtlasBody = lua.substringAfter("function EL.showAtlas()").substringBefore("\nend\n")
        val getUnitNamePos = showAtlasBody.indexOf("pcall(GetUnitName, unit, false)")
        val unitNamePos = showAtlasBody.indexOf("pcall(UnitName, unit)")
        assertTrue("Expected GetUnitName before UnitName in EL.showAtlas()", getUnitNamePos in 0 until unitNamePos)
    }

    @Test fun bundledLuaFilesStayStrictlyBelowLua51TwoHundredLocalLimit() {
        val assetsDir = listOf(java.io.File("src/main/assets"), java.io.File("app/src/main/assets"))
            .first { it.isDirectory }
        val luaFiles = assetsDir.walkTopDown()
            .filter { it.isFile && it.extension == "lua" }
            .toList()
        assertTrue("Expected ActionBars.lua under ${assetsDir.path}", luaFiles.any { it.name == "ActionBars.lua" })
        assertTrue("Expected Navigation.lua under ${assetsDir.path}", luaFiles.any { it.name == "Navigation.lua" })
        for (file in luaFiles) {
            val text = file.readText(Charsets.UTF_8)
            assertFalse("${file.name} must not start with UTF-8 BOM", text.startsWith("\uFEFF"))
            var topLevelLocals = 0
            for (line in text.lineSequence()) {
                when {
                    line.startsWith("local function ") -> topLevelLocals += 1
                    line.startsWith("local ") -> {
                        val lhs = line.substring(6).substringBefore('=')
                        topLevelLocals += lhs.split(',').count { it.trim().isNotEmpty() }
                    }
                }
            }
            assertTrue(
                "${file.name} has $topLevelLocals top-level locals (Lua 5.1 hard limit is 200)",
                topLevelLocals <= 190,
            )
            // Ensure no `local function foo` is ever called on an earlier line before its lexical declaration.
            val lines = text.lines()
            val localFnDeclLine = LinkedHashMap<String, Int>()
            val localVarDeclLine = LinkedHashMap<String, Int>()
            val fnDeclRegex = Regex("^local\\s+function\\s+([A-Za-z_]\\w*)\\b")
            val varDeclRegex = Regex("^local\\s+([A-Za-z_][\\w\\s,]*)")
            lines.forEachIndexed { index, raw ->
                val clean = raw.substringBefore("--")
                val fnMatch = fnDeclRegex.find(clean)
                if (fnMatch != null) {
                    localFnDeclLine.putIfAbsent(fnMatch.groupValues[1], index + 1)
                } else {
                    val varMatch = varDeclRegex.find(clean)
                    if (varMatch != null) {
                        varMatch.groupValues[1].substringBefore('=').split(',')
                            .map { it.trim() }
                            .filter { it.isNotEmpty() && it != "_" }
                            .forEach { localVarDeclLine.putIfAbsent(it, index + 1) }
                    }
                }
            }
            for ((fnName, declLine) in localFnDeclLine) {
                val forwardDeclaredAt = localVarDeclLine[fnName]
                if (forwardDeclaredAt != null && forwardDeclaredAt < declLine) continue
                val callRegex = Regex("(?<![.\\w:])$fnName\\s*\\(")
                for (lineIdx in 0 until (declLine - 1)) {
                    val clean = lines[lineIdx]
                        .replace(Regex("\"(?:\\\\.|[^\"\\\\])*\""), "\"\"")
                        .replace(Regex("'(?:\\\\.|[^'\\\\])*'"), "''")
                        .substringBefore("--")
                    assertFalse(
                        "${file.name}:${lineIdx + 1} calls local function `$fnName` before its declaration at line $declLine",
                        callRegex.containsMatchIn(clean),
                    )
                }
            }
        }
    }

}
