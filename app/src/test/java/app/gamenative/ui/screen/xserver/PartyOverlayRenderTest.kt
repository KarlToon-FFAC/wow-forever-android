package app.gamenative.ui.screen.xserver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import app.gamenative.actionbar.PartyClasses
import app.gamenative.actionbar.PartyFrame
import app.gamenative.actionbar.PartyMember
import app.gamenative.actionbar.PartySync
import com.winlator.inputcontrols.RadialMenu
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Draws real party cells and samples pixels: the class colour must stop at the health share. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PartyOverlayRenderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @After fun clean() = PartySync.reset()

    private fun publish(vararg members: PartyMember) {
        val all = (1..5).map { i -> members.firstOrNull { it.index == i } ?: PartyMember(i, false, 0, false, false, 0, "", -1) }
        PartySync.update(PartyFrame(all), SystemClock.uptimeMillis())
    }
    private fun member(index: Int, classId: Int, hp: Int, name: String = "N$index", dead: Boolean = false) =
        PartyMember(index, true, classId, dead, false, 20 + index, name, hp)
    private fun party(vararg indexes: Int) = indexes.map { i -> RadialMenu.Slot().apply { partyIndex = i } }

    /** The fill is translucent over the cell's own muted background, so allow a small blend. */
    private fun near(pixel: Int, rgb: Int, tolerance: Int = 16): Boolean =
        abs((pixel shr 16 and 255) - (rgb shr 16 and 255)) <= tolerance &&
            abs((pixel shr 8 and 255) - (rgb shr 8 and 255)) <= tolerance && abs((pixel and 255) - (rgb and 255)) <= tolerance

    private fun luma(pixel: Int) = (pixel shr 16 and 255) * .3 + (pixel shr 8 and 255) * .59 + (pixel and 255) * .11

    private fun renderGrid(slots: List<RadialMenu.Slot>): Triple<Bitmap, GridMenuLayout, Float> {
        val overlay = RadialMenuOverlayView(context)
        val size = (overlay.radiusPx * 3).toInt()
        overlay.layout(0, 0, size, size)
        val menu = RadialMenu().apply { style = RadialMenu.Style.GRID }
        val grid = GridMenuLayout.create(slots.size, context.resources.displayMetrics.density, size.toFloat(), size.toFloat())
        overlay.show(menu, size / 2f, size / 2f, grid, slots)
        val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        overlay.draw(Canvas(image))
        return Triple(image, grid, size / 2f)
    }

    @Test fun gridTileIsFilledFromTheBottomOnlyUpToTheHealthShare() {
        publish(member(2, 1, 40), member(3, 8, 100), member(4, 5, 0))
        val (image, grid, center) = renderGrid(party(2, 3, 4))
        fun at(index: Int, fx: Float, fy: Float): Int {
            val x = center + grid.left(index) + grid.cellWidth * fx
            val y = center + grid.top(index) + grid.cellHeight * fy
            return image.getPixel(x.toInt(), y.toInt())
        }
        // Warrior at 40%: the lower 40% is class coloured, the upper part is the dark muted background.
        assertTrue(near(at(0, .12f, .90f), PartyClasses.color(1)))
        assertTrue(near(at(0, .12f, .70f), PartyClasses.color(1)))
        assertFalse(near(at(0, .12f, .45f), PartyClasses.color(1), 40))
        assertTrue(luma(at(0, .12f, .15f)) < 90)
        // Mage at 100% is filled all the way up.
        assertTrue(near(at(1, .12f, .15f), PartyClasses.color(8)))
        assertTrue(near(at(1, .12f, .90f), PartyClasses.color(8)))
        // A dead Priest (0%) shows no class fill at all: the whole tile is the muted dark tint.
        assertTrue(luma(at(2, .12f, .90f)) < 90)
        assertTrue(luma(at(2, .12f, .15f)) < 90)
    }

    @Test fun wheelSectorIsFilledFromTheInnerEdgeOutwardsUpToTheHealthShare() {
        publish(member(2, 2, 30), member(3, 11, 100))
        val overlay = RadialMenuOverlayView(context)
        val size = (overlay.radiusPx * 3).toInt()
        overlay.layout(0, 0, size, size)
        val menu = RadialMenu()
        overlay.show(menu, size / 2f, size / 2f, null, party(2, 3))
        val image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        overlay.draw(Canvas(image))
        val center = size / 2f
        val inner = overlay.innerRadiusPx
        val outer = overlay.radiusPx
        fun at(sectorCenterDegrees: Double, share: Float): Int {
            val radius = inner + (outer - inner) * share
            val angle = Math.toRadians(sectorCenterDegrees)
            return image.getPixel((center + cos(angle) * radius).toInt(), (center + sin(angle) * radius).toInt())
        }
        // Slot 1 (Paladin, 30%) is the upper half; sample 40 degrees off the vertical to stay clear of the name.
        val upper = -90.0 + 40
        assertTrue(near(at(upper, .10f), PartyClasses.color(2)))
        assertTrue(near(at(upper, .24f), PartyClasses.color(2)))
        assertFalse(near(at(upper, .45f), PartyClasses.color(2), 40))
        assertTrue(luma(at(upper, .88f)) < 90)
        // Slot 2 (Druid, 100%) is the lower half: coloured from the hub to the rim.
        val lower = 90.0 + 40
        assertTrue(near(at(lower, .10f), PartyClasses.color(11)))
        assertTrue(near(at(lower, .90f), PartyClasses.color(11)))
    }

    @Test fun absentOrStaleMembersKeepTheMenusOwnColoursAndFallbackLabels() {
        val slots = party(2, 3)
        PartySync.reset()
        val (stale, grid, center) = renderGrid(slots)
        publish(member(2, 1, 100), member(3, 8, 100))
        val (live, _, _) = renderGrid(slots)
        fun at(image: Bitmap, index: Int) = image.getPixel((center + grid.left(index) + grid.cellWidth * .12f).toInt(),
            (center + grid.top(index) + grid.cellHeight * .85f).toInt())
        assertFalse(near(at(stale, 0), PartyClasses.color(1), 40))
        assertTrue(near(at(live, 0), PartyClasses.color(1)))
        assertFalse(stale.sameAs(live))
        // A member who left the group is drawn like a stale one.
        publish(member(2, 1, 100))
        val (partial, _, _) = renderGrid(slots)
        assertTrue(near(at(partial, 0), PartyClasses.color(1)))
        assertFalse(near(at(partial, 1), PartyClasses.color(8), 40))
    }

    @Test fun healthChangesRepaintTheSameCell() {
        val slots = party(2)
        publish(member(2, 4, 100))
        val full = renderGrid(slots).first
        publish(member(2, 4, 25))
        val low = renderGrid(slots).first
        assertFalse(full.sameAs(low))
    }

    @Test fun aThinLineMarksTheHealthLevelAndUnknownHealthIsWashedOut() {
        publish(member(2, 1, 40), member(3, 1, 100), member(4, 1, -1))
        val (image, grid, center) = renderGrid(party(2, 3, 4))
        val density = context.resources.displayMetrics.density
        fun at(index: Int, fx: Float, y: Float) = image.getPixel((center + grid.left(index) + grid.cellWidth * fx).toInt(), y.toInt())
        // 40%: a dark line (readable on the bright Warrior colour) sits right at the top edge of the fill.
        val edge = center + grid.top(0) + grid.cellHeight * .6f
        val line = at(0, .12f, edge + .8f * density)
        assertTrue("line is dark: ${Integer.toHexString(line)}", luma(line) < 70)
        assertTrue(near(at(0, .12f, edge + 4f * density), PartyClasses.color(1)))
        assertTrue(luma(at(0, .12f, edge - 3f * density)) < 90)
        // A full tile has no line. Unknown health is full height but clearly not the healthy class colour.
        assertTrue(near(at(1, .12f, center + grid.top(1) + 1.2f * density), PartyClasses.color(1)))
        val unknown = at(2, .12f, center + grid.top(2) + grid.cellHeight * .9f)
        assertFalse(near(unknown, PartyClasses.color(1), 40))
        assertTrue(luma(unknown) > 40)
    }
}
