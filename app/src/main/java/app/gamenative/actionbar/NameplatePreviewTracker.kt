package app.gamenative.actionbar

import app.gamenative.actionbar.ActionBarSync.ScanRegion
import app.gamenative.actionbar.ActionBarSync.ScreenPoint

/**
 * Follows the health-bar marker of the enemy number the finger rests on in an enemy menu, so the phone
 * can draw a highlight over that nameplate (main thread only; scans are answered by [onMarkers]).
 *
 * A full-frame scan learns every visible marker. After that only a box around the selected marker's last
 * place is searched; when the marker is not in that box the next scan is a full one again. A number whose
 * marker was not seen for [SHOW_MAX_AGE_MS] (off screen, hidden behind something, plate not drawn) has no
 * highlight: nothing is ever drawn at a guessed place.
 */
internal class NameplatePreviewTracker {
    private class Sample(val point: ScreenPoint, val at: Long)

    /** The selected enemy number, 0 when none. */
    var index = 0
        private set
    private val known = HashMap<Int, Sample>()
    private var needFull = true
    /** Scans answered since [select] (for tests and diagnostics). */
    var fullScans = 0
        private set
    var regionScans = 0
        private set

    /** The finger moved onto enemy [number] (0 leaves every enemy cell). Positions seen recently are kept. */
    fun select(number: Int) {
        if (number == index) return
        index = number.coerceIn(0, EnemyWire.MAX_SLOTS)
        // A number seen by the last full scan can be followed in its box straight away.
        needFull = known[index] == null
    }

    /** The menu closed: forget everything. */
    fun clear() {
        index = 0; known.clear(); needFull = true; fullScans = 0; regionScans = 0
    }

    val active: Boolean get() = index > 0

    /** Where to look next for the selected marker: a box around its last place, or null for the whole frame. */
    fun nextRegion(now: Long): ScanRegion? {
        if (needFull) return null
        val last = known[index]?.takeIf { now - it.at <= REGION_MAX_AGE_MS } ?: return null
        return ScanRegion(last.point.x - REGION_HALF_WIDTH, last.point.y - REGION_HALF_HEIGHT,
            last.point.x + REGION_HALF_WIDTH, last.point.y + REGION_HALF_HEIGHT)
    }

    fun onMarkers(markers: Map<Int, ScreenPoint>, region: ScanRegion?, now: Long) {
        if (region == null) {
            fullScans++
            // The whole frame was read: a number it does not hold is not on screen now.
            known.clear()
            for ((k, p) in markers) if (k in 1..EnemyWire.MAX_SLOTS) known[k] = Sample(p, now)
            needFull = false
            return
        }
        regionScans++
        for ((k, p) in markers) if (k in 1..EnemyWire.MAX_SLOTS && region.contains(p)) known[k] = Sample(p, now)
        // Moved out of the box (a fast camera turn) or gone: search everything on the next frame.
        if (index > 0 && markers[index]?.let(region::contains) != true) { known.remove(index); needFull = true }
    }

    /** The selected marker's place to highlight, or null when it has not been seen lately. */
    fun highlight(now: Long): ScreenPoint? =
        known[index]?.takeIf { index > 0 && now - it.at <= SHOW_MAX_AGE_MS }?.point

    companion object {
        /** Search box around the last marker, X pixels: a plate moves a few dozen pixels per frame at most while turning. */
        const val REGION_HALF_WIDTH = 160
        const val REGION_HALF_HEIGHT = 96
        /** A position older than this is not trusted to place the search box. */
        const val REGION_MAX_AGE_MS = 250L
        /** A highlight disappears when its marker has not been seen for this long. */
        const val SHOW_MAX_AGE_MS = 250L
        /** Scans are asked at most this often (about 30 per second, fewer when the game presents fewer frames). */
        const val SCAN_INTERVAL_MS = 33L
    }
}
