package app.gamenative.actionbar

import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import com.winlator.inputcontrols.RadialMenu
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class PartyWireTest {
    // Emitted by tools/tests/actionbar_relay.lua party mode: the player (Paladin, 80%), Aelin (Warrior, 50%),
    // a Priest with a 20-character Chinese name clipped to 16 characters, a dead Mage and an offline Evoker (90%).
    private val words = WirePixels.csv("relay-party-frame.csv").single()
    private val start = PartyWire.start(1)

    @Before fun clean() { PartySync.reset() }

    private fun frame(list: List<Int> = words) = WirePixels(list, 1).decode()!!.party
    private fun entryBase(e: Int) = start + 4 + e * PartyWire.ENTRY_CELLS
    /** Rewrites the checksum so a deliberately edited fixture stays valid. */
    private fun resum(list: MutableList<Int>): MutableList<Int> {
        var sum = 0
        for (pos in start until start + 4) sum = wireSum(sum, list[pos])
        for (e in 0 until PartyWire.ENTRIES) {
            val base = entryBase(e)
            for (pos in base until base + 4) sum = wireSum(sum, list[pos])
            for (i in 0 until list[base + 2]) sum = wireSum(sum, list[base + 4 + i])
        }
        list[start + 4 + PartyWire.ENTRIES * PartyWire.ENTRY_CELLS] = sum
        return list
    }

    @Test fun decodesNamesClassesHealthAndKeysFromLua() {
        val party = frame()!!
        assertEquals(5, party.members.size)
        val me = party.member(1)!!
        assertTrue(me.exists)
        assertEquals("鬼头大王", me.name)
        assertEquals("PALADIN", me.classToken)
        assertEquals(80, me.healthPercent)
        assertTrue(me.key > 0 && !me.dead && !me.offline)
        val aelin = party.member(2)!!
        assertEquals("Aelin", aelin.name); assertEquals("WARRIOR", aelin.classToken); assertEquals(50, aelin.healthPercent)
        // The player's own F1 is the party1 key; the others are spare chords. All distinct.
        assertEquals(BindingCombo.of(Binding.KEY_F1), ActionBarSync.keyCombo(aelin.key))
        assertEquals(5, party.members.map { it.key }.toSet().size)
        assertTrue(party.members.all { !ActionBarSync.keyCombo(it.key).isEmpty })
        val priest = party.member(3)!!
        assertEquals("长".repeat(16), priest.name)
        assertEquals(48, priest.name.toByteArray().size)
        assertEquals("PRIEST", priest.classToken); assertEquals(100, priest.healthPercent)
        val mage = party.member(4)!!
        assertTrue(mage.dead); assertEquals(0, mage.healthPercent); assertEquals("MAGE", mage.classToken)
        val evoker = party.member(5)!!
        assertTrue(evoker.offline && !evoker.dead); assertEquals("EVOKER", evoker.classToken); assertEquals(90, evoker.healthPercent)
        assertEquals(5, party.present.size)
    }

    @Test fun missingOrDamagedTrailerLeavesTheActionFrameIntact() {
        val damaged = words.toMutableList().apply { this[entryBase(1) + 4] = this[entryBase(1) + 4] xor 1 }
        val decoded = WirePixels(damaged, 1).decode()!!
        assertNull(decoded.party)
        assertNotNull(decoded.slots[1])
        assertNull(WirePixels(words.take(start), 1).decode()!!.party)
        assertNull(frame(words.toMutableList().apply { this[start + 1] = 2 }))
        assertNull(frame(words.toMutableList().apply { this[start + 2] = 4 }))
    }

    @Test fun rejectsOutOfRangeFieldsEvenWithAValidChecksum() {
        fun edited(change: (MutableList<Int>) -> Unit) = frame(resum(words.toMutableList().also(change)))
        assertNotNull(edited { })
        assertNull("class ID above 13", edited { it[entryBase(0)] = 1 + 14 * 2 })
        assertNull("health above 100", edited { it[entryBase(1) + 3] = 102 })
        assertNull("name longer than the field", edited { it[entryBase(1) + 2] = 49 })
        assertNull("key token beyond the table", edited { it[entryBase(1) + 1] = 512 })
        assertNull("zero byte inside a name", edited { it[entryBase(1) + 4] = 0 })
        assertNull("an absent member cannot carry a name", edited { it[entryBase(3)] = 0; it[entryBase(3) + 2] = 3 })
    }

    @Test fun invalidUtf8DropsOnlyTheName() {
        val broken = resum(words.toMutableList().apply { this[entryBase(1) + 4] = 0xC3; this[entryBase(1) + 5] = 0x28 })
        val party = frame(broken)!!
        assertEquals("", party.member(2)!!.name)
        assertEquals("WARRIOR", party.member(2)!!.classToken)
        assertEquals("鬼头大王", party.member(1)!!.name)
    }

    @Test fun emptyPartyFallsBackToPlayerOnlyAndGenericLabels() {
        // Solo: only the player exists, nobody is named; entries 2..5 are blank.
        val solo = resum(words.toMutableList().apply {
            for (e in 1..4) {
                val base = entryBase(e)
                this[base] = 0; this[base + 2] = 0; this[base + 3] = PartyWire.UNKNOWN_HEALTH
                for (i in 0 until 48) this[base + 4 + i] = 0
            }
        })
        val party = frame(solo)!!
        assertEquals(listOf(1), party.present.map { it.index })
        assertEquals(-1, party.member(3)!!.healthPercent)
        PartySync.update(party, 1_000)
        assertEquals("鬼头大王", PartySync.view(1, 1_100).label)
        assertEquals("队友1", PartySync.view(2, 1_100).label)
        assertEquals("队友4", PartySync.view(5, 1_100).label)
        assertEquals(listOf(1), PartySync.present(1_100).map { it.index })
        assertTrue(PartySync.binding(3, 1_100).isEmpty)
    }

    @Test fun bindingIsTheMembersOwnTargetKeyAndGoesStaleWithTheFrame() {
        val party = frame()!!
        PartySync.update(party, 10_000)
        assertEquals(BindingCombo.of(Binding.KEY_F1), PartySync.binding(2, 10_100))
        assertFalse(PartySync.binding(1, 10_100).isEmpty)
        // A stale frame never targets and never names anybody.
        assertTrue(PartySync.binding(2, 10_000 + PartySync.STALE_MS).isEmpty)
        assertNull(PartySync.member(2, 10_000 + PartySync.STALE_MS))
        assertEquals("队友1", PartySync.view(2, 10_000 + PartySync.STALE_MS).label)
        assertTrue(PartySync.present(10_000 + PartySync.STALE_MS).isEmpty())
        // A frame without the trailer keeps the previous one, which then simply goes stale.
        PartySync.update(null, 10_200)
        assertNotNull(PartySync.member(2, 10_300))
        PartySync.reset()
        assertNull(PartySync.member(2, 10_300))
    }

    @Test fun traileroffsetFollowsTheLuaLayout() {
        // Lua: partyStart = (dialRow + ceil(n/16)*8) * 64 for n > 0, else the first row after the bar header.
        assertEquals(1024, PartyWire.start(1))
        assertEquals(0, PartyWire.start(0) % 64)
        val wire = WirePixels(words, 1)
        assertEquals((wire.dialRow + 8) * 64, PartyWire.start(1))
        val full = WirePixels(List(10) { 0 }, 96)
        assertEquals((full.dialRow + 6 * 8) * 64, PartyWire.start(96))
        assertEquals(RadialMenu.MAX_PARTY_INDEX, PartyWire.ENTRIES)
    }
}
