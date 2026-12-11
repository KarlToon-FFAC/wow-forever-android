package app.gamenative.ui.screen.xserver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import app.gamenative.actionbar.EnemyFrame
import app.gamenative.actionbar.EnemyPalette
import app.gamenative.actionbar.EnemySlot
import app.gamenative.actionbar.EnemySync
import app.gamenative.actionbar.EnemyThreat
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.RadialMenu
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RadialMenuOverlayIconTest {
    @Test
    fun openWheelKeepsItsBackdropOpaqueEvenWithFaintControls() {
        val view = RadialMenuOverlayView(ApplicationProvider.getApplicationContext<Context>())
        val size = (view.radiusPx * 3).toInt()
        val center = size / 2f
        view.layout(0, 0, size, size)
        view.setControlsStyle(0x08ffffff, 0x080277bd)
        val menu = RadialMenu().apply {
            addSlot(RadialMenu.Slot("Map", Binding.KEY_M))
            addSlot(RadialMenu.Slot("Bag", Binding.KEY_B))
        }
        view.show(menu, center, center)
        val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(image))
        val sample = image.getPixel(center.toInt(), (center - view.radiusPx * .85f).toInt())
        assertTrue(android.graphics.Color.alpha(sample) >= 230)
        assertTrue(android.graphics.Color.red(sample) < 60)
    }

    @Test
    fun allMenuStylesRenderTheSelectedIconAndRestoreTextWhenCleared() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val overlay = RadialMenuOverlayView(context)
        val size = (overlay.radiusPx * 3).toInt()
        overlay.layout(0, 0, size, size)
        val grid = GridMenuLayout.create(2, context.resources.displayMetrics.density, size.toFloat(), size.toFloat())
        val menu = RadialMenu()
        val slot = RadialMenu.Slot("Stun", Binding.KEY_1)
        menu.addSlot(slot)
        menu.addSlot(RadialMenu.Slot("Map", Binding.KEY_M))

        fun render(iconKey: String): Bitmap {
            slot.wowIconKey = iconKey
            overlay.show(menu, size / 2f, size / 2f, grid)
            val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            overlay.draw(Canvas(result))
            overlay.hide()
            return result
        }

        for (style in RadialMenu.Style.values()) {
            menu.style = style
            val text = render("")
            val iconOnly = render("spell_holy_sealofmight")
            assertFalse(style.name, text.sameAs(iconOnly))
            menu.showIconLabels = true
            assertFalse(style.name, iconOnly.sameAs(render("spell_holy_sealofmight")))
            menu.showIconLabels = false
            assertTrue(style.name, text.sameAs(render("missing_icon")))
            assertTrue(style.name, text.sameAs(render("")))
        }
    }
    @Test
    fun enemySlotsUseTheirNumberColourGoldForTargetAndGreyWhenAbsent() {
        val view = RadialMenuOverlayView(ApplicationProvider.getApplicationContext<Context>())
        val size = (view.radiusPx * 3).toInt()
        val center = size / 2f
        val ring = view.radiusPx * 86f / 132f
        view.layout(0, 0, size, size)
        val menu = RadialMenu().apply {
            addSlot(RadialMenu.Slot().apply { enemyIndex = 1 })
            addSlot(RadialMenu.Slot().apply { enemyIndex = 2 })
        }
        fun render(target: Boolean): Bitmap {
            EnemySync.update(
                EnemyFrame(true, target, listOf(
                    EnemySlot(1, true, target, false, true, 1, 300),
                    EnemySlot(2, false, false, false, false, 0, 301),
                )),
                android.os.SystemClock.uptimeMillis(),
            )
            view.show(menu, center, center)
            val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            view.hide()
            return image
        }
        fun Bitmap.count(colour: Int, y: Float): Int {
            val box = (ring * .4f).toInt()
            var hits = 0
            for (py in (y.toInt() - box)..(y.toInt() + box)) for (px in (center.toInt() - box)..(center.toInt() + box)) {
                val p = getPixel(px, py)
                val distance = abs(Color.red(p) - Color.red(colour)) + abs(Color.green(p) - Color.green(colour)) +
                    abs(Color.blue(p) - Color.blue(colour))
                if (distance < 24) hits++
            }
            return hits
        }
        val plain = render(false)
        val targeted = render(true)
        EnemySync.reset()
        assertTrue(plain.count(EnemyPalette.color(1), center - ring) > 40)
        assertEquals(0, plain.count(EnemyPalette.color(2), center + ring))
        assertTrue(targeted.count(EnemyPalette.TARGET, center - ring) > plain.count(EnemyPalette.TARGET, center - ring) + 40)
    }

    @Test
    fun enemyNameOnlyKeepsSubtitlePathWhenThreatHasAHolder() {
        // With enemyNameOnly (default), a threat holder must not take the caption branch that
        // skips level+name. Rendering with a holder present should still differ from an empty
        // enemy frame in the badge/subtitle region, and both modes must draw without crashing.
        val view = RadialMenuOverlayView(ApplicationProvider.getApplicationContext())
        val size = (view.radiusPx * 3).toInt()
        val center = size / 2f
        view.layout(0, 0, size, size)
        val menu = RadialMenu().apply {
            isNearbyEnemies = true
            isThreatDisplay = true
            isEnemyNameOnly = true
            addSlot(RadialMenu.Slot().apply { enemyIndex = 1 })
        }
        EnemySync.update(
            EnemyFrame(true, true, listOf(
                EnemySlot(1, true, true, false, true, 1, 300,
                    threatCode = EnemyThreat.STATUS_0 + 3, attackedByMe = true,
                    holder = EnemyThreat.HOLDER_PLAYER),
            )),
            android.os.SystemClock.uptimeMillis(),
        )
        view.show(menu, center, center)
        val withThreat = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(withThreat))
        view.hide()
        menu.isEnemyNameOnly = false
        view.show(menu, center, center)
        val withCaption = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(withCaption))
        view.hide()
        EnemySync.reset()
        assertFalse(withThreat.sameAs(withCaption))
    }

    @Test
    fun dungeonSecretEnemyNameBitmapAndLevelStayStrictlyInsideGridCellBounds() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = RadialMenuOverlayView(context)
        val size = 420
        val center = size / 2f
        view.layout(0, 0, size, size)
        val grid = GridMenuLayout.create(2, 2f, size.toFloat(), size.toFloat())
        val menu = RadialMenu().apply {
            style = RadialMenu.Style.GRID
            isNearbyEnemies = true
            isThreatDisplay = true
            isEnemyNameOnly = true
            addSlot(RadialMenu.Slot().apply { enemyIndex = 1 })
            addSlot(RadialMenu.Slot().apply { enemyIndex = 2 })
        }

        // Opaque white glyph block representing a cropped secret dungeon name ("迪菲亚囚徒").
        val secretGlyph = Bitmap.createBitmap(84, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }

        fun assertCell2ContainedAndVisible(useSecretBitmap: Boolean) {
            val now = android.os.SystemClock.uptimeMillis()
            EnemySync.reset()
            EnemySync.update(
                EnemyFrame(true, false, listOf(
                    EnemySlot(1, false, false, false, false, 0, 300),
                    EnemySlot(
                        2,
                        true,
                        false,
                        false,
                        true,
                        1,
                        301,
                        level = 24,
                        unitName = if (useSecretBitmap) "" else "Defias Prisoner Guard",
                    ),
                )),
                now,
            )
            if (useSecretBitmap) {
                EnemySync.updateNameBitmaps(mapOf(2 to secretGlyph), now)
            }
            view.show(menu, center, center, grid)
            val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            view.hide()

            val cellLeft = center + grid.left(1)
            val cellTop = center + grid.top(1)
            val cellRight = cellLeft + grid.cellWidth
            val cellBottom = cellTop + grid.cellHeight

            // Zero pixels may spill below cellBottom (where dungeon names previously overflowed).
            val checkStartX = (cellLeft - 4f).toInt().coerceAtLeast(0)
            val checkEndX = (cellRight + 4f).toInt().coerceAtMost(size - 1)
            val belowStartY = (kotlin.math.ceil(cellBottom.toDouble()).toInt() + 2).coerceAtMost(size - 1)
            val belowEndY = (belowStartY + 30).coerceAtMost(size - 1)
            for (py in belowStartY..belowEndY) {
                for (px in checkStartX..checkEndX) {
                    assertEquals(
                        "Pixel leaked below grid cell at ($px,$py) secret=$useSecretBitmap",
                        0,
                        Color.alpha(image.getPixel(px, py)),
                    )
                }
            }

            // And the Line-2 name zone inside Cell 2 (above the bottom border, below Lv.24) must
            // visibly render the enemy-coloured name over the dark slate cell fill RGB(26, 32, 42).
            var nameLinePixels = 0
            val subStartY = (cellTop + grid.cellHeight * 0.77f).toInt()
            val subEndY = (cellBottom - 2.5f).toInt()
            for (py in subStartY..subEndY) {
                for (px in (cellLeft + 6f).toInt()..(cellRight - 6f).toInt()) {
                    val c = image.getPixel(px, py)
                    val deltaFromBg = abs(Color.red(c) - 26) + abs(Color.green(c) - 32) + abs(Color.blue(c) - 42)
                    if (Color.alpha(c) > 180 && deltaFromBg > 45 && Color.green(c) > Color.red(c)) {
                        nameLinePixels++
                    }
                }
            }
            assertTrue("Expected rendered name pixels inside bottom of cell (secret=$useSecretBitmap), got $nameLinePixels", nameLinePixels > 12)
        }

        try {
            assertCell2ContainedAndVisible(useSecretBitmap = true)
            assertCell2ContainedAndVisible(useSecretBitmap = false)
        } finally {
            EnemySync.reset()
        }
    }

    @Test
    fun bossEnemyRendersCrimsonGoldBossBadgeStrictlyInsideGridCell() {
        val baseCtx = ApplicationProvider.getApplicationContext<Context>()
        val hiDpiConfig = android.content.res.Configuration(baseCtx.resources.configuration).apply {
            densityDpi = 320
        }
        val context = baseCtx.createConfigurationContext(hiDpiConfig)
        val view = RadialMenuOverlayView(context)
        val size = 560
        val center = size / 2f
        view.layout(0, 0, size, size)

        val density = context.resources.displayMetrics.density
        val grid = GridMenuLayout.create(2, density, size.toFloat(), size.toFloat(), 100)
        val menu = RadialMenu().apply {
            style = RadialMenu.Style.GRID
            isThreatDisplay = false
            isEnemyNameOnly = true
            addSlot(RadialMenu.Slot().apply { enemyIndex = 1 })
            addSlot(RadialMenu.Slot().apply { enemyIndex = 2 })
        }

        val now = android.os.SystemClock.uptimeMillis()
        EnemySync.reset()
        try {
            // Slot 1: regular trash; Slot 2: dungeon Boss with space-separated name "巴基尔 斯瑞德".
            EnemySync.update(
                EnemyFrame(
                    true,
                    false,
                    listOf(
                        EnemySlot(1, true, false, false, true, 1, 300, level = 24, unitName = "迪菲亚囚徒", boss = false),
                        EnemySlot(2, true, false, false, true, 1, 301, level = 24, unitName = "巴基尔 斯瑞德", boss = true),
                    ),
                ),
                now,
            )
            view.show(menu, center, center, grid)
            val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            view.hide()

            val cellLeft = center + grid.left(1)
            val cellTop = center + grid.top(1)
            val cellRight = cellLeft + grid.cellWidth
            val cellBottom = cellTop + grid.cellHeight

            // Top-right corner of Boss cell 2 must contain crimson BOSS pill pixels (red-dominant),
            // whereas regular cell 1's top-right corner has dark slate background.
            var bossCrimsonPixels = 0
            val pillStartX = (cellLeft + grid.cellWidth * 0.58f).toInt()
            val pillEndX = (cellRight - 2f).toInt()
            val pillStartY = (cellTop + 4f).toInt()
            val pillEndY = (cellTop + grid.cellHeight * 0.36f).toInt()
            for (py in pillStartY..pillEndY) {
                for (px in pillStartX..pillEndX) {
                    val c = image.getPixel(px, py)
                    if (Color.alpha(c) > 180 && Color.red(c) > 150 && Color.red(c) > Color.blue(c) + 80) {
                        bossCrimsonPixels++
                    }
                }
            }
            assertTrue("Expected crimson BOSS pill pixels in Boss grid cell, got $bossCrimsonPixels", bossCrimsonPixels > 15)

            // Zero pixels may leak outside Boss cell bottom border.
            val belowY = (kotlin.math.ceil(cellBottom.toDouble()).toInt() + 2).coerceAtMost(size - 1)
            for (px in cellLeft.toInt()..cellRight.toInt()) {
                assertEquals(0, Color.alpha(image.getPixel(px, belowY)))
            }
        } finally {
            EnemySync.reset()
        }
    }
}
