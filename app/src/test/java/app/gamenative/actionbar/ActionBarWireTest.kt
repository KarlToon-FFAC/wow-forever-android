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

    @Test fun rejectsMixedFramesClippedFramesAndMissingHeader() {
        val bad = words.toMutableList(); bad[25] = bad[25] xor 1
        assertNull(ActionBarWire.decode(buffer(bad), 256,4,320))
        assertNull(ActionBarWire.decode(buffer(words), 240,4,320))
        assertNull(ActionBarWire.decode(buffer(words), 256,2,320))
        assertNull(ActionBarWire.decode(IntBuffer.allocate(3),256,4,320))
    }
}
