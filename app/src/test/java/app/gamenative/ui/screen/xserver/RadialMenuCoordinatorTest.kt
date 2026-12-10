package app.gamenative.ui.screen.xserver

import android.content.Context
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.ControlLayer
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
            RadialMenu().apply { // Ten cells on a wheel: becomes a grid.
                id = "bigwheel"
                for (key in listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J"))
                    addSlot(RadialMenu.Slot(key, Binding.valueOf("KEY_$key")))
            },
            RadialMenu().apply { // Twelve wheel cells: becomes a grid.
                id = "bigdir"
                for (key in listOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L"))
                    addSlot(RadialMenu.Slot(key, Binding.valueOf("KEY_$key")))
            },
            RadialMenu().apply { // Eight cells stay a wheel.
                id = "wheel8"
                for (key in listOf("A", "B", "C", "D", "E", "F", "G", "H"))
                    addSlot(RadialMenu.Slot(key, Binding.valueOf("KEY_$key")))
            },
            RadialMenu().apply {
                id = "enemies"
                addSlot(RadialMenu.Slot().apply { enemyIndex = 2 })
            },
            RadialMenu().apply {
                id = "targetplate"
                addSlot(RadialMenu.Slot("", Binding.CLICK_TARGET_NAMEPLATE_RIGHT))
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
        assertFalse(menu.onRadialMenuTouchStart(3, 500f, 450f, "removed", 450f))
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "mounts", 450f))
        assertFalse(menu.onRadialMenuTouchStart(4, 100f, 100f, RadialMenu.DEFAULT_ID, 100f))
        menu.onRadialMenuTouchMove(3, 500f, upOnWheel())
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
    fun steppingOntoASectorTicksOnceAndLeavingItStaysSilent() {
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "mounts", 450f))
        verify(controls, never()).performSelectionHaptic()    // opening is the control's press haptic
        menu.onRadialMenuTouchMove(3, 500f, 60f)
        verify(controls, org.mockito.kotlin.times(1)).performSelectionHaptic()
        menu.onRadialMenuTouchMove(3, 502f, 58f)              // same sector: no repeat
        verify(controls, org.mockito.kotlin.times(1)).performSelectionHaptic()
        menu.onRadialMenuTouchMove(3, 500f, 450f)             // back to the dead zone: nothing selected
        verify(controls, org.mockito.kotlin.times(1)).performSelectionHaptic()
        menu.onRadialMenuTouchMove(3, 500f, 60f)              // landing on it again ticks again
        verify(controls, org.mockito.kotlin.times(2)).performSelectionHaptic()
        menu.onRadialMenuTouchEnd(3, false)
        verify(controls, org.mockito.kotlin.times(2)).performSelectionHaptic() // closing never ticks
    }

    // Token 303 is Ctrl+Shift+K in the shared key table: the player's "target nearest enemy" key here.
    private fun frameWith(target: Int, alive: Set<Int>, cycleKey: Int = 303) = app.gamenative.actionbar.EnemyFrame(true, target != 0,
        (1..12).map { app.gamenative.actionbar.EnemySlot(it, it in alive, it == target, false, true, 0, 0) }, cycleKey)
    private val clock = { android.os.SystemClock.uptimeMillis() }
    private fun idle(ms: Long) = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        .idleFor(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
    private fun publish(target: Int, alive: Set<Int>, cycleKey: Int = 303) =
        app.gamenative.actionbar.EnemySync.update(frameWith(target, alive, cycleKey), clock())
    private val density = context.resources.displayMetrics.density
    /** A point inside the upward wheel sector, not beyond the visible ring. */
    private fun upOnWheel(x: Float = 500f, y: Float = 450f) = y - 80f * density

    private fun flick(menuId: String, x: Float = 500f, y: Float = upOnWheel()) {
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, menuId, 450f))
        menu.onRadialMenuTouchMove(3, x, y)
        menu.onRadialMenuTouchEnd(3, true)
    }

    @Test
    fun enemySlotCyclesTargetNearestEnemyUntilItsNumberIsTargeted() {
        app.gamenative.actionbar.EnemyTargeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.TAB)
        val sync = app.gamenative.actionbar.EnemySync
        sync.reset()
        publish(0, setOf(1, 2))
        flick("enemies")           // fixed slot bound to enemy #2
        // Release presses the player's cycle key (never a key of a nameplate of its own).
        verify(controls).handleInputEvent(Binding.KEY_CTRL_L, true, 0f)
        verify(controls).handleInputEvent(Binding.KEY_SHIFT_L, true, 0f)
        verify(controls, org.mockito.kotlin.times(1)).handleInputEvent(Binding.KEY_K, true, 0f)
        // Every presented frame is decoded while the seek runs, and only until it ends.
        assertTrue(sync.seeking && sync.fast)
        idle(100); publish(1, setOf(1, 2)); idle(100)   // landed on #1: press again
        verify(controls, org.mockito.kotlin.times(2)).handleInputEvent(Binding.KEY_K, true, 0f)
        publish(2, setOf(1, 2)); idle(400)   // #2 is the target: stop
        verify(controls, org.mockito.kotlin.times(2)).handleInputEvent(Binding.KEY_K, true, 0f)
        assertFalse(sync.seeking)
        sync.reset()
    }

    @Test
    fun enemySlotDoesNothingForAMissingStaleOrAlreadyTargetedEnemy() {
        app.gamenative.actionbar.EnemyTargeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.TAB)
        val sync = app.gamenative.actionbar.EnemySync
        sync.reset()
        publish(0, setOf(1))                   // #2 is not around
        flick("enemies"); idle(500)
        publish(2, setOf(1, 2))                // #2 already is the target
        flick("enemies"); idle(500)
        publish(0, setOf(1, 2), cycleKey = 0)  // addon without a cycle key
        flick("enemies"); idle(500)
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        publish(0, setOf(1, 2))
        idle(sync.STALE_MS + 50)               // frame went stale: no blind press
        flick("enemies"); idle(100)
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        sync.reset()
    }

    @Test
    fun nearbyEnemiesGridHasOneCellPerLiveUnitAndSeeksTheChosenOne() {
        app.gamenative.actionbar.EnemyTargeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.TAB)
        val sync = app.gamenative.actionbar.EnemySync
        sync.reset()
        // Nobody around: the menu still opens with an inert cell and sends nothing.
        flick("near", 500f, 416f); idle(300)
        verify(controls, never()).handleInputEvent(Binding.KEY_9, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        // #2 and #5 are visible: two cells, in number order. Choosing the right-hand cell seeks #5.
        publish(0, setOf(2, 5))
        assertEquals(listOf(2, 5), radialSelectionSlots(profile.getRadialMenu("near")!!, sync.nearby()).map { it.enemyIndex })
        flick("near", 540f, 416f)
        verify(controls, org.mockito.kotlin.times(1)).handleInputEvent(Binding.KEY_K, true, 0f)
        idle(100); publish(2, setOf(2, 5)); idle(100)
        verify(controls, org.mockito.kotlin.times(2)).handleInputEvent(Binding.KEY_K, true, 0f)
        publish(5, setOf(2, 5)); idle(400)
        verify(controls, org.mockito.kotlin.times(2)).handleInputEvent(Binding.KEY_K, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_9, true, 0f)
        sync.reset()
    }

    @Test
    fun openingAnotherMenuCancelsAPendingEnemySeek() {
        app.gamenative.actionbar.EnemyTargeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.TAB)
        val sync = app.gamenative.actionbar.EnemySync
        sync.reset()
        publish(0, setOf(1, 2))
        flick("enemies")
        verify(controls, org.mockito.kotlin.times(1)).handleInputEvent(Binding.KEY_K, true, 0f)
        assertTrue(menu.onRadialMenuTouchStart(4, 500f, 450f, "mounts", 450f))
        publish(1, setOf(1, 2)); idle(600)
        verify(controls, org.mockito.kotlin.times(1)).handleInputEvent(Binding.KEY_K, true, 0f)
        menu.onRadialMenuInputCancelled()
        sync.reset()
    }

    private class RecordingPointer : app.gamenative.actionbar.VirtualPointer {
        val log = mutableListOf<String>()
        var at = app.gamenative.actionbar.ActionBarSync.ScreenPoint(700, 500)
        override val usable = true
        override fun position() = at
        override fun moveTo(x: Int, y: Int) { at = app.gamenative.actionbar.ActionBarSync.ScreenPoint(x, y); log += "move $x,$y" }
        override fun press(button: app.gamenative.actionbar.NameplateClickButton) {
            log += if (button == app.gamenative.actionbar.NameplateClickButton.LEFT) "press" else "press right"
        }
        override fun release(button: app.gamenative.actionbar.NameplateClickButton) {
            log += if (button == app.gamenative.actionbar.NameplateClickButton.LEFT) "release" else "release right"
        }
    }
    /** Answers every marker scan the click job asks for while the main looper runs for [ms]. */
    private fun answerScans(ms: Long, markers: Map<Int, app.gamenative.actionbar.ActionBarSync.ScreenPoint>) {
        var left = ms
        while (left > 0) { sync.takeMarkerScan()?.onMarkers(markers); idle(minOf(8L, left)); left -= 8 }
    }
    private val targeting = app.gamenative.actionbar.EnemyTargeting
    private val sync get() = app.gamenative.actionbar.ActionBarSync

    @org.junit.After
    fun resetTargetingMode() {
        targeting.setMode(context, targeting.DEFAULT)
        targeting.setClickButton(context, targeting.DEFAULT_BUTTON)
        sync.cancelMarkerScan()
    }

    @Test
    fun clickModeClicksTheHealthBarMarkerAndStopsOnceTargeted() {
        val enemies = app.gamenative.actionbar.EnemySync
        enemies.reset()
        val pointer = RecordingPointer().also { menu.enemyPointer = it }
        targeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.CLICK)
        publish(0, setOf(1, 2))
        flick("enemies")
        // Release only asks for one scan of the next frame; nothing is pressed yet.
        val scan = requireNotNull(sync.takeMarkerScan())
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        scan.onMarkers(mapOf(2 to app.gamenative.actionbar.ActionBarSync.ScreenPoint(321, 123)))
        idle(20)
        // One more frame is read before the cursor moves, for the plate's motion.
        assertTrue(pointer.log.isEmpty())
        requireNotNull(sync.takeMarkerScan()).onMarkers(mapOf(2 to app.gamenative.actionbar.ActionBarSync.ScreenPoint(321, 123)))
        idle(20)
        assertEquals(listOf("move 321,123"), pointer.log)
        // After settling it is pressed at once: no further read, no re-aim.
        idle(app.gamenative.actionbar.EnemyClickTargeter.SETTLE_MS + 20)
        assertEquals(null, sync.takeMarkerScan())
        assertEquals(listOf("move 321,123", "press"), pointer.log)
        // Confirmed right after the release; the cursor still stays on the bar for the button-up.
        answerScans(app.gamenative.actionbar.EnemyClickTargeter.HOLD_MS + 10, emptyMap())
        assertEquals(listOf("move 321,123", "press", "release"), pointer.log)
        publish(2, setOf(1, 2)); idle(400)
        assertEquals(listOf("move 321,123", "press", "release", "move 700,500"), pointer.log)
        assertEquals(app.gamenative.actionbar.EnemyClickTargeter.Outcome.CLICKED, menu.enemyClicker.outcome)
        assertEquals(1, menu.enemyClicker.attempts)
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        enemies.reset()
    }

    @Test
    fun clickModeNeverPressesTabWhenTheMarkerIsHiddenOrTheClickMisses() {
        val enemies = app.gamenative.actionbar.EnemySync
        enemies.reset()
        val pointer = RecordingPointer().also { menu.enemyPointer = it }
        targeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.CLICK)
        publish(0, setOf(1, 2))
        flick("enemies")
        requireNotNull(sync.takeMarkerScan()).onMarkers(emptyMap())   // #2's bar is behind a tree trunk
        idle(1500)
        assertTrue(pointer.log.isEmpty())
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_CTRL_L, true, 0f)
        // A click that lands but does not select #2 is not followed by Tab either, even over seconds
        // while other frames keep arriving (turning the camera must never reach another mob).
        publish(0, setOf(1, 2)); idle(500)
        flick("enemies")
        requireNotNull(sync.takeMarkerScan()).onMarkers(mapOf(2 to app.gamenative.actionbar.ActionBarSync.ScreenPoint(50, 40)))
        for (i in 0 until 200) {
            publish(if (i > 100) 1 else 0, setOf(1, 2))
            sync.takeMarkerScan()?.onMarkers(mapOf(2 to app.gamenative.actionbar.ActionBarSync.ScreenPoint(50, 40)))
            idle(20)
        }
        // One fresh second attempt, still only clicks; the cursor is still on the bar, so no second hop.
        assertEquals(listOf("move 50,40", "press", "release", "press", "release", "move 700,500"), pointer.log)
        assertEquals(app.gamenative.actionbar.EnemyClickTargeter.Outcome.MISSED, menu.enemyClicker.outcome)
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        // No frame ever arrives: the scan times out and the job ends with no key.
        flick("enemies")
        idle(1500)
        assertEquals(app.gamenative.actionbar.EnemyClickTargeter.Outcome.MISSED, menu.enemyClicker.outcome)
        assertEquals(null, sync.takeMarkerScan())
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        enemies.reset()
    }

    @Test
    fun clickModeStopsWhenThePointerCannotBeWarped() {
        val enemies = app.gamenative.actionbar.EnemySync
        enemies.reset()
        menu.enemyPointer = object : app.gamenative.actionbar.VirtualPointer {
            override val usable = false   // relative mouse input, or a button held for camera drag
            override fun position() = app.gamenative.actionbar.ActionBarSync.ScreenPoint(0, 0)
            override fun moveTo(x: Int, y: Int) = throw AssertionError("must not move")
            override fun press(button: app.gamenative.actionbar.NameplateClickButton) = throw AssertionError("must not press")
            override fun release(button: app.gamenative.actionbar.NameplateClickButton) = throw AssertionError("must not release")
        }
        publish(0, setOf(1, 2))
        flick("enemies")
        idle(1000)
        assertEquals(null, sync.takeMarkerScan())
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        enemies.reset()
    }

    @Test
    fun tabModeNeverScansOrClicksAndTheSwitchAppliesImmediately() {
        val enemies = app.gamenative.actionbar.EnemySync
        enemies.reset()
        val pointer = RecordingPointer().also { menu.enemyPointer = it }
        targeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.TAB)
        publish(0, setOf(1, 2))
        flick("enemies")
        assertEquals(null, sync.takeMarkerScan())
        verify(controls, org.mockito.kotlin.times(1)).handleInputEvent(Binding.KEY_K, true, 0f)
        publish(2, setOf(1, 2)); idle(500)
        assertTrue(pointer.log.isEmpty())
        // Switching back to click mode takes effect on the very next release.
        targeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.CLICK)
        publish(0, setOf(1, 2))
        flick("enemies")
        assertTrue(sync.takeMarkerScan() != null)
        assertTrue(pointer.log.isEmpty())
        menu.onRadialMenuInputCancelled()
        enemies.reset()
    }

    @Test
    fun targetingModeIsPersisted() {
        targeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.TAB)
        targeting.clearCache()
        assertEquals(app.gamenative.actionbar.EnemyTargetingMode.TAB, targeting.mode(context))
        targeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.CLICK)
        targeting.clearCache()
        assertEquals(app.gamenative.actionbar.EnemyTargetingMode.CLICK, targeting.mode(context))
    }

    @Test
    fun openingAMenuOrDetachingCancelsAPendingClick() {
        val enemies = app.gamenative.actionbar.EnemySync
        enemies.reset()
        val pointer = RecordingPointer().also { menu.enemyPointer = it }
        publish(0, setOf(1, 2))
        flick("enemies")
        // Still waiting for the frame: a new menu withdraws the scan request.
        assertTrue(menu.onRadialMenuTouchStart(4, 500f, 450f, "mounts", 450f))
        assertEquals(null, sync.takeMarkerScan())
        menu.onRadialMenuInputCancelled()
        idle(400)
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        // Mid-click: the pointer goes back and the button is released, with no Tab fallback.
        flick("enemies")
        requireNotNull(sync.takeMarkerScan()).onMarkers(mapOf(2 to app.gamenative.actionbar.ActionBarSync.ScreenPoint(90, 80)))
        idle(20)
        requireNotNull(sync.takeMarkerScan()).onMarkers(mapOf(2 to app.gamenative.actionbar.ActionBarSync.ScreenPoint(90, 80)))
        idle(20)
        assertEquals(listOf("move 90,80"), pointer.log)
        menu.detach()
        assertEquals(listOf("move 90,80", "move 700,500"), pointer.log)
        idle(400)
        assertEquals(listOf("move 90,80", "move 700,500"), pointer.log)
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        enemies.reset()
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
            app.gamenative.actionbar.EnemySlot(1, true, false, false, false, 0, 0))))
    }

    @Test
    fun nearbyPartyMenuHasOneCellPerPresentMemberInRosterOrder() {
        fun member(index: Int, exists: Boolean = true) =
            app.gamenative.actionbar.PartyMember(index, exists, 2, false, false, 10 + index, "n$index", 60)
        val menu = RadialMenu().apply { isNearbyParty = true; addSlot(RadialMenu.Slot("x", Binding.KEY_1)) }
        // Solo: just the player; 3 and 5 members follow the live roster, never fixed placeholders.
        for (present in listOf(listOf(1), listOf(1, 2, 3), listOf(1, 2, 3, 4, 5), listOf(1, 3, 5))) {
            val slots = radialSelectionSlots(menu, emptyList(), present.map { member(it) })
            assertEquals(present, slots.map { it.partyIndex })
            assertTrue(slots.all { it.isEnabled && it.enemyIndex == 0 && it.actionBarSlot == 0 })
            assertFalse(GridMenuLayout.usesGrid(menu.style, slots.size))
        }
        // No roster at all (stale frame or addon off): one inert cell says why.
        val none = radialSelectionSlots(menu, emptyList(), emptyList())
        assertEquals(1, none.size)
        assertFalse(none.single().isEnabled)
        assertEquals(NO_PARTY_INFO, none.single().displayLabel)
        // A menu with nearbyEnemies wins over party data, and ordinary menus ignore the roster.
        val enemies = RadialMenu().apply { isNearbyEnemies = true }
        assertEquals(listOf(2), radialSelectionSlots(enemies, listOf(
            app.gamenative.actionbar.EnemySlot(2, true, false, false, false, 0, 0)), listOf(member(1))).map { it.enemyIndex })
        val fixed = profile.getRadialMenu("grid")!!
        assertEquals(fixed.selectionSlots, radialSelectionSlots(fixed, emptyList(), listOf(member(1), member(2))))
    }

    @Test
    fun stationaryEdgeTapAndFocusLossBothCancel() {
        assertTrue(menu.onRadialMenuTouchStart(3, 1f, 1f, RadialMenu.DEFAULT_ID, 1f))
        menu.onRadialMenuTouchMove(3, 1f, 1f)
        menu.onRadialMenuTouchEnd(3, true)
        menu.onRadialMenuButtonStateChanged(true)
        assertEquals(View.VISIBLE, overlayIn(host).visibility)
        menu.onRadialMenuVectorChanged(1f, 0f)
        menu.onRadialMenuInputCancelled()
        menu.onRadialMenuButtonStateChanged(false)
        assertEquals(View.GONE, overlayIn(host).visibility)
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
        val overlay = overlayIn(host)
        fun open() = assertTrue(menu.onRadialMenuTouchStart(3, downX, y, RadialMenu.DEFAULT_ID, y))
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
            assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "grid", 450f))
            assertEquals(View.VISIBLE, overlayIn(host).visibility)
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
    fun wheelsOverEightCellsAreDrawnAndHitTestedAsAGrid() {
        val density = context.resources.displayMetrics.density
        for ((id, count) in listOf("bigwheel" to 10, "bigdir" to 12)) {
            val grid = GridMenuLayout.create(count, density, 1400f, 1000f)
            assertEquals(4, grid.columns)
            val (cx, cy) = grid.centerNear(500f, 450f, 1400f, 1000f, 8f * density, true)
            for (target in listOf(0, count - 1, 5)) {
                assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, id, 450f))
                val overlay = overlayIn(host)
                assertEquals(count, overlay.slots.size)
                menu.onRadialMenuTouchMove(3, cx + grid.left(target) + grid.cellWidth / 2f, cy + grid.top(target) + grid.cellHeight / 2f)
                assertEquals(target, overlay.selectedIndex())
                // A point between cells selects nothing; wheel geometry would have chosen a sector.
                menu.onRadialMenuTouchMove(3, cx + grid.left(target) + grid.cellWidth + grid.gap / 2f, cy + grid.top(target) + 1f)
                if (grid.left(target) + grid.cellWidth + grid.gap / 2f < grid.halfWidth) assertEquals(-1, overlay.selectedIndex())
                menu.onRadialMenuTouchMove(3, cx + grid.left(target) + grid.cellWidth / 2f, cy + grid.top(target) + grid.cellHeight / 2f)
                menu.onRadialMenuTouchEnd(3, true)
                verify(controls).handleInputEvent(Binding.valueOf("KEY_" + "ABCDEFGHIJKL"[target]), true, 0f)
                menu.onRadialMenuInputCancelled()
                org.mockito.Mockito.clearInvocations(controls)
            }
        }
    }

    @Test
    fun eightCellsOrFewerKeepTheWheelHitTesting() {
        val density = context.resources.displayMetrics.density
        assertTrue(menu.onRadialMenuTouchStart(3, 700f, 500f, "wheel8", 500f))
        val overlay = overlayIn(host)
        assertEquals(8, overlay.slots.size)
        menu.onRadialMenuTouchMove(3, 700f, 500f - 80f * density)   // straight up: sector 0
        assertEquals(0, overlay.selectedIndex())
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls).handleInputEvent(Binding.KEY_A, true, 0f)
        menu.onRadialMenuInputCancelled()
    }

    @Test
    fun nearbyEnemiesWheelBecomesAGridOnlyWhenMoreThanEightAreAround() {
        val sync = app.gamenative.actionbar.EnemySync
        val wheelMenu = RadialMenu().apply { isNearbyEnemies = true }
        for ((alive, grid) in listOf(8 to false, 9 to true, 12 to true)) {
            val slots = radialSelectionSlots(wheelMenu, (1..alive).map {
                app.gamenative.actionbar.EnemySlot(it, true, false, false, false, 0, 0)
            })
            assertEquals(alive, slots.size)
            assertEquals(grid, GridMenuLayout.usesGrid(wheelMenu.style, slots.size))
        }
        sync.reset()
    }

    @Test
    fun wheelStillCommitsWhenReleasedPastTheOuterRimAndCancelsInTheDeadZone() {
        val density = context.resources.displayMetrics.density
        val farUp = 500f - 150f * density
        val farRight = 700f + 150f * density
        // One-slot wheel: sliding well past the drawn rim still highlights and fires the sector.
        assertTrue(menu.onRadialMenuTouchStart(3, 700f, 500f, RadialMenu.DEFAULT_ID, 500f))
        assertEquals(View.VISIBLE, overlayIn(host).visibility)
        menu.onRadialMenuTouchMove(3, 700f, 500f - 80f * density)
        assertEquals(0, overlayIn(host).selectedIndex())
        menu.onRadialMenuTouchMove(3, 700f, farUp)
        assertEquals(0, overlayIn(host).selectedIndex())
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls).handleInputEvent(Binding.KEY_1, true, 0f)
        menu.onRadialMenuInputCancelled()
        org.mockito.Mockito.clearInvocations(controls)

        // Eight-slot wheel: a far-right release past the rim fires the right-hand sector, not the top.
        assertTrue(menu.onRadialMenuTouchStart(3, 700f, 500f, "wheel8", 500f))
        menu.onRadialMenuTouchMove(3, farRight, 500f)
        assertEquals(2, overlayIn(host).selectedIndex())
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls).handleInputEvent(Binding.KEY_C, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_A, true, 0f)
        menu.onRadialMenuInputCancelled()
        org.mockito.Mockito.clearInvocations(controls)

        // Sliding back into the centre dead zone clears the highlight and does not fire.
        assertTrue(menu.onRadialMenuTouchStart(3, 700f, 500f, RadialMenu.DEFAULT_ID, 500f))
        menu.onRadialMenuTouchMove(3, 700f, farUp)
        assertEquals(0, overlayIn(host).selectedIndex())
        menu.onRadialMenuTouchMove(3, 700f, 500f)
        assertEquals(-1, overlayIn(host).selectedIndex())
        menu.onRadialMenuTouchEnd(3, true)
        verify(controls, never()).handleInputEvent(Binding.KEY_1, true, 0f)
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
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "grid", 450f))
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
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "grid", 450f))
        move(0)
        menu.onRadialMenuInputCancelled()
        waitMs(hold)
        verify(controls, org.mockito.kotlin.times(1)).showMenuPreview(first)
    }

    private val left = app.gamenative.actionbar.NameplateClickButton.LEFT
    private val right = app.gamenative.actionbar.NameplateClickButton.RIGHT
    private fun point(x: Int, y: Int) = app.gamenative.actionbar.ActionBarSync.ScreenPoint(x, y)
    /** A target with no number of its own (a friendly NPC). */
    private fun publishUnnumberedTarget() = app.gamenative.actionbar.EnemySync.update(
        app.gamenative.actionbar.EnemyFrame(true, true,
            (1..12).map { app.gamenative.actionbar.EnemySlot(it, it <= 2, false, false, true, 0, 0) }, 303), clock())

    @Test
    fun nameplateClickButtonDefaultsToLeftAndIsPersisted() {
        assertEquals(left, targeting.DEFAULT_BUTTON)
        targeting.setClickButton(context, right)
        targeting.clearCache()
        assertEquals(right, targeting.clickButton(context))
        targeting.setClickButton(context, left)
        targeting.clearCache()
        assertEquals(left, targeting.clickButton(context))
    }

    @Test
    fun enemySlotsClickWithTheConfiguredButton() {
        val enemies = app.gamenative.actionbar.EnemySync
        for (button in listOf(left, right)) {
            enemies.reset()
            val pointer = RecordingPointer().also { menu.enemyPointer = it }
            targeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.CLICK)
            targeting.setClickButton(context, button)
            publish(0, setOf(1, 2))
            flick("enemies")
            answerScans(app.gamenative.actionbar.EnemyClickTargeter.SETTLE_MS + 120, mapOf(2 to point(321, 123)))
            val suffix = if (button == right) " right" else ""
            assertEquals(listOf("move 321,123", "press$suffix", "release$suffix"), pointer.log.take(3))
            assertEquals(button, menu.enemyClicker.button)
            verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
            menu.onRadialMenuInputCancelled()
            idle(1500)                                   // the job ends (unconfirmed) and puts the cursor back
            assertEquals("move 700,500", pointer.log.last())
        }
        enemies.reset()
    }

    @Test
    fun targetNameplateSlotRightClicksTheTargetPlateAndNeverReachesTheGame() {
        val enemies = app.gamenative.actionbar.EnemySync
        enemies.reset()
        val pointer = RecordingPointer().also { menu.enemyPointer = it }
        // Works in either targeting mode: it never cycles Tab.
        targeting.setMode(context, app.gamenative.actionbar.EnemyTargetingMode.TAB)
        assertTrue(app.gamenative.actionbar.TargetNameplateClick.handler != null)
        publishUnnumberedTarget()
        flick("targetplate")
        answerScans(app.gamenative.actionbar.EnemyClickTargeter.SETTLE_MS + 120,
            mapOf(app.gamenative.actionbar.EnemyMarker.TARGET to point(400, 260), 2 to point(90, 80)))
        assertEquals(listOf("move 400,260", "press right", "release right"), pointer.log.take(3))
        publishUnnumberedTarget(); idle(400)
        assertEquals(listOf("move 400,260", "press right", "release right", "move 700,500"), pointer.log)
        assertEquals(app.gamenative.actionbar.EnemyClickTargeter.Outcome.CLICKED, menu.enemyClicker.outcome)
        verify(controls, never()).handleInputEvent(Binding.CLICK_TARGET_NAMEPLATE_RIGHT, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        enemies.reset()
    }

    @Test
    fun targetNameplateBindingLeftClicksANumberedTargetAndIgnoresNoTarget() {
        val enemies = app.gamenative.actionbar.EnemySync
        enemies.reset()
        val pointer = RecordingPointer().also { menu.enemyPointer = it }
        publish(2, setOf(1, 2))
        assertTrue(app.gamenative.actionbar.TargetNameplateClick.handle(Binding.CLICK_TARGET_NAMEPLATE_LEFT, true))
        answerScans(app.gamenative.actionbar.EnemyClickTargeter.SETTLE_MS + 120, mapOf(1 to point(60, 70), 2 to point(321, 123)))
        assertEquals(listOf("move 321,123", "press", "release"), pointer.log.take(3))
        publish(2, setOf(1, 2)); idle(400)
        assertEquals("move 700,500", pointer.log.last())
        // No target: nothing is scanned, moved or pressed.
        pointer.log.clear()
        publish(0, setOf(1, 2))
        assertTrue(app.gamenative.actionbar.TargetNameplateClick.handle(Binding.CLICK_TARGET_NAMEPLATE_RIGHT, true))
        idle(10)
        assertEquals(null, sync.takeMarkerScan())
        idle(500)
        assertTrue(pointer.log.isEmpty())
        assertEquals(app.gamenative.actionbar.EnemyClickTargeter.Outcome.MISSED, menu.enemyClicker.outcome)
        // A target whose plate is not on screen: one look, then nothing.
        publishUnnumberedTarget()
        app.gamenative.actionbar.TargetNameplateClick.handle(Binding.CLICK_TARGET_NAMEPLATE_LEFT, true)
        answerScans(300, mapOf(2 to point(321, 123)))
        assertTrue(pointer.log.isEmpty())
        assertEquals(app.gamenative.actionbar.EnemyClickTargeter.Outcome.MISSED, menu.enemyClicker.outcome)
        // Releasing the button does nothing on its own; detaching unregisters the handler.
        assertTrue(app.gamenative.actionbar.TargetNameplateClick.handle(Binding.CLICK_TARGET_NAMEPLATE_LEFT, false))
        menu.detach()
        assertEquals(null, app.gamenative.actionbar.TargetNameplateClick.handler)
        enemies.reset()
    }


    private fun tapMenu(menuId: String, x: Float = 700f, y: Float = 500f) {
        assertTrue(menu.onRadialMenuTouchStart(3, x, y, menuId, y))
        menu.onRadialMenuTouchEnd(3, true)
    }

    private fun withTapBinding(menuId: String, binding: Binding = Binding.KEY_TAB, block: () -> Unit) {
        val radial = requireNotNull(profile.getRadialMenu(menuId))
        radial.tapBinding = binding
        try {
            block()
        } finally {
            radial.tapBinding = Binding.NONE
            menu.onRadialMenuInputCancelled()
        }
    }

    @Test
    fun tappingTheButtonFiresTheDefaultTapBindingEvenWithNoNearbyEnemies() {
        val sync = app.gamenative.actionbar.EnemySync
        sync.reset()
        withTapBinding("near") {
            tapMenu("near", 500f, 450f)
            verify(controls).handleInputEvent(Binding.KEY_TAB, true, 0f)
            verify(controls, never()).handleInputEvent(Binding.KEY_9, true, 0f)
            verify(controls, never()).handleInputEvent(Binding.KEY_K, true, 0f)
        }
        sync.reset()
    }

    @Test
    fun selectingASectorFiresTheSlotAndNotTheDefaultTapBinding() {
        val density = context.resources.displayMetrics.density
        withTapBinding(RadialMenu.DEFAULT_ID) {
            assertTrue(menu.onRadialMenuTouchStart(3, 700f, 500f, RadialMenu.DEFAULT_ID, 500f))
            menu.onRadialMenuTouchMove(3, 700f, 500f - 80f * density)
            assertEquals(0, overlayIn(host).selectedIndex())
            menu.onRadialMenuTouchEnd(3, true)
            verify(controls).handleInputEvent(Binding.KEY_1, true, 0f)
            verify(controls, never()).handleInputEvent(Binding.KEY_TAB, true, 0f)
        }
    }

    @Test
    fun draggingOutThenBackToCenterDoesNotFireTheDefaultTapBinding() {
        val density = context.resources.displayMetrics.density
        withTapBinding(RadialMenu.DEFAULT_ID) {
            assertTrue(menu.onRadialMenuTouchStart(3, 700f, 500f, RadialMenu.DEFAULT_ID, 500f))
            menu.onRadialMenuTouchMove(3, 700f, 500f - 80f * density)
            val overlay = overlayIn(host)
            assertEquals(0, overlay.selectedIndex())
            menu.onRadialMenuTouchMove(3, 700f, 500f)
            assertEquals(-1, overlay.selectedIndex())
            menu.onRadialMenuTouchEnd(3, true)
            verify(controls, never()).handleInputEvent(Binding.KEY_1, true, 0f)
            verify(controls, never()).handleInputEvent(Binding.KEY_TAB, true, 0f)
        }
    }

    @Test
    fun tappingDoesNothingWhenTheDefaultTapBindingIsUnset() {
        assertTrue(requireNotNull(profile.getRadialMenu(RadialMenu.DEFAULT_ID)).tapBindingCombo.isEmpty)
        tapMenu(RadialMenu.DEFAULT_ID)
        verify(controls, never()).handleInputEvent(Binding.KEY_1, true, 0f)
        verify(controls, never()).handleInputEvent(Binding.KEY_TAB, true, 0f)
        menu.onRadialMenuInputCancelled()
    }

    @Test
    fun aStationaryTapOnAWheelFiresTheDefaultTapBinding() {
        withTapBinding(RadialMenu.DEFAULT_ID) {
            tapMenu(RadialMenu.DEFAULT_ID)
            verify(controls).handleInputEvent(Binding.KEY_TAB, true, 0f)
            verify(controls, never()).handleInputEvent(Binding.KEY_1, true, 0f)
        }
    }

    @Test
    fun aTapWithinSlopStillFiresTheDefaultTapBinding() {
        val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        withTapBinding(RadialMenu.DEFAULT_ID) {
            assertTrue(menu.onRadialMenuTouchStart(3, 700f, 500f, RadialMenu.DEFAULT_ID, 500f))
            menu.onRadialMenuTouchMove(3, 700f + slop / 2f, 500f)
            assertEquals(-1, overlayIn(host).selectedIndex())
            menu.onRadialMenuTouchEnd(3, true)
            verify(controls).handleInputEvent(Binding.KEY_TAB, true, 0f)
            verify(controls, never()).handleInputEvent(Binding.KEY_1, true, 0f)
        }
    }

    @Test
    fun releasingAControllerButtonWithoutAimingFiresTheDefaultTapBinding() {
        withTapBinding(RadialMenu.DEFAULT_ID) {
            menu.onRadialMenuButtonStateChanged(true)
            menu.onRadialMenuButtonStateChanged(false)
            verify(controls).handleInputEvent(Binding.KEY_TAB, true, 0f)
            verify(controls, never()).handleInputEvent(Binding.KEY_1, true, 0f)
        }
    }

    @Test
    fun movingTheStickOutAndBackCancelsInsteadOfFiringTheDefaultTapBinding() {
        withTapBinding(RadialMenu.DEFAULT_ID) {
            menu.onRadialMenuButtonStateChanged(true)
            menu.onRadialMenuVectorChanged(0f, -1f)
            menu.onRadialMenuVectorChanged(0f, 0f)
            menu.onRadialMenuButtonStateChanged(false)
            verify(controls, never()).handleInputEvent(Binding.KEY_TAB, true, 0f)
            verify(controls, never()).handleInputEvent(Binding.KEY_1, true, 0f)
        }
    }

    @Test fun raidMarkersMenuHasClearAndEightMarks() {
        val menu = RadialMenu().apply { isRaidMarkers = true }
        val slots = radialSelectionSlots(menu, emptyList())
        assertEquals(9, slots.size)
        assertEquals(RadialMenu.RAID_MARK_CLEAR, slots.first().raidMark)
        assertEquals((1..8).toList(), slots.drop(1).map { it.raidMark })
        assertEquals("清除", slots.first().displayLabel)
        assertEquals("骷髅", slots.last().displayLabel)
    }

    @Test fun layerSwitchMenuListsBaseAndLayersAToDAndSelectsTargetLayer() {
        val layerMenu = RadialMenu().apply {
            id = "layers"
            isLayerSwitch = true
        }
        profile.setRadialMenus(listOf(profile.defaultRadialMenu, layerMenu), profile.defaultRadialMenu.id)
        val generated = radialSelectionSlots(layerMenu, emptyList())
        assertEquals(
            listOf(ControlLayer.BASE, ControlLayer.A, ControlLayer.B, ControlLayer.C, ControlLayer.D),
            generated.map { it.targetLayer },
        )

        val density = context.resources.displayMetrics.density
        assertTrue(menu.onRadialMenuTouchStart(4, 700f, 500f, "layers", 500f))
        // Move straight down to index 2..3 (slot 3 in 5-slot wheel -> angle +126 deg / index 2 = B, index 3 = C)
        // Index 0 = -90 (up = BASE), index 1 = -18 (right-up = A), index 2 = +54 (right-down = B)
        menu.onRadialMenuTouchMove(4, 700f + 70f * density, 500f + 70f * density)
        val selected = overlayIn(host).slots[overlayIn(host).selectedIndex()].targetLayer!!
        menu.onRadialMenuTouchEnd(4, true)
        verify(controls).selectControlLayer(selected)
    }
}

/** The menu overlay among the coordinator's views (the nameplate highlight sits beside it). */
private fun overlayIn(host: android.view.ViewGroup): RadialMenuOverlayView =
    (0 until host.childCount).map { host.getChildAt(it) }.filterIsInstance<RadialMenuOverlayView>().single()
