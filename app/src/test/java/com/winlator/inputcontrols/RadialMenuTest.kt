package com.winlator.inputcontrols

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class RadialMenuTest {
    @Test fun numberedActionSlotSurvivesSaveAndEnablesAnOtherwiseEmptyWheelSlot() {
        val slot = RadialMenu.Slot().apply { actionBarSlot = 96 }
        val loaded = RadialMenu.Slot.fromJSONObject(slot.toJSONObject())
        assertEquals(96, loaded.actionBarSlot)
        org.junit.Assert.assertTrue(loaded.isEnabled)
        assertEquals("动作条 8 · 第 12 格", loaded.displayLabel)
        loaded.actionBarSlot = 0
        org.junit.Assert.assertFalse(loaded.isEnabled)
    }

    @Test fun enemySlotSurvivesSaveCountsAsEnabledAndRejectsUnmappedNumbers() {
        val slot = RadialMenu.Slot().apply { enemyIndex = 3 }
        org.junit.Assert.assertTrue(slot.isEnabled)
        val json = slot.toJSONObject()
        assertEquals(3, json.getInt("enemyIndex"))
        val loaded = RadialMenu.Slot.fromJSONObject(json)
        assertEquals(3, loaded.enemyIndex)
        assertEquals("敌方 #3", loaded.displayLabel)
        val menu = RadialMenu().apply { addSlot(loaded); addSlot(RadialMenu.Slot()) }
        assertEquals(listOf(3), RadialMenu.fromJSONObject(menu.toJSONObject()).enabledSlots.map { it.enemyIndex })
        loaded.enemyIndex = 13
        assertEquals(0, loaded.enemyIndex)
        org.junit.Assert.assertFalse(loaded.isEnabled)
        org.junit.Assert.assertFalse(RadialMenu.Slot().toJSONObject().has("enemyIndex"))
    }

    @Test fun appearanceRoundTripAndLegacyDefaults() {
        val menu = RadialMenu.fromJSONObject(org.json.JSONObject())
        org.junit.Assert.assertEquals(100, menu.sizePercent)
        org.junit.Assert.assertFalse(menu.showIconLabels)
        menu.sizePercent = 160
        menu.showIconLabels = true
        val loaded = RadialMenu.fromJSONObject(menu.toJSONObject())
        org.junit.Assert.assertEquals(160, loaded.sizePercent)
        org.junit.Assert.assertTrue(loaded.showIconLabels)
    }

    @Test
    fun `old menus open as wheels and retain their id`() {
        assertEquals(RadialMenu.Style.WHEEL, RadialMenu.fromJSONObject(JSONObject()).style)
        val menu = RadialMenu().apply {
            id = "mounts"
            addSlot(RadialMenu.Slot("Mount", Binding.KEY_7))
        }
        val restored = RadialMenu.fromJSONObject(menu.toJSONObject())
        assertEquals("mounts", restored.id)
        assertEquals(RadialMenu.Style.WHEEL, restored.style)
        assertEquals("Mount", restored.enabledSlots.single().label)
        org.junit.Assert.assertFalse(restored.toJSONObject().has("style"))
    }

    @Test
    fun `legacy directional style falls back to a wheel without dropping slots`() {
        val json = JSONObject()
            .put("id", "mounts")
            .put("style", "DIRECTIONAL")
            .put("slots", JSONArray().put(
                JSONObject().put("label", "Mount").put("binding", "KEY_7")
            ))
        val restored = RadialMenu.fromJSONObject(json)
        assertEquals("mounts", restored.id)
        assertEquals(RadialMenu.Style.WHEEL, restored.style)
        assertEquals("Mount", restored.enabledSlots.single().label)
        org.junit.Assert.assertFalse(restored.toJSONObject().has("style"))
        assertEquals(RadialMenu.Style.WHEEL, RadialMenu.styleFromName("DIRECTIONAL"))
        assertEquals(RadialMenu.Style.WHEEL, RadialMenu.styleFromName("WHEEL"))
        assertEquals(RadialMenu.Style.WHEEL, RadialMenu.styleFromName(""))
        assertEquals(RadialMenu.Style.WHEEL, RadialMenu.styleFromName("UNKNOWN"))
        assertEquals(RadialMenu.Style.GRID, RadialMenu.styleFromName("GRID"))
    }

    @Test
    fun `wheels skip empty slots while grids keep them at their configured positions`() {
        val menu = RadialMenu().apply {
            addSlot(RadialMenu.Slot("Up", Binding.KEY_1))
            addSlot(RadialMenu.Slot())
            addSlot(RadialMenu.Slot("Down", Binding.KEY_2))
            addSlot(RadialMenu.Slot())
        }
        assertEquals(2, menu.selectionSlots.size)
        menu.style = RadialMenu.Style.GRID
        assertEquals(4, menu.selectionSlots.size)
        assertEquals(Binding.NONE, menu.selectionSlots[1].binding)
        assertEquals(Binding.KEY_2, menu.selectionSlots[2].binding)
    }

    @Test
    fun `legacy single binding still loads`() {
        val slot = RadialMenu.Slot.fromJSONObject(
            JSONObject()
                .put("label", "Inventory")
                .put("binding", "KEY_I"),
        )

        assertEquals("", slot.wowIconKey)
        assertEquals("Inventory", slot.label)
        assertEquals(BindingCombo.of(Binding.KEY_I), slot.bindingCombo)
    }

    @Test
    fun `each menu style restores per-slot icons and can clear them without changing bindings`() {
        RadialMenu.Style.values().forEach { style ->
            val menu = RadialMenu().apply {
                this.style = style
                addSlot(RadialMenu.Slot("Heal", Binding.KEY_2).apply { wowIconKey = "spell_holy_flashheal" })
                addSlot(RadialMenu.Slot("Map", Binding.KEY_M))
            }
            val slots = RadialMenu.fromJSONObject(menu.toJSONObject()).selectionSlots
            assertEquals(listOf("spell_holy_flashheal", ""), slots.map { it.wowIconKey })
            slots[0].wowIconKey = ""
            val restored = RadialMenu.Slot.fromJSONObject(slots[0].toJSONObject())
            assertEquals("", restored.wowIconKey)
            assertEquals("Heal", restored.label)
            assertEquals(Binding.KEY_2, restored.binding)
        }
    }

    @Test
    fun `simultaneous radial binding round trips`() {
        val expected = BindingCombo.fromBindings(listOf(Binding.KEY_CTRL_L, Binding.KEY_1))
        val slot = RadialMenu.Slot("Action", expected)

        val json = slot.toJSONObject()
        val restored = RadialMenu.Slot.fromJSONObject(json)

        assertEquals(Binding.KEY_1.name, json.getString("binding"))
        assertEquals(expected, restored.bindingCombo)
    }

    @Test
    fun `radial sequence preserves order and delay`() {
        val expected = BindingCombo.fromBindings(
            listOf(Binding.KEY_E, Binding.MOUSE_LEFT_BUTTON),
            BindingCombo.Mode.SEQUENCE,
            240,
        )
        val slot = RadialMenu.Slot("Interact", expected)

        val json = slot.toJSONObject()
        val restored = RadialMenu.Slot.fromJSONObject(json)

        assertEquals(JSONArray(listOf("KEY_E", "MOUSE_LEFT_BUTTON")).toString(), json.getJSONArray("bindings").toString())
        assertEquals("sequence", json.getString("mode"))
        assertEquals(240, json.getInt("sequenceDelayMs"))
        assertEquals(expected, restored.bindingCombo)
    }

    @Test
    fun `legacy radial sequence fields still load`() {
        val slot = RadialMenu.Slot.fromJSONObject(
            JSONObject()
                .put("label", "Interact")
                .put("binding", "MOUSE_LEFT_BUTTON")
                .put("bindings", JSONArray(listOf("KEY_E", "MOUSE_LEFT_BUTTON")))
                .put("bindingMode", "sequence")
                .put("bindingDelayMs", 240),
        )

        assertEquals(BindingCombo.Mode.SEQUENCE, slot.bindingCombo.mode)
        assertEquals(240, slot.bindingCombo.sequenceDelayMs)
    }
    @Test
    fun gridPreservesEmptySlotsAndRoundTrips() {
        val menu = RadialMenu().apply {
            id = "grid"
            style = RadialMenu.Style.GRID
            addSlot(RadialMenu.Slot("First", Binding.KEY_1))
            addSlot(RadialMenu.Slot())
            addSlot(RadialMenu.Slot("Third", Binding.KEY_3))
        }
        val restored = RadialMenu.fromJSONObject(menu.toJSONObject())
        assertEquals("grid", restored.id)
        assertEquals(RadialMenu.Style.GRID, restored.style)
        assertEquals(3, restored.selectionSlots.size)
        assertEquals(Binding.NONE, restored.selectionSlots[1].binding)
        assertEquals(Binding.KEY_3, restored.selectionSlots[2].binding)
    }

    @Test fun nearbyEnemiesModeSurvivesSaveAndStaysOffForOldMenus() {
        val menu = RadialMenu().apply { isNearbyEnemies = true; style = RadialMenu.Style.GRID }
        val json = menu.toJSONObject()
        org.junit.Assert.assertTrue(json.getBoolean("nearbyEnemies"))
        org.junit.Assert.assertTrue(RadialMenu.fromJSONObject(json).isNearbyEnemies)
        json.remove("nearbyEnemies")
        org.junit.Assert.assertFalse(RadialMenu.fromJSONObject(json).isNearbyEnemies)
        org.junit.Assert.assertFalse(RadialMenu().toJSONObject().has("nearbyEnemies"))
    }

    @Test fun partySlotSurvivesSaveCountsAsEnabledAndRejectsUnmappedNumbers() {
        val slot = RadialMenu.Slot().apply { partyIndex = 3 }
        org.junit.Assert.assertTrue(slot.isEnabled)
        val json = slot.toJSONObject()
        assertEquals(3, json.getInt("partyIndex"))
        val loaded = RadialMenu.Slot.fromJSONObject(json)
        assertEquals(3, loaded.partyIndex)
        assertEquals("队友2", loaded.displayLabel)
        assertEquals("自己", RadialMenu.partyLabel(1))
        assertEquals("队友4", RadialMenu.partyLabel(5))
        loaded.partyIndex = 6
        assertEquals(0, loaded.partyIndex)
        org.junit.Assert.assertFalse(loaded.isEnabled)
        loaded.partyIndex = 0
        org.junit.Assert.assertFalse(loaded.toJSONObject().has("partyIndex"))
    }

    @Test fun nearbyPartyMenuRoundTripsAndNeverCombinesWithNearbyEnemies() {
        val menu = RadialMenu().apply { isNearbyParty = true }
        org.junit.Assert.assertTrue(menu.toJSONObject().getBoolean("nearbyParty"))
        val loaded = RadialMenu.fromJSONObject(menu.toJSONObject())
        org.junit.Assert.assertTrue(loaded.isNearbyParty)
        org.junit.Assert.assertFalse(loaded.isNearbyEnemies)
        // An older or hand-edited file with both flags keeps the enemy menu.
        val both = menu.toJSONObject().put("nearbyEnemies", true)
        val resolved = RadialMenu.fromJSONObject(both)
        org.junit.Assert.assertTrue(resolved.isNearbyEnemies)
        org.junit.Assert.assertFalse(resolved.isNearbyParty)
        org.junit.Assert.assertFalse(RadialMenu.fromJSONObject(RadialMenu().toJSONObject()).isNearbyParty)
    }

    @Test fun tapBindingRoundTripsAndDefaultsToNoneWhenAbsent() {
        val menu = RadialMenu()
        org.junit.Assert.assertTrue(menu.tapBindingCombo.isEmpty)
        org.junit.Assert.assertEquals(Binding.NONE, menu.tapBinding)
        org.junit.Assert.assertFalse(menu.toJSONObject().has("tapBinding"))
        val legacy = RadialMenu.fromJSONObject(JSONObject().put("name", "Old"))
        org.junit.Assert.assertTrue(legacy.tapBindingCombo.isEmpty)
        org.junit.Assert.assertEquals(Binding.NONE, legacy.tapBinding)

        menu.tapBinding = Binding.KEY_TAB
        val json = menu.toJSONObject()
        assertEquals("KEY_TAB", json.getString("tapBinding"))
        val loaded = RadialMenu.fromJSONObject(json)
        assertEquals(Binding.KEY_TAB, loaded.tapBinding)
        assertEquals(BindingCombo.of(Binding.KEY_TAB), loaded.tapBindingCombo)

        val combo = BindingCombo.fromBindings(listOf(Binding.KEY_CTRL_L, Binding.KEY_TAB))
        menu.tapBindingCombo = combo
        val comboJson = menu.toJSONObject()
        val comboLoaded = RadialMenu.fromJSONObject(comboJson)
        assertEquals(combo, comboLoaded.tapBindingCombo)
        org.junit.Assert.assertTrue(comboJson.get("tapBinding") is JSONArray)

        menu.tapBinding = Binding.NONE
        org.junit.Assert.assertTrue(menu.tapBindingCombo.isEmpty)
        org.junit.Assert.assertFalse(menu.toJSONObject().has("tapBinding"))
    }

    @Test fun raidMarkersMenuRoundTripsAndStaysExclusive() {
        val menu = RadialMenu()
        menu.isRaidMarkers = true
        menu.isNearbyParty = true
        org.junit.Assert.assertTrue(menu.toJSONObject().getBoolean("raidMarkers"))
        // Loading nearbyEnemies wins over raidMarkers when both are set in JSON.
        val both = menu.toJSONObject().put("nearbyEnemies", true)
        val loaded = RadialMenu.fromJSONObject(both)
        org.junit.Assert.assertTrue(loaded.isNearbyEnemies)
        org.junit.Assert.assertFalse(loaded.isRaidMarkers)
        org.junit.Assert.assertFalse(loaded.isNearbyParty)
        val marksOnly = RadialMenu.fromJSONObject(JSONObject().put("raidMarkers", true))
        org.junit.Assert.assertTrue(marksOnly.isRaidMarkers)
        val slot = RadialMenu.Slot()
        slot.raidMark = RadialMenu.RAID_MARK_CLEAR
        org.junit.Assert.assertEquals("清除", slot.displayLabel)
        org.junit.Assert.assertTrue(slot.isEnabled)
        org.junit.Assert.assertEquals(0, RadialMenu.raidMarkApiIndex(RadialMenu.RAID_MARK_CLEAR))
        org.junit.Assert.assertEquals(8, RadialMenu.raidMarkApiIndex(8))
    }


    @Test fun enemyNameOnlyDefaultsOnAndOnlySerializesWhenOff() {
        val menu = RadialMenu()
        org.junit.Assert.assertTrue(menu.isEnemyNameOnly)
        org.junit.Assert.assertFalse(menu.toJSONObject().has("enemyNameOnly"))
        menu.isEnemyNameOnly = false
        org.junit.Assert.assertFalse(menu.toJSONObject().getBoolean("enemyNameOnly"))
        org.junit.Assert.assertFalse(RadialMenu.fromJSONObject(menu.toJSONObject()).isEnemyNameOnly)
        org.junit.Assert.assertTrue(RadialMenu.fromJSONObject(JSONObject()).isEnemyNameOnly)
        org.junit.Assert.assertTrue(
            RadialMenu.fromJSONObject(JSONObject().put("enemyNameOnly", true)).isEnemyNameOnly,
        )
    }

    @Test fun layerSwitchMenuAndTargetLayerSlotsRoundTrip() {
        val menu = RadialMenu().apply { isLayerSwitch = true }
        val restored = RadialMenu.fromJSONObject(menu.toJSONObject())
        org.junit.Assert.assertTrue(restored.isLayerSwitch)

        val slot = RadialMenu.Slot().apply { targetLayer = ControlLayer.D }
        org.junit.Assert.assertTrue(slot.isEnabled)
        assertEquals("D 层", slot.displayLabel)
        val restoredSlot = RadialMenu.Slot.fromJSONObject(slot.toJSONObject())
        assertEquals(ControlLayer.D, restoredSlot.targetLayer)

        // SHARED cannot be a switch target.
        restoredSlot.targetLayer = ControlLayer.SHARED
        org.junit.Assert.assertNull(restoredSlot.targetLayer)
    }

}
