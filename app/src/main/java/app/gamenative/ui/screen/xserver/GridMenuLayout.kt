package app.gamenative.ui.screen.xserver

import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sqrt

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

    /**
     * Place a touch-opened grid next to its opener when there is enough space.
     *
     * When [openerTop] is set (control-button open), prefer sitting just above that edge with a
     * small gap so the grid does not cover the finger or the button. Falls back to the older
     * above/below/side placement around [y] when there is no room above the button.
     */
    fun centerNear(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        margin: Float,
        adjacent: Boolean,
        openerTop: Float? = null,
        gap: Float = margin,
    ): Pair<Float, Float> {
        val mx = halfWidth + margin
        val my = halfHeight + margin
        fun clamp(value: Float, size: Float, edge: Float) =
            if (size <= 2f * edge) size / 2f else value.coerceIn(edge, size - edge)
        if (adjacent) {
            val top = openerTop
            if (top != null) {
                val above = top - gap - halfHeight
                if (above >= my) return clamp(x, width, mx) to above
            }
            if (y - halfHeight - margin >= my) return clamp(x, width, mx) to (y - halfHeight - margin)
            if (y + halfHeight + margin <= height - my) return clamp(x, width, mx) to (y + halfHeight + margin)
            if (x - halfWidth - margin >= mx) return (x - halfWidth - margin) to clamp(y, height, my)
            if (x + halfWidth + margin <= width - mx) return (x + halfWidth + margin) to clamp(y, height, my)
        }
        return clamp(x, width, mx) to clamp(y, height, my)
    }

    companion object {
        /** Wheels get too cramped past this many cells, so they become grids. */
        const val AUTO_GRID_ABOVE = com.winlator.inputcontrols.RadialMenu.AUTO_GRID_ABOVE
        const val MAX_COUNT = 40
        private const val CELL_W_DP = 72f
        private const val CELL_H_DP = 52f
        private const val GAP_DP = 5f
        /** The size setting stays within a comfortable thumb target: about 58x42 dp up to 115x83 dp per cell. */
        private const val MIN_SCALE = .8f
        private const val MAX_SCALE = 1.6f
        /** Screen share the whole grid may take; edges keep a margin on top of that. */
        private const val MAX_WIDTH_SHARE = .92f
        private const val MAX_HEIGHT_SHARE = .85f

        /** One rule for drawing and hit testing: a grid menu, or any other style with too many cells. */
        fun usesGrid(style: com.winlator.inputcontrols.RadialMenu.Style, count: Int) =
            style == com.winlator.inputcontrols.RadialMenu.Style.GRID || count > AUTO_GRID_ABOVE

        /** Short-wide rectangles: columns never fewer than rows, about 1.4-2.0 times wider than tall. */
        fun columnsFor(count: Int): Int = when {
            count <= 3 -> count
            count == 4 -> 2
            count <= 6 -> 3
            count <= 8 -> 4
            count == 9 -> 3
            count <= 12 -> 4
            else -> {
                var rows = ceil(sqrt(count / 2.2)).toInt()
                // Keep the whole grid from stretching beyond about 2.4:1.
                while (((count + rows - 1) / rows).let { it * (CELL_W_DP + GAP_DP) - GAP_DP } >
                    2.4f * (rows * (CELL_H_DP + GAP_DP) - GAP_DP)) rows++
                (count + rows - 1) / rows
            }
        }

        fun create(count: Int, density: Float, width: Float, height: Float, sizePercent: Int = 100): GridMenuLayout {
            require(count in 1..MAX_COUNT)
            val columns = columnsFor(count)
            val rows = (count + columns - 1) / columns
            val cellWidth = CELL_W_DP * density
            val cellHeight = CELL_H_DP * density
            val gap = GAP_DP * density
            val totalWidth = columns * cellWidth + (columns - 1) * gap
            val totalHeight = rows * cellHeight + (rows - 1) * gap
            val margin = 8f * density
            val wanted = (sizePercent.coerceIn(50, 200) / 100f).coerceIn(MIN_SCALE, MAX_SCALE)
            // The screen always wins over the comfort range: a grid never overflows the viewport.
            val fitWidth = min(width - 2f * margin, width * MAX_WIDTH_SHARE).coerceAtLeast(1f)
            val fitHeight = min(height - 2f * margin, height * MAX_HEIGHT_SHARE).coerceAtLeast(1f)
            val scale = min(wanted, min(fitWidth / totalWidth, fitHeight / totalHeight))
            return GridMenuLayout(count, columns, rows, cellWidth * scale, cellHeight * scale, gap * scale)
        }
    }
}
