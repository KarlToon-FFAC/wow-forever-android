package app.gamenative.actionbar

import java.nio.IntBuffer

/**
 * Tiny color strip [WFP_SoftKeyboard] paints when an EditBox has keyboard focus.
 * Sits just to the right of the navigation request strip ([NavRequestWire.OFFSET_X] + 8 cells).
 *
 * Cells 0–2 signature, 3 focused, 4–5 seq digits, 6 checksum. [seq] bumps when the player
 * taps an already-focused EditBox so the launcher can re-show the Android IME after dismiss.
 */
internal object SoftKeyboardFocusWire {
    const val CELL = 4
    const val CELLS = 7
    /** Physical x of cell 0: nav strip ends at OFFSET_X + 8*CELL = 288. */
    const val OFFSET_X = NavRequestWire.OFFSET_X + NavRequestWire.CELLS * NavRequestWire.CELL
    const val SEQ_MOD = 35

    data class State(val focused: Boolean, val seq: Int)

    fun decode(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        hintOx: Int? = null,
        hintOy: Int? = null,
        swappedHint: Boolean? = null,
        hintRightX: Int? = null,
    ): State? {
        if (height < 2 || stride < width) return null
        val swaps = if (swappedHint != null) listOf(swappedHint) else listOf(false, true)
        // v2: 1px-wide strip near top-right outer border (-2px from right, 2px tall).
        // Scan tightly around [anchor - 12 .. anchor - CELLS + 2] so we never overlap the
        // navigation request strip further left (which previously caused false idle hits).
        if (width >= 20) {
            val anchors = buildList {
                if (hintRightX != null && hintRightX in CELLS..width) add(hintRightX)
                add(width)
            }
            for (anchor in anchors) {
                val minX = maxOf(0, anchor - 12)
                val maxX = minOf(width - CELLS, anchor - CELLS + 2)
                for (swapped in swaps) {
                    for (y in 0..6) {
                        for (x in minX..maxX) {
                            readWithCell(pixels, width, height, stride, x, y, swapped, cellSize = 1, heightPx = 1)
                                ?.let { return it }
                        }
                    }
                }
            }
        }
        if (width < OFFSET_X + CELLS * CELL) return null
        if (hintOx != null && hintOy != null) {
            for (swapped in swaps) {
                for (dy in -2..3) for (dx in -3..3) {
                    read(pixels, width, height, stride, hintOx + OFFSET_X + dx, hintOy + dy, swapped)
                        ?.let { return it }
                }
            }
        }
        for (swapped in swaps) {
            for (y in 0..5) {
                for (x in (OFFSET_X - 8)..(OFFSET_X + 8)) {
                    read(pixels, width, height, stride, x, y, swapped)?.let { return it }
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
    ): State? = readWithCell(pixels, width, height, stride, ox, oy, swapped, cellSize = CELL, heightPx = 2)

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
    ): State? {
        if (ox < 0 || oy < 0 || ox + CELLS * cellSize > width || oy + heightPx > height) return null
        val xOff = if (cellSize > 1) 1 else 0
        // Signature: magenta, cyan, yellow
        if (signature(color(pixels, width, height, stride, ox + xOff, oy, swapped)) != 5) return null
        if (signature(color(pixels, width, height, stride, ox + cellSize + xOff, oy, swapped)) != 3) return null
        if (signature(color(pixels, width, height, stride, ox + 2 * cellSize + xOff, oy, swapped)) != 6) return null
        val focusSig = signature(color(pixels, width, height, stride, ox + 3 * cellSize + xOff, oy, swapped))
        if (focusSig != 0 && focusSig != 7) return null
        val focused = focusSig == 7
        val d1 = paletteIndex(signature(color(pixels, width, height, stride, ox + 4 * cellSize + xOff, oy, swapped))) ?: return null
        val d2 = paletteIndex(signature(color(pixels, width, height, stride, ox + 5 * cellSize + xOff, oy, swapped))) ?: return null
        val check = paletteIndex(signature(color(pixels, width, height, stride, ox + 6 * cellSize + xOff, oy, swapped))) ?: return null
        val focusBit = if (focused) 1 else 0
        if (check != (d1 + d2 + focusBit) % 6) return null
        val seq = if (!focused) 0 else d1 * 6 + d2 + 1
        if (focused && seq !in 1..SEQ_MOD) return null
        return State(focused, seq)
    }

    internal fun paintCell1x1(pixels: IntArray, stride: Int, ox: Int, oy: Int, cell: Int, rgb: Int) {
        pixels[oy * stride + ox + cell] = rgb or 0xFF000000.toInt()
    }

    internal fun paintCell(pixels: IntArray, stride: Int, ox: Int, oy: Int, cell: Int, rgb: Int) {
        val x0 = ox + cell * CELL
        for (y in oy until oy + 2) for (x in x0 until x0 + CELL) {
            pixels[y * stride + x] = rgb or 0xFF000000.toInt()
        }
    }

    /** Palette matching Navigation.lua / SoftKeyboard.lua (R,G,B as 0x00RRGGBB). */
    internal val PALETTE = intArrayOf(
        0x00FF0000, // red
        0x0000FF00, // green
        0x000000FF, // blue
        0x00FFFF00, // yellow
        0x0000FFFF, // cyan
        0x00FF00FF, // magenta
    )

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
