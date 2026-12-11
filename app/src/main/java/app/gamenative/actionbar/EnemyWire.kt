package app.gamenative.actionbar

/** Nameplate classification as sent by the addon: normal, elite, rare, rare elite, world boss, trivial. */
internal data class EnemySlot(val index: Int, val exists: Boolean, val target: Boolean, val tapDenied: Boolean,
                              val inCombat: Boolean, val classification: Int, val key: Int,
                              /** Version 5 threat code (see [EnemyThreat]); a secret code is replaced by the measured state. */
                              val threatCode: Int = EnemyThreat.UNKNOWN,
                              /** The player is attacking this unit (version 5). */
                              val attackedByMe: Boolean = false,
                              /** Who this unit is attacking: a [EnemyThreat] holder code (version 5). */
                              val holder: Int = EnemyThreat.HOLDER_UNKNOWN,
                              /** Name of a holder outside the group, when the addon could read it. */
                              val holderName: String = "",
                              /** Unit level from [EnemyLabelWire]; 0 when unknown, [SKULL_LEVEL] (255) for skull/?? boss level. */
                              val level: Int = 0,
                              /** Unit display name from [EnemyLabelWire]; empty when unknown. */
                              val unitName: String = "",
                              /** True when WoW marks this enemy as an encounter/dungeon/world boss. */
                              val boss: Boolean = false,
                              /** Coarse range band 0..5 (0 = unknown, 1 = <=10yd, 2 = <=20yd, 3 = <=30yd, 4 = <=40yd, 5 = >40yd). */
                              val distanceTier: Int = 0) {
    /** The player's threat status on this unit, 0..3 as UnitThreatSituation; null when not on its table or unknown. */
    val threatStatus: Int? get() = if (threatCode in EnemyThreat.STATUS_0..EnemyThreat.STATUS_3) threatCode - EnemyThreat.STATUS_0 else null
    val skullLevel: Boolean get() = level == SKULL_LEVEL
    val isBoss: Boolean get() = boss || classification == 4 || skullLevel
    val elite: Boolean get() = classification == 1 || classification == 3 || classification == 4
    val effectiveSortLevel: Int get() = if (skullLevel) 999 else level
    /**
     * Whether the game itself has this unit under the cursor (its mouseover), from version 3; null
     * when unknown (older addon, or the answer was secret). The drawn cursor moves at once; the game
     * takes the move a few frames later, and a press before that lands where the cursor was.
     */
    val hovered: Boolean? get() = when (key) { HOVER_YES -> true; HOVER_NO -> false; else -> null }

    companion object {
        const val HOVER_NO = 1
        const val HOVER_YES = 2
        const val SKULL_LEVEL = 255
        const val DIST_UNKNOWN = 0
        const val DIST_MELEE = 1
        const val DIST_SHORT = 2
        const val DIST_MID = 3
        const val DIST_LONG = 4
        const val DIST_FAR = 5
    }
}

/**
 * [cycleKey] is the key token of the player's "target nearest enemy" binding (0 when unknown). Enemy
 * selection presses it repeatedly, because nameplate unit tokens cannot be targeted directly.
 */
internal data class EnemyFrame(val inCombat: Boolean, val hasTarget: Boolean, val slots: List<EnemySlot>, val cycleKey: Int = 0,
                                /** The current target is the game's mouseover (version 3; false also means unknown). */
                                val targetHovered: Boolean = false,
                                /**
                                 * Steps (mod 256) on every PLAYER_TARGET_CHANGED (version 4), so a Tab press that moved the
                                 * target between two unnumbered units is still seen at once; -1 when the addon is older.
                                 */
                                val targetSeq: Int = -1,
                                /** How the game takes input (version 4); 0 when unknown. See [mouseReady]. */
                                val inputMode: Int = 0) {
    /**
     * True when the game takes the mouse as a mouse: not in gamepad mode (entered on any stick input;
     * the cursor is hidden and plates can be neither hovered nor clicked), not in mouselook or gamepad
     * free look. Null when the relay cannot tell.
     */
    val mouseReady: Boolean? get() = if (inputMode and INPUT_KNOWN == 0) null
        else inputMode and (INPUT_GAMEPAD or INPUT_MOUSELOOK or INPUT_FREELOOK) == 0

    companion object {
        const val INPUT_KNOWN = 1
        const val INPUT_GAMEPAD = 2
        const val INPUT_MOUSELOOK = 4
        const val INPUT_FREELOOK = 8
    }

    fun slot(index: Int): EnemySlot? = slots.getOrNull(index - 1)
    /** The number holding the current target, or 0 when it is none of the numbered units. */
    val targetIndex: Int get() = slots.firstOrNull { it.exists && it.target }?.index ?: 0
}

/**
 * Optional trailer after the identity region. Its own checksum keeps action and identity frames
 * from older or newer addons usable when it is missing or damaged.
 */
internal object EnemyWire {
    const val MAGIC = 0xE4A
    /**
     * Version 1 carried only flags 0..3; version 2 adds the cycle key token above bit 1; version 3
     * adds bit 11 (the target is under the cursor) and puts each number's hover state in its third word;
     * version 4 carries the target sequence (0..255) above the low four bits of the count word and the
     * game's input mode (0..15) above the low two bits of the first number's hover word; version 5
     * carries each number's threat in its value word: 16*threat code + 128*attacked + 256*holder code.
     */
    const val VERSION = 5
    private const val TARGET_HOVER_BIT = 2048
    const val MAX_SLOTS = 12
    /** Four header words, three words per slot and a checksum. */
    const val CELLS = 4 + MAX_SLOTS * 3 + 1

    fun decode(grid: WireGrid, start: Int): EnemyFrame? {
        if (!grid.fits(start + 3) || grid.word(start) != MAGIC) return null
        val version = grid.word(start + 1)
        if (version !in 1..VERSION) return null
        val word = grid.word(start + 2)
        val flags = word and 3
        val targetHovered = version >= 3 && word and TARGET_HOVER_BIT != 0
        val cycleKey = (if (version >= 3) word and (TARGET_HOVER_BIT - 1) else word) ushr 2
        val countWord = grid.word(start + 3)
        val count = if (version >= 4) countWord and 15 else countWord
        val targetSeq = if (version >= 4) countWord ushr 4 else -1
        if (cycleKey > 511 || (version == 1 && cycleKey != 0) || count !in 1..MAX_SLOTS) return null
        val end = start + 4 + count * 3
        if (!grid.fits(end)) return null
        var sum = 0
        for (pos in start until start + 4) sum = wireSum(sum, grid.word(pos))
        val slots = ArrayList<EnemySlot>(count)
        var inputMode = 0
        for (k in 1..count) {
            val base = start + 4 + (k - 1) * 3
            val value = grid.word(base)
            val number = if (version >= 5) value and 15 else value
            val threat = if (version >= 5) value ushr 4 and 7 else 0
            val attacked = version >= 5 && value and 128 != 0
            val holder = if (version >= 5) value ushr 8 else 0
            val bits = grid.word(base + 1)
            val third = grid.word(base + 2)
            // Version 4: the first number's hover word carries the input mode above its low two bits.
            val key = if (version >= 4 && k == 1) third and 3 else third
            if (version >= 4 && k == 1) inputMode = third ushr 2
            if (inputMode > 15) return null
            // The third word: a key token in version 1, reserved (0) in version 2, the hover state in version 3.
            if (number != k || threat > EnemyThreat.SECRET || holder > EnemyThreat.HOLDER_SECRET ||
                (bits and 1 == 0 && value != k) || bits >= 6 * 16 || key !in 0..511 || (version >= 3 && key > EnemySlot.HOVER_YES)) return null
            sum = wireSum(wireSum(wireSum(sum, value), bits), third)
            slots += EnemySlot(k, bits and 1 != 0, bits and 2 != 0, bits and 4 != 0, bits and 8 != 0, bits ushr 4, key,
                threat, attacked, holder)
        }
        if (sum != grid.word(end)) return null
        return EnemyFrame(flags and 1 != 0, flags and 2 != 0, slots, cycleKey, targetHovered, targetSeq, inputMode)
    }
}
