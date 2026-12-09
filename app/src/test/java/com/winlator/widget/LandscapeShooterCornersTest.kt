package com.winlator.widget

import app.gamenative.data.LandscapeJoystickRect
import app.gamenative.data.ShooterModeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LandscapeShooterCornersTest {
    @Test
    fun migratedRadiusBecomesBottomCornerSquare() {
        val w = 2000
        val h = 1000 // short side 1000 → R = 500
        val left = LandscapeShooterCorners.fromRadius(w, h, true, 0.5f)
        val right = LandscapeShooterCorners.fromRadius(w, h, false, 0.5f)
        assertEquals(0f, left.left, 0.01f)
        assertEquals(500f, left.top, 0.01f)
        assertEquals(500f, left.right, 0.01f)
        assertEquals(1000f, left.bottom, 0.01f)
        assertEquals(1500f, right.left, 0.01f)
        assertEquals(500f, right.top, 0.01f)
        assertEquals(2000f, right.right, 0.01f)
        assertEquals(1000f, right.bottom, 0.01f)
    }

    @Test
    fun rectangleHitInsteadOfSector() {
        val w = 2000
        val h = 1000
        // Point inside the axis-aligned square but outside the old quarter-circle sector.
        // Sector of R=500 from (0,1000): hypot(400,400)=565 > 500 → was a miss.
        // Square [0,500]-[500,1000] contains (400,600).
        val left = LandscapeShooterCorners.fromRadius(w, h, true, 0.5f)
        assertTrue(LandscapeShooterCorners.contains(400f, 600f, left))
        assertFalse(LandscapeShooterCorners.contains(1000f, 500f, left)) // center
        assertFalse(LandscapeShooterCorners.contains(100f, 100f, left)) // upper left
        val right = LandscapeShooterCorners.fromRadius(w, h, false, 0.5f)
        assertTrue(LandscapeShooterCorners.contains(1600f, 600f, right))
        assertFalse(LandscapeShooterCorners.contains(400f, 600f, right))
    }

    @Test
    fun outsidePassesThrough() {
        val config = ShooterModeConfig(
            landscapeLeftJoystickRect = LandscapeJoystickRect(0f, 0.5f, 0.25f, 1f),
            landscapeRightJoystickRect = LandscapeJoystickRect(0.75f, 0.5f, 1f, 1f),
        )
        val left = LandscapeShooterCorners.resolve(2000, 1000, true, config)
        val right = LandscapeShooterCorners.resolve(2000, 1000, false, config)
        assertFalse(LandscapeShooterCorners.contains(1000f, 500f, left))
        assertFalse(LandscapeShooterCorners.contains(1000f, 500f, right))
    }

    @Test
    fun leftOnlyDisablesRightCapture() {
        val config = ShooterModeConfig(
            landscapeJoystickSides = ShooterModeConfig.JOYSTICK_SIDES_LEFT,
            landscapeLeftJoystickRect = LandscapeJoystickRect(0f, 0.5f, 0.25f, 1f),
            landscapeRightJoystickRect = LandscapeJoystickRect(0.75f, 0.5f, 1f, 1f),
        )
        assertTrue(LandscapeShooterCorners.sideEnabled(true, config))
        assertFalse(LandscapeShooterCorners.sideEnabled(false, config))
    }

    @Test
    fun rightOnlyDisablesLeftCapture() {
        val config = ShooterModeConfig(
            landscapeJoystickSides = ShooterModeConfig.JOYSTICK_SIDES_RIGHT,
        )
        assertFalse(LandscapeShooterCorners.sideEnabled(true, config))
        assertTrue(LandscapeShooterCorners.sideEnabled(false, config))
    }

    @Test
    fun missingRectsMigrateFromSavedRadius() {
        val config = ShooterModeConfig(landscapeCornerRadius = 0.2f)
        val left = LandscapeShooterCorners.resolve(2000, 1000, true, config)
        // R = 0.2 * 1000 = 200
        assertEquals(0f, left.left, 0.01f)
        assertEquals(800f, left.top, 0.01f)
        assertEquals(200f, left.right, 0.01f)
        assertEquals(1000f, left.bottom, 0.01f)
    }

    @Test
    fun rectanglesClampOnScreenWithMinimumSize() {
        val tiny = LandscapeShooterCorners.clamp(
            android.graphics.RectF(-100f, -50f, -20f, -10f),
            1000,
            500,
        )
        assertTrue(tiny.left >= 0f)
        assertTrue(tiny.top >= 0f)
        assertTrue(tiny.right <= 1000f)
        assertTrue(tiny.bottom <= 500f)
        assertTrue(tiny.width() >= 1000f * ShooterModeConfig.MIN_JOYSTICK_RECT_FRACTION - 0.1f)
        assertTrue(tiny.height() >= 500f * ShooterModeConfig.MIN_JOYSTICK_RECT_FRACTION - 0.1f)
    }

    @Test
    fun fractionsRoundTrip() {
        val rect = LandscapeShooterCorners.fromRadius(1920, 1080, true, 0.5f)
        val fractions = LandscapeShooterCorners.toFractions(rect, 1920, 1080)
        val restored = LandscapeShooterCorners.fromFractions(1920, 1080, fractions)
        assertEquals(rect.left, restored.left, 0.5f)
        assertEquals(rect.top, restored.top, 0.5f)
        assertEquals(rect.right, restored.right, 0.5f)
        assertEquals(rect.bottom, restored.bottom, 0.5f)
    }
}
