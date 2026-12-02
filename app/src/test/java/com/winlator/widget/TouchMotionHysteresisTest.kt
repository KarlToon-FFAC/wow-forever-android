package com.winlator.widget

import com.winlator.math.TouchMotionHysteresis
import org.junit.Assert.assertEquals
import org.junit.Test

class TouchMotionHysteresisTest {
    @Test fun suppressesJitterAndKeepsSlowMotionAcrossSamples() {
        val filter = TouchMotionHysteresis(2f)
        filter.reset(50f, 50f)
        filter.update(52f, 48f)
        filter.update(49f, 51f)
        assertEquals(50f, filter.x, .001f)
        assertEquals(50f, filter.y, .001f)

        for (x in 51..60) filter.update(x.toFloat(), 50f)
        assertEquals(56f, filter.x, .001f)
        filter.update(59f, 51f)
        assertEquals(56f, filter.x, .001f)
        assertEquals(50f, filter.y, .001f)

        filter.reset(10f, 15f)
        filter.update(11f, 14f)
        assertEquals(10f, filter.x, .001f)
        assertEquals(15f, filter.y, .001f)
    }
}
