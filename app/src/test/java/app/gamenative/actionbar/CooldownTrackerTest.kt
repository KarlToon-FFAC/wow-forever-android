package app.gamenative.actionbar

import org.junit.Assert.*
import org.junit.Test

class CooldownTrackerTest {
    private fun bar(fill: Float, icon: Int = 7) = SlotReading(1, icon, 0f, 0f, bar = fill, barMode = 1)
    private fun readable(seconds: Float, remaining: Float, icon: Int = 7) =
        SlotReading(1, icon, seconds, remaining, bar = remaining, barMode = 1 + 8)
    private fun CooldownTracker.feed(at: Long, fill: Float, icon: Int = 7) = observe(bar(fill, icon), at)

    @Test fun combatStartShowsSweepAtOnceAndSecondsOnceTheRateIsMeasured() {
        val tracker = CooldownTracker()
        tracker.feed(0, 1f)
        val (early, earlyFill) = tracker.estimate(bar(1f), 40)!!
        assertEquals(0f, early)
        assertEquals(1f, earlyFill)
        tracker.feed(100, 1 - 100 / 8000f)
        tracker.feed(250, 1 - 250 / 8000f)
        val (seconds, fill) = tracker.estimate(bar(0f), 250)!!
        assertEquals(7.75f, seconds, .2f)
        assertEquals(1 - 250 / 8000f, fill, .002f)
        // Between frames the sweep keeps moving by extrapolation.
        assertTrue(tracker.estimate(bar(0f), 1250)!!.second < fill - .1f)
    }

    @Test fun globalCooldownSweepsWithoutNumbersEvenWhenALongDurationIsKnown() {
        val tracker = CooldownTracker()
        tracker.observe(readable(30f, 1f), 0)
        tracker.observe(readable(0f, 0f).copy(bar = 0f), 31_000)
        tracker.feed(40_000, 1f)
        tracker.feed(40_150, 1 - 150 / 1500f)
        tracker.feed(40_300, 1 - 300 / 1500f)
        val (seconds, fill) = tracker.estimate(bar(0f), 40_300)!!
        assertEquals(0f, seconds)
        assertEquals(.8f, fill, .01f)
    }

    @Test fun cooldownThatCarriesIntoCombatKeepsItsReadableDuration() {
        val tracker = CooldownTracker()
        tracker.observe(readable(20f, 1f), 0)
        assertNull(tracker.estimate(readable(20f, 1f), 0))
        tracker.feed(3_000, .85f)
        val (seconds, fill) = tracker.estimate(bar(.85f), 3_000)!!
        assertEquals(17f, seconds, .05f)
        assertEquals(.85f, fill, .001f)
    }

    @Test fun knownDurationIsReusedForANewCombatCastOnceTheDecayAgrees() {
        val tracker = CooldownTracker()
        tracker.observe(readable(10f, 1f), 0)
        tracker.observe(readable(0f, 0f).copy(bar = 0f), 11_000)
        tracker.feed(20_000, 1f)
        assertEquals(0f, tracker.estimate(bar(1f), 20_100)!!.first)
        tracker.feed(20_400, .96f)
        assertEquals(9.6f, tracker.estimate(bar(.96f), 20_400)!!.first, .05f)
    }

    @Test fun resetAndQuantizationNeverMoveTheSweepBackwards() {
        val tracker = CooldownTracker()
        tracker.feed(0, 1f)
        tracker.feed(200, .975f)
        val first = tracker.estimate(bar(.975f), 300)!!.second
        tracker.feed(320, .98f)
        assertTrue(tracker.estimate(bar(.98f), 320)!!.second <= first)
        // A cooldown reset in combat clears the sweep instead of counting down stale data.
        tracker.feed(400, 0f)
        assertEquals(0f to 0f, tracker.estimate(bar(0f), 400))
        // A fresh cast after the reset starts a new run at full.
        tracker.feed(500, 1f)
        assertEquals(1f, tracker.estimate(bar(1f), 500)!!.second)
    }

    @Test fun chargesAndReadableFramesBypassTheBar() {
        val tracker = CooldownTracker()
        val charged = SlotReading(1, 7, 0f, 0f, bar = .5f, barMode = 1 + 4 + 8)
        tracker.observe(charged, 0)
        assertNull(tracker.estimate(charged, 0))
        val legacy = SlotReading(1, 7, 5f, .5f)
        assertNull(tracker.estimate(legacy, 0))
    }
}
