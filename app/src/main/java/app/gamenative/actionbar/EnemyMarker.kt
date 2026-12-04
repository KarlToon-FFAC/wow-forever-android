package app.gamenative.actionbar

import java.nio.IntBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Machine-readable micro-marker the addon draws on each numbered enemy's health bar, vertically centred
 * and 24 pixels left of the bar's centre; its centre is the click point.
 *
 * At one UI unit per physical pixel it is a 22x7 block: a 1-pixel black border around five 4x5 cells
 * `[white][d1][d2][check][white]`. Data cells use six saturated colours (red, green, blue, yellow,
 * cyan, magenta), so every channel is either fully on or off and survives scaling, blending at cell
 * edges and mild noise. Number k (1..13) is v = k - 1 with d1 = v / 6, d2 = v % 6 and
 * check = (d1 + d2 + 4) % 6; any single wrong data cell fails the check. Shared with ActionBars.lua.
 * Numbers 1..12 mark the numbered non-friendly plates; [TARGET] marks the current target's plate when
 * that plate has no number (a friendly or non-attackable NPC, or a 13th enemy).
 */
internal object EnemyMarker {
    const val TARGET = 13
    /** Bar markers use 1..[TARGET]; the badge in front of number k is [badgeIndex]. */
    const val BADGE_BASE = TARGET
    const val MAX_INDEX = BADGE_BASE + 12
    const val CELLS = 5
    const val CELL_WIDTH = 4
    const val CELL_HEIGHT = 5
    /** Colour classes as red*4 + green*2 + blue: R, G, B, Y, C, M. */
    val PALETTE = intArrayOf(4, 2, 1, 6, 3, 5)
    private const val WHITE = 7

    fun encode(index: Int): IntArray {
        require(index in 1..MAX_INDEX)
        val v = index - 1
        val d1 = v / 6
        val d2 = v % 6
        return intArrayOf(WHITE, PALETTE[d1], PALETTE[d2], PALETTE[(d1 + d2 + 4) % 6], WHITE)
    }

    /** Number for five colour classes, or 0 when the cells are not a valid marker. */
    fun decode(classes: IntArray): Int {
        if (classes.size != CELLS || classes[0] != WHITE || classes[4] != WHITE) return 0
        val d1 = PALETTE.indexOf(classes[1])
        val d2 = PALETTE.indexOf(classes[2])
        val check = PALETTE.indexOf(classes[3])
        if (d1 < 0 || d2 < 0 || check != (d1 + d2 + 4) % 6) return 0
        return (d1 * 6 + d2 + 1).takeIf { it <= MAX_INDEX } ?: 0
    }

    /** Machine-readable marker on the numbered badge in front of the plate, scanned as [BADGE_BASE] + k. */
    fun isBadge(index: Int) = index in (BADGE_BASE + 1)..(BADGE_BASE + 12)
    fun badgeIndex(number: Int) = BADGE_BASE + number
    /** The enemy number 1..12, or [TARGET], for a bar or badge marker index. */
    fun numberOf(index: Int) = if (isBadge(index)) index - BADGE_BASE else index

    /** Centre of a marker in frame-buffer pixels, with the number of scan rows that confirmed it. */
    data class Hit(val index: Int, val x: Float, val y: Float, val cellWidth: Float, val rows: Int)

    /**
     * Finds every marker in one frame. Reads the mapped buffer in place (no copy) on every second row,
     * so a marker at least 2 pixels tall is always crossed. A number seen at two distant places is
     * ambiguous and left out, so the caller falls back to cycling instead of clicking a guess.
     *
     * [left], [top], [right] and [bottom] (buffer pixels, end exclusive) limit where a marker may start, so
     * a tracker can look only around a marker's last place; a marker reaching past the edge still reads.
     */
    fun scan(pixels: IntBuffer, width: Int, height: Int, stride: Int, swapped: Boolean = false,
             left: Int = 0, top: Int = 0, right: Int = width, bottom: Int = height): Map<Int, Hit> {
        val reader = Reader(pixels, width, height, stride, swapped)
        val found = HashMap<Int, MutableList<Hit>>()
        val x0 = left.coerceAtLeast(1)
        val x1 = minOf(right, width - 10)
        var y = top.coerceAtLeast(0)
        val y1 = minOf(bottom, height)
        while (y < y1) {
            var x = x0
            while (x < x1) {
                if (!reader.white(x, y) || !(reader.dark(x - 1, y) || reader.dark(x - 2, y))) { x++; continue }
                val hit = reader.read(x, y)
                if (hit == null) { x++; continue }
                val list = found.getOrPut(hit.index) { mutableListOf() }
                val same = list.indexOfFirst { abs(it.x - hit.x) <= hit.cellWidth * 2 && abs(it.y - hit.y) <= hit.cellWidth * 2 }
                if (same >= 0) list[same] = list[same].copy(rows = list[same].rows + 1) else list += hit
                x += (hit.cellWidth * CELLS).toInt().coerceAtLeast(1)
            }
            y += 2
        }
        return found.mapNotNull { (index, hits) -> hits.singleOrNull()?.let { index to it } }.toMap()
    }

    private class Reader(val pixels: IntBuffer, val width: Int, val height: Int, val stride: Int, val swapped: Boolean) {
        private val limit = pixels.limit()
        fun pixel(x: Int, y: Int): Int {
            if (x < 0 || y < 0 || x >= width || y >= height) return -1
            val offset = y.toLong() * stride + x
            if (offset >= limit) return -1
            val c = pixels.get(offset.toInt())
            return if (swapped) ((c and 255) shl 16) or (c and 0xff00) or (c ushr 16 and 255) else c and 0xffffff
        }
        /** Colour class, or -1 when any channel sits between clearly off and clearly on. */
        fun colourClass(x: Int, y: Int): Int {
            val c = pixel(x, y)
            if (c < 0) return -1
            var out = 0
            for (shift in intArrayOf(16, 8, 0)) {
                val v = c ushr shift and 255
                out = out shl 1
                if (v >= ON) out = out or 1 else if (v > OFF) return -1
            }
            return out
        }
        fun white(x: Int, y: Int) = colourClass(x, y) == WHITE
        /** Border pixels may be blended with their neighbours; only require them to be clearly dim. */
        fun dark(x: Int, y: Int): Boolean {
            val c = pixel(x, y)
            return c >= 0 && (c ushr 16 and 255) < DIM && (c ushr 8 and 255) < DIM && (c and 255) < DIM
        }
        private fun whiteRun(x: Int, y: Int, max: Int): Int {
            var n = 0
            while (n < max && white(x + n, y)) n++
            return n
        }

        fun read(x: Int, y: Int): Hit? {
            val first = whiteRun(x, y, MAX_CELL + 1)
            if (first < MIN_CELL || first > MAX_CELL) return null
            // The closing sentinel starts about four cells later; its end fixes the real cell pitch. On a
            // half-pixel position each cell loses one edge column to blending, so the first run can be a
            // pixel short of the pitch and the search reaches one pixel per cell further.
            val guess = first.toFloat()
            var endB = -1
            val from = (x + 3.5f * guess).toInt()
            val to = (x + 4.5f * (guess + 1f)).roundToInt()
            for (sx in from..to) if (white(sx, y)) {
                val run = whiteRun(sx, y, MAX_CELL + 2)
                if (run >= MIN_CELL - 1) { endB = sx + run; break }
            }
            if (endB < 0) return null
            val pitch = (endB - x) / CELLS.toFloat()
            if (pitch < MIN_CELL - .5f || abs(pitch - guess) > guess * .35f + 1f) return null
            if (!dark(endB, y) && !dark(endB + 1, y)) return null
            // Vertical extent of the first sentinel, bordered by dark pixels above and below.
            val column = (x + pitch / 2f).toInt()
            var top = y
            while (top > 0 && white(column, top - 1) && y - top <= MAX_CELL * 2) top--
            var bottom = y
            while (white(column, bottom + 1) && bottom - y <= MAX_CELL * 2) bottom++
            val tall = bottom - top + 1
            if (tall < 2 || tall < pitch * .6f || tall > pitch * 2.2f + 2) return null
            if (!(dark(column, top - 1) || dark(column, top - 2)) || !(dark(column, bottom + 1) || dark(column, bottom + 2))) return null
            val middle = (top + bottom) / 2
            val index = cellsAt(x, middle, pitch) ?: return null
            // A second row inside the marker must agree, so a one-row coincidence never counts.
            val other = if (middle != y) y else if (bottom > middle) middle + 1 else middle - 1
            if (cellsAt(x, other, pitch) != index) return null
            return Hit(index, x + pitch * CELLS / 2f, (top + bottom + 1) / 2f, pitch, 1)
        }

        private fun cellsAt(x: Int, y: Int, pitch: Float): Int? {
            val classes = IntArray(CELLS) { colourClass((x + pitch * (it + .5f)).toInt(), y) }
            return decode(classes).takeIf { it > 0 }
        }
    }

    private const val ON = 165
    private const val OFF = 90
    private const val DIM = 110
    private const val MIN_CELL = 2
    private const val MAX_CELL = 14

    /** Test and preview helper: draws marker [index] with its border, [scale] pixels per UI unit. */
    fun draw(target: IntArray, stride: Int, left: Int, top: Int, index: Int, scale: Float = 1f, swapped: Boolean = false) {
        val classes = encode(index)
        val w = ((CELLS * CELL_WIDTH + 2) * scale).roundToInt()
        val h = ((CELL_HEIGHT + 2) * scale).roundToInt()
        for (py in 0 until h) for (px in 0 until w) {
            val ux = (px + .5f) / scale - 1f
            val uy = (py + .5f) / scale - 1f
            val cls = if (ux < 0 || uy < 0 || ux >= CELLS * CELL_WIDTH || uy >= CELL_HEIGHT) 0
                else classes[(ux / CELL_WIDTH).toInt()]
            var c = (if (cls and 4 != 0) 0xff0000 else 0) or (if (cls and 2 != 0) 0xff00 else 0) or (if (cls and 1 != 0) 0xff else 0)
            if (swapped) c = ((c and 255) shl 16) or (c and 0xff00) or (c ushr 16 and 255)
            val i = (top + py) * stride + left + px
            if (i in target.indices && left + px < stride) target[i] = c or (0xff shl 24)
        }
    }
}
