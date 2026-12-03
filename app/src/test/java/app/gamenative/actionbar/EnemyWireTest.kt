package app.gamenative.actionbar

import com.winlator.inputcontrols.BindingCombo
import org.junit.Assert.*
import org.junit.Test

class EnemyWireTest {
    // Emitted by tools/tests/actionbar_relay.lua enemy mode: nameplate2 (hostile, elite, targeted) is #1,
    // nameplate14, nameplate23 (neutral) and nameplate30 (neutral, restricted UnitCanAttack) are #2..#4.
    private val words = WirePixels.csv("relay-enemy-frame.csv").single()
    private val enemyStart = 24 + 7 + 1 + ActionBarWire.IDENTITY_CELLS

    @Test fun decodesNumberedEnemiesTargetAndCycleKeyFromLua() {
        val frame = WirePixels(words, 1).decode()!!
        val enemies = frame.enemies!!
        assertTrue(enemies.inCombat && enemies.hasTarget)
        assertEquals(12, enemies.slots.size)
        val first = enemies.slot(1)!!
        assertTrue(first.exists && first.target && first.inCombat && first.elite && !first.tapDenied)
        assertEquals(1, enemies.targetIndex)
        assertEquals(List(4) { true } + List(8) { false }, enemies.slots.map { it.exists })
        assertEquals((1..4).toList(), EnemySync.run { reset(); update(enemies, 0); nearby(1).map { it.index } })
        EnemySync.reset()
        // The fixture binds Tab to "target nearest enemy"; its token is relayed in the flags word.
        assertEquals(BindingCombo.of(com.winlator.inputcontrols.Binding.KEY_TAB), ActionBarSync.keyCombo(enemies.cycleKey))
        // Version 3: the third word is the game's hover. Nothing is under the cursor in the fixture,
        // a readable "no" for every live number and unknown for empty ones.
        assertEquals(List(4) { false as Boolean? } + List(8) { null }, enemies.slots.map { it.hovered })
        assertFalse(enemies.targetHovered)
        val action = frame.slots[1]!!
        assertFalse(enemies.cycleKey == action.previewKey || enemies.cycleKey == frame.dismissKey)
        assertNull(enemies.slot(13))
    }

    @Test fun damagedOrMissingTrailerLeavesActionFrameIntact() {
        val damaged = words.toMutableList().apply { this[enemyStart + 4 + 3 + 1] = this[enemyStart + 4 + 3 + 1] xor 2 }
        val frame = WirePixels(damaged, 1).decode()!!
        assertNull(frame.enemies)
        assertNotNull(frame.slots[1])
        val unknownVersion = words.toMutableList().apply { this[enemyStart + 1] = 5 }
        assertNull(WirePixels(unknownVersion, 1).decode()!!.enemies)
        assertNull(WirePixels(words.take(enemyStart), 1).decode()!!.enemies)
    }

    private fun resum(w: MutableList<Int>) {
        var sum = 0
        for (i in enemyStart until enemyStart + 4 + 36) sum = wireSum(sum, w[i])
        w[enemyStart + 4 + 36] = sum
    }

    @Test fun versionThreeCarriesTheGamesHoverAndKeepsTheCycleKey() {
        val w = words.toMutableList()
        val cycle = WirePixels(words, 1).decode()!!.enemies!!.cycleKey
        w[enemyStart + 2] = w[enemyStart + 2] + 2048          // the target is under the cursor
        w[enemyStart + 4 + 3 + 2] = EnemySlot.HOVER_YES        // so is #2
        resum(w)
        val enemies = WirePixels(w, 1).decode()!!.enemies!!
        assertTrue(enemies.targetHovered && enemies.inCombat && enemies.hasTarget)
        assertEquals(cycle, enemies.cycleKey)
        assertEquals(true, enemies.slot(2)!!.hovered)
        assertEquals(false, enemies.slot(1)!!.hovered)
        // A hover word out of range is damage, not data.
        w[enemyStart + 4 + 3 + 2] = 3; resum(w)
        assertNull(WirePixels(w, 1).decode()!!.enemies)
        // Version 2 had no hover: the same bit is an out-of-range key token there.
        val v2 = words.toMutableList()
        v2[enemyStart + 1] = 2; v2[enemyStart + 3] = 12
        for (k in 0 until 12) v2[enemyStart + 4 + k * 3 + 2] = 0
        resum(v2)
        val old = WirePixels(v2, 1).decode()!!.enemies!!
        assertTrue(old.slots.all { it.hovered == null } && !old.targetHovered && old.cycleKey == cycle)
        v2[enemyStart + 2] = v2[enemyStart + 2] + 2048; resum(v2)
        assertNull(WirePixels(v2, 1).decode()!!.enemies)
    }

    @Test fun versionFourCarriesTheGamesInputModeInTheFirstHoverWord() {
        val fromLua = WirePixels(words, 1).decode()!!.enemies!!
        assertEquals(0, fromLua.inputMode)
        assertNull("no input API in the fixture: unknown", fromLua.mouseReady)
        val hoverWord = enemyStart + 4 + 2
        for ((mode, ready) in listOf(EnemyFrame.INPUT_KNOWN to true,
                EnemyFrame.INPUT_KNOWN + EnemyFrame.INPUT_GAMEPAD to false,
                EnemyFrame.INPUT_KNOWN + EnemyFrame.INPUT_MOUSELOOK to false,
                EnemyFrame.INPUT_KNOWN + EnemyFrame.INPUT_FREELOOK to false,
                15 to false)) {
            val w = words.toMutableList()
            w[hoverWord] = words[hoverWord] + 4 * mode; resum(w)
            val enemies = WirePixels(w, 1).decode()!!.enemies!!
            assertEquals(12, enemies.slots.size)
            assertEquals(mode, enemies.inputMode)
            assertEquals(mode.toString(), ready, enemies.mouseReady)
            // The mode never leaks into the first number's hover state or the target sequence.
            assertEquals(fromLua.slots, enemies.slots)
            assertEquals(fromLua.targetSeq, enemies.targetSeq)
        }
        // Mode and target sequence share version 4 without overlapping.
        val both = words.toMutableList()
        both[enemyStart + 3] = 12 + 16 * 200; both[hoverWord] = words[hoverWord] + 4 * 3; resum(both)
        val e = WirePixels(both, 1).decode()!!.enemies!!
        assertEquals(200, e.targetSeq); assertEquals(3, e.inputMode); assertEquals(false, e.mouseReady)
        assertEquals(fromLua.slots, e.slots)
        // Out of range mode is damage.
        val big = words.toMutableList().apply { this[hoverWord] = words[hoverWord] + 4 * 16 }; resum(big)
        assertNull(WirePixels(big, 1).decode()!!.enemies)
        // Before version 4 the hover word is a bare hover state: a mode there is damage.
        val v3 = words.toMutableList()
        v3[enemyStart + 1] = 3; v3[enemyStart + 3] = 12; v3[hoverWord] = words[hoverWord] + 4 * 3; resum(v3)
        assertNull(WirePixels(v3, 1).decode()!!.enemies)
        // Only the first number carries it.
        val second = words.toMutableList().apply { this[hoverWord + 3] = words[hoverWord + 3] + 4 }; resum(second)
        assertNull(WirePixels(second, 1).decode()!!.enemies)
    }

    @Test fun versionOneTrailersStillDecodeWithoutACycleKey() {
        // Same layout, but the old flags word (0..3) and checksum: the cycle key is simply unknown.
        val old = words.toMutableList()
        val flags = old[enemyStart + 2] and 3
        old[enemyStart + 1] = 1; old[enemyStart + 2] = flags; old[enemyStart + 3] = 12
        var sum = 0
        for (i in enemyStart until enemyStart + 4 + 36) sum = wireSum(sum, old[i])
        old[enemyStart + 4 + 36] = sum
        val enemies = WirePixels(old, 1).decode()!!.enemies!!
        assertEquals(0, enemies.cycleKey)
        assertEquals(1, enemies.targetIndex)
        // A version 1 trailer must not carry a key token.
        val smuggled = old.toMutableList().apply { this[enemyStart + 2] = flags + 4 * 100 }
        assertNull(WirePixels(smuggled, 1).decode()!!.enemies)
    }

    @Test fun versionFourCarriesTheTargetSequenceInTheCountWord() {
        // The fixture changed target once (to nameplate2) before it was dumped.
        val enemies = WirePixels(words, 1).decode()!!.enemies!!
        assertEquals(1, enemies.targetSeq)
        assertEquals(12, enemies.slots.size)
        val w = words.toMutableList()
        w[enemyStart + 3] = 12 + 16 * 255; resum(w)
        val wrapped = WirePixels(w, 1).decode()!!.enemies!!
        assertEquals(255, wrapped.targetSeq); assertEquals(12, wrapped.slots.size)
        // Version 3 had a bare count: the sequence is unknown, and a sequence there is damage.
        val v3 = words.toMutableList().apply { this[enemyStart + 1] = 3; this[enemyStart + 3] = 12 }
        resum(v3)
        val old = WirePixels(v3, 1).decode()!!.enemies!!
        assertEquals(-1, old.targetSeq); assertEquals(1, old.targetIndex)
        v3[enemyStart + 3] = 12 + 16; resum(v3)
        assertNull(WirePixels(v3, 1).decode()!!.enemies)
        // A zero count is still invalid whatever the sequence.
        w[enemyStart + 3] = 16 * 3; resum(w)
        assertNull(WirePixels(w, 1).decode()!!.enemies)
    }

    @Test fun nearbyListsOnlyLiveFreshEnemies() {
        EnemySync.reset()
        val enemies = WirePixels(words, 1).decode()!!.enemies!!
        EnemySync.update(enemies, 10_000)
        assertEquals(listOf(1, 2, 3, 4), EnemySync.nearby(10_100).map { it.index })
        assertNull(EnemySync.slot(5, 10_100))
        assertNull(EnemySync.slot(2, 10_000 + EnemySync.STALE_MS))
        assertTrue(EnemySync.nearby(10_000 + EnemySync.STALE_MS).isEmpty())
        // A frame without the trailer keeps the last one, which then simply goes stale.
        val before = EnemySync.sequence
        EnemySync.update(null, 10_200)
        assertEquals(before, EnemySync.sequence)
        assertNotNull(EnemySync.slot(2, 10_300))
        EnemySync.reset()
        assertNull(EnemySync.slot(2, 10_300))
    }

    @Test fun paletteGivesEachNumberItsOwnOpaqueColour() {
        val colours = (1..12).map(EnemyPalette::color)
        assertEquals(12, colours.toSet().size)
        assertTrue(colours.all { it ushr 24 == 255 })
        assertEquals(0xFFFFD60A.toInt(), EnemyPalette.color(1))
    }
}
