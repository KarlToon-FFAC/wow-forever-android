package app.gamenative.actionbar

import android.graphics.Bitmap
import android.os.Looper
import android.os.SystemClock
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import java.nio.IntBuffer

/**
 * Captures dungeon/instance enemy names when WoW 12.0 / Forever 1.60.1 marks `UnitName("nameplateN")`
 * as a Midnight secret string (unreadable to Lua bytes, but legally renderable by Blizzard's own
 * `FontString:SetText(UnitName(unit))`).
 *
 * When the enemy radial menu opens and any nearby enemy lacks a plain UTF-8 name, [requestCapture]
 * injects [CHORD] (`ALT-CTRL-SHIFT-HOME`, pre-bound out of combat by `ActionBars.lua`). The addon
 * briefly renders `WFP_EnemyNameAtlas` at `TOPLEFT(8, -12)` for ~0.24s, [consumePixels] crops each
 * white-on-black cell into an anti-aliased alpha [Bitmap], and `RadialMenuOverlayView` draws it
 * tinted in the enemy's badge colour.
 */
object EnemyNameAtlas {
    /** Must match `ENEMY_NAME_SNAP_KEY` in ActionBars.lua. */
    const val CHORD = "ALT-CTRL-SHIFT-HOME"
    const val CELL_W = 116
    const val CELL_H = 22
    const val HEADER_H = 2
    const val HEADER_CELLS = 21
    const val MAX_SLOTS = EnemyWire.MAX_SLOTS

    private const val REQUEST_COOLDOWN_MS = 180L
    private const val CAPTURE_WINDOW_MS = 500L
    private const val MIN_LUMA = 22

    internal data class Glyph(val width: Int, val height: Int, val argb: IntArray) {
        fun toBitmap(): Bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
    }

    internal data class Capture(val seq: Int, val cols: Int, val rows: Int, val glyphs: Map<Int, Glyph>)

    @Volatile private var server: XServer? = null
    @Volatile private var pendingUntilMs = 0L
    @Volatile private var lastRequestMs = 0L
    @Volatile private var lastSeq = -1
    @Volatile internal var clock: () -> Long = { SystemClock.uptimeMillis() }
    private val main by lazy { android.os.Handler(Looper.getMainLooper()) }

    @JvmStatic fun attachServer(xServer: XServer?) {
        server = xServer
    }

    fun isPending(now: Long = clock()): Boolean = now < pendingUntilMs

    /** Requests a fresh secret-name bitmap capture from WoW; safe to call during combat. */
    fun requestCapture(): Boolean {
        val xServer = server ?: return false
        if (xServer.keyboard == null) return false
        val now = clock()
        pendingUntilMs = now + CAPTURE_WINDOW_MS
        EnemySync.capturingNames = true
        if (now - lastRequestMs < REQUEST_COOLDOWN_MS) return true
        lastRequestMs = now
        main.post { tapChord(xServer) }
        return true
    }

    @JvmStatic fun consumePixels(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        swappedHint: Boolean? = null,
    ) {
        val now = clock()
        if (now >= pendingUntilMs) {
            if (EnemySync.capturingNames) EnemySync.capturingNames = false
            return
        }
        val capture = decode(pixels, width, height, stride, swappedHint) ?: return
        val bitmaps = HashMap<Int, Bitmap>(capture.glyphs.size)
        for ((k, glyph) in capture.glyphs) {
            runCatching { glyph.toBitmap() }.getOrNull()?.let { bitmaps[k] = it }
        }
        lastSeq = capture.seq
        pendingUntilMs = 0L
        EnemySync.capturingNames = false
        EnemySync.updateNameBitmaps(bitmaps, now)
    }

    internal fun decode(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        swappedHint: Boolean? = null,
    ): Capture? {
        if (width < HEADER_CELLS + 8 || height < 24 || stride < width) return null
        val swaps = if (swappedHint != null) listOf(swappedHint) else listOf(false, true)
        val maxX = minOf(24, width - HEADER_CELLS)
        val maxY = minOf(26, height - CELL_H - 1)
        for (swapped in swaps) {
            for (y in 4..maxY) {
                for (x in 0..maxX) {
                    val header = readHeader(pixels, width, height, stride, x, y, swapped) ?: continue
                    val (seq, cols, rows, mask) = header
                    // Header is 2px tall: if row y+1 also carries the header signature, cells start at y+2.
                    val headerRows = if (y + 1 <= maxY && readHeader(pixels, width, height, stride, x, y + 1, swapped) != null) 2 else 1
                    val cellsTop = y + headerRows
                    if (x + cols * CELL_W > width || cellsTop + rows * CELL_H > height) continue
                    val glyphs = HashMap<Int, Glyph>()
                    for (k in 1..MAX_SLOTS) {
                        if ((mask and (1 shl (k - 1))) == 0) continue
                        val col = (k - 1) % cols
                        val row = (k - 1) / cols
                        if (row >= rows) continue
                        extractGlyph(pixels, width, height, stride, x + col * CELL_W, cellsTop + row * CELL_H)
                            ?.let { glyphs[k] = it }
                    }
                    return Capture(seq, cols, rows, glyphs)
                }
            }
        }
        return null
    }

    private data class Header(val seq: Int, val cols: Int, val rows: Int, val mask: Int)

    private fun readHeader(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        ox: Int,
        oy: Int,
        swapped: Boolean,
    ): Header? {
        // Signature: magenta (5), yellow (6), cyan (3), green (2)
        if (signature(color(pixels, width, height, stride, ox, oy, swapped)) != 5) return null
        if (signature(color(pixels, width, height, stride, ox + 1, oy, swapped)) != 6) return null
        if (signature(color(pixels, width, height, stride, ox + 2, oy, swapped)) != 3) return null
        if (signature(color(pixels, width, height, stride, ox + 3, oy, swapped)) != 2) return null
        val seq = paletteIndex(signature(color(pixels, width, height, stride, ox + 4, oy, swapped))) ?: return null
        val colsIdx = paletteIndex(signature(color(pixels, width, height, stride, ox + 5, oy, swapped))) ?: return null
        val rowsIdx = paletteIndex(signature(color(pixels, width, height, stride, ox + 6, oy, swapped))) ?: return null
        val cols = colsIdx + 1
        val rows = rowsIdx + 1
        var mask = 0
        for (k in 0 until MAX_SLOTS) {
            val s = signature(color(pixels, width, height, stride, ox + 7 + k, oy, swapped))
            if (s != 0 && s != 7) return null
            if (s == 7) mask = mask or (1 shl k)
        }
        val d1 = paletteIndex(signature(color(pixels, width, height, stride, ox + 19, oy, swapped))) ?: return null
        val d2 = paletteIndex(signature(color(pixels, width, height, stride, ox + 20, oy, swapped))) ?: return null
        val maskLo = mask and 0x3F
        val maskHi = (mask ushr 6) and 0x3F
        val expected = (seq + cols * 3 + rows * 7 + maskLo * 5 + maskHi * 11) % 36
        if (d1 * 6 + d2 != expected) return null
        return Header(seq, cols, rows, mask)
    }

    private fun extractGlyph(
        pixels: IntBuffer,
        width: Int,
        height: Int,
        stride: Int,
        cellX: Int,
        cellY: Int,
    ): Glyph? {
        var minX = CELL_W
        var minY = CELL_H
        var maxX = -1
        var maxY = -1
        // Skip 1px outer border inside cell to guard against sub-pixel bleed.
        for (dy in 1 until CELL_H - 1) {
            val py = cellY + dy
            if (py !in 0 until height) continue
            val rowOff = py.toLong() * stride
            for (dx in 1 until CELL_W - 1) {
                val px = cellX + dx
                if (px !in 0 until width) continue
                val off = rowOff + px
                if (off >= pixels.limit()) continue
                val luma = maxChannel(pixels.get(off.toInt()))
                if (luma >= MIN_LUMA) {
                    if (dx < minX) minX = dx
                    if (dx > maxX) maxX = dx
                    if (dy < minY) minY = dy
                    if (dy > maxY) maxY = dy
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        val padLeft = (minX - 1).coerceAtLeast(0)
        val padTop = (minY - 1).coerceAtLeast(0)
        val padRight = (maxX + 1).coerceAtMost(CELL_W - 1)
        val padBottom = (maxY + 1).coerceAtMost(CELL_H - 1)
        val outW = padRight - padLeft + 1
        val outH = padBottom - padTop + 1
        val argb = IntArray(outW * outH)
        for (y in 0 until outH) {
            val py = cellY + padTop + y
            val rowOff = py.toLong() * stride
            for (x in 0 until outW) {
                val px = cellX + padLeft + x
                val luma = maxChannel(pixels.get((rowOff + px).toInt()))
                // Boost slight sub-pixel anti-aliasing cleanly while keeping true black transparent.
                val alpha = if (luma < MIN_LUMA) 0 else ((luma * 255) / 235).coerceIn(0, 255)
                argb[y * outW + x] = (alpha shl 24) or 0x00FFFFFF
            }
        }
        return Glyph(outW, outH, argb)
    }

    internal fun resetForTest() {
        server = null
        pendingUntilMs = 0L
        lastRequestMs = 0L
        lastSeq = -1
        clock = { SystemClock.uptimeMillis() }
    }

    private fun tapChord(xServer: XServer) {
        val held = xServer.keyboard?.pressedKeys ?: return
        val mods = listOf(XKeycode.KEY_ALT_L, XKeycode.KEY_CTRL_L, XKeycode.KEY_SHIFT_L)
        val pressed = ArrayList<XKeycode>(mods.size)
        for (mod in mods) {
            if (!held.contains(mod.id)) {
                xServer.injectKeyPress(mod, 0, false)
                pressed.add(mod)
            }
        }
        xServer.injectKeyPress(XKeycode.KEY_HOME, 0, false)
        xServer.injectKeyRelease(XKeycode.KEY_HOME)
        for (index in pressed.indices.reversed()) xServer.injectKeyRelease(pressed[index])
    }

    private fun maxChannel(c: Int): Int {
        val r = (c ushr 16) and 255
        val g = (c ushr 8) and 255
        val b = c and 255
        return maxOf(r, maxOf(g, b))
    }

    private fun color(pixels: IntBuffer, width: Int, height: Int, stride: Int, x: Int, y: Int, swapped: Boolean): Int {
        val offset = y.toLong() * stride + x
        if (x !in 0 until width || y !in 0 until height || offset >= pixels.limit()) return 0
        val c = pixels.get(offset.toInt())
        return if (swapped) ((c and 255) shl 16) or (c and 0xff00) or (c ushr 16 and 255) else c
    }

    private fun signature(c: Int): Int =
        (if ((c ushr 16) and 255 > 127) 4 else 0) +
            (if ((c ushr 8) and 255 > 127) 2 else 0) +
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
