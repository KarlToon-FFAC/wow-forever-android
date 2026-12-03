package com.winlator.xserver

import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XServerPointerMotionLockTest {
    /** The real lock and delta methods on an XServer without its native parts. */
    private val xServer = mockk<XServer>().also {
        every { it.setPointerMotionLocked(any()) } answers { callOriginal() }
        every { it.isPointerMotionLocked() } answers { callOriginal() }
        every { it.injectPointerMoveDelta(any(), any()) } answers { callOriginal() }
    }

    @Test fun lockedPointerDropsDeltasBeforeTouchingAnyInputPath() {
        assertFalse(xServer.isPointerMotionLocked)
        xServer.setPointerMotionLocked(true)
        assertTrue(xServer.isPointerMotionLocked)
        // Gyro or touchpad mid-click: returns at once (an unmocked pointer, lock or WinHandler would throw).
        xServer.injectPointerMoveDelta(12, -5)
        xServer.setPointerMotionLocked(false)
        assertFalse(xServer.isPointerMotionLocked)
    }

    @Test fun lockExpiresOnItsOwn() {
        xServer.setPointerMotionLocked(true)
        XServer::class.java.getDeclaredField("pointerMotionLockUntil").apply { isAccessible = true }
            .setLong(xServer, System.nanoTime() / 1_000_000L - 1)
        assertFalse("a lost unlock cannot strand the pointer", xServer.isPointerMotionLocked)
        assertTrue(XServer.MAX_POINTER_MOTION_LOCK_MS in 1000..3000)
    }
}
