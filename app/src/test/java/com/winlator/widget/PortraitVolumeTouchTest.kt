package com.winlator.widget

import android.content.Context
import android.view.MotionEvent
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.winlator.inputcontrols.ControlLayer
import com.winlator.xserver.Pointer
import com.winlator.xserver.ScreenInfo
import com.winlator.xserver.XServer
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class PortraitVolumeTouchTest {
    private val server = mockk<XServer>(relaxed = true)
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val view = run {
        ReflectionHelpers.setField(server, "screenInfo", ScreenInfo(400, 400))
        TouchpadView(context, server, false).apply { layout(0, 0, 400, 400) }
    }

    private fun touch(action: Int, y: Float) {
        val event = MotionEvent.obtain(0, 1, action, 100f, y, 0)
        try { view.onTouchEvent(event) } finally { event.recycle() }
    }

    private fun portraitTouch(action: Int, time: Long, y: Float) {
        val event = MotionEvent.obtain(0, time, action, 100f, y, 0)
        try { view.onTouchEvent(event) } finally { event.recycle() }
    }

    @Test fun portraitEarlySwipeRemainsPointerOnlyEvenWhenItsFirstMoveIsBatched() {
        view.setTouchscreenMode(true)
        view.setPortraitHoldDragEnabled(true)
        val hold = ShooterQuadrantInput.portraitMouseHoldMillis()
        portraitTouch(MotionEvent.ACTION_DOWN, 0, 50f)
        val move = MotionEvent.obtain(0, hold - 1, MotionEvent.ACTION_MOVE, 100f, 120f, 0)
        move.addBatch(hold + 100, 100f, 170f, 1f, 1f, 0)
        try { view.onTouchEvent(move) } finally { move.recycle() }
        portraitTouch(MotionEvent.ACTION_UP, hold + 200, 180f)
        verify { server.injectPointerMove(100, (180f - 2f * context.resources.displayMetrics.density).toInt()) }
        verify(exactly = 0) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
    }

    @Test fun portraitHoldDragsFromTouchDownAndReleasesOnLiftOrPinchCancel() {
        view.setTouchscreenMode(true)
        view.setPortraitHoldDragEnabled(true)
        val hold = ShooterQuadrantInput.portraitMouseHoldMillis()
        for (end in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) {
            portraitTouch(MotionEvent.ACTION_DOWN, 0, 50f)
            portraitTouch(MotionEvent.ACTION_MOVE, hold, 120f)
            portraitTouch(end, hold + 10, 125f)
        }
        verify(exactly = 2) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        verify(exactly = 2) { server.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT) }
    }

    @Test fun portraitHoldShowsReadyBeforeMouseDownAndClearsOnCancel() {
        view.setTouchscreenMode(true)
        view.setPortraitHoldDragEnabled(true)
        val hints = mutableListOf<Pair<Pointer.Button?, Boolean>>()
        view.setPortraitMouseHoldListener { button, held -> hints += button to held }
        val start = SystemClock.uptimeMillis()
        val hold = ShooterQuadrantInput.portraitMouseHoldMillis()
        portraitTouch(MotionEvent.ACTION_DOWN, start, 50f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(hold - 1))
        assertEquals(emptyList<Pair<Pointer.Button?, Boolean>>(), hints)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
        assertEquals(Pointer.Button.BUTTON_LEFT to false, hints.last())
        verify(exactly = 0) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        portraitTouch(MotionEvent.ACTION_MOVE, start + hold, 120f)
        assertEquals(Pointer.Button.BUTTON_LEFT to true, hints.last())
        portraitTouch(MotionEvent.ACTION_CANCEL, start + hold, 120f)
        assertEquals(null to false, hints.last())
    }

    @Test fun portraitQuickTapClicksButAStationaryHoldDoesNot() {
        view.setTouchscreenMode(true)
        view.setPortraitHoldDragEnabled(true)
        portraitTouch(MotionEvent.ACTION_DOWN, 0, 50f)
        portraitTouch(MotionEvent.ACTION_UP, 100, 50f)
        view.cancelTouchInput()
        portraitTouch(MotionEvent.ACTION_DOWN, 200, 50f)
        portraitTouch(MotionEvent.ACTION_UP, 200 + ShooterQuadrantInput.portraitMouseHoldMillis(), 50f)
        verify(exactly = 1) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        verify(exactly = 1) { server.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT) }
    }

    @Test
    fun volumeUpTapsUseTheHitPointAndReleasingTheKeyCancelsAnUnfinishedTap() {
        view.setVolumeTouchLayer(ControlLayer.A)
        touch(MotionEvent.ACTION_DOWN, 120f)
        touch(MotionEvent.ACTION_UP, 120f)
        view.cancelTouchInput()
        verify(exactly = 1) { server.injectPointerMove(100, 120) }
        touch(MotionEvent.ACTION_DOWN, 120f)
        view.setVolumeTouchLayer(ControlLayer.BASE)
        touch(MotionEvent.ACTION_UP, 120f)
        verify(exactly = 1) { server.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT) }
        verify(exactly = 1) { server.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT) }
        verify(exactly = 0) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
    }

    @Test
    fun releasingVolumeDuringRightDragEndsTheMouseHoldWithoutAnotherClick() {
        view.setVolumeTouchLayer(ControlLayer.A)
        touch(MotionEvent.ACTION_DOWN, 120f)
        touch(MotionEvent.ACTION_MOVE, 180f)
        view.setVolumeTouchLayer(ControlLayer.BASE)
        touch(MotionEvent.ACTION_UP, 190f)
        verify(exactly = 1) { server.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT) }
        verify(exactly = 1) { server.injectPointerMoveDelta(0, 60) }
        verify(exactly = 1) { server.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT) }
    }

    @Test
    fun aWheelSwipeProducesTicksInBothDirectionsWithoutAnyClick() {
        val step = context.resources.displayMetrics.density * 14f
        view.setVolumeTouchLayer(ControlLayer.B)
        touch(MotionEvent.ACTION_DOWN, 200f)
        touch(MotionEvent.ACTION_MOVE, 200f - step * 1.5f)
        verify(exactly = 1) { server.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_DOWN) }
        touch(MotionEvent.ACTION_MOVE, 200f - step * 2.5f)
        touch(MotionEvent.ACTION_UP, 200f)
        verify(exactly = 2) { server.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_UP) }
        verify(exactly = 2) { server.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_DOWN) }
        verify(exactly = 0) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        verify(exactly = 0) { server.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT) }
    }

    @Test fun threeFingerWheelCanUseTheOriginalDirection() {
        view.setSwipeWheelReversed(false)
        view.sendWheelAt(50f, 50f, -1)
        verify(exactly = 1) { server.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_DOWN) }
        view.setSwipeWheelReversed(true)
        view.sendWheelAt(50f, 50f, -1)
        verify(exactly = 1) { server.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_UP) }
    }

    @Test fun hiddenLayoutCanTapHudAndOverrideItWithTheVolumeKey() {
        view.setHudDirectTouch(true)
        touch(MotionEvent.ACTION_DOWN, 320f)
        touch(MotionEvent.ACTION_UP, 320f)
        view.cancelTouchInput()
        verify(exactly = 1) { server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        view.setVolumeTouchLayer(ControlLayer.A)
        touch(MotionEvent.ACTION_DOWN, 320f)
        touch(MotionEvent.ACTION_UP, 320f)
        verify(exactly = 1) { server.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT) }
    }
}
