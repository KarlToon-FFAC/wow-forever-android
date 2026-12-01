package app.gamenative.actionbar

import java.nio.IntBuffer
import kotlin.math.abs

/** Zero means a manual binding. Positive IDs are numbered in the game's Settings order. */
object ActionBarSlot {
    const val STANCE_BAR = 9
    const val LAST_SLOT = 106 // Eight 12-slot bars, then the ten stance/form slots.
    fun size(bar: Int) = if (bar == STANCE_BAR) 10 else 12
    fun barName(bar: Int) = if (bar == STANCE_BAR) "姿态条" else "动作条 $bar"
    @JvmStatic fun valid(id: Int) = if (id in 1..LAST_SLOT) id else 0
    @JvmStatic fun label(id: Int) = if (valid(id) == 0) "手动按键" else "${barName((id - 1) / 12 + 1)} · 第 ${(id - 1) % 12 + 1} 格"
}

internal data class SlotReading(val key: Int, val icon: Int, val seconds: Float, val remaining: Float, val flags: Int = 0, val previewKey: Int = 0)
internal data class WowCharacter(val name: String, val realm: String, val playerId: String = "")
internal data class CharacterSample(val character: WowCharacter?)
internal data class BarFrame(val heartbeat: Int, val slots: Array<SlotReading?>, val dismissKey: Int = 0, val identity: CharacterSample? = null)

/** Reads only the cells belonging to the declared packet. Row pitch can exceed visible width. */
internal object ActionBarWire {
    fun decode(pixels: IntBuffer, width: Int, height: Int, stride: Int, readIdentity: Boolean = false): BarFrame? {
        if (width < 96 || height < 2 || stride < width) return null
        fun sample(x: Int, y: Int): Int {
            val offset = y.toLong() * stride + x
            return if (x < width && y < height && offset < pixels.limit()) pixels.get(offset.toInt()) else 0
        }
        fun signature(c: Int): Int = (if (c shr 16 and 255 > 127) 4 else 0) +
            (if (c shr 8 and 255 > 127) 2 else 0) + (if (c and 255 > 127) 1 else 0)
        // Keep one pixel of slack for fractional UI scale and viewport rounding.
        var ox = -1
        var oy = 0
        var swapped = false
        search@ for (y in 0..3) for (x in 0..7) {
            if (signature(sample(x + 1, y)) == 5 && signature(sample(x + 5, y)) == 2) {
                val blue = signature(sample(x + 9, y))
                val yellow = signature(sample(x + 13, y))
                if ((blue == 1 && yellow == 6) || (blue == 4 && yellow == 3)) {
                    swapped = blue == 4
                    ox = x; oy = y; break@search
                }
            }
        }
        if (ox < 0) return null
        fun pixel(cell: Int): Int {
            val c = sample(ox + cell % 64 * 4 + 1, oy + cell / 64 * 2)
            return if (swapped) ((c and 255) shl 16) or (c and 0xff00) or (c ushr 16 and 255) else c
        }
        val ramp = IntArray(16) { pixel(it + 4) }
        val levels = Array(3) { channel -> IntArray(16) { (ramp[it] ushr (channel * 8)) and 255 } }
        if (levels.any { lane -> (1..15).any { lane[it] <= lane[it - 1] } }) return null
        fun nibble(byte: Int, lane: IntArray): Int {
            val result = lane.binarySearch(byte)
            if (result >= 0) return result
            val upper = (-result - 1).coerceIn(1, 15)
            return if (abs(byte - lane[upper]) < abs(byte - lane[upper - 1])) upper else upper - 1
        }
        fun word(index: Int): Int {
            val c = pixel(index)
            return (nibble(c ushr 16 and 255, levels[2]) shl 8) or (nibble(c ushr 8 and 255, levels[1]) shl 4) or nibble(c and 255, levels[0])
        }
        val beat = word(20)
        val header = word(21)
        val previews = header and 128 != 0
        val count = if (previews) header - 128 else header
        if (count !in (if (previews) 0..ActionBarSlot.LAST_SLOT else 1..96)) return null
        val tail = 23 + (if (previews) 1 + count * 7 else count * 6)
        if (width < ox + minOf(tail + 1, 64) * 4 || height < oy + (tail / 64 + 1) * 2 || signature(pixel(tail)) != 3) return null
        val readings = arrayOfNulls<SlotReading>(ActionBarSlot.LAST_SLOT + 1)
        var pos = 22
        var checksum = (beat * 31 + header) % 4093
        fun next(): Int = word(pos++).also { checksum = (checksum * 31 + it) % 4093 }
        val dismissKey = if (previews) next() else 0
        if (dismissKey !in 0..511) return null
        repeat(count) {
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
        }
        if (checksum != word(pos)) return null
        val identity = if (previews && readIdentity) {
            fun fits(last: Int): Boolean = width >= ox + minOf(last + 1, 64) * 4 &&
                height >= oy + (last / 64 + 1) * 2 &&
                (oy + last / 64 * 2).toLong() * stride + ox + (last % 64) * 4 + 1 < pixels.limit()
            val start = tail + 1
            if (fits(start + 3)) {
                val magic = word(start)
                val modern = magic == 0xBA8
                val nameSize = word(start + 1)
                val realmSize = word(start + 2)
                val idSize = if (modern) word(start + 3) else 0
                val data = start + if (modern) 4 else 3
                if ((modern || magic == 0xBA7) && nameSize <= 128 && realmSize <= 128 &&
                    idSize <= 96 && fits(data + nameSize + realmSize + idSize)) {
                    decodeCharacter(nameSize, realmSize, idSize, start, data, ::word)
                } else null
            } else null
        } else null
        return BarFrame(beat, readings, dismissKey, identity)
    }

    private fun decodeCharacter(nameSize: Int, realmSize: Int, idSize: Int, start: Int, data: Int,
                                word: (Int) -> Int): CharacterSample? {
        if (nameSize == 0 && (realmSize != 0 || idSize != 0)) return null
        var sum = 0
        for (pos in start until data) sum = (sum * 31 + word(pos)) % 4093
        val bytes = ByteArray(nameSize + realmSize + idSize)
        for (i in bytes.indices) {
            val value = word(data + i)
            if (value !in 1..255) return null
            bytes[i] = value.toByte()
            sum = (sum * 31 + value) % 4093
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
