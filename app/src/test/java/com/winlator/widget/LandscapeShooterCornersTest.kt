package com.winlator.widget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LandscapeShooterCornersTest {
    @Test fun defaultHalfShortSideCoversLowerCornersOnly() {
        val w = 2000
        val h = 1000 // short side 1000 → radius 500
        assertTrue(LandscapeShooterCorners.contains(100f, 900f, w, h, true, 0.5f))
        assertTrue(LandscapeShooterCorners.contains(1900f, 900f, w, h, false, 0.5f))
        assertFalse(LandscapeShooterCorners.contains(100f, 900f, w, h, false, 0.5f)) // wrong corner
        assertFalse(LandscapeShooterCorners.contains(1000f, 500f, w, h, true, 0.5f)) // center
        assertFalse(LandscapeShooterCorners.contains(100f, 100f, w, h, true, 0.5f)) // upper left
    }

    @Test fun smallerRadiusTightensTheFan() {
        val w = 2000
        val h = 1000
        assertTrue(LandscapeShooterCorners.contains(50f, 980f, w, h, true, 0.2f))
        assertFalse(LandscapeShooterCorners.contains(300f, 800f, w, h, true, 0.2f))
    }
}
