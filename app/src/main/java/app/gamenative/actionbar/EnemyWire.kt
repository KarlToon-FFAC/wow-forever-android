package app.gamenative.actionbar

/** Nameplate classification as sent by the addon: normal, elite, rare, rare elite, world boss, trivial. */
internal data class EnemySlot(val index: Int, val exists: Boolean, val target: Boolean, val tapDenied: Boolean,
                              val inCombat: Boolean, val classification: Int, val key: Int) {
    val elite: Boolean get() = classification == 1 || classification == 3 || classification == 4
}

internal data class EnemyFrame(val inCombat: Boolean, val hasTarget: Boolean, val slots: List<EnemySlot>) {
    fun slot(index: Int): EnemySlot? = slots.getOrNull(index - 1)
}

/**
 * Optional trailer after the identity region. Its own checksum keeps action and identity frames
 * from older or newer addons usable when it is missing or damaged.
 */
internal object EnemyWire {
    const val MAGIC = 0xE4A
    const val VERSION = 1
    const val MAX_SLOTS = 12
    /** Four header words, three words per slot and a checksum. */
    const val CELLS = 4 + MAX_SLOTS * 3 + 1

    fun decode(grid: WireGrid, start: Int): EnemyFrame? {
        if (!grid.fits(start + 3) || grid.word(start) != MAGIC || grid.word(start + 1) != VERSION) return null
        val flags = grid.word(start + 2)
        val count = grid.word(start + 3)
        if (flags > 3 || count !in 1..MAX_SLOTS) return null
        val end = start + 4 + count * 3
        if (!grid.fits(end)) return null
        var sum = 0
        for (pos in start until start + 4) sum = wireSum(sum, grid.word(pos))
        val slots = ArrayList<EnemySlot>(count)
        for (k in 1..count) {
            val base = start + 4 + (k - 1) * 3
            val number = grid.word(base)
            val bits = grid.word(base + 1)
            val key = grid.word(base + 2)
            if (number != k || bits >= 6 * 16 || key !in 0..511) return null
            sum = wireSum(wireSum(wireSum(sum, number), bits), key)
            slots += EnemySlot(k, bits and 1 != 0, bits and 2 != 0, bits and 4 != 0, bits and 8 != 0, bits ushr 4, key)
        }
        if (sum != grid.word(end)) return null
        return EnemyFrame(flags and 1 != 0, flags and 2 != 0, slots)
    }
}
