package app.gamenative.ui.screen.xserver

import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WheelLabelWidthTest {
    // Production wheel geometry in RadialMenuOverlayView, at density 1.
    private val outerRadius = 132f
    private val textRadius = 86f
    private val padding = 8f
    // A 12sp label; a CJK character is about one em wide.
    private val textSize = 12f

    private fun width(slotCount: Int, density: Float = 1f) = wheelLabelMaxWidth(
        slotCount,
        outerRadius * density,
        textRadius * density,
        padding * density,
    )

    @Test
    fun singleSlotUsesTheRingSpanInsteadOfACollapsedChord() {
        val expected = ringSpan()
        val actual = width(1)
        assertEquals(expected, actual, 0.01f)
        // The old chord 2 * r * sin(180°) is 0, and the 24dp floor only fit about one glyph.
        assertTrue("n=1 width $actual must not collapse toward 0", actual > 24f)
        assertTrue(
            "n=1 width $actual should be about 1.4–1.7× the outer radius, got ${actual / outerRadius}",
            actual in (1.4f * outerRadius)..(1.7f * outerRadius),
        )
        // Enough room for a teammate / enemy / skill name such as "暗影步" or "怒风前锋".
        assertTrue("n=1 width $actual should fit several CJK characters", actual >= 8f * textSize)
    }

    @Test
    fun twoAndThreeSlotsAreLimitedByTheSameRingSpan() {
        val span = ringSpan()
        assertEquals(span, width(2), 0.01f)
        assertEquals(span, width(3), 0.01f)
        assertTrue(width(2) > 24f)
        assertTrue(width(3) > 24f)
    }

    @Test
    fun fourAndEightSlotsStayPositiveAndNarrowSmoothly() {
        val n4 = width(4)
        val n8 = width(8)
        assertTrue("n=4 width $n4", n4 > 24f)
        assertTrue("n=8 width $n8", n8 > 24f)
        assertTrue("n=4 ($n4) should be narrower than the ring-limited n=3 (${width(3)})", n4 < width(3))
        assertTrue("n=8 ($n8) should be narrower than n=4 ($n4)", n8 < n4)
        // Still enough for a few characters even at eight slices.
        assertTrue("n=8 width $n8 should fit more than one CJK character", n8 >= 3f * textSize)
    }

    @Test
    fun widthsFromOneToEightAreMonotonicAndNeverExceedTheRing() {
        val span = ringSpan()
        var previous = Float.POSITIVE_INFINITY
        for (n in 1..8) {
            val w = width(n)
            assertTrue("n=$n width $w must be finite and positive", w.isFinite() && w > 0f)
            assertTrue("n=$n width $w must stay inside the outer rim (span $span)", w <= span + 0.01f)
            assertTrue("n=$n width $w must not grow as more slices are added (was $previous)", w <= previous + 0.01f)
            previous = w
        }
    }

    @Test
    fun widthScalesWithDensityAndRejectsEmptyMenus() {
        assertEquals(0f, width(0), 0f)
        assertEquals(0f, wheelLabelMaxWidth(1, 0f, textRadius, padding), 0f)
        val at1 = width(1, 1f)
        val at3 = width(1, 3f)
        assertEquals(at1 * 3f, at3, 0.05f)
    }

    private fun ringSpan(): Float {
        val half = sqrt((outerRadius * outerRadius - textRadius * textRadius).toDouble()).toFloat()
        return 2f * half - padding
    }
}
