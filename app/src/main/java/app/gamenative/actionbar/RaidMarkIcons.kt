package app.gamenative.actionbar

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.winlator.inputcontrols.RadialMenu
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Procedural raid-target glyphs (star…skull + clear) drawn for the 「团队标记」 radial menu.
 * Shapes only — no Blizzard artwork.
 */
object RaidMarkIcons {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val oval = RectF()

    /** Canonical WoW marker colours (star yellow … skull white). */
    private val COLORS = intArrayOf(
        0xFFFFD200.toInt(), // 1 star
        0xFFFF7C0A.toInt(), // 2 circle
        0xFFDE47EB.toInt(), // 3 diamond
        0xFF2AD400.toInt(), // 4 triangle
        0xFF80CCFF.toInt(), // 5 moon
        0xFF00A8FF.toInt(), // 6 square
        0xFFFF1A1A.toInt(), // 7 cross
        0xFFFFFFFF.toInt(), // 8 skull
        0xFFB0B8C4.toInt(), // 9 clear
    )

    @JvmStatic fun draw(canvas: Canvas, mark: Int, x: Float, y: Float, side: Float, active: Boolean = false) {
        if (mark !in 1..RadialMenu.MAX_RAID_MARK || side < 4f) return
        val r = side * 0.42f
        val color = COLORS[mark - 1]
        // Dark disc so bright marks stay readable on any wedge.
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(if (active) 230 else 200, 18, 22, 30)
        canvas.drawCircle(x, y, r * 1.15f, paint)
        paint.color = color
        when (mark) {
            1 -> drawStar(canvas, x, y, r)
            2 -> canvas.drawCircle(x, y, r * 0.72f, paint)
            3 -> drawDiamond(canvas, x, y, r * 0.78f)
            4 -> drawTriangle(canvas, x, y, r * 0.85f)
            5 -> drawMoon(canvas, x, y, r * 0.78f, color)
            6 -> {
                val s = r * 0.7f
                canvas.drawRect(x - s, y - s, x + s, y + s, paint)
            }
            7 -> drawCross(canvas, x, y, r * 0.78f)
            8 -> drawSkull(canvas, x, y, r * 0.82f)
            RadialMenu.RAID_MARK_CLEAR -> drawClear(canvas, x, y, r * 0.75f)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1.2f, r * 0.1f)
        paint.color = Color.argb(180, 0, 0, 0)
        canvas.drawCircle(x, y, r * 1.15f, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawStar(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        path.rewind()
        val outer = r * 0.9f
        val inner = r * 0.38f
        for (i in 0 until 10) {
            val a = Math.toRadians((-90 + i * 36).toDouble())
            val rad = if (i % 2 == 0) outer else inner
            val px = cx + (cos(a) * rad).toFloat()
            val py = cy + (sin(a) * rad).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawDiamond(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        path.rewind()
        path.moveTo(cx, cy - r)
        path.lineTo(cx + r, cy)
        path.lineTo(cx, cy + r)
        path.lineTo(cx - r, cy)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawTriangle(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        path.rewind()
        path.moveTo(cx, cy - r)
        path.lineTo(cx + r * 0.92f, cy + r * 0.72f)
        path.lineTo(cx - r * 0.92f, cy + r * 0.72f)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawMoon(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        canvas.drawCircle(cx - r * 0.08f, cy, r, paint)
        paint.color = Color.argb(Color.alpha(color), 18, 22, 30)
        canvas.drawCircle(cx + r * 0.38f, cy - r * 0.12f, r * 0.78f, paint)
        paint.color = color
    }

    private fun drawCross(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val t = r * 0.28f
        canvas.drawRect(cx - t, cy - r, cx + t, cy + r, paint)
        canvas.drawRect(cx - r, cy - t, cx + r, cy + t, paint)
    }

    private fun drawSkull(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Simplified skull: oval head + eye holes + jaw notch.
        oval.set(cx - r * 0.72f, cy - r * 0.85f, cx + r * 0.72f, cy + r * 0.35f)
        canvas.drawOval(oval, paint)
        canvas.drawRect(cx - r * 0.55f, cy + r * 0.05f, cx + r * 0.55f, cy + r * 0.72f, paint)
        paint.color = Color.rgb(28, 32, 40)
        canvas.drawCircle(cx - r * 0.28f, cy - r * 0.18f, r * 0.18f, paint)
        canvas.drawCircle(cx + r * 0.28f, cy - r * 0.18f, r * 0.18f, paint)
        canvas.drawRect(cx - r * 0.12f, cy + r * 0.22f, cx + r * 0.12f, cy + r * 0.55f, paint)
        paint.color = COLORS[7]
    }

    private fun drawClear(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(2.5f, r * 0.28f)
        paint.strokeCap = Paint.Cap.ROUND
        val s = r * 0.62f
        canvas.drawLine(cx - s, cy - s, cx + s, cy + s, paint)
        canvas.drawLine(cx + s, cy - s, cx - s, cy + s, paint)
        paint.style = Paint.Style.FILL
        paint.strokeCap = Paint.Cap.BUTT
    }
}
