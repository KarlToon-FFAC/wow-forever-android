package app.gamenative.actionbar

import app.gamenative.actionbar.ActionBarSync.ScanRegion
import app.gamenative.actionbar.ActionBarSync.ScreenPoint

/**
 * Follows every visible enemy number's badge (or, on an older addon, a point just left of its
 * health-bar marker) so the game canvas can keep invisible tap targets in sync with the live plates.
 *
 * Prefers the badge marker ([EnemyMarker.badgeIndex]) when it is seen; a bar marker alone is only a
 * fallback. Positions not confirmed within [SHOW_MAX_AGE_MS] disappear so a target is never left on
 * a guessed spot. Main thread only; scans are answered by [onMarkers].
 */
internal class NameplateNumberTracker {
    private class Sample(val point: ScreenPoint, val at: Long, val fromBadge: Boolean)

    private val known = HashMap<Int, Sample>()
    private var needFull = true
    private var lastFullAt = 0L
    var fullScans = 0
        private set
    var regionScans = 0
        private set

    fun clear() {
        known.clear(); needFull = true; lastFullAt = 0L; fullScans = 0; regionScans = 0
    }

    val hasTargets: Boolean get() = known.isNotEmpty()

    /** Numbers whose badges (or fallbacks) have been seen recently, in number order. */
    fun targets(now: Long): List<Pair<Int, ScreenPoint>> =
        known.entries.mapNotNull { (k, s) ->
            s.takeIf { now - it.at <= SHOW_MAX_AGE_MS }?.let { k to it.point }
        }.sortedBy { it.first }

    fun nextRegion(now: Long): ScanRegion? {
        if (needFull || now - lastFullAt >= FULL_SCAN_MS) return null
        val fresh = known.values.filter { now - it.at <= REGION_MAX_AGE_MS }
        if (fresh.isEmpty()) return null
        var left = Int.MAX_VALUE; var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE; var bottom = Int.MIN_VALUE
        for (s in fresh) {
            left = minOf(left, s.point.x - REGION_HALF_WIDTH)
            top = minOf(top, s.point.y - REGION_HALF_HEIGHT)
            right = maxOf(right, s.point.x + REGION_HALF_WIDTH)
            bottom = maxOf(bottom, s.point.y + REGION_HALF_HEIGHT)
        }
        return ScanRegion(left, top, right, bottom)
    }

    fun onMarkers(markers: Map<Int, ScreenPoint>, region: ScanRegion?, now: Long) {
        val badges = HashMap<Int, ScreenPoint>()
        val bars = HashMap<Int, ScreenPoint>()
        for ((index, p) in markers) {
            when {
                EnemyMarker.isBadge(index) -> badges[EnemyMarker.numberOf(index)] = p
                index in 1..EnemyWire.MAX_SLOTS -> bars[index] = p
            }
        }
        if (region == null) {
            fullScans++
            lastFullAt = now
            known.clear()
            for (k in 1..EnemyWire.MAX_SLOTS) {
                val badge = badges[k]
                val point = badge?.let(::numberFromBadgeMarker) ?: bars[k]?.let(::fallbackFromBar) ?: continue
                known[k] = Sample(point, now, badge != null)
            }
            needFull = false
            return
        }
        regionScans++
        for (k in 1..EnemyWire.MAX_SLOTS) {
            val badge = badges[k]?.takeIf { region.contains(it) }
            val bar = bars[k]?.takeIf { region.contains(it) }
            val point = badge?.let(::numberFromBadgeMarker) ?: bar?.let(::fallbackFromBar)
            if (point != null) {
                known[k] = Sample(point, now, badge != null)
                continue
            }
            val previous = known[k] ?: continue
            // A number whose last place is inside this box but was not seen has moved or gone.
            if (region.contains(previous.point)) {
                known.remove(k)
                needFull = true
            }
        }
    }

    companion object {
        /**
         * When only the bar marker is visible (an older addon without badge markers), aim this many
         * X-screen pixels left of it, towards the number in front of the plate. The live addon places
         * a badge marker just under the number, which this tracker prefers and then lifts to the glyph.
         */
        const val FALLBACK_BAR_TO_BADGE_X = -40
        /**
         * The live addon anchors the badge color-code 22 badge-frame units below the number so the
         * glyph stays readable. Added to the scanned centre (Android Y grows down: the number is above
         * the marker). Matches ActionBars.lua `SetPoint(..., 0, -22)`.
         */
        const val BADGE_MARK_TO_NUMBER_Y = -22
        const val REGION_HALF_WIDTH = 160
        const val REGION_HALF_HEIGHT = 96
        const val REGION_MAX_AGE_MS = 250L
        const val SHOW_MAX_AGE_MS = 250L
        const val SCAN_INTERVAL_MS = 33L
        /** Even when every known plate is followed in a box, search the whole frame this often for newcomers. */
        const val FULL_SCAN_MS = 300L

        fun fallbackFromBar(marker: ScreenPoint) =
            ScreenPoint(marker.x + FALLBACK_BAR_TO_BADGE_X, marker.y)

        fun numberFromBadgeMarker(marker: ScreenPoint) =
            ScreenPoint(marker.x, marker.y + BADGE_MARK_TO_NUMBER_Y)

        /** No live wire and no recent markers: a slower full-frame search still looks for new plates. */
        fun scanInterval(hasLivingEnemies: Boolean, hasTargets: Boolean) =
            if (!hasLivingEnemies && !hasTargets) FULL_SCAN_MS else SCAN_INTERVAL_MS
    }
}
