package app.gamenative.actionbar

import com.winlator.inputcontrols.BindingCombo
import org.junit.Assert.*
import org.junit.Test

class EnemyWireTest {
    // Emitted by tools/tests/actionbar_relay.lua enemy mode with nameplate2 hostile, elite and targeted.
    private val words = WirePixels.csv("relay-enemy-frame.csv").single()
    private val enemyStart = 24 + 7 + 1 + ActionBarWire.IDENTITY_CELLS

    @Test fun decodesNumberedEnemiesTargetAndKeysFromLua() {
        val frame = WirePixels(words, 1).decode()!!
        val enemies = frame.enemies!!
        assertTrue(enemies.inCombat && enemies.hasTarget)
        assertEquals(4, enemies.slots.size)
        val second = enemies.slot(2)!!
        assertTrue(second.exists && second.target && second.inCombat && second.elite && !second.tapDenied)
        assertEquals(listOf(false, true, false, false), enemies.slots.map { it.exists })
        val keys = enemies.slots.map { it.key }
        assertTrue(keys.all { it in 1..511 } && keys.toSet().size == 4)
        // Targeting keys never collide with the action or tooltip keys of the same frame.
        val action = frame.slots[1]!!
        assertFalse(action.key in keys || action.previewKey in keys || frame.dismissKey in keys)
        assertNull(enemies.slot(5))
    }

    @Test fun damagedOrMissingTrailerLeavesActionFrameIntact() {
        val damaged = words.toMutableList().apply { this[enemyStart + 4 + 3 + 1] = this[enemyStart + 4 + 3 + 1] xor 2 }
        val frame = WirePixels(damaged, 1).decode()!!
        assertNull(frame.enemies)
        assertNotNull(frame.slots[1])
        val unknownVersion = words.toMutableList().apply { this[enemyStart + 1] = 2 }
        assertNull(WirePixels(unknownVersion, 1).decode()!!.enemies)
        assertNull(WirePixels(words.take(enemyStart), 1).decode()!!.enemies)
    }

    @Test fun bindingOnlyForLiveFreshEnemies() {
        EnemySync.reset()
        val enemies = WirePixels(words, 1).decode()!!.enemies!!
        EnemySync.update(enemies, 10_000)
        val combo = EnemySync.binding(2, 10_100)
        assertFalse(combo.isEmpty)
        assertEquals(ActionBarSync.keyCombo(enemies.slot(2)!!.key), combo)
        assertEquals(BindingCombo.none(), EnemySync.binding(1, 10_100))
        assertEquals(BindingCombo.none(), EnemySync.binding(13, 10_100))
        assertEquals(BindingCombo.none(), EnemySync.binding(2, 10_000 + EnemySync.STALE_MS))
        // A frame without the trailer keeps the last one, which then simply goes stale.
        EnemySync.update(null, 10_200)
        assertFalse(EnemySync.binding(2, 10_300).isEmpty)
        EnemySync.reset()
        assertTrue(EnemySync.binding(2, 10_300).isEmpty)
    }

    @Test fun paletteGivesEachNumberItsOwnOpaqueColour() {
        val colours = (1..12).map(EnemyPalette::color)
        assertEquals(12, colours.toSet().size)
        assertTrue(colours.all { it ushr 24 == 255 })
        assertEquals(0xFFFFD60A.toInt(), EnemyPalette.color(1))
    }
}
