package com.winlator.inputcontrols

import com.winlator.widget.InputControlsView
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ControlElementAutoRepeatTest {
    private class Scheduler {
        var now = 0L
        private val tasks = mutableListOf<Pair<Long, Runnable>>()
        fun post(r: Runnable, delay: Long) { tasks += (now + delay) to r }
        fun remove(r: Runnable) { tasks.removeAll { it.second === r } }
        fun pending(r: Runnable? = null) = tasks.count { r == null || it.second === r }
        fun advance(ms: Long) {
            val end = now + ms
            while (true) {
                val next = tasks.filter { it.first <= end }.minByOrNull { it.first } ?: break
                tasks.remove(next)
                now = next.first
                next.second.run()
            }
            now = end
        }
    }

    private val scheduler = Scheduler()
    private val view = mockk<InputControlsView>(relaxed = true)
    private val presses = mutableListOf<Pair<Long, Boolean>>()

    @Before
    fun setUp() {
        every { view.snappingSize } returns 10
        every { view.maxWidth } returns 1000
        every { view.maxHeight } returns 1000
        every { view.postDelayed(any(), any()) } answers { scheduler.post(firstArg(), secondArg()); true }
        every { view.removeCallbacks(any()) } answers { scheduler.remove(firstArg()); true }
        every { view.handleInputEvent(Binding.KEY_A, any()) } answers { presses += scheduler.now to secondArg<Boolean>() }
    }

    private fun button(configure: ControlElement.() -> Unit = {}) = ControlElement(view).apply {
        setX(500); setY(500); setBindingAt(0, Binding.KEY_A)
        isAutoRepeatEnabled = true
        configure()
    }

    private fun holdToBadge(element: ControlElement, pointer: Int = 1) {
        assertTrue(element.handleTouchDown(pointer, 500f, 500f))
        scheduler.advance(ControlElement.AUTO_REPEAT_LOCK_DELAY_MS)
        assertTrue(element.isAutoRepeatLockBadgeShown)
    }

    private fun slideToLock(element: ControlElement, pointer: Int = 1) {
        val center = element.autoRepeatLockCenter
        assertTrue(center.y < 500f) // badge floats above the button
        element.handleTouchMove(pointer, 500f, 480f)
        assertFalse(element.isAutoRepeatLockBadgeHot)
        assertTrue(element.trackAutoRepeatPointer(pointer, center.x, center.y))
        assertTrue(element.isAutoRepeatLockBadgeHot)
    }

    @Test
    fun intervalIsClampedToOneTenthSecondStepsAndSerializedOnlyWhenNonDefault() {
        val element = button()
        assertEquals(ControlElement.AutoRepeatLockMode.REPEAT, element.autoRepeatLockMode)
        element.autoRepeatIntervalMs = 50
        assertEquals(100, element.autoRepeatIntervalMs)
        element.autoRepeatIntervalMs = 100
        assertEquals(100, element.autoRepeatIntervalMs)
        element.autoRepeatIntervalMs = 149
        assertEquals(100, element.autoRepeatIntervalMs)
        element.autoRepeatIntervalMs = 150
        assertEquals(200, element.autoRepeatIntervalMs)
        element.autoRepeatIntervalMs = 250
        assertEquals(300, element.autoRepeatIntervalMs)
        element.autoRepeatIntervalMs = 9000
        assertEquals(3000, element.autoRepeatIntervalMs)
        element.autoRepeatIntervalMs = 1749
        assertEquals(1700, element.autoRepeatIntervalMs)
        element.autoRepeatIntervalMs = 1750
        assertEquals(1800, element.autoRepeatIntervalMs)
        assertEquals(100, ControlElement.clampAutoRepeatInterval(Int.MIN_VALUE / 2))
        assertEquals(100, ControlElement.AUTO_REPEAT_MIN_MS)
        assertEquals(3000, ControlElement.AUTO_REPEAT_MAX_MS)
        assertEquals(1500, ControlElement.DEFAULT_AUTO_REPEAT_INTERVAL_MS)

        val json = element.toJSONObject()
        assertTrue(json.getBoolean("autoRepeat"))
        assertEquals(1800, json.getInt("autoRepeatIntervalMs"))
        assertFalse(json.has("autoRepeatLockMode"))

        val plain = ControlElement(view).apply { setX(500); setY(500) }.toJSONObject()
        assertFalse(plain.has("autoRepeat"))
        assertFalse(plain.has("autoRepeatIntervalMs"))
        assertFalse(plain.has("autoRepeatLockMode"))
        assertEquals(ControlElement.DEFAULT_AUTO_REPEAT_INTERVAL_MS, ControlElement(view).autoRepeatIntervalMs)
        assertFalse(ControlElement(view).isAutoRepeatEnabled)
        assertEquals(ControlElement.AutoRepeatLockMode.REPEAT, ControlElement(view).autoRepeatLockMode)

        val copy = element.copyForView(view)
        assertTrue(copy.isAutoRepeatEnabled)
        assertEquals(1800, copy.autoRepeatIntervalMs)
        assertEquals(ControlElement.AutoRepeatLockMode.REPEAT, copy.autoRepeatLockMode)
    }

    @Test
    fun holdModeSerializesAndLegacyJsonDefaultsToRepeat() {
        assertEquals(ControlElement.AutoRepeatLockMode.REPEAT, ControlElement.AutoRepeatLockMode.fromJson(null))
        assertEquals(ControlElement.AutoRepeatLockMode.REPEAT, ControlElement.AutoRepeatLockMode.fromJson(""))
        assertEquals(ControlElement.AutoRepeatLockMode.REPEAT, ControlElement.AutoRepeatLockMode.fromJson("REPEAT"))
        assertEquals(ControlElement.AutoRepeatLockMode.HOLD, ControlElement.AutoRepeatLockMode.fromJson("hold"))
        assertEquals(ControlElement.AutoRepeatLockMode.REPEAT, ControlElement.AutoRepeatLockMode.fromJson("unknown"))

        val element = button { autoRepeatLockMode = ControlElement.AutoRepeatLockMode.HOLD }
        val json = element.toJSONObject()
        assertTrue(json.getBoolean("autoRepeat"))
        assertEquals("HOLD", json.getString("autoRepeatLockMode"))
        assertFalse(json.has("autoRepeatIntervalMs"))

        val copy = element.copyForView(view)
        assertTrue(copy.isAutoRepeatEnabled)
        assertEquals(ControlElement.AutoRepeatLockMode.HOLD, copy.autoRepeatLockMode)
        assertEquals(ControlElement.DEFAULT_AUTO_REPEAT_INTERVAL_MS, copy.autoRepeatIntervalMs)
    }

    @Test
    fun highFrequencyRepeatKeepsHoldShorterThanIntervalAndPairsPresses() {
        val element = button { autoRepeatIntervalMs = 100 }
        assertEquals(100, element.autoRepeatIntervalMs)
        assertEquals(50, element.autoRepeatTapHoldMs())
        holdToBadge(element)
        slideToLock(element)
        assertTrue(element.handleTouchUp(1))
        val lockedAt = scheduler.now
        assertEquals(listOf(0L to true, lockedAt to false), presses)

        val hold = element.autoRepeatTapHoldMs().toLong()
        assertTrue(hold < 100)
        scheduler.advance(100 * 5 + hold + 10)
        val taps = presses.drop(2)
        assertEquals(10, taps.size)
        for (i in 0 until 5) {
            val downAt = lockedAt + 100L * (i + 1)
            assertEquals(downAt, taps[i * 2].first)
            assertTrue(taps[i * 2].second)
            assertEquals(downAt + hold, taps[i * 2 + 1].first)
            assertFalse(taps[i * 2 + 1].second)
            if (i < 4) assertTrue(taps[i * 2 + 1].first < taps[(i + 1) * 2].first)
        }
        assertEquals(presses.count { it.second }, presses.count { !it.second })
    }

    @Test
    fun slidingOntoLockBadgeLocksAndFiresAtConfiguredInterval() {
        val element = button { autoRepeatIntervalMs = 1200 }
        holdToBadge(element)
        assertEquals(listOf(0L to true), presses) // normal hold still pressed immediately
        slideToLock(element)
        assertTrue(element.handleTouchUp(1))
        assertTrue(element.isAutoRepeatLocked)
        assertFalse(element.isAutoRepeatLockBadgeShown)
        assertEquals(-1, element.currentPointerId)
        val lockedAt = scheduler.now
        assertEquals(listOf(0L to true, lockedAt to false), presses)

        scheduler.advance(1200 * 3 + 100)
        val taps = presses.drop(2)
        assertEquals(6, taps.size)
        for (i in 0 until 3) {
            assertEquals(lockedAt + 1200L * (i + 1), taps[i * 2].first)
            assertTrue(taps[i * 2].second)
            assertEquals(taps[i * 2].first + ControlElement.AUTO_REPEAT_TAP_HOLD_MS, taps[i * 2 + 1].first)
            assertFalse(taps[i * 2 + 1].second)
        }
    }

    @Test
    fun releaseOnLockForReleaseTriggeredButtonFiresImmediatelyThenRepeats() {
        val element = button { isActivateOnRelease = true; autoRepeatIntervalMs = 1000 }
        holdToBadge(element)
        assertTrue(presses.isEmpty())
        val center = element.autoRepeatLockCenter
        // Leaving the button toward the badge must not cancel the release-triggered press.
        element.cancelReleaseOutside(1, center.x, center.y)
        slideToLock(element)
        assertTrue(element.handleTouchUp(1))
        assertTrue(element.isAutoRepeatLocked)
        assertEquals(listOf(scheduler.now to true), presses)
        scheduler.advance(1100)
        assertEquals(4, presses.size)
    }

    @Test
    fun normalTapAndLongPressWithoutLockingBehaveAsBefore() {
        val element = button()
        assertTrue(element.handleTouchDown(1, 500f, 500f))
        scheduler.advance(100)
        assertTrue(element.handleTouchUp(1))
        assertFalse(element.isAutoRepeatLockBadgeShown)
        assertEquals(0, scheduler.pending())

        holdToBadge(element, 2)
        element.trackAutoRepeatPointer(2, 500f, 495f)
        scheduler.advance(2000)
        assertTrue(element.handleTouchUp(2))
        assertFalse(element.isAutoRepeatLocked)
        assertFalse(element.isAutoRepeatLockBadgeShown)
        scheduler.advance(10_000)
        assertEquals(listOf(0L to true, 100L to false, 100L to true, 2480L to false), presses)
        assertEquals(0, scheduler.pending())
    }

    @Test
    fun draggingBeforeTheThresholdNeverShowsTheBadge() {
        val element = button()
        assertTrue(element.handleTouchDown(1, 500f, 500f))
        element.handleTouchMove(1, 540f, 500f)
        scheduler.advance(1000)
        assertFalse(element.isAutoRepeatLockBadgeShown)
        assertTrue(element.handleTouchUp(1))
        assertFalse(element.isAutoRepeatLocked)
    }

    @Test
    fun disabledOrUnsupportedButtonsNeverOfferTheLock() {
        val disabled = button { isAutoRepeatEnabled = false }
        assertTrue(disabled.handleTouchDown(1, 500f, 500f))
        scheduler.advance(1000)
        assertFalse(disabled.isAutoRepeatLockBadgeShown)
        disabled.handleTouchUp(1)

        val toggle = button { setToggleSwitch(true) }
        assertFalse(toggle.supportsAutoRepeat())
        assertTrue(toggle.handleTouchDown(2, 500f, 500f))
        scheduler.advance(1000)
        assertFalse(toggle.isAutoRepeatLockBadgeShown)

        val radial = button { setBindingAt(0, Binding.OPEN_RADIAL_MENU) }
        assertFalse(radial.supportsAutoRepeat())
        assertFalse(ControlElement(view).apply { setType(ControlElement.Type.STICK) }.supportsAutoRepeat())
    }

    @Test
    fun badgeFlipsBelowAndStaysOnScreenNearTheTopEdge() {
        every { view.width } returns 1000
        val element = button { setX(5); setY(25) }
        assertTrue(element.handleTouchDown(1, 5f, 25f))
        scheduler.advance(ControlElement.AUTO_REPEAT_LOCK_DELAY_MS)
        val center = element.autoRepeatLockCenter
        assertTrue(center.y > element.boundingBox.bottom)
        assertTrue(center.x >= element.autoRepeatLockRadius)
    }

    @Test
    fun noBadgeInEditMode() {
        every { view.isEditMode } returns true
        val element = button()
        element.handleTouchDown(1, 500f, 500f)
        scheduler.advance(1000)
        assertFalse(element.isAutoRepeatLockBadgeShown)
    }

    @Test
    fun tappingLockedButtonStopsRepeatWithoutExtraPress() {
        val element = button { autoRepeatIntervalMs = 1000 }
        holdToBadge(element)
        slideToLock(element)
        element.handleTouchUp(1)
        scheduler.advance(1000 + 20) // mid-tap: key is down
        assertEquals(true, presses.last().second)
        val before = presses.size
        assertTrue(element.handleTouchDown(3, 500f, 500f))
        assertFalse(element.isAutoRepeatLocked)
        assertEquals(before + 1, presses.size)
        assertEquals(false, presses.last().second) // in-flight tap released, nothing pressed
        scheduler.advance(5000)
        assertTrue(element.handleTouchUp(3))
        assertEquals(before + 1, presses.size)
        assertEquals(0, scheduler.pending())
        assertEquals(presses.count { it.second }, presses.count { !it.second })

        // A later normal tap works normally again.
        element.handleTouchDown(4, 500f, 500f)
        element.handleTouchUp(4)
        assertEquals(before + 3, presses.size)
    }

    @Test
    fun layerChangeCancelAndDisablingStopAutoRepeat() {
        val element = button { autoRepeatIntervalMs = 1000 }
        holdToBadge(element)
        slideToLock(element)
        element.handleTouchUp(1)
        element.cancelForLayerChange()
        assertFalse(element.isAutoRepeatLocked)
        scheduler.advance(5000)
        assertEquals(2, presses.size)

        holdToBadge(element, 2)
        slideToLock(element, 2)
        element.handleTouchUp(2)
        assertTrue(element.isAutoRepeatLocked)
        element.isAutoRepeatEnabled = false
        assertFalse(element.isAutoRepeatLocked)
        assertFalse(element.stopAutoRepeat())
        scheduler.advance(5000)
        assertEquals(4, presses.size)
        assertEquals(0, scheduler.pending())
    }

    @Test
    fun cancelTouchHidesBadgeAndReleasesHeldKey() {
        val element = button()
        holdToBadge(element)
        assertTrue(element.cancelTouch())
        assertFalse(element.isAutoRepeatLockBadgeShown)
        assertEquals(listOf(0L to true, ControlElement.AUTO_REPEAT_LOCK_DELAY_MS to false), presses)
        verify(exactly = 0) { view.flushPendingGamepad() }
    }

    @Test
    fun holdModeKeepsKeyDownUntilUnlockWithoutExtraPress() {
        val element = button { autoRepeatLockMode = ControlElement.AutoRepeatLockMode.HOLD }
        holdToBadge(element)
        assertEquals(listOf(0L to true), presses)
        slideToLock(element)
        assertTrue(element.handleTouchUp(1))
        assertTrue(element.isAutoRepeatLocked)
        assertEquals(-1, element.currentPointerId)
        assertEquals(listOf(0L to true), presses)

        scheduler.advance(5000)
        assertEquals(listOf(0L to true), presses)
        assertEquals(0, scheduler.pending())

        val unlockedAt = scheduler.now
        assertTrue(element.handleTouchDown(3, 500f, 500f))
        assertFalse(element.isAutoRepeatLocked)
        assertEquals(listOf(0L to true, unlockedAt to false), presses)
        scheduler.advance(5000)
        assertTrue(element.handleTouchUp(3))
        assertEquals(2, presses.size)
        assertEquals(presses.count { it.second }, presses.count { !it.second })

        element.handleTouchDown(4, 500f, 500f)
        element.handleTouchUp(4)
        assertEquals(4, presses.size)
        assertEquals(presses.count { it.second }, presses.count { !it.second })
    }

    @Test
    fun holdModeForReleaseTriggeredButtonPressesOnceAndReleasesOnLayerChange() {
        val element = button {
            isActivateOnRelease = true
            autoRepeatLockMode = ControlElement.AutoRepeatLockMode.HOLD
        }
        holdToBadge(element)
        assertTrue(presses.isEmpty())
        val center = element.autoRepeatLockCenter
        element.cancelReleaseOutside(1, center.x, center.y)
        slideToLock(element)
        assertTrue(element.handleTouchUp(1))
        assertTrue(element.isAutoRepeatLocked)
        assertEquals(listOf(scheduler.now to true), presses)
        scheduler.advance(5000)
        assertEquals(1, presses.size)

        element.cancelForLayerChange()
        assertFalse(element.isAutoRepeatLocked)
        assertEquals(2, presses.size)
        assertFalse(presses.last().second)
        assertEquals(presses.count { it.second }, presses.count { !it.second })
        scheduler.advance(5000)
        assertEquals(2, presses.size)
        assertEquals(0, scheduler.pending())
    }
}
