package app.gamenative.ui.screen.xserver

import android.content.Context
import android.graphics.PointF
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import app.gamenative.actionbar.ActionBarSync
import app.gamenative.actionbar.EnemyFrame
import app.gamenative.actionbar.EnemySlot
import app.gamenative.actionbar.EnemySync
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.inputcontrols.RadialMenu
import com.winlator.renderer.VulkanRenderer
import com.winlator.widget.InputControlsView
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

class SurfaceMappingTest {
    private fun at(m: SurfaceMapping, x: Float, y: Float) = listOf(m.mapX(x), m.mapY(y))

    @Test fun fitLetterboxesKeepingTheAspect() {
        val m = SurfaceMapping.of(VulkanRenderer.SCALE_FIT, false, 2400, 1080, 1280, 720)!!
        // 1080/720 = 1.5 wide: 1920 px picture centred in 2400.
        assertEquals(listOf(240f, 0f), at(m, 0f, 0f))
        assertEquals(listOf(240f + 1920f, 1080f), at(m, 1280f, 720f))
        assertEquals(listOf(240f + 960f, 540f), at(m, 640f, 360f))
    }

    @Test fun fillCropsAndStretchFillsEachAxis() {
        val fill = SurfaceMapping.of(VulkanRenderer.SCALE_FILL, false, 2400, 1080, 1280, 720)!!
        // Scale 2400/1280 = 1.875: 1350 px tall, 135 px cropped top and bottom.
        assertEquals(listOf(0f, -135f), at(fill, 0f, 0f))
        assertEquals(2400f, fill.mapX(1280f), .01f)
        val stretch = SurfaceMapping.of(VulkanRenderer.SCALE_STRETCH, false, 2400, 1080, 1280, 720)!!
        assertEquals(listOf(2400f, 1080f), at(stretch, 1280f, 720f))
        val fullscreen = SurfaceMapping.of(VulkanRenderer.SCALE_FIT, true, 2400, 1080, 1280, 720)!!
        assertEquals(stretch, fullscreen)
        assertNull(SurfaceMapping.of(VulkanRenderer.SCALE_FIT, false, 0, 1080, 1280, 720))
    }

    @Test fun swipeHighlightRingIsCompact() {
        // 20 dp was large enough to cover neighbouring plates; 12 dp stays visible without that.
        assertEquals(12f, NameplateHighlightView.RING_DP)
    }

    @Test fun nameplatePreviewIsOnByDefaultAndSavedOnlyWhenOff() {
        val menu = RadialMenu()
        assertTrue(menu.isNameplatePreview)
        assertFalse(menu.toJSONObject().has("nameplatePreview"))
        menu.isNameplatePreview = false
        val saved = menu.toJSONObject()
        assertFalse(saved.getBoolean("nameplatePreview"))
        assertFalse(RadialMenu.fromJSONObject(saved).isNameplatePreview)
        assertTrue(RadialMenu.fromJSONObject(JSONObject()).isNameplatePreview)
    }
}

@RunWith(RobolectricTestRunner::class)
class NameplateHighlightTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val host = FrameLayout(context).apply { layout(0, 0, 1400, 1000) }
    private val controls = mock<InputControlsView>()
    private val profile = ControlsProfile(context, 1201).apply {
        setRadialMenus(listOf(
            RadialMenu().apply { addSlot(RadialMenu.Slot("Default", com.winlator.inputcontrols.Binding.KEY_1)) },
            RadialMenu().apply { id = "near"; style = RadialMenu.Style.GRID; isNearbyEnemies = true },
            RadialMenu().apply { id = "near-off"; style = RadialMenu.Style.GRID; isNearbyEnemies = true; isNameplatePreview = false },
            RadialMenu().apply { id = "enemies"; addSlot(RadialMenu.Slot().apply { enemyIndex = 2 }) },
        ))
    }
    private val menu = RadialMenuCoordinator(context, host, host, mock(), mock(), { "Test" }, { _, _ -> }, {}, {}).also {
        whenever(controls.profile).thenReturn(profile)
        it.bindInputControlsView(controls)
        // Test mapping: the X screen is drawn at half size with a (10, 20) offset.
        it.screenToHost = { p -> PointF(10f + p.x / 2f, 20f + p.y / 2f) }
    }
    private val density = context.resources.displayMetrics.density
    private fun idle(ms: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun publish(alive: Set<Int>) = EnemySync.update(EnemyFrame(true, false,
        (1..12).map { EnemySlot(it, it in alive, false, false, true, 0, 0) }, 303), android.os.SystemClock.uptimeMillis())
    private fun answer(markers: Map<Int, ActionBarSync.ScreenPoint>): ActionBarSync.ScanRegion? {
        val scan = requireNotNull(ActionBarSync.takePreviewScan())
        scan.callback.onMarkers(markers, scan.region)
        idle(1)
        return scan.region
    }

    @After fun reset() {
        menu.onRadialMenuInputCancelled()
        ActionBarSync.cancelPreviewScan(); ActionBarSync.cancelMarkerScan(); EnemySync.reset()
    }

    @Test fun restingOnAnEnemyCellMarksItsPlateAboveTheMenuAndFollowsIt() {
        publish(setOf(2, 5))
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "near", 450f))
        assertNull(ActionBarSync.takePreviewScan())          // nothing hovered yet: no scan at all
        menu.onRadialMenuTouchMove(3, 540f, 416f)            // the right-hand cell: #5
        assertEquals(5, menu.previewTracker.index)
        assertNull(answer(mapOf(5 to ActionBarSync.ScreenPoint(600, 300), 2 to ActionBarSync.ScreenPoint(100, 100))))
        val view = menu.highlightView
        assertEquals(View.VISIBLE, view.visibility)
        assertEquals(PointF(310f, 170f), view.point)
        assertEquals(5, view.number)
        // Drawn after (above) the menu overlay in the host.
        assertEquals("children=" + (0 until host.childCount).map { host.getChildAt(it).javaClass.simpleName }, host.childCount - 1, host.indexOfChild(view))
        // The next scans only search around the marker and follow it.
        idle(40)
        val box = answer(mapOf(5 to ActionBarSync.ScreenPoint(620, 310)))
        assertNotNull(box)
        assertEquals(PointF(320f, 175f), view.point)
        // The click targeter's own scan slot is never used while previewing.
        assertNull(ActionBarSync.takeMarkerScan())
        // The other cell (#2, known from the full scan) is marked at once.
        menu.onRadialMenuTouchMove(3, 460f, 416f)
        assertEquals(2, menu.previewTracker.index)
        assertEquals(PointF(60f, 70f), view.point)
        // Cancelling hides it and stops scanning.
        menu.onRadialMenuTouchEnd(3, false)
        assertEquals(View.GONE, view.visibility)
        assertNull(view.point)
        assertFalse(menu.previewTracker.active)
        ActionBarSync.takePreviewScan()
        idle(200)
        assertNull(ActionBarSync.takePreviewScan())
    }

    @Test fun aMarkerThatIsNotFoundIsNotDrawnAndLeavingTheCellStopsScans() {
        publish(setOf(2))
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "enemies", 450f))
        menu.onRadialMenuTouchMove(3, 500f, 450f - 80f * density)
        assertEquals(2, menu.previewTracker.index)
        answer(emptyMap())                                   // plate off screen or hidden
        assertEquals(View.GONE, menu.highlightView.visibility)
        idle(40)
        answer(mapOf(2 to ActionBarSync.ScreenPoint(200, 200)))
        assertEquals(View.VISIBLE, menu.highlightView.visibility)
        // No more answers (marker vanished, or no frames): it fades out instead of sticking.
        idle(400)
        assertEquals(View.GONE, menu.highlightView.visibility)
        // Back to the dead zone: nothing hovered, nothing scanned.
        menu.onRadialMenuTouchMove(3, 500f, 450f)
        assertFalse(menu.previewTracker.active)
        ActionBarSync.takePreviewScan()
        idle(200)
        assertNull(ActionBarSync.takePreviewScan())
        menu.onRadialMenuTouchEnd(3, false)
    }

    @Test fun switchedOffMenusNeverScan() {
        publish(setOf(2, 5))
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "near-off", 450f))
        menu.onRadialMenuTouchMove(3, 540f, 416f)
        idle(100)
        assertNull(ActionBarSync.takePreviewScan())
        assertEquals(View.GONE, menu.highlightView.visibility)
        menu.onRadialMenuTouchEnd(3, false)
    }

    @Test fun answersArrivingAfterTheMenuClosedAreIgnored() {
        publish(setOf(2, 5))
        assertTrue(menu.onRadialMenuTouchStart(3, 500f, 450f, "near", 450f))
        menu.onRadialMenuTouchMove(3, 540f, 416f)
        val late = requireNotNull(ActionBarSync.takePreviewScan())
        menu.onRadialMenuTouchEnd(3, false)
        late.callback.onMarkers(mapOf(5 to ActionBarSync.ScreenPoint(600, 300)), late.region)
        idle(10)
        assertEquals(View.GONE, menu.highlightView.visibility)
    }

    @Test fun mapsThroughAScaledParent() {
        val root = FrameLayout(context)
        val zoom = FrameLayout(context).apply { pivotX = 0f; pivotY = 0f; scaleX = 2f; scaleY = 2f; translationX = 30f }
        val game = View(context)
        root.addView(zoom, FrameLayout.LayoutParams(1000, 1000))
        zoom.addView(game, FrameLayout.LayoutParams(400, 300).apply { leftMargin = 50; topMargin = 40 })
        root.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1000, 1000)
        val p = mapToAncestor(game, root, 10f, 5f)!!
        assertEquals(30f + 2f * (50f + 10f), p.x, .01f)
        assertEquals(2f * (40f + 5f), p.y, .01f)
        assertNull(mapToAncestor(game, View(context), 0f, 0f))
    }
}
