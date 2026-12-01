package app.gamenative.ui.screen.xserver

import kotlin.math.min

/** Rectangular cells share the same geometry for drawing and hit testing. */
internal class GridMenuLayout private constructor(
    val count: Int,
    val columns: Int,
    val rows: Int,
    val cellWidth: Float,
    val cellHeight: Float,
    val gap: Float,
) {
    val halfWidth = (columns * cellWidth + (columns - 1) * gap) / 2f
    val halfHeight = (rows * cellHeight + (rows - 1) * gap) / 2f

    fun left(index: Int) = -halfWidth + (index % columns) * (cellWidth + gap)
    fun top(index: Int) = -halfHeight + (index / columns) * (cellHeight + gap)

    fun slotAt(dx: Float, dy: Float): Int {
        if (!dx.isFinite() || !dy.isFinite()) return -1
        for (index in 0 until count) {
            val x = left(index)
            val y = top(index)
            if (dx >= x && dx < x + cellWidth && dy >= y && dy < y + cellHeight) return index
        }
        return -1
    }

    /** Place a touch-opened grid next to its opener when there is enough space. */
    fun centerNear(x: Float, y: Float, width: Float, height: Float, margin: Float, adjacent: Boolean): Pair<Float, Float> {
        val mx = halfWidth + margin
        val my = halfHeight + margin
        fun clamp(value: Float, size: Float, edge: Float) =
            if (size <= 2f * edge) size / 2f else value.coerceIn(edge, size - edge)
        if (adjacent) {
            if (y - halfHeight - margin >= my) return clamp(x, width, mx) to (y - halfHeight - margin)
            if (y + halfHeight + margin <= height - my) return clamp(x, width, mx) to (y + halfHeight + margin)
            if (x - halfWidth - margin >= mx) return (x - halfWidth - margin) to clamp(y, height, my)
            if (x + halfWidth + margin <= width - mx) return (x + halfWidth + margin) to clamp(y, height, my)
        }
        return clamp(x, width, mx) to clamp(y, height, my)
    }

    companion object {
        fun create(count: Int, density: Float, width: Float, height: Float, sizePercent: Int = 100): GridMenuLayout {
            require(count in 1..12)
            val columns = when (count) {
                1 -> 1
                2, 4 -> 2
                in 3..9 -> 3
                else -> 4
            }
            val rows = (count + columns - 1) / columns
            val cellWidth = 72f * density
            val cellHeight = 52f * density
            val gap = 5f * density
            val totalWidth = columns * cellWidth + (columns - 1) * gap
            val totalHeight = rows * cellHeight + (rows - 1) * gap
            val margin = 8f * density
            val scale = min(sizePercent.coerceIn(50, 200) / 100f, min((width - 2f * margin).coerceAtLeast(1f) / totalWidth,
                (height - 2f * margin).coerceAtLeast(1f) / totalHeight))
            return GridMenuLayout(count, columns, rows, cellWidth * scale, cellHeight * scale, gap * scale)
        }
    }
}
