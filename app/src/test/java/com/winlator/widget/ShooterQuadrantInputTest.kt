package com.winlator.widget

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import app.gamenative.data.QuadrantMouseHold
import app.gamenative.data.QuadrantDrag
import app.gamenative.data.ShooterModeConfig
import app.gamenative.data.ShooterQuadrant
import com.winlator.xserver.Pointer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class ShooterQuadrantInputTest {
    @Test fun assignsCartesianQuadrantsAndSavesEachBinding() {
        assertEquals(listOf(0,1,2,3), listOf(75f to 25f,25f to 25f,25f to 75f,75f to 75f).map {
            ShooterQuadrantInput.index(it.first, it.second, 100, 100)
        })
        val config = ShooterModeConfig(quadrantsEnabled = true, quadrantGuides = false,
            quadrants = ShooterQuadrant.defaults.mapIndexed { i,q -> if (i == 2) q.copy(drag = QuadrantDrag.HOLD_KEY, held = "KEY_SPACE") else q })
        assertEquals(config, ShooterModeConfig.fromJson(config.toJson()))
        assertFalse(ShooterModeConfig.fromJson("{}").quadrantsEnabled)
    }

    @Test fun secondQuadrantWaitsForHoldBeforeChoosingLeftDrag() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = mock<InputControlsView>()
        val pad = mock<TouchpadView>()
        whenever(view.context).thenReturn(context)
        whenever(view.resources).thenReturn(context.resources)
        whenever(view.touchpadView).thenReturn(pad)
        val router = ShooterQuadrantInput(view)
        val hold = maxOf(700L, android.view.ViewConfiguration.getLongPressTimeout().toLong())
        val old = ShooterQuadrant.read(org.json.JSONArray("""[{},{"drag":"POINTER"}]"""))
        assertEquals(QuadrantMouseHold.LEFT, old[1].mouseHold)
        assertEquals(QuadrantMouseHold.RIGHT, old[0].mouseHold)
        router.down(3, 10f, 10f, 0, 1, old[1], true)
        router.move(3, 60f, 10f, hold - 1)
        router.move(3, 80f, 10f, hold + 40)
        router.finish(3, 80f, 10f, hold + 70, false)
        verify(pad, never()).sendMouseButton(any(), any())
        clearInvocations(pad)
        router.down(5, 10f, 10f, 0, 1, old[1], true)
        router.move(5, 11f, 10f, hold - 10)
        router.move(5, 60f, 10f, hold)
        router.move(5, 70f, 20f, hold + 20)
        router.cancel()
        inOrder(pad) {
            verify(pad).sendMouseButton(Pointer.Button.BUTTON_LEFT, true)
            verify(pad).movePointerFromLookThrough(50f, 0f)
            verify(pad).movePointerFromLookThrough(10f, 10f)
            verify(pad).sendMouseButton(Pointer.Button.BUTTON_LEFT, false)
        }
        clearInvocations(pad)
        router.down(6, 10f, 10f, 0, 1, old[1], true)
        router.finish(6, 10f, 10f, hold + 500, false)
        org.mockito.Mockito.verifyNoInteractions(pad)
    }

    @Test fun upperMouseDragsChooseOnceAtTheThresholdAndReleaseOnLift() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = mock<InputControlsView>()
        val pad = mock<TouchpadView>()
        whenever(view.context).thenReturn(context)
        whenever(view.resources).thenReturn(context.resources)
        whenever(view.touchpadView).thenReturn(pad)
        val router = ShooterQuadrantInput(view)
        val hold = maxOf(700L, android.view.ViewConfiguration.getLongPressTimeout().toLong())
        for (i in 0..1) {
            val button = if (i == 0) Pointer.Button.BUTTON_RIGHT else Pointer.Button.BUTTON_LEFT
            val explicit = if (i == 0) QuadrantDrag.RIGHT_DRAG else QuadrantDrag.LEFT_DRAG
            for (config in listOf(ShooterQuadrant.defaults[i], ShooterQuadrant.defaults[i].copy(drag = explicit))) {
                clearInvocations(pad)
                router.down(1, 0f, 0f, 0, i, config, true)
                router.move(1, 80f, 0f, hold - 1)
                router.finish(1, 100f, 0f, hold + 200, false)
                verify(pad, never()).sendMouseButton(any(), any())
                router.down(1, 0f, 0f, 0, i, config, true)
                router.move(1, 80f, 0f, hold)
                router.finish(1, 80f, 0f, hold + 100, false)
                verify(pad).sendMouseButton(button, true)
                verify(pad).sendMouseButton(button, false)
            }
        }
    }

    @Test fun portraitRightHoldShowsReadyAndFiltersMovementUntilRelease() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = mock<InputControlsView>()
        val pad = mock<TouchpadView>()
        whenever(view.context).thenReturn(context)
        whenever(view.resources).thenReturn(context.resources)
        whenever(view.touchpadView).thenReturn(pad)
        val router = ShooterQuadrantInput(view)
        val hints = mutableListOf<Pair<Pointer.Button?, Boolean>>()
        router.setPortraitMouseHoldListener { button, held -> hints += button to held }

        val start = SystemClock.uptimeMillis()
        val hold = ShooterQuadrantInput.portraitMouseHoldMillis()
        val radius = 2f * context.resources.displayMetrics.density
        router.down(1, 0f, 0f, start, 0, ShooterQuadrant.defaults[0], true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(hold))
        assertEquals(Pointer.Button.BUTTON_RIGHT to false, hints.last())
        verify(pad, never()).sendMouseButton(any(), any())

        router.move(1, 80f, 0f, start + hold)
        assertEquals(Pointer.Button.BUTTON_RIGHT to true, hints.last())
        router.move(1, 80f - radius, radius / 2f, start + hold + 10)
        verify(pad).movePointerFromTouchpad(eq(80f - radius), eq(0f), any())
        verify(pad, times(1)).movePointerFromTouchpad(any(), any(), any())
        router.cancel()
        assertEquals(null to false, hints.last())
        verify(pad).sendMouseButton(Pointer.Button.BUTTON_RIGHT, false)
    }

    @Test fun quadrantFourThumbTapNeverStartsTheStickOrSendsMovementWithJump() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = mock<InputControlsView>()
        whenever(view.context).thenReturn(context)
        whenever(view.resources).thenReturn(context.resources)
        val router = ShooterQuadrantInput(view)
        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        val config = ShooterQuadrant.defaults[3].copy(tap = "KEY_SPACE")
        router.down(7, 300f, 300f, 100, 3, config, true)
        router.move(7, 300f + slop * 1.5f, 300f, 135)
        router.finish(7, 300f, 300f, 185, false)
        verify(view, never()).startRightJoystickPointer(any(), any(), any())
        verify(view, never()).startShooterJoystickPointer(any(), any(), any())
        verify(view).pulseZoneTap(com.winlator.inputcontrols.Binding.KEY_SPACE)
        verify(view, never()).releaseRightJoystick()
        router.down(7, 300f, 300f, 200, 3, config, true)
        router.move(7, 650f, 300f, 240)
        router.finish(7, 650f, 300f, 280, false)
        verify(view).startRightJoystickPointer(7, 300f, 300f)
        verify(view, times(1)).pulseZoneTap(com.winlator.inputcontrols.Binding.KEY_SPACE)
    }

    @Test fun dragAcrossBoundaryDoesNotClickAndCancellationReleasesOnlyItsButton() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = mock<InputControlsView>()
        val pad = mock<TouchpadView>()
        whenever(view.context).thenReturn(context)
        whenever(view.resources).thenReturn(context.resources)
        whenever(view.touchpadView).thenReturn(pad)
        val router = ShooterQuadrantInput(view)
        router.down(0, 90f, 10f, 0, 2, ShooterQuadrant("MOUSE_RIGHT_BUTTON", QuadrantDrag.LEFT_DRAG), true)
        router.move(0, 35f, 80f, 30)
        router.cancel()
        inOrder(pad) {
            verify(pad).sendMouseButton(Pointer.Button.BUTTON_LEFT, true)
            verify(pad).movePointerFromLookThrough(-55f, 70f)
            verify(pad).sendMouseButton(Pointer.Button.BUTTON_LEFT, false)
        }
        verify(pad, never()).sendMouseButton(Pointer.Button.BUTTON_RIGHT, true)
        router.down(1, 85f, 12f, 300, 0, ShooterQuadrant.defaults[0], true)
        router.finish(1, 85f, 12f, 390, false)
        verify(pad).sendMouseButton(Pointer.Button.BUTTON_RIGHT, true)
        verify(pad).sendMouseButton(Pointer.Button.BUTTON_RIGHT, false)
        router.down(0, 85f, 12f, 400, 0, ShooterQuadrant.defaults[0], true)
        router.suppressPendingTaps()
        router.finish(0, 85f, 12f, 450, false)
        router.down(1, 85f, 12f, 460, 0, ShooterQuadrant.defaults[0], false)
        router.finish(1, 85f, 12f, 490, false)
        verify(pad, times(1)).sendMouseButton(Pointer.Button.BUTTON_RIGHT, true)
        assertFalse(router.active())
    }
}
