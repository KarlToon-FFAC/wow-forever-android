package com.winlator.widget

import android.content.Context
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import app.gamenative.data.ShooterModeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The zone editor lives in InputControlsView. hideInputControls() sets that view GONE, so the
 * editor must still seed, drag and return rectangles once the host shows the view again.
 */
@RunWith(RobolectricTestRunner::class)
class LandscapeJoystickZoneEditorHiddenControlsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun controls(): InputControlsView = InputControlsView(context).apply {
        setLandscapeShooterCornersEnabled(true)
        setShowTouchscreenControls(false)
    }

    private fun touch(view: InputControlsView, action: Int, x: Float, y: Float) {
        val ev = MotionEvent.obtain(0L, 0L, action, x, y, 0)
        try {
            assertTrue(view.onTouchEvent(ev))
        } finally {
            ev.recycle()
        }
    }

    @Test
    fun editorWorksAfterHiddenViewIsShownAgain() {
        val view = controls()
        view.visibility = View.GONE
        // Editor opened while controls are hidden: view has no size yet.
        view.startLandscapeJoystickZoneEdit(ShooterModeConfig())
        assertTrue(view.isLandscapeJoystickZoneEditMode)

        // Host temporarily shows the view; layout gives it a size.
        view.visibility = View.VISIBLE
        view.measure(
            View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 2000, 1000)

        // Drag the left zone body (default: bottom-left square, side 500) upward by 100px.
        touch(view, MotionEvent.ACTION_DOWN, 250f, 750f)
        touch(view, MotionEvent.ACTION_MOVE, 250f, 650f)
        touch(view, MotionEvent.ACTION_UP, 250f, 650f)

        val rects = view.finishLandscapeJoystickZoneEdit()
        assertNotNull(rects)
        val left = rects!![0]
        assertEquals(0f, left.left, 0.001f)
        assertEquals(0.25f, left.right, 0.001f)
        assertEquals(0.4f, left.top, 0.001f)
        assertEquals(0.9f, left.bottom, 0.001f)
        assertFalse(view.isLandscapeJoystickZoneEditMode)
    }

    @Test
    fun finishWithoutAnySizeReturnsNullSoDraftIsKept() {
        val view = controls()
        view.startLandscapeJoystickZoneEdit(ShooterModeConfig())
        assertNull(view.finishLandscapeJoystickZoneEdit())
    }

    @Test
    fun savedRectanglesSeedTheEditorWhenStartedBeforeLayout() {
        val view = controls()
        val config = ShooterModeConfig(
            landscapeLeftJoystickRect = app.gamenative.data.LandscapeJoystickRect(0.1f, 0.2f, 0.3f, 0.6f),
        )
        view.startLandscapeJoystickZoneEdit(config)
        view.layout(0, 0, 2000, 1000)
        val rects = view.finishLandscapeJoystickZoneEdit()
        assertNotNull(rects)
        val left = rects!![0]
        assertEquals(0.1f, left.left, 0.001f)
        assertEquals(0.2f, left.top, 0.001f)
        assertEquals(0.3f, left.right, 0.001f)
        assertEquals(0.6f, left.bottom, 0.001f)
    }
}
