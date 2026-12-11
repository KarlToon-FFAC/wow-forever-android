package app.gamenative.actionbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnemyLabelWireTest {
    private val slots = 1
    private val labelStart = EnemyLabelWire.start(slots)

    @Test fun applyMergesLevelAndNameOntoSlots() {
        val frame = EnemyFrame(false, false, listOf(
            EnemySlot(1, true, false, false, false, 0, 1),
            EnemySlot(2, true, false, false, false, 0, 1),
        ))
        val labels = mapOf(1 to EnemyLabelWire.Label(42, "狼"), 2 to EnemyLabelWire.Label(0, "甲虫"))
        val merged = EnemyLabelWire.apply(frame, labels)!!
        assertEquals(42, merged.slot(1)!!.level)
        assertEquals("狼", merged.slot(1)!!.unitName)
        assertEquals(0, merged.slot(2)!!.level)
        assertEquals("甲虫", merged.slot(2)!!.unitName)
    }

    @Test fun decodeRoundTripKeepsChineseInstanceTrashNamesWithLevels() {
        val words = paddedEnemyWords()
        writeLabels(words, listOf(
            18 to "迪菲亚匪徒",
            20 to "矿工",
            0 to "",
        ))
        val enemies = WirePixels(words, slots, extraRows = labelExtraRows(), threatRows = true).decode()!!.enemies!!
        assertEquals(18, enemies.slot(1)!!.level)
        assertEquals("迪菲亚匪徒", enemies.slot(1)!!.unitName)
        assertEquals(20, enemies.slot(2)!!.level)
        assertEquals("矿工", enemies.slot(2)!!.unitName)
        assertEquals(0, enemies.slot(3)!!.level)
        assertEquals("", enemies.slot(3)!!.unitName)
    }

    @Test fun corruptNameBytesKeepLevelInsteadOfDroppingWholeTrailer() {
        val words = paddedEnemyWords()
        // Entry 1: level 15, claimed size 3, but a zero inside the name bytes.
        var sum = 0
        var pos = labelStart
        fun emit(v: Int) { ensure(words, pos); words[pos] = v; sum = wireSum(sum, v); pos++ }
        emit(EnemyLabelWire.MAGIC); emit(EnemyLabelWire.VERSION); emit(EnemyLabelWire.ENTRIES); emit(0)
        emit(15); emit(3); emit(0xE8); emit(0); emit(0xA1)
        for (i in 3 until EnemyLabelWire.NAME_BYTES) emit(0)
        for (e in 1 until EnemyLabelWire.ENTRIES) {
            emit(0); emit(0)
            repeat(EnemyLabelWire.NAME_BYTES) { emit(0) }
        }
        ensure(words, pos); words[pos] = sum
        val enemies = WirePixels(words, slots, extraRows = labelExtraRows(), threatRows = true).decode()!!.enemies!!
        assertEquals(15, enemies.slot(1)!!.level)
        assertEquals("", enemies.slot(1)!!.unitName)
        // Trailer still applied (other slots present with defaults from empty entries).
        assertNotNull(enemies.slot(2))
    }

    @Test fun emptyNameWithLevelStillPublishesLevelOnly() {
        val words = paddedEnemyWords()
        writeLabels(words, listOf(42 to ""))
        val enemies = WirePixels(words, slots, extraRows = labelExtraRows(), threatRows = true).decode()!!.enemies!!
        assertEquals(42, enemies.slot(1)!!.level)
        assertEquals("", enemies.slot(1)!!.unitName)
    }

    @Test fun decodesSpaceSeparatedNamesBossFlagSkullLevelAndDistanceTiers() {
        val words = paddedEnemyWords()
        // Entry 1: Lv.24 dungeon Boss "巴基尔 斯瑞德" at melee distance (tier 1) -> 24 + 256 + 1*512
        // Entry 2: Skull-level Boss "卡姆 深怒" at mid distance (tier 3) -> 255 + 256 + 3*512
        // Entry 3: Lv.23 trash "迪菲亚 巫师" at far distance (tier 5) -> 23 + 0 + 5*512
        writeLabels(
            words,
            listOf(
                (24 + 256 + EnemySlot.DIST_MELEE * 512) to "巴基尔 斯瑞德",
                (EnemySlot.SKULL_LEVEL + 256 + EnemySlot.DIST_MID * 512) to "卡姆 深怒",
                (23 + EnemySlot.DIST_FAR * 512) to "迪菲亚 巫师",
            ),
        )
        val enemies = WirePixels(words, slots, extraRows = labelExtraRows(), threatRows = true).decode()!!.enemies!!
        val boss1 = enemies.slot(1)!!
        assertEquals(24, boss1.level)
        assertEquals("巴基尔 斯瑞德", boss1.unitName)
        assertTrue(boss1.isBoss)
        org.junit.Assert.assertFalse(boss1.skullLevel)
        assertEquals(EnemySlot.DIST_MELEE, boss1.distanceTier)

        val boss2 = enemies.slot(2)!!
        assertEquals(EnemySlot.SKULL_LEVEL, boss2.level)
        assertTrue(boss2.skullLevel)
        assertTrue(boss2.isBoss)
        assertEquals(999, boss2.effectiveSortLevel)
        assertEquals("卡姆 深怒", boss2.unitName)
        assertEquals(EnemySlot.DIST_MID, boss2.distanceTier)

        val mob3 = enemies.slot(3)!!
        assertEquals(23, mob3.level)
        org.junit.Assert.assertFalse(mob3.isBoss)
        assertEquals("迪菲亚 巫师", mob3.unitName)
        assertEquals(EnemySlot.DIST_FAR, mob3.distanceTier)
    }

    /** Base enemy fixture padded far enough for the label trailer under threat rows. */
    private fun paddedEnemyWords(): MutableList<Int> {
        val base = WirePixels.csv("relay-enemy-frame.csv").single().toMutableList()
        while (base.size < labelStart + EnemyLabelWire.CELLS) base.add(0)
        return base
    }

    private fun labelExtraRows(): Int =
        ((labelStart + EnemyLabelWire.CELLS) / WireGrid.COLUMNS + 2) * 2

    private fun ensure(words: MutableList<Int>, index: Int) {
        while (words.size <= index) words.add(0)
    }

    private fun writeLabels(words: MutableList<Int>, labels: List<Pair<Int, String>>) {
        var sum = 0
        var pos = labelStart
        fun emit(v: Int) { ensure(words, pos); words[pos] = v; sum = wireSum(sum, v); pos++ }
        emit(EnemyLabelWire.MAGIC)
        emit(EnemyLabelWire.VERSION)
        emit(EnemyLabelWire.ENTRIES)
        emit(0)
        for (e in 0 until EnemyLabelWire.ENTRIES) {
            val (level, name) = if (e < labels.size) labels[e] else 0 to ""
            val bytes = name.toByteArray(Charsets.UTF_8)
            require(bytes.size <= EnemyLabelWire.NAME_BYTES)
            emit(level)
            emit(bytes.size)
            for (i in 0 until EnemyLabelWire.NAME_BYTES) {
                emit(if (i < bytes.size) bytes[i].toInt() and 0xff else 0)
            }
        }
        ensure(words, pos)
        words[pos] = sum
        assertTrue(pos == labelStart + EnemyLabelWire.CELLS - 1)
    }
}
