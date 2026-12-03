package app.gamenative.actionbar

import com.winlator.winhandler.MouseEventFlags
import com.winlator.xserver.Pointer
import com.winlator.xserver.XServer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XServerPointerTest {
    private class FakeWin32 : XServerPointer.Win32Mouse {
        override var connected = true
        override var heldButtons = 0
        val sent = mutableListOf<Triple<Int, Int, Int>>()
        override fun send(flags: Int, dx: Int, dy: Int) { sent += Triple(flags, dx, dy) }
    }

    private val xServer = mockk<XServer>(relaxed = true)
    private val pointer = Pointer(xServer)
    private val win32 = FakeWin32()

    init {
        XServer::class.java.getDeclaredField("pointer").apply { isAccessible = true }.set(xServer, pointer)
        pointer.setX(640); pointer.setY(360)
    }

    private fun device() = XServerPointer(xServer, win32 = { win32 }, sticks = { null })

    @Test fun x11PathWarpsAndClicksThroughTheXServer() {
        every { xServer.isRelativeMouseMovement } returns false
        val device = device()
        assertTrue(device.usable)
        device.moveTo(300, 210); device.press(NameplateClickButton.LEFT); device.release(NameplateClickButton.LEFT)
        verify { xServer.injectPointerMove(300, 210) }
        verify { xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT) }
        verify { xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT) }
        device.press(NameplateClickButton.RIGHT); device.release(NameplateClickButton.RIGHT)
        verify { xServer.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT) }
        verify { xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT) }
        assertTrue(win32.sent.isEmpty())
        pointer.setButton(Pointer.Button.BUTTON_RIGHT, true)
        assertFalse("camera drag in progress", device.usable)
    }

    /** Shooter mode with Win32 relative mouse input used to make every click job end at once. */
    @Test fun win32RelativeInputIsClickedWithDeltasAndWin32Buttons() {
        every { xServer.isRelativeMouseMovement } returns true
        val device = device()
        assertTrue(device.usable)
        device.moveTo(300, 210)
        device.press(NameplateClickButton.LEFT); device.release(NameplateClickButton.LEFT)
        // No cursor report arrived yet: the way back counts from where the first move was going.
        device.moveTo(640, 360)
        assertEquals(listOf(
            Triple(MouseEventFlags.MOVE, -340, -150),
            Triple(MouseEventFlags.LEFTDOWN, 0, 0),
            Triple(MouseEventFlags.LEFTUP, 0, 0),
            Triple(MouseEventFlags.MOVE, 340, 150),
        ), win32.sent)
        verify(exactly = 0) { xServer.injectPointerMove(any(), any()) }
        verify(exactly = 0) { xServer.injectPointerButtonPress(any()) }
    }

    /** Right clicks (select and attack / interact) go through the Win32 right-button flags in relative mode. */
    @Test fun win32RelativeRightClickUsesTheRightButtonFlags() {
        every { xServer.isRelativeMouseMovement } returns true
        val device = device()
        device.moveTo(300, 210)
        device.press(NameplateClickButton.RIGHT); device.release(NameplateClickButton.RIGHT)
        assertEquals(listOf(
            Triple(MouseEventFlags.MOVE, -340, -150),
            Triple(MouseEventFlags.RIGHTDOWN, 0, 0),
            Triple(MouseEventFlags.RIGHTUP, 0, 0),
        ), win32.sent)
        verify(exactly = 0) { xServer.injectPointerButtonPress(any()) }
    }

    @Test fun win32RelativeMoveUsesTheReportedCursor() {
        every { xServer.isRelativeMouseMovement } returns true
        val device = device()
        device.moveTo(300, 210)
        pointer.setX(310); pointer.setY(200)          // CURSOR_POS_FEEDBACK
        device.moveTo(300, 210)
        assertEquals(Triple(MouseEventFlags.MOVE, -10, 10), win32.sent.last())
    }

    @Test fun win32RelativeInputWithAHeldButtonOrNoConnectionIsNotUsable() {
        every { xServer.isRelativeMouseMovement } returns true
        win32.heldButtons = MouseEventFlags.RIGHTDOWN
        assertFalse(device().usable)
        win32.heldButtons = 0
        win32.connected = false
        assertFalse(device().usable)
        assertFalse(XServerPointer(xServer, win32 = { null }, sticks = { null }).usable)
    }

    @Test fun sticksAreHeldThroughTheWinHandlerAndRelativeMovesReportOnlyOnceEchoed() {
        val holds = mutableListOf<Boolean>()
        val sticks = object : XServerPointer.Sticks {
            override fun hold(held: Boolean) { holds += held }
            override val idleMs = 120L
        }
        every { xServer.isRelativeMouseMovement } returns true
        val device = XServerPointer(xServer, { win32 }, { sticks })
        device.holdSticks(true); device.holdSticks(false)
        assertEquals(listOf(true, false), holds)
        assertEquals(120L, device.stickIdleMs())
        assertEquals(ActionBarSync.ScreenPoint(640, 360), device.reported())
        device.moveTo(300, 210)
        assertEquals("no cursor report yet", null, device.reported())
        pointer.setX(300); pointer.setY(210)
        assertEquals(ActionBarSync.ScreenPoint(300, 210), device.reported())
        // X11 moves are synchronous: the pointer is always the truth.
        every { xServer.isRelativeMouseMovement } returns false
        device.moveTo(500, 400)
        assertEquals(device.position(), device.reported())
    }
}
