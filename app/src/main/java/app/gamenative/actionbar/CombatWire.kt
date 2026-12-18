package app.gamenative.actionbar

/**
 * Player resource types matching WoW's UnitPowerType("player") enum values.
 */
enum class PowerType(val wireId: Int, val displayName: String) {
    MANA(0, "法力值"),
    RAGE(1, "怒气"),
    FOCUS(2, "集中值"),
    ENERGY(3, "能量"),
    COMBO_POINTS(4, "连击点"),
    RUNES(5, "符文"),
    RUNIC_POWER(6, "符文能量"),
    SOUL_SHARDS(7, "灵魂碎片"),
    LUNAR_POWER(8, "星界能量"),
    HOLY_POWER(9, "神圣能量"),
    MAELSTROM(11, "漩涡值"),
    CHI(12, "真气"),
    INSANITY(13, "狂乱值"),
    OTHER(15, "其他资源");

    companion object {
        fun fromWireId(id: Int): PowerType = entries.firstOrNull { it.wireId == id } ?: OTHER
    }
}

enum class AuraKind(val wireId: Int) {
    EMPTY(0),
    PLAYER_BUFF(1),
    PLAYER_DEBUFF(2),
    TARGET_DEBUFF(3);

    companion object {
        fun fromWireId(id: Int): AuraKind = entries.firstOrNull { it.wireId == id } ?: EMPTY
    }
}

/**
 * Compact aura entry relayed by ActionBars.lua.
 * [remainingSeconds] is -1 when permanent/no expiration, -2 when duration was hidden by combat
 * secret-value protection, or >= 0 for the decoded remaining duration bucket in seconds.
 */
data class WireAura(
    val kind: AuraKind,
    val spellId: Int,
    val nameHash: Int,
    val stacks: Int,
    val remainingSeconds: Int,
)

/**
 * Combat vitals & aura trailer relayed by ActionBars.lua.
 * Percentages are 0..100, or -1 when unknown/unreadable.
 */
data class CombatFrame(
    val inCombat: Boolean,
    val hasTarget: Boolean,
    val targetCanAttack: Boolean,
    val targetDead: Boolean,
    val playerDead: Boolean,
    val playerCasting: Boolean,
    val aurasSecret: Boolean,
    val powerType: PowerType,
    val playerHpPercent: Int,
    val playerHpMeasured: Boolean,
    val playerPowerPercent: Int,
    val playerPowerMeasured: Boolean,
    val targetHpPercent: Int,
    val targetHpMeasured: Boolean,
    val secondaryPower: Int,
    val secondaryPowerMax: Int,
    val auras: List<WireAura>,
) {
    val playerBuffs: List<WireAura> get() = auras.filter { it.kind == AuraKind.PLAYER_BUFF }
    val playerDebuffs: List<WireAura> get() = auras.filter { it.kind == AuraKind.PLAYER_DEBUFF }
    val targetDebuffs: List<WireAura> get() = auras.filter { it.kind == AuraKind.TARGET_DEBUFF }
}

/**
 * Self-checksummed combat-state trailer appended below [EnemyLabelWire] so no older wire offset
 * moves. Carries player HP, player primary & secondary resource, target HP, combat/casting flags,
 * and up to 24 compact Buff/Debuff aura entries (12 player buffs, 6 player debuffs, 6 target debuffs).
 *
 * When WoW 1.60.1 combat protection hides UnitHealth / UnitPower as secret values, the Lua addon
 * writes [UNKNOWN_PERCENT] (101) and drives StatusBar strips (combat strips 0..2), which are
 * measured here just like [PartyWire] health strips.
 */
internal object CombatWire {
    const val MAGIC = 0xC0B
    const val VERSION = 1
    const val UNKNOWN_PERCENT = 101
    const val NO_TARGET_PERCENT = 102
    const val AURA_SLOTS = 24
    const val AURA_WORDS = 4
    const val HEADER_WORDS = 4
    const val VITALS_WORDS = 4
    const val CELLS = HEADER_WORDS + VITALS_WORDS + AURA_SLOTS * AURA_WORDS + 1 // 105
    const val STRIP_COUNT = 3 // 0: player HP, 1: player power, 2: target HP

    /** Duration buckets for 5-bit remaining field (1..30). 0 = permanent, 31 = secret/unknown. */
    private val BUCKET_SECONDS = intArrayOf(
        -1, // 0: permanent / no expiration
        1, 2, 3, 4, 5, 6, 7, 8, 9, 10,
        11, 12, 13, 14, 15, 16, 17, 18, 19, 20,
        25, 30, 40, 50, 60,
        90, 120, 180, 300, 600,
        -2, // 31: secret/unknown
    )

    fun decodeDurationBucket(bucket: Int): Int =
        BUCKET_SECONDS.getOrElse(bucket.coerceIn(0, 31)) { -2 }

    fun encodeDurationBucket(remainingSeconds: Float?): Int {
        if (remainingSeconds == null) return 31
        if (remainingSeconds <= 0f) return 0
        val sec = remainingSeconds.toInt().coerceAtLeast(1)
        if (sec <= 20) return sec
        return when {
            sec <= 25 -> 21
            sec <= 30 -> 22
            sec <= 40 -> 23
            sec <= 50 -> 24
            sec <= 60 -> 25
            sec <= 90 -> 26
            sec <= 120 -> 27
            sec <= 180 -> 28
            sec <= 300 -> 29
            else -> 30
        }
    }

    /**
     * Exact 12-bit rolling hash shared with ActionBars.lua `CB.hashName`.
     * Trims whitespace, lowercases ASCII A-Z, hashes UTF-8 bytes with mod 4093. Returns 0 for blank.
     */
    fun nameHash12(name: String): Int {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return 0
        val bytes = trimmed.toByteArray(Charsets.UTF_8)
        var h = 17
        for (raw in bytes) {
            var b = raw.toInt() and 0xFF
            if (b in 65..90) b += 32
            h = (h * 31 + b) % 4093
        }
        return if (h == 0) 1 else h
    }

    /** First logical row (64-cell rows) below [EnemyLabelWire]. */
    fun row(slotCount: Int): Int =
        EnemyThreat.holderRow(slotCount) + 2 + (EnemyLabelWire.CELLS + WireGrid.COLUMNS - 1) / WireGrid.COLUMNS

    /** First logical cell index for an action frame carrying [slotCount] slots. */
    fun start(slotCount: Int): Int = row(slotCount) * WireGrid.COLUMNS

    /** First legacy v1 strip row below the combat trailer cells. */
    fun stripRow(slotCount: Int): Int =
        row(slotCount) + (CELLS + WireGrid.COLUMNS - 1) / WireGrid.COLUMNS

    fun decode(grid: WireGrid, slotCount: Int): CombatFrame? {
        val start = start(slotCount)
        if (!grid.fits(start + CELLS - 1) || grid.word(start) != MAGIC) return null
        if (grid.word(start + 1) != VERSION) return null
        val statusFlags = grid.word(start + 2)
        val auraHeader = grid.word(start + 3)
        var sum = 0
        for (pos in start until start + HEADER_WORDS) sum = wireSum(sum, grid.word(pos))

        val rawPlayerHp = grid.word(start + 4)
        val rawPlayerPower = grid.word(start + 5)
        val rawTargetHp = grid.word(start + 6)
        val rawSecondary = grid.word(start + 7)
        sum = wireSum(wireSum(wireSum(wireSum(sum, rawPlayerHp), rawPlayerPower), rawTargetHp), rawSecondary)
        if (rawPlayerHp > UNKNOWN_PERCENT || rawPlayerPower > UNKNOWN_PERCENT || rawTargetHp > NO_TARGET_PERCENT) {
            return null
        }

        val auras = ArrayList<WireAura>(AURA_SLOTS)
        for (i in 0 until AURA_SLOTS) {
            val base = start + HEADER_WORDS + VITALS_WORDS + i * AURA_WORDS
            val hi = grid.word(base)
            val lo = grid.word(base + 1)
            val nameHash = grid.word(base + 2)
            val meta = grid.word(base + 3)
            sum = wireSum(wireSum(wireSum(wireSum(sum, hi), lo), nameHash), meta)

            val kind = AuraKind.fromWireId(meta and 3)
            if (kind != AuraKind.EMPTY) {
                val spellId = (hi shl 12) or lo
                val stacks = (meta ushr 2) and 31
                val durationBucket = (meta ushr 7) and 31
                auras.add(
                    WireAura(
                        kind = kind,
                        spellId = spellId,
                        nameHash = nameHash,
                        stacks = stacks,
                        remainingSeconds = decodeDurationBucket(durationBucket),
                    ),
                )
            }
        }
        if (sum != grid.word(start + CELLS - 1)) return null
        // auraHeader is currently reserved/count summary; keep non-strict so future minor flags stay compatible.
        @Suppress("UNUSED_VARIABLE")
        val declaredAuras = auraHeader

        val legacyStripRow = stripRow(slotCount)
        val playerDead = (statusFlags and 16) != 0
        val hasTarget = (statusFlags and 2) != 0
        val targetDead = (statusFlags and 8) != 0

        val (playerHp, playerHpMeasured) = resolvePercent(
            raw = rawPlayerHp,
            dead = playerDead,
            stripIndex = 0,
            grid = grid,
            slotCount = slotCount,
            legacyStripRow = legacyStripRow,
        )
        val (playerPower, playerPowerMeasured) = resolvePercent(
            raw = rawPlayerPower,
            dead = playerDead,
            stripIndex = 1,
            grid = grid,
            slotCount = slotCount,
            legacyStripRow = legacyStripRow,
        )
        val (targetHp, targetHpMeasured) = if (!hasTarget || rawTargetHp == NO_TARGET_PERCENT) {
            -1 to false
        } else {
            resolvePercent(
                raw = rawTargetHp,
                dead = targetDead,
                stripIndex = 2,
                grid = grid,
                slotCount = slotCount,
                legacyStripRow = legacyStripRow,
            )
        }

        val secondaryCurrent = rawSecondary and 63
        val secondaryMax = (rawSecondary ushr 6) and 63

        return CombatFrame(
            inCombat = (statusFlags and 1) != 0,
            hasTarget = hasTarget,
            targetCanAttack = (statusFlags and 4) != 0,
            targetDead = targetDead,
            playerDead = playerDead,
            playerCasting = (statusFlags and 32) != 0,
            aurasSecret = (statusFlags and 64) != 0,
            powerType = PowerType.fromWireId((statusFlags ushr 7) and 15),
            playerHpPercent = playerHp,
            playerHpMeasured = playerHpMeasured,
            playerPowerPercent = playerPower,
            playerPowerMeasured = playerPowerMeasured,
            targetHpPercent = targetHp,
            targetHpMeasured = targetHpMeasured,
            secondaryPower = secondaryCurrent,
            secondaryPowerMax = secondaryMax,
            auras = auras,
        )
    }

    private fun resolvePercent(
        raw: Int,
        dead: Boolean,
        stripIndex: Int,
        grid: WireGrid,
        slotCount: Int,
        legacyStripRow: Int,
    ): Pair<Int, Boolean> {
        if (dead) return 0 to false
        if (raw in 0..100) return raw to false
        if (raw == UNKNOWN_PERCENT) {
            val fill = grid.combatStripFill(stripIndex, slotCount, legacyStripRow)
            if (fill >= 0f) return (fill * 100f + 0.5f).toInt().coerceIn(0, 100) to true
        }
        return -1 to false
    }
}
