package app.gamenative.actionbar

import java.nio.IntBuffer
import org.junit.Assert.*
import org.junit.Test

class ActionBarWireTest {
    // Emitted by tools/tests/actionbar_relay.lua. Keep Lua and the decoder interoperable.
    private val words = javaClass.getResourceAsStream("/actionbar/relay-frame.csv")!!.bufferedReader().use {
        it.readText().trim().split(',').map(String::toInt)
    }
    private fun buffer(values: List<Int>): IntBuffer {
        val pixels = IntBuffer.allocate(320 * 4)
        for ((i, v) in values.withIndex()) {
            fun channel(shift: Int): Int { val n = (v shr shift and 15); return n*n+2*n }
            val rgb = channel(8) shl 16 or (channel(4) shl 8) or channel(0)
            repeat(2) { y -> repeat(4) { x -> pixels.put((i/64*2+y)*320+i%64*4+x,rgb) } }
        }
        return pixels
    }
    @Test fun decodesActualLuaFrameWithGammaPaddingAndWrappedRows() {
        val frame = ActionBarWire.decode(buffer(words), 256,4,320)!!
        assertEquals(1, frame.heartbeat); assertEquals(9, frame.slots.count { it != null })
        assertEquals(SlotReading(27,135826,20f,1f), frame.slots[1]); assertNotNull(frame.slots[96])
        assertEquals(3,frame.slots[13]?.flags); assertNull(frame.slots[2]); assertEquals("动作条 8 · 第 12 格", ActionBarSlot.label(96))
    }
    @Test fun decodesPreviewChordsWithoutChangingActionKeys() {
        val updated = javaClass.getResourceAsStream("/actionbar/relay-preview-frame.csv")!!.bufferedReader().use {
            it.readText().trim().split(',').map(String::toInt)
        }
        val frame = ActionBarWire.decode(buffer(updated), 256, 4, 320)!!
        val first = frame.slots[1]!!
        assertEquals(27, first.key)
        assertTrue(frame.dismissKey > 0 && first.previewKey > 0)
        assertNotEquals(first.key, first.previewKey)
        assertNotEquals(frame.dismissKey, first.previewKey)
        assertEquals(3, frame.slots[13]?.flags)
        assertEquals(0, ActionBarWire.decode(buffer(words), 256, 4, 320)!!.dismissKey)
    }
    @Test fun stanceSlotsUseTheirOwnKeysCooldownAndSelectionState() {
        val words = javaClass.getResourceAsStream("/actionbar/relay-stance-frame.csv")!!.bufferedReader().use {
            it.readText().trim().split(',').map(String::toInt)
        }
        val frame = ActionBarWire.decode(buffer(words), 256, 4, 320)!!
        assertEquals("姿态条 · 第 1 格", ActionBarSlot.label(97))
        assertEquals(135893, frame.slots[97]!!.icon)
        assertEquals(4, frame.slots[97]!!.flags)
        assertEquals(2f, frame.slots[97]!!.seconds, .001f)
        assertEquals(0, frame.slots[106]!!.key)
        assertEquals(0, ActionBarSlot.valid(107))
    }
    @Test fun readsChineseIdentityFromTheAddonWithNoActionSlotsAndRejectsDamagedTrailers() {
        val values = javaClass.getResourceAsStream("/actionbar/relay-character-frame.csv")!!.bufferedReader().use {
            it.readText().trim().split(',').map(String::toInt)
        }
        fun read(data: List<Int>) = ActionBarWire.decode(buffer(data), 256, 4, 320, true)!!
        val frame = read(values)
        assertEquals(WowCharacter("鬼头大王", "艾尔文森林"), frame.identity?.character)
        assertTrue(frame.slots.all { it == null })
        val bad = values.toMutableList()
        bad[28] = bad[28] xor 1
        assertNull(read(bad).identity)
        assertNull(read(values.take(29)).identity)
        assertNull(read(words).identity)
        assertNull(ActionBarWire.decode(buffer(values), 256, 4, 320)!!.identity)
        val leftWorld = values.take(25) + listOf(0xBA7, 0, 0, (0xBA7*31*31)%4093)
        assertEquals(CharacterSample(null), read(leftWorld).identity)
    }

    @Test fun readsActualForeverEmptyRealmFrameInBothChannelOrders() {
        val values = javaClass.getResourceAsStream("/actionbar/relay-empty-realm-frame.csv")!!.bufferedReader().use {
            it.readText().trim().split(',').map(String::toInt)
        }
        val pixels = buffer(values)
        val expected = WowCharacter("鬼头大王", "", "Player-123-0000ABCD")
        fun read() = ActionBarWire.decode(pixels, 256, 4, 320, true)!!.identity?.character
        assertEquals(expected, read())
        for (i in 0 until pixels.limit()) {
            val c = pixels.get(i)
            pixels.put(i, ((c and 255) shl 16) or (c and 0xff00) or (c ushr 16 and 255))
        }
        assertEquals(expected, read())
        val damaged = values.toMutableList().apply { this[lastIndex] = this[lastIndex] xor 1 }
        assertNull(ActionBarWire.decode(buffer(damaged), 256, 4, 320, true)!!.identity)
    }

    @Test fun decodesSecretCooldownStripsAndSwipeDialsFromLua() {
        // Two frames from tools/tests/actionbar_relay.lua bars mode: StatusBar timers, then Cooldown dials.
        val lines = WirePixels.csv("relay-cooldown-bar-frames.csv")
        val ids = listOf(1, 2, 3, 97)
        val timers = WirePixels(lines[0], 4).apply { lines[1].forEachIndexed { i, f -> strip(i, f / 4095f) } }
        val frame = timers.decode()!!
        assertEquals(.75f, frame.slots[1]!!.bar, 1 / 60f)
        assertEquals(0f, frame.slots[2]!!.bar, .001f)
        assertEquals(.8f, frame.slots[97]!!.bar, 1 / 60f)
        for (id in ids) {
            val slot = frame.slots[id]!!
            assertEquals(1, slot.barMode)
            assertTrue(slot.usesBar)
            assertEquals("secret cooldowns never send stale numbers", 0f, slot.seconds)
        }
        val dials = WirePixels(lines[2], 4).apply { lines[3].forEachIndexed { i, f -> dial(i, f / 4095f) } }
        val swiped = dials.decode()!!
        assertEquals(3, swiped.slots[1]!!.barMode)
        assertEquals(.5f, swiped.slots[1]!!.bar, .03f)
        assertEquals(.667f, swiped.slots[3]!!.bar, .03f)
        assertEquals(.6f, swiped.slots[97]!!.bar, .03f)
        assertEquals(0f, swiped.slots[2]!!.bar, .001f)
    }

    @Test fun ignoresStripsFromAnotherBeatOrDamagedHeaderAndUnpaintedStrips() {
        val lines = WirePixels.csv("relay-cooldown-bar-frames.csv")
        val words = lines[0]
        val barStart = 24 + 7 * 4 + 1 + ActionBarWire.IDENTITY_CELLS + EnemyWire.CELLS
        val stale = words.toMutableList().apply {
            this[barStart + 1] = (this[barStart + 1] + 1) % 4096
            this[barStart + 7] = (barStart until barStart + 7).fold(0) { sum, i -> wireSum(sum, this[i]) }
        }
        val pixels = WirePixels(stale, 4).apply { strip(0, .5f) }
        val frame = pixels.decode()!!
        assertEquals(-1f, frame.slots[1]!!.bar)
        assertFalse(frame.slots[1]!!.usesBar)
        // Strips that were never drawn (game world showing through) are rejected individually.
        val bright = WirePixels(words, 4)
        for (y in 0 until bright.height) for (x in 0 until 256) {
            if (y / 2 >= bright.stripRow) bright.pixels.put(y * WirePixels.STRIDE + x, 0xC0C0C0)
        }
        assertEquals(-1f, bright.decode()!!.slots[1]!!.bar)
        // Legacy frames without the bar header keep their readings unchanged.
        assertEquals(-1f, ActionBarWire.decode(buffer(words.take(24 + 7 * 4 + 1)), 256, 4, 320)!!.slots[1]!!.bar)
    }

    @Test fun swipeAreaInvertsToTheCoveredAngle() {
        for (step in 0..40) {
            val remaining = step / 40f
            // Exact area of a clockwise sector of the unit square starting at 12 o'clock.
            val angle = remaining * 2 * Math.PI
            val octant = minOf(7, (angle / (Math.PI / 4)).toInt())
            val part = angle - octant * Math.PI / 4
            val area = (octant + if (octant % 2 == 0) Math.tan(part) else 1 - Math.tan(Math.PI / 4 - part)) / 8
            assertEquals(remaining, ActionBarWire.swipeRemaining(area.toFloat()), .001f)
        }
    }

    @Test fun rejectsMixedFramesClippedFramesAndMissingHeader() {
        val bad = words.toMutableList(); bad[25] = bad[25] xor 1
        assertNull(ActionBarWire.decode(buffer(bad), 256,4,320))
        assertNull(ActionBarWire.decode(buffer(words), 240,4,320))
        assertNull(ActionBarWire.decode(buffer(words), 256,2,320))
        assertNull(ActionBarWire.decode(IntBuffer.allocate(3),256,4,320))
    }
}
