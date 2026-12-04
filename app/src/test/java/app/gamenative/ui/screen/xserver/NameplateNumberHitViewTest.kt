package app.gamenative.ui.screen.xserver

import android.content.Context
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NameplateNumberHitViewTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val view = NameplateNumberHitView(context).apply {
        layout(0, 0, 1000, 1000)
        targets = listOf(
            NameplateNumberHitView.Target(2, 200f, 150f),
            NameplateNumberHitView.Target(5, 600f, 400f),
        )
    }
    private val picks = mutableListOf<Int>()
    init { view.onSelect = { picks += it } }

    private fun ev(action: Int, x: Float, y: Float, t: Long = 0): MotionEvent =
        MotionEvent.obtain(t, t + 5, action, x, y, 0)

    @Test fun aTapOnTheNumberSelectsItAndAMissIsLeftToViewsBelow() {
        assertEquals(2, view.hitNumber(200f, 150f))
        assertEquals(5, view.hitNumber(610f, 405f))
        assertEquals(0, view.hitNumber(10f, 10f))
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, view.importantForAccessibility)
        assertTrue(view.willNotDraw())

        assertFalse(view.onTouchEvent(ev(MotionEvent.ACTION_DOWN, 10f, 10f)))
        assertTrue(view.onTouchEvent(ev(MotionEvent.ACTION_DOWN, 200f, 150f)))
        assertTrue(view.onTouchEvent(ev(MotionEvent.ACTION_UP, 202f, 151f)))
        assertEquals(listOf(2), picks)
    }

    @Test fun aDragDoesNotSelectAndDisabledHitsPassThrough() {
        val down = ev(MotionEvent.ACTION_DOWN, 200f, 150f)
        assertTrue(view.onTouchEvent(down))
        val far = ev(MotionEvent.ACTION_MOVE, 200f, 150f + 80f)
        assertTrue(view.onTouchEvent(far))
        assertTrue(view.onTouchEvent(ev(MotionEvent.ACTION_UP, 200f, 230f)))
        assertTrue(picks.isEmpty())

        view.hitsEnabled = false
        assertEquals(0, view.hitNumber(200f, 150f))
        assertFalse(view.onTouchEvent(ev(MotionEvent.ACTION_DOWN, 200f, 150f)))
    }

    @Test fun overlappingTargetsPickTheCloserNumber() {
        view.targets = listOf(
            NameplateNumberHitView.Target(1, 100f, 100f),
            NameplateNumberHitView.Target(3, 120f, 100f),
        )
        assertEquals(3, view.hitNumber(115f, 100f))
        assertEquals(1, view.hitNumber(105f, 100f))
    }

    @Test fun aShortPressStillSelectsIfUpLeavesTheCircleInsideTouchSlop() {
        assertTrue(view.onTouchEvent(ev(MotionEvent.ACTION_DOWN, 218f, 150f)))
        // 22dp radius; this UP is a few pixels outside the circle but not a drag.
        assertTrue(view.onTouchEvent(ev(MotionEvent.ACTION_UP, 224f, 150f)))
        assertEquals(listOf(2), picks)
    }
}
