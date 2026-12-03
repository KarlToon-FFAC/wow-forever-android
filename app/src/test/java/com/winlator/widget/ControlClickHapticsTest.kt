package com.winlator.widget

import app.gamenative.haptics.ClickHapticStrength
import com.winlator.inputcontrols.ControlElement
import com.winlator.widget.ControlClickHaptics.Capabilities
import com.winlator.widget.ControlClickHaptics.Kind
import com.winlator.widget.ControlClickHaptics.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlClickHapticsTest {
    private fun caps(
        sdk: Int = 34, has: Boolean = true, pTick: Boolean = false, pClick: Boolean = false,
        eTick: Boolean = false, eClick: Boolean = false, eHeavy: Boolean = false, amp: Boolean = false,
    ) = Capabilities(sdk, has, pTick, pClick, eTick, eClick, eHeavy, amp)

    private val linear = caps(pTick = true, pClick = true, eTick = true, eClick = true, eHeavy = true, amp = true)

    @Test
    fun linearMotorUsesAmplitudeScaledPrimitives() {
        val light = ControlClickHaptics.plan(linear, Kind.PRESS, ClickHapticStrength.LIGHT)
        assertEquals(Mode.PRIMITIVE, light.mode)
        assertEquals(ControlClickHaptics.PRIMITIVE_TICK, light.primitive)
        val medium = ControlClickHaptics.plan(linear, Kind.PRESS, ClickHapticStrength.MEDIUM)
        assertEquals(ControlClickHaptics.PRIMITIVE_CLICK, medium.primitive)
        val strong = ControlClickHaptics.plan(linear, Kind.PRESS, ClickHapticStrength.STRONG)
        assertEquals(1f, strong.scale, 0f)
        assertTrue(light.scale in 0f..1f && medium.scale in 0f..1f)
    }

    @Test
    fun noStrengthIsTooFaintToFeelOnOemMotors() {
        for (c in listOf(linear, caps(pTick = true), caps(pClick = true))) {
            for (s in ClickHapticStrength.entries) {
                assertTrue(ControlClickHaptics.plan(c, Kind.PRESS, s).scale >= .5f)
                assertTrue(ControlClickHaptics.plan(c, Kind.SELECT, s).scale >= .3f)
            }
        }
        val oneShot = caps(sdk = 28, amp = true)
        for (s in ClickHapticStrength.entries) {
            assertTrue(ControlClickHaptics.plan(oneShot, Kind.PRESS, s).amplitude >= 100)
        }
    }

    @Test
    fun strengthIsMonotonicForEveryKindAndPrimitive() {
        for (kind in Kind.values()) {
            for (c in listOf(linear, caps(pTick = true), caps(pClick = true))) {
                val scales = ClickHapticStrength.entries.map { ControlClickHaptics.plan(c, kind, it) }
                    .filter { it.primitive == scales0(c, kind).primitive }.map { it.scale }
                assertEquals(scales.sorted(), scales)
            }
        }
    }

    private fun scales0(c: Capabilities, kind: Kind) = ControlClickHaptics.plan(c, kind, ClickHapticStrength.LIGHT)

    @Test
    fun selectionIsAlwaysLighterThanAPressAtTheSameStrength() {
        for (s in ClickHapticStrength.entries) {
            val press = ControlClickHaptics.plan(linear, Kind.PRESS, s)
            val select = ControlClickHaptics.plan(linear, Kind.SELECT, s)
            assertEquals(ControlClickHaptics.PRIMITIVE_TICK, select.primitive)
            assertTrue(select.scale < press.scale)
        }
        val onlyTick = caps(pTick = true)
        for (s in ClickHapticStrength.entries) {
            assertTrue(ControlClickHaptics.plan(onlyTick, Kind.SELECT, s).scale <
                ControlClickHaptics.plan(onlyTick, Kind.PRESS, s).scale)
        }
    }

    @Test
    fun missingPrimitiveFallsBackToTheOtherOne() {
        val tickOnly = ControlClickHaptics.plan(caps(pTick = true), Kind.PRESS, ClickHapticStrength.STRONG)
        assertEquals(ControlClickHaptics.PRIMITIVE_TICK, tickOnly.primitive)
        val clickOnly = ControlClickHaptics.plan(caps(pClick = true), Kind.SELECT, ClickHapticStrength.MEDIUM)
        assertEquals(Mode.PRIMITIVE, clickOnly.mode)
        assertEquals(ControlClickHaptics.PRIMITIVE_CLICK, clickOnly.primitive)
    }

    @Test
    fun primitivesAreNotUsedBelowApi30() {
        val plan = ControlClickHaptics.plan(
            caps(sdk = 29, pTick = true, pClick = true, eTick = true, eClick = true, eHeavy = true), Kind.PRESS, ClickHapticStrength.MEDIUM)
        assertEquals(Mode.PREDEFINED, plan.mode)
        assertEquals(ControlClickHaptics.EFFECT_CLICK, plan.predefined)
    }

    @Test
    fun predefinedEffectsTrackStrengthAndSelectionIsATick() {
        val c = caps(sdk = 30, eTick = true, eClick = true, eHeavy = true)
        assertEquals(ControlClickHaptics.EFFECT_TICK, ControlClickHaptics.plan(c, Kind.PRESS, ClickHapticStrength.LIGHT).predefined)
        assertEquals(ControlClickHaptics.EFFECT_CLICK, ControlClickHaptics.plan(c, Kind.PRESS, ClickHapticStrength.MEDIUM).predefined)
        assertEquals(ControlClickHaptics.EFFECT_HEAVY_CLICK, ControlClickHaptics.plan(c, Kind.PRESS, ClickHapticStrength.STRONG).predefined)
        for (s in ClickHapticStrength.entries) {
            assertEquals(ControlClickHaptics.EFFECT_TICK, ControlClickHaptics.plan(c, Kind.SELECT, s).predefined)
        }
    }

    @Test
    fun unsupportedPredefinedEffectDegradesToAShortOneShot() {
        val c = caps(sdk = 30, eTick = true, amp = true) // no CLICK / HEAVY_CLICK
        val plan = ControlClickHaptics.plan(c, Kind.PRESS, ClickHapticStrength.STRONG)
        assertEquals(Mode.ONE_SHOT, plan.mode)
        assertTrue(plan.durationMs in 1..30)
        assertTrue(plan.amplitude in 1..255)
    }

    @Test
    fun oneShotsStayShortAndGetStrongerWithStrength() {
        val c = caps(sdk = 28, amp = true)
        val plans = ClickHapticStrength.entries.map { ControlClickHaptics.plan(c, Kind.PRESS, it) }
        assertTrue(plans.all { it.mode == Mode.ONE_SHOT && it.durationMs <= 20 })
        assertEquals(plans.map { it.amplitude }.sorted(), plans.map { it.amplitude })
        assertTrue(plans[0].amplitude < plans[2].amplitude)
        val select = ControlClickHaptics.plan(c, Kind.SELECT, ClickHapticStrength.MEDIUM)
        assertTrue(select.durationMs <= plans[1].durationMs && select.amplitude < plans[1].amplitude)
    }

    @Test
    fun noAmplitudeControlOrNoVibratorUsesTheSystemKeyboardTap() {
        assertEquals(Mode.VIEW, ControlClickHaptics.plan(caps(sdk = 28), Kind.PRESS, ClickHapticStrength.MEDIUM).mode)
        assertEquals(Mode.VIEW, ControlClickHaptics.plan(caps(has = false), Kind.SELECT, ClickHapticStrength.LIGHT).mode)
        assertEquals(Mode.VIEW, ControlClickHaptics.plan(caps(sdk = 29, eTick = false), Kind.PRESS, ClickHapticStrength.LIGHT).mode)
    }

    @Test
    fun rapidTapsAreRateLimitedPerKind() {
        assertTrue(ControlClickHaptics.gateAllows(1000, -1, Kind.PRESS))
        assertFalse(ControlClickHaptics.gateAllows(1000 + ControlClickHaptics.PRESS_MIN_GAP_MS - 1, 1000, Kind.PRESS))
        assertTrue(ControlClickHaptics.gateAllows(1000 + ControlClickHaptics.PRESS_MIN_GAP_MS, 1000, Kind.PRESS))
        assertFalse(ControlClickHaptics.gateAllows(1000 + ControlClickHaptics.PRESS_MIN_GAP_MS, 1000, Kind.SELECT))
        assertTrue(ControlClickHaptics.gateAllows(1000 + ControlClickHaptics.SELECT_MIN_GAP_MS, 1000, Kind.SELECT))
        assertTrue(ControlClickHaptics.SELECT_MIN_GAP_MS > ControlClickHaptics.PRESS_MIN_GAP_MS)
    }

    @Test
    fun aClockThatGoesBackwardsNeverMutesHaptics() {
        assertTrue(ControlClickHaptics.gateAllows(500, 1000, Kind.PRESS))
    }

    @Test
    fun onlyDiscreteClickControlsTick() {
        val clicking = ControlElement.Type.values().filter { ControlClickHaptics.clicks(it) }.toSet()
        assertEquals(setOf(ControlElement.Type.BUTTON, ControlElement.Type.D_PAD,
            ControlElement.Type.SHOOTER_MODE, ControlElement.Type.MODE_SHIFT), clicking)
        assertFalse(ControlClickHaptics.clicks(ControlElement.Type.STICK))
        assertFalse(ControlClickHaptics.clicks(ControlElement.Type.TRACKPAD))
    }
}
