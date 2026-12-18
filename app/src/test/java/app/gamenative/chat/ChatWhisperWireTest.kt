package app.gamenative.chat

import app.gamenative.actionbar.NavRequestWire
import app.gamenative.actionbar.SoftKeyboardFocusWire
import java.nio.IntBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.pow
import kotlin.math.roundToInt

class ChatWhisperWireTest {
    @Before fun setUp() {
        ChatWhisperSync.resetForTest()
    }

    @Test fun roundTrip_emptyList() {
        val cells = ChatWhisperWire.encodeCells(emptyList(), seq = 0)
        val w = 128
        val h = 16
        val pixels = IntArray(w * h)
        val ox = w - 2 - cells.size
        ChatWhisperWire.paintStrip(pixels, w, ox, 7, cells)

        val decoded = ChatWhisperWire.decode(IntBuffer.wrap(pixels), w, h, w)
        assertNotNull(decoded)
        assertEquals(0, decoded!!.seq)
        assertTrue(decoded.targets.isEmpty())
    }

    @Test fun roundTrip_utf8ChineseAndCrossRealmNames() {
        val names = listOf("张三-白银之手", "阿尔萨斯-霜之哀伤", "Thrall-Area52", "吉安娜")
        val cells = ChatWhisperWire.encodeCells(names, seq = 17)
        val w = 360
        val h = 16
        val pixels = IntArray(w * h)
        val ox = w - 2 - cells.size
        ChatWhisperWire.paintStrip(pixels, w, ox, 7, cells)

        val decoded = ChatWhisperWire.decode(IntBuffer.wrap(pixels), w, h, w)
        assertNotNull(decoded)
        assertEquals(17, decoded!!.seq)
        assertEquals(names, decoded.targets)
    }

    @Test fun roundTrip_swappedBgrAndGammaCurve() {
        val names = listOf("暗夜精灵-死亡之翼", "Sylvanas")
        val rawCells = ChatWhisperWire.encodeCells(names, seq = 42)
        // Simulate a non-linear gamma curve (gamma = 1.35) on each RGB channel.
        fun applyGamma(rgb: Int): Int {
            fun g(c: Int) = ((c / 255.0).pow(1.35) * 255.0).roundToInt().coerceIn(0, 255)
            return (g((rgb ushr 16) and 0xFF) shl 16) or (g((rgb ushr 8) and 0xFF) shl 8) or g(rgb and 0xFF)
        }
        val gammaCells = IntArray(rawCells.size) { applyGamma(rawCells[it]) }

        val w = 360
        val h = 16
        val pixels = IntArray(w * h)
        val ox = w - 2 - gammaCells.size
        ChatWhisperWire.paintStrip(pixels, w, ox, 8, gammaCells, swapped = true)

        val decoded = ChatWhisperWire.decode(IntBuffer.wrap(pixels), w, h, w, swappedHint = null)
        assertNotNull(decoded)
        assertEquals(42, decoded!!.seq)
        assertEquals(names, decoded.targets)
    }

    @Test fun decode_usesHintRightXOnPaddedFramebuffer() {
        val names = listOf("法师小号-罗宁")
        val cells = ChatWhisperWire.encodeCells(names, seq = 5)
        val paddedW = 480
        val gridRight = 360
        val h = 16
        val pixels = IntArray(paddedW * h)
        val ox = gridRight - 2 - cells.size
        ChatWhisperWire.paintStrip(pixels, paddedW, ox, 7, cells)

        val decoded = ChatWhisperWire.decode(IntBuffer.wrap(pixels), paddedW, h, paddedW, hintRightX = gridRight)
        assertNotNull(decoded)
        assertEquals(names, decoded!!.targets)
    }

    @Test fun decode_rejectsCorruptedChecksumAndBrokenSignature() {
        val cells = ChatWhisperWire.encodeCells(listOf("Alice"), seq = 3)
        val w = 200
        val h = 16
        val pixels = IntArray(w * h)
        val ox = w - 2 - cells.size
        ChatWhisperWire.paintStrip(pixels, w, ox, 7, cells)
        // Corrupt the last checksum cell.
        pixels[7 * w + ox + cells.size - 1] = 0xFF000000.toInt()
        pixels[8 * w + ox + cells.size - 1] = 0xFF000000.toInt()
        assertNull(ChatWhisperWire.decode(IntBuffer.wrap(pixels), w, h, w))

        // Broken signature returns null.
        val blank = IntArray(w * h)
        assertNull(ChatWhisperWire.decode(IntBuffer.wrap(blank), w, h, w))
    }

    @Test fun truncateUtf8_neverSplitsChineseCharacters() {
        // 17 Chinese chars = 51 bytes > 48 bytes; must truncate to 16 chars = 48 bytes cleanly.
        val longName = "一二三四五六七八九十甲乙丙丁戊己庚"
        assertEquals(51, longName.toByteArray(Charsets.UTF_8).size)
        val truncated = ChatWhisperWire.truncateUtf8(longName, ChatWhisperWire.MAX_NAME_BYTES)
        assertEquals("一二三四五六七八九十甲乙丙丁戊己", truncated)
        assertEquals(48, truncated.toByteArray(Charsets.UTF_8).size)

        // 1 ASCII + 16 Chinese chars = 49 bytes -> must truncate to 1 ASCII + 15 Chinese = 46 bytes.
        val mixed = "A一二三四五六七八九十甲乙丙丁戊己"
        val truncatedMixed = ChatWhisperWire.truncateUtf8(mixed, ChatWhisperWire.MAX_NAME_BYTES)
        assertEquals("A一二三四五六七八九十甲乙丙丁戊", truncatedMixed)
        assertEquals(46, truncatedMixed.toByteArray(Charsets.UTF_8).size)
    }

    @Test fun decode_coexistsWithSoftKeyboardAndNavStrips() {
        val w = 360
        val h = 16
        val pixels = IntArray(w * h)

        // 1) Paint SoftKeyboardFocusWire at y=1..2, ox=w-9 (focused=true, seq=7)
        val kbOx = w - 9
        val kbV = 7 - 1
        val kbD1 = kbV / 6
        val kbD2 = kbV % 6
        val kbChk = (kbD1 + kbD2 + 1) % 6
        val kbColors = intArrayOf(
            0xFF00FF, 0x00FFFF, 0xFFFF00, 0xFFFFFF,
            SoftKeyboardFocusWire.PALETTE[kbD1], SoftKeyboardFocusWire.PALETTE[kbD2], SoftKeyboardFocusWire.PALETTE[kbChk],
        )
        for (y in 1..2) for (i in kbColors.indices) {
            SoftKeyboardFocusWire.paintCell1x1(pixels, w, kbOx, y, i, kbColors[i])
        }

        // 2) Paint NavRequestWire at y=1..2, ox=w-26 (kind=2, seq=11)
        val navOx = w - 26
        val navV = 11 - 1
        val navD1 = navV / 6
        val navD2 = navV % 6
        val navChk = (navD1 + navD2 + 2) % 6
        val navColors = intArrayOf(
            0x00FFFF, 0xFF0000, 0xFFFFFF, 0xFF00FF,
            0x0000FF,
            SoftKeyboardFocusWire.PALETTE[navD1], SoftKeyboardFocusWire.PALETTE[navD2], SoftKeyboardFocusWire.PALETTE[navChk],
        )
        for (y in 1..2) for (i in navColors.indices) {
            NavRequestWire.paintCell1x1(pixels, w, navOx, y, i, navColors[i])
        }

        // 3) Paint ChatWhisperWire at y=7..8, TOPRIGHT(-2, -7)
        val whisperNames = listOf("小德-白银之手", "Bob")
        val chatCells = ChatWhisperWire.encodeCells(whisperNames, seq = 9)
        val chatOx = w - 2 - chatCells.size
        ChatWhisperWire.paintStrip(pixels, w, chatOx, 7, chatCells)

        val buf = IntBuffer.wrap(pixels)
        val kb = SoftKeyboardFocusWire.decode(buf, w, h, w)
        val nav = NavRequestWire.decode(buf, w, h, w)
        ChatWhisperSync.consumePixels(buf, w, h, w)

        assertNotNull(kb)
        assertTrue(kb!!.focused)
        assertEquals(7, kb.seq)

        assertNotNull(nav)
        assertEquals(2, nav!!.kind)
        assertEquals(11, nav.seq)

        assertEquals(whisperNames, ChatWhisperSync.recentTargets())
    }
}
