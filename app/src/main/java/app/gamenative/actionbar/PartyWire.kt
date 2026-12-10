package app.gamenative.actionbar

/**
 * One roster entry as relayed by the addon. [index] is the radial party number: 1 is the player and
 * 2..5 are party1..party4. [healthPercent] is 0..100, or -1 while the client does not let the addon read it.
 * [key] is the key token of the player's own TARGETSELF / TARGETPARTYMEMBERn binding (0 when none).
 */
internal data class PartyMember(
    val index: Int, val exists: Boolean, val classId: Int, val dead: Boolean, val offline: Boolean,
    val key: Int, val name: String, val healthPercent: Int,
    /** True when [healthPercent] was measured from the pixel strip (the client hid the numbers). */
    val healthMeasured: Boolean = false,
    /** Member's own threat status 0..3 from UnitThreatSituation(unit), or -1 when none/unknown. */
    val threatStatus: Int = -1,
    /** True when this member is the player's current target (`UnitIsUnit(unit, "target")`). */
    val targeted: Boolean = false,
) {
    /** Class token ("WARRIOR"...), or an empty string while the class is unknown. */
    val classToken: String get() = PartyClasses.token(classId)
}

internal data class PartyFrame(val members: List<PartyMember>) {
    fun member(index: Int): PartyMember? = members.getOrNull(index - 1)
    /** The player and every party member that exists, in radial number order. */
    val present: List<PartyMember> get() = members.filter { it.exists }
}

/**
 * Party trailer, drawn by the addon below the last progress dial so no older offset moves. Its own
 * checksum keeps action, identity and enemy frames usable when it is missing or damaged.
 * Layout: magic, version, entry count, reserved, then per entry bits (1 exists, 2*classID in bits 1-4,
 * 32 dead or ghost, 64 offline), key token, name length, health percent (101 unknown) and a fixed
 * 48-byte zero padded UTF-8 name, then the checksum. Below it, one 64x2 white-on-black health strip per
 * entry (four per pixel row) is driven by StatusBar widgets, which accept the secret health values of
 * combat; it is not checksummed and only read for members whose health word says "unknown".
 */
internal object PartyWire {
    const val MAGIC = 0xA47
    const val VERSION = 1
    const val ENTRIES = 5
    const val NAME_BYTES = 48
    const val UNKNOWN_HEALTH = 101
    const val ENTRY_CELLS = 4 + NAME_BYTES
    const val CELLS = 4 + ENTRIES * ENTRY_CELLS + 1
    /** Pixel rows (2 px each) taken by the strips: four strips per row. */
    const val STRIP_ROWS = (ENTRIES + 3) / 4
    /** First strip row for a trailer starting at cell [start]. */
    fun stripRow(start: Int): Int = start / WireGrid.COLUMNS + (CELLS + WireGrid.COLUMNS - 1) / WireGrid.COLUMNS

    /** First cell of the trailer for an action frame carrying [count] slots (see ActionBars.lua `partyStart`). */
    fun start(count: Int): Int {
        val enemyStart = 24 + 7 * count + 1 + ActionBarWire.IDENTITY_CELLS
        val barStart = enemyStart + EnemyWire.CELLS
        val row = if (count > 0) {
            val stripRow = (barStart + 3 + count) / WireGrid.COLUMNS + 1
            stripRow + (count + 3) / 4 + (count + 15) / 16 * 8
        } else (barStart + WireGrid.COLUMNS - 1) / WireGrid.COLUMNS
        return row * WireGrid.COLUMNS
    }

    fun decode(grid: WireGrid, start: Int): PartyFrame? {
        if (!grid.fits(start + CELLS - 1) || grid.word(start) != MAGIC) return null
        if (grid.word(start + 1) != VERSION || grid.word(start + 2) != ENTRIES || grid.word(start + 3) != 0) return null
        var sum = 0
        for (pos in start until start + 4) sum = wireSum(sum, grid.word(pos))
        val members = ArrayList<PartyMember>(ENTRIES)
        val secretTargetFlags = BooleanArray(ENTRIES)
        for (e in 0 until ENTRIES) {
            val base = start + 4 + e * ENTRY_CELLS
            val bits = grid.word(base)
            val key = grid.word(base + 1)
            val size = grid.word(base + 2)
            val health = grid.word(base + 3)
            val classId = bits ushr 1 and 15
            val exists = bits and 1 != 0
            val threatCode = bits ushr 7 and 7
            val targetedReadable = bits and 1024 != 0
            val targetedSecret = bits and 2048 != 0
            val lowBits = bits and 1023
            if (lowBits > 639 || bits > 3071 || (targetedReadable && targetedSecret) || threatCode > 4 ||
                classId > PartyClasses.LAST || key > 511 || size > NAME_BYTES ||
                (health > 100 && health != UNKNOWN_HEALTH) || (!exists && (bits != 0 || size != 0))) return null
            for (pos in base until base + 4) sum = wireSum(sum, grid.word(pos))
            val bytes = ByteArray(size)
            for (i in 0 until size) {
                val value = grid.word(base + 4 + i)
                if (value !in 1..255) return null
                bytes[i] = value.toByte()
                sum = wireSum(sum, value)
            }
            // A name that is not valid UTF-8 is dropped; the member still counts.
            val name = try { bytes.decodeToString(0, size, true) } catch (_: java.nio.charset.CharacterCodingException) { "" }
            secretTargetFlags[e] = exists && targetedSecret
            members += PartyMember(e + 1, exists, classId, bits and 32 != 0, bits and 64 != 0, key, name,
                if (health == UNKNOWN_HEALTH) -1 else health,
                threatStatus = if (threatCode in 1..4) threatCode - 1 else -1,
                targeted = exists && targetedReadable)
        }
        if (sum != grid.word(start + 4 + ENTRIES * ENTRY_CELLS)) return null
        val row = stripRow(start)
        return PartyFrame(members.mapIndexed { e, m ->
            var updated = m
            if (secretTargetFlags[e]) {
                val cellPos = start + CELLS + e
                if (grid.fits(cellPos) && grid.word(cellPos) >= 0x888) {
                    updated = updated.copy(targeted = true)
                }
            }
            if (!updated.exists || updated.healthPercent >= 0) updated
            else {
                val fill = grid.partyStripFill(e, row)
                if (fill < 0f) updated else updated.copy(healthPercent = Math.round(fill * 100f).coerceIn(0, 100), healthMeasured = true)
            }
        })
    }
}
