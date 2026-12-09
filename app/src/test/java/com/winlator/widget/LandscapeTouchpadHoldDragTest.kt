package com.winlator.widget

import android.content.Context
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import app.gamenative.data.ShooterModeConfig
import com.winlator.inputcontrols.ControlsProfile
import com.winlator.xserver.Pointer
import com.winlator.xserver.ScreenInfo
import com.winlator.xserver.XServer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class LandscapeTouchpadHoldDragTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun mockServer(): XServer {
        val server = mockk<XServer>(relaxed = true)
        ReflectionHelpers.setField(server, "screenInfo", ScreenInfo(800, 400))
        every { server.isRelativeMouseMovement() } returns false
        every { server.isMouseDragCompatibilityEnabled() } returns false
        every { server.isPointerMotionLocked() } returns false
        return server
    }

    private fun touchpad(server: XServer = mockServer()): TouchpadView {
        return TouchpadView(context, server, false).apply {
            layout(0, 0, 800, 400)
            setLandscapeTouchpadHoldDragEnabled(true)
        }
    }

    private fun touch(view: TouchpadView, action: Int, time: Long, x: Float, y: Float) {
        val event = MotionEvent.obtain(0, time, action, x, y, 0)
        try {
            view.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun landscapeHoldIsShorterThanPortraitFollowFingerHold() {
        val landscape = ShooterQuadrantInput.landscapeMouseHoldMillis()
        val portrait = ShooterQuadrantInput.portraitMouseHoldMillis()
        assertTrue(landscape < portrait)
        assertTrue(landscape >= 350L)
        assertTrue(landscape <= portrait / 2 || landscape == 350L)
    }

    @Test
    fun landscapeTouchpadMovesRelativelyNotAbsolutely() {
        val server = mockServer()
        val view = touchpad(server)
        touch(view, MotionEvent.ACTION_DOWN, 0, 200f, 200f)
        touch(view, MotionEvent.ACTION_MOVE, 40, 280f, 200f)
        touch(view, MotionEvent.ACTION_UP, 50, 280f, 200f)
        verify(atLeast = 1) { server.injectPointerMoveDelta(any(), any()) }
        verify(exactly = 0) { server.injectPointerMove(any(), any()) }
        verify(exactly = 0) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
    }

    @Test
    fun landscapeLongPressAfterShorterHoldArmsClickDragAndShowsHint() {
        val server = mockServer()
        val view = touchpad(server)
        val hints = mutableListOf<Boolean>()
        view.setLandscapeDragHintListener { hints += it }
        val hold = ShooterQuadrantInput.landscapeMouseHoldMillis()
        touch(view, MotionEvent.ACTION_DOWN, 0, 200f, 200f)
        // Stay inside slop through the shorter landscape hold, then move to arm click-drag.
        touch(view, MotionEvent.ACTION_MOVE, hold, 200f, 200f)
        touch(view, MotionEvent.ACTION_MOVE, hold + 10, 200f, 280f)
        verify(exactly = 1) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        assertTrue(hints.contains(true))
        touch(view, MotionEvent.ACTION_UP, hold + 20, 200f, 280f)
        verify(exactly = 1) { server.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT) }
        assertTrue(hints.last() == false)
    }

    @Test
    fun earlySwipeBeforeLandscapeHoldDoesNotClickDrag() {
        val server = mockServer()
        val view = touchpad(server)
        val hold = ShooterQuadrantInput.landscapeMouseHoldMillis()
        touch(view, MotionEvent.ACTION_DOWN, 0, 200f, 200f)
        touch(view, MotionEvent.ACTION_MOVE, hold - 50, 200f, 280f)
        touch(view, MotionEvent.ACTION_UP, hold + 100, 200f, 300f)
        verify(exactly = 0) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        verify(atLeast = 1) { server.injectPointerMoveDelta(any(), any()) }
    }

    @Test
    fun portraitFollowFingerStillUsesAbsoluteMoveAndLongerHold() {
        val server = mockServer()
        ReflectionHelpers.setField(server, "screenInfo", ScreenInfo(400, 800))
        val portrait = TouchpadView(context, server, false).apply {
            layout(0, 0, 400, 800)
            setTouchscreenMode(true)
            setPortraitHoldDragEnabled(true)
        }
        fun p(action: Int, time: Long, y: Float) {
            val event = MotionEvent.obtain(0, time, action, 100f, y, 0)
            try {
                portrait.onTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        val landscapeHold = ShooterQuadrantInput.landscapeMouseHoldMillis()
        val portraitHold = ShooterQuadrantInput.portraitMouseHoldMillis()
        assertTrue(portraitHold > landscapeHold)
        p(MotionEvent.ACTION_DOWN, 0, 50f)
        // After landscape hold but still inside slop: portrait must not arm yet.
        p(MotionEvent.ACTION_MOVE, landscapeHold + 10, 50f)
        verify(exactly = 0) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        // Beyond slop only after the longer portrait hold.
        p(MotionEvent.ACTION_MOVE, portraitHold + 10, 180f)
        verify(exactly = 1) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        verify(atLeast = 1) { server.injectPointerMove(any(), any()) }
        p(MotionEvent.ACTION_UP, portraitHold + 20, 180f)
    }

    @Test
    fun controlsVisibleEmptyAreaLongPressStillReachesTouchpadWhileShooterCornersOn() {
        val padServer = mockServer()
        val pad = touchpad(padServer)
        val hints = mutableListOf<Boolean>()
        pad.setLandscapeDragHintListener { hints += it }
        val controls = InputControlsView(context).apply {
            layout(0, 0, 800, 400)
            touchpadView = pad
            setSeparateGameSurface(false)
            setLandscapeShooterCornersEnabled(true)
            setProfile(ControlsProfile(context, 9))
            setShooterModeConfig(ShooterModeConfig(showRuntimeToggle = false))
            setContainerShooterMode(true)
            setShowTouchscreenControls(true)
        }
        fun event(action: Int, time: Long, x: Float, y: Float) {
            val ev = MotionEvent.obtain(0L, time, action, x, y, 0)
            try {
                controls.onTouchEvent(ev)
            } finally {
                ev.recycle()
            }
        }
        val hold = ShooterQuadrantInput.landscapeMouseHoldMillis()
        // Center of the screen is outside the lower corner shooter sectors.
        event(MotionEvent.ACTION_DOWN, 0, 400f, 180f)
        event(MotionEvent.ACTION_MOVE, hold, 400f, 180f)
        event(MotionEvent.ACTION_MOVE, hold + 10, 480f, 180f)
        verify(atLeast = 1) { padServer.injectPointerMoveDelta(any(), any()) }
        verify(exactly = 1) { padServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        assertTrue(hints.contains(true))
        event(MotionEvent.ACTION_UP, hold + 20, 480f, 180f)
        verify(exactly = 1) { padServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT) }
    }
}
