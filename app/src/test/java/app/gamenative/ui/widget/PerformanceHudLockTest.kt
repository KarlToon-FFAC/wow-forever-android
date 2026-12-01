package app.gamenative.ui.widget

import android.content.Context
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import app.gamenative.ui.data.PerformanceHudConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PerformanceHudLockTest {
    @Test
    fun lockedHudLetsTheUnderlyingLayoutHandleTouch() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hud = PerformanceHudView(context, { 30f })
        hud.isClickable = true
        hud.layout(0, 0, 200, 100)
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 50f, 20f, 0)
        try {
            hud.setConfig(PerformanceHudConfig(positionLocked = true))
            assertFalse(hud.canStartHudGesture(50f, 20f, IntArray(2)))
            assertFalse(hud.dispatchTouchEvent(down))
            hud.setConfig(PerformanceHudConfig(positionLocked = false))
            assertTrue(hud.dispatchTouchEvent(down))
        } finally {
            down.recycle()
        }
    }
}
