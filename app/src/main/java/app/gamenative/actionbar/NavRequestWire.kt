package app.gamenative.actionbar

import java.nio.IntBuffer

/**
 * The short color strip [Navigation.lua] paints at the right edge of the action-bar pixel
 * block (physical x = [OFFSET_X]) when it needs the launcher to inject hardware keys.
 * Kind 0 is IDLE (release any held turn key);
 * Kind 1 is the ALT-CTRL-SHIFT-F12 click on WFP_NavAssistToggle;
 * Kind 2 is ALT-CTRL-SHIFT-F11 (override-bound to Blizzard's TOGGLEAUTORUN);
 * Kind 3 is HOLD TURN_LEFT (LEFT -> TURNLEFT);
 * Kind 4 is HOLD TURN_RIGHT (RIGHT -> TURNRIGHT);
 * Kind 5 is MOUSELOOK_LEFT (relative pointer delta left when IsMouselooking() is true);
 * Kind 6 is MOUSELOOK_RIGHT (relative pointer delta right when IsMouselooking() is true);
 * Kind 7 is ALT-CTRL-SHIFT-F10 (override-bound to Blizzard's JUMP for obstacle/shoreline/breath).
 *
 * WoW's Lua sandbox has no [io.open], so this is the request channel that actually works.
 */
internal object NavRequestWire {
    const val CELL = 4
    const val CELLS = 8
    const val OFFSET_X = 64 * CELL
    const val KIND_IDLE = 0
    const val KIND_CLICK = 1
    const val KIND_NUMLOCK = 2
    const val KIND_AUTORUN = 2
    const val KIND_TURN_LEFT = 3
    const val KIND_TURN_RIGHT = 4
    const val KIND_LOOK_LEFT = 5
    const val KIND_LOOK_RIGHT = 6
    const val KIND_JUMP = 7
    const val KIND_STEER = 3 // legacy alias
    const val SEQ_MOD = 35

    data class Request(val seq: Int, val kind: Int)
    data class Decoded(val seq: Int, val kind: Int, val x: Int, val y: Int, val swapped: Boolean, val cellSize: Int) {
        fun toRequest() = Request(seq, kind)
    }

    fun decode(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        hintOx: Int? = null,
        hintOy: Int? = null,
        swappedHint: Boolean? = null,
        hintRightX: Int? = null,
    ): Request? = decodeDetailed(pixels, width, height, stride, hintOx, hintOy, swappedHint, hintRightX)?.toRequest()

    fun decodeDetailed(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        hintOx: Int? = null,
        hintOy: Int? = null,
        swappedHint: Boolean? = null,
        hintRightX: Int? = null,
    ): Decoded? {
        if (height < 2 || stride < width) return null
        val swaps = if (swappedHint != null) listOf(swappedHint) else listOf(false, true)
        // v2: 1px-wide strip near top-right outer border (checked near both perimeter right edge & framebuffer width).
        if (width >= 40) {
            val anchors = buildList {
                if (hintRightX != null && hintRightX in CELLS..width) add(hintRightX)
                add(width)
            }
            for (anchor in anchors) {
                val minX = maxOf(0, anchor - 34)
                val maxX = minOf(width - CELLS, anchor - CELLS + 2)
                for (swapped in swaps) {
                    for (y in 0..6) {
                        for (x in minX..maxX) {
                            readWithCell(pixels, width, height, stride, x, y, swapped, cellSize = 1, heightPx = 1)
                                ?.let { return Decoded(it.seq, it.kind, x, y, swapped, 1) }
                        }
                    }
                }
            }
        }
        if (width < OFFSET_X + CELLS * CELL) return null
        if (hintOx != null && hintOy != null) {
            for (swapped in swaps) {
                for (dy in -2..3) for (dx in -3..3) {
                    val ox = hintOx + OFFSET_X + dx
                    val oy = hintOy + dy
                    read(pixels, width, height, stride, ox, oy, swapped)
                        ?.let { return Decoded(it.seq, it.kind, ox, oy, swapped, CELL) }
                }
            }
        }
        for (swapped in swaps) {
            for (y in 0..5) {
                for (x in (OFFSET_X - 8)..(OFFSET_X + 8)) {
                    read(pixels, width, height, stride, x, y, swapped)
                        ?.let { return Decoded(it.seq, it.kind, x, y, swapped, CELL) }
                }
            }
        }
        return null
    }

    internal fun read(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        ox: Int,
        oy: Int,
        swapped: Boolean,
    ): Request? = readWithCell(pixels, width, height, stride, ox, oy, swapped, cellSize = CELL, heightPx = 2)

    internal fun readWithCell(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        ox: Int,
        oy: Int,
        swapped: Boolean,
        cellSize: Int,
        heightPx: Int,
    ): Request? {
        if (ox < 0 || oy < 0 || ox + CELLS * cellSize > width || oy + heightPx > height) return null
        val xOff = if (cellSize > 1) 1 else 0
        if (signature(color(pixels, width, height, stride, ox + xOff, oy, swapped)) != 3) return null
        if (signature(color(pixels, width, height, stride, ox + cellSize + xOff, oy, swapped)) != 4) return null
        if (signature(color(pixels, width, height, stride, ox + 2 * cellSize + xOff, oy, swapped)) != 7) return null
        if (signature(color(pixels, width, height, stride, ox + 3 * cellSize + xOff, oy, swapped)) != 5) return null
        val kind = when (signature(color(pixels, width, height, stride, ox + 4 * cellSize + xOff, oy, swapped))) {
            0 -> KIND_IDLE
            2 -> KIND_CLICK
            1 -> KIND_AUTORUN
            6 -> KIND_TURN_LEFT
            4 -> KIND_TURN_RIGHT
            3 -> KIND_LOOK_LEFT
            5 -> KIND_LOOK_RIGHT
            7 -> KIND_JUMP
            else -> return null
        }
        val d1 = paletteIndex(signature(color(pixels, width, height, stride, ox + 5 * cellSize + xOff, oy, swapped))) ?: return null
        val d2 = paletteIndex(signature(color(pixels, width, height, stride, ox + 6 * cellSize + xOff, oy, swapped))) ?: return null
        val check = paletteIndex(signature(color(pixels, width, height, stride, ox + 7 * cellSize + xOff, oy, swapped))) ?: return null
        if (check != (d1 + d2 + kind) % 6) return null
        val seq = d1 * 6 + d2 + 1
        if (seq !in 1..SEQ_MOD) return null
        return Request(seq, kind)
    }

    internal fun paintCell1x1(pixels: IntArray, stride: Int, ox: Int, oy: Int, cell: Int, rgb: Int) {
        pixels[oy * stride + ox + cell] = rgb or 0xFF000000.toInt()
    }

    /** Fills a 4x2 cell with an opaque colour; used by tests to build a synthetic strip. */
    internal fun paintCell(pixels: IntArray, stride: Int, ox: Int, oy: Int, cell: Int, rgb: Int) {
        val x0 = ox + cell * CELL
        for (y in oy until oy + 2) for (x in x0 until x0 + CELL) {
            pixels[y * stride + x] = rgb or 0xFF000000.toInt()
        }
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
        return if (swapped) ((c and 255) shl 16) or (c and 0xff00) or (c ushr 16 and 255) else c
    }

    private fun signature(c: Int): Int =
        (if (c shr 16 and 255 > 127) 4 else 0) +
            (if (c shr 8 and 255 > 127) 2 else 0) +
            (if (c and 255 > 127) 1 else 0)

    private fun paletteIndex(signature: Int): Int? = when (signature) {
        4 -> 0
        2 -> 1
        1 -> 2
        6 -> 3
        3 -> 4
        5 -> 5
        else -> null
    }
}
