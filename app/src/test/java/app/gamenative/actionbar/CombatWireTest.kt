package app.gamenative.actionbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.IntBuffer

class CombatWireTest {

    private fun baseActionWords(beat: Int = 7): MutableList<Int> {
        val words = ArrayList<Int>(4000)
        // v1 header: signature (5, 2, 1, 6) + 16-level ramp
        words.add(0xF0F); words.add(0x0F0); words.add(0x00F); words.add(0xFF0)
        for (n in 0..15) words.add((n shl 8) or (n shl 4) or n)
        // Action frame with 0 slots (previews bit = 128)
        val header = 128
        val dismissKey = 0
        var sum = wireSum(beat, header)
        sum = wireSum(sum, dismissKey)
        words.add(beat)
        words.add(header)
        words.add(dismissKey)
        words.add(sum)
        words.add(0x0FF) // tail signature 3 (cyan)
        return words
    }

    private fun writeCombatTrailer(
        words: MutableList<Int>,
        slotCount: Int,
        flags: Int,
        auraHeader: Int,
        playerHp: Int,
        playerPower: Int,
        targetHp: Int,
        secondary: Int,
        auras: List<WireAura>,
        corruptChecksum: Boolean = false,
    ) {
        val start = CombatWire.start(slotCount)
        while (words.size < start + CombatWire.CELLS) words.add(0)
        var pos = start
        var sum = 0
        fun put(v: Int) {
            words[pos++] = v
            sum = wireSum(sum, v)
        }
        put(CombatWire.MAGIC)
        put(CombatWire.VERSION)
        put(flags)
        put(auraHeader)
        put(playerHp)
        put(playerPower)
        put(targetHp)
        put(secondary)
        for (i in 0 until CombatWire.AURA_SLOTS) {
            val a = auras.getOrNull(i)
            if (a != null) {
                put((a.spellId ushr 12) and 0xFFF)
                put(a.spellId and 0xFFF)
                put(a.nameHash and 0xFFF)
                val bucket = when {
                    a.remainingSeconds == -1 -> 0
                    a.remainingSeconds == -2 -> 31
                    else -> CombatWire.encodeDurationBucket(a.remainingSeconds.toFloat())
                }
                val meta = (a.kind.wireId and 3) or ((a.stacks and 31) shl 2) or ((bucket and 31) shl 7)
                put(meta)
            } else {
                put(0); put(0); put(0); put(0)
            }
        }
        words[pos] = if (corruptChecksum) (sum + 1) % 4093 else sum
    }

    @Test
    fun decodesReadableVitalsAndAuras() {
        val words = baseActionWords(beat = 11)
        val buffHash = CombatWire.nameHash12("奥术智慧")
        val debuffHash = CombatWire.nameHash12("Shadow Word: Pain")
        val flags = 1 or 2 or 4 or 32 or (PowerType.ENERGY.wireId shl 7)
        val auras = listOf(
            WireAura(AuraKind.PLAYER_BUFF, spellId = 1459, nameHash = buffHash, stacks = 0, remainingSeconds = -1),
            WireAura(AuraKind.PLAYER_DEBUFF, spellId = 112233, nameHash = 42, stacks = 3, remainingSeconds = 12),
            WireAura(AuraKind.TARGET_DEBUFF, spellId = 589, nameHash = debuffHash, stacks = 1, remainingSeconds = 18),
        )
        writeCombatTrailer(
            words = words,
            slotCount = 0,
            flags = flags,
            auraHeader = 2 + (1 shl 5),
            playerHp = 78,
            playerPower = 65,
            targetHp = 42,
            secondary = 4 or (5 shl 6), // 4/5 combo points
            auras = auras,
        )

        val extraRows = (CombatWire.stripRow(0) + 2) * 2
        val frame = WirePixels(words, slots = 0, extraRows = extraRows).decode()
        assertNotNull(frame)
        val c = frame!!.combat
        assertNotNull(c)
        assertTrue(c!!.inCombat)
        assertTrue(c.hasTarget)
        assertTrue(c.targetCanAttack)
        assertFalse(c.targetDead)
        assertFalse(c.playerDead)
        assertTrue(c.playerCasting)
        assertFalse(c.aurasSecret)
        assertEquals(PowerType.ENERGY, c.powerType)
        assertEquals(78, c.playerHpPercent)
        assertFalse(c.playerHpMeasured)
        assertEquals(65, c.playerPowerPercent)
        assertFalse(c.playerPowerMeasured)
        assertEquals(42, c.targetHpPercent)
        assertFalse(c.targetHpMeasured)
        assertEquals(4, c.secondaryPower)
        assertEquals(5, c.secondaryPowerMax)

        assertEquals(1, c.playerBuffs.size)
        assertEquals(1459, c.playerBuffs[0].spellId)
        assertEquals(buffHash, c.playerBuffs[0].nameHash)
        assertEquals(-1, c.playerBuffs[0].remainingSeconds)

        assertEquals(1, c.playerDebuffs.size)
        assertEquals(3, c.playerDebuffs[0].stacks)
        assertEquals(12, c.playerDebuffs[0].remainingSeconds)

        assertEquals(1, c.targetDebuffs.size)
        assertEquals(589, c.targetDebuffs[0].spellId)
        assertEquals(debuffHash, c.targetDebuffs[0].nameHash)
        assertEquals(18, c.targetDebuffs[0].remainingSeconds)
    }

    @Test
    fun fallsBackToStatusBarStripsWhenVitalsAreSecret() {
        val words = baseActionWords(beat = 12)
        val flags = 1 or 2 or 4 or 64 or (PowerType.MANA.wireId shl 7)
        writeCombatTrailer(
            words = words,
            slotCount = 0,
            flags = flags,
            auraHeader = 0,
            playerHp = CombatWire.UNKNOWN_PERCENT,
            playerPower = CombatWire.UNKNOWN_PERCENT,
            targetHp = CombatWire.UNKNOWN_PERCENT,
            secondary = 0,
            auras = emptyList(),
        )
        val stripRow = CombatWire.stripRow(0)
        val wp = WirePixels(words, slots = 0, extraRows = (stripRow + 4) * 2)
        // Paint legacy 64x2 white-on-black StatusBar strips at combat strip row (0: HP 50%, 1: Power 80%, 2: Target 25%)
        fun drawStrip(idx: Int, fill: Float) {
            val x0 = idx % 4 * 64
            val y0 = (stripRow + idx / 4) * 2
            val lit = fill * 60f
            for (y in y0..y0 + 1) for (x in 0 until 64) {
                val p = x - 2
                val lv = if (p < 0 || p >= 60) 0f else (lit - p).coerceIn(0f, 1f)
                val c = (lv * 255f + 0.5f).toInt()
                wp.pixels.put(y * WirePixels.STRIDE + x0 + x, (c shl 16) or (c shl 8) or c)
            }
        }
        drawStrip(0, 0.50f)
        drawStrip(1, 0.80f)
        drawStrip(2, 0.25f)

        val c = wp.decode()!!.combat!!
        assertTrue(c.aurasSecret)
        assertEquals(50, c.playerHpPercent)
        assertTrue(c.playerHpMeasured)
        assertEquals(80, c.playerPowerPercent)
        assertTrue(c.playerPowerMeasured)
        assertEquals(25, c.targetHpPercent)
        assertTrue(c.targetHpMeasured)
    }

    @Test
    fun corruptCombatChecksumStillKeepsActionFrameValid() {
        val words = baseActionWords(beat = 15)
        writeCombatTrailer(
            words = words,
            slotCount = 0,
            flags = 1,
            auraHeader = 0,
            playerHp = 100,
            playerPower = 100,
            targetHp = CombatWire.NO_TARGET_PERCENT,
            secondary = 0,
            auras = emptyList(),
            corruptChecksum = true,
        )
        val frame = WirePixels(words, slots = 0, extraRows = (CombatWire.stripRow(0) + 2) * 2).decode()
        assertNotNull(frame)
        assertEquals(15, frame!!.heartbeat)
        assertNull(frame.combat)
    }

    @Test
    fun backwardsCompatibleWithoutCombatTrailer() {
        val words = baseActionWords(beat = 19)
        val frame = WirePixels(words, slots = 0).decode()
        assertNotNull(frame)
        assertEquals(19, frame!!.heartbeat)
        assertNull(frame.combat)
    }

    @Test
    fun nameHash12IsCaseInsensitiveAndDeterministic() {
        assertEquals(0, CombatWire.nameHash12(""))
        assertEquals(0, CombatWire.nameHash12("   "))
        assertEquals(CombatWire.nameHash12("Shadow Word: Pain"), CombatWire.nameHash12("  shadow word: pain "))
        val zh = CombatWire.nameHash12("真言术：盾")
        assertTrue(zh in 1..4092)
        assertEquals(zh, CombatWire.nameHash12("真言术：盾"))
    }
}
