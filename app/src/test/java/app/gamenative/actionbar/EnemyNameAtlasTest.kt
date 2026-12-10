package app.gamenative.actionbar

import androidx.collection.ArraySet
import com.winlator.xserver.Keyboard
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.nio.IntBuffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class EnemyNameAtlasTest {
    private val palette = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x00FFFF, 0xFF00FF)
    private val sig = intArrayOf(0xFF00FF, 0xFFFF00, 0x00FFFF, 0x00FF00)

    @After
    fun tearDown() {
        EnemyNameAtlas.resetForTest()
        EnemySync.reset()
        EnemySync.onNameBitmapsUpdated = null
    }

    private fun maybeSwap(rgb: Int, swap: Boolean): Int =
        if (swap) ((rgb and 0xFF) shl 16) or (rgb and 0xFF00) or ((rgb ushr 16) and 0xFF) else rgb

    private fun buildAtlasFrame(
        width: Int = 720,
        height: Int = 120,
        ox: Int = 8,
        oy: Int = 12,
        seq: Int = 2,
        cols: Int = 6,
        rows: Int = 2,
        headerRows: Int = 2,
        activeSlots: Set<Int> = setOf(1, 3, 7, 12),
        swap: Boolean = false,
    ): IntArray {
        val pixels = IntArray(width * height) { 0xFF182230.toInt() }
        val totalW = cols * EnemyNameAtlas.CELL_W
        val totalH = headerRows + rows * EnemyNameAtlas.CELL_H
        for (y in oy until oy + totalH) {
            for (x in ox until ox + totalW) {
                pixels[y * width + x] = 0xFF000000.toInt()
            }
        }
        var maskLo = 0
        var maskHi = 0
        for (k in activeSlots) {
            if (k <= 6) maskLo = maskLo or (1 shl (k - 1)) else maskHi = maskHi or (1 shl (k - 7))
        }
        val chk = (seq + cols * 3 + rows * 7 + maskLo * 5 + maskHi * 11) % 36
        val header = IntArray(EnemyNameAtlas.HEADER_CELLS)
        for (i in 0..3) header[i] = sig[i]
        header[4] = palette[seq]
        header[5] = palette[cols - 1]
        header[6] = palette[rows - 1]
        for (k in 1..EnemyNameAtlas.MAX_SLOTS) {
            header[6 + k] = if (k in activeSlots) 0xFFFFFF else 0x000000
        }
        header[19] = palette[chk / 6]
        header[20] = palette[chk % 6]

        for (hy in 0 until headerRows) {
            for (i in header.indices) {
                pixels[(oy + hy) * width + ox + i] = maybeSwap(header[i], swap) or 0xFF000000.toInt()
            }
        }
        val cellsTop = oy + headerRows
        for (k in activeSlots) {
            val col = (k - 1) % cols
            val row = (k - 1) / cols
            val cx = ox + col * EnemyNameAtlas.CELL_W
            val cy = cellsTop + row * EnemyNameAtlas.CELL_H
            // Draw a distinctive white glyph pattern inside cell k (width grows with k).
            val gw = 12 + k * 4
            for (dy in 4 until 17) {
                for (dx in 5 until 5 + gw) {
                    val luma = if ((dx + dy) % 2 == 0) 255 else 180
                    pixels[(cy + dy) * width + (cx + dx)] = (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
                }
            }
        }
        return pixels
    }

    @Test
    fun decode_extractsTightTrimmedGlyphsInRgbAndBgr() {
        for (swap in booleanArrayOf(false, true)) {
            val pixels = buildAtlasFrame(swap = swap)
            val capture = EnemyNameAtlas.decode(IntBuffer.wrap(pixels), 720, 120, 720, swappedHint = swap)
            assertNotNull("capture null for swap=$swap", capture)
            assertEquals(2, capture!!.seq)
            assertEquals(6, capture.cols)
            assertEquals(2, capture.rows)
            assertEquals(setOf(1, 3, 7, 12), capture.glyphs.keys)
            val g1 = capture.glyphs[1]!!
            val g12 = capture.glyphs[12]!!
            // Trimmed glyph keeps 1px padding around the drawn strokes.
            assertEquals(16 + 2, g1.width)
            assertEquals(13 + 2, g1.height)
            assertTrue(g12.width > g1.width)
            // Center pixel has opaque white alpha; outer padding corner stays transparent.
            val center = g1.argb[(g1.height / 2) * g1.width + (g1.width / 2)]
            assertTrue((center ushr 24) >= 180)
            assertEquals(0x00FFFFFF, center and 0x00FFFFFF)
            assertEquals(0, g1.argb[0] ushr 24)
        }
    }

    @Test
    fun decode_handlesSingleRowClippedHeaderAndRejectsBadChecksum() {
        val clipped = buildAtlasFrame(headerRows = 1, activeSlots = setOf(2, 5))
        val cap = EnemyNameAtlas.decode(IntBuffer.wrap(clipped), 720, 120, 720)
        assertNotNull(cap)
        assertEquals(setOf(2, 5), cap!!.glyphs.keys)

        // Corrupt checksum cell -> rejected.
        clipped[12 * 720 + 8 + 20] = 0xFF000000.toInt()
        assertNull(EnemyNameAtlas.decode(IntBuffer.wrap(clipped), 720, 120, 720))
    }

    @Test
    fun requestCaptureAndConsumePixelsUpdatesEnemySyncBitmaps() {
        val keyboard = mockk<Keyboard>(relaxed = true)
        every { keyboard.pressedKeys } returns ArraySet()
        val xServer = mockk<XServer>(relaxed = true)
        XServer::class.java.getDeclaredField("keyboard").apply { isAccessible = true }.set(xServer, keyboard)

        var now = 1_000L
        EnemyNameAtlas.clock = { now }
        EnemyNameAtlas.attachServer(xServer)

        var notified = 0
        EnemySync.onNameBitmapsUpdated = { notified++ }

        assertTrue(EnemyNameAtlas.requestCapture())
        assertTrue(EnemyNameAtlas.isPending(now))
        assertTrue(EnemySync.capturingNames)
        ShadowLooper.idleMainLooper()
        verify { xServer.injectKeyPress(XKeycode.KEY_HOME, 0, false) }
        verify { xServer.injectKeyRelease(XKeycode.KEY_HOME) }

        val pixels = buildAtlasFrame(activeSlots = setOf(1, 4))
        now = 1_040L
        EnemyNameAtlas.consumePixels(IntBuffer.wrap(pixels), 720, 120, 720, swappedHint = false)

        assertFalse(EnemyNameAtlas.isPending(now))
        assertFalse(EnemySync.capturingNames)
        assertEquals(1, notified)
        assertNotNull(EnemySync.nameBitmap(1, now))
        assertNull(EnemySync.nameBitmap(2, now))
        assertNotNull(EnemySync.nameBitmap(4, now))
        // Expires cleanly after NAME_BITMAP_STALE_MS.
        assertNull(EnemySync.nameBitmap(1, now + EnemySync.NAME_BITMAP_STALE_MS))
    }
}
