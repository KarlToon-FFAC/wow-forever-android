package app.gamenative.actionbar

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo

/**
 * Renders and hit-tests the persistent, resizable party monitor grid control ([ControlElement.Type.PARTY_MONITOR]).
 * Shows each member's name, health bar/percentage, class color, offline/dead status, and combined threat state.
 * Tapping any member tile targets that member via their WoW target key (or F1–F5 fallback).
 *
 * Kept `public` with `@JvmStatic` methods so `com.winlator.inputcontrols.ControlElement` can call it directly.
 */
object PartyMonitorFace {
    const val LAYOUT_GRID_2X3 = 0
    const val LAYOUT_VERTICAL_1X5 = 1
    const val LAYOUT_HORIZONTAL_5X1 = 2

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tileRect = RectF()
    private val clipPath = Path()
    private val innerRect = RectF()
    private val previewMembers = listOf(
        PartyMember(1, true, 1, false, false, 0, "自己", 100, threatStatus = -1),
        PartyMember(2, true, 2, false, false, 0, "圣骑队友", 84, threatStatus = 3, targeted = true),
        PartyMember(3, true, 5, false, false, 0, "牧师队友", 62, threatStatus = 0),
        PartyMember(4, true, 8, false, false, 0, "法师队友", 95, threatStatus = 2),
        PartyMember(5, true, 11, false, false, 0, "德鲁伊", 38, threatStatus = 1),
    )

    @JvmStatic
    fun halfSize(layout: Int, showSelf: Boolean, snappingSize: Int): IntArray {
        val unit = snappingSize.coerceAtLeast(1)
        return when (layout) {
            LAYOUT_VERTICAL_1X5 -> intArrayOf(unit * 5, unit * (if (showSelf) 9 else 7))
            LAYOUT_HORIZONTAL_5X1 -> intArrayOf(unit * (if (showSelf) 14 else 11), unit * 3)
            else -> intArrayOf(unit * 8, unit * (if (showSelf) 6 else 4))
        }
    }

    internal data class TileSlot(
        val member: PartyMember?,
        val label: String,
        val aggroCount: Int,
        val effectiveThreat: Int,
    )

    internal fun buildSlots(
        showSelf: Boolean,
        editMode: Boolean,
        present: List<PartyMember> = PartySync.present(),
        enemies: List<EnemySlot> = EnemySync.nearby(),
    ): List<TileSlot> {
        val roster = if (editMode) {
            previewMembers
        } else {
            present
        }.filter { showSelf || it.index > 1 }
        if (roster.isEmpty()) {
            return if (!editMode && !showSelf) {
                emptyList()
            } else {
                listOf(TileSlot(null, "队伍监控", 0, -1))
            }
        }
        return roster.map { m ->
            val aggro = if (editMode) {
                when (m.index) {
                    2 -> 2
                    4 -> 1
                    else -> 0
                }
            } else {
                enemies.count { it.holder == m.index }
            }
            val effectiveThreat = maxOf(m.threatStatus, if (aggro > 0) 3 else -1)
            val label = m.name.trim().ifEmpty { com.winlator.inputcontrols.RadialMenu.partyLabel(m.index) }
            TileSlot(m, label, aggro, effectiveThreat)
        }
    }

    internal fun gridDims(layout: Int, count: Int): Pair<Int, Int> {
        val n = count.coerceAtLeast(1)
        return when (layout) {
            LAYOUT_VERTICAL_1X5 -> 1 to n
            LAYOUT_HORIZONTAL_5X1 -> n to 1
            else -> minOf(2, n) to ((n + 1) / 2)
        }
    }

    @JvmStatic
    fun hitMemberIndex(bounds: Rect, x: Float, y: Float, layout: Int, showSelf: Boolean): Int {
        if (!bounds.contains(x.toInt(), y.toInt())) return 0
        val slots = buildSlots(showSelf = showSelf, editMode = false)
        if (slots.isEmpty()) return 0
        val (cols, rows) = gridDims(layout, slots.size)
        val cellW = bounds.width().toFloat() / cols.coerceAtLeast(1)
        val cellH = bounds.height().toFloat() / rows.coerceAtLeast(1)
        if (cellW <= 0f || cellH <= 0f) return 0
        val col = ((x - bounds.left) / cellW).toInt().coerceIn(0, cols - 1)
        val row = ((y - bounds.top) / cellH).toInt().coerceIn(0, rows - 1)
        val idx = row * cols + col
        val hit = slots.getOrNull(idx) ?: return 0
        return hit.member?.index ?: if (showSelf) 1 else 0
    }

    @JvmStatic
    fun bindingForMember(memberIndex: Int): BindingCombo {
        if (memberIndex !in 1..5) return BindingCombo.none()
        val relayed = PartySync.binding(memberIndex)
        if (!relayed.isEmpty) return relayed
        val fallback = when (memberIndex) {
            1 -> Binding.KEY_F1
            2 -> Binding.KEY_F2
            3 -> Binding.KEY_F3
            4 -> Binding.KEY_F4
            else -> Binding.KEY_F5
        }
        return BindingCombo.of(fallback)
    }

    @JvmStatic
    fun draw(
        view: View,
        canvas: Canvas,
        bounds: Rect,
        layout: Int,
        showSelf: Boolean,
        pressedMemberIndex: Int,
        opacityAlpha: Int,
        editMode: Boolean,
        editSelected: Boolean,
    ) {
        val alphaScale = (opacityAlpha.coerceIn(25, 255)) / 255f
        val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
        val slots = buildSlots(showSelf = showSelf, editMode = editMode)
        if (editSelected) {
            strokePaint.color = Color.argb(220, 250, 204, 21)
            strokePaint.strokeWidth = 2f * density
            canvas.drawRoundRect(
                bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(),
                6f * density, 6f * density, strokePaint,
            )
        }
        if (slots.isEmpty()) {
            fillPaint.color = Color.argb((120 * alphaScale).toInt(), 18, 24, 34)
            tileRect.set(bounds)
            canvas.drawRoundRect(tileRect, 6f * density, 6f * density, fillPaint)
            strokePaint.color = Color.argb((180 * alphaScale).toInt(), 148, 163, 184)
            strokePaint.strokeWidth = 1.2f * density
            canvas.drawRoundRect(tileRect, 6f * density, 6f * density, strokePaint)
            drawCenteredText(canvas, "等待队友加入", bounds.centerX().toFloat(), bounds.centerY().toFloat(),
                bounds.width() * 0.9f, (bounds.height() * 0.35f).coerceIn(9f * density, 14f * density), alphaScale)
            return
        }

        val (cols, rows) = gridDims(layout, slots.size)
        val gap = (3f * density).coerceAtMost(minOf(bounds.width(), bounds.height()) * 0.04f)
        val cellW = (bounds.width().toFloat() - gap * (cols - 1)) / cols
        val cellH = (bounds.height().toFloat() - gap * (rows - 1)) / rows
        if (cellW <= 2f || cellH <= 2f) return
        val corner = minOf(5f * density, minOf(cellW, cellH) * 0.16f)

        for (i in slots.indices) {
            val slot = slots[i]
            val col = i % cols
            val row = i / cols
            val left = bounds.left + col * (cellW + gap)
            val top = bounds.top + row * (cellH + gap)
            tileRect.set(left, top, left + cellW, top + cellH)
            val m = slot.member
            if (m == null) {
                fillPaint.color = Color.argb((165 * alphaScale).toInt(), 20, 26, 36)
                canvas.drawRoundRect(tileRect, corner, corner, fillPaint)
                strokePaint.color = Color.argb((200 * alphaScale).toInt(), 148, 163, 184)
                strokePaint.strokeWidth = 1.2f * density
                canvas.drawRoundRect(tileRect, corner, corner, strokePaint)
                drawCenteredText(canvas, slot.label, tileRect.centerX(), tileRect.centerY(),
                    cellW * 0.88f, (cellH * 0.28f).coerceIn(9f * density, 14f * density), alphaScale)
                continue
            }

            val pressed = m.index == pressedMemberIndex
            val look = PartyLook.of(m.classId, m.healthPercent, m.dead, m.offline, pressed)

            // Dark missing-health base
            fillPaint.color = scaleAlpha(look.empty, alphaScale)
            canvas.drawRoundRect(tileRect, corner, corner, fillPaint)

            // Horizontal left-to-right health bar
            if (look.healthFraction > 0f) {
                clipPath.rewind()
                clipPath.addRoundRect(tileRect, corner, corner, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                fillPaint.color = scaleAlpha(look.fill, alphaScale)
                val fillRight = tileRect.left + tileRect.width() * look.healthFraction
                canvas.drawRect(tileRect.left, tileRect.top, fillRight, tileRect.bottom, fillPaint)
                if (look.healthFraction < 1f) {
                    fillPaint.color = scaleAlpha(look.divider, alphaScale)
                    canvas.drawRect(fillRight - 1.2f * density, tileRect.top, fillRight + 0.6f * density, tileRect.bottom, fillPaint)
                }
                canvas.restore()
            }

            // Border: threat urgency stays visible on the outside; current target adds a crisp gold/white
            // highlight (and an inner white frame when threatened so both states stay legible together).
            val targeted = m.targeted
            val threatColor = threatColor(slot.effectiveThreat)
            strokePaint.color = when {
                pressed -> Color.WHITE
                threatColor != 0 -> scaleAlpha(threatColor, maxOf(0.85f, alphaScale))
                targeted -> TARGET_COLOR
                else -> scaleAlpha(look.stroke, alphaScale)
            }
            strokePaint.strokeWidth = when {
                pressed -> 2.4f * density
                slot.effectiveThreat >= 2 -> 2.1f * density
                targeted -> 2.2f * density
                slot.effectiveThreat == 1 -> 1.6f * density
                else -> 1.1f * density
            }
            canvas.drawRoundRect(tileRect, corner, corner, strokePaint)
            if (targeted && !pressed && threatColor != 0) {
                val inset = 2.1f * density
                if (tileRect.width() > inset * 4 && tileRect.height() > inset * 4) {
                    innerRect.set(tileRect.left + inset, tileRect.top + inset, tileRect.right - inset, tileRect.bottom - inset)
                    strokePaint.color = TARGET_COLOR
                    strokePaint.strokeWidth = 1.4f * density
                    canvas.drawRoundRect(innerRect, (corner - inset * 0.5f).coerceAtLeast(1f), (corner - inset * 0.5f).coerceAtLeast(1f), strokePaint)
                }
            }

            // Name & status text
            val nameSize = (cellH * 0.30f).coerceIn(8.5f * density, 14f * density)
            val statusSize = (nameSize * 0.82f).coerceAtLeast(7.5f * density)
            val padX = 4f * density
            val textY = if (cellH >= 28f * density) tileRect.top + cellH * 0.36f else tileRect.centerY()
            val targetReserve = if (targeted) {
                drawTargetMarker(canvas, tileRect, textY, statusSize * 0.85f, padX, density, cellW >= 68f * density && cellH >= 28f * density)
            } else 0f
            val nameMaxW = (cellW - padX * 2 - targetReserve).coerceAtLeast(8f * density)
            drawOutlinedText(canvas, fitText(slot.label, nameMaxW, nameSize, bold = true),
                tileRect.left + padX, textY, nameSize, Paint.Align.LEFT, bold = true, alphaScale = alphaScale)

            val statusText = when {
                m.offline -> "离线"
                m.dead -> "死亡"
                m.healthPercent >= 0 -> "${m.healthPercent}%"
                else -> "—"
            }
            if (cellH >= 28f * density) {
                val bottomY = tileRect.bottom - cellH * 0.24f
                drawOutlinedText(canvas, statusText, tileRect.left + padX, bottomY,
                    statusSize, Paint.Align.LEFT, bold = false, alphaScale = alphaScale)
                val threatTag = threatBadgeText(slot.effectiveThreat, slot.aggroCount)
                if (threatTag != null) {
                    drawThreatPill(canvas, threatTag, threatColor, tileRect.right - padX, bottomY, statusSize * 0.88f, density)
                }
            } else if (slot.effectiveThreat >= 1) {
                fillPaint.color = threatColor
                canvas.drawCircle(tileRect.right - 5f * density, tileRect.top + 5f * density, 3f * density, fillPaint)
            }
        }
    }

    private const val TARGET_COLOR = 0xFFFDE047.toInt()

    /**
     * Draws a crisp target reticle (and "目标" pill on wider tiles) at top-right of a targeted party tile,
     * returning the horizontal width reserved so the member's name never overlaps the marker.
     */
    private fun drawTargetMarker(
        canvas: Canvas,
        tile: RectF,
        centerY: Float,
        textSize: Float,
        padX: Float,
        density: Float,
        showPillText: Boolean,
    ): Float {
        if (showPillText) {
            val tag = "目标"
            textPaint.textSize = textSize
            textPaint.isFakeBoldText = true
            textPaint.textAlign = Paint.Align.RIGHT
            val tw = textPaint.measureText(tag)
            val iconR = 3.2f * density
            val pad = 2.8f * density
            val pillW = pad + iconR * 2 + 2.5f * density + tw + pad
            val baseline = centerY - (textPaint.ascent() + textPaint.descent()) * 0.5f
            val top = baseline + textPaint.ascent() - 1f * density
            val bottom = baseline + textPaint.descent() + 1f * density
            val right = tile.right - padX
            val left = right - pillW
            fillPaint.color = Color.argb(225, 20, 24, 32)
            canvas.drawRoundRect(left, top, right, bottom, 3f * density, 3f * density, fillPaint)
            strokePaint.color = TARGET_COLOR
            strokePaint.strokeWidth = 1f * density
            canvas.drawRoundRect(left, top, right, bottom, 3f * density, 3f * density, strokePaint)
            drawReticle(canvas, left + pad + iconR, (top + bottom) * 0.5f, iconR, density)
            textPaint.style = Paint.Style.FILL
            textPaint.color = TARGET_COLOR
            canvas.drawText(tag, right - pad, baseline, textPaint)
            return pillW + 3f * density
        }
        val r = minOf(4.2f * density, tile.height() * 0.22f)
        val cx = tile.right - padX - r - 1f * density
        val cy = centerY
        fillPaint.color = Color.argb(210, 15, 20, 28)
        canvas.drawCircle(cx, cy, r + 1.4f * density, fillPaint)
        drawReticle(canvas, cx, cy, r, density)
        return (r + 1.4f * density) * 2 + 3f * density
    }

    private fun drawReticle(canvas: Canvas, cx: Float, cy: Float, r: Float, density: Float) {
        strokePaint.color = TARGET_COLOR
        strokePaint.strokeWidth = 1.25f * density
        canvas.drawCircle(cx, cy, r * 0.72f, strokePaint)
        fillPaint.color = TARGET_COLOR
        canvas.drawCircle(cx, cy, r * 0.24f, fillPaint)
        val tick = r * 1.05f
        val inner = r * 0.48f
        canvas.drawLine(cx - tick, cy, cx - inner, cy, strokePaint)
        canvas.drawLine(cx + inner, cy, cx + tick, cy, strokePaint)
        canvas.drawLine(cx, cy - tick, cx, cy - inner, strokePaint)
        canvas.drawLine(cx, cy + inner, cx, cy + tick, strokePaint)
    }

    private fun threatColor(status: Int): Int = when (status) {
        3 -> 0xFFEF4444.toInt()
        2 -> 0xFFF97316.toInt()
        1 -> 0xFFFACC15.toInt()
        else -> 0
    }

    private fun threatBadgeText(status: Int, aggroCount: Int): String? = when {
        status >= 3 && aggroCount > 1 -> "仇恨×$aggroCount"
        status >= 3 -> "仇恨"
        status == 2 -> "不稳"
        status == 1 -> "高仇"
        else -> null
    }

    private fun drawThreatPill(canvas: Canvas, text: String, bgColor: Int, rightX: Float, baselineY: Float, size: Float, density: Float) {
        textPaint.textSize = size
        textPaint.isFakeBoldText = true
        textPaint.textAlign = Paint.Align.RIGHT
        val tw = textPaint.measureText(text)
        val pad = 3f * density
        val top = baselineY + textPaint.ascent() - 1f * density
        val bottom = baselineY + textPaint.descent() + 1f * density
        fillPaint.color = bgColor
        canvas.drawRoundRect(rightX - tw - pad * 2, top, rightX, bottom, 3f * density, 3f * density, fillPaint)
        textPaint.style = Paint.Style.FILL
        textPaint.color = if (bgColor == 0xFFFACC15.toInt()) Color.BLACK else Color.WHITE
        canvas.drawText(text, rightX - pad, baselineY, textPaint)
    }

    private fun drawCenteredText(canvas: Canvas, text: String, cx: Float, cy: Float, maxW: Float, size: Float, alphaScale: Float) {
        val fitted = fitText(text, maxW, size, bold = false)
        drawOutlinedText(canvas, fitted, cx, cy, size, Paint.Align.CENTER, bold = false, alphaScale = alphaScale)
    }

    private fun drawOutlinedText(
        canvas: Canvas,
        text: String,
        x: Float,
        centerY: Float,
        size: Float,
        align: Paint.Align,
        bold: Boolean,
        alphaScale: Float,
    ) {
        if (text.isEmpty()) return
        textPaint.textSize = size
        textPaint.textAlign = align
        textPaint.isFakeBoldText = bold
        val baseline = centerY - (textPaint.ascent() + textPaint.descent()) * 0.5f
        val a = (245 * maxOf(0.55f, alphaScale)).toInt().coerceIn(0, 255)
        textPaint.style = Paint.Style.STROKE
        textPaint.strokeWidth = maxOf(2f, size * 0.18f)
        textPaint.strokeJoin = Paint.Join.ROUND
        textPaint.color = Color.argb(a, 0, 0, 0)
        canvas.drawText(text, x, baseline, textPaint)
        textPaint.style = Paint.Style.FILL
        textPaint.color = Color.argb(a, 255, 255, 255)
        canvas.drawText(text, x, baseline, textPaint)
    }

    private fun fitText(text: String, maxW: Float, size: Float, bold: Boolean): String {
        if (maxW <= 4f || text.isEmpty()) return ""
        textPaint.textSize = size
        textPaint.isFakeBoldText = bold
        if (textPaint.measureText(text) <= maxW) return text
        val dots = "…"
        val dotsW = textPaint.measureText(dots)
        if (maxW <= dotsW) return ""
        val count = textPaint.breakText(text, true, maxW - dotsW, null)
        return if (count <= 0) "" else text.take(count) + dots
    }

    private fun scaleAlpha(argb: Int, factor: Float): Int {
        val a = (Color.alpha(argb) * factor).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(argb), Color.green(argb), Color.blue(argb))
    }
}
