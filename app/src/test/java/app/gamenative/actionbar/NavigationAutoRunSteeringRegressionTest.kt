package app.gamenative.actionbar

import androidx.collection.ArraySet
import com.winlator.winhandler.MouseEventFlags
import com.winlator.xserver.Keyboard
import com.winlator.xserver.Pointer
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.nio.IntBuffer
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class NavigationAutoRunSteeringRegressionTest {
    private val palette = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF)
    private val kindRgb = intArrayOf(0x000000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF0000, 0x00FFFF, 0xFF00FF, 0xFFFFFF)

    private class FakeWin32Input(
        override var isConnected: Boolean = true,
        override var heldMouseButtons: Int = 0,
        override var stickIdleMs: Long = Long.MAX_VALUE,
    ) : NavigationAutoRun.Win32Input {
        val moves = mutableListOf<Pair<Int, Int>>()
        override fun sendMouseMove(dx: Int, dy: Int) { moves += dx to dy }
    }

    @After fun tearDown() {
        NavigationAutoRun.resetForTest()
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun frameWith(seq: Int, kind: Int, width: Int = 128, height: Int = 16): IntBuffer {
        val pixels = IntArray(width * height)
        val v = seq - 1
        val d1 = v / 6
        val d2 = v % 6
        val check = (d1 + d2 + kind) % 6
        val colors = intArrayOf(0x00FFFF, 0xFF0000, 0xFFFFFF, 0xFF00FF, kindRgb[kind], palette[d1], palette[d2], palette[check])
        val ox = width - 18
        for (y in 1..2) for (i in colors.indices) NavRequestWire.paintCell1x1(pixels, width, ox, y, i, colors[i])
        return IntBuffer.wrap(pixels)
    }

    private fun mockServer(
        x11Right: Boolean = false,
        winHeld: Int = 0,
        relMouse: Boolean = false,
        winConnected: Boolean = true,
    ): Pair<XServer, FakeWin32Input> {
        val pointer = mockk<Pointer>(relaxed = true)
        every { pointer.isButtonPressed(Pointer.Button.BUTTON_RIGHT) } returns x11Right
        val keyboard = mockk<Keyboard>(relaxed = true)
        every { keyboard.pressedKeys } returns ArraySet()
        val fakeWin32 = FakeWin32Input(isConnected = winConnected, heldMouseButtons = winHeld)
        val xServer = mockk<XServer>(relaxed = true)
        XServer::class.java.getDeclaredField("pointer").apply { isAccessible = true }.set(xServer, pointer)
        XServer::class.java.getDeclaredField("keyboard").apply { isAccessible = true }.set(xServer, keyboard)
        every { xServer.isRelativeMouseMovement } returns relMouse
        every { xServer.isPointerMotionLocked } returns false
        NavigationAutoRun.win32InputFactory = { fakeWin32 }
        return xServer to fakeWin32
    }

    @Test
    fun lookRequestWithoutRightButtonHeldFallsBackToArrowKeyInsteadOfZeroDegreeMouseMove() {
        val (xServer, fakeWin32) = mockServer(x11Right = false, winHeld = 0, relMouse = true, winConnected = true)
        NavigationAutoRun.attachServer(xServer)

        NavigationAutoRun.consumePixels(frameWith(1, NavRequestWire.KIND_LOOK_LEFT), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        verify(exactly = 1) { xServer.injectKeyPress(XKeycode.KEY_LEFT, 0, false) }
        assertTrue(fakeWin32.moves.isEmpty())
        verify(exactly = 0) { xServer.injectPointerMoveDelta(any(), any()) }

        NavigationAutoRun.consumePixels(frameWith(2, NavRequestWire.KIND_IDLE), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        verify(exactly = 1) { xServer.injectKeyRelease(XKeycode.KEY_LEFT) }

        val diag = NavigationAutoRun.dumpDiagnostics()
        assertTrue(diag.contains("LOOK_FALLBACK_KEY"))
        assertTrue(diag.contains("KEY_DOWN"))
        assertTrue(diag.contains("KEY_UP"))
    }

    @Test
    fun lookRequestWithWin32RightMouseHeldSteersViaWinHandlerRelativeMoveWithoutArrowKey() {
        val now = 10_000L
        NavigationAutoRun.clock = { now }
        val (xServer, fakeWin32) = mockServer(
            x11Right = false,
            winHeld = MouseEventFlags.RIGHTDOWN,
            relMouse = true,
            winConnected = true,
        )
        NavigationAutoRun.attachServer(xServer)

        NavigationAutoRun.consumePixels(frameWith(1, NavRequestWire.KIND_LOOK_RIGHT), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertEquals(listOf(22 to 0), fakeWin32.moves)
        verify(exactly = 0) { xServer.injectKeyPress(XKeycode.KEY_RIGHT, 0, false) }
    }

    @Test
    fun turnRequestWithX11RightMouseHeldSteersViaPointerDeltaWithoutArrowKey() {
        val now = 20_000L
        NavigationAutoRun.clock = { now }
        val (xServer, fakeWin32) = mockServer(
            x11Right = true,
            winHeld = 0,
            relMouse = false,
            winConnected = true,
        )
        NavigationAutoRun.attachServer(xServer)

        NavigationAutoRun.consumePixels(frameWith(1, NavRequestWire.KIND_TURN_LEFT), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        verify(exactly = 1) { xServer.injectPointerMoveDelta(-22, 0) }
        assertTrue(fakeWin32.moves.isEmpty())
        verify(exactly = 0) { xServer.injectKeyPress(XKeycode.KEY_LEFT, 0, false) }
    }

    @Test
    fun turnSwitchAutorunAndWatchdogAlwaysReleaseHeldTurnKeysCleanly() {
        val (xServer, _) = mockServer(x11Right = false, winHeld = 0)
        NavigationAutoRun.attachServer(xServer)

        // Repeated TURN_LEFT presses KEY_LEFT only once.
        NavigationAutoRun.consumePixels(frameWith(1, NavRequestWire.KIND_TURN_LEFT), 128, 16, 128)
        NavigationAutoRun.consumePixels(frameWith(2, NavRequestWire.KIND_TURN_LEFT), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        verify(exactly = 1) { xServer.injectKeyPress(XKeycode.KEY_LEFT, 0, false) }

        // Switching to TURN_RIGHT releases KEY_LEFT and presses KEY_RIGHT.
        NavigationAutoRun.consumePixels(frameWith(3, NavRequestWire.KIND_TURN_RIGHT), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        verify(exactly = 1) { xServer.injectKeyRelease(XKeycode.KEY_LEFT) }
        verify(exactly = 1) { xServer.injectKeyPress(XKeycode.KEY_RIGHT, 0, false) }

        // Watchdog releases KEY_RIGHT automatically after 250ms with no new frame.
        shadowOf(android.os.Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
        verify(exactly = 1) { xServer.injectKeyRelease(XKeycode.KEY_RIGHT) }

        // KIND_AUTORUN deduplicates by seq and taps F11 once.
        NavigationAutoRun.consumePixels(frameWith(4, NavRequestWire.KIND_AUTORUN), 128, 16, 128)
        NavigationAutoRun.consumePixels(frameWith(4, NavRequestWire.KIND_AUTORUN), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        verify(exactly = 1) { xServer.injectKeyPress(XKeycode.KEY_F11, 0, false) }
        verify(exactly = 1) { xServer.injectKeyRelease(XKeycode.KEY_F11) }

        // Intervening TURN frames clear lastSeq so a corner ALIGN pause -> turn -> resume
        // never drops KIND_AUTORUN even if navSeq (1..35) wraps back to the same sequence number.
        NavigationAutoRun.consumePixels(frameWith(5, NavRequestWire.KIND_TURN_LEFT), 128, 16, 128)
        NavigationAutoRun.consumePixels(frameWith(4, NavRequestWire.KIND_AUTORUN), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        verify(exactly = 2) { xServer.injectKeyPress(XKeycode.KEY_F11, 0, false) }
        verify(exactly = 2) { xServer.injectKeyRelease(XKeycode.KEY_F11) }
    }

    @Test
    fun pressingNavigationButtonWhileSteeringReleasesHeldTurnKeyAndInjectsToggleChord() {
        var now = 5_000L
        NavigationAutoRun.clock = { now }
        val (xServer, _) = mockServer(x11Right = false, winHeld = 0)
        NavigationAutoRun.attachServer(xServer)

        // Active navigation holds KEY_LEFT while steering.
        NavigationAutoRun.consumePixels(frameWith(1, NavRequestWire.KIND_TURN_LEFT), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        verify(exactly = 1) { xServer.injectKeyPress(XKeycode.KEY_LEFT, 0, false) }

        // User taps the "导航" button again to stop navigation.
        now += 500L
        assertTrue(NavigationAutoRun.handle(com.winlator.inputcontrols.Binding.NAVIGATION_AUTO_RUN, true))
        verify(exactly = 1) { xServer.injectKeyRelease(XKeycode.KEY_LEFT) }
        verify(exactly = 1) { xServer.injectKeyPress(XKeycode.KEY_F12, 0, false) }
        verify(exactly = 1) { xServer.injectKeyRelease(XKeycode.KEY_F12) }
    }

    @Test
    fun obstacleJumpRequestReleasesHeldTurnAndTapsJumpChordOncePerSequence() {
        val (xServer, _) = mockServer(x11Right = false, winHeld = 0)
        NavigationAutoRun.attachServer(xServer)

        NavigationAutoRun.consumePixels(frameWith(1, NavRequestWire.KIND_TURN_RIGHT), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        verify(exactly = 1) { xServer.injectKeyPress(XKeycode.KEY_RIGHT, 0, false) }

        NavigationAutoRun.consumePixels(frameWith(2, NavRequestWire.KIND_JUMP), 128, 16, 128)
        NavigationAutoRun.consumePixels(frameWith(2, NavRequestWire.KIND_JUMP), 128, 16, 128)
        shadowOf(android.os.Looper.getMainLooper()).idle()

        verify(exactly = 1) { xServer.injectKeyRelease(XKeycode.KEY_RIGHT) }
        verify(exactly = 1) { xServer.injectKeyPress(XKeycode.KEY_F10, 0, false) }
        verify(exactly = 1) { xServer.injectKeyRelease(XKeycode.KEY_F10) }
    }
}
