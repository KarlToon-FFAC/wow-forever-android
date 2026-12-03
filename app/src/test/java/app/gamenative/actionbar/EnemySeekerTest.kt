package app.gamenative.actionbar

import com.winlator.inputcontrols.Binding
import com.winlator.inputcontrols.BindingCombo
import org.junit.Assert.*
import org.junit.Test

class EnemySeekerTest {
    private val tab = BindingCombo.of(Binding.KEY_TAB)
    private var now = 1_000L
    private var sequence = 0L
    private var frame: EnemyFrame? = null
    private val pressed = ArrayList<BindingCombo>()
    private val seeker = EnemySeeker(
        press = { pressed += it },
        keyCombo = { if (it == 7) tab else BindingCombo.none() },
        frame = { frame },
        sequence = { sequence },
    )

    private fun world(target: Int, alive: Set<Int> = setOf(1, 2, 3, 4), cycleKey: Int = 7): EnemyFrame =
        EnemyFrame(true, target != 0, (1..12).map {
            EnemySlot(it, it in alive, it == target, false, true, 0, 0)
        }, cycleKey)
    private fun publish(target: Int, alive: Set<Int> = setOf(1, 2, 3, 4), cycleKey: Int = 7) {
        frame = world(target, alive, cycleKey); sequence++
    }
    private fun tick(ms: Long = 40) { now += ms; seeker.step(now) }

    @Test fun pressesTargetNearestEnemyUntilTheWantedNumberHoldsTheTarget() {
        publish(0)
        seeker.start(3, now)
        assertNotNull(seeker.step(now))
        assertEquals(listOf(tab), pressed)
        // No answer yet: it waits instead of pressing again.
        tick(); tick()
        assertEquals(1, pressed.size)
        publish(1); tick(80)          // Tab landed on #1: press again.
        assertEquals(2, pressed.size)
        publish(4); tick(130)         // ...on #4: keep going.
        assertEquals(3, pressed.size)
        publish(3)                    // ...on #3: done, nothing more is pressed.
        assertNull(seeker.step(now + 40))
        tick(500)
        assertEquals(3, pressed.size)
        assertFalse(seeker.active)
    }

    @Test fun alreadyTargetedOrMissingEnemyPressesNothing() {
        publish(2)
        seeker.start(2, now); assertNull(seeker.step(now))
        publish(2, alive = setOf(1, 2))
        seeker.start(4, now); assertNull(seeker.step(now))
        assertTrue(pressed.isEmpty())
    }

    @Test fun unknownCycleKeyOrStaleFramesNeverPress() {
        publish(0, cycleKey = 0)
        seeker.start(1, now); assertNull(seeker.step(now))
        frame = null                       // stale: wait, but never press blindly
        seeker.start(1, now)
        assertEquals(EnemySeeker.POLL_MS, seeker.step(now))
        assertNull(seeker.step(now + EnemySeeker.TOTAL_MS + 1))
        assertTrue(pressed.isEmpty())
    }

    @Test fun repeatsAfterTheSettleTimeWhenTheTargetNumberDidNotChange() {
        publish(0)
        seeker.start(2, now); seeker.step(now)
        tick(EnemySeeker.SETTLE_MS - 40)
        assertEquals(1, pressed.size)
        tick(80)                           // Tab may have picked an unnumbered unit: press again.
        assertEquals(2, pressed.size)
    }

    @Test fun givesUpAfterTheAttemptBudget() {
        publish(0)
        seeker.start(4, now); seeker.step(now)
        var guard = 0
        while (seeker.active && guard++ < 200) { publish(0); sequence++; tick(EnemySeeker.SETTLE_MS) }
        // Four live enemies: at most six presses, then it stops instead of looping forever.
        assertEquals(6, pressed.size)
        assertFalse(seeker.active)
    }

    @Test fun cancelStopsAJobAndAnEnemyThatLeavesEndsIt() {
        publish(0)
        seeker.start(3, now); seeker.step(now)
        seeker.cancel()
        assertNull(seeker.step(now + 500))
        seeker.start(3, now); publish(1, alive = setOf(1, 2, 4))
        assertNull(seeker.step(now + 500))
        assertEquals(1, pressed.size)
    }
}
