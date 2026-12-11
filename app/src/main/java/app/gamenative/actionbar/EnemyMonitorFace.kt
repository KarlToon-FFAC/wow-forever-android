package app.gamenative.actionbar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.RadialMenu
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * Renders, prioritizes, and hit-tests the persistent, resizable enemy monitor grid control
 * ([ControlElement.Type.ENEMY_MONITOR]).
 *
 * Displays at most [MAX_DISPLAY_COUNT] (8) enemies at a time, prioritizing:
 * 1. Boss enemies ([EnemySlot.isBoss]: world boss, encounter `UnitIsBossMob`, skull `??` level, or `boss1..8`),
 * 2. Nearest-distance enemies ([EnemySlot.distanceTier] 1..5),
 * 3. High-level enemies ([EnemySlot.effectiveSortLevel] descending, then elite/rare classification).
 */
object EnemyMonitorFace {
    const val LAYOUT_GRID_2X4 = 0
    const val LAYOUT_GRID_4X2 = 1
    const val LAYOUT_VERTICAL_1X8 = 2

    const val MAX_DISPLAY_COUNT = 8
    const val DEFAULT_MAX_COUNT = 8
    private const val AUTO_ATLAS_INTERVAL_MS = 2_200L
    private const val TARGET_COLOR = 0xFFFDE047.toInt()

    fun interface SelectHandler {
        fun select(enemyIndex: Int)
    }

    @Volatile
    var selectHandler: SelectHandler? = null

    @Volatile
    private var lastAutoAtlasRequestMs = 0L

    private val fillPaint by lazy(LazyThreadSafetyMode.NONE) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    }
    private val strokePaint by lazy(LazyThreadSafetyMode.NONE) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    }
    private val textPaint by lazy(LazyThreadSafetyMode.NONE) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
    }
    private val nameShadowPaint by lazy(LazyThreadSafetyMode.NONE) {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
        }
    }
    private val nameTintPaint by lazy(LazyThreadSafetyMode.NONE) {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    }
    private val nameTintFilters = HashMap<Int, PorterDuffColorFilter>(12)
    private val tileRect by lazy(LazyThreadSafetyMode.NONE) { RectF() }
    private val innerRect by lazy(LazyThreadSafetyMode.NONE) { RectF() }
    private val nameBmpRect by lazy(LazyThreadSafetyMode.NONE) { RectF() }
    private val clipPath by lazy(LazyThreadSafetyMode.NONE) { Path() }

    private val previewEnemies = listOf(
        EnemySlot(
            1, exists = true, target = true, tapDenied = false, inCombat = true, classification = 4, key = 0,
            threatCode = EnemyThreat.STATUS_3, attackedByMe = true, level = 24, unitName = "巴基尔 斯瑞德",
            boss = true, distanceTier = EnemySlot.DIST_MELEE,
        ),
        EnemySlot(
            2, exists = true, target = false, tapDenied = false, inCombat = true, classification = 1, key = 0,
            threatCode = EnemyThreat.STATUS_1, attackedByMe = false, level = 24, unitName = "迪菲亚 巫师",
            boss = false, distanceTier = EnemySlot.DIST_MELEE,
        ),
        EnemySlot(
            3, exists = true, target = false, tapDenied = false, inCombat = true, classification = 1, key = 0,
            threatCode = EnemyThreat.STATUS_0, attackedByMe = false, level = 23, unitName = "迪菲亚囚徒",
            boss = false, distanceTier = EnemySlot.DIST_SHORT,
        ),
        EnemySlot(
            4, exists = true, target = false, tapDenied = false, inCombat = false, classification = 0, key = 0,
            threatCode = EnemyThreat.UNKNOWN, attackedByMe = false, level = 22, unitName = "暴动苦工",
            boss = false, distanceTier = EnemySlot.DIST_MID,
        ),
        EnemySlot(
            5, exists = true, target = false, tapDenied = false, inCombat = false, classification = 2, key = 0,
            threatCode = EnemyThreat.UNKNOWN, attackedByMe = false, level = 24, unitName = "布鲁戈 艾尔克纳寇",
            boss = false, distanceTier = EnemySlot.DIST_SHORT,
        ),
        EnemySlot(
            6, exists = true, target = false, tapDenied = false, inCombat = false, classification = 1, key = 0,
            threatCode = EnemyThreat.UNKNOWN, attackedByMe = false, level = 23, unitName = "深怒卫兵",
            boss = false, distanceTier = EnemySlot.DIST_MID,
        ),
        EnemySlot(
            7, exists = true, target = false, tapDenied = false, inCombat = false, classification = 0, key = 0,
            threatCode = EnemyThreat.UNKNOWN, attackedByMe = false, level = 22, unitName = "监狱巡逻兵",
            boss = false, distanceTier = EnemySlot.DIST_LONG,
        ),
        EnemySlot(
            8, exists = true, target = false, tapDenied = false, inCombat = false, classification = 0, key = 0,
            threatCode = EnemyThreat.UNKNOWN, attackedByMe = false, level = 21, unitName = "迪菲亚窃贼",
            boss = false, distanceTier = EnemySlot.DIST_LONG,
        ),
    )

    @JvmStatic
    fun clampMaxCount(maxCount: Int): Int = maxCount.coerceIn(1, MAX_DISPLAY_COUNT)

    @JvmStatic
    fun clampLayout(layout: Int): Int =
        if (layout in LAYOUT_GRID_2X4..LAYOUT_VERTICAL_1X8) layout else LAYOUT_GRID_2X4

    /** Default unscaled half-width / half-height in snapping units. */
    @JvmStatic
    fun halfSize(layout: Int, maxCount: Int, snappingSize: Int): IntArray {
        val count = clampMaxCount(maxCount)
        val (cols, rows) = gridDims(layout, count)
        return when (clampLayout(layout)) {
            LAYOUT_VERTICAL_1X8 -> intArrayOf(snappingSize * 5, (snappingSize * (rows * 2.3f)).toInt().coerceAtLeast(snappingSize * 3))
            LAYOUT_GRID_4X2 -> intArrayOf(snappingSize * (cols * 3), (snappingSize * (rows * 2.8f)).toInt().coerceAtLeast(snappingSize * 3))
            else -> intArrayOf(snappingSize * (cols * 4).coerceAtLeast(5), (snappingSize * (rows * 2.6f)).toInt().coerceAtLeast(snappingSize * 3))
        }
    }

    internal fun gridDims(layout: Int, maxCount: Int): Pair<Int, Int> {
        val n = clampMaxCount(maxCount)
        return when (clampLayout(layout)) {
            LAYOUT_VERTICAL_1X8 -> 1 to n
            LAYOUT_GRID_4X2 -> {
                val cols = minOf(4, n)
                cols to ((n + cols - 1) / cols)
            }
            else -> {
                val cols = minOf(2, n)
                cols to ((n + cols - 1) / cols)
            }
        }
    }

    private fun distanceRank(slot: EnemySlot): Int = when (slot.distanceTier) {
        EnemySlot.DIST_MELEE -> 1
        EnemySlot.DIST_SHORT -> 2
        EnemySlot.DIST_MID -> 3
        EnemySlot.DIST_LONG -> 4
        EnemySlot.DIST_FAR -> 5
        else -> if (slot.target || slot.inCombat || slot.attackedByMe) 3 else 4
    }

    private fun classificationRank(cls: Int): Int = when (cls) {
        4 -> 4 // worldboss
        3 -> 3 // rareelite
        1 -> 2 // elite
        2 -> 1 // rare
        0 -> 0 // normal
        else -> -1 // trivial / minus
    }

    internal val PRIORITY_COMPARATOR = Comparator<EnemySlot> { a, b ->
        if (a.isBoss != b.isBoss) return@Comparator if (a.isBoss) -1 else 1
        val distDiff = distanceRank(a) - distanceRank(b)
        if (distDiff != 0) return@Comparator distDiff
        val levelDiff = b.effectiveSortLevel - a.effectiveSortLevel
        if (levelDiff != 0) return@Comparator levelDiff
        val classDiff = classificationRank(b.classification) - classificationRank(a.classification)
        if (classDiff != 0) return@Comparator classDiff
        if (a.target != b.target) return@Comparator if (a.target) -1 else 1
        if (a.inCombat != b.inCombat) return@Comparator if (a.inCombat) -1 else 1
        a.index - b.index
    }

    /**
     * Filters live enemies and returns at most [maxCount] (capped at [MAX_DISPLAY_COUNT] = 8),
     * ordered by Boss -> nearest distance -> highest level -> elite classification -> target/combat -> slot index.
     */
    internal fun selectEnemies(
        enemies: List<EnemySlot> = EnemySync.nearby(),
        maxCount: Int = DEFAULT_MAX_COUNT,
        editMode: Boolean = false,
    ): List<EnemySlot> {
        val cap = clampMaxCount(maxCount)
        val source = if (editMode) previewEnemies.take(cap) else enemies.filter { it.exists }
        if (source.isEmpty()) return emptyList()
        return source.sortedWith(PRIORITY_COMPARATOR).take(cap)
    }

    @JvmStatic
    fun hitEnemyIndex(bounds: Rect, x: Float, y: Float, layout: Int, maxCount: Int): Int {
        if (!bounds.contains(x.toInt(), y.toInt())) return 0
        val cap = clampMaxCount(maxCount)
        val slots = selectEnemies(maxCount = cap, editMode = false)
        if (slots.isEmpty()) return 0
        val (cols, rows) = gridDims(layout, cap)
        val cellW = bounds.width().toFloat() / cols.coerceAtLeast(1)
        val cellH = bounds.height().toFloat() / rows.coerceAtLeast(1)
        if (cellW <= 0f || cellH <= 0f) return 0
        val col = ((x - bounds.left) / cellW).toInt().coerceIn(0, cols - 1)
        val row = ((y - bounds.top) / cellH).toInt().coerceIn(0, rows - 1)
        val idx = row * cols + col
        return slots.getOrNull(idx)?.index ?: 0
    }

    @JvmStatic
    fun selectEnemy(enemyIndex: Int) {
        if (enemyIndex !in 1..EnemyWire.MAX_SLOTS) return
        selectHandler?.select(enemyIndex)
    }

    @JvmStatic
    fun draw(
        view: View,
        canvas: Canvas,
        bounds: Rect,
        layout: Int,
        maxCount: Int,
        pressedEnemyIndex: Int,
        opacityAlpha: Int,
        editMode: Boolean,
        editSelected: Boolean,
    ) {
        val alphaScale = (opacityAlpha.coerceIn(25, 255)) / 255f
        val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
        val cap = clampMaxCount(maxCount)
        val now = SystemClock.uptimeMillis()
        val slots = selectEnemies(EnemySync.nearby(now), cap, editMode)

        if (editSelected) {
            strokePaint.color = Color.argb(220, 250, 204, 21)
            strokePaint.strokeWidth = 2f * density
            canvas.drawRoundRect(
                bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(),
                6f * density, 6f * density, strokePaint,
            )
        }

        if (slots.isEmpty()) {
            // Subtle unobtrusive idle indicator when no enemies are nearby; touch events pass right through.
            fillPaint.color = Color.argb((42 * alphaScale).toInt(), 18, 24, 34)
            tileRect.set(bounds)
            canvas.drawRoundRect(tileRect, 6f * density, 6f * density, fillPaint)
            strokePaint.color = Color.argb((78 * alphaScale).toInt(), 100, 116, 139)
            strokePaint.strokeWidth = 1f * density
            canvas.drawRoundRect(tileRect, 6f * density, 6f * density, strokePaint)
            return
        }

        if (!editMode && !EnemyNameAtlas.isPending(now) && now - lastAutoAtlasRequestMs >= AUTO_ATLAS_INTERVAL_MS) {
            val needsSecretCapture = slots.any { it.unitName.isBlank() && EnemySync.nameBitmap(it.index, now) == null }
            if (needsSecretCapture && EnemyNameAtlas.requestCapture()) {
                lastAutoAtlasRequestMs = now
            }
        }

        val (cols, rows) = gridDims(layout, cap)
        val gap = (3f * density).coerceAtMost(minOf(bounds.width(), bounds.height()) * 0.04f)
        val cellW = (bounds.width().toFloat() - gap * (cols - 1)) / cols
        val cellH = (bounds.height().toFloat() - gap * (rows - 1)) / rows
        if (cellW <= 4f || cellH <= 4f) return
        val corner = minOf(5f * density, minOf(cellW, cellH) * 0.16f)

        for (i in slots.indices) {
            val enemy = slots[i]
            val col = i % cols
            val row = i / cols
            val left = bounds.left + col * (cellW + gap)
            val top = bounds.top + row * (cellH + gap)
            tileRect.set(left, top, left + cellW, top + cellH)
            drawEnemyTile(canvas, enemy, tileRect, corner, enemy.index == pressedEnemyIndex, alphaScale, density, now)
        }
    }

    private fun drawEnemyTile(
        canvas: Canvas,
        enemy: EnemySlot,
        rect: RectF,
        corner: Float,
        pressed: Boolean,
        alphaScale: Float,
        density: Float,
        now: Long,
    ) {
        val threat = EnemyThreatLook.of(true, RadialMenu.DEFAULT_THREAT_COLORS, enemy, pressed) {
            PartySync.view(it).label
        }
        val threatFill = threat?.background
        val baseFill = when {
            pressed -> Color.argb(232, 3, 105, 161)
            threatFill != null -> threatFill
            enemy.isBoss -> Color.argb(232, 46, 20, 26)
            else -> Color.argb(220, 22, 28, 38)
        }
        fillPaint.color = scaleAlpha(baseFill, alphaScale)
        canvas.drawRoundRect(rect, corner, corner, fillPaint)

        // Outer border: pressed white > target gold > threat stroke > boss gold > subtle slate.
        strokePaint.color = when {
            pressed -> Color.WHITE
            enemy.target -> TARGET_COLOR
            threatFill != null && threat.stroke != 0 -> scaleAlpha(threat.stroke, maxOf(0.85f, alphaScale))
            enemy.isBoss -> scaleAlpha(EnemyPalette.BOSS_GOLD, maxOf(0.9f, alphaScale))
            else -> Color.argb((150 * alphaScale).toInt(), 148, 163, 184)
        }
        strokePaint.strokeWidth = when {
            pressed -> 2.4f * density
            enemy.target -> 2.2f * density
            enemy.isBoss -> 1.9f * density
            else -> 1.15f * density
        }
        canvas.drawRoundRect(rect, corner, corner, strokePaint)

        if (enemy.target && !pressed && (threatFill != null || enemy.isBoss)) {
            val inset = 2.0f * density
            if (rect.width() > inset * 4 && rect.height() > inset * 4) {
                innerRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
                strokePaint.color = TARGET_COLOR
                strokePaint.strokeWidth = 1.25f * density
                canvas.drawRoundRect(
                    innerRect,
                    (corner - inset * 0.5f).coerceAtLeast(1f),
                    (corner - inset * 0.5f).coerceAtLeast(1f),
                    strokePaint,
                )
            }
        }

        if (threat?.glow == true) {
            clipPath.rewind()
            clipPath.addRoundRect(rect, corner, corner, Path.Direction.CW)
            drawAttackedGlow(canvas, clipPath, density, alphaScale, now)
        }

        val paletteColor = EnemyPalette.color(enemy.index)
        val bandH = min(3.4f * density, rect.height() * 0.09f)
        fillPaint.color = scaleAlpha(paletteColor, alphaScale)
        canvas.drawRect(
            rect.left + corner,
            rect.top + 1.2f * density,
            rect.right - corner,
            rect.top + 1.2f * density + bandH,
            fillPaint,
        )

        clipPath.rewind()
        clipPath.addRoundRect(rect, corner, corner, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        val contentTop = rect.top + 1.2f * density + bandH + 1.2f * density
        val contentBottom = rect.bottom - 1.8f * density
        val contentH = (contentBottom - contentTop).coerceAtLeast(1f)
        val cellW = rect.width()
        val cellH = rect.height()
        val badgeAlpha = (255 * alphaScale).toInt().coerceIn(25, 255)

        val name = enemy.unitName.trim()
        val rawBmp = if (name.isEmpty()) EnemySync.nameBitmap(enemy.index, now) else null
        val nameBmp = rawBmp?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        val levelLabel = formatLevelAndDist(enemy)

        // Horizontal card layout when the tile is wide relative to its height (e.g. 2x4 or 1x8 monitor tiles);
        // compact stacked grid layout when the tile is square/tall (like RadialMenuOverlayView grid cells).
        if (cellW >= cellH * 1.48f && cellW >= 62f * density) {
            val padX = 3.5f * density
            val badgeSide = min(contentH * 0.86f, min(28f * density, cellW * 0.34f))
            val badgeCx = rect.left + padX + badgeSide * 0.5f
            val badgeCy = (contentTop + contentBottom) * 0.5f
            EnemyBadge.draw(canvas, enemy.index, badgeCx, badgeCy, badgeSide, enemy, badgeAlpha)

            val textLeft = rect.left + padX + badgeSide + 3.5f * density
            var topRightReserve = 0f
            if (enemy.isBoss) {
                val pillSize = min(7.8f * density, contentH * 0.30f).coerceAtLeast(5.8f * density)
                topRightReserve = EnemyBadge.drawBossPill(
                    canvas,
                    rect.right - padX,
                    contentTop + 0.5f * density,
                    pillSize,
                    density,
                    badgeAlpha,
                ) + 2.5f * density
            }
            val availW = (rect.right - padX - textLeft).coerceAtLeast(6f * density)
            val topLineW = (availW - topRightReserve).coerceAtLeast(6f * density)
            val metaSize = (contentH * 0.32f).coerceIn(6.5f * density, 10.5f * density)
            val nameSize = (contentH * 0.38f).coerceIn(7.2f * density, 12.2f * density)

            if (levelLabel.isNotEmpty()) {
                val metaColor = if (enemy.isBoss) EnemyPalette.BOSS_GOLD else paletteColor
                drawLeftText(
                    canvas,
                    fitText(levelLabel, topLineW, metaSize, bold = enemy.isBoss),
                    textLeft,
                    contentTop + contentH * 0.28f,
                    metaSize,
                    metaColor,
                    bold = enemy.isBoss,
                    alphaScale = alphaScale,
                    density = density,
                )
            }
            val nameTop = if (levelLabel.isNotEmpty()) contentTop + contentH * 0.50f else contentTop + contentH * 0.18f
            val nameMaxH = (contentBottom - nameTop).coerceAtLeast(1f)
            if (nameBmp != null) {
                drawTintedBitmapLeft(canvas, nameBmp, textLeft, nameTop, availW, nameMaxH, paletteColor, badgeAlpha, density)
            } else if (name.isNotEmpty()) {
                drawLeftText(
                    canvas,
                    fitText(name, availW, nameSize, bold = true),
                    textLeft,
                    nameTop + nameMaxH * 0.5f,
                    min(nameSize, nameMaxH * 0.88f),
                    paletteColor,
                    bold = true,
                    alphaScale = alphaScale,
                    density = density,
                )
            }
        } else {
            if (enemy.isBoss) {
                val pillSize = min(7.6f * density, cellH * 0.14f).coerceAtLeast(5.6f * density)
                EnemyBadge.drawBossPill(
                    canvas,
                    rect.right - 2.2f * density,
                    contentTop + 0.5f * density,
                    pillSize,
                    density,
                    badgeAlpha,
                )
            }
            val subMaxW = (cellW - 5f * density).coerceAtLeast(1f)
            val hasName = name.isNotEmpty() || nameBmp != null
            val subLines = when {
                levelLabel.isNotEmpty() && hasName -> 2
                levelLabel.isNotEmpty() || hasName -> 1
                else -> 0
            }
            val maxIcon = min(32f * density, min(cellW, cellH) * 0.72f)
            if (subLines == 0) {
                val side = min(maxIcon, contentH * 0.80f)
                EnemyBadge.draw(canvas, enemy.index, rect.centerX(), (contentTop + contentBottom) * 0.5f, side, enemy, badgeAlpha)
            } else {
                val baseTextPx = (cellH * 0.20f).coerceIn(6.8f * density, 11.5f * density)
                val subH = if (subLines >= 2) min(baseTextPx * 2.05f, contentH * 0.46f)
                else min(baseTextPx * 1.08f, contentH * 0.28f)
                val gap = 1.0f * density
                val side = min(maxIcon, (contentH - gap - subH).coerceAtLeast(cellH * 0.28f))
                val stackH = side + gap + subH
                val stackTop = contentTop + ((contentH - stackH) * 0.5f).coerceAtLeast(0f)
                val iconY = stackTop + side * 0.5f
                EnemyBadge.draw(canvas, enemy.index, rect.centerX(), iconY, side, enemy, badgeAlpha)
                val subTop = iconY + side * 0.5f + gap
                val availSubH = min(subH, (contentBottom - subTop).coerceAtLeast(1f))
                drawCenteredSubtitle(
                    canvas,
                    enemy,
                    levelLabel,
                    name,
                    nameBmp,
                    rect.centerX(),
                    subTop,
                    subMaxW,
                    availSubH,
                    paletteColor,
                    badgeAlpha,
                    alphaScale,
                    density,
                )
            }
        }

        canvas.restore()
    }

    private fun formatLevelAndDist(enemy: EnemySlot): String {
        val lv = when {
            enemy.skullLevel -> "Lv.??"
            enemy.level > 0 -> "Lv.${enemy.level}"
            enemy.isBoss -> "BOSS"
            else -> ""
        }
        val dist = when (enemy.distanceTier) {
            EnemySlot.DIST_MELEE -> "近战"
            EnemySlot.DIST_SHORT -> "近距"
            EnemySlot.DIST_MID -> "中距"
            EnemySlot.DIST_LONG -> "远距"
            EnemySlot.DIST_FAR -> ">40码"
            else -> ""
        }
        return when {
            lv.isNotEmpty() && dist.isNotEmpty() -> "$lv·$dist"
            lv.isNotEmpty() -> lv
            else -> dist
        }
    }

    private fun drawCenteredSubtitle(
        canvas: Canvas,
        enemy: EnemySlot,
        levelLabel: String,
        name: String,
        nameBmp: Bitmap?,
        cx: Float,
        top: Float,
        maxWidth: Float,
        maxHeight: Float,
        paletteColor: Int,
        badgeAlpha: Int,
        alphaScale: Float,
        density: Float,
    ) {
        if (maxHeight <= 1f) return
        val hasName = name.isNotEmpty() || nameBmp != null
        val twoLines = levelLabel.isNotEmpty() && hasName
        val lineSize = (if (twoLines) maxHeight * 0.43f else maxHeight * 0.78f).coerceAtLeast(min(6.0f * density, maxHeight * 0.40f))
        var curTop = top
        if (levelLabel.isNotEmpty()) {
            val lvColor = if (enemy.isBoss) EnemyPalette.BOSS_GOLD else paletteColor
            val actualSize = min(lineSize, if (twoLines) maxHeight * 0.45f else maxHeight * 0.85f)
            drawCenteredOutlinedText(
                canvas,
                fitText(levelLabel, maxWidth, actualSize, bold = enemy.isBoss),
                cx,
                curTop + actualSize * 0.56f,
                actualSize,
                lvColor,
                bold = enemy.isBoss,
                alphaScale = alphaScale,
                density = density,
            )
            curTop += actualSize * 1.08f
        }
        val remH = ((top + maxHeight) - curTop).coerceAtLeast(1f)
        if (nameBmp != null) {
            val scale = min(maxWidth / nameBmp.width.toFloat(), remH / nameBmp.height.toFloat())
            val drawW = nameBmp.width * scale
            val drawH = nameBmp.height * scale
            val left = cx - drawW * 0.5f
            drawTintedBitmapAt(canvas, nameBmp, left, curTop, drawW, drawH, paletteColor, badgeAlpha, density)
        } else if (name.isNotEmpty()) {
            val actualSize = min(lineSize, remH * 0.86f)
            drawCenteredOutlinedText(
                canvas,
                fitText(name, maxWidth, actualSize, bold = true),
                cx,
                curTop + remH * 0.5f,
                actualSize,
                paletteColor,
                bold = true,
                alphaScale = alphaScale,
                density = density,
            )
        }
    }

    private fun drawTintedBitmapLeft(
        canvas: Canvas,
        bmp: Bitmap,
        left: Float,
        top: Float,
        maxW: Float,
        maxH: Float,
        color: Int,
        alpha: Int,
        density: Float,
    ) {
        val scale = min(maxW / bmp.width.toFloat(), maxH / bmp.height.toFloat())
        val drawW = bmp.width * scale
        val drawH = bmp.height * scale
        val drawTop = top + ((maxH - drawH) * 0.5f).coerceAtLeast(0f)
        drawTintedBitmapAt(canvas, bmp, left, drawTop, drawW, drawH, color, alpha, density)
    }

    private fun drawTintedBitmapAt(
        canvas: Canvas,
        bmp: Bitmap,
        left: Float,
        top: Float,
        drawW: Float,
        drawH: Float,
        color: Int,
        alpha: Int,
        density: Float,
    ) {
        val shadow = (0.8f * density).coerceAtMost(drawH * 0.1f)
        nameShadowPaint.alpha = alpha
        nameBmpRect.set(left + shadow, top + shadow, left + drawW + shadow, top + drawH + shadow)
        canvas.drawBitmap(bmp, null, nameBmpRect, nameShadowPaint)
        nameTintPaint.colorFilter = nameTintFilters.getOrPut(color) {
            PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        }
        nameTintPaint.alpha = alpha
        nameBmpRect.set(left, top, left + drawW, top + drawH)
        canvas.drawBitmap(bmp, null, nameBmpRect, nameTintPaint)
    }

    private fun drawAttackedGlow(canvas: Canvas, path: Path, density: Float, alphaScale: Float, now: Long) {
        val phase = (now % 1200L) / 1200f
        val pulse = (0.62f + 0.38f * abs(sin(phase * Math.PI.toFloat()))) * alphaScale
        val glow = EnemyThreatLook.GLOW
        canvas.save()
        canvas.clipPath(path)
        val widths = floatArrayOf(11f, 6.5f, 3.0f)
        val alphas = intArrayOf(45, 95, 195)
        for (i in widths.indices) {
            strokePaint.color = Color.argb(
                (alphas[i] * pulse).toInt().coerceIn(0, 255),
                Color.red(glow),
                Color.green(glow),
                Color.blue(glow),
            )
            strokePaint.strokeWidth = widths[i] * density
            canvas.drawPath(path, strokePaint)
        }
        canvas.restore()
    }

    private fun fitText(text: String, maxWidth: Float, size: Float, bold: Boolean): String {
        if (text.isEmpty() || maxWidth <= 2f) return ""
        textPaint.textSize = size
        textPaint.isFakeBoldText = bold
        if (textPaint.measureText(text) <= maxWidth) return text
        val dots = "…"
        val dotsW = textPaint.measureText(dots)
        if (maxWidth <= dotsW) return ""
        val count = textPaint.breakText(text, true, maxWidth - dotsW, null)
        return if (count <= 0) "" else text.take(count) + dots
    }

    private fun drawLeftText(
        canvas: Canvas,
        text: String,
        x: Float,
        centerY: Float,
        size: Float,
        color: Int,
        bold: Boolean,
        alphaScale: Float,
        density: Float,
    ) {
        if (text.isEmpty()) return
        textPaint.textSize = size
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.isFakeBoldText = bold
        val baseline = centerY - (textPaint.ascent() + textPaint.descent()) * 0.5f
        textPaint.style = Paint.Style.STROKE
        textPaint.strokeWidth = (2.2f * density).coerceAtLeast(1.3f)
        textPaint.strokeJoin = Paint.Join.ROUND
        textPaint.color = Color.argb((235 * alphaScale).toInt(), 0, 0, 0)
        canvas.drawText(text, x, baseline, textPaint)
        textPaint.style = Paint.Style.FILL
        textPaint.color = scaleAlpha(color, alphaScale)
        canvas.drawText(text, x, baseline, textPaint)
    }

    private fun drawCenteredOutlinedText(
        canvas: Canvas,
        text: String,
        x: Float,
        centerY: Float,
        size: Float,
        color: Int,
        bold: Boolean,
        alphaScale: Float,
        density: Float,
    ) {
        if (text.isEmpty()) return
        textPaint.textSize = size
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.isFakeBoldText = bold
        val baseline = centerY - (textPaint.ascent() + textPaint.descent()) * 0.5f
        textPaint.style = Paint.Style.STROKE
        textPaint.strokeWidth = (2.2f * density).coerceAtLeast(1.3f)
        textPaint.strokeJoin = Paint.Join.ROUND
        textPaint.color = Color.argb((235 * alphaScale).toInt(), 0, 0, 0)
        canvas.drawText(text, x, baseline, textPaint)
        textPaint.style = Paint.Style.FILL
        textPaint.color = scaleAlpha(color, alphaScale)
        canvas.drawText(text, x, baseline, textPaint)
    }

    private fun scaleAlpha(color: Int, scale: Float): Int {
        val a = (Color.alpha(color) * scale).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    internal fun resetForTest() {
        lastAutoAtlasRequestMs = 0L
        selectHandler = null
    }
}
