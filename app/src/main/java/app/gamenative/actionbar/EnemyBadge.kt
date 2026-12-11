package app.gamenative.actionbar

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface

/**
 * One colour per enemy number, shared with the in-game nameplate badges (enemyColors in
 * ActionBars.lua). Neighbouring numbers alternate warm and cool hues so adjacent wedges differ.
 */
object EnemyPalette {
    private val colors = intArrayOf(
        0xFFD60A, 0x22D3EE, 0xFB923C, 0x4ADE80, 0xF472B6, 0x3B82F6,
        0xF8FAFC, 0xA78BFA, 0xA3E635, 0x2DD4BF, 0xF87171, 0xD97706,
    )
    const val TARGET = 0xFFFFD21A.toInt()
    const val BOSS_FILL = 0xFFB91C1C.toInt()
    const val BOSS_GOLD = 0xFFFBBF24.toInt()
    const val BOSS_TEXT = 0xFFFEF08A.toInt()
    @JvmStatic fun color(index: Int): Int =
        if (index in 1..colors.size) 0xFF000000.toInt() or colors[index - 1] else Color.GRAY
}

/** Radial-menu face for an enemy slot, drawn to read like the badge on the matching nameplate. */
object EnemyBadge {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashes = DashPathEffect(floatArrayOf(6f, 5f), 0f)
    private val diamond = Path()
    private val crown = Path()

    internal fun draw(canvas: Canvas, index: Int, x: Float, y: Float, side: Float, enemy: EnemySlot?, alpha: Int = 255) {
        if (side < 2f || alpha <= 0) return
        val radius = side * .42f
        val color = EnemyPalette.color(index)
        val dim = if (enemy?.tapDenied == true) .6f else 1f
        val a = (alpha * dim).toInt()
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        if (enemy == null) {
            // Absent, friendly, dead or stale: grey disc that keeps a dashed rim in the slot colour.
            paint.color = Color.rgb(74, 82, 96); paint.alpha = alpha * 150 / 255
            canvas.drawCircle(x, y, radius, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = maxOf(1.5f, radius * .14f)
            paint.pathEffect = dashes; paint.color = color; paint.alpha = alpha * 140 / 255
            canvas.drawCircle(x, y, radius, paint)
            paint.pathEffect = null
            drawNumber(canvas, index, x, y, radius, Color.argb(alpha * 170 / 255, 220, 224, 230), alpha * 140 / 255)
            return
        }
        // Current target: soft gold halo and a solid gold ring, kept apart from the number's own
        // colour by the black edge so even the yellow #1 reads as "targeted".
        if (enemy.target) {
            paint.color = EnemyPalette.TARGET; paint.alpha = a * 80 / 255
            canvas.drawCircle(x, y, radius * 1.5f, paint)
            paint.alpha = a
            canvas.drawCircle(x, y, radius * 1.3f, paint)
        }
        if (enemy.isBoss) {
            paint.color = EnemyPalette.BOSS_FILL; paint.alpha = a
            canvas.drawCircle(x, y, radius * 1.2f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = maxOf(1f, radius * .11f)
            paint.color = EnemyPalette.BOSS_GOLD; paint.alpha = a
            canvas.drawCircle(x, y, radius * 1.2f, paint)
            paint.style = Paint.Style.FILL
        }
        paint.color = Color.BLACK; paint.alpha = a
        canvas.drawCircle(x, y, radius * 1.1f, paint)
        paint.color = color; paint.alpha = a
        canvas.drawCircle(x, y, radius * .92f, paint)
        drawNumber(canvas, index, x, y, radius, Color.argb(a, 255, 255, 255), a)
        if (enemy.isBoss) {
            drawBossCrown(canvas, x + radius * .80f, y - radius * .80f, radius * .46f, a)
        } else if (enemy.elite) {
            val s = radius * .36f
            val cx = x + radius * .82f
            val cy = y - radius * .82f
            diamond.rewind()
            diamond.moveTo(cx, cy - s); diamond.lineTo(cx + s, cy); diamond.lineTo(cx, cy + s); diamond.lineTo(cx - s, cy); diamond.close()
            paint.color = Color.rgb(255, 196, 40); paint.alpha = a
            canvas.drawPath(diamond, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = maxOf(1f, s * .3f); paint.color = Color.BLACK; paint.alpha = a
            canvas.drawPath(diamond, paint)
            paint.style = Paint.Style.FILL
        }
    }

    private fun drawBossCrown(canvas: Canvas, cx: Float, cy: Float, s: Float, alpha: Int) {
        val w = s * 1.05f
        val h = s * 0.88f
        crown.rewind()
        crown.moveTo(cx - w * 0.85f, cy + h * 0.72f)
        crown.lineTo(cx - w, cy - h * 0.45f)
        crown.lineTo(cx - w * 0.42f, cy + h * 0.08f)
        crown.lineTo(cx, cy - h * 0.90f)
        crown.lineTo(cx + w * 0.42f, cy + h * 0.08f)
        crown.lineTo(cx + w, cy - h * 0.45f)
        crown.lineTo(cx + w * 0.85f, cy + h * 0.72f)
        crown.close()
        paint.style = Paint.Style.FILL
        paint.color = EnemyPalette.BOSS_GOLD
        paint.alpha = alpha
        canvas.drawPath(crown, paint)
        paint.color = EnemyPalette.BOSS_FILL
        paint.alpha = alpha
        canvas.drawRect(cx - w * 0.75f, cy + h * 0.30f, cx + w * 0.75f, cy + h * 0.68f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(1f, s * 0.26f)
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = Color.BLACK
        paint.alpha = alpha
        canvas.drawPath(crown, paint)
        paint.style = Paint.Style.FILL
    }

    /**
     * Draws a compact crimson-gold "BOSS" badge pill anchored by its top-right corner,
     * returning the horizontal width consumed.
     */
    internal fun drawBossPill(
        canvas: Canvas,
        rightX: Float,
        topY: Float,
        textSize: Float,
        density: Float,
        alpha: Int = 255,
    ): Float {
        if (alpha <= 0 || textSize <= 1f) return 0f
        val tag = "BOSS"
        paint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        paint.textSize = textSize
        paint.textAlign = Paint.Align.CENTER
        paint.style = Paint.Style.FILL
        val tw = paint.measureText(tag)
        val padX = 2.6f * density
        val padY = 1.0f * density
        val textH = (-paint.ascent() + paint.descent()).coerceAtLeast(1f)
        val pillW = tw + padX * 2f
        val pillH = textH + padY * 2f
        val left = rightX - pillW
        val bottom = topY + pillH
        val corner = minOf(3f * density, pillH * 0.35f)
        paint.color = EnemyPalette.BOSS_FILL
        paint.alpha = (alpha * 235) / 255
        canvas.drawRoundRect(left, topY, rightX, bottom, corner, corner, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = maxOf(0.9f, 0.95f * density)
        paint.color = EnemyPalette.BOSS_GOLD
        paint.alpha = alpha
        canvas.drawRoundRect(left, topY, rightX, bottom, corner, corner, paint)
        paint.style = Paint.Style.FILL
        paint.color = EnemyPalette.BOSS_TEXT
        paint.alpha = alpha
        val baseline = topY + padY - paint.ascent()
        canvas.drawText(tag, (left + rightX) * 0.5f, baseline, paint)
        return pillW
    }

    private fun drawNumber(canvas: Canvas, index: Int, x: Float, y: Float, radius: Float, fill: Int, outlineAlpha: Int) {
        val text = index.toString()
        paint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = radius * (if (text.length > 1) 1.05f else 1.3f)
        val baseline = y - (paint.ascent() + paint.descent()) * .5f
        paint.style = Paint.Style.STROKE; paint.strokeWidth = maxOf(1f, radius * .2f); paint.strokeJoin = Paint.Join.ROUND
        paint.color = Color.BLACK; paint.alpha = outlineAlpha
        canvas.drawText(text, x, baseline, paint)
        paint.style = Paint.Style.FILL; paint.color = fill
        canvas.drawText(text, x, baseline, paint)
    }
}
