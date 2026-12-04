package app.gamenative.actionbar

import com.winlator.inputcontrols.RadialMenu
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EnemyThreatTest {
    // Emitted by tools/tests/actionbar_relay.lua threat mode (one action slot). Line 1: readable answers,
    // the player auto-attacking #1. Line 2: secret threat and holders (strips and holder cells). Line 3:
    // the secret strips' fills (x4095) for #1..#12, which the GPU would draw.
    private val lines = WirePixels.csv("relay-threat-frame.csv")
    private val enemyStart = 24 + 7 + 1 + ActionBarWire.IDENTITY_CELLS
    private fun party(index: Int) = "队友名$index"

    @Test fun decodesReadableThreatStatesAttackAndHoldersFromLua() {
        val enemies = WirePixels(lines[0], 1, threatRows = true).decode()!!.enemies!!
        val s = (1..5).map { enemies.slot(it)!! }
        assertEquals(listOf<Int?>(3, 2, 1, 0, null), s.map { it.threatStatus })
        assertEquals(EnemyThreat.NOT_ON_TABLE, s[4].threatCode)
        assertEquals(listOf(true, false, false, false, false), s.map { it.attackedByMe })
        assertEquals(listOf(EnemyThreat.HOLDER_PLAYER, 2, EnemyThreat.HOLDER_OTHER, EnemyThreat.HOLDER_NOBODY, EnemyThreat.HOLDER_PET),
            s.map { it.holder })
        assertEquals("卫兵托马斯", s[2].holderName)
        assertEquals(listOf("我", "队友名2", "卫兵托马斯", null, "宠物"), s.map { EnemyThreat.holderLabel(it, ::party) })
        // Empty numbers carry nothing.
        for (k in 6..12) enemies.slot(k)!!.let { assertFalse(it.exists); assertEquals(0, it.threatCode); assertEquals(0, it.holder) }
    }

    @Test fun secretThreatIsMeasuredFromStripsAndSecretHoldersFromCells() {
        val pixels = WirePixels(lines[1], 1, threatRows = true)
        lines[2].forEachIndexed { i, fill -> pixels.threatStrip(i + 1, fill / 4095f) }
        val enemies = pixels.decode()!!.enemies!!
        val s = (1..5).map { enemies.slot(it)!! }
        assertEquals(listOf<Int?>(3, 2, 1, 0, null), s.map { it.threatStatus })
        // A secret nil leaves the strip empty: unknown, never "status 0".
        assertEquals(EnemyThreat.UNKNOWN, s[4].threatCode)
        assertEquals(listOf(EnemyThreat.HOLDER_PLAYER, 2, EnemyThreat.HOLDER_OTHER, EnemyThreat.HOLDER_NOBODY, EnemyThreat.HOLDER_PET),
            s.map { it.holder })
        assertEquals("", s[2].holderName)
        assertEquals("其他", EnemyThreat.holderLabel(s[2], ::party))
        assertTrue(s.none { it.attackedByMe })
        // The Tab / click fields are untouched by the threat bits.
        assertEquals(2, enemies.targetIndex)
        // Without the strips (an unreadable region), a secret code stays unknown.
        val bare = WirePixels(lines[1], 1, threatRows = true).decode()!!.enemies!!
        assertNull(bare.slot(1)!!.threatStatus)
    }

    @Test fun versionFiveValueWordIsValidatedAndOlderVersionsStillDecode() {
        val w = lines[0].toMutableList()
        fun resum() { var sum = 0; for (i in enemyStart until enemyStart + 40) sum = wireSum(sum, w[i]); w[enemyStart + 40] = sum }
        // A threat code above 6 is damage.
        w[enemyStart + 4] = 1 + 16 * 7; resum()
        assertNull(WirePixels(w, 1, threatRows = true).decode()!!.enemies)
        // Threat fields on an empty number are damage too.
        val empty = lines[0].toMutableList().also { list ->
            list[enemyStart + 4 + 11 * 3] = 12 + 16 * 2
            var sum = 0; for (i in enemyStart until enemyStart + 40) sum = wireSum(sum, list[i]); list[enemyStart + 40] = sum
        }
        assertNull(WirePixels(empty, 1, threatRows = true).decode()!!.enemies)
        // Version 4: plain numbers, no threat.
        val v4 = lines[0].toMutableList()
        v4[enemyStart + 1] = 4
        for (k in 0 until 12) v4[enemyStart + 4 + k * 3] = k + 1
        var sum = 0; for (i in enemyStart until enemyStart + 40) sum = wireSum(sum, v4[i]); v4[enemyStart + 40] = sum
        val old = WirePixels(v4, 1, threatRows = true).decode()!!.enemies!!
        assertTrue(old.slot(1)!!.exists && old.slots.all { it.threatCode == 0 && it.holder == 0 && !it.attackedByMe })
    }

    @Test fun damagedHolderTrailerDropsTheNameOnly() {
        val w = lines[0].toMutableList()
        val start = EnemyThreat.row(1) * 64
        w[start + 5] = w[start + 5] xor 1
        val enemies = WirePixels(w, 1, threatRows = true).decode()!!.enemies!!
        assertEquals(EnemyThreat.HOLDER_OTHER, enemies.slot(3)!!.holder)
        assertEquals("", enemies.slot(3)!!.holderName)
        assertEquals(3, enemies.slot(1)!!.threatStatus)
    }

    @Test fun fillAndCellHelpers() {
        assertEquals(EnemyThreat.UNKNOWN, EnemyThreat.codeFromFill(-1f))
        assertEquals(EnemyThreat.UNKNOWN, EnemyThreat.codeFromFill(0f))
        assertEquals(EnemyThreat.STATUS_0, EnemyThreat.codeFromFill(.26f))
        assertEquals(EnemyThreat.STATUS_0 + 1, EnemyThreat.codeFromFill(.48f))
        assertEquals(EnemyThreat.STATUS_0 + 2, EnemyThreat.codeFromFill(.77f))
        assertEquals(EnemyThreat.STATUS_3, EnemyThreat.codeFromFill(1f))
        assertEquals(EnemyThreat.HOLDER_OTHER, EnemyThreat.holderFromCells(List(6) { false }))
        assertEquals(EnemyThreat.HOLDER_PET, EnemyThreat.holderFromCells(List(6) { it == 5 }))
        assertEquals(EnemyThreat.HOLDER_UNKNOWN, EnemyThreat.holderFromCells(List(6) { it < 2 }))
        // The threat region sits right below the party strips.
        assertEquals(PartyWire.stripRow(PartyWire.start(1)) + PartyWire.STRIP_ROWS, EnemyThreat.row(1))
    }

    private fun slot(code: Int, attacked: Boolean = false, holder: Int = 0, name: String = "") =
        EnemySlot(1, true, false, false, true, 0, 1, code, attacked, holder, name)

    @Test fun defaultColoursAreGreenYellowOrangeRed() {
        val colors = RadialMenu.DEFAULT_THREAT_COLORS
        assertArrayEquals(intArrayOf(0xFF22C55E.toInt(), 0xFFFACC15.toInt(), 0xFFF97316.toInt(), 0xFFEF4444.toInt()), colors)
        fun bg(code: Int) = EnemyThreatLook.of(true, colors, slot(code), false, ::party)!!.background
        assertEquals(0xFFEF4444.toInt() and 0xFFFFFF, bg(EnemyThreat.STATUS_3)!! and 0xFFFFFF) // stable tank: red
        assertEquals(0xFFF97316.toInt() and 0xFFFFFF, bg(EnemyThreat.STATUS_0 + 2)!! and 0xFFFFFF) // insecure: orange
        assertEquals(0xFFFACC15.toInt() and 0xFFFFFF, bg(EnemyThreat.STATUS_0 + 1)!! and 0xFFFFFF) // high, not tanking: yellow
        assertEquals(0xFF22C55E.toInt() and 0xFFFFFF, bg(EnemyThreat.STATUS_0)!! and 0xFFFFFF) // low: green
        // Not on the table or unknown keeps the menu's own background.
        assertNull(bg(EnemyThreat.NOT_ON_TABLE)); assertNull(bg(EnemyThreat.UNKNOWN))
    }

    @Test fun lookCarriesGlowCaptionAndHonoursTheSwitch() {
        val colors = RadialMenu.DEFAULT_THREAT_COLORS
        val look = EnemyThreatLook.of(true, colors, slot(EnemyThreat.STATUS_3, true, EnemyThreat.HOLDER_PLAYER), false, ::party)!!
        assertTrue(look.glow); assertEquals("我", look.holder)
        val active = EnemyThreatLook.of(true, colors, slot(EnemyThreat.STATUS_3), true, ::party)!!
        assertNotEquals(look.background, active.background)
        assertEquals("队友名3", EnemyThreatLook.of(true, colors, slot(1, holder = 3), false, ::party)!!.holder)
        assertEquals("老鹰", EnemyThreatLook.of(true, colors, slot(1, holder = EnemyThreat.HOLDER_OTHER, name = "老鹰"), false, ::party)!!.holder)
        assertNull(EnemyThreatLook.of(true, colors, slot(1, holder = EnemyThreat.HOLDER_NOBODY), false, ::party)!!.holder)
        assertNull(EnemyThreatLook.of(false, colors, slot(EnemyThreat.STATUS_3, true), false, ::party))
        assertNull(EnemyThreatLook.of(true, colors, null, false, ::party))
        // A custom colour is used as configured.
        val custom = colors.clone().also { it[3] = 0xFF3B82F6.toInt() }
        assertEquals(0x3B82F6, EnemyThreatLook.of(true, custom, slot(EnemyThreat.STATUS_3), false, ::party)!!.background!! and 0xFFFFFF)
        // Glow colour stays apart from every default state colour.
        assertTrue(colors.none { it == EnemyThreatLook.GLOW })
    }

    @Test fun menuThreatSettingsRoundTrip() {
        val menu = RadialMenu().apply { isNearbyEnemies = true }
        assertTrue(menu.isThreatDisplay && menu.usesThreat())
        val plain = menu.toJSONObject()
        assertFalse(plain.has("threatDisplay") || plain.has("threatColors"))
        assertArrayEquals(RadialMenu.DEFAULT_THREAT_COLORS, RadialMenu.fromJSONObject(plain).threatColors)
        menu.setThreatColor(1, 0x123456)
        menu.isThreatDisplay = false
        val saved = RadialMenu.fromJSONObject(JSONObject(menu.toJSONObject().toString()))
        assertFalse(saved.isThreatDisplay || saved.usesThreat())
        assertEquals(0xFF123456.toInt(), saved.getThreatColor(1))
        assertEquals(RadialMenu.DEFAULT_THREAT_COLORS[3], saved.getThreatColor(3))
        // Hand-written colours: #RRGGBB, #AARRGGBB; junk is ignored.
        val json = JSONObject("""{"nearbyEnemies":true,"threatColors":["#00FF00","#80FF0000","zz"]}""")
        val parsed = RadialMenu.fromJSONObject(json)
        assertEquals(0xFF00FF00.toInt(), parsed.getThreatColor(0))
        assertEquals(0xFFFF0000.toInt(), parsed.getThreatColor(1)) // always opaque
        assertEquals(RadialMenu.DEFAULT_THREAT_COLORS[2], parsed.getThreatColor(2))
        // Static enemy slots use threat too; a menu without enemies does not.
        val slots = RadialMenu().apply { addSlot(RadialMenu.Slot().apply { enemyIndex = 2 }) }
        assertTrue(slots.usesThreat())
        assertFalse(RadialMenu().apply { addSlot(RadialMenu.Slot()) }.usesThreat())
    }

    @Test fun addonConfigAsksForThreatAndTheRoster() {
        val lua = ActionBarAddon.slotsLua(listOf(1), sortedMapOf(1 to null), threat = true)
        assertTrue(lua, lua.contains("threat=true") && lua.contains("ns.party = true"))
        val off = ActionBarAddon.slotsLua(listOf(1), sortedMapOf(1 to null))
        assertFalse(off.contains("threat") || off.contains("ns.party"))
        // Without enemy numbers there is nothing to show threat on.
        assertFalse(ActionBarAddon.slotsLua(listOf(1), sortedMapOf(), threat = true).contains("threat"))
        val profile = JSONObject().put("radialMenus", org.json.JSONArray().put(RadialMenu().apply { isNearbyEnemies = true }.toJSONObject()))
        assertTrue(ActionBarAddon.collectThreat(profile))
        val disabled = RadialMenu().apply { isNearbyEnemies = true; isThreatDisplay = false }
        assertFalse(ActionBarAddon.collectThreat(JSONObject().put("radialMenus", org.json.JSONArray().put(disabled.toJSONObject()))))
    }
}
