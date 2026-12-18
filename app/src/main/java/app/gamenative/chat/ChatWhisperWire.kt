package app.gamenative.chat

import java.nio.IntBuffer
import kotlin.math.abs

/**
 * Decoder for the self-calibrating 2px-tall pixel strip painted by `WFP_ChatChannels` at
 * `TOPRIGHT(-2, -7)` (below `WFP_SoftKeyboard` and `WFP_NavigationAssist`, independent of
 * `WFP_ActionBars` / `ActionBars.lua`).
 *
 * Layout (1px per cell, 2px tall):
 * - Cells 0..3: signature [Magenta(5), Green(2), Cyan(3), Red(4)]
 * - Cells 4..5: calibration ramp [(0, 85, 170), (170, 85, 255)]
 * - Cells 6..9: 6-bit header [version(1), seq(0..63), payloadLenHi, payloadLenLo]
 * - Cells 10..(10+payloadCells-1): payload bytes packed 3 -> 4 six-bit cells
 *   - byte 0: count (0..MAX_WHISPERS)
 *   - repeated count times: nameLen (1..MAX_NAME_BYTES), UTF-8 bytes
 * - Final 2 cells: 12-bit checksum `wireSum` over version, seq, payloadLen, payload bytes.
 */
internal object ChatWhisperWire {
    const val VERSION = 1
    const val MAX_WHISPERS = 4
    const val MAX_NAME_BYTES = 48
    const val HEADER_CELLS = 10
    const val CHECKSUM_CELLS = 2
    const val MAX_PAYLOAD_BYTES = 1 + MAX_WHISPERS * (1 + MAX_NAME_BYTES)
    const val MAX_STRIP_CELLS = HEADER_CELLS + (MAX_PAYLOAD_BYTES * 4 + 2) / 3 + CHECKSUM_CELLS
    const val MIN_STRIP_CELLS = HEADER_CELLS + 2 + CHECKSUM_CELLS

    private val LEVELS = intArrayOf(0, 85, 170, 255)

    data class State(val seq: Int, val targets: List<String>)

    internal fun wireSum(sum: Int, value: Int): Int = (sum * 31 + value) % 4093

    fun decode(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        swappedHint: Boolean? = null,
        hintRightX: Int? = null,
    ): State? {
        if (width < MIN_STRIP_CELLS || height < 6 || stride < width) return null
        val swaps = if (swappedHint != null) listOf(swappedHint) else listOf(false, true)
        val anchors = buildList {
            if (hintRightX != null && hintRightX in MIN_STRIP_CELLS..width) add(hintRightX)
            if (width !in this) add(width)
        }
        val maxY = minOf(height - 1, 12)
        // Strip sits at TOPRIGHT(-2, -7) -> y = 7..8; scan 5..12 so DPI rounding is covered
        // while staying cleanly below SoftKeyboardFocusWire / NavRequestWire (y = 1..2).
        for (anchor in anchors) {
            val minX = maxOf(0, anchor - MAX_STRIP_CELLS - 12)
            val maxX = minOf(width - MIN_STRIP_CELLS, anchor - MIN_STRIP_CELLS + 2)
            if (minX > maxX) continue
            for (swapped in swaps) {
                for (y in 5..maxY) {
                    for (x in maxX downTo minX) {
                        if (signature(color(pixels, width, height, stride, x, y, swapped)) != 5) continue
                        readAt(pixels, width, height, stride, x, y, swapped)?.let { return it }
                    }
                }
            }
        }
        return null
    }

    internal fun readAt(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        ox: Int,
        oy: Int,
        swapped: Boolean,
    ): State? {
        if (ox < 0 || oy < 0 || ox + MIN_STRIP_CELLS > width || oy >= height) return null
        // Signature: Magenta(5), Green(2), Cyan(3), Red(4)
        if (signature(color(pixels, width, height, stride, ox, oy, swapped)) != 5) return null
        if (signature(color(pixels, width, height, stride, ox + 1, oy, swapped)) != 2) return null
        if (signature(color(pixels, width, height, stride, ox + 2, oy, swapped)) != 3) return null
        if (signature(color(pixels, width, height, stride, ox + 3, oy, swapped)) != 4) return null

        // Calibration cells 4..5: (L0, L1, L2) and (L2, L1, L3)
        val cal0 = color(pixels, width, height, stride, ox + 4, oy, swapped)
        val cal1 = color(pixels, width, height, stride, ox + 5, oy, swapped)
        val l0 = (cal0 ushr 16) and 0xFF
        val l1 = (((cal0 ushr 8) and 0xFF) + ((cal1 ushr 8) and 0xFF)) / 2
        val l2 = ((cal0 and 0xFF) + ((cal1 ushr 16) and 0xFF)) / 2
        val l3 = cal1 and 0xFF
        if (l0 >= l1 || l1 >= l2 || l2 >= l3 || (l3 - l0) < 120) return null
        val levels = intArrayOf(l0, l1, l2, l3)

        fun cell6(idx: Int): Int {
            val c = color(pixels, width, height, stride, ox + idx, oy, swapped)
            val r = quantize((c ushr 16) and 0xFF, levels)
            val g = quantize((c ushr 8) and 0xFF, levels)
            val b = quantize(c and 0xFF, levels)
            return (r shl 4) or (g shl 2) or b
        }

        val version = cell6(6)
        if (version != VERSION) return null
        val seq = cell6(7)
        val payloadLen = (cell6(8) shl 6) or cell6(9)
        if (payloadLen !in 1..MAX_PAYLOAD_BYTES) return null

        val payloadCells = (payloadLen * 4 + 2) / 3
        val totalCells = HEADER_CELLS + payloadCells + CHECKSUM_CELLS
        if (ox + totalCells > width) return null

        val payload = ByteArray(payloadLen)
        var pos = HEADER_CELLS
        var byteIdx = 0
        while (byteIdx < payloadLen) {
            val rem = payloadLen - byteIdx
            val c0 = cell6(pos++)
            val c1 = cell6(pos++)
            payload[byteIdx] = (((c0 shl 2) or (c1 ushr 4)) and 0xFF).toByte()
            if (rem >= 2) {
                val c2 = cell6(pos++)
                payload[byteIdx + 1] = ((((c1 and 0xF) shl 4) or (c2 ushr 2)) and 0xFF).toByte()
                if (rem >= 3) {
                    val c3 = cell6(pos++)
                    payload[byteIdx + 2] = ((((c2 and 0x3) shl 6) or c3) and 0xFF).toByte()
                }
            }
            byteIdx += 3
        }

        var sum = 0
        sum = wireSum(sum, version)
        sum = wireSum(sum, seq)
        sum = wireSum(sum, payloadLen)
        for (b in payload) sum = wireSum(sum, b.toInt() and 0xFF)

        val expected = (cell6(pos) shl 6) or cell6(pos + 1)
        if (sum != expected) return null

        val count = payload[0].toInt() and 0xFF
        if (count > MAX_WHISPERS) return null
        val targets = ArrayList<String>(count)
        var cursor = 1
        for (i in 0 until count) {
            if (cursor >= payloadLen) return null
            val nameLen = payload[cursor++].toInt() and 0xFF
            if (nameLen !in 1..MAX_NAME_BYTES || cursor + nameLen > payloadLen) return null
            val name = try {
                payload.decodeToString(cursor, cursor + nameLen, throwOnInvalidSequence = true)
            } catch (_: CharacterCodingException) {
                return null
            }
            cursor += nameLen
            val cleaned = name.trim()
            if (cleaned.isNotEmpty()) targets.add(cleaned)
        }
        if (cursor != payloadLen) return null
        return State(seq = seq, targets = targets)
    }

    /** Encodes a whisper target list into 0x00RRGGBB cell colors (mirrors ChatChannels.lua). */
    internal fun encodeCells(targets: List<String>, seq: Int): IntArray {
        val clamped = targets.take(MAX_WHISPERS).mapNotNull { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) null else truncateUtf8(trimmed, MAX_NAME_BYTES)
        }
        val payloadList = ArrayList<Int>(1 + clamped.size * 16)
        payloadList.add(clamped.size)
        for (name in clamped) {
            val utf8 = name.toByteArray(Charsets.UTF_8)
            payloadList.add(utf8.size)
            for (b in utf8) payloadList.add(b.toInt() and 0xFF)
        }
        val payloadLen = payloadList.size
        val cells = ArrayList<Int>(HEADER_CELLS + (payloadLen * 4 + 2) / 3 + CHECKSUM_CELLS)
        // Signature
        cells.add(0x00FF00FF)
        cells.add(0x0000FF00)
        cells.add(0x0000FFFF)
        cells.add(0x00FF0000)
        // Calibration
        cells.add((0 shl 16) or (85 shl 8) or 170)
        cells.add((170 shl 16) or (85 shl 8) or 255)
        // Header
        val s = seq and 0x3F
        cells.add(encode6(VERSION))
        cells.add(encode6(s))
        cells.add(encode6(payloadLen ushr 6))
        cells.add(encode6(payloadLen and 0x3F))
        // Payload
        var i = 0
        while (i < payloadLen) {
            val rem = payloadLen - i
            val b0 = payloadList[i]
            val b1 = if (rem >= 2) payloadList[i + 1] else 0
            val b2 = if (rem >= 3) payloadList[i + 2] else 0
            val n = (b0 shl 16) or (b1 shl 8) or b2
            cells.add(encode6((n ushr 18) and 0x3F))
            cells.add(encode6((n ushr 12) and 0x3F))
            if (rem >= 2) cells.add(encode6((n ushr 6) and 0x3F))
            if (rem >= 3) cells.add(encode6(n and 0x3F))
            i += 3
        }
        // Checksum
        var sum = 0
        sum = wireSum(sum, VERSION)
        sum = wireSum(sum, s)
        sum = wireSum(sum, payloadLen)
        for (v in payloadList) sum = wireSum(sum, v)
        cells.add(encode6((sum ushr 6) and 0x3F))
        cells.add(encode6(sum and 0x3F))
        return cells.toIntArray()
    }

    internal fun paintStrip(
        pixels: IntArray,
        stride: Int,
        ox: Int,
        oy: Int,
        cells: IntArray,
        heightPx: Int = 2,
        swapped: Boolean = false,
    ) {
        for (dy in 0 until heightPx) {
            for (i in cells.indices) {
                val rgb = cells[i]
                val raw = if (swapped) ((rgb and 0xFF) shl 16) or (rgb and 0xFF00) or ((rgb ushr 16) and 0xFF) else rgb
                pixels[(oy + dy) * stride + ox + i] = raw or 0xFF000000.toInt()
            }
        }
    }

    internal fun truncateUtf8(text: String, maxBytes: Int): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        var cut = maxBytes
        while (cut > 0 && (bytes[cut].toInt() and 0xC0) == 0x80) cut--
        return if (cut <= 0) "" else String(bytes, 0, cut, Charsets.UTF_8)
    }

    private fun encode6(v: Int): Int {
        val clamped = v and 0x3F
        val r = LEVELS[(clamped ushr 4) and 0x3]
        val g = LEVELS[(clamped ushr 2) and 0x3]
        val b = LEVELS[clamped and 0x3]
        return (r shl 16) or (g shl 8) or b
    }

    private fun quantize(value: Int, levels: IntArray): Int {
        var best = 0
        var bestDist = abs(value - levels[0])
        for (i in 1..3) {
            val d = abs(value - levels[i])
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        return best
    }

    private fun color(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        x: Int,
        y: Int,
        swapped: Boolean,
    ): Int {
        val offset = y.toLong() * stride + x
        if (x !in 0 until width || y !in 0 until height || offset >= pixels.limit()) return 0
        val c = pixels.get(offset.toInt())
        return if (swapped) ((c and 0xFF) shl 16) or (c and 0xFF00) or ((c ushr 16) and 0xFF) else c
    }

    private fun signature(c: Int): Int =
        (if ((c ushr 16) and 0xFF > 127) 4 else 0) +
            (if ((c ushr 8) and 0xFF > 127) 2 else 0) +
            (if (c and 0xFF > 127) 1 else 0)
}
