package app.gamenative.actionbar

import com.winlator.inputcontrols.BindingCombo
import org.junit.Assert.*
import org.junit.Test

class EnemyWireTest {
    // Emitted by tools/tests/actionbar_relay.lua enemy mode: nameplate2 (hostile, elite, targeted) is #1,
    // nameplate14, nameplate23 (neutral) and nameplate30 (neutral, restricted UnitCanAttack) are #2..#4.
    private val words = WirePixels.csv("relay-enemy-frame.csv").single()
    private val enemyStart = 24 + 7 + 1 + ActionBarWire.IDENTITY_CELLS

    @Test fun decodesNumberedEnemiesTargetAndKeysFromLua() {
        val frame = WirePixels(words, 1).decode()!!
        val enemies = frame.enemies!!
        assertTrue(enemies.inCombat && enemies.hasTarget)
        assertEquals(12, enemies.slots.size)
        val first = enemies.slot(1)!!
        assertTrue(first.exists && first.target && first.inCombat && first.elite && !first.tapDenied)
        assertEquals(List(4) { true } + List(8) { false }, enemies.slots.map { it.exists })
        assertEquals((1..4).toList(), EnemySync.run { reset(); update(enemies, 0); nearby(1).map { it.index } })
        EnemySync.reset()
        val keys = enemies.slots.take(4).map { it.key }
        assertTrue(keys.all { it in 1..511 } && keys.toSet().size == 4)
        // Free numbers carry no key, so a stale number can never fire a binding.
        assertTrue(enemies.slots.drop(4).all { it.key == 0 })
        // Targeting keys never collide with the action or tooltip keys of the same frame.
        val action = frame.slots[1]!!
        assertFalse(action.key in keys || action.previewKey in keys || frame.dismissKey in keys)
        assertNull(enemies.slot(13))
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
        assertEquals(BindingCombo.none(), EnemySync.binding(5, 10_100))
        assertEquals(BindingCombo.none(), EnemySync.binding(13, 10_100))
        assertEquals(BindingCombo.none(), EnemySync.binding(2, 10_000 + EnemySync.STALE_MS))
        assertTrue(EnemySync.nearby(10_000 + EnemySync.STALE_MS).isEmpty())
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
