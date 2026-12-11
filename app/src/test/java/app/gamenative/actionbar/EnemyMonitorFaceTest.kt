package app.gamenative.actionbar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.widget.InputControlsView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EnemyMonitorFaceTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Before
    fun setUp() {
        EnemySync.reset()
        PartySync.reset()
        EnemyMonitorFace.resetForTest()
    }

    @After
    fun tearDown() {
        EnemySync.reset()
        PartySync.reset()
        EnemyMonitorFace.resetForTest()
    }

    @Test
    fun capsAtEightAndPrioritizesBossNearestDistanceAndHigherLevel() {
        val enemies = listOf(
            // #1: far low-level normal trash -> should be dropped past top 8
            EnemySlot(1, true, false, false, false, 0, 0, level = 20, unitName = "远处杂兵A", distanceTier = EnemySlot.DIST_FAR),
            // #2: melee Lv.22 normal
            EnemySlot(2, true, false, false, true, 0, 0, level = 22, unitName = "近战杂兵", distanceTier = EnemySlot.DIST_MELEE),
            // #3: dungeon Boss (UnitIsBossMob) at long range -> Boss MUST still jump to top!
            EnemySlot(3, true, false, false, true, 1, 0, level = 24, unitName = "巴基尔 斯瑞德", boss = true, distanceTier = EnemySlot.DIST_LONG),
            // #4: melee Lv.25 elite -> beats melee Lv.24 & Lv.22
            EnemySlot(4, true, true, false, true, 1, 0, level = 25, unitName = "近战高阶精英", distanceTier = EnemySlot.DIST_MELEE),
            // #5: short-range Lv.26 rare elite
            EnemySlot(5, true, false, false, true, 3, 0, level = 26, unitName = "布鲁戈 艾尔克纳寇", distanceTier = EnemySlot.DIST_SHORT),
            // #6: melee Lv.24 elite
            EnemySlot(6, true, false, false, true, 1, 0, level = 24, unitName = "迪菲亚 巫师", distanceTier = EnemySlot.DIST_MELEE),
            // #7: skull-level world Boss even at far range -> Boss #2 (after closer Boss #3)
            EnemySlot(7, true, false, false, false, 4, 0, level = EnemySlot.SKULL_LEVEL, unitName = "卡姆 深怒", distanceTier = EnemySlot.DIST_FAR),
            // #8: mid-range Lv.24 elite
            EnemySlot(8, true, false, false, false, 1, 0, level = 24, unitName = "中距精英", distanceTier = EnemySlot.DIST_MID),
            // #9: mid-range Lv.23 normal
            EnemySlot(9, true, false, false, false, 0, 0, level = 23, unitName = "中距普通", distanceTier = EnemySlot.DIST_MID),
            // #10: long-range Lv.24 normal -> 9th after top 8, dropped!
            EnemySlot(10, true, false, false, false, 0, 0, level = 24, unitName = "远距普通", distanceTier = EnemySlot.DIST_LONG),
            // #11: far-range Lv.25 normal -> 10th, dropped!
            EnemySlot(11, true, false, false, false, 0, 0, level = 25, unitName = "极远普通", distanceTier = EnemySlot.DIST_FAR),
            // #12: non-existent slot -> ignored
            EnemySlot(12, false, false, false, false, 0, 0),
        )

        // Even if caller passes maxCount = 12, EnemyMonitorFace enforces hard cap MAX_DISPLAY_COUNT = 8.
        val top8 = EnemyMonitorFace.selectEnemies(enemies, maxCount = 12, editMode = false)
        assertEquals(8, top8.size)
        assertEquals(
            listOf(
                3, // Boss @ DIST_LONG ("巴基尔 斯瑞德")
                7, // Skull Boss @ DIST_FAR ("卡姆 深怒")
                4, // Melee Lv.25 elite
                6, // Melee Lv.24 elite ("迪菲亚 巫师")
                2, // Melee Lv.22 normal
                5, // Short-range Lv.26 rare elite ("布鲁戈 艾尔克纳寇")
                8, // Mid-range Lv.24 elite
                9, // Mid-range Lv.23 normal
            ),
            top8.map { it.index },
        )

        val top4 = EnemyMonitorFace.selectEnemies(enemies, maxCount = 4, editMode = false)
        assertEquals(listOf(3, 7, 4, 6), top4.map { it.index })
    }

    @Test
    fun hitTestingAndTouchSelectionTargetPrioritizedCellAndIgnoreEmptySlots() {
        val now = android.os.SystemClock.uptimeMillis()
        val enemies = listOf(
            EnemySlot(1, true, false, false, false, 0, 0, level = 21, unitName = "远距囚徒", distanceTier = EnemySlot.DIST_LONG),
            EnemySlot(5, true, true, false, true, 1, 0, level = 24, unitName = "巴基尔 斯瑞德", boss = true, distanceTier = EnemySlot.DIST_SHORT),
            EnemySlot(9, true, false, false, true, 1, 0, level = 24, unitName = "迪菲亚 巫师", distanceTier = EnemySlot.DIST_MELEE),
        )
        EnemySync.update(EnemyFrame(true, true, enemies), now)

        // Priority order in 2x4 (maxCount = 8) grid: [5 (Boss), 9 (Melee Lv.24), 1 (Long Lv.21)]
        // Grid cells in Rect(0, 0, 200, 400): 2 cols (100px wide) x 4 rows (100px tall).
        val bounds = Rect(0, 0, 200, 400)
        assertEquals(5, EnemyMonitorFace.hitEnemyIndex(bounds, 50f, 50f, EnemyMonitorFace.LAYOUT_GRID_2X4, 8))
        assertEquals(9, EnemyMonitorFace.hitEnemyIndex(bounds, 150f, 50f, EnemyMonitorFace.LAYOUT_GRID_2X4, 8))
        assertEquals(1, EnemyMonitorFace.hitEnemyIndex(bounds, 50f, 150f, EnemyMonitorFace.LAYOUT_GRID_2X4, 8))
        // Empty slots (row 1 col 1, row 2..3) return 0 so touches pass through.
        assertEquals(0, EnemyMonitorFace.hitEnemyIndex(bounds, 150f, 150f, EnemyMonitorFace.LAYOUT_GRID_2X4, 8))
        assertEquals(0, EnemyMonitorFace.hitEnemyIndex(bounds, 50f, 350f, EnemyMonitorFace.LAYOUT_GRID_2X4, 8))

        val view = mock<InputControlsView>()
        whenever(view.snappingSize).thenReturn(10)
        val element = ControlElement(view).apply {
            setType(ControlElement.Type.ENEMY_MONITOR)
            enemyMonitorLayout = EnemyMonitorFace.LAYOUT_GRID_2X4
            enemyMonitorMaxCount = 8
            setX(100)
            setY(200)
        }
        val box = element.boundingBox
        var selectedEnemy = 0
        EnemyMonitorFace.selectHandler = EnemyMonitorFace.SelectHandler { selectedEnemy = it }

        // Touching occupied top-left cell (Boss #5) -> slides to top-right cell (#9) -> releases -> selects #9.
        val cell0X = box.left + box.width() * 0.25f
        val cell0Y = box.top + box.height() * 0.12f
        val cell1X = box.left + box.width() * 0.75f
        assertTrue(element.handleTouchDown(0, cell0X, cell0Y))
        assertTrue(element.handleTouchMove(0, cell1X, cell0Y))
        assertTrue(element.handleTouchUp(0))
        assertEquals(9, selectedEnemy)

        // Touching empty bottom-right slot (row 3 col 1) returns false without consuming touch.
        selectedEnemy = 0
        val emptyX = box.left + box.width() * 0.75f
        val emptyY = box.top + box.height() * 0.88f
        assertFalse(element.handleTouchDown(1, emptyX, emptyY))
        assertEquals(0, selectedEnemy)
    }

    @Test
    fun enemyMonitorElementSurvivesSaveLoadCopyClampsMaxEightAndDrawsAllLayouts() {
        val mockCtx = mock<Context>()
        whenever(mockCtx.filesDir).thenReturn(temp.root)
        val view = mock<InputControlsView>()
        whenever(view.maxWidth).thenReturn(800)
        whenever(view.maxHeight).thenReturn(400)
        whenever(view.snappingSize).thenReturn(10)

        val profile = ControlsProfile(mockCtx, 43).apply { name = "EnemyMonitor" }
        val element = ControlElement(view).apply {
            setType(ControlElement.Type.ENEMY_MONITOR)
            enemyMonitorLayout = EnemyMonitorFace.LAYOUT_GRID_4X2
            enemyMonitorMaxCount = 99 // must clamp to 8
        }
        assertEquals(8, element.enemyMonitorMaxCount)
        element.enemyMonitorMaxCount = 6
        profile.addElement(element)
        profile.save()

        val loadedProfile = ControlsProfile(mockCtx, 43).apply { loadElements(view) }
        val loaded = loadedProfile.elements.single()
        assertEquals(ControlElement.Type.ENEMY_MONITOR, loaded.type)
        assertEquals(EnemyMonitorFace.LAYOUT_GRID_4X2, loaded.enemyMonitorLayout)
        assertEquals(6, loaded.enemyMonitorMaxCount)

        val copied = loaded.copyForView(view)
        assertEquals(ControlElement.Type.ENEMY_MONITOR, copied.type)
        assertEquals(EnemyMonitorFace.LAYOUT_GRID_4X2, copied.enemyMonitorLayout)
        assertEquals(6, copied.enemyMonitorMaxCount)
        assertTrue(loaded.boundingBox.width() > 0 && loaded.boundingBox.height() > 0)

        // Smoke-render live (plain + dungeon secret bitmap + space-separated names), idle, and edit-mode preview.
        val appCtx = ApplicationProvider.getApplicationContext<Context>()
        val hostView = View(appCtx)
        val bmp = Bitmap.createBitmap(360, 320, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        // Idle (0 enemies)
        EnemyMonitorFace.draw(hostView, canvas, Rect(0, 0, 220, 180), EnemyMonitorFace.LAYOUT_GRID_2X4, 8, 0, 255, false, false)

        // Live with Boss + space-separated name + secret dungeon bitmap
        val now = android.os.SystemClock.uptimeMillis()
        val secretBmp = Bitmap.createBitmap(96, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        EnemySync.update(
            EnemyFrame(
                true,
                true,
                listOf(
                    EnemySlot(1, true, true, false, true, 4, 0, threatCode = EnemyThreat.STATUS_3, attackedByMe = true, level = 24, unitName = "巴基尔 斯瑞德", boss = true, distanceTier = EnemySlot.DIST_MELEE),
                    EnemySlot(2, true, false, false, true, 1, 0, threatCode = EnemyThreat.STATUS_1, level = 24, unitName = "", distanceTier = EnemySlot.DIST_SHORT),
                ),
            ),
            now,
        )
        EnemySync.updateNameBitmaps(mapOf(2 to secretBmp), now)
        EnemyMonitorFace.draw(hostView, canvas, Rect(0, 0, 240, 200), EnemyMonitorFace.LAYOUT_GRID_2X4, 8, 1, 255, false, false)
        EnemyMonitorFace.draw(hostView, canvas, Rect(0, 0, 320, 130), EnemyMonitorFace.LAYOUT_GRID_4X2, 8, 0, 255, false, false)
        EnemyMonitorFace.draw(hostView, canvas, Rect(0, 0, 150, 300), EnemyMonitorFace.LAYOUT_VERTICAL_1X8, 6, 0, 255, true, true)
    }
}
