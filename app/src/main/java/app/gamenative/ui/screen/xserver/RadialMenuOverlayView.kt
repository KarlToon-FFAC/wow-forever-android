package app.gamenative.ui.screen.xserver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import app.gamenative.R
import app.gamenative.actionbar.EnemyBadge
import app.gamenative.actionbar.EnemyPalette
import app.gamenative.actionbar.EnemySync
import app.gamenative.input.WowButtonIcons
import com.winlator.inputcontrols.RadialMenu
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

internal class RadialMenuOverlayView(context: Context) : View(context) {
    private val screenDensity = resources.displayMetrics.density
    private var density = screenDensity

    fun prepareGeometry(menu: RadialMenu, width: Float, height: Float) {
        val requested = screenDensity * menu.sizePercent / 100f
        val diameter = if (menu.style == RadialMenu.Style.DIRECTIONAL) 116f else 264f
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
    fun displayRadius(style: RadialMenu.Style) = if (style == RadialMenu.Style.DIRECTIONAL) 58f * density else radiusPx
    fun deadZone(style: RadialMenu.Style) = if (style == RadialMenu.Style.DIRECTIONAL) 18f * density else innerRadiusPx

    private var menu: RadialMenu? = null
    private var gridLayout: GridMenuLayout? = null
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
             slots: List<RadialMenu.Slot> = menu.selectionSlots) {
        this.menu = menu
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
        if (slots.any { it.enemyIndex > 0 }) postInvalidateDelayed(120)
        if (currentMenu.style == RadialMenu.Style.GRID) {
            gridLayout?.let { drawGrid(canvas, it) }
            return
        }
        if (currentMenu.style == RadialMenu.Style.DIRECTIONAL) {
            drawDirectional(canvas, slots)
            return
        }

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
            drawSlice(canvas, startAngle, sweep, active)
            if (slots[index].enemyIndex > 0) drawEnemyRim(canvas, slots[index].enemyIndex, startAngle, sweep)
            drawSlotLabel(canvas, slots[index], index, sweep, clampedCenterX, clampedCenterY, active)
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

    private fun drawSlice(canvas: Canvas, startAngle: Float, sweep: Float, active: Boolean) {
        if (sweep >= 359.9f) {
            drawFullRing(canvas, active)
            return
        }

        slicePath.rewind()
        slicePath.fillType = Path.FillType.WINDING
        slicePath.arcTo(arcBounds, startAngle, sweep)
        slicePath.arcTo(innerArcBounds, startAngle + sweep, -sweep)
        slicePath.close()

        drawSlicePath(canvas, active)
    }

    private fun drawFullRing(canvas: Canvas, active: Boolean) {
        slicePath.rewind()
        slicePath.fillType = Path.FillType.EVEN_ODD
        slicePath.addOval(arcBounds, Path.Direction.CW)
        slicePath.addOval(innerArcBounds, Path.Direction.CW)
        drawSlicePath(canvas, active)
    }

    private fun drawSlicePath(canvas: Canvas, active: Boolean) {
        fillPaint.color = if (active) {
            Color.argb(248, Color.red(secondaryColor), Color.green(secondaryColor), Color.blue(secondaryColor))
        } else {
            Color.argb(236, 26, 32, 42)
        }
        canvas.drawPath(slicePath, fillPaint)

        strokePaint.color = if (active) {
            scaledAlphaColor(secondaryColor, 1.65f)
        } else {
            scaledAlphaColor(primaryColor, 1f)
        }
        strokePaint.strokeWidth = if (active) 2.4f * density else 1.2f * density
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
    ) {
        val angleRad = Math.toRadians((-90.0 + index * sweep).toDouble())
        val textX = centerX + cos(angleRad).toFloat() * textRadiusPx
        val textY = centerY + sin(angleRad).toFloat() * textRadiusPx
        textPaint.color = if (active && Color.luminance(secondaryColor) > 0.45f) Color.BLACK else Color.WHITE
        textPaint.textSize = textSizePx
        textPaint.isFakeBoldText = active
        val sliceWidth = 2f * textRadiusPx * sin(Math.toRadians((sweep * 0.5f).toDouble())).toFloat()
        val maxLabelWidth = min(radiusPx * 0.62f, (sliceWidth - 8f * density).coerceAtLeast(24f * density))
        val iconSize = if (slots.size == 1) 36f * density else min(36f * density, maxLabelWidth)
        if (drawIconAndLabel(canvas, index, textX, textY, iconSize, if (slots.size == 1) radiusPx * .62f else maxLabelWidth)) return
        val label = fitLabel(slot.displayLabel.take(14), maxLabelWidth)
        canvas.drawText(label, textX, centeredTextBaseline(textY, textPaint), textPaint)
    }

    private fun drawIconAndLabel(canvas: Canvas, index: Int, x: Float, y: Float, side: Float, width: Float): Boolean {
        if (slots[index].actionBarSlot == 0 && slots[index].enemyIndex == 0 && icons.getOrNull(index) == null) return false
        if (menu?.showIconLabels != true) return drawIcon(canvas, index, x, y, side)
        val imageSize = min(side, width * .4f)
        val gap = min(3f * density, width * .05f)
        val label = fitLabel(slots[index].displayLabel, width - imageSize - gap)
        val labelWidth = textPaint.measureText(label)
        val left = x - (imageSize + gap + labelWidth) / 2
        drawIcon(canvas, index, left + imageSize / 2, y, imageSize)
        canvas.drawText(label, left + imageSize + gap + labelWidth / 2, centeredTextBaseline(y, textPaint), textPaint)
        return true
    }

    private fun drawIcon(canvas: Canvas, index: Int, x: Float, y: Float, side: Float): Boolean {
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
            canvas.drawRoundRect(cellBounds, corner, corner, fillPaint)
            strokePaint.color = if (active) readableTextColor(secondaryColor) else
                scaledAlphaColor(primaryColor, if (slot.isEnabled) 1f else 0.4f)
            strokePaint.strokeWidth = (if (active) 2.4f else 1.1f) * density
            canvas.drawRoundRect(cellBounds, corner, corner, strokePaint)
            if (slot.enemyIndex > 0) {
                fillPaint.color = enemyColor(slot.enemyIndex)
                val band = min(4f * density, grid.cellHeight * .1f)
                canvas.drawRect(cellBounds.left + corner, cellBounds.top + 1.5f * density,
                    cellBounds.right - corner, cellBounds.top + 1.5f * density + band, fillPaint)
            }
            textPaint.color = if (slot.isEnabled) Color.WHITE else Color.argb(150, 255, 255, 255)
            textPaint.textSize = min(textSizePx, grid.cellHeight * 0.27f)
            textPaint.isFakeBoldText = active
            val iconSize = min(36f * density, min(grid.cellWidth, grid.cellHeight) * .75f)
            if (drawIconAndLabel(canvas, index, cellBounds.centerX(), cellBounds.centerY(), iconSize, grid.cellWidth * .9f)) continue
            val label = if (slot.isEnabled || slot.label.isNotEmpty()) slot.displayLabel else "—"
            canvas.drawText(
                fitLabel(label, (grid.cellWidth - 8f * density).coerceAtLeast(1f)),
                cellBounds.centerX(), centeredTextBaseline(cellBounds.centerY(), textPaint), textPaint,
            )
        }
    }

    private fun drawDirectional(canvas: Canvas, slots: List<RadialMenu.Slot>) {
        val radius = displayRadius(RadialMenu.Style.DIRECTIONAL)
        fillPaint.color = Color.argb(236, 26, 32, 42)
        canvas.drawCircle(centerX, centerY, radius, fillPaint)
        val sweep = 360f / slots.size
        val iconRadius = radius * .66f
        val spacing = 2f * iconRadius * sin(Math.PI / slots.size).toFloat()
        val iconSize = if (slots.size == 1) 20f * density else min(20f * density, spacing * .78f)
        val inset = 4f * density
        arcBounds.set(centerX - radius + inset, centerY - radius + inset, centerX + radius - inset, centerY + radius - inset)
        for (i in slots.indices) {
            val active = i == selectedIndex
            strokePaint.color = when {
                slots[i].enemyIndex > 0 -> enemyColor(slots[i].enemyIndex)
                active -> readableTextColor(secondaryColor)
                slots[i].isEnabled -> scaledAlphaColor(primaryColor, 0.75f)
                else -> scaledAlphaColor(primaryColor, 0.2f)
            }
            strokePaint.strokeWidth = (if (active) 5f else 2f) * density
            canvas.drawArc(arcBounds, -90f + (i - 0.5f) * sweep + 3f, sweep - 6f, false, strokePaint)
            val angle = Math.toRadians(-90.0 + i * sweep)
            val iconX = centerX + cos(angle).toFloat() * iconRadius
            val iconY = centerY + sin(angle).toFloat() * iconRadius
            textPaint.color = Color.WHITE
            textPaint.textSize = 8f * density
            textPaint.isFakeBoldText = active
            drawIconAndLabel(canvas, i, iconX, iconY, iconSize, min(36f * density, if (slots.size == 1) radius else spacing * .92f))
        }
        textPaint.color = Color.WHITE
        textPaint.textSize = textSizePx
        textPaint.isFakeBoldText = selectedIndex >= 0
        val label = slots.getOrNull(selectedIndex)?.displayLabel
            ?: slots.singleOrNull()?.takeIf { !it.isEnabled && it.label.isNotEmpty() }?.label ?: centerLabel
        val maxLabelWidth = if (slots.any { it.actionBarSlot > 0 || it.enemyIndex > 0 } || icons.any { it != null }) iconRadius * 1.4f else radius * 1.65f
        canvas.drawText(fitLabel(label, maxLabelWidth), centerX, centeredTextBaseline(centerY, textPaint), textPaint)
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
