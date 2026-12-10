package com.winlator.xserver

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenInfoResizeTest {
    @Test fun setSize_updatesInPlace() {
        val info = ScreenInfo(1152, 1152)
        info.setSize(1920, 1080)
        assertEquals(1920.toShort(), info.width)
        assertEquals(1080.toShort(), info.height)
        assertEquals("1920x1080", info.toString())
    }
}
