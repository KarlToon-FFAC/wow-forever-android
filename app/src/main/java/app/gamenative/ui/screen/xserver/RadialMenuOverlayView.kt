package app.gamenative.ui.screen.xserver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import app.gamenative.R
import app.gamenative.actionbar.EnemyBadge
import app.gamenative.actionbar.RaidMarkIcons
import app.gamenative.actionbar.EnemyPalette
import app.gamenative.actionbar.EnemySync
import app.gamenative.actionbar.EnemyThreatLook
import app.gamenative.actionbar.PartyLook
import app.gamenative.actionbar.PartySync
import app.gamenative.input.WowButtonIcons
import com.winlator.inputcontrols.ControlLayer
import com.winlator.inputcontrols.RadialMenu
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

internal class RadialMenuOverlayView(context: Context) : View(context) {
    private val screenDensity = resources.displayMetrics.density
    private var density = screenDensity

    fun prepareGeometry(menu: RadialMenu, width: Float, height: Float) {
        val requested = screenDensity * menu.sizePercent / 100f
        val diameter = 264f
        density = if (width > 0 && height > 0 && menu.style != RadialMenu.Style.GRID)
            min(requested, ((min(width, height) - 16f * screenDensity) / diameter).coerceAtLeast(0.01f))
        else requested
    }
    val radiusPx: Float get() = 132f * density
    val innerRadiusPx: Float get() = 38f * density
    private val textRadiusPx: Float get() = 86f * density
    private val textSizePx: Float get() = 12f * density
    private var icons: List<Bitmap?> = emptyList()
    private val iconPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val iconBounds = RectF()
    private val arcBounds = RectF()
    private val innerArcBounds = RectF()
    private val slicePath = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    var onMenuTouch: ((MotionEvent) -> Boolean)? = null
    fun displayRadius() = radiusPx
    fun deadZone() = innerRadiusPx

    private var menu: RadialMenu? = null
    private var gridLayout: GridMenuLayout? = null
    private var activeControlLayer: ControlLayer? = null
    private val cellBounds = RectF()
    var slots: List<RadialMenu.Slot> = emptyList()
        private set
    private var centerX = 0f
    private var centerY = 0f
    private var selectedIndex = -1
    private var primaryColor = Color.argb(102, 255, 255, 255)
    private var secondaryColor = Color.argb(102, 2, 119, 189)
    private val centerLabel = context.getString(R.string.radial_menu_cancel)

    init {
        visibility = GONE
        isClickable = true
        isFocusable = false
        setWillNotDraw(false)
    }

    fun show(menu: RadialMenu, x: Float, y: Float, grid: GridMenuLayout? = null,
             slots: List<RadialMenu.Slot> = menu.selectionSlots,
             activeLayer: ControlLayer? = null) {
        this.menu = menu
        this.activeControlLayer = activeLayer
        gridLayout = grid
        if (grid != null) density = grid.cellHeight / 52f
        this.slots = slots
        icons = slots.map { slot ->
            if (slot.isEnabled && slot.wowIconKey.isNotEmpty()) {
                WowButtonIcons.bitmap(context, slot.wowIconKey)
            } else null
        }
        centerX = x
        centerY = y
        selectedIndex = -1
        visibility = VISIBLE
        bringToFront()
        invalidate()
    }

    fun hide() {
        visibility = GONE
        menu = null
        gridLayout = null
        activeControlLayer = null
        slots = emptyList()
        icons = emptyList()
        selectedIndex = -1
        invalidate()
    }

    fun selectedIndex(): Int = selectedIndex

    fun setControlsStyle(primaryColor: Int, secondaryColor: Int) {
        if (this.primaryColor == primaryColor && this.secondaryColor == secondaryColor) return
        this.primaryColor = primaryColor
        this.secondaryColor = secondaryColor
        invalidate()
    }

    fun setSelectedIndex(index: Int) {
        if (selectedIndex == index) return
        selectedIndex = index
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = visibility == VISIBLE && onMenuTouch?.invoke(event) == true

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val currentMenu = menu ?: return
        if (visibility != VISIBLE || slots.isEmpty()) return
        // Enemy presence and the current target change while the menu is held open.
        // A glowing (attacked) enemy pulses, so threat menus redraw a little faster.
        if (slots.any { it.enemyIndex > 0 || it.partyIndex > 0 })
            postInvalidateDelayed(if (currentMenu.isThreatDisplay && slots.any { it.enemyIndex > 0 }) 60 else 120)
        gridLayout?.let { drawGrid(canvas, it); return }
        if (currentMenu.style == RadialMenu.Style.GRID) return

        val sweep = 360f / slots.size
        val clampedCenterX = centerX
        val clampedCenterY = centerY
        arcBounds.set(
            clampedCenterX - radiusPx,
            clampedCenterY - radiusPx,
            clampedCenterX + radiusPx,
            clampedCenterY + radiusPx,
        )
        innerArcBounds.set(
            clampedCenterX - innerRadiusPx,
            clampedCenterY - innerRadiusPx,
            clampedCenterX + innerRadiusPx,
            clampedCenterY + innerRadiusPx,
        )

        for (index in slots.indices) {
            val active = index == selectedIndex
            val startAngle = -90f - (sweep / 2f) + index * sweep
            val threat = threatLook(slots[index], active)
            val isCurrentLayer = slots[index].targetLayer != null && slots[index].targetLayer == activeControlLayer
            drawSlice(canvas, startAngle, sweep, active, partyLook(slots[index], active), threat, isCurrentLayer)
            if (threat?.glow == true) drawThreatGlow(canvas, slicePath)
            if (slots[index].enemyIndex > 0) drawEnemyRim(canvas, slots[index].enemyIndex, startAngle, sweep)
            else if (slots[index].chatCommand.isNotEmpty()) drawChatRim(canvas, slots[index].chatCommand, startAngle, sweep)
            drawSlotLabel(canvas, slots[index], index, sweep, clampedCenterX, clampedCenterY, active, threat, isCurrentLayer)
        }

        fillPaint.color = Color.argb(244, 21, 26, 34)
        canvas.drawCircle(clampedCenterX, clampedCenterY, innerRadiusPx, fillPaint)
        strokePaint.color = scaledAlphaColor(primaryColor, 1.15f)
        strokePaint.strokeWidth = 1.4f * density
        canvas.drawCircle(clampedCenterX, clampedCenterY, innerRadiusPx, strokePaint)

        textPaint.color = Color.WHITE
        textPaint.textSize = min(textSizePx * 1.05f, innerRadiusPx * 0.42f)
        textPaint.isFakeBoldText = true
        canvas.drawText(centerLabel, clampedCenterX, centeredTextBaseline(clampedCenterY, textPaint), textPaint)
    }

    /**
     * The class-coloured look of a party cell, or null for any other cell and for a member who is absent,
     * so the cell keeps the menu's own colours. The look carries the member's live health share.
     */
    private fun partyLook(slot: RadialMenu.Slot, active: Boolean): PartyLook? {
        if (slot.partyIndex <= 0) return null
        val member = PartySync.member(slot.partyIndex)?.takeIf { it.exists } ?: return null
        return PartyLook.of(member.classId, member.healthPercent, member.dead, member.offline, active)
    }

    /**
     * Threat look of an enemy cell (state background, attacked glow, holder caption), or null when the
     * menu does not show threat or the enemy is absent, so the cell keeps its usual look.
     */
    private fun threatLook(slot: RadialMenu.Slot, active: Boolean): EnemyThreatLook? {
        if (slot.enemyIndex <= 0) return null
        val current = menu ?: return null
        if (!current.isThreatDisplay) return null
        return EnemyThreatLook.of(true, current.threatColors, EnemySync.slot(slot.enemyIndex), active) { PartySync.view(it).label }
    }

    /**
     * Pulsing sky-blue glow inside [path] (plus a solid edge) for a unit the player is attacking, in
     * the spirit of the hold-lock gold glow on buttons but in a colour no threat state uses.
     */
    private fun drawThreatGlow(canvas: Canvas, path: Path) {
        val phase = (SystemClock.uptimeMillis() % 1200L) / 1200f
        val pulse = .62f + .38f * abs(sin(phase * Math.PI.toFloat()))
        val glow = EnemyThreatLook.GLOW
        canvas.save()
        canvas.clipPath(path)
        val widths = floatArrayOf(16f, 11f, 7f, 3.5f)
        val alphas = intArrayOf(40, 70, 115, 210)
        for (i in widths.indices) {
            strokePaint.color = Color.argb((alphas[i] * pulse).toInt(), Color.red(glow), Color.green(glow), Color.blue(glow))
            strokePaint.strokeWidth = widths[i] * density
            canvas.drawPath(path, strokePaint)
        }
        canvas.restore()
        strokePaint.color = Color.argb((255 * pulse).toInt(), Color.red(glow), Color.green(glow), Color.blue(glow))
        strokePaint.strokeWidth = 2f * density
        canvas.drawPath(path, strokePaint)
    }

    /** Small caption (who the enemy is attacking) with a black outline, legible on any threat colour. */
    private fun drawCaption(canvas: Canvas, text: String, x: Float, baseline: Float, maxWidth: Float, size: Float) {
        val oldSize = textPaint.textSize
        val oldBold = textPaint.isFakeBoldText
        val oldColor = textPaint.color
        textPaint.textSize = size
        textPaint.isFakeBoldText = false
        val fitted = fitLabel(text, maxWidth.coerceAtLeast(1f))
        if (fitted.isNotEmpty()) {
            textPaint.style = Paint.Style.STROKE
            textPaint.strokeWidth = 2.4f * density
            textPaint.strokeJoin = Paint.Join.ROUND
            textPaint.color = Color.BLACK
            canvas.drawText(fitted, x, baseline, textPaint)
            textPaint.style = Paint.Style.FILL
            textPaint.color = Color.WHITE
            canvas.drawText(fitted, x, baseline, textPaint)
        }
        textPaint.textSize = oldSize
        textPaint.isFakeBoldText = oldBold
        textPaint.color = oldColor
    }


    private val enemyNameShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
    }
    private val enemyNameTintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val enemyNameTintFilters = HashMap<Int, PorterDuffColorFilter>(12)
    private val enemyNameRect = RectF()

    private fun enemyLevelHeader(slot: app.gamenative.actionbar.EnemySlot): String = when {
        slot.isBoss && slot.skullLevel -> "BOSS·??"
        slot.isBoss && slot.level > 0 -> "BOSS·Lv.${slot.level}"
        slot.isBoss -> "BOSS"
        slot.skullLevel -> "Lv.??"
        slot.level > 0 -> "Lv.${slot.level}"
        else -> ""
    }

    private fun enemySubtitleLines(enemy: Int, maxWidth: Float): Int {
        val slot = EnemySync.slot(enemy) ?: return 0
        val header = enemyLevelHeader(slot)
        val name = slot.unitName.trim()
        val rawBmp = if (name.isEmpty()) EnemySync.nameBitmap(enemy) else null
        val hasBmp = rawBmp != null && !rawBmp.isRecycled && rawBmp.width > 0 && rawBmp.height > 0
        if (header.isEmpty() && name.isEmpty() && !hasBmp) return 0
        if (hasBmp) return if (header.isNotEmpty()) 2 else 1
        if (slot.isBoss && name.isNotEmpty()) return 2
        if (slot.level > 0 && name.isNotEmpty()) {
            val oldSize = textPaint.textSize
            textPaint.textSize = (textSizePx * 0.68f).coerceAtLeast(6.5f * density)
            val wraps = textPaint.measureText("${slot.level} $name") > maxWidth.coerceAtLeast(1f)
            textPaint.textSize = oldSize
            return if (wraps) 2 else 1
        }
        return 1
    }

    /** Level + name under an enemy badge; colour matches the number. Fits strictly inside [maxWidth] x [maxHeight], falling back to the rendered WoW FontString bitmap for Midnight secret names inside dungeons. */
    private fun drawEnemySubtitle(canvas: Canvas, enemy: Int, x: Float, top: Float, maxWidth: Float, maxHeight: Float) {
        if (maxHeight <= 1f) return
        val slot = EnemySync.slot(enemy) ?: return
        val header = enemyLevelHeader(slot)
        val isBoss = slot.isBoss
        val name = slot.unitName.trim()
        val rawBmp = if (name.isEmpty()) EnemySync.nameBitmap(enemy) else null
        val nameBmp = rawBmp?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (header.isEmpty() && name.isEmpty() && nameBmp == null) return
        val oldSize = textPaint.textSize
        val oldBold = textPaint.isFakeBoldText
        val oldColor = textPaint.color
        val oldAlign = textPaint.textAlign
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.isFakeBoldText = false
        val color = enemyColor(enemy)
        val headerColor = if (isBoss) EnemyPalette.BOSS_GOLD else color
        textPaint.color = color
        val width = maxWidth.coerceAtLeast(1f)
        val twoLineCandidate = (nameBmp != null && header.isNotEmpty()) || (header.isNotEmpty() && name.isNotEmpty())
        val desiredSize = if (twoLineCandidate) min(textSizePx * 0.68f, maxHeight * 0.40f) else min(textSizePx * 0.72f, maxHeight * 0.76f)
        textPaint.textSize = desiredSize.coerceAtLeast(min(6.5f * density, maxHeight * 0.36f))
        var lineH = (-textPaint.ascent() + textPaint.descent()).coerceAtLeast(1f)
        if (nameBmp != null) {
            val shadowPad = (0.8f * density).coerceAtMost(maxHeight * 0.06f)
            var bmpTop = top
            if (header.isNotEmpty()) {
                val maxLvH = (maxHeight * 0.46f).coerceAtLeast(1f)
                if (lineH > maxLvH) {
                    textPaint.textSize *= (maxLvH / lineH)
                    lineH = (-textPaint.ascent() + textPaint.descent()).coerceAtLeast(1f)
                }
                textPaint.color = headerColor
                textPaint.isFakeBoldText = isBoss
                canvas.drawText(fitLabel(header, width), x, top - textPaint.ascent(), textPaint)
                textPaint.color = color
                textPaint.isFakeBoldText = false
                bmpTop = top + lineH + 0.35f * density
            }
            val availH = ((top + maxHeight) - bmpTop - shadowPad).coerceAtLeast(1f)
            val targetH = min(availH, lineH * 1.08f)
            val scale = min(width / nameBmp.width.toFloat(), targetH / nameBmp.height.toFloat())
            val drawW = nameBmp.width * scale
            val drawH = nameBmp.height * scale
            val left = x - drawW * 0.5f
            enemyNameRect.set(left + shadowPad, bmpTop + shadowPad, left + drawW + shadowPad, bmpTop + drawH + shadowPad)
            canvas.drawBitmap(nameBmp, null, enemyNameRect, enemyNameShadowPaint)
            enemyNameTintPaint.colorFilter = enemyNameTintFilters.getOrPut(color) {
                PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            }
            enemyNameRect.set(left, bmpTop, left + drawW, bmpTop + drawH)
            canvas.drawBitmap(nameBmp, null, enemyNameRect, enemyNameTintPaint)
        } else {
            val singleLine = if (isBoss) {
                if (name.isEmpty()) header else "$header $name"
            } else {
                buildString {
                    if (slot.level > 0) append(if (slot.skullLevel) "??" else slot.level)
                    if (slot.level > 0 && name.isNotEmpty()) append(' ')
                    append(name)
                }
            }
            if (singleLine.isNotEmpty()) {
                if (header.isNotEmpty() && name.isNotEmpty() && (isBoss || textPaint.measureText(singleLine) > width)) {
                    val maxLineH = ((maxHeight - 0.35f * density) * 0.5f).coerceAtLeast(1f)
                    if (lineH > maxLineH) {
                        textPaint.textSize *= (maxLineH / lineH)
                        lineH = (-textPaint.ascent() + textPaint.descent()).coerceAtLeast(1f)
                    }
                    textPaint.color = headerColor
                    textPaint.isFakeBoldText = isBoss
                    canvas.drawText(fitLabel(header, width), x, top - textPaint.ascent(), textPaint)
                    textPaint.color = color
                    textPaint.isFakeBoldText = false
                    val nameFitted = fitLabel(name, width)
                    if (nameFitted.isNotEmpty()) {
                        val line2Top = top + lineH + 0.35f * density
                        val baseline2 = (line2Top - textPaint.ascent()).coerceAtMost(top + maxHeight - textPaint.descent())
                        canvas.drawText(nameFitted, x, baseline2, textPaint)
                    }
                } else {
                    if (lineH > maxHeight) {
                        textPaint.textSize *= (maxHeight / lineH)
                    }
                    textPaint.color = if (name.isEmpty()) headerColor else color
                    textPaint.isFakeBoldText = isBoss && name.isEmpty()
                    val fitted = fitLabel(singleLine, width)
                    if (fitted.isNotEmpty()) {
                        val baseline = (top - textPaint.ascent()).coerceAtMost(top + maxHeight - textPaint.descent())
                        canvas.drawText(fitted, x, baseline, textPaint)
                    }
                }
            }
        }
        textPaint.textSize = oldSize
        textPaint.isFakeBoldText = oldBold
        textPaint.color = oldColor
        textPaint.textAlign = oldAlign
    }

    /** A party cell shows the teammate's name (or 自己 / 队友N while unknown); a typed label still wins. */
    private fun labelOf(slot: RadialMenu.Slot): String =
        if (slot.partyIndex > 0 && slot.label.isEmpty()) PartySync.view(slot.partyIndex).label else slot.displayLabel

    /** Name text over a party fill: white with a black outline, legible on bright and dark parts alike. */
    private fun drawLabelText(canvas: Canvas, label: String, x: Float, y: Float, look: PartyLook?) {
        if (look == null) {
            canvas.drawText(label, x, y, textPaint)
            return
        }
        val fillColor = textPaint.color
        textPaint.style = Paint.Style.STROKE
        textPaint.strokeWidth = 3f * density
        textPaint.strokeJoin = Paint.Join.ROUND
        textPaint.color = look.textOutline
        canvas.drawText(label, x, y, textPaint)
        textPaint.style = Paint.Style.FILL
        textPaint.color = look.text
        canvas.drawText(label, x, y, textPaint)
        textPaint.color = fillColor
    }

    private fun drawSlice(canvas: Canvas, startAngle: Float, sweep: Float, active: Boolean, look: PartyLook? = null,
                          threat: EnemyThreatLook? = null, isCurrentLayer: Boolean = false) {
        if (sweep >= 359.9f) {
            drawFullRing(canvas, active, look, threat, isCurrentLayer)
            return
        }

        slicePath.rewind()
        slicePath.fillType = Path.FillType.WINDING
        slicePath.arcTo(arcBounds, startAngle, sweep)
        slicePath.arcTo(innerArcBounds, startAngle + sweep, -sweep)
        slicePath.close()

        drawSlicePath(canvas, active, look, threat, isCurrentLayer)
    }

    private fun drawFullRing(canvas: Canvas, active: Boolean, look: PartyLook? = null, threat: EnemyThreatLook? = null, isCurrentLayer: Boolean = false) {
        slicePath.rewind()
        slicePath.fillType = Path.FillType.EVEN_ODD
        slicePath.addOval(arcBounds, Path.Direction.CW)
        slicePath.addOval(innerArcBounds, Path.Direction.CW)
        drawSlicePath(canvas, active, look, threat, isCurrentLayer)
    }

    /**
     * A party sector is filled with its class colour from the inner edge outwards, only up to the
     * teammate's health share; the rest keeps a muted dark tint of the same class.
     */
    private fun drawHealthRing(canvas: Canvas, look: PartyLook) {
        fillPaint.color = look.empty
        canvas.drawPath(slicePath, fillPaint)
        if (look.healthFraction <= 0f) return
        canvas.save()
        canvas.clipPath(slicePath)
        fillPaint.color = look.fill
        val edge = innerRadiusPx + (radiusPx - innerRadiusPx) * look.healthFraction
        canvas.drawCircle(centerX, centerY, edge, fillPaint)
        drawHealthEdge(canvas, look, edge)
        canvas.restore()
    }

    /** A thin line just inside the health boundary, so the level reads at a glance (not at 0% or 100%). */
    private fun drawHealthEdge(canvas: Canvas, look: PartyLook, edgeRadius: Float) {
        if (look.healthFraction <= 0f || look.healthFraction >= 1f) return
        val width = 1.8f * density
        strokePaint.color = look.divider
        strokePaint.strokeWidth = width
        canvas.drawCircle(centerX, centerY, (edgeRadius - width / 2f).coerceAtLeast(0f), strokePaint)
    }

    private fun drawSlicePath(canvas: Canvas, active: Boolean, look: PartyLook? = null, threat: EnemyThreatLook? = null, isCurrentLayer: Boolean = false) {
        val threatFill = threat?.background
        if (look == null && threat != null && threatFill != null) {
            // The player's threat state colours the whole sector; the stroke keeps the selection readable.
            fillPaint.color = threatFill
            canvas.drawPath(slicePath, fillPaint)
            strokePaint.color = threat.stroke
            strokePaint.strokeWidth = (if (active) 2.4f else 1.2f) * density
            canvas.drawPath(slicePath, strokePaint)
            return
        }
        if (look != null) {
            drawHealthRing(canvas, look)
            strokePaint.color = look.stroke
            strokePaint.strokeWidth = 1.2f * look.strokeWidthScale * density * (if (active) 1.2f else 1f)
            canvas.drawPath(slicePath, strokePaint)
            return
        }
        fillPaint.color = when {
            active -> Color.argb(248, Color.red(secondaryColor), Color.green(secondaryColor), Color.blue(secondaryColor))
            isCurrentLayer -> Color.argb(242, 56, 46, 22)
            else -> Color.argb(236, 26, 32, 42)
        }
        canvas.drawPath(slicePath, fillPaint)

        strokePaint.color = when {
            active -> scaledAlphaColor(secondaryColor, 1.65f)
            isCurrentLayer -> 0xFFFACC15.toInt()
            else -> scaledAlphaColor(primaryColor, 1f)
        }
        strokePaint.strokeWidth = if (active || isCurrentLayer) 2.2f * density else 1.2f * density
        canvas.drawPath(slicePath, strokePaint)
    }

    /** A rim band in the enemy's badge colour, so the wedge matches its nameplate at a glance. */
    private fun drawEnemyRim(canvas: Canvas, enemy: Int, startAngle: Float, sweep: Float) {
        val inset = 3.5f * density
        innerArcBounds.set(arcBounds.left + inset, arcBounds.top + inset, arcBounds.right - inset, arcBounds.bottom - inset)
        strokePaint.color = enemyColor(enemy)
        strokePaint.strokeWidth = 4.5f * density
        val gap = min(3f, sweep * .1f)
        canvas.drawArc(innerArcBounds, startAngle + gap, (sweep - 2 * gap).coerceAtMost(359.9f), false, strokePaint)
        innerArcBounds.set(centerX - innerRadiusPx, centerY - innerRadiusPx, centerX + innerRadiusPx, centerY + innerRadiusPx)
    }

    /** A rim band in the WoW chat channel colour so Say / Party / Guild / Raid / Whisper read at a glance. */
    private fun drawChatRim(canvas: Canvas, chatCommand: String, startAngle: Float, sweep: Float) {
        val inset = 3.5f * density
        innerArcBounds.set(arcBounds.left + inset, arcBounds.top + inset, arcBounds.right - inset, arcBounds.bottom - inset)
        strokePaint.color = app.gamenative.chat.ChatChannelPreset.accentColor(chatCommand)
        strokePaint.strokeWidth = 4f * density
        val gap = min(3f, sweep * .1f)
        canvas.drawArc(innerArcBounds, startAngle + gap, (sweep - 2 * gap).coerceAtMost(359.9f), false, strokePaint)
        innerArcBounds.set(centerX - innerRadiusPx, centerY - innerRadiusPx, centerX + innerRadiusPx, centerY + innerRadiusPx)
    }

    private fun enemyColor(enemy: Int): Int {
        val color = EnemyPalette.color(enemy)
        return if (EnemySync.slot(enemy) != null) color else Color.argb(110, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun drawSlotLabel(
        canvas: Canvas,
        slot: RadialMenu.Slot,
        index: Int,
        sweep: Float,
        centerX: Float,
        centerY: Float,
        active: Boolean,
        threat: EnemyThreatLook? = null,
        isCurrentLayer: Boolean = false,
    ) {
        val angleRad = Math.toRadians((-90.0 + index * sweep).toDouble())
        val textX = centerX + cos(angleRad).toFloat() * textRadiusPx
        val textY = centerY + sin(angleRad).toFloat() * textRadiusPx
        val look = partyLook(slot, active)
        textPaint.color = if (look == null && threat?.background == null && active && Color.luminance(secondaryColor) > 0.45f) Color.BLACK else if (isCurrentLayer && !active) 0xFFFDE047.toInt() else Color.WHITE
        textPaint.textSize = textSizePx
        textPaint.isFakeBoldText = active || look != null || isCurrentLayer
        val maxLabelWidth = wheelLabelMaxWidth(slots.size, radiusPx, textRadiusPx, 8f * density)
        val iconSize = min(36f * density, maxLabelWidth)
        val caption = threat?.holder?.takeIf { menu?.isEnemyNameOnly != true }
        if (caption != null) {
            // Legacy: badge nudged up, the holder's name below (covers enemy level+name).
            val captionSize = textSizePx * .8f
            val side = min(iconSize, 30f * density)
            val iconY = textY - captionSize * .6f
            if (drawIconAndLabel(canvas, index, textX, iconY, side, maxLabelWidth)) {
                drawCaption(canvas, caption, textX, iconY + side / 2f + captionSize * 1.05f, maxLabelWidth, captionSize)
                return
            }
        }
        if (slot.enemyIndex > 0) {
            val subLines = enemySubtitleLines(slot.enemyIndex, maxLabelWidth)
            val subH = when {
                subLines >= 2 -> textSizePx * 1.70f
                subLines == 1 -> textSizePx * 0.95f
                else -> 0f
            }
            val side = min(iconSize, (if (subLines >= 2) 25f else 30f) * density)
            val gap = if (subLines > 0) 1.5f * density else 0f
            val iconY = textY - (subH + gap) * 0.42f
            if (drawIcon(canvas, index, textX, iconY, side)) {
                if (subLines > 0) {
                    drawEnemySubtitle(canvas, slot.enemyIndex, textX, iconY + side / 2f + gap,
                        maxLabelWidth, subH)
                }
                return
            }
        }
        if (drawIconAndLabel(canvas, index, textX, textY, iconSize, maxLabelWidth)) return
        val baseLabel = labelOf(slot).take(if (look != null) 24 else 14)
        val label = fitLabel(if (isCurrentLayer) "● $baseLabel" else baseLabel, maxLabelWidth)
        drawLabelText(canvas, label, textX, centeredTextBaseline(textY, textPaint), look)
    }

    private fun drawIconAndLabel(canvas: Canvas, index: Int, x: Float, y: Float, side: Float, width: Float): Boolean {
        if (slots[index].actionBarSlot == 0 && slots[index].enemyIndex == 0 && slots[index].raidMark == 0 && icons.getOrNull(index) == null) return false
        if (menu?.showIconLabels != true) return drawIcon(canvas, index, x, y, side)
        val imageSize = min(side, width * .4f)
        val gap = min(3f * density, width * .05f)
        val label = fitLabel(labelOf(slots[index]), width - imageSize - gap)
        val labelWidth = textPaint.measureText(label)
        val left = x - (imageSize + gap + labelWidth) / 2
        drawIcon(canvas, index, left + imageSize / 2, y, imageSize)
        canvas.drawText(label, left + imageSize + gap + labelWidth / 2, centeredTextBaseline(y, textPaint), textPaint)
        return true
    }

    private fun drawIcon(canvas: Canvas, index: Int, x: Float, y: Float, side: Float): Boolean {
        val mark = slots[index].raidMark
        if (mark > 0) {
            RaidMarkIcons.draw(canvas, mark, x, y, side, index == selectedIndex)
            return true
        }
        val enemy = slots[index].enemyIndex
        if (enemy > 0) {
            EnemyBadge.draw(canvas, enemy, x, y, side, EnemySync.slot(enemy))
            return true
        }
        val action = slots[index].actionBarSlot
        if (action > 0) {
            app.gamenative.actionbar.ActionBarFace.draw(this, canvas, action, x, y, side, 255, index == selectedIndex)
            return true
        }
        val icon = icons.getOrNull(index) ?: return false
        val half = side / 2f
        iconBounds.set(x - half, y - half, x + half, y + half)
        canvas.drawBitmap(icon, null, iconBounds, iconPaint)
        return true
    }

    private fun fitLabel(label: String, maxWidth: Float): String {
        if (textPaint.measureText(label) <= maxWidth) return label
        val dots = "…"
        if (maxWidth < textPaint.measureText(dots)) return ""
        val count = textPaint.breakText(label, true, maxWidth - textPaint.measureText(dots), null)
        return label.take(count) + dots
    }

    private fun drawGrid(canvas: Canvas, grid: GridMenuLayout) {
        val corner = min(5f * density, grid.cellHeight * 0.15f)
        for (index in slots.indices) {
            val slot = slots[index]
            val active = index == selectedIndex && slot.isEnabled
            val left = centerX + grid.left(index)
            val top = centerY + grid.top(index)
            cellBounds.set(left, top, left + grid.cellWidth, top + grid.cellHeight)
            fillPaint.color = when {
                active -> Color.argb(220, Color.red(secondaryColor), Color.green(secondaryColor), Color.blue(secondaryColor))
                slot.isEnabled -> Color.argb(215, 26, 32, 42)
                else -> Color.argb(120, 26, 32, 42)
            }
            val look = partyLook(slot, active)
            val threat = threatLook(slot, active)
            val isCurrentLayer = slot.targetLayer != null && slot.targetLayer == activeControlLayer
            val threatFill = threat?.background
            if (look == null && threat != null && threatFill != null) {
                fillPaint.color = threatFill
                canvas.drawRoundRect(cellBounds, corner, corner, fillPaint)
                strokePaint.color = threat.stroke
                strokePaint.strokeWidth = (if (active) 2.4f else 1.1f) * density
                canvas.drawRoundRect(cellBounds, corner, corner, strokePaint)
            } else if (look != null) {
                // Class colour from the bottom of the tile up to the teammate's health share.
                fillPaint.color = look.empty
                canvas.drawRoundRect(cellBounds, corner, corner, fillPaint)
                if (look.healthFraction > 0f) {
                    slicePath.rewind()
                    slicePath.addRoundRect(cellBounds, corner, corner, Path.Direction.CW)
                    canvas.save()
                    canvas.clipPath(slicePath)
                    fillPaint.color = look.fill
                    val edge = cellBounds.bottom - cellBounds.height() * look.healthFraction
                    canvas.drawRect(cellBounds.left, edge, cellBounds.right, cellBounds.bottom, fillPaint)
                    if (look.healthFraction < 1f) {
                        fillPaint.color = look.divider
                        canvas.drawRect(cellBounds.left, edge, cellBounds.right, edge + 1.8f * density, fillPaint)
                    }
                    canvas.restore()
                }
                strokePaint.color = look.stroke
                strokePaint.strokeWidth = 1.1f * look.strokeWidthScale * density * (if (active) 1.2f else 1f)
                canvas.drawRoundRect(cellBounds, corner, corner, strokePaint)
            } else {
                val isBossEnemy = slot.enemyIndex > 0 && EnemySync.slot(slot.enemyIndex)?.isBoss == true
                if (isCurrentLayer && !active) {
                    fillPaint.color = Color.argb(232, 56, 46, 22)
                } else if (isBossEnemy && !active) {
                    fillPaint.color = Color.argb(228, 44, 22, 28)
                }
                canvas.drawRoundRect(cellBounds, corner, corner, fillPaint)
                strokePaint.color = when {
                    active -> readableTextColor(secondaryColor)
                    isCurrentLayer -> 0xFFFACC15.toInt()
                    isBossEnemy -> EnemyPalette.BOSS_GOLD
                    else -> scaledAlphaColor(primaryColor, if (slot.isEnabled) 1f else 0.4f)
                }
                strokePaint.strokeWidth = (if (active || isCurrentLayer) 2.4f else if (isBossEnemy) 1.9f else 1.1f) * density
                canvas.drawRoundRect(cellBounds, corner, corner, strokePaint)
            }
            if (threat?.glow == true) {
                slicePath.rewind()
                slicePath.addRoundRect(cellBounds, corner, corner, Path.Direction.CW)
                drawThreatGlow(canvas, slicePath)
            }
            val liveEnemy = if (slot.enemyIndex > 0) EnemySync.slot(slot.enemyIndex) else null
            var enemyBandBottom = cellBounds.top + 2f * density
            if (slot.enemyIndex > 0) {
                fillPaint.color = enemyColor(slot.enemyIndex)
                val band = min(4f * density, grid.cellHeight * .1f)
                canvas.drawRect(cellBounds.left + corner, cellBounds.top + 1.5f * density,
                    cellBounds.right - corner, cellBounds.top + 1.5f * density + band, fillPaint)
                enemyBandBottom = cellBounds.top + 1.5f * density + band
            } else if (slot.chatCommand.isNotEmpty()) {
                fillPaint.color = app.gamenative.chat.ChatChannelPreset.accentColor(slot.chatCommand)
                val band = min(4f * density, grid.cellHeight * .1f)
                canvas.drawRect(cellBounds.left + corner, cellBounds.top + 1.5f * density,
                    cellBounds.right - corner, cellBounds.top + 1.5f * density + band, fillPaint)
            }
            slicePath.rewind()
            slicePath.addRoundRect(cellBounds, corner, corner, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(slicePath)
            if (liveEnemy?.isBoss == true) {
                val pillTextSize = min(8.2f * density, grid.cellHeight * 0.14f).coerceAtLeast(6.0f * density)
                EnemyBadge.drawBossPill(
                    canvas,
                    cellBounds.right - 2.5f * density,
                    enemyBandBottom + 1.5f * density,
                    pillTextSize,
                    density,
                )
            }
            textPaint.color = when {
                isCurrentLayer && !active -> 0xFFFDE047.toInt()
                slot.isEnabled -> Color.WHITE
                else -> Color.argb(150, 255, 255, 255)
            }
            textPaint.textSize = min(textSizePx, grid.cellHeight * 0.27f)
            textPaint.isFakeBoldText = active || look != null || isCurrentLayer
            val iconSize = min(36f * density, min(grid.cellWidth, grid.cellHeight) * .75f)
            val caption = threat?.holder?.takeIf { menu?.isEnemyNameOnly != true }
            if (caption != null) {
                val captionSize = min(textSizePx * .8f, grid.cellHeight * .2f)
                val side = min(iconSize, (grid.cellHeight - captionSize * 2.4f).coerceAtLeast(grid.cellHeight * .35f))
                val iconY = cellBounds.centerY() - captionSize * .6f
                if (drawIconAndLabel(canvas, index, cellBounds.centerX(), iconY, side, grid.cellWidth * .9f)) {
                    drawCaption(canvas, caption, cellBounds.centerX(), iconY + side / 2f + captionSize * 1.05f,
                        grid.cellWidth - 6f * density, captionSize)
                    canvas.restore()
                    continue
                }
            }
            if (slot.enemyIndex > 0) {
                val subMaxW = (grid.cellWidth - 6f * density).coerceAtLeast(1f)
                val subLines = enemySubtitleLines(slot.enemyIndex, subMaxW)
                val contentTop = enemyBandBottom + 1.0f * density
                val contentBottom = cellBounds.bottom - 2.0f * density
                val contentH = (contentBottom - contentTop).coerceAtLeast(1f)
                if (subLines == 0) {
                    val side = min(iconSize, contentH * 0.80f)
                    val iconY = (contentTop + contentBottom) * 0.5f
                    if (drawIcon(canvas, index, cellBounds.centerX(), iconY, side)) {
                        canvas.restore()
                        continue
                    }
                } else {
                    val subH = if (subLines >= 2) min(textSizePx * 1.62f, contentH * 0.45f)
                               else min(textSizePx * 0.90f, contentH * 0.26f)
                    val gap = 1.2f * density
                    val maxBadge = (contentH - gap - subH).coerceAtLeast(grid.cellHeight * 0.30f)
                    val side = min(iconSize, maxBadge)
                    val stackH = side + gap + subH
                    val stackTop = contentTop + ((contentH - stackH) * 0.5f).coerceAtLeast(0f)
                    val iconY = stackTop + side * 0.5f
                    if (drawIcon(canvas, index, cellBounds.centerX(), iconY, side)) {
                        val subTop = iconY + side * 0.5f + gap
                        val availSubH = (contentBottom - subTop).coerceAtLeast(1f)
                        drawEnemySubtitle(canvas, slot.enemyIndex, cellBounds.centerX(),
                            subTop, subMaxW, min(subH, availSubH))
                        canvas.restore()
                        continue
                    }
                }
            }
            if (drawIconAndLabel(canvas, index, cellBounds.centerX(), cellBounds.centerY(), iconSize, grid.cellWidth * .9f)) {
                canvas.restore()
                continue
            }
            val baseLabel = if (slot.isEnabled || slot.label.isNotEmpty()) labelOf(slot) else "—"
            val label = if (isCurrentLayer) "● $baseLabel" else baseLabel
            drawLabelText(
                canvas, fitLabel(label, (grid.cellWidth - 8f * density).coerceAtLeast(1f)),
                cellBounds.centerX(), centeredTextBaseline(cellBounds.centerY(), textPaint), look,
            )
            canvas.restore()
        }
    }

    private fun scaledAlphaColor(color: Int, factor: Float): Int {
        val alpha = (Color.alpha(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun readableTextColor(color: Int): Int {
        val alpha = (Color.alpha(color) * 2.1f).toInt().coerceIn(160, 255)
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun centeredTextBaseline(centerY: Float, paint: Paint): Float {
        return centerY - (paint.descent() + paint.ascent()) * 0.5f
    }
}
