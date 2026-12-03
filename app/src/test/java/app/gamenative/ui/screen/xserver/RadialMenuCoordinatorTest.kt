package app.gamenative.ui.screen.xserver

import android.content.Context
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.RadialMenu
import com.winlator.widget.InputControlsView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RadialMenuCoordinatorTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val host = FrameLayout(context).apply { layout(0, 0, 1400, 1000) }
    private val controls = mock<InputControlsView>()
    private val profile = ControlsProfile(context, 1199).apply {
        setRadialMenus(listOf(
            RadialMenu().apply { addSlot(RadialMenu.Slot("Default", Binding.KEY_1)) },
            RadialMenu().apply {
                id = "mounts"
                style = RadialMenu.Style.DIRECTIONAL
                addSlot(RadialMenu.Slot("Mount", Binding.KEY_7))
            },
            RadialMenu().apply {
                id = "grid"
                style = RadialMenu.Style.GRID
                addSlot(RadialMenu.Slot("One", Binding.KEY_2))
                addSlot(RadialMenu.Slot())
                addSlot(RadialMenu.Slot("Three", Binding.KEY_3))
            },
            RadialMenu().apply {
                id = "near"
                style = RadialMenu.Style.GRID
                isNearbyEnemies = true
                // Configured cells are ignored while the menu follows nearby units.
                addSlot(RadialMenu.Slot("Ignored", Binding.KEY_9))
            },
            RadialMenu().apply {
                id = "enemies"
                style = RadialMenu.Style.DIRECTIONAL
                addSlot(RadialMenu.Slot().apply { enemyIndex = 2 })
            },
        ))
    }
    private val menu = RadialMenuCoordinator(
        context, host, host, mock(), mock(), { "Test" }, { _, _ -> }, {}, {},
    ).also {
        whenever(controls.profile).thenReturn(profile)
        it.bindInputControlsView(controls)
    }

    @Test
    fun onlyTheOwningFingerCanCommitTheChosenMenu() {
        assertFalse(menu.onRadialMenuTouchStart(3, 500f, 450f, "removed"))
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "mounts"))
        assertFalse(menu.onRadialMenuTouchStart(4, 100f, 100f, RadialMenu.DEFAULT_ID))
        menu.onRadialMenuTouchMove(3, 500f, 60f)
        menu.onRadialMenuTouchEnd(4, true)
        menu.onRadialMenuButtonStateChanged(false)
        verify(controls, never()).handleInputEvent(Binding.KEY_7, true, 0f)
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls).handleInputEvent(Binding.KEY_7, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_1, true, 0f)
        menu.onRadialMenuInputCancelled()
        verify(controls).handleInputEvent(Binding.KEY_7, false, 0f)
    }

    @Test
    fun enemySlotTargetsOnlyALiveFreshNameplate() {
        fun enemies(exists: Boolean) = app.gamenative.actionbar.EnemyFrame(true, false, listOf(
            app.gamenative.actionbar.EnemySlot(1, false, false, false, false, 0, 0),
            // Token 303 is Ctrl+Shift+K in the shared key table.
            app.gamenative.actionbar.EnemySlot(2, exists, false, false, true, 1, 303),
        ))
        fun flick() {
            assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "enemies"))
            menu.onRadialMenuTouchMove(3, 500f, 60f)
            menu.onRadialMenuTouchEnd(3, true)
            menu.onRadialMenuInputCancelled()
        }
        val clock = { android.os.SystemClock.uptimeMillis() }
        app.gamenative.actionbar.EnemySync.update(enemies(false), clock())
        flick()
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        app.gamenative.actionbar.EnemySync.update(enemies(true), clock())
        flick()
        verify(controls).handleInputEvent(Binding.KEY_CTRL_L, true, 0f)
        verify(controls).handleInputEvent(Binding.KEY_SHIFT_L, true, 0f)
        verify(controls).handleInputEvent(Binding.KEY_K, true, 0f)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            .idleFor(app.gamenative.actionbar.EnemySync.STALE_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        flick()
        verify(controls, org.mockito.kotlin.times(1)).handleInputEvent(Binding.KEY_K, true, 0f)
        app.gamenative.actionbar.EnemySync.reset()
    }

    @Test
    fun nearbyEnemiesGridHasOneCellPerLiveUnitAndTargetsTheChosenOne() {
        val sync = app.gamenative.actionbar.EnemySync
        fun slot(index: Int, exists: Boolean, key: Int) =
            app.gamenative.actionbar.EnemySlot(index, exists, false, false, true, 0, if (exists) key else 0)
        fun pick(x: Float) {
            assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "near"))
            menu.onRadialMenuTouchMove(3, x, 416f)
            menu.onRadialMenuTouchEnd(3, true)
            menu.onRadialMenuInputCancelled()
        }
        // Nobody around: the menu still opens with an inert cell and sends nothing.
        sync.reset()
        pick(500f)
        verify(controls, never()).handleInputEvent(Binding.KEY_9, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        // #2 (Ctrl+Shift+K, token 303) and #5 (plain A, token 1) are visible: two cells, in number order.
        sync.update(app.gamenative.actionbar.EnemyFrame(true, false, (1..12).map {
            slot(it, it == 2 || it == 5, if (it == 2) 303 else 1)
        }), android.os.SystemClock.uptimeMillis())
        assertEquals(listOf(2, 5), radialSelectionSlots(profile.getRadialMenu("near")!!, sync.nearby()).map { it.enemyIndex })
        pick(540f)
        verify(controls).handleInputEvent(Binding.KEY_A, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        pick(460f)
        verify(controls).handleInputEvent(Binding.KEY_K, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_9, true, 0f)
        sync.reset()
    }

    @Test
    fun nearbySlotsFallBackToAnInertCellAndLeaveFixedMenusAlone() {
        val near = RadialMenu().apply { isNearbyEnemies = true; addSlot(RadialMenu.Slot("x", Binding.KEY_1)) }
        val empty = radialSelectionSlots(near, emptyList())
        assertEquals(1, empty.size)
        assertFalse(empty.single().isEnabled)
        assertEquals(NO_NEARBY_ENEMIES, empty.single().displayLabel)
        val fixed = profile.getRadialMenu("grid")!!
        assertEquals(fixed.selectionSlots, radialSelectionSlots(fixed, listOf(
            app.gamenative.actionbar.EnemySlot(1, true, false, false, false, 0, 1))))
    }

    @Test
    fun stationaryEdgeTapAndFocusLossBothCancel() {
        assertTrue(menu.onRadialMenuTouchStart(3, 1f, 1f, RadialMenu.DEFAULT_ID))
        menu.onRadialMenuTouchMove(3, 1f, 1f)
        menu.onRadialMenuTouchEnd(3, true)
        menu.onRadialMenuButtonStateChanged(true)
        assertEquals(View.VISIBLE, host.getChildAt(0).visibility)
        menu.onRadialMenuVectorChanged(1f, 0f)
        menu.onRadialMenuInputCancelled()
        menu.onRadialMenuButtonStateChanged(false)
        assertEquals(View.GONE, host.getChildAt(0).visibility)
        verify(controls, never()).handleInputEvent(Binding.KEY_1, true, 0f)
    }

    @Test
    fun rightEdgeWheelSelectsTheSlotUnderTheOpenerAfterDragging() {
        profile.defaultRadialMenu.apply {
            addSlot(RadialMenu.Slot("Right", Binding.KEY_2))
            addSlot(RadialMenu.Slot("Bottom", Binding.KEY_3))
            addSlot(RadialMenu.Slot("Left", Binding.KEY_4))
        }
        val density = context.resources.displayMetrics.density
        val downX = host.width - 54f * density // The right icon of the clamped wheel.
        val y = host.height / 2f
        val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        val overlay = host.getChildAt(0) as RadialMenuOverlayView
        fun open() = assertTrue(menu.onRadialMenuTouchStart(3, downX, y, RadialMenu.DEFAULT_ID))
        fun move(x: Float) = menu.onRadialMenuTouchMove(3, x, y)

        open()
        move(downX - slop * 1.5f)
        assertEquals(1, overlay.selectedIndex())
        move(downX)
        assertEquals(1, overlay.selectedIndex())
        verify(controls, never()).handleInputEvent(Binding.KEY_2, true, 0f)
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls).handleInputEvent(Binding.KEY_2, true, 0f)

        open()
        move(downX + slop / 2f)
        assertEquals(-1, overlay.selectedIndex())
        menu.onRadialMenuTouchEnd(3, true)

        open()
        move(downX - slop * 1.5f)
        move(host.width - 8f * density - overlay.radiusPx)
        assertEquals(-1, overlay.selectedIndex())
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls).handleInputEvent(Binding.KEY_2, true, 0f)
    }

    @Test
    fun gridOpensImmediatelyAndOnlyReleaseInsideAnEnabledCellCommits() {
        val density = context.resources.displayMetrics.density
        val grid = GridMenuLayout.create(3, density, 1400f, 1000f)
        val (cx, cy) = grid.centerNear(500f, 450f, 1400f, 1000f, 8f * density, true)
        fun start() {
            assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "grid"))
            assertEquals(View.VISIBLE, host.getChildAt(0).visibility)
        }
        fun moveTo(i: Int) {
            menu.onRadialMenuTouchMove(3, cx + grid.left(i) + grid.cellWidth / 2f,
                cy + grid.top(i) + grid.cellHeight / 2f)
        }
        start()
        menu.onRadialMenuTouchEnd(3, true)
        start()
        moveTo(0)
        menu.onRadialMenuTouchMove(3, 0f, 0f)
        menu.onRadialMenuTouchEnd(3, true)
        start()
        moveTo(1)
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls, never()).handleInputEvent(Binding.KEY_2, true, 0f)
        start()
        moveTo(0)
        verify(controls, never()).handleInputEvent(Binding.KEY_2, true, 0f)
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls).handleInputEvent(Binding.KEY_2, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_3, true, 0f)
        menu.onRadialMenuInputCancelled()
    }

    @Test
    fun wheelDoesNotCommitWhenReleasedOutsideTheVisibleRing() {
        val density = context.resources.displayMetrics.density
        assertTrue(menu.onRadialMenuTouchStart(3, 700f, 500f, RadialMenu.DEFAULT_ID))
        assertEquals(View.VISIBLE, host.getChildAt(0).visibility)
        menu.onRadialMenuTouchMove(3, 700f, 500f - 80f * density)
        menu.onRadialMenuTouchMove(3, 700f, 500f - 150f * density)
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls, never()).handleInputEvent(Binding.KEY_1, true, 0f)
        assertTrue(menu.onRadialMenuTouchStart(3, 700f, 500f, RadialMenu.DEFAULT_ID))
        menu.onRadialMenuTouchMove(3, 700f, 500f - 80f * density)
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls).handleInputEvent(Binding.KEY_1, true, 0f)
        menu.onRadialMenuInputCancelled()
    }
    @Test
    fun dwellFollowsTheHighlightedItemAndOnlyLiftCommits() {
        val density = context.resources.displayMetrics.density
        val gridMenu = requireNotNull(profile.getRadialMenu("grid"))
        val first = gridMenu.slots[0].apply { actionBarSlot = 1 }
        val last = gridMenu.slots[2]
        val grid = GridMenuLayout.create(3, density, 1400f, 1000f)
        val (cx, cy) = grid.centerNear(500f, 450f, 1400f, 1000f, 8f * density, true)
        fun move(i: Int) = menu.onRadialMenuTouchMove(3, cx + grid.left(i) + grid.cellWidth / 2f,
            cy + grid.top(i) + grid.cellHeight / 2f)
        fun waitMs(ms: Long) = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            .idleFor(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        val hold = android.view.ViewConfiguration.getLongPressTimeout().toLong()
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "grid"))
        move(0)
        waitMs(hold - 1)
        verify(controls, never()).showMenuPreview(first)
        move(0)
        waitMs(1)
        verify(controls).showMenuPreview(first)
        move(2)
        verify(controls).hideActionPreview(first)
        waitMs(hold)
        verify(controls).showMenuPreview(last)
        verify(controls, never()).handleInputEvent(Binding.KEY_3, true, 0f)
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls).hideActionPreview(last)
        verify(controls).handleInputEvent(Binding.KEY_3, true, 0f)
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "grid"))
        move(0)
        menu.onRadialMenuInputCancelled()
        waitMs(hold)
        verify(controls, org.mockito.kotlin.times(1)).showMenuPreview(first)
    }
}
