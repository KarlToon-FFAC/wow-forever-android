package app.gamenative.actionbar

/**
 * Optional trailer below the threat holder cells: per-enemy unit level and UTF-8 name for the
 * nearby-enemies radial menu. Missing/damaged trailers leave [EnemySlot.level]/[EnemySlot.unitName]
 * at their defaults so older addons keep working.
 *
 * Layout: magic, version, entry count, reserved, then twelve fixed entries of
 * (level 0..255, name length, 24 zero-padded name bytes), then a checksum.
 */
internal object EnemyLabelWire {
    const val MAGIC = 0xE4C
    const val VERSION = 1
    const val NAME_BYTES = 24
    const val ENTRIES = EnemyWire.MAX_SLOTS
    const val ENTRY_CELLS = 2 + NAME_BYTES
    const val CELLS = 4 + ENTRIES * ENTRY_CELLS + 1

    data class Label(
        val level: Int,
        val name: String,
        val boss: Boolean = false,
        val distanceTier: Int = 0,
    )

    /** First cell: two pixel rows below the threat holder cells for an action frame of [count] slots. */
    fun start(count: Int): Int = (EnemyThreat.holderRow(count) + 2) * WireGrid.COLUMNS

    fun decode(grid: WireGrid, start: Int): Map<Int, Label>? {
        if (!grid.fits(start + CELLS - 1) || grid.word(start) != MAGIC || grid.word(start + 1) != VERSION) return null
        val count = grid.word(start + 2)
        if (count !in 0..ENTRIES || grid.word(start + 3) != 0) return null
        var sum = 0
        for (pos in start until start + 4) sum = wireSum(sum, grid.word(pos))
        val out = HashMap<Int, Label>(count)
        for (e in 0 until ENTRIES) {
            val base = start + 4 + e * ENTRY_CELLS
            val rawLevel = grid.word(base)
            val size = grid.word(base + 1)
            val distanceTier = rawLevel ushr 9
            if (distanceTier > EnemySlot.DIST_FAR || size > NAME_BYTES) return null
            val level = rawLevel and 0xFF
            val boss = (rawLevel and 256) != 0
            sum = wireSum(wireSum(sum, rawLevel), size)
            val bytes = ByteArray(size)
            var nameOk = size == 0 || size <= NAME_BYTES
            for (i in 0 until NAME_BYTES) {
                val v = grid.word(base + 2 + i)
                if (v > 255) return null
                if (i < size) {
                    // A zero inside the claimed name bytes used to abort the whole trailer (every
                    // enemy lost its label). Keep the level and drop only this entry's name.
                    if (v == 0) nameOk = false else if (nameOk) bytes[i] = v.toByte()
                } else if (v != 0) return null
                sum = wireSum(sum, v)
            }
            if (e < count) {
                val name = if (!nameOk || size == 0) "" else try {
                    bytes.decodeToString(0, size, true)
                } catch (_: java.nio.charset.CharacterCodingException) { "" }
                out[e + 1] = Label(level, name, boss, distanceTier)
            }
        }
        if (sum != grid.word(start + CELLS - 1)) return null
        return out
    }

    fun apply(frame: EnemyFrame?, labels: Map<Int, Label>?): EnemyFrame? {
        if (frame == null || labels.isNullOrEmpty()) return frame
        return frame.copy(slots = frame.slots.map { s ->
            val label = labels[s.index] ?: return@map s
            s.copy(
                level = label.level,
                unitName = label.name,
                boss = s.boss || label.boss,
                distanceTier = label.distanceTier,
            )
        })
    }
}
