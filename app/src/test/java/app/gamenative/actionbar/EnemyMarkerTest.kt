package app.gamenative.actionbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.IntBuffer
import kotlin.random.Random

class EnemyMarkerTest {
    private val width = 1280
    private val height = 720
    private val stride = 1296 // Row pitch wider than the visible width, as with hardware buffers.

    /** A busy game-like frame: dim gradient terrain plus seeded noise. */
    private fun frame(seed: Int = 1): IntArray {
        val random = Random(seed)
        return IntArray(stride * height) { i ->
            val x = i % stride; val y = i / stride
            val r = (40 + x * 60 / width + random.nextInt(30)).coerceIn(0, 255)
            val g = (60 + y * 80 / height + random.nextInt(30)).coerceIn(0, 255)
            val b = (50 + random.nextInt(40)).coerceIn(0, 255)
            (0xff shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    private fun rect(target: IntArray, x: Int, y: Int, w: Int, h: Int, rgb: Int) {
        for (py in y until y + h) for (px in x until x + w) target[py * stride + px] = rgb or (0xff shl 24)
    }
    private fun noise(target: IntArray, amount: Int, seed: Int = 7) {
        val random = Random(seed)
        for (i in target.indices) {
            val c = target[i]
            fun ch(shift: Int) = ((c ushr shift and 255) + random.nextInt(-amount, amount + 1)).coerceIn(0, 255)
            target[i] = (0xff shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }
    private fun scan(pixels: IntArray, swapped: Boolean = false) = EnemyMarker.scan(IntBuffer.wrap(pixels), width, height, stride, swapped)

    @Test fun encodingRoundTripsAndRejectsEverySingleCellError() {
        val seen = HashSet<List<Int>>()
        for (k in 1..12) {
            val code = EnemyMarker.encode(k)
            assertEquals(k, EnemyMarker.decode(code))
            assertTrue(seen.add(code.toList()))
            for (cell in 1..3) for (other in EnemyMarker.PALETTE) {
                if (other == code[cell]) continue
                val broken = code.copyOf().also { it[cell] = other }
                assertEquals("k=$k cell=$cell", 0, EnemyMarker.decode(broken))
            }
        }
        assertEquals(0, EnemyMarker.decode(intArrayOf(7, 4, 4, 7, 7)))
    }

    @Test fun badgeIndicesRoundTripAndStayApartFromBarMarkers() {
        assertEquals(13, EnemyMarker.TARGET)
        assertEquals(25, EnemyMarker.MAX_INDEX)
        for (k in 1..12) {
            val badge = EnemyMarker.badgeIndex(k)
            assertTrue(EnemyMarker.isBadge(badge))
            assertFalse(EnemyMarker.isBadge(k))
            assertFalse(EnemyMarker.isBadge(EnemyMarker.TARGET))
            assertEquals(k, EnemyMarker.numberOf(badge))
            assertEquals(k, EnemyMarker.numberOf(k))
            assertEquals(badge, EnemyMarker.decode(EnemyMarker.encode(badge)))
        }
        assertEquals(EnemyMarker.TARGET, EnemyMarker.numberOf(EnemyMarker.TARGET))
        assertEquals(EnemyMarker.TARGET, EnemyMarker.decode(EnemyMarker.encode(EnemyMarker.TARGET)))
    }

    @Test fun findsAllTwelveMarkersAtTheirCentres() {
        val pixels = frame()
        val placed = (1..12).associateWith { k -> (60 + (k - 1) % 4 * 300) to (80 + (k - 1) / 4 * 200) }
        for ((k, at) in placed) {
            rect(pixels, at.first - 40, at.second - 3, 120, 12, 0xC81E1E) // Plater-like red bar behind it
            EnemyMarker.draw(pixels, stride, at.first, at.second, k)
        }
        val hits = scan(pixels)
        assertEquals(placed.keys, hits.keys)
        for ((k, at) in placed) {
            val hit = hits.getValue(k)
            assertEquals(at.first + 11f, hit.x, 1.01f)
            assertEquals(at.second + 3.5f, hit.y, 1.01f)
        }
    }

    @Test fun survivesUiScalingNoiseAndChannelOrder() {
        for (scale in listOf(.75f, 1f, 1.5f, 2f, 2.5f)) for (swapped in listOf(false, true)) {
            val pixels = frame(scale.hashCode())
            for (k in 1..12) EnemyMarker.draw(pixels, stride, 40 + (k - 1) * 100, 300 + (k % 3) * 40, k, scale, swapped)
            noise(pixels, 24)
            val hits = scan(pixels, swapped)
            assertEquals("scale $scale swapped $swapped", (1..12).toSet(), hits.keys)
            val w = (22 * scale)
            assertEquals(40 + w / 2f, hits.getValue(1).x, scale + 1f)
        }
    }

    @Test fun occludedOrMissingMarkersAreNotReported() {
        val pixels = frame()
        EnemyMarker.draw(pixels, stride, 200, 200, 3)
        EnemyMarker.draw(pixels, stride, 500, 200, 4)
        // A nearer plate's bar covers the right half of #4.
        rect(pixels, 511, 190, 140, 20, 0x9B30D0)
        val hits = scan(pixels)
        assertEquals(setOf(3), hits.keys)
        assertNull(scan(frame(3))[5])
    }

    @Test fun platerBarsTextAndWorldEffectsAreNotMarkers() {
        val pixels = frame(9)
        val random = Random(5)
        repeat(60) {
            val x = random.nextInt(20, width - 200); val y = random.nextInt(10, height - 30)
            val color = listOf(0xC81E1E, 0x9B30D0, 0xFF00FF, 0xFFFF00, 0x00FFFF, 0xFF0000).random(random)
            rect(pixels, x - 1, y - 1, 122, 12, 0x000000)            // black-bordered health bar
            rect(pixels, x, y, 120, 10, color)
            rect(pixels, x + 50, y + 2, 4, 6, 0xFFFFFF)              // white health text glyph
            rect(pixels, x + 58, y + 2, 3, 6, 0xFFFFFF)
        }
        // Saturated spell effects: white flashes next to coloured streaks.
        repeat(40) {
            val x = random.nextInt(20, width - 80); val y = random.nextInt(10, height - 20)
            rect(pixels, x, y, 4, 5, 0xFFFFFF); rect(pixels, x + 4, y, 12, 5, 0xFF0000); rect(pixels, x + 16, y, 4, 5, 0xFFFFFF)
        }
        assertEquals(emptyMap<Int, EnemyMarker.Hit>(), scan(pixels))
    }

    @Test fun aNumberSeenTwiceFarApartIsAmbiguous() {
        val pixels = frame()
        EnemyMarker.draw(pixels, stride, 100, 100, 6)
        EnemyMarker.draw(pixels, stride, 900, 500, 6)
        EnemyMarker.draw(pixels, stride, 400, 400, 7)
        assertEquals(setOf(7), scan(pixels).keys)
    }

    @Test fun markerPositionsMapToPointerCoordinates() {
        val pixels = frame()
        EnemyMarker.draw(pixels, stride, 300, 200, 9)
        // Window at root (16, 24), buffer at half the window size.
        val points = ActionBarSync.locateMarkers(IntBuffer.wrap(pixels), width, height, stride, 2f, 2f, 16, 24)
        val p = points.getValue(9)
        assertEquals(16 + (311f * 2).toInt(), p.x, 2)
        assertEquals(24 + (203.5f * 2).toInt(), p.y, 2)
    }

    @Test fun fullFrameScanIsCheap() {
        val pixels = frame()
        for (k in 1..12) EnemyMarker.draw(pixels, stride, 40 + (k - 1) * 100, 300, k)
        repeat(3) { scan(pixels) } // warm up
        val started = System.nanoTime()
        repeat(5) { scan(pixels) }
        val ms = (System.nanoTime() - started) / 5 / 1_000_000.0
        println("EnemyMarker 1280x720 scan: %.1f ms".format(ms))
        assertTrue("scan took $ms ms", ms < 250)
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("$actual not within $tolerance of $expected", kotlin.math.abs(expected - actual) <= tolerance)

    /**
     * The in-game layout on a 1152x1152 portrait desktop: thin black-bordered Plater bars, the marker
     * vertically centred 24 pixels left of the bar centre, the badge to the left, health text in the bar, and the whole
     * plate landing on half-pixel positions so every edge is blended with its neighbour.
     */
    @Test fun platerPlatesAtHalfPixelPositionsOnA1152Desktop() {
        val w = 1152; val h = 1152; val pitch = 1152
        val random = Random(11)
        val base = IntArray(pitch * h) { (0xff shl 24) or ((50 + random.nextInt(40)) shl 16) or ((70 + random.nextInt(40)) shl 8) or (40 + random.nextInt(30)) }
        fun box(x: Int, y: Int, bw: Int, bh: Int, rgb: Int) {
            for (py in y until y + bh) for (px in x until x + bw) base[py * pitch + px] = rgb or (0xff shl 24)
        }
        val plates = mapOf(1 to (820 to 140), 2 to (90 to 210), 7 to (500 to 600), 12 to (300 to 900))
        for ((k, at) in plates) {
            val (left, top) = at
            box(left - 1, top - 1, 122, 14, 0x000000)              // Plater border
            box(left, top, 120, 12, 0xB41E1E)                       // 12 px health bar
            box(left + 53, top + 2, 5, 7, 0xFFFFFF); box(left + 60, top + 2, 4, 7, 0xFFFFFF) // centred "85%" text
            box(left - 26, top - 3, 18, 18, 0x000000); box(left - 22, top + 1, 9, 10, 0xFFFFFF) // badge
            // CENTER to CENTER, 24 pixels left: 22x7 marker on the 12 px bar.
            EnemyMarker.draw(base, pitch, left + 60 - 24 - 11, top + 6 - 3, k)
        }
        // Half-pixel placement: every pixel is the mean of itself and its left and upper neighbours.
        val blended = IntArray(base.size)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0; var g = 0; var b = 0
            for ((dx, dy) in listOf(0 to 0, -1 to 0, 0 to -1, -1 to -1)) {
                val c = base[(y + dy).coerceAtLeast(0) * pitch + (x + dx).coerceAtLeast(0)]
                r += c ushr 16 and 255; g += c ushr 8 and 255; b += c and 255
            }
            blended[y * pitch + x] = (0xff shl 24) or (r / 4 shl 16) or (g / 4 shl 8) or (b / 4)
        }
        for ((name, pixels) in listOf("aligned" to base, "half-pixel" to blended)) {
            val hits = EnemyMarker.scan(IntBuffer.wrap(pixels), w, h, pitch)
            assertEquals(name, plates.keys, hits.keys)
            for ((k, at) in plates) {
                val hit = hits.getValue(k)
                // The click point is on the bar, clear of its border.
                assertTrue("$name #$k x", hit.x >= at.first + 2 && hit.x <= at.first + 118)
                // ...on its vertical centre (the 12 px bar's middle is top + 6), the most room for motion.
                assertEquals("$name #$k y", at.second + 6f, hit.y, 1.01f)
                assertEquals("$name #$k x", at.first + 60f - 24f, hit.x, 1.01f)
            }
        }
    }

    @Test fun targetMarkerThirteenRoundTripsAndIsFoundBesideTheNumbers() {
        val code = EnemyMarker.encode(EnemyMarker.TARGET)
        assertEquals(EnemyMarker.TARGET, EnemyMarker.decode(code))
        // Same palette and check rule as ActionBars.lua: v = 12 -> d1 = 2 (blue), d2 = 0 (red), check = 0 (red).
        assertEquals(listOf(7, 1, 4, 4, 7), code.toList())
        for (cell in 1..3) for (other in EnemyMarker.PALETTE) {
            if (other == code[cell]) continue
            assertEquals(0, EnemyMarker.decode(code.copyOf().also { it[cell] = other }))
        }
        // (7, 1, 2, 2, 7) is now badge index 14; well-formed codes past MAX_INDEX are not markers.
        assertEquals(EnemyMarker.badgeIndex(1), EnemyMarker.decode(intArrayOf(7, 1, 2, 2, 7)))
        assertEquals(0, EnemyMarker.decode(intArrayOf(7, 3, 2, 6, 7))) // would be 26
        val pixels = frame(3)
        EnemyMarker.draw(pixels, stride, 200, 100, 1)
        EnemyMarker.draw(pixels, stride, 600, 300, EnemyMarker.TARGET, 1.5f)
        val hits = scan(pixels)
        assertEquals(setOf(1, EnemyMarker.TARGET), hits.keys)
        assertEquals(600 + 33 / 2f, hits.getValue(EnemyMarker.TARGET).x, 2f)
    }
}
