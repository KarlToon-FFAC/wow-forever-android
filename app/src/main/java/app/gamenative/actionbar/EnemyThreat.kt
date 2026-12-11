package app.gamenative.actionbar

import kotlin.math.roundToInt

/**
 * Threat on the enemy numbers, relayed by version 5 of the enemy trailer (see "Threat" in ActionBars.lua).
 *
 * Threat codes: [UNKNOWN], [NOT_ON_TABLE], [STATUS_0]..[STATUS_3] (UnitThreatSituation 0..3) and [SECRET]
 * (the client hid the answer; the addon drew it into a strip instead). Holder codes say who the unit is
 * attacking: the player, party1..4 (codes 2..5, the same as the radial party numbers), the player's pet,
 * someone else (named through the holder trailer when the addon could read the name), nobody, or
 * [HOLDER_SECRET] (drawn into six holder cells per number).
 */
internal object EnemyThreat {
    const val UNKNOWN = 0
    const val NOT_ON_TABLE = 1
    const val STATUS_0 = 2
    const val STATUS_1 = 3
    const val STATUS_2 = 4
    const val STATUS_3 = 5
    const val SECRET = 6

    const val HOLDER_UNKNOWN = 0
    const val HOLDER_PLAYER = 1
    const val HOLDER_PARTY_FIRST = 2
    const val HOLDER_PARTY_LAST = 5
    const val HOLDER_PET = 6
    const val HOLDER_OTHER = 7
    const val HOLDER_NAMED = 8
    const val HOLDER_NOBODY = 12
    const val HOLDER_SECRET = 13

    /** Holder trailer: magic, version, name count, reserved, four (length + 36 bytes) names, checksum. */
    const val MAGIC = 0xE7B
    const val VERSION = 1
    const val NAMES = 4
    const val NAME_BYTES = 36
    const val NAME_CELLS = 4 + NAMES * (1 + NAME_BYTES) + 1
    /** Candidates per number in the holder cells: player, party1..4, pet. */
    const val CANDIDATES = 6

    /** First pixel row of the threat region for an action frame of [count] slots: below the party strips. */
    fun row(count: Int): Int = PartyWire.stripRow(PartyWire.start(count)) + PartyWire.STRIP_ROWS
    fun stripRow(count: Int): Int = row(count) + 3
    fun holderRow(count: Int): Int = row(count) + 6

    /** Names of the holder trailer, or null when it is missing or damaged. */
    fun decodeNames(grid: WireGrid, start: Int): List<String>? {
        if (!grid.fits(start + NAME_CELLS - 1) || grid.word(start) != MAGIC || grid.word(start + 1) != VERSION) return null
        val count = grid.word(start + 2)
        if (count > NAMES || grid.word(start + 3) != 0) return null
        var sum = 0
        for (pos in start until start + 4) sum = wireSum(sum, grid.word(pos))
        val names = ArrayList<String>(count)
        for (e in 0 until NAMES) {
            val base = start + 4 + e * (1 + NAME_BYTES)
            val size = grid.word(base)
            if (size > NAME_BYTES || (e >= count && size != 0)) return null
            sum = wireSum(sum, size)
            val bytes = ByteArray(size)
            for (i in 0 until size) {
                val v = grid.word(base + 1 + i)
                if (v !in 1..255) return null
                bytes[i] = v.toByte(); sum = wireSum(sum, v)
            }
            if (e < count) names += try { bytes.decodeToString(0, size, true) } catch (_: java.nio.charset.CharacterCodingException) { "" }
        }
        return if (sum == grid.word(start + NAME_CELLS - 1)) names else null
    }

    /** A measured strip fill (-1 when unreadable) as a threat code: fill (status + 1) / 4, empty = unknown. */
    fun codeFromFill(fill: Float): Int {
        if (fill < 0f) return UNKNOWN
        val status = (fill * 4f).roundToInt() - 1
        return if (status in 0..3) STATUS_0 + status else UNKNOWN
    }

    /** Holder from the lit candidate cells: exactly one lit is that unit, none lit is someone else. */
    fun holderFromCells(lit: List<Boolean>): Int = when (lit.count { it }) {
        0 -> HOLDER_OTHER
        1 -> lit.indexOf(true) + 1
        else -> HOLDER_UNKNOWN
    }

    /** Replaces secret codes and name indexes with what the strips, cells and holder trailer say. */
    fun resolve(grid: WireGrid, count: Int, frame: EnemyFrame?): EnemyFrame? {
        if (frame == null || frame.slots.none { it.threatCode == SECRET || it.holder >= HOLDER_NAMED && it.holder != HOLDER_NOBODY }) return frame
        val row = row(count)
        val names by lazy { decodeNames(grid, row * WireGrid.COLUMNS) }
        return frame.copy(slots = frame.slots.map { slot ->
            var s = slot
            if (s.threatCode == SECRET) {
                val i = s.index - 1
                s = s.copy(threatCode = codeFromFill(grid.threatStripFill(i, stripRow(count))))
            }
            when (s.holder) {
                in HOLDER_NAMED until HOLDER_NOBODY -> {
                    val name = names?.getOrNull(s.holder - HOLDER_NAMED)
                    s = s.copy(holder = HOLDER_OTHER, holderName = name.orEmpty())
                }
                HOLDER_SECRET -> {
                    val first = holderRow(count) * WireGrid.COLUMNS + (s.index - 1) * CANDIDATES
                    s = if (!grid.fits(first + CANDIDATES - 1)) s.copy(holder = HOLDER_UNKNOWN)
                        else s.copy(holder = holderFromCells(List(CANDIDATES) { grid.word(first + it) >= 0x888 }))
                }
            }
            s
        })
    }

    /** Short caption for who the unit is attacking; null when nobody or unknown. [party] names party numbers 2..5. */
    fun holderLabel(slot: EnemySlot, party: (Int) -> String): String? = when (slot.holder) {
        HOLDER_PLAYER -> "我"
        in HOLDER_PARTY_FIRST..HOLDER_PARTY_LAST -> party(slot.holder)
        HOLDER_PET -> "宠物"
        HOLDER_OTHER -> slot.holderName.trim().ifEmpty { "其他" }
        else -> null
    }
}

/**
 * How a radial enemy cell shows threat. [background] replaces the cell fill (null keeps the menu's own
 * colour: not on the threat table or unknown); [glow] marks a unit the player is attacking; [holder] is
 * the caption under the badge. Plain ARGB ints, so it runs in unit tests.
 */
internal data class EnemyThreatLook(val background: Int?, val stroke: Int, val text: Int, val glow: Boolean, val holder: String?) {
    companion object {
        /** Glow of a unit under the player's attack: sky blue, apart from the red / orange / yellow / green states and the gold target ring. */
        const val GLOW = 0xFF38BDF8.toInt()

        /**
         * [colors] are the four state colours (status 0..3). Returns null when threat display is off or the
         * enemy is absent, so the cell is drawn exactly as before.
         */
        fun of(enabled: Boolean, colors: IntArray, slot: EnemySlot?, active: Boolean, party: (Int) -> String): EnemyThreatLook? {
            if (!enabled || slot == null || !slot.exists) return null
            val status = slot.threatStatus
            val base = status?.let { colors.getOrNull(it) }?.let { PartyLook.withAlpha(it, 255) }
            val background = base?.let { PartyLook.withAlpha(if (active) PartyLook.mix(it, PartyLook.WHITE, .25f) else it, if (active) 250 else 228) }
            val stroke = when {
                background == null -> 0
                active -> PartyLook.readableOn(background)
                else -> PartyLook.mix(base, PartyLook.BLACK, .35f)
            }
            return EnemyThreatLook(background, stroke, PartyLook.WHITE, slot.attackedByMe, EnemyThreat.holderLabel(slot, party))
        }
    }
}
