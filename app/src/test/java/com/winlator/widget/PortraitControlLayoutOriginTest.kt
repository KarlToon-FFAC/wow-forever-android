package com.winlator.widget

import android.content.Context
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import app.gamenative.data.ShooterModeConfig
import com.winlator.inputcontrols.ControlElement
import com.winlator.inputcontrols.ControlsProfile
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortraitControlLayoutOriginTest {
    private val view = InputControlsView(ApplicationProvider.getApplicationContext<Context>()).apply {
        layout(0, 0, 1080, 2000)
        setLayoutOriginFraction(0.45f)
    }

    @Test fun savedDockCoordinatesStayInTheLowerPaneAndTheGamePaneUsesNegativeY() {
        val origin = view.layoutOriginY
        val dock = view.layoutHeight
        assertEquals((2000 * 0.45f).toInt(), origin)
        assertEquals(view.maxHeight - origin, dock)
        assertEquals(origin, view.fromLayoutY(0.0))
        assertEquals(origin + dock, view.fromLayoutY(1.0))
        assertEquals(0f, view.toLayoutY(origin), 0.0001f)
        assertEquals(1f, view.toLayoutY(origin + dock), 0.0001f)

        val onGame = view.fromLayoutY(-0.2)
        assertTrue("upper-half Y $onGame should sit above the dock at $origin", onGame < origin)
        assertEquals(-0.2f, view.toLayoutY(onGame), 0.001f)

        val element = ControlElement(view).apply {
            setX(view.maxWidth / 2)
            setY(onGame)
        }
        assertTrue(element.toJSONObject().getDouble("y") < 0.0)
        element.setY(view.fromLayoutY(0.5))
        assertEquals(0.5, element.toJSONObject().getDouble("y"), 0.001)
    }

    @Test fun landscapeFractionZeroKeepsTheFullViewAsTheLayout() {
        val landscape = InputControlsView(ApplicationProvider.getApplicationContext<Context>()).apply {
            layout(0, 0, 2000, 1080)
        }
        assertEquals(0, landscape.layoutOriginY)
        assertEquals(landscape.maxHeight, landscape.layoutHeight)
        assertEquals(0f, landscape.toLayoutY(0), 0.0001f)
        assertEquals(540, landscape.fromLayoutY(0.5))
    }

    @Test fun emptyUpperHalfTouchesPassThroughWhenShooterQuadrantsAreOn() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profile = ControlsProfile(context, 1)
        val overlay = InputControlsView(context).apply {
            layout(0, 0, 1080, 2000)
            setLayoutOriginFraction(0.45f)
            setSeparateGameSurface(true)
            touchpadView = mockk(relaxed = true)
            setProfile(profile)
            setShooterModeConfig(
                ShooterModeConfig(quadrantsEnabled = true, quadrantGuides = true, showRuntimeToggle = false),
            )
            setContainerShooterMode(true)
        }
        val origin = overlay.layoutOriginY
        assertTrue(origin > 200)

        assertFalse("empty game-canvas tap must reach the game", touch(overlay, 540f, 120f))
        assertTrue("dock miss stays a quadrant gesture", touch(overlay, 540f, origin + 80f))

        val button = ControlElement(overlay).apply {
            setX(200)
            setY(180)
        }
        profile.addElement(button)
        assertTrue("a control placed on the upper half still consumes its own hit", touch(overlay, 200f, 180f))
        assertFalse(touch(overlay, 540f, 120f))
    }

    @Test fun emptyUpperHalfTouchesAlsoPassThroughInLeftRightShooterMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val overlay = InputControlsView(context).apply {
            layout(0, 0, 1080, 2000)
            setLayoutOriginFraction(0.45f)
            setSeparateGameSurface(true)
            touchpadView = mockk(relaxed = true)
            setProfile(ControlsProfile(context, 2))
            setShooterModeConfig(ShooterModeConfig(quadrantsEnabled = false, showRuntimeToggle = false))
            setContainerShooterMode(true)
        }
        assertFalse(touch(overlay, 200f, 80f))
        assertTrue(touch(overlay, 200f, overlay.layoutOriginY + 80f))
    }

    private fun touch(target: InputControlsView, x: Float, y: Float): Boolean {
        val down = motion(MotionEvent.ACTION_DOWN, x, y)
        val accepted = try {
            target.onTouchEvent(down)
        } finally {
            down.recycle()
        }
        val up = motion(MotionEvent.ACTION_UP, x, y)
        try {
            target.onTouchEvent(up)
        } finally {
            up.recycle()
        }
        return accepted
    }

    private fun motion(action: Int, x: Float, y: Float): MotionEvent {
        val properties = arrayOf(MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
        })
        return MotionEvent.obtain(
            1L, 1L, action, 1, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
    }

    @Test fun unhandledListenerReceivesTheFullTapSoANameplateHitCanSelect() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val overlay = InputControlsView(context).apply {
            layout(0, 0, 1080, 2000)
            setLayoutOriginFraction(0.45f)
            setSeparateGameSurface(true)
            touchpadView = io.mockk.mockk(relaxed = true)
            setProfile(ControlsProfile(context, 3))
        }
        val seen = mutableListOf<Int>()
        overlay.setUnhandledTouchListener { event ->
            seen += event.actionMasked
            true
        }
        val down = motion(MotionEvent.ACTION_DOWN, 200f, 80f)
        val up = motion(MotionEvent.ACTION_UP, 202f, 81f)
        try {
            assertTrue(overlay.onTouchEvent(down))
            assertTrue(overlay.onTouchEvent(up))
        } finally {
            down.recycle()
            up.recycle()
        }
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), seen)
    }
}
