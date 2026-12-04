package app.gamenative.actionbar

import java.nio.IntBuffer
import kotlin.math.atan2

/** Paints Lua relay words, and optionally the secret-driven progress strips and dials, like the GPU would. */
internal class WirePixels(private val words: List<Int>, val slots: Int, extraRows: Int = 0, threatRows: Boolean = false) {
    companion object {
        const val STRIDE = 320
        fun csv(name: String): List<List<Int>> =
            WirePixels::class.java.getResourceAsStream("/actionbar/$name")!!.bufferedReader().readLines()
                .filter { it.isNotBlank() }.map { line -> line.trim().split(',').map(String::toInt) }
    }
    private val tail = 24 + 7 * slots
    private val barEnd = tail + 1 + ActionBarWire.IDENTITY_CELLS + EnemyWire.CELLS + 3 + slots
    val stripRow = barEnd / 64 + 1
    val dialRow = stripRow + (slots + 3) / 4
    val height = maxOf((words.size + 63) / 64 * 2, (dialRow + (slots + 15) / 16 * 8) * 2,
        (PartyWire.stripRow(PartyWire.start(slots)) + PartyWire.STRIP_ROWS) * 2,
        if (threatRows) (EnemyThreat.row(slots) + 8) * 2 else 0) + extraRows
    val pixels: IntBuffer = IntBuffer.allocate(STRIDE * height)

    init {
        for ((i, v) in words.withIndex()) {
            fun channel(shift: Int): Int { val n = (v shr shift and 15); return n * n + 2 * n }
            val rgb = channel(8) shl 16 or (channel(4) shl 8) or channel(0)
            repeat(2) { y -> repeat(4) { x -> pixels.put((i / 64 * 2 + y) * STRIDE + i % 64 * 4 + x, rgb) } }
        }
    }

    private fun grey(level: Float): Int { val c = (level.coerceIn(0f, 1f) * 255 + .5f).toInt(); return c shl 16 or (c shl 8) or c }

    fun strip(i: Int, fill: Float) = drawStrip(i % 4 * 64, (stripRow + i / 4) * 2, fill)

    /** The health strip below the party trailer for entry [e] (0 = player), as the StatusBar widget would draw it. */
    fun partyStrip(e: Int, fill: Float) =
        drawStrip(e % 4 * 64, (PartyWire.stripRow(PartyWire.start(slots)) + e / 4) * 2, fill)

    /** The threat strip of enemy number [k] (1..12), as the StatusBar driven by a secret status would draw it. */
    fun threatStrip(k: Int, fill: Float) = drawStrip((k - 1) % 4 * 64, (EnemyThreat.stripRow(slots) + (k - 1) / 4) * 2, fill)

    private fun drawStrip(x0: Int, y0: Int, fill: Float) {
        val lit = fill * 60
        for (y in y0..y0 + 1) for (x in 0 until 64) {
            val p = x - 2
            val level = if (p < 0 || p >= 60) 0f else (lit - p).coerceIn(0f, 1f)
            pixels.put(y * STRIDE + x0 + x, grey(level))
        }
    }

    /** A clockwise Cooldown swipe whose covered sector is the remaining fraction. */
    fun dial(i: Int, remaining: Float) {
        val x0 = i % 16 * 16
        val y0 = (dialRow + i / 16 * 8) * 2
        for (y in 0 until 16) for (x in 0 until 16) {
            var angle = atan2(x + .5 - 8, 8 - (y + .5))
            if (angle < 0) angle += 2 * Math.PI
            val lit = x in 2..13 && y in 2..13 && angle >= 2 * Math.PI * (1 - remaining)
            pixels.put((y0 + y) * STRIDE + x0 + x, grey(if (lit) 1f else 0f))
        }
    }

    fun decode(readIdentity: Boolean = false) = ActionBarWire.decode(pixels, 256, height, STRIDE, readIdentity)
}
