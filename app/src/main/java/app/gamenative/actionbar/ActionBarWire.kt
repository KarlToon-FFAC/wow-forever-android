package app.gamenative.actionbar

import java.nio.IntBuffer
import kotlin.math.abs
import kotlin.math.atan

/** Zero means a manual binding. Positive IDs are numbered in the game's Settings order. */
object ActionBarSlot {
    const val STANCE_BAR = 9
    const val LAST_SLOT = 106 // Eight 12-slot bars, then the ten stance/form slots.
    fun size(bar: Int) = if (bar == STANCE_BAR) 10 else 12
    fun barName(bar: Int) = if (bar == STANCE_BAR) "姿态条" else "动作条 $bar"
    @JvmStatic fun valid(id: Int) = if (id in 1..LAST_SLOT) id else 0
    @JvmStatic fun label(id: Int) = if (valid(id) == 0) "手动按键" else "${barName((id - 1) / 12 + 1)} · 第 ${(id - 1) % 12 + 1} 格"
}

/**
 * [bar] is the measured pixel progress-bar fill (remaining fraction) or -1 when absent.
 * [barMode] carries the Lua mode nibble: bits 0-1 source (1 timer, 2 readable, 3 swipe dial),
 * bit 2 charges still available, bit 3 numeric fields are readable and authoritative.
 * [count] is GetActionCount (item stack / usable quantity); 0 means do not draw a corner number.
 */
internal data class SlotReading(val key: Int, val icon: Int, val seconds: Float, val remaining: Float, val flags: Int = 0,
                                val previewKey: Int = 0, val bar: Float = -1f, val barMode: Int = 0, val count: Int = 0) {
    val usesBar: Boolean get() = bar >= 0f && barMode and 3 != 0 && barMode and 8 == 0
}
internal data class WowCharacter(val name: String, val realm: String, val playerId: String = "")
internal data class CharacterSample(val character: WowCharacter?)
internal data class BarFrame(val heartbeat: Int, val slots: Array<SlotReading?>, val dismissKey: Int = 0,
                             val identity: CharacterSample? = null, val enemies: EnemyFrame? = null,
                             val party: PartyFrame? = null, val combat: CombatFrame? = null)

internal fun wireSum(sum: Int, value: Int) = (sum * 31 + value) % 4093

/** Calibrated reader for either Perimeter Micro-Frame v2 (1x1 around viewport border) or v1 (4x2 top-left). */
internal class WireGrid private constructor(
    private val pixels: IntBuffer, private val width: Int, private val height: Int, private val stride: Int,
    private val ox: Int, private val oy: Int, private val swapped: Boolean, private val levels: Array<IntArray>,
    val isPerimeter: Boolean = false, val gridW: Int = 0, val gridH: Int = 0,
) {
    val isSwapped: Boolean get() = swapped
    val originX: Int get() = ox
    val originY: Int get() = oy
    private fun sample(x: Int, y: Int): Int {
        val offset = y.toLong() * stride + x
        return if (x in 0 until width && y in 0 until height && offset < pixels.limit()) pixels.get(offset.toInt()) else 0
    }
    private fun color(x: Int, y: Int): Int {
        val c = sample(x, y)
        return if (swapped) ((c and 255) shl 16) or (c and 0xff00) or (c ushr 16 and 255) else c
    }
    private fun nibble(byte: Int, lane: IntArray): Int {
        val result = lane.binarySearch(byte)
        if (result >= 0) return result
        val upper = (-result - 1).coerceIn(1, 15)
        return if (abs(byte - lane[upper]) < abs(byte - lane[upper - 1])) upper else upper - 1
    }
    private fun cellX(index: Int): Int {
        if (!isPerimeter) return ox + index % COLUMNS * 4 + 1
        if (index < 20) return ox + index
        val k = index - 20
        val side = k % 4
        val step = k / 4
        val localX = when (side) {
            0 -> {
                val span = maxOf(32, gridW - 52)
                24 + step % span
            }
            1 -> {
                val span = maxOf(32, gridH - 8)
                gridW - 1 - step / span
            }
            2 -> {
                val span = maxOf(32, gridW - 8)
                gridW - 5 - step % span
            }
            else -> {
                val span = maxOf(32, gridH - 8)
                step / span
            }
        }
        return ox + localX
    }
    private fun cellY(index: Int): Int {
        if (!isPerimeter) return oy + index / COLUMNS * 2
        if (index < 20) return oy
        val k = index - 20
        val side = k % 4
        val step = k / 4
        val localY = when (side) {
            0 -> {
                val span = maxOf(32, gridW - 52)
                step / span
            }
            1 -> {
                val span = maxOf(32, gridH - 8)
                4 + step % span
            }
            2 -> {
                val span = maxOf(32, gridW - 8)
                gridH - 1 - step / span
            }
            else -> {
                val span = maxOf(32, gridH - 8)
                gridH - 5 - step % span
            }
        }
        return oy + localY
    }
    fun word(index: Int): Int {
        val c = color(cellX(index), cellY(index))
        return (nibble(c ushr 16 and 255, levels[2]) shl 8) or (nibble(c ushr 8 and 255, levels[1]) shl 4) or nibble(c and 255, levels[0])
    }
    /** Coarse colour class of a cell (bit 4 red, 2 green, 1 blue), independent of gamma. */
    fun signature(index: Int): Int {
        val c = color(cellX(index), cellY(index))
        return (if (c shr 16 and 255 > 127) 4 else 0) + (if (c shr 8 and 255 > 127) 2 else 0) + (if (c and 255 > 127) 1 else 0)
    }
    fun fits(last: Int): Boolean {
        if (isPerimeter) {
            if (gridW < 160 || gridH < 160 || ox + gridW > width || oy + gridH > height) return false
            if ((oy + gridH - 1).toLong() * stride + ox + gridW - 1 >= pixels.limit()) return false
            val lx = cellX(last)
            val ly = cellY(last)
            return lx in ox until (ox + gridW) && ly in oy until (oy + gridH)
        }
        return width >= ox + minOf(last + 1, COLUMNS) * 4 &&
            height >= oy + (last / COLUMNS + 1) * 2 &&
            (oy + last / COLUMNS * 2).toLong() * stride + ox + (last % COLUMNS) * 4 + 1 < pixels.limit()
    }
    private fun inside(x: Int, y: Int) = ox + x < width && oy + y < height && (oy + y).toLong() * stride + ox + x < pixels.limit()
    /** Calibrated brightness of one physical pixel relative to the block origin, 0 black to 1 white. */
    fun level(x: Int, y: Int): Float {
        val c = color(ox + x, oy + y)
        var total = 0f
        for (channel in 0..2) {
            val lane = levels[channel]
            total += ((c ushr (channel * 8) and 255) - lane[0]).toFloat() / (lane[15] - lane[0])
        }
        return (total / 3f).coerceIn(0f, 1f)
    }
    /**
     * A 64x2 strip: black margins of two pixels around a 60-pixel white fill. The origin can sit one
     * pixel left of the true block edge, so the window spans 63 pixels and both margins must stay dark.
     */
    fun stripFill(row: Int, column: Int): Float {
        val x0 = column * 4
        val y0 = row * 2
        if (!inside(x0 + 63, y0 + 1)) return -1f
        var sum = 0f
        for (y in y0..y0 + 1) {
            if (level(x0 + 1, y) > .35f || level(x0 + 63, y) > .35f) return -1f
            for (x in x0 + 1..x0 + 63) sum += level(x, y)
        }
        val fill = sum / 120f
        return if (fill > 1.05f) -1f else fill.coerceIn(0f, 1f)
    }
    /** Lit share of a 12x12 Cooldown swipe centred in its black 16x16 cell. */
    fun dialArea(row: Int, column: Int): Float {
        val x0 = column * 4
        val y0 = row * 2
        if (!inside(x0 + 15, y0 + 15)) return -1f
        var sum = 0f
        for (y in y0 until y0 + 16) for (x in x0 until x0 + 16) sum += level(x, y)
        val area = sum / 144f
        return if (area > 1.05f) -1f else area.coerceIn(0f, 1f)
    }

    private fun perimeterStripFill(slot: Int): Float {
        val perLine = maxOf(4, (gridW - 16) / 18)
        val evenOdd = slot % 2
        val half = slot / 2
        val line = half / perLine
        val col = half % perLine
        val x0 = 8 + col * 18
        val y0 = if (evenOdd == 0) gridH - 3 - line else 2 + line
        if (y0 < 0 || !inside(x0 + 17, y0)) return -1f
        if (level(x0, y0) > .35f || level(x0 + 17, y0) > .35f) return -1f
        var sum = 0f
        for (x in (x0 + 1)..(x0 + 16)) sum += level(x, y0)
        val fill = sum / 16f
        return if (fill > 1.05f) -1f else fill.coerceIn(0f, 1f)
    }

    private fun perimeterDialArea(i: Int): Float {
        val perRow = maxOf(4, (gridW - 16) / 6)
        val x0 = gridW - 8 - (i % perRow + 1) * 6
        val y0 = gridH - 10 - (i / perRow) * 6
        if (x0 < 0 || y0 < 0 || !inside(x0 + 5, y0 + 5)) return -1f
        var sum = 0f
        for (y in y0 until y0 + 6) for (x in x0 until x0 + 6) sum += level(x, y)
        val area = sum / 16f
        return if (area > 1.05f) -1f else area.coerceIn(0f, 1f)
    }

    fun actionStripFill(i: Int, legacyStripRow: Int): Float =
        if (isPerimeter) perimeterStripFill(17 + i) else stripFill(legacyStripRow + i / 4, i % 4 * 16)

    fun partyStripFill(e: Int, legacyPartyRow: Int): Float =
        if (isPerimeter) perimeterStripFill(e) else stripFill(legacyPartyRow + e / 4, e % 4 * 16)

    fun threatStripFill(i: Int, legacyThreatRow: Int): Float =
        if (isPerimeter) perimeterStripFill(5 + i) else stripFill(legacyThreatRow + i / 4, i % 4 * 16)

    fun combatStripFill(i: Int, slotCount: Int, legacyCombatStripRow: Int): Float =
        if (isPerimeter) perimeterStripFill(17 + slotCount + i) else stripFill(legacyCombatStripRow + i / 4, i % 4 * 16)

    fun actionDialArea(i: Int, legacyDialRow: Int): Float =
        if (isPerimeter) perimeterDialArea(i) else dialArea(legacyDialRow + i / 16 * 8, i % 16 * 4)

    companion object {
        const val COLUMNS = 64
        fun locate(pixels: IntBuffer, width: Int, height: Int, stride: Int): WireGrid? {
            if (width < 96 || height < 2 || stride < width) return null
            fun sample(x: Int, y: Int): Int {
                val offset = y.toLong() * stride + x
                return if (x in 0 until width && y in 0 until height && offset < pixels.limit()) pixels.get(offset.toInt()) else 0
            }
            fun signature(c: Int): Int = (if (c shr 16 and 255 > 127) 4 else 0) +
                (if (c shr 8 and 255 > 127) 2 else 0) + (if (c and 255 > 127) 1 else 0)
            fun decodeWithLevels(c: Int, swapped: Boolean, levels: Array<IntArray>): Int {
                val rgb = if (swapped) ((c and 255) shl 16) or (c and 0xff00) or (c ushr 16 and 255) else c
                fun n(byte: Int, lane: IntArray): Int {
                    val r = lane.binarySearch(byte)
                    if (r >= 0) return r
                    val u = (-r - 1).coerceIn(1, 15)
                    return if (abs(byte - lane[u]) < abs(byte - lane[u - 1])) u else u - 1
                }
                return (n(rgb ushr 16 and 255, levels[2]) shl 8) or (n(rgb ushr 8 and 255, levels[1]) shl 4) or n(rgb and 255, levels[0])
            }
            // Perimeter Micro-Frame v2: 1x1 header at top-left (cyan, magenta, yellow, green).
            if (width >= 160 && height >= 160) {
                for (y in 0..3) for (x in 0..5) {
                    val s0 = signature(sample(x, y))
                    val s1 = signature(sample(x + 1, y))
                    val s2 = signature(sample(x + 2, y))
                    val s3 = signature(sample(x + 3, y))
                    if (s1 == 5 && s3 == 2 && ((s0 == 3 && s2 == 6) || (s0 == 6 && s2 == 3))) {
                        val swapped = s0 == 6
                        fun pPixel(cell: Int): Int {
                            val c = sample(x + cell, y)
                            return if (swapped) ((c and 255) shl 16) or (c and 0xff00) or (c ushr 16 and 255) else c
                        }
                        val ramp = IntArray(16) { pPixel(it + 4) }
                        val levels = Array(3) { channel -> IntArray(16) { (ramp[it] ushr (channel * 8)) and 255 } }
                        if (!levels.any { lane -> (1..15).any { lane[it] <= lane[it - 1] } }) {
                            val gw = decodeWithLevels(sample(x + 20, y), swapped, levels)
                            val gh = decodeWithLevels(sample(x + 21, y), swapped, levels)
                            if (gw >= 160 && gh >= 160 && x + gw <= width && y + gh <= height) {
                                return WireGrid(pixels, width, height, stride, x, y, swapped, levels,
                                    isPerimeter = true, gridW = gw, gridH = gh)
                            }
                        }
                    }
                }
            }
            // Legacy v1 4x2 top-left block fallback (keeps existing fixtures & tests intact).
            for (y in 0..3) for (x in 0..7) {
                if (signature(sample(x + 1, y)) == 5 && signature(sample(x + 5, y)) == 2) {
                    val blue = signature(sample(x + 9, y))
                    val yellow = signature(sample(x + 13, y))
                    if ((blue == 1 && yellow == 6) || (blue == 4 && yellow == 3)) {
                        val swapped = blue == 4
                        fun pixel(cell: Int): Int {
                            val c = sample(x + cell % COLUMNS * 4 + 1, y + cell / COLUMNS * 2)
                            return if (swapped) ((c and 255) shl 16) or (c and 0xff00) or (c ushr 16 and 255) else c
                        }
                        val ramp = IntArray(16) { pixel(it + 4) }
                        val levels = Array(3) { channel -> IntArray(16) { (ramp[it] ushr (channel * 8)) and 255 } }
                        if (levels.any { lane -> (1..15).any { lane[it] <= lane[it - 1] } }) return null
                        return WireGrid(pixels, width, height, stride, x, y, swapped, levels)
                    }
                }
            }
            return null
        }
    }
}

/** Reads only the cells belonging to the declared packet. Row pitch can exceed visible width. */
internal object ActionBarWire {
    /** Identity trailer: four header words, 128 + 128 + 96 bytes and a checksum. */
    const val IDENTITY_CELLS = 5 + 128 + 128 + 96
    const val BAR_MAGIC = 0xB4C

    fun decode(pixels: IntBuffer, width: Int, height: Int, stride: Int, readIdentity: Boolean = false): BarFrame? {
        val grid = WireGrid.locate(pixels, width, height, stride) ?: return null
        val beat = grid.word(20)
        val header = grid.word(21)
        val previews = header and 128 != 0
        val count = if (previews) header - 128 else header
        if (count !in (if (previews) 0..ActionBarSlot.LAST_SLOT else 1..96)) return null
        val tail = 23 + (if (previews) 1 + count * 7 else count * 6)
        if (!grid.fits(tail) || grid.signature(tail) != 3) return null
        val readings = arrayOfNulls<SlotReading>(ActionBarSlot.LAST_SLOT + 1)
        val order = IntArray(count)
        var pos = 22
        var checksum = wireSum(beat, header)
        fun next(): Int = grid.word(pos++).also { checksum = wireSum(checksum, it) }
        val dismissKey = if (previews) next() else 0
        if (dismissKey !in 0..511) return null
        for (index in 0 until count) {
            val taggedSlot = next()
            val id = taggedSlot and 127
            val flags = taggedSlot ushr 7
            val key = next()
            if (ActionBarSlot.valid(id) == 0 || (!previews && id > 96) || flags > (if (id > 96) 7 else 3) || readings[id] != null || key !in 0..511) return null
            val icon = next() * 4096 + next()
            val time = next()
            val fraction = next() / 4095f
            val seconds = if (time < 3600) time / 10f else 360f + (time - 3600) * 30f
            val previewKey = if (previews) next() else 0
            if (previewKey !in 0..511) return null
            readings[id] = SlotReading(key, icon, seconds, fraction, flags, previewKey)
            order[index] = id
        }
        if (checksum != grid.word(pos)) return null
        if (!previews) return BarFrame(beat, readings)
        val identity = if (readIdentity) {
            val start = tail + 1
            if (grid.fits(start + 3)) {
                val magic = grid.word(start)
                val modern = magic == 0xBA8
                val nameSize = grid.word(start + 1)
                val realmSize = grid.word(start + 2)
                val idSize = if (modern) grid.word(start + 3) else 0
                val data = start + if (modern) 4 else 3
                if ((modern || magic == 0xBA7) && nameSize <= 128 && realmSize <= 128 &&
                    idSize <= 96 && grid.fits(data + nameSize + realmSize + idSize)) {
                    decodeCharacter(nameSize, realmSize, idSize, start, data, grid::word)
                } else null
            } else null
        } else null
        val enemyStart = tail + 1 + IDENTITY_CELLS
        if (count > 0) decodeBars(grid, enemyStart + EnemyWire.CELLS, beat, order, readings)
        val enemies = EnemyLabelWire.apply(
            EnemyThreat.resolve(grid, count, EnemyWire.decode(grid, enemyStart)),
            EnemyLabelWire.decode(grid, EnemyLabelWire.start(count)),
        )
        return BarFrame(beat, readings, dismissKey, identity, enemies,
            PartyWire.decode(grid, PartyWire.start(count)),
            CombatWire.decode(grid, count))
    }

    /**
     * The bar header is checksummed; the strips below it are not, because Lua cannot read back
     * the secret values that drive them. Each fill is range-checked instead.
     */
    private fun decodeBars(grid: WireGrid, start: Int, beat: Int, order: IntArray, readings: Array<SlotReading?>) {
        val count = order.size
        val end = start + 3 + count
        if (!grid.fits(end) || grid.word(start) != BAR_MAGIC || grid.word(start + 1) != beat || grid.word(start + 2) != count) return
        var sum = 0
        for (pos in start until end) sum = wireSum(sum, grid.word(pos))
        if (sum != grid.word(end)) return
        val stripRow = end / WireGrid.COLUMNS + 1
        val dialRow = stripRow + (count + 3) / 4
        for (i in 0 until count) {
            val mode = grid.word(start + 3 + i)
            // Low nibble = bar source flags; high bits = item GetActionCount (0..255).
            if (mode > 4095) return
            val barMode = mode and 15
            val itemCount = mode ushr 4
            val fill = when (barMode and 3) {
                1, 2 -> grid.actionStripFill(i, stripRow)
                3 -> grid.actionDialArea(i, dialRow).let { if (it < 0f) it else swipeRemaining(it) }
                else -> -1f
            }
            val id = order[i]
            readings[id] = readings[id]?.copy(bar = fill, barMode = barMode, count = itemCount)
        }
    }

    /**
     * A Cooldown swipe covers a pie sector of a square. Each 45° octant is a right triangle holding
     * an eighth of the area, so the covered angle can be recovered from the lit area exactly.
     */
    internal fun swipeRemaining(area: Float): Float {
        val scaled = area.coerceIn(0f, 1f) * 8f
        val octant = minOf(7, scaled.toInt())
        val part = scaled - octant
        val angle = if (octant % 2 == 0) atan(part.toDouble()) else Math.PI / 4 - atan(1.0 - part)
        return ((octant * Math.PI / 4 + angle) / (2 * Math.PI)).toFloat().coerceIn(0f, 1f)
    }

    private fun decodeCharacter(nameSize: Int, realmSize: Int, idSize: Int, start: Int, data: Int,
                                word: (Int) -> Int): CharacterSample? {
        if (nameSize == 0 && (realmSize != 0 || idSize != 0)) return null
        var sum = 0
        for (pos in start until data) sum = wireSum(sum, word(pos))
        val bytes = ByteArray(nameSize + realmSize + idSize)
        for (i in bytes.indices) {
            val value = word(data + i)
            if (value !in 1..255) return null
            bytes[i] = value.toByte()
            sum = wireSum(sum, value)
        }
        if (sum != word(data + bytes.size)) return null
        if (bytes.isEmpty()) return CharacterSample(null)
        return try {
            val endRealm = nameSize + realmSize
            CharacterSample(WowCharacter(bytes.decodeToString(0, nameSize, true),
                bytes.decodeToString(nameSize, endRealm, true), bytes.decodeToString(endRealm, bytes.size, true)))
        } catch (_: java.nio.charset.CharacterCodingException) { null }
    }
}
